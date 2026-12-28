#include "s360.h"
#include "ndi_runtime.h"

#include <d3d11_4.h>
#include <d3dcompiler.h>
#include <dxgi1_6.h>
#include <wrl/client.h>

#include <algorithm>
#include <atomic>
#include <chrono>
#include <condition_variable>
#include <cstring>
#include <deque>
#include <mutex>
#include <string>
#include <thread>

#include "SpoutDX.h"

using Microsoft::WRL::ComPtr;
using Clock = std::chrono::steady_clock;

namespace {

constexpr auto STALL_AFTER = std::chrono::milliseconds(1500);
constexpr auto RETRY_AFTER = std::chrono::seconds(2);
constexpr auto LOST_AFTER = std::chrono::seconds(4);    // a frame the graphics card has not finished by then never will be
constexpr auto REPEAT_AFTER = std::chrono::seconds(1);  // how long NDI goes without a new picture before the last is repeated

void copyText(char* out, size_t size, const std::string& text) {
    if (!out || size == 0) return;
    size_t n = std::min(size - 1, text.size());
    memcpy(out, text.data(), n);
    out[n] = 0;
}

std::string hresult(const char* what, HRESULT hr) {
    char text[160];
    snprintf(text, sizeof(text), "%s failed (0x%08lX)", what, (unsigned long)hr);
    return text;
}

// What one output reports. Its state comes from frames delivered, never from what was asked for.
struct Meter {
    bool wanted = false;
    std::string name, error;
    int width = 0, height = 0, receivers = -1;
    uint64_t frames = 0;
    Clock::time_point last{}, windowStart{};
    uint64_t windowFrames = 0;
    float fps = 0;

    void delivered(int w, int h, const std::string& as) {
        auto now = Clock::now();
        width = w;
        height = h;
        name = as;
        error.clear();
        frames++;
        if (windowStart == Clock::time_point{} || now - last > STALL_AFTER) {
            windowStart = now;
            windowFrames = 0;
        } else {
            windowFrames++;
            float seconds = std::chrono::duration<float>(now - windowStart).count();
            if (seconds >= 0.5f) {
                fps = windowFrames / seconds;
                windowStart = now;
                windowFrames = 0;
            }
        }
        last = now;
    }

    void reset() {
        frames = 0;
        fps = 0;
        last = windowStart = {};
        windowFrames = 0;
        error.clear();
        receivers = -1;
        width = height = 0;
    }

    void write(S360OutputStats& out) const {
        bool fresh = frames > 0 && Clock::now() - last < STALL_AFTER;
        out.state = !wanted          ? S360_OFF
                    : !error.empty() ? S360_ERROR
                    : fresh          ? S360_LIVE
                    : frames > 0     ? S360_STALLED
                                     : S360_STARTING;
        out.receivers = receivers;
        out.width = width;
        out.height = height;
        out.fps = fresh ? fps : 0;
        out.frames = frames;
        copyText(out.name, sizeof(out.name), name);
        copyText(out.error, sizeof(out.error), error);
    }
};

// Scales the frame to the NDI size and packs it as UYVY, two pixels to a texel, in BT.709 video range.
const char* UYVY_SHADER = R"(
Texture2D<float4> source : register(t0);
SamplerState bilinear : register(s0);
RWTexture2D<unorm float4> target : register(u0);
cbuffer Size : register(b0) { float2 texel; float2 unused; };

float3 pixel(uint2 at) { return source.SampleLevel(bilinear, (float2(at) + 0.5) * texel, 0).rgb; }
float luma(float3 c) { return (16.0 + 219.0 * dot(c, float3(0.2126, 0.7152, 0.0722))) / 255.0; }

[numthreads(8, 8, 1)]
void main(uint3 id : SV_DispatchThreadID) {
    float3 a = pixel(uint2(id.x * 2, id.y));
    float3 b = pixel(uint2(id.x * 2 + 1, id.y));
    float3 c = (a + b) * 0.5;
    float y = dot(c, float3(0.2126, 0.7152, 0.0722));
    float u = (128.0 + 224.0 * (c.b - y) / 1.8556) / 255.0;
    float v = (128.0 + 224.0 * (c.r - y) / 1.5748) / 255.0;
    target[id.xy] = float4(u, luma(a), v, luma(b));
}
)";

}  // namespace

struct S360Context {
    ComPtr<ID3D11Device5> device;
    ComPtr<ID3D11DeviceContext4> context;
    ComPtr<ID3D11Fence> fence;
    HANDLE fenceHandle = nullptr;
    HANDLE fenceEvent = nullptr;

    enum class Slot { Free, Rendering, Queued, Publishing };
    struct Shared {
        ComPtr<ID3D11Texture2D> texture;
        ComPtr<ID3D11ShaderResourceView> view;
        HANDLE handle = nullptr;
        Slot state = Slot::Free;
    } slots[S360_SLOTS];
    int width = 0, height = 0;

    std::mutex lock;  // everything below, and the slots' states
    std::condition_variable wake, idle;
    struct Frame {
        int slot;
        uint64_t value;
    };
    std::deque<Frame> queue;
    std::atomic<bool> quit{false}, resizing{false};
    std::atomic<int> lost{0};  // frames in a row that never finished
    uint64_t submitted = 0, dropped = 0;
    Meter spoutMeter, ndiMeter;
    std::string spoutName, ndiName;
    int ndiMaxWidth = 0, ndiFps = 60;
    uint32_t spoutVersion = 0, ndiVersion = 0;

    std::thread publisher, ndiSender;

    // Publisher thread only.
    spoutDX spout;
    bool spoutOpen = false;
    std::string spoutOpenName;
    uint32_t spoutSeen = 0;
    ComPtr<ID3D11ComputeShader> uyvyShader;
    ComPtr<ID3D11SamplerState> sampler;
    ComPtr<ID3D11Buffer> uyvySize;
    ComPtr<ID3D11Texture2D> uyvy;
    ComPtr<ID3D11UnorderedAccessView> uyvyTarget;
    int uyvyWidth = 0, uyvyHeight = 0;
    Clock::time_point ndiDue{};

    // Frames on their way back from the GPU for NDI. `lock` guards the states.
    enum class Read { Free, Copied, Sending };
    struct Readback {
        ComPtr<ID3D11Texture2D> texture;
        int width = 0, height = 0;
        Read state = Read::Free;
        uint64_t order = 0;
    } reads[3];
    uint64_t readOrder = 0;
    std::condition_variable readReady;

    ~S360Context() { close(); }

    void close() {
        {
            std::lock_guard g(lock);
            quit = true;
        }
        wake.notify_all();
        readReady.notify_all();
        if (publisher.joinable()) publisher.join();
        if (ndiSender.joinable()) ndiSender.join();
        releaseSlots();
        if (fenceHandle) CloseHandle(fenceHandle);
        if (fenceEvent) CloseHandle(fenceEvent);
        fenceHandle = fenceEvent = nullptr;
    }

    void releaseSlots() {
        for (auto& s : slots) {
            if (s.handle) CloseHandle(s.handle);
            s = {};
        }
        width = height = 0;
    }

    bool open(const uint8_t* luid, std::string& error) {
        ComPtr<IDXGIFactory4> factory;
        HRESULT hr = CreateDXGIFactory1(IID_PPV_ARGS(&factory));
        if (FAILED(hr)) return error = hresult("CreateDXGIFactory1", hr), false;
        ComPtr<IDXGIAdapter1> adapter;
        if (luid) {
            LUID id;
            memcpy(&id, luid, sizeof(id));
            hr = factory->EnumAdapterByLuid(id, IID_PPV_ARGS(&adapter));
            if (FAILED(hr)) return error = hresult("Finding the game's GPU", hr), false;
        }
        ComPtr<ID3D11Device> base;
        ComPtr<ID3D11DeviceContext> baseContext;
        D3D_FEATURE_LEVEL level = D3D_FEATURE_LEVEL_11_1;
        hr = D3D11CreateDevice(adapter.Get(), adapter ? D3D_DRIVER_TYPE_UNKNOWN : D3D_DRIVER_TYPE_HARDWARE, nullptr,
                               D3D11_CREATE_DEVICE_BGRA_SUPPORT, &level, 1, D3D11_SDK_VERSION, &base, nullptr,
                               &baseContext);
        if (FAILED(hr)) return error = hresult("D3D11CreateDevice", hr), false;
        if (FAILED(hr = base.As(&device)) || FAILED(hr = baseContext.As(&context)))
            return error = hresult("Direct3D 11.4 (Windows 10 1703 or later)", hr), false;
        ComPtr<ID3D11Multithread> threads;
        if (SUCCEEDED(context.As(&threads))) threads->SetMultithreadProtected(TRUE);

        hr = device->CreateFence(0, D3D11_FENCE_FLAG_SHARED, IID_PPV_ARGS(&fence));
        if (FAILED(hr)) return error = hresult("CreateFence", hr), false;
        hr = fence->CreateSharedHandle(nullptr, GENERIC_ALL, nullptr, &fenceHandle);
        if (FAILED(hr)) return error = hresult("Sharing the fence", hr), false;
        fenceEvent = CreateEventW(nullptr, FALSE, FALSE, nullptr);

        publisher = std::thread([this] { publish(); });
        ndiSender = std::thread([this] { sendNdi(); });
        return true;
    }

    bool configure(int w, int h, std::string& error) {
        std::unique_lock g(lock);
        // The game has waited for its graphics card already: a frame that is still not finished never will be.
        resizing = true;
        bool done = idle.wait_for(g, std::chrono::seconds(5), [this] {
            return queue.empty() &&
                   std::none_of(std::begin(slots), std::end(slots), [](auto& s) { return s.state == Slot::Publishing; });
        });
        resizing = false;
        if (!done) return lost = 99, error = "The outputs are held up; starting them again", false;
        releaseSlots();
        for (auto& s : slots) {
            D3D11_TEXTURE2D_DESC desc{};
            desc.Width = w;
            desc.Height = h;
            desc.MipLevels = desc.ArraySize = 1;
            desc.Format = DXGI_FORMAT_R8G8B8A8_UNORM;
            desc.SampleDesc.Count = 1;
            desc.BindFlags = D3D11_BIND_SHADER_RESOURCE | D3D11_BIND_RENDER_TARGET;
            desc.MiscFlags = D3D11_RESOURCE_MISC_SHARED | D3D11_RESOURCE_MISC_SHARED_NTHANDLE;
            HRESULT hr = device->CreateTexture2D(&desc, nullptr, &s.texture);
            if (FAILED(hr)) return error = hresult("Creating the shared texture", hr), releaseSlots(), false;
            ComPtr<IDXGIResource1> resource;
            hr = s.texture.As(&resource);
            if (SUCCEEDED(hr))
                hr = resource->CreateSharedHandle(nullptr, DXGI_SHARED_RESOURCE_READ | DXGI_SHARED_RESOURCE_WRITE,
                                                  nullptr, &s.handle);
            if (FAILED(hr)) return error = hresult("Sharing the texture", hr), releaseSlots(), false;
            hr = device->CreateShaderResourceView(s.texture.Get(), nullptr, &s.view);
            if (FAILED(hr)) return error = hresult("CreateShaderResourceView", hr), releaseSlots(), false;
        }
        width = w;
        height = h;
        return true;
    }

    // ---- Publisher thread ----

    void publish() {
        std::unique_lock g(lock);
        while (true) {
            wake.wait_for(g, std::chrono::milliseconds(250), [this] { return quit || !queue.empty(); });
            if (quit) break;
            if (queue.empty()) {
                // Nothing to send, but an output switched off must still go away.
                bool off = spoutOpen && (!spoutMeter.wanted || spoutName != spoutOpenName);
                g.unlock();
                if (off) closeSpout();
                g.lock();
                continue;
            }
            Frame frame = queue.front();
            queue.pop_front();
            slots[frame.slot].state = Slot::Publishing;
            bool spoutWanted = spoutMeter.wanted, ndiWanted = ndiMeter.wanted;
            std::string name = spoutName;
            uint32_t version = spoutVersion;
            int maxWidth = ndiMaxWidth;
            g.unlock();

            if (waitForFence(frame.value)) {
                auto& s = slots[frame.slot];
                if (spoutWanted) sendSpout(s.texture.Get(), name, version);
                else if (spoutOpen) closeSpout();
                if (ndiWanted) readForNdi(s.view.Get(), maxWidth);
                // The slot is handed back to the game below, so the copies out of it have to be finished.
                finishGpu();
            }

            g.lock();
            slots[frame.slot].state = Slot::Free;
            idle.notify_all();
        }
        g.unlock();
        closeSpout();
    }

    bool waitForFence(uint64_t value) {
        // A game at a few frames a second hands frames over long before they are finished.
        auto until = Clock::now() + LOST_AFTER;
        bool asked = false;
        while (fence->GetCompletedValue() < value) {
            if (quit || resizing || Clock::now() > until || device->GetDeviceRemovedReason() != S_OK) {
                if (!quit && !resizing) lost++;
                return false;
            }
            if (!asked && FAILED(fence->SetEventOnCompletion(value, fenceEvent))) return false;
            asked = true;
            // The event can still be an earlier frame's, so only the fence says whether this one is done.
            WaitForSingleObject(fenceEvent, 50);
        }
        lost = 0;
        return true;
    }

    ComPtr<ID3D11Query> doneQuery;
    void finishGpu() {
        if (!doneQuery) {
            D3D11_QUERY_DESC desc{D3D11_QUERY_EVENT, 0};
            if (FAILED(device->CreateQuery(&desc, &doneQuery))) return;
        }
        context->End(doneQuery.Get());
        BOOL done = FALSE;
        auto until = Clock::now() + LOST_AFTER;
        // GetData sends the query off itself. A Flush right after Spout's own was swallowed, and the query never ended.
        while (context->GetData(doneQuery.Get(), &done, sizeof(done), 0) == S_FALSE && !quit &&
               Clock::now() < until)
            std::this_thread::sleep_for(std::chrono::microseconds(200));
    }

    void closeSpout() {
        if (!spoutOpen) return;
        spout.ReleaseSender();
        spoutOpen = false;
    }

    Clock::time_point spoutRetry{};
    void sendSpout(ID3D11Texture2D* texture, const std::string& name, uint32_t version) {
        if (spoutOpen && (name != spoutOpenName || version != spoutSeen)) closeSpout();
        if (!spoutOpen) {
            if (Clock::now() < spoutRetry) return;
            if (!spout.OpenDirectX11(device.Get()) || !spout.SetSenderName(name.c_str())) {
                spoutRetry = Clock::now() + RETRY_AFTER;
                std::lock_guard g(lock);
                spoutMeter.error = "Spout could not start";
                return;
            }
            spoutOpen = true;
            spoutOpenName = name;
            spoutSeen = version;
        }
        bool ok = spout.SendTexture(texture) && spout.IsInitialized();
        std::string published = ok ? spout.GetName() : "";
        if (!ok) {
            closeSpout();
            spoutRetry = Clock::now() + RETRY_AFTER;
        }
        std::lock_guard g(lock);
        if (version != spoutVersion) return;  // Changed meanwhile: this frame says nothing about the new sender.
        if (ok) spoutMeter.delivered(spout.GetWidth(), spout.GetHeight(), published);
        else spoutMeter.error = "Spout rejected the frame; retrying";
    }

    bool prepareUyvy(int w, int h, std::string& error) {
        HRESULT hr;
        if (!uyvyShader) {
            ComPtr<ID3DBlob> code, log;
            hr = D3DCompile(UYVY_SHADER, strlen(UYVY_SHADER), "uyvy", nullptr, nullptr, "main", "cs_5_0", 0, 0, &code,
                            &log);
            if (FAILED(hr)) return error = hresult("Compiling the NDI converter", hr), false;
            hr = device->CreateComputeShader(code->GetBufferPointer(), code->GetBufferSize(), nullptr, &uyvyShader);
            if (FAILED(hr)) return error = hresult("CreateComputeShader", hr), false;
            D3D11_SAMPLER_DESC sd{};
            sd.Filter = D3D11_FILTER_MIN_MAG_LINEAR_MIP_POINT;
            sd.AddressU = sd.AddressV = sd.AddressW = D3D11_TEXTURE_ADDRESS_CLAMP;
            device->CreateSamplerState(&sd, &sampler);
            D3D11_BUFFER_DESC bd{16, D3D11_USAGE_DEFAULT, D3D11_BIND_CONSTANT_BUFFER, 0, 0, 0};
            device->CreateBuffer(&bd, nullptr, &uyvySize);
        }
        if (uyvyWidth == w && uyvyHeight == h && uyvy) return true;
        uyvy.Reset();
        uyvyTarget.Reset();
        D3D11_TEXTURE2D_DESC desc{};
        desc.Width = w / 2;
        desc.Height = h;
        desc.MipLevels = desc.ArraySize = 1;
        desc.Format = DXGI_FORMAT_R8G8B8A8_UNORM;
        desc.SampleDesc.Count = 1;
        desc.BindFlags = D3D11_BIND_UNORDERED_ACCESS;
        if (FAILED(hr = device->CreateTexture2D(&desc, nullptr, &uyvy)) ||
            FAILED(hr = device->CreateUnorderedAccessView(uyvy.Get(), nullptr, &uyvyTarget)))
            return error = hresult("Creating the NDI texture", hr), false;
        float size[4] = {1.0f / w, 1.0f / h, 0, 0};
        context->UpdateSubresource(uyvySize.Get(), 0, nullptr, size, 0, 0);
        uyvyWidth = w;
        uyvyHeight = h;
        return true;
    }

    void readForNdi(ID3D11ShaderResourceView* source, int maxWidth) {
        int w = width, h = height;
        if (maxWidth > 0 && w > maxWidth) {
            h = int(int64_t(h) * maxWidth / w);
            w = maxWidth;
        }
        w &= ~1;
        h &= ~1;

        Readback* read = nullptr;
        {
            std::lock_guard g(lock);
            // Evenly spaced at the chosen rate. A game that is a little late does not lose its turn.
            auto now = Clock::now();
            auto period = std::chrono::duration_cast<Clock::duration>(std::chrono::duration<double>(1.0 / ndiFps));
            if (now + period / 8 < ndiDue) return;
            ndiDue = std::max(ndiDue + period, now - period / 2);
            for (auto& r : reads)
                if (r.state == Read::Free) read = &r;
            // NDI is still busy with earlier frames. This one is left out; Spout and the game go on at full speed.
            if (!read) return;
        }
        std::string error;
        bool ok = prepareUyvy(w, h, error);
        if (ok && (!read->texture || read->width != w || read->height != h)) {
            D3D11_TEXTURE2D_DESC desc{};
            desc.Width = w / 2;
            desc.Height = h;
            desc.MipLevels = desc.ArraySize = 1;
            desc.Format = DXGI_FORMAT_R8G8B8A8_UNORM;
            desc.SampleDesc.Count = 1;
            desc.Usage = D3D11_USAGE_STAGING;
            desc.CPUAccessFlags = D3D11_CPU_ACCESS_READ;
            read->texture.Reset();
            HRESULT hr = device->CreateTexture2D(&desc, nullptr, &read->texture);
            if (FAILED(hr)) error = hresult("Creating the NDI readback", hr), ok = false;
            read->width = w;
            read->height = h;
        }
        if (!ok) {
            std::lock_guard g(lock);
            ndiMeter.error = error;
            return;
        }
        context->CSSetShader(uyvyShader.Get(), nullptr, 0);
        context->CSSetShaderResources(0, 1, &source);
        context->CSSetSamplers(0, 1, sampler.GetAddressOf());
        context->CSSetConstantBuffers(0, 1, uyvySize.GetAddressOf());
        context->CSSetUnorderedAccessViews(0, 1, uyvyTarget.GetAddressOf(), nullptr);
        context->Dispatch((w / 2 + 7) / 8, (h + 7) / 8, 1);
        ID3D11ShaderResourceView* noView = nullptr;
        ID3D11UnorderedAccessView* noTarget = nullptr;
        context->CSSetShaderResources(0, 1, &noView);
        context->CSSetUnorderedAccessViews(0, 1, &noTarget, nullptr);
        context->CopyResource(read->texture.Get(), uyvy.Get());
        {
            std::lock_guard g(lock);
            read->state = Read::Copied;
            read->order = ++readOrder;
        }
        readReady.notify_one();
    }

    // ---- NDI thread ----

    void sendNdi() {
        ndi::Runtime runtime;
        void* sender = nullptr;
        uint32_t seen = 0;
        std::string name;
        Readback* inFlight = nullptr;  // mapped, and still being read by NDI until the next send
        Clock::time_point retry{}, sent{};
        ndi::VideoFrame frame{};

        auto flush = [&] {
            if (sender) runtime.sendVideoAsync(sender, nullptr);  // returns once NDI is done with the last frame
            if (inFlight) {
                context->Unmap(inFlight->texture.Get(), 0);
                std::lock_guard g(lock);
                inFlight->state = Read::Free;
                inFlight = nullptr;
            }
        };
        auto shut = [&] {
            flush();
            if (sender) runtime.sendDestroy(sender);
            sender = nullptr;
        };

        std::unique_lock g(lock);
        while (!quit) {
            Readback* next = nullptr;
            for (auto& r : reads)
                if (r.state == Read::Copied && (!next || r.order < next->order)) next = &r;
            bool wanted = ndiMeter.wanted;
            uint32_t version = ndiVersion;
            std::string wantedName = ndiName;
            int fps = ndiFps;

            if (sender && (!wanted || version != seen)) {
                g.unlock();
                shut();
                g.lock();
                continue;
            }
            if (!wanted) {
                if (next) next->state = Read::Free;
                else readReady.wait_for(g, std::chrono::milliseconds(250));
                continue;
            }
            if (!sender) {
                if (Clock::now() < retry) {
                    if (next) next->state = Read::Free;
                    readReady.wait_for(g, std::chrono::milliseconds(100));
                    continue;
                }
                g.unlock();
                std::string error;
                if (runtime.load(error)) {
                    ndi::SendCreate create{wantedName.c_str(), nullptr, false, false};
                    sender = runtime.sendCreate(&create);
                    if (!sender) error = "NDI refused the sender name (already in use?)";
                }
                g.lock();
                if (!sender) {
                    ndiMeter.error = error;
                    retry = Clock::now() + RETRY_AFTER;
                    continue;
                }
                seen = version;
                name = wantedName;
                continue;
            }
            if (!next) {
                readReady.wait_for(g, std::chrono::milliseconds(100));
                if (inFlight && Clock::now() - sent > REPEAT_AFTER) {
                    // The game stands still. Whoever watches keeps a picture, and gets one when joining now.
                    g.unlock();
                    runtime.sendVideoAsync(sender, &frame);
                    sent = Clock::now();
                    int connections = runtime.sendConnections(sender, 0);
                    g.lock();
                    if (version == ndiVersion) ndiMeter.receivers = connections;
                }
                continue;
            }
            next->state = Read::Sending;
            g.unlock();

            D3D11_MAPPED_SUBRESOURCE map{};
            HRESULT hr;
            // Without waiting inside Map: that would hold the device for the publisher thread too.
            auto until = Clock::now() + LOST_AFTER;
            while ((hr = context->Map(next->texture.Get(), 0, D3D11_MAP_READ, D3D11_MAP_FLAG_DO_NOT_WAIT, &map)) ==
                       DXGI_ERROR_WAS_STILL_DRAWING && !quit &&
                   Clock::now() < until)
                std::this_thread::sleep_for(std::chrono::microseconds(300));
            if (SUCCEEDED(hr)) {
                frame = {};
                frame.xres = next->width;
                frame.yres = next->height;
                frame.fourCC = ndi::FOURCC_UYVY;
                frame.frameRateN = fps * 1000;
                frame.frameRateD = 1000;
                frame.aspect = float(next->width) / float(next->height);
                frame.frameFormat = 1;
                frame.timecode = ndi::TIMECODE_SYNTHESIZE;
                frame.data = (uint8_t*)map.pData;
                frame.lineStride = int(map.RowPitch);
                runtime.sendVideoAsync(sender, &frame);
                sent = Clock::now();
                int connections = runtime.sendConnections(sender, 0);
                if (inFlight) context->Unmap(inFlight->texture.Get(), 0);
                g.lock();
                if (inFlight) inFlight->state = Read::Free;
                inFlight = next;
                if (version == ndiVersion) {
                    ndiMeter.delivered(next->width, next->height, name);
                    ndiMeter.receivers = connections;
                }
            } else {
                g.lock();
                next->state = Read::Free;
                ndiMeter.error = hresult("Reading the frame back for NDI", hr);
            }
        }
        g.unlock();
        shut();
    }
};

int32_t s360_abi() { return S360_ABI; }

S360Context* s360_create(const uint8_t* luid, char* error, int32_t errorSize) {
    auto* ctx = new S360Context();
    std::string text;
    if (!ctx->open(luid, text)) {
        copyText(error, errorSize, text);
        delete ctx;
        return nullptr;
    }
    return ctx;
}

void s360_destroy(S360Context* ctx) { delete ctx; }

int32_t s360_configure(S360Context* ctx, int32_t width, int32_t height, char* error, int32_t errorSize) {
    std::string text;
    if (ctx->configure(width, height, text)) return 1;
    copyText(error, errorSize, text);
    return 0;
}

uint64_t s360_texture_handle(S360Context* ctx, int32_t slot) {
    return slot >= 0 && slot < S360_SLOTS ? (uint64_t)ctx->slots[slot].handle : 0;
}

uint64_t s360_fence_handle(S360Context* ctx) { return (uint64_t)ctx->fenceHandle; }

int32_t s360_acquire(S360Context* ctx) {
    std::lock_guard g(ctx->lock);
    for (int i = 0; i < S360_SLOTS; i++)
        if (ctx->slots[i].texture && ctx->slots[i].state == S360Context::Slot::Free) {
            ctx->slots[i].state = S360Context::Slot::Rendering;
            return i;
        }
    ctx->dropped++;
    return -1;
}

void s360_submit(S360Context* ctx, int32_t slot, uint64_t value) {
    if (slot < 0 || slot >= S360_SLOTS) return;
    {
        std::lock_guard g(ctx->lock);
        ctx->slots[slot].state = S360Context::Slot::Queued;
        ctx->queue.push_back({slot, value});
        ctx->submitted++;
    }
    ctx->wake.notify_one();
}

void s360_cancel(S360Context* ctx, int32_t slot) {
    if (slot < 0 || slot >= S360_SLOTS) return;
    std::lock_guard g(ctx->lock);
    ctx->slots[slot].state = S360Context::Slot::Free;
}

void s360_set_spout(S360Context* ctx, int32_t enabled, const char* name) {
    {
        std::lock_guard g(ctx->lock);
        if (ctx->spoutMeter.wanted == (enabled != 0) && ctx->spoutName == name) return;
        ctx->spoutMeter.wanted = enabled != 0;
        ctx->spoutMeter.reset();
        ctx->spoutMeter.name = ctx->spoutName = name;
        ctx->spoutVersion++;
    }
    ctx->wake.notify_one();
}

void s360_set_ndi(S360Context* ctx, int32_t enabled, const char* name, int32_t maxWidth, int32_t fps) {
    {
        std::lock_guard g(ctx->lock);
        ctx->ndiMaxWidth = maxWidth;
        ctx->ndiFps = std::max(1, fps);
        if (ctx->ndiMeter.wanted == (enabled != 0) && ctx->ndiName == name) return;
        ctx->ndiMeter.wanted = enabled != 0;
        ctx->ndiMeter.reset();
        ctx->ndiMeter.name = ctx->ndiName = name;
        ctx->ndiVersion++;
    }
    ctx->readReady.notify_one();
}

void s360_stats(S360Context* ctx, S360Stats* out) {
    std::lock_guard g(ctx->lock);
    out->submitted = ctx->submitted;
    out->dropped = ctx->dropped;
    ctx->spoutMeter.write(out->spout);
    ctx->ndiMeter.write(out->ndi);
}

int32_t s360_healthy(S360Context* ctx) { return ctx->lost < 2 && ctx->device->GetDeviceRemovedReason() == S_OK; }
