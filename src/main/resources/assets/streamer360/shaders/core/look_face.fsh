#version 330
#extension GL_ARB_separate_shader_objects : require
#extension GL_ARB_texture_gather : enable

// project_face.fsh with sun shadows and clouds, worked out once for each pixel of the picture.

#include <streamer360:look.glsl>

uniform sampler2D InSampler;
uniform sampler2D DepthSampler;
uniform sampler2D SunSampler;
uniform sampler2D CloudSampler;

layout(location = 0) in vec2 texCoord;

layout(location = 0) out vec4 fragColor;

const float CLOUD_CELL = 12.0;
const float CLOUD_TOP = 12.0;

vec3 seen(vec3 d) {
    return textureLod(InSampler, placeOf(d), 0.0).rgb;
}

// See project_face.fsh.
vec3 seenSharp(vec3 d) {
    const float C = 0.75;
    vec2 size = vec2(textureSize(InSampler, 0));
    vec2 place = placeOf(d) * size;
    vec2 middle = floor(place - 0.5) + 0.5;
    vec2 t = place - middle;
    vec2 w0 = -C * t * (1.0 - t) * (1.0 - t);
    vec2 w3 = -C * t * t * (1.0 - t);
    vec2 w2 = t * (C + t * (3.0 - 2.0 * C + t * (C - 2.0)));
    vec2 w12 = 1.0 - w0 - w3;
    vec2 p0 = (middle - 1.0) / size;
    vec2 p12 = (middle + w2 / w12) / size;
    vec2 p3 = (middle + 2.0) / size;
    vec3 centre = textureLod(InSampler, p12, 0.0).rgb;
    vec3 left = textureLod(InSampler, vec2(p0.x, p12.y), 0.0).rgb;
    vec3 right = textureLod(InSampler, vec2(p3.x, p12.y), 0.0).rgb;
    vec3 below = textureLod(InSampler, vec2(p12.x, p0.y), 0.0).rgb;
    vec3 above = textureLod(InSampler, vec2(p12.x, p3.y), 0.0).rgb;
    vec3 sum = centre * w12.x * w12.y + left * w0.x * w12.y + right * w3.x * w12.y + below * w12.x * w0.y
        + above * w12.x * w3.y;
    float weight = w12.x * w12.y + (w0.x + w3.x) * w12.y + w12.x * (w0.y + w3.y);
    vec3 low = min(centre, min(min(left, right), min(below, above)));
    vec3 high = max(centre, max(max(left, right), max(below, above)));
    vec3 slack = (high - low) * 0.1;
    return clamp(sum / weight, low - slack, high + slack);
}

// The point a pixel of the view shows, relative to the camera, in the world.
vec3 pointAt(ivec2 pixel, vec2 size) {
    vec2 tangent = Bounds.xy + (vec2(pixel) + 0.5) / size * Bounds.zw;
    vec3 d = AxisForward.xyz + AxisRight.xyz * tangent.x + AxisUp.xyz * tangent.y;
    return toWorld(d) * along(texelFetch(DepthSampler, pixel, 0).r);
}

// The surface's direction, from the neighbours on the same surface.
vec3 normalAt(ivec2 pixel, vec2 size, vec3 middle) {
    ivec2 last = ivec2(size) - 1;
    vec3 l = middle - pointAt(clamp(pixel - ivec2(1, 0), ivec2(0), last), size);
    vec3 r = pointAt(clamp(pixel + ivec2(1, 0), ivec2(0), last), size) - middle;
    vec3 b = middle - pointAt(clamp(pixel - ivec2(0, 1), ivec2(0), last), size);
    vec3 t = pointAt(clamp(pixel + ivec2(0, 1), ivec2(0), last), size) - middle;
    vec3 across = dot(l, l) < dot(r, r) ? l : r;
    vec3 upward = dot(b, b) < dot(t, t) ? b : t;
    vec3 n = cross(across, upward);
    float len = length(n);
    if (len < 1e-12) { return Light.xyz; }
    n /= len;
    return dot(n, middle) > 0.0 ? -n : n;
}

// 1 in the light. Averages 3 x 3 points of the map, smoothly between them.
float sunlit(vec3 p) {
    vec3 place = sunPlace(p);
    vec2 size = vec2(textureSize(SunSampler, 0));
    vec2 at = place.xy * size - 0.5;
    vec2 f = fract(at);
    vec2 corner = (floor(at) + 1.0) / size; // Between the four in the middle of 4 x 4.
    vec2 two = 1.0 / size;
    vec4 z = vec4(place.z);
    vec4 a = step(textureGather(SunSampler, corner - two), z);
    vec4 b = step(textureGather(SunSampler, corner + vec2(two.x, -two.y)), z);
    vec4 c = step(textureGather(SunSampler, corner + vec2(-two.x, two.y)), z);
    vec4 d = step(textureGather(SunSampler, corner + two), z);
    float row0 = a.w * (1.0 - f.x) + a.z + b.w + b.z * f.x;
    float row1 = a.x * (1.0 - f.x) + a.y + b.x + b.y * f.x;
    float row2 = c.w * (1.0 - f.x) + c.z + d.w + d.z * f.x;
    float row3 = c.x * (1.0 - f.x) + c.y + d.x + d.y * f.x;
    return (row0 * (1.0 - f.y) + row1 + row2 + row3 * f.y) / 9.0;
}

float cloudLayers(ivec2 cell) {
    int across = int(CloudColor.w);
    ivec2 at = ((cell % across) + across) % across;
    return texelFetch(CloudSampler, at, 0).r * 255.0 / 80.0;
}

// Light through the clouds.
float cloudShade(vec3 p) {
    if (Clouds.w <= 0.0 || Light.y < 0.05) { return 1.0; }
    float t = (Clouds.z + 2.0 - p.y) / Light.y;
    if (t < 0.0) { return 1.0; }
    vec2 cell = Clouds.xy + (p.xz + Light.xz * t) / CLOUD_CELL;
    float cover = textureLod(CloudSampler, fract(cell / CloudColor.w), 0.0).r * 255.0 / 80.0;
    return 1.0 - 0.45 * clamp(cover, 0.0, 1.0);
}

// Minecraft's clouds as solid blocks of mist: the ray goes from cell to cell and gathers what lies in its way.
vec4 clouds(vec3 dir, float limit) {
    vec4 sum = vec4(0.0);
    if (Clouds.w <= 0.0) { return sum; }
    float dy = abs(dir.y) < 1e-4 ? 1e-4 : dir.y;
    float a = Clouds.z / dy;
    float b = (Clouds.z + CLOUD_TOP) / dy;
    float t = max(min(a, b), 0.0);
    float end = min(min(max(a, b), limit), 1500.0);
    if (t >= end) { return sum; }
    vec2 slope = dir.xz / CLOUD_CELL;
    slope += vec2(equal(slope, vec2(0.0))) * 1e-6;
    vec2 at = Clouds.xy + slope * t;
    vec2 cell = floor(at);
    vec2 way = sign(slope);
    vec2 each = abs(1.0 / slope);
    vec2 next = t + (cell + max(way, 0.0) - at) / slope;
    vec3 side = vec3(0.0, dir.y > 0.0 ? -1.0 : 1.0, 0.0);
    float through = 1.0;
    float glow = pow(max(dot(dir, Light.xyz), 0.0), 8.0) * 0.4 * Light.w;
    float before = -1.0; // Where the last cloud ended.
    vec3 color = vec3(0.0);
    for (int i = 0; i < 48; i++) {
        float leave = min(min(next.x, next.y), end);
        float layers = cloudLayers(ivec2(cell));
        if (layers > 0.0) {
            // Piled up and down from the middle, so it has steps from below as well.
            float c = (Clouds.z + 6.0 - layers * 2.0) / dy;
            float e = (Clouds.z + 6.0 + layers * 2.0) / dy;
            float from = max(t, min(c, e));
            float to = min(leave, max(c, e));
            if (to > from) {
                if (from > before + 0.01) {
                    vec3 n = from > t ? vec3(0.0, dir.y > 0.0 ? -1.0 : 1.0, 0.0) : side;
                    float up = clamp((dir.y * from - Clouds.z) / CLOUD_TOP, 0.0, 1.0);
                    float bright = 0.86 + 0.10 * up + 0.03 * n.y + 0.06 * max(dot(n, Light.xyz), 0.0) * Light.w;
                    color = CloudColor.rgb * (bright + LightColor.rgb * glow);
                }
                before = to;
                float dense = (1.0 - exp(-(to - from) * 0.22)) * (1.0 - smoothstep(500.0, 1500.0, from));
                sum.rgb += color * dense * through;
                through *= 1.0 - dense;
                if (through < 0.03) { break; }
            }
        }
        if (leave >= end) { break; }
        t = leave;
        if (next.x < next.y) {
            cell.x += way.x;
            next.x += each.x;
            side = vec3(-way.x, 0.0, 0.0);
        } else {
            cell.y += way.y;
            next.y += each.y;
            side = vec3(0.0, 0.0, -way.y);
        }
    }
    return vec4(sum.rgb, 1.0 - through) * Clouds.w;
}

void main() {
    vec2 p = texCoord * 2.0 - 1.0;
    p.y *= Mode.x < 2.5 ? -1.0 : 1.0;
    float cover = 1.0;
    if (Mode.x > 1.5 && Mode.x < 2.5) {
        cover = clamp((1.0 - length(p)) * Size.x * 0.5 + 0.5, 0.0, 1.0);
        if (cover <= 0.0) { discard; }
    }
    vec3 d = direction(p);
    if (faceOf(d) != int(Mode.z + 0.5)) { discard; }

    int samples = int(Mode.w + 0.5);
    vec3 color = vec3(0.0);
    if (samples == 0) {
        color = seenSharp(d);
    } else {
        for (int y = 0; y < samples; y++) {
            for (int x = 0; x < samples; x++) {
                vec2 offset = (vec2(x, y) + 0.5) / float(samples) - 0.5;
                color += seen(direction(p + offset * 2.0 * Size.zw));
            }
        }
        color /= float(samples * samples);
    }

    vec2 size = vec2(textureSize(DepthSampler, 0));
    ivec2 pixel = clamp(ivec2(placeOf(d) * size), ivec2(0), ivec2(size) - 1);
    float raw = texelFetch(DepthSampler, pixel, 0).r;
    vec3 ray = toWorld(d);
    float limit = 1e5;
    if (raw > 0.0) {
        vec3 surface = ray / dot(d, AxisForward.xyz) * along(raw);
        limit = length(surface);
        if (Light.w > 0.0) {
            vec3 n = normalAt(pixel, size, pointAt(pixel, size));
            float facing = dot(n, Light.xyz);
            float lit = smoothstep(0.0, 0.3, facing);
            float near = 1.0 - smoothstep(ShadeColor.w * 0.8, ShadeColor.w * 0.97, limit);
            if (lit > 0.0 && near > 0.0) {
                float texel = 2.0 * ShadeColor.w / float(textureSize(SunSampler, 0).x);
                lit *= mix(1.0, sunlit(surface + n * texel * 1.8 + Light.xyz * 0.03), near);
            }
            lit *= cloudShade(surface);
            color *= mix(vec3(1.0), mix(ShadeColor.rgb, LightColor.rgb, lit), Light.w);
        }
    }
    vec4 cloud = clouds(normalize(ray), limit);
    color = color * (1.0 - cloud.a) + cloud.rgb;
    fragColor = vec4(clamp(color, 0.0, 1.0) * cover, 1.0);
}
