// 360 Streamer native output: takes finished frames from Minecraft on the GPU and publishes them over Spout and NDI.
//
// The game renders into one of a few D3D11 textures shared with its Vulkan or OpenGL device, then signals a shared
// fence. A worker thread here waits for that fence and publishes the frame, so the render thread never waits.
#pragma once
#include <stdint.h>

#ifdef S360_BUILD
#define S360_API extern "C" __declspec(dllexport)
#else
#define S360_API extern "C" __declspec(dllimport)
#endif

#define S360_ABI 2
#define S360_SLOTS 3

enum S360OutputState {
    S360_OFF = 0,       // not asked for
    S360_STARTING = 1,  // asked for, no frame delivered yet
    S360_LIVE = 2,      // frames are being delivered
    S360_STALLED = 3,   // was live, but nothing was delivered for a while
    S360_ERROR = 4      // failed; see the error text. Retried automatically.
};

struct S360OutputStats {
    int32_t state;
    int32_t receivers;  // NDI connections; -1 where it cannot be known (Spout)
    int32_t width, height;
    float fps;
    float pad;
    uint64_t frames;
    char name[256];     // the name actually published, which can differ from the one asked for
    char error[256];
};

struct S360Stats {
    uint64_t submitted;
    uint64_t dropped;   // no free slot: the outputs were still busy with earlier frames
    S360OutputStats spout;
    S360OutputStats ndi;
};

struct S360Context;

S360_API int32_t s360_abi();
// luid: the 8 bytes identifying the GPU the game runs on, or null for the default adapter.
S360_API S360Context* s360_create(const uint8_t* luid, char* error, int32_t errorSize);
S360_API void s360_destroy(S360Context* ctx);
// (Re)creates the shared textures. The caller must have let go of the previous ones.
S360_API int32_t s360_configure(S360Context* ctx, int32_t width, int32_t height, char* error, int32_t errorSize);
S360_API uint64_t s360_texture_handle(S360Context* ctx, int32_t slot);
S360_API uint64_t s360_fence_handle(S360Context* ctx);
// A slot free to render into, or -1 when all are busy (the frame is then counted as dropped).
S360_API int32_t s360_acquire(S360Context* ctx);
// The slot is being rendered; its fence will reach `value` when done.
S360_API void s360_submit(S360Context* ctx, int32_t slot, uint64_t value);
// Gives back an acquired slot that was not rendered.
S360_API void s360_cancel(S360Context* ctx, int32_t slot);
S360_API void s360_set_spout(S360Context* ctx, int32_t enabled, const char* name);
// maxWidth: frames wider than this are scaled down for NDI; 0 sends them as they are.
S360_API void s360_set_ndi(S360Context* ctx, int32_t enabled, const char* name, int32_t maxWidth, int32_t fps);
// 0 once the graphics connection is beyond repair and the context has to be made anew.
S360_API int32_t s360_healthy(S360Context* ctx);
S360_API void s360_stats(S360Context* ctx, S360Stats* out);
