#version 330
#extension GL_ARB_separate_shader_objects : require

// Godrays: how much of the air in front of each pixel the sun reaches. Drawn small and smoothed by look_glow.fsh.

#include <streamer360:look.glsl>

uniform sampler2D DepthSampler;
uniform sampler2D SunSampler;

layout(location = 0) in vec2 texCoord;

layout(location = 0) out vec4 fragColor;

const int STEPS = 20;

void main() {
    vec2 p = texCoord * 2.0 - 1.0;
    p.y *= Mode.x < 2.5 ? -1.0 : 1.0;
    if (Mode.x > 1.5 && Mode.x < 2.5 && length(p) > 1.0 + 4.0 * Size.z) { discard; }
    vec3 d = direction(p);
    if (faceOf(d) != int(Mode.z + 0.5)) { discard; }

    float ahead = along(textureLod(DepthSampler, placeOf(d), 0.0).r);
    vec3 ray = toWorld(d) / dot(d, AxisForward.xyz);
    float far = ahead * length(ray);
    float reach = min(far, ShadeColor.w * 0.9);
    ray = normalize(ray);
    float lit = 0.0;
    float jitter = grain(gl_FragCoord.xy);
    for (int i = 0; i < STEPS; i++) {
        // Closer together near the camera, where rays are seen best.
        float s = (float(i) + jitter) / float(STEPS);
        vec3 place = sunPlace(ray * reach * s * s);
        lit += step(textureLod(SunSampler, place.xy, 0.0).r, place.z) * s;
    }
    lit *= 2.0 / float(STEPS);
    float towards = max(dot(ray, Light.xyz), 0.0);
    float phase = 0.07 + 0.45 * pow(towards, 3.0) + 0.60 * pow(towards, 12.0);
    float air = 1.0 - exp(-reach / 50.0);
    // Shafts stand out against what is in shade; an open sky is bright already and keeps its square sun.
    lit *= sqrt(lit);
    air *= mix(1.0, 0.12, smoothstep(30.0, 180.0, far));
    float light = lit * phase * air * LightColor.w;
    fragColor = vec4(LightColor.rgb * light / (1.0 + light), 1.0);
}
