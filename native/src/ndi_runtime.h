// The few NDI entry points used here, loaded from the NDI runtime installed on the machine. Nothing of NDI is bundled.
// NDI(R) is a registered trademark of Vizrt NDI AB. https://ndi.video
#pragma once
#include <windows.h>
#include <stdint.h>
#include <string>

namespace ndi {

struct SendCreate {
    const char* name;
    const char* groups;
    bool clockVideo;
    bool clockAudio;
};

struct VideoFrame {
    int xres, yres;
    uint32_t fourCC;
    int frameRateN, frameRateD;
    float aspect;
    int frameFormat;  // 1: progressive
    int64_t timecode;
    uint8_t* data;
    int lineStride;
    const char* metadata;
    int64_t timestamp;
};

constexpr uint32_t FOURCC_UYVY = 'U' | ('Y' << 8) | ('V' << 16) | (uint32_t('Y') << 24);
constexpr int64_t TIMECODE_SYNTHESIZE = INT64_MAX;

struct Runtime {
    HMODULE module = nullptr;
    bool (*initialize)() = nullptr;
    void* (*sendCreate)(const SendCreate*) = nullptr;
    void (*sendDestroy)(void*) = nullptr;
    void (*sendVideoAsync)(void*, const VideoFrame*) = nullptr;
    int (*sendConnections)(void*, uint32_t) = nullptr;

    bool load(std::string& error) {
        if (sendVideoAsync) return true;
        static const char* vars[] = {"NDI_RUNTIME_DIR_V6", "NDI_RUNTIME_DIR_V5", "NDI_RUNTIME_DIR_V4"};
        for (const char* var : vars) {
            char dir[MAX_PATH];
            DWORD length = GetEnvironmentVariableA(var, dir, MAX_PATH);
            if (length == 0 || length >= MAX_PATH) continue;
            std::string path = std::string(dir) + "\\Processing.NDI.Lib.x64.dll";
            module = LoadLibraryExA(path.c_str(), nullptr, LOAD_WITH_ALTERED_SEARCH_PATH);
            if (module) break;
        }
        if (!module) {
            error = "NDI runtime not found. Install NDI Tools from ndi.video/tools";
            return false;
        }
        initialize = (decltype(initialize))GetProcAddress(module, "NDIlib_initialize");
        sendCreate = (decltype(sendCreate))GetProcAddress(module, "NDIlib_send_create");
        sendDestroy = (decltype(sendDestroy))GetProcAddress(module, "NDIlib_send_destroy");
        sendConnections = (decltype(sendConnections))GetProcAddress(module, "NDIlib_send_get_no_connections");
        auto async = (decltype(sendVideoAsync))GetProcAddress(module, "NDIlib_send_send_video_async_v2");
        if (!initialize || !sendCreate || !sendDestroy || !sendConnections || !async) {
            error = "The installed NDI runtime is missing functions; update NDI Tools";
            return false;
        }
        if (!initialize()) {
            error = "NDI could not start on this CPU";
            return false;
        }
        sendVideoAsync = async;
        return true;
    }
};

}  // namespace ndi
