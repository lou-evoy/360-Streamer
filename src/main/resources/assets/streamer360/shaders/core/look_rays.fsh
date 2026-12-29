#version 330
#extension GL_ARB_separate_shader_objects : require
#extension GL_ARB_texture_gather : enable

// Godrays: how much sunlight the air in front of each pixel sends to the eye, and how far away the pixel is. Drawn small;
// look_face.fsh takes for each of its pixels what belongs to the same distance, so nothing spreads past an edge.

#include <streamer360:look.glsl>

uniform sampler2D DepthSampler;
uniform sampler2D SunSampler;

layout(location = 0) in vec2 texCoord;

layout(location = 0) out vec4 fragColor;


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
    // Four offsets in a square of 2 x 2, which is what gets averaged.
    ivec2 tile = ivec2(gl_FragCoord.xy) % 2;
    float offset = (float(tile.x * 2 + (tile.x ^ tile.y)) + 0.5) / 4.0;
    float lit = 0.0;
    vec2 points = vec2(textureSize(SunSampler, 0));
    // Only towards the sun is there anything to see.
    float towards = max(dot(ray, Light.xyz), 0.0);
    float phase = (0.45 * pow(towards, 5.0) + 0.45 * pow(towards, 20.0)) * LightColor.w;
    int steps = phase > 0.002 ? int(clamp(reach * 0.12, 3.0, 11.0)) : 0;
    for (int i = 0; i < steps; i++) {
        vec3 place = sunPlace(ray * reach * (float(i) + offset) / float(steps));
        // Smoothly between four points of the map, or light through leaves blinks as the sun moves.
        vec2 at = place.xy * points - 0.5;
        vec2 f = fract(at);
        vec4 open = step(textureGather(SunSampler, (floor(at) + 1.0) / points), vec4(place.z));
        lit += mix(mix(open.w, open.z, f.x), mix(open.x, open.y, f.x), f.y);
    }
    lit = 1.0 - exp(-lit / float(max(steps, 1)) * reach * 0.017);
    fragColor = vec4(lit * phase, min(far, 60000.0) / 1000.0, 0.0, 1.0);
}
