#version 330
#extension GL_ARB_separate_shader_objects : require

// Draws a finished picture, or a part of one. The block is project_face.fsh's.

layout(std140) uniform S360 {
    vec4 Mode;        // w: trim to the circle
    vec4 Size;
    vec4 Part;        // of the source: left, bottom, width, height
    vec4 Scale;       // xy: larger than 1 leaves bars; z: -1 turns it over
    vec4 Unused[4];
};

uniform sampler2D InSampler;

layout(location = 0) in vec2 texCoord;

layout(location = 0) out vec4 fragColor;

void main() {
    vec2 at = (texCoord * 2.0 - 1.0) * Scale.xy;
    if (any(greaterThan(abs(at), vec2(1.0)))) {
        fragColor = vec4(0.0, 0.0, 0.0, 1.0);
        return;
    }
    float cover = Mode.w > 0.5 ? clamp((1.0 - length(at)) * Size.x * 0.5 + 0.5, 0.0, 1.0) : 1.0;
    // Not over the part's edge, where another one begins.
    vec2 edge = 0.5 / vec2(textureSize(InSampler, 0));
    vec2 place = Part.xy + (vec2(at.x, at.y * Scale.z) * 0.5 + 0.5) * Part.zw;
    fragColor = vec4(textureLod(InSampler, clamp(place, Part.xy + edge, Part.xy + Part.zw - edge), 0.0).rgb * cover, 1.0);
}
