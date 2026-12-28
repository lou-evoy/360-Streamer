// Plays the game's part with a second D3D11 device: opens the shared textures and fence, paints frames, and checks what
// comes out of Spout and NDI on the other side. Usage: s360_test [width height]
// Or plays a game in trouble in front of one receiver that stays: s360_test trouble
// Or takes one picture from a running sender: s360_test receive spout|ndi <name> <file.ppm>
#include <d3d11_4.h>
#include <wrl/client.h>
#include <cstdio>
#include <cstdlib>
#include <cstring>
#include <atomic>
#include <chrono>
#include <deque>
#include <string>
#include <thread>
#include <vector>
#include "s360.h"
#include "ndi_runtime.h"
#include "SpoutDX.h"

using Microsoft::WRL::ComPtr;
using namespace std::chrono_literals;

static int failures = 0;
static void check(bool ok, const char* what) {
    printf("%s  %s\n", ok ? "PASS" : "FAIL", what);
    fflush(stdout);
    if (!ok) failures++;
}

struct Game {
    ComPtr<ID3D11Device5> device;
    ComPtr<ID3D11DeviceContext4> context;
    ComPtr<ID3D11Fence> fence;
    ComPtr<ID3D11RenderTargetView> targets[S360_SLOTS];
    uint64_t value = 0;

    bool open(S360Context* s) {
        ComPtr<ID3D11Device> d;
        ComPtr<ID3D11DeviceContext> c;
        if (!device) {
            D3D_FEATURE_LEVEL level = D3D_FEATURE_LEVEL_11_1;
            if (FAILED(D3D11CreateDevice(nullptr, D3D_DRIVER_TYPE_HARDWARE, nullptr, 0, &level, 1, D3D11_SDK_VERSION, &d,
                                         nullptr, &c)))
                return false;
            d.As(&device);
            c.As(&context);
            if (FAILED(device->OpenSharedFence((HANDLE)s360_fence_handle(s), IID_PPV_ARGS(&fence)))) return false;
        }
        for (int i = 0; i < S360_SLOTS; i++) {
            ComPtr<ID3D11Texture2D> t;
            if (FAILED(device->OpenSharedResource1((HANDLE)s360_texture_handle(s, i), IID_PPV_ARGS(&t)))) return false;
            targets[i].Reset();
            if (FAILED(device->CreateRenderTargetView(t.Get(), nullptr, &targets[i]))) return false;
        }
        return true;
    }

    bool frame(S360Context* s, const float* rgba) {
        int slot = s360_acquire(s);
        if (slot < 0) return false;
        context->ClearRenderTargetView(targets[slot].Get(), rgba);
        context->Signal(fence.Get(), ++value);
        context->Flush();
        s360_submit(s, slot, value);
        return true;
    }
};

// Just enough of NDI's receiving side for the check.
struct FindCreate { bool local; const char* groups; const char* extra; };
struct Source { const char* name; const char* url; };
struct RecvCreate { Source source; int colour; int bandwidth; bool fields; const char* name; };

static int save(const char* path, const unsigned char* bgra, int w, int h, int stride) {
    FILE* f = fopen(path, "wb");
    if (!f) return 1;
    fprintf(f, "P6 %d %d 255\n", w, h);
    std::vector<unsigned char> row(size_t(w) * 3);
    for (int y = 0; y < h; y++) {
        const unsigned char* p = bgra + size_t(y) * stride;
        for (int x = 0; x < w; x++) row[x * 3] = p[x * 4 + 2], row[x * 3 + 1] = p[x * 4 + 1], row[x * 3 + 2] = p[x * 4];
        fwrite(row.data(), 1, row.size(), f);
    }
    fclose(f);
    printf("received %dx%d\n", w, h);
    return 0;
}

static int receiveSpout(const char* name, const char* path) {
    spoutDX receiver;
    receiver.OpenDirectX11();
    receiver.SetReceiverName(name);
    std::vector<unsigned char> image;
    int fresh = 0;
    for (int i = 0; i < 600; i++) {
        std::this_thread::sleep_for(16ms);
        unsigned w = receiver.GetSenderWidth(), h = receiver.GetSenderHeight();
        if (!receiver.ReceiveImage(image.empty() ? nullptr : image.data(), w, h, false)) continue;
        if (receiver.IsUpdated()) image.assign(size_t(receiver.GetSenderWidth()) * receiver.GetSenderHeight() * 4, 0), fresh = 0;
        else if (++fresh > 10) {
            // ReceiveImage hands over the texture's own order; an RGBA sender has red first.
            if (receiver.GetSenderFormat() == DXGI_FORMAT_R8G8B8A8_UNORM)
                for (size_t p = 0; p < image.size(); p += 4) std::swap(image[p], image[p + 2]);
            return save(path, image.data(), w, h, w * 4);
        }
    }
    return printf("no picture from Spout sender '%s'\n", name), 1;
}

static int receiveNdi(const char* name, const char* path) {
    ndi::Runtime runtime;
    std::string why;
    if (!runtime.load(why)) return printf("%s\n", why.c_str()), 1;
    auto m = runtime.module;
    auto findCreate = (void* (*)(const FindCreate*))GetProcAddress(m, "NDIlib_find_create_v2");
    auto findSources = (const Source* (*)(void*, uint32_t*))GetProcAddress(m, "NDIlib_find_get_current_sources");
    auto recvCreate = (void* (*)(const RecvCreate*))GetProcAddress(m, "NDIlib_recv_create_v3");
    auto capture = (int (*)(void*, ndi::VideoFrame*, void*, void*, uint32_t))GetProcAddress(m, "NDIlib_recv_capture_v2");
    FindCreate fc{true, nullptr, nullptr};
    void* find = findCreate(&fc);
    std::string wanted = std::string("(") + name + ")";
    void* recv = nullptr;
    auto end = std::chrono::steady_clock::now() + 15s;
    while (std::chrono::steady_clock::now() < end) {
        if (!recv) {
            uint32_t n = 0;
            const Source* list = findSources(find, &n);
            for (uint32_t i = 0; i < n && !recv; i++)
                if (strstr(list[i].name, wanted.c_str())) {
                    RecvCreate rc{list[i], 0, 100, true, nullptr};
                    recv = recvCreate(&rc);
                }
            std::this_thread::sleep_for(50ms);
            continue;
        }
        ndi::VideoFrame f{};
        if (capture(recv, &f, nullptr, nullptr, 500) == 1) return save(path, f.data, f.xres, f.yres, f.lineStride);
    }
    return printf("no picture from NDI source '%s'\n", name), 1;
}

// A receiver that is never restarted, like the one in a program at the other end.
struct Watcher {
    std::atomic<int> pictures{0};
    std::atomic<bool> quit{false};
    std::thread thread;
    explicit Watcher(const char* name) : thread([this, wanted = std::string("(") + name + ")"] { watch(wanted); }) {}
    ~Watcher() { quit = true; thread.join(); }

    void watch(const std::string& wanted) {
        ndi::Runtime runtime;
        std::string why;
        if (!runtime.load(why)) return;
        auto m = runtime.module;
        auto findCreate = (void* (*)(const FindCreate*))GetProcAddress(m, "NDIlib_find_create_v2");
        auto findSources = (const Source* (*)(void*, uint32_t*))GetProcAddress(m, "NDIlib_find_get_current_sources");
        auto recvCreate = (void* (*)(const RecvCreate*))GetProcAddress(m, "NDIlib_recv_create_v3");
        auto capture = (int (*)(void*, ndi::VideoFrame*, void*, void*, uint32_t))GetProcAddress(m, "NDIlib_recv_capture_v2");
        auto freeVideo = (void (*)(void*, const ndi::VideoFrame*))GetProcAddress(m, "NDIlib_recv_free_video_v2");
        auto recvDestroy = (void (*)(void*))GetProcAddress(m, "NDIlib_recv_destroy");
        FindCreate fc{true, nullptr, nullptr};
        void* find = findCreate(&fc);
        void* recv = nullptr;
        while (!quit) {
            if (!recv) {
                uint32_t n = 0;
                const Source* list = findSources(find, &n);
                for (uint32_t i = 0; i < n && !recv; i++)
                    if (strstr(list[i].name, wanted.c_str())) {
                        RecvCreate rc{list[i], 0, 100, true, nullptr};
                        recv = recvCreate(&rc);
                    }
                std::this_thread::sleep_for(50ms);
                continue;
            }
            ndi::VideoFrame f{};
            if (capture(recv, &f, nullptr, nullptr, 100) == 1) freeVideo(recv, &f), pictures++;
        }
        if (recv) recvDestroy(recv);
    }
};

static int trouble() {
    const char* name = "s360-trouble";
    const float colour[4] = {0.8f, 0.4f, 0.2f, 1.0f};
    char error[256] = "";
    S360Context* s = s360_create(nullptr, error, sizeof(error));
    if (!s || !s360_configure(s, 2048, 2048, error, sizeof(error))) return printf("%s\n", error), 1;
    Game game;
    if (!game.open(s)) return printf("the game side did not open\n"), 1;
    s360_set_ndi(s, 1, name, 4096, 60);
    Watcher watcher(name);

    // Frames every `pace`, which the graphics card finishes `late` after they were handed over.
    struct Due { std::chrono::steady_clock::time_point at; uint64_t value; };
    std::deque<Due> due;
    auto play = [&](std::chrono::milliseconds pace, std::chrono::milliseconds late, std::chrono::milliseconds time) {
        int before = watcher.pictures;
        auto end = std::chrono::steady_clock::now() + time;
        auto next = std::chrono::steady_clock::now();
        while (std::chrono::steady_clock::now() < end) {
            auto now = std::chrono::steady_clock::now();
            if (now >= next) {
                next = now + pace;
                int slot = s360_acquire(s);
                if (slot >= 0) {
                    game.context->ClearRenderTargetView(game.targets[slot].Get(), colour);
                    game.context->Flush();
                    s360_submit(s, slot, ++game.value);
                    due.push_back({now + late, game.value});
                }
            }
            while (!due.empty() && due.front().at <= now) {
                game.context->Signal(game.fence.Get(), due.front().value);
                game.context->Flush();
                due.pop_front();
            }
            std::this_thread::sleep_for(1ms);
        }
        S360Stats stats{};
        s360_stats(s, &stats);
        printf("      [ndi state %d, %.0f fps, %llu frames, %d receivers; submitted %llu, dropped %llu, fence %llu of %llu] %s\n",
               stats.ndi.state, stats.ndi.fps, stats.ndi.frames, stats.ndi.receivers, stats.submitted, stats.dropped,
               game.fence->GetCompletedValue(), game.value, stats.ndi.error);
        fflush(stdout);
        return watcher.pictures - before;
    };
    play(16ms, 5ms, 4000ms);
    int n = play(16ms, 5ms, 2000ms);
    printf("      %d pictures in 2 s at full speed\n", n);
    check(n > 80, "a connected receiver gets the stream");
    n = play(250ms, 800ms, 6000ms);
    printf("      %d pictures in 6 s at 4 fps, each finished 0.8 s late\n", n);
    check(n >= 8, "a very slow game still streams");
    play(16ms, 5ms, 1000ms);
    n = play(16ms, 5ms, 2000ms);
    check(n > 80, "back to full speed after it");
    for (int i = 0; i < 4; i++) {
        s360_set_ndi(s, 0, name, 4096, 60);
        play(16ms, 5ms, std::chrono::milliseconds(30 + 200 * i));
        s360_set_ndi(s, 1, name, 4096, 60);
        play(16ms, 5ms, 2500ms);
        n = play(16ms, 5ms, 1000ms);
        printf("      %d pictures in 1 s after switching off for %d ms\n", n, 30 + 200 * i);
        check(n > 40, "the same receiver is served again after off and on");
    }
    n = watcher.pictures;
    std::this_thread::sleep_for(4000ms);
    printf("      %d pictures while the game stood still for 4 s\n", watcher.pictures - n);
    check(watcher.pictures > n, "the last picture is repeated while the game stands still");
    // The graphics card loses frames for good.
    n = play(100ms, 60000ms, 10000ms);
    due.clear();
    check(!s360_healthy(s), "a graphics card that never finishes is noticed");
    s360_destroy(s);
    printf("%s\n", failures ? "FAILED" : "ALL PASSED");
    return failures ? 1 : 0;
}

int main(int argc, char** argv) {
    if (argc == 2 && !strcmp(argv[1], "trouble")) return trouble();
    if (argc == 5 && !strcmp(argv[1], "receive"))
        return !strcmp(argv[2], "ndi") ? receiveNdi(argv[3], argv[4]) : receiveSpout(argv[3], argv[4]);
    int w = argc > 2 ? atoi(argv[1]) : 4096, h = argc > 2 ? atoi(argv[2]) : 4096;
    char error[256] = "";
    S360Context* s = s360_create(nullptr, error, sizeof(error));
    check(s != nullptr, "create");
    if (!s) return printf("%s\n", error), 1;
    check(s360_configure(s, w, h, error, sizeof(error)) != 0, "configure");
    Game game;
    check(game.open(s), "game side opens the shared textures and fence");

    S360Stats stats{};
    s360_stats(s, &stats);
    check(stats.spout.state == S360_OFF && stats.ndi.state == S360_OFF, "outputs start off");
    s360_set_spout(s, 1, "s360-test");
    s360_set_ndi(s, 1, "s360-test", 4096, 60);
    s360_stats(s, &stats);
    check(stats.spout.state == S360_STARTING, "enabled without frames reads as starting, not live");

    const float colour[4] = {0.8f, 0.4f, 0.2f, 1.0f};
    std::atomic<bool> run{true};
    auto loop = [&](std::chrono::microseconds pace, std::chrono::milliseconds time) {
        auto end = std::chrono::steady_clock::now() + time;
        while (std::chrono::steady_clock::now() < end) {
            game.frame(s, colour);
            std::this_thread::sleep_for(pace);
        }
    };
    loop(8ms, 2000ms);

    s360_stats(s, &stats);
    printf("      spout: state %d %dx%d %.1f fps '%s' %s\n", stats.spout.state, stats.spout.width, stats.spout.height,
           stats.spout.fps, stats.spout.name, stats.spout.error);
    printf("      ndi:   state %d %dx%d %.1f fps, %d receivers '%s' %s\n", stats.ndi.state, stats.ndi.width,
           stats.ndi.height, stats.ndi.fps, stats.ndi.receivers, stats.ndi.name, stats.ndi.error);
    printf("      submitted %llu dropped %llu\n", stats.submitted, stats.dropped);
    check(stats.spout.state == S360_LIVE && stats.spout.width == w && stats.spout.height == h, "spout live at full size");
    check(stats.ndi.state == S360_LIVE, "ndi live");
    check(stats.dropped * 20 < stats.submitted, "hardly a frame is dropped");
    check(stats.ndi.fps > 50 && stats.ndi.fps < 64, "ndi keeps to its rate");

    {
        spoutDX receiver;
        receiver.OpenDirectX11();
        receiver.SetReceiverName("s360-test");
        std::vector<unsigned char> image;
        bool got = false;
        for (int i = 0; i < 60 && !got; i++) {
            game.frame(s, colour);
            std::this_thread::sleep_for(16ms);
            if (receiver.ReceiveImage(image.empty() ? nullptr : image.data(), w, h, false)) {
                if (receiver.IsUpdated()) image.assign(size_t(w) * h * 4, 0);
                else if (!image.empty() && image[size_t(w) * h * 2 + 1] != 0) got = true;
            }
        }
        check(got, "spout receiver gets a picture");
        if (got) {
            unsigned char* p = &image[(size_t(h) / 2 * w + w / 2) * 4];
            printf("      pixel %d %d %d %d (expect 204 102 51, either channel order)\n", p[0], p[1], p[2], p[3]);
            check(abs(p[1] - 102) <= 1 && abs(p[0] + p[2] - 255) <= 2, "spout colours survive");
        }
        receiver.ReleaseReceiver();
        receiver.CloseDirectX11();
    }

    ndi::Runtime runtime;
    std::string why;
    if (runtime.load(why)) {
        auto m = runtime.module;
        auto findCreate = (void* (*)(const FindCreate*))GetProcAddress(m, "NDIlib_find_create_v2");
        auto findSources = (const Source* (*)(void*, uint32_t*))GetProcAddress(m, "NDIlib_find_get_current_sources");
        auto recvCreate = (void* (*)(const RecvCreate*))GetProcAddress(m, "NDIlib_recv_create_v3");
        auto capture = (int (*)(void*, ndi::VideoFrame*, void*, void*, uint32_t))GetProcAddress(m, "NDIlib_recv_capture_v2");
        auto freeVideo = (void (*)(void*, const ndi::VideoFrame*))GetProcAddress(m, "NDIlib_recv_free_video_v2");
        auto recvDestroy = (void (*)(void*))GetProcAddress(m, "NDIlib_recv_destroy");
        FindCreate fc{true, nullptr, nullptr};
        void* find = findCreate(&fc);
        void* recv = nullptr;
        bool got = false;
        auto end = std::chrono::steady_clock::now() + 12s;
        while (std::chrono::steady_clock::now() < end && !got) {
            game.frame(s, colour);
            std::this_thread::sleep_for(16ms);
            if (!recv) {
                uint32_t n = 0;
                const Source* list = findSources(find, &n);
                for (uint32_t i = 0; i < n; i++)
                    if (strstr(list[i].name, "(s360-test)")) {
                        RecvCreate rc{list[i], 0, 100, true, nullptr};  // BGRX/BGRA, highest bandwidth
                        recv = recvCreate(&rc);
                    }
                continue;
            }
            ndi::VideoFrame f{};
            if (capture(recv, &f, nullptr, nullptr, 0) == 1) {
                unsigned char* p = f.data + size_t(f.yres / 2) * f.lineStride + size_t(f.xres / 2) * 4;
                printf("      ndi received %dx%d, BGR %d %d %d (expect 51 102 204)\n", f.xres, f.yres, p[0], p[1], p[2]);
                check(abs(p[0] - 51) <= 4 && abs(p[1] - 102) <= 4 && abs(p[2] - 204) <= 4, "ndi colours survive");
                freeVideo(recv, &f);
                got = true;
            }
        }
        check(got, "ndi receiver gets a picture");
        s360_stats(s, &stats);
        check(!got || stats.ndi.receivers >= 1, "ndi counts its receiver");
        if (recv) recvDestroy(recv);
    } else {
        printf("SKIP  ndi receive: %s\n", why.c_str());
    }

    std::this_thread::sleep_for(1800ms);
    s360_stats(s, &stats);
    check(stats.spout.state == S360_STALLED, "no frames for a while reads as stalled, not live");
    check(s360_configure(s, 1920, 960, error, sizeof(error)) && game.open(s), "resize");
    loop(8ms, 700ms);
    s360_stats(s, &stats);
    check(stats.spout.state == S360_LIVE && stats.spout.width == 1920 && stats.spout.height == 960,
          "spout follows the new size and recovers by itself");
    s360_set_ndi(s, 0, "s360-test", 4096, 60);
    s360_stats(s, &stats);
    auto before = stats.dropped;
    loop(8ms, 700ms);
    s360_stats(s, &stats);
    check(stats.dropped - before < 5, "spout alone keeps up as well");
    s360_set_spout(s, 1, "s360-renamed");
    loop(8ms, 700ms);
    s360_stats(s, &stats);
    check(stats.spout.state == S360_LIVE && !strcmp(stats.spout.name, "s360-renamed"), "rename while running");
    s360_set_spout(s, 0, "s360-renamed");
    std::this_thread::sleep_for(500ms);
    spoutDX list;
    std::string names;
    bool still = false;
    for (auto& n : list.GetSenderList()) still |= n.find("s360-") == 0;
    check(!still, "switched off, the sender is gone from the Spout list");
    s360_destroy(s);
    printf("%s\n", failures ? "FAILED" : "ALL PASSED");
    return failures ? 1 : 0;
}
