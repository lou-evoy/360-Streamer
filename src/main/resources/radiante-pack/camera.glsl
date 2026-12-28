#ifndef S360_CAMERA_GLSL
#define S360_CAMERA_GLSL

// Added by 360 Streamer: one camera ray per pixel all around, in place of the pinhole camera's.
//
// The picture has two parts: the surroundings, and in a strip after them (the higher rows) the player's own view for the
// game window, so that both come out of the same pass. The strip can be missing.
//
// The game's projection matrix carries all of it in elements a projection leaves at zero, so it can change from one
// frame to the next, and last frame's matrix still says what last frame was (compat/RadianteCompat.java writes them).
// View space here is Radiante's own: +Z ahead. Which way its x and y run on screen is read from the matrix. "Straight"
// directions below have x to the right, y up and z ahead.

const float S360_PI = 3.14159265358979;
const float S360_SCALE = 10000.0;

// Whether the pixel worked on is in the strip; what a point is looked up in last frame's picture by.
bool s360Window = false;

// 0 the ordinary camera, 1 equirectangular, 2 fisheye around the view's up axis, its front at the bottom.
int s360Mode(mat4 P) { return int(abs(P[0][3]) * S360_SCALE + 0.01); }

float s360HalfAngle(mat4 P) { return abs(P[1][3]) * S360_SCALE * 0.5; }

// The strip's share of the picture's height, and the share of its width that is used.
float s360StripHeight(mat4 P) { return abs(P[3][3]) * S360_SCALE; }
float s360StripWidth(mat4 P) { return max(fract(abs(P[0][3]) * S360_SCALE + 0.01) - 0.01, 0.001) * 2.0; }

vec2 s360Signs(mat4 P) { return vec2(P[0][0] * P[2][3] < 0.0 ? -1.0 : 1.0, P[1][1] * P[2][3] < 0.0 ? -1.0 : 1.0); }

// `at` runs from 0 to 1 over the whole picture.
bool s360InWindow(mat4 P, vec2 at) {
    float strip = s360StripHeight(P);
    return s360Mode(P) != 0 && strip > 0.0 && at.y >= 1.0 - strip;
}

// From a place in the whole picture to -1..1 over one part, and back.
vec2 s360ToPart(mat4 P, vec2 at, bool window) {
    float strip = s360StripHeight(P);
    return (window ? vec2(at.x / s360StripWidth(P), (at.y - 1.0 + strip) / strip) : vec2(at.x, at.y / (1.0 - strip))) * 2.0 - 1.0;
}
vec2 s360FromPart(mat4 P, vec2 part, bool window) {
    float strip = s360StripHeight(P);
    vec2 at = part * 0.5 + 0.5;
    return window ? vec2(at.x * s360StripWidth(P), 1.0 - strip + at.y * strip) : vec2(at.x, at.y * (1.0 - strip));
}

// Turns the player's view into the picture's surroundings, or back.
vec3 s360Turn(mat4 P, vec3 v, bool back) {
    vec3 axis = vec3(P[1][0], P[2][0], P[3][0]) * S360_SCALE;
    float w = sqrt(max(1.0 - dot(axis, axis), 0.0));
    if (back) { axis = -axis; }
    return v + 2.0 * cross(axis, cross(axis, v) + w * v);
}

// Pixels nobody sees: around the fisheye's circle and beside the player's view. A little is kept around both for the
// filters that look at neighbours.
bool s360Unused(mat4 P, vec2 ndc) {
    int mode = s360Mode(P);
    if (mode == 0) { return false; }
    vec2 at = ndc * 0.5 + 0.5;
    bool window = s360InWindow(P, at);
    vec2 part = s360ToPart(P, at, window);
    return window ? part.x > 1.02 : mode == 2 && length(part) > 1.015;
}

vec3 s360ViewDirection(mat4 P, vec2 ndc) {
    vec3 signs = vec3(s360Signs(P), 1.0);
    vec2 at = ndc * 0.5 + 0.5;
    bool window = s360InWindow(P, at);
    vec2 part = s360ToPart(P, at, window);
    if (window) { return signs * s360Turn(P, normalize(vec3(part.x / abs(P[0][0]), part.y / abs(P[1][1]), 1.0)), false); }
    if (s360Mode(P) == 1) {
        float longitude = part.x * S360_PI;
        float latitude = part.y * S360_PI * 0.5;
        return signs * vec3(sin(longitude) * cos(latitude), sin(latitude), cos(longitude) * cos(latitude));
    }
    float r = length(part);
    float angle = min(r * s360HalfAngle(P), S360_PI);
    vec2 around = r > 1e-6 ? part / r : vec2(0.0);
    return signs * vec3(sin(angle) * around.x, cos(angle), -sin(angle) * around.y);
}

// The hand is only in the player's own view. Radiante places it straight ahead in the surroundings, so its rays are not
// turned; `scale` is what its own field of view differs by.
vec3 s360HandDirection(mat4 P, vec2 ndc, float scale) {
    vec2 at = ndc * 0.5 + 0.5;
    vec2 part = s360ToPart(P, at, true) * (scale > 0.0 ? scale : 1.0);
    return normalize(vec3(s360Signs(P), 1.0) * vec3(part / abs(vec2(P[0][0], P[1][1])), 1.0));
}

vec2 s360HandNdc(mat4 P, vec3 view, float scale) {
    if (s360StripHeight(P) <= 0.0 || view.z <= 1e-5) { return vec2(-9.0); }
    vec2 part = view.xy * s360Signs(P) / view.z * abs(vec2(P[0][0], P[1][1])) / (scale > 0.0 ? scale : 1.0);
    return s360FromPart(P, part, true) * 2.0 - 1.0;
}

// Where the surroundings show a direction, -1..1 over their part; further out for what the fisheye leaves out.
vec2 s360Around(mat4 P, vec3 view) {
    vec3 d = view / max(length(view), 1e-6) * vec3(s360Signs(P), 1.0);
    float up = clamp(d.y, -1.0, 1.0);
    if (s360Mode(P) == 1) { return vec2(atan(d.x, d.z) / S360_PI, asin(up) / (S360_PI * 0.5)); }
    vec2 around = vec2(d.x, -d.z);
    float flatLength = length(around);
    return flatLength > 1e-6 ? around / flatLength * (acos(up) / max(s360HalfAngle(P), 1e-3)) : vec2(0.0);
}

// The place of a direction in the whole picture, -1..1, within the part being worked on; well outside where that part
// does not show it, so that nothing is taken over from the other one.
vec2 s360Ndc(mat4 P, vec3 view) {
    const vec2 nowhere = vec2(-9.0);
    vec2 part;
    if (s360Window) {
        if (s360StripHeight(P) <= 0.0) { return nowhere; }
        vec3 d = s360Turn(P, view * vec3(s360Signs(P), 1.0), true);
        if (d.z <= 1e-5) { return nowhere; }
        part = d.xy / d.z * abs(vec2(P[0][0], P[1][1]));
    } else {
        part = s360Around(P, view);
    }
    if (any(greaterThan(abs(part), vec2(1.0001)))) { return nowhere; }
    return s360FromPart(P, part, s360Window) * 2.0 - 1.0;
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
    return mode == 0 ? pinhole : 2.0 * atan((mode == 1 ? S360_PI * 0.5 : s360HalfAngle(P)) / (1.0 - s360StripHeight(P)));
}

// Half a pixel's width at one block's distance.
float s360Cone(mat4 P, vec2 resolution) { return (s360Mode(P) == 1 ? S360_PI : s360HalfAngle(P)) / resolution.x; }

// The left and right edges of an equirectangular picture are the same place.
vec2 s360Wrap(mat4 P, vec2 motion, vec2 size) {
    if (s360Mode(P) == 1 && !s360Window && abs(motion.x) <= size.x) { motion.x -= size.x * round(motion.x / size.x); }
    return motion;
}

vec2 s360Motion(mat4 P, mat4 V, vec2 pixelCenter, vec2 size, vec4 position) {
    vec4 previous = s360Clip(P, V, position);
    return s360Wrap(P, (previous.xy / previous.w * 0.5 + 0.5) * size - pixelCenter, size);
}

#endif
