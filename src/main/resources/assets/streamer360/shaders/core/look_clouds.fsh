#version 330
#extension GL_ARB_separate_shader_objects : require

// Minecraft's clouds as large rounded blocks of mist, for the whole picture at once and at half its size.

#include <streamer360:look.glsl>
#include <streamer360:look_clouds.glsl>

uniform sampler2D CloudSampler;

layout(location = 0) in vec2 texCoord;

layout(location = 0) out vec4 fragColor;

const float FAR = 2600.0;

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

    vec3 shade = CloudColor.rgb * mix(vec3(0.80, 0.84, 0.92), vec3(0.62, 0.71, 0.86), Light.w * Depth.w);
    vec3 sun = CloudColor.rgb * LightColor.rgb * 0.34 * Light.w;
    float glow = 1.0 + 0.7 * pow(max(dot(ray, Light.xyz), 0.0), 6.0);
    float through = 1.0;
    vec3 sum = vec3(0.0);
    float jitter = grain(gl_FragCoord.xy);
    bool inside = false;
    for (int i = 0; i < 56; i++) {
        vec3 at = ray * t;
        float d = cloudDistance(CloudSampler, at);
        if (d > 0.2) {
            t += max(d, t * 0.004);
            inside = false;
        } else {
            float each = 3.0 + t * 0.004;
            if (!inside) { t += each * jitter * 0.7; inside = true; at = ray * t; d = cloudDistance(CloudSampler, at); }
            float dense = clamp(0.25 - d * 0.35, 0.0, 1.0);
            float a = (1.0 - exp(-dense * each * 0.30)) * (1.0 - smoothstep(1000.0, FAR, t));
            // What lies between here and the sun.
            float thick = max(-cloudDistance(CloudSampler, at + Light.xyz * 5.0), 0.0)
                + max(-cloudDistance(CloudSampler, at + Light.xyz * 14.0), 0.0) * 1.5;
            float up = clamp((at.y - Clouds.z) / CLOUD_HEIGHT, 0.0, 1.0);
            vec3 color = shade * (0.86 + 0.22 * up) + sun * glow * exp(-thick * 0.16);
            sum += color * a * through;
            through *= 1.0 - a;
            if (through < 0.02) { break; }
            t += each;
        }
        if (t >= end) { break; }
    }
    fragColor = vec4(min(sum, vec3(1.0)), 1.0 - through) * Clouds.w;
}
