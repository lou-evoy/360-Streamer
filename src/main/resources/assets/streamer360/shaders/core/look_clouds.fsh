#version 330
#extension GL_ARB_separate_shader_objects : require

// Minecraft's clouds as rounded blocks of mist, at a quarter of the picture's size: they are so soft that no more
// would show. Only where nothing hides them.

#include <streamer360:look.glsl>
#include <streamer360:look_sky.glsl>
#include <streamer360:look_clouds.glsl>

uniform sampler2D CloudSampler;
uniform sampler2D RaysSampler;

layout(location = 0) in vec2 texCoord;

layout(location = 0) out vec4 fragColor;

const float FAR = 1700.0;

void main() {
    fragColor = vec4(0.0);
    if (Clouds.w <= 0.0) { return; }
    vec2 p = texCoord * 2.0 - 1.0;
    p.y *= Mode.x < 2.5 ? -1.0 : 1.0;
    if (Mode.x > 1.5 && Mode.x < 2.5 && length(p) > 1.0 + 4.0 * Size.z) { discard; }
    vec3 d = direction(p);
    // A little past the view's edge, where the picture is smoothed from both sides.
    float forward = dot(d, AxisForward.xyz);
    if (max(abs(dot(d, AxisRight.xyz)), abs(dot(d, AxisUp.xyz))) > forward * (1.0 + 24.0 * Size.z)) { discard; }
    vec3 ray = normalize(toWorld(d));
    vec2 slab = cloudSlab(ray);
    float t = slab.x;
    float end = min(slab.y, FAR);
    if (t >= end) { return; }
    float open = 0.0;
    for (int i = 0; i < 9; i++) {
        float there = texelFetch(RaysSampler, clamp(ivec2(gl_FragCoord.xy) + ivec2(i % 3, i / 3) - 1, ivec2(0), ivec2(Size.xy) - 1), 0).g;
        open = max(open, there > 0.0 ? there * 1000.0 : FAR);
    }
    if (open < t) { return; }

    // The sun lights them until long after it is down; then the moon does.
    bool sunny = Depth.w > 0.5 || Dusk.w > 0.0;
    vec3 light = sunny ? Sun.xyz : Light.xyz;
    float strength = sunny ? max(Light.w * Depth.w, Dusk.w) : Light.w * smoothstep(-0.20, -0.32, Sun.y);
    float towards = max(dot(ray, light), 0.0);
    float night = Horizon.w;
    float wet = clamp(Backdrop.w - 1.0, 0.0, 1.0);
    // What the sun sends through, and what comes from the sky: more on top than below.
    vec3 bright = mix(CloudColor.rgb * vec3(1.0, 0.985, 0.96), vec3(1.0, 0.68, 0.40), Dusk.w * 0.9) + vec3(0.09, 0.13, 0.19) * night;
    vec3 top = mix(CloudColor.rgb * vec3(0.78, 0.83, 0.92), vec3(0.72, 0.50, 0.48), Dusk.w * 0.85) + vec3(0.02, 0.05, 0.07) * night;
    vec3 under = mix(CloudColor.rgb * vec3(0.62, 0.67, 0.77), vec3(0.56, 0.39, 0.41), Dusk.w * 0.85) + vec3(0.0, 0.03, 0.04) * night;
    float lining = 0.10 * pow(towards, 6.0) + 0.45 * pow(towards, 40.0);
    // Four offsets in a square of 2 x 2, which look_face.fsh averages, so no grain is left.
    ivec2 tile = ivec2(gl_FragCoord.xy) % 2;
    float offset = (float(tile.x * 2 + (tile.x ^ tile.y)) + 0.5) / 4.0;
    float through = 1.0;
    float where = 0.0;
    vec3 sum = vec3(0.0);
    t += offset * (1.3 + t * 0.005);
    for (int i = 0; i < 56; i++) {
        if (t >= end) { break; }
        vec3 at = ray * t;
        float d = cloudDistance(CloudSampler, at);
        // The further away, the softer; there is less than a pixel to show an edge in.
        float soft = 1.6 + t * 0.0035;
        float each = 1.3 + t * 0.005;
        if (d > soft + each) { t += d - soft; continue; }
        float dense = smoothstep(soft, -soft - 3.5, d);
        float a = 1.0 - exp(-dense * each * 0.17);
        // How much cloud lies between here and the sun. The rest finds its way in from all sides, but not deep.
        float near = smoothstep(2.0, -4.0, cloudDistance(CloudSampler, at + light * 4.0));
        float beyond = smoothstep(2.0, -4.0, cloudDistance(CloudSampler, at + light * 12.0));
        float direct = exp(-dense * 0.3 - near * 0.9 - beyond * 1.4);
        float lit = (0.70 * direct + (0.32 - 0.20 * Dusk.w) * exp(min(d, 0.0) * 0.35)) * strength;
        float high = clamp((at.y - Clouds.z) / CLOUD_HEIGHT, 0.0, 1.0);
        vec3 c = mix(mix(under, top, high), bright, lit);
        c += bright * lining * direct * strength;
        if (wet > 0.0) { // One cover from edge to edge, darker where a cloud was.
            float edge = textureLod(CloudSampler, (Clouds.xy + at.xz) / CloudColor.w, 0.0).r;
            c *= 1.0 + wet * (0.20 * smoothstep(-25.0, 45.0, edge) - 0.08);
        }
        sum += c * a * through;
        where += t * a * through;
        through *= 1.0 - a;
        if (through < 0.03) { break; }
        t += each;
    }
    float cover = 1.0 - through;
    if (cover <= 0.0) { return; }
    // The air in front of them takes their colour with distance, and at last them.
    float far = where / cover;
    sum = mix(sum, skyColor(ray) * cover, 1.0 - exp(-far * far * 9e-7));
    float fade = (1.0 - smoothstep(FAR * 0.45, FAR * 0.95, far)) * Clouds.w;
    fragColor = vec4(min(sum, vec3(1.0)), cover) * fade + (offset - 0.5) / 255.0;
}
