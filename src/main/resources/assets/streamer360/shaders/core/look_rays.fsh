#version 330
#extension GL_ARB_separate_shader_objects : require

// Godrays: how much sunlight the air in front of each pixel sends to the eye, and how far away the pixel is. Drawn small;
// look_face.fsh takes for each of its pixels what belongs to the same distance, so nothing spreads past an edge.

#include <streamer360:look.glsl>

uniform sampler2D DepthSampler;
uniform sampler2D SunSampler;

layout(location = 0) in vec2 texCoord;

layout(location = 0) out vec4 fragColor;

const int STEPS = 16;

void main() {
    vec2 p = texCoord * 2.0 - 1.0;
    p.y *= Mode.x < 2.5 ? -1.0 : 1.0;
    if (Mode.x > 1.5 && Mode.x < 2.5 && length(p) > 1.0 + 4.0 * Size.z) { discard; }
    vec3 d = direction(p);
    if (faceOf(d) != int(Mode.z + 0.5)) { discard; }

    ivec2 size = textureSize(DepthSampler, 0);
    ivec2 pixel = clamp(ivec2(placeOf(d) * vec2(size)), ivec2(0), size - 1);
    vec3 ray = toWorld(d) / dot(d, AxisForward.xyz);
    float far = along(texelFetch(DepthSampler, pixel, 0).r) * length(ray);
    float reach = min(far, ShadeColor.w * 0.9);
    ray = normalize(ray);
    // Nine offsets in a square of 3 x 3, which is what gets averaged.
    ivec2 tile = ivec2(gl_FragCoord.xy) % 3;
    float offset = (float((tile.x * 4 + tile.y * 3) % 9) + 0.5) / 9.0;
    float lit = 0.0;
    for (int i = 0; i < STEPS && LightColor.w > 0.0; i++) {
        vec3 place = sunPlace(ray * reach * (float(i) + offset) / float(STEPS));
        lit += step(textureLod(SunSampler, place.xy, 0.0).r, place.z);
    }
    lit = 1.0 - exp(-lit / float(STEPS) * reach * 0.014);
    float towards = max(dot(ray, Light.xyz), 0.0);
    float phase = 0.05 + 0.50 * pow(towards, 4.0) + 0.45 * pow(towards, 20.0);
    fragColor = vec4(lit * phase * LightColor.w, min(far, 60000.0) / 1000.0, 0.0, 1.0);
}
