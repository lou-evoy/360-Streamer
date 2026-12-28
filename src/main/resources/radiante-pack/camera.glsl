#ifndef S360_CAMERA_GLSL
#define S360_CAMERA_GLSL

// Added by 360 Streamer: one camera ray per pixel all around, in place of the pinhole camera's.
//
// The game's projection matrix carries the choice in two elements a projection leaves at zero, so it can change from
// one frame to the next, and last frame's matrix still says what last frame was. View space here is Radiante's own:
// +Z ahead. Which way its x and y run on screen is read from the matrix.

const float S360_PI = 3.14159265358979;

// 0 the ordinary camera, 1 equirectangular, 2 fisheye around the view's up axis, its front at the bottom.
int s360Mode(mat4 P) { return int(abs(P[0][3]) * 10000.0 + 0.5); }

float s360HalfAngle(mat4 P) { return abs(P[1][3]) * 10000.0 * 0.5; }

vec2 s360Signs(mat4 P) { return vec2(P[0][0] * P[2][3] < 0.0 ? -1.0 : 1.0, P[1][1] * P[2][3] < 0.0 ? -1.0 : 1.0); }

vec3 s360ViewDirection(mat4 P, vec2 ndc) {
    vec2 signs = s360Signs(P);
    if (s360Mode(P) == 1) {
        float longitude = ndc.x * S360_PI;
        float latitude = ndc.y * S360_PI * 0.5;
        return vec3(signs.x * sin(longitude) * cos(latitude), signs.y * sin(latitude), cos(longitude) * cos(latitude));
    }
    float r = length(ndc);
    float angle = min(r * s360HalfAngle(P), S360_PI);
    vec2 around = r > 1e-6 ? ndc / r : vec2(0.0);
    return vec3(signs.x * sin(angle) * around.x, signs.y * cos(angle), -sin(angle) * around.y);
}

vec2 s360Ndc(mat4 P, vec3 view) {
    vec2 signs = s360Signs(P);
    vec3 d = view / max(length(view), 1e-6);
    float up = clamp(d.y * signs.y, -1.0, 1.0);
    if (s360Mode(P) == 1) { return vec2(atan(d.x * signs.x, d.z) / S360_PI, asin(up) / (S360_PI * 0.5)); }
    vec2 around = vec2(d.x * signs.x, -d.z);
    float flatLength = length(around);
    return flatLength > 1e-6 ? around / flatLength * (acos(up) / max(s360HalfAngle(P), 1e-3)) : vec2(0.0);
}

// Clip coordinates; all around, everything is in front of the camera and w is 1.
vec4 s360Clip(mat4 P, mat4 V, vec4 position) {
    vec4 view = V * position;
    if (s360Mode(P) == 0) { return P * view; }
    return vec4(s360Ndc(P, view.xyz), 0.5, 1.0);
}

float s360ClipW(mat4 P, mat4 V, vec4 position) { return s360Mode(P) == 0 ? (P * (V * position)).w : 1.0; }

// Depth along the view for the ordinary camera; all around there is no one direction, and it is the distance.
float s360Depth(mat4 P, vec3 view) { return s360Mode(P) == 0 ? view.z : length(view); }

// For the width of a pixel's cone: its tangent times the pixels across is what is asked for.
float s360FovX(mat4 P, float pinhole) {
    int mode = s360Mode(P);
    return mode == 0 ? pinhole : 2.0 * atan(mode == 1 ? S360_PI : s360HalfAngle(P));
}

float s360FovY(mat4 P, float pinhole) {
    int mode = s360Mode(P);
    return mode == 0 ? pinhole : 2.0 * atan(mode == 1 ? S360_PI * 0.5 : s360HalfAngle(P));
}

vec2 s360Motion(mat4 P, mat4 V, vec2 pixelCenter, vec2 size, vec4 position) {
    vec4 previous = s360Clip(P, V, position);
    vec2 motion = (previous.xy / previous.w * 0.5 + 0.5) * size - pixelCenter;
    // The left and right edges of an equirectangular picture are the same place.
    if (s360Mode(P) == 1) { motion.x -= size.x * round(motion.x / size.x); }
    return motion;
}

#endif
