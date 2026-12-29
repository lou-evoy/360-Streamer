#version 330
#extension GL_ARB_separate_shader_objects : require

// Minecraft's clouds as rounded blocks of mist, for the whole picture at once and at half its size.

#include <streamer360:look.glsl>
#include <streamer360:look_clouds.glsl>

uniform sampler2D CloudSampler;

layout(location = 0) in vec2 texCoord;

layout(location = 0) out vec4 fragColor;

const float FAR = 1700.0;

void main() {
    fragColor = vec4(0.0);
    if (Clouds.w <= 0.0) { return; }
    vec2 p = texCoord * 2.0 - 1.0;
    p.y *= Mode.x < 2.5 ? -1.0 : 1.0;
    if (Mode.x > 1.5 && Mode.x < 2.5 && length(p) > 1.0 + 4.0 * Size.z) { return; }
    vec3 ray = normalize(toWorld(direction(p)));
    vec2 slab = cloudSlab(ray);
    float t = slab.x;
    float end = min(slab.y, FAR);
    if (t >= end) { return; }

    float towards = max(dot(ray, Light.xyz), 0.0);
    vec3 bright = mix(CloudColor.rgb * vec3(1.02, 1.01, 1.0), vec3(1.0, 0.68, 0.48), Dusk.w * 0.80);
    bright *= 1.0 + 0.35 * pow(towards, 8.0) * Light.w;
    vec3 core = CloudColor.rgb * mix(vec3(0.70, 0.735, 0.83), vec3(1.05, 0.74, 0.62), Dusk.w);
    // Four offsets in a square of 2 x 2, which look_face.fsh averages, so no grain is left.
    ivec2 tile = ivec2(gl_FragCoord.xy) % 2;
    float offset = (float(tile.x * 2 + (tile.x ^ tile.y)) + 0.5) / 4.0;
    float through = 1.0;
    vec3 sum = vec3(0.0);
    t += offset * (1.5 + t * 0.008);
    for (int i = 0; i < 48; i++) {
        if (t >= end) { break; }
        vec3 at = ray * t;
        float d = cloudDistance(CloudSampler, at);
        // The further away, the softer; there is less than a pixel to show an edge in.
        float soft = 2.5 + t * 0.006;
        float each = 1.5 + t * 0.008;
        if (d > soft + each) { t += d - soft; continue; }
        float dense = smoothstep(soft, -soft * 1.6, d);
        float a = (1.0 - exp(-dense * each * 0.16)) * (1.0 - smoothstep(FAR * 0.3, FAR, t));
        // What lies between here and the sun: thin parts let it through.
        float thick = max(-cloudDistance(CloudSampler, at + Light.xyz * 5.0), 0.0) + max(-d, 0.0) * 0.7;
        sum += mix(core, bright, exp(-thick * 0.20)) * a * through;
        through *= 1.0 - a;
        if (through < 0.03) { break; }
        t += each;
    }
    fragColor = vec4(min(sum, vec3(1.0)), 1.0 - through) * Clouds.w;
}
