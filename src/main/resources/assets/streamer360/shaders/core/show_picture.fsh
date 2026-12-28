#version 330
#extension GL_ARB_separate_shader_objects : require

// Draws a finished picture: as it is, or as the player's window sees it. The block is project_face.fsh's.

layout(std140) uniform S360 {
    vec4 Mode;        // 0 as it is (w: trim to the circle), 1 look into an equirectangular picture, 2 into a fisheye
    vec4 Size;
    vec4 Bounds;
    vec4 First;       // as it is: xy scale; looking: w forward.z
    vec4 Second;
    vec4 Third;
    vec4 WindowRight; // w: forward.x
    vec4 WindowUp;    // w: forward.y
};

uniform sampler2D InSampler;

layout(location = 0) in vec2 texCoord;

layout(location = 0) out vec4 fragColor;

const float PI = 3.14159265358979;

void main() {
    vec2 p = texCoord * 2.0 - 1.0;
    vec2 at;
    if (Mode.x < 0.5) {
        at = p * First.xy;
        if (any(greaterThan(abs(at), vec2(1.0)))) {
            fragColor = vec4(0.0, 0.0, 0.0, 1.0);
            return;
        }
        float cover = Mode.w > 0.5 ? clamp((1.0 - length(at)) * Size.x * 0.5 + 0.5, 0.0, 1.0) : 1.0;
        fragColor = vec4(textureLod(InSampler, vec2(at.x, -at.y) * 0.5 + 0.5, 0.0).rgb * cover, 1.0);
        return;
    }
    vec3 d = normalize(vec3(WindowRight.w, WindowUp.w, First.w) + WindowRight.xyz * p.x + WindowUp.xyz * p.y);
    if (Mode.x < 1.5) {
        at = vec2(atan(d.x, -d.z) / PI, asin(clamp(d.y, -1.0, 1.0)) / (PI * 0.5));
    } else {
        float angle = acos(clamp(d.y, -1.0, 1.0));
        if (angle > Mode.y) {
            fragColor = vec4(0.0, 0.0, 0.0, 1.0);
            return;
        }
        float around = length(d.xz);
        at = around > 1e-6 ? d.xz / around * (angle / Mode.y) : vec2(0.0);
    }
    // The picture's first row is its top.
    fragColor = vec4(textureLod(InSampler, vec2(at.x, -at.y) * 0.5 + 0.5, 0.0).rgb, 1.0);
}
