#version 330
#extension GL_ARB_separate_shader_objects : require

// Bloom over the finished picture, so it knows no views: halved again and again, then added up on the way back.

layout(std140) uniform S360Glow {
    vec4 Step;   // 1 first halving, 2 halving, 3 back up, 4 over the picture, 5 a copy; strength; 1 fisheye; 1 joined left to right
    vec4 Target; // the target's size, and one over it
};

uniform sampler2D InSampler;

layout(location = 0) in vec2 texCoord;

layout(location = 0) out vec4 fragColor;

vec3 take(vec2 at) {
    if (Step.w > 0.5) { at.x = fract(at.x); }
    return textureLod(InSampler, at, 0.0).rgb;
}

// The picture's alpha says what shines by itself. The rest only adds a breath.
vec3 bright(vec2 at) {
    if (Step.w > 0.5) { at.x = fract(at.x); }
    vec4 c = textureLod(InSampler, at, 0.0);
    float most = max(c.r, max(c.g, c.b));
    return c.rgb * (c.a * 2.0 + 0.05 * most * most);
}

void main() {
    vec2 one = 1.0 / vec2(textureSize(InSampler, 0));
    if (Step.x < 1.5) {
        vec3 sum = vec3(0.0);
        for (int y = -1; y <= 1; y += 2) {
            for (int x = -1; x <= 1; x += 2) { sum += bright(texCoord + vec2(x, y) * one); }
        }
        fragColor = vec4(sum * 0.25 * Step.y, 1.0);
    } else if (Step.x < 2.5) {
        vec3 sum = take(texCoord) * 4.0;
        for (int y = -1; y <= 1; y += 2) {
            for (int x = -1; x <= 1; x += 2) { sum += take(texCoord + vec2(x, y) * one); }
        }
        fragColor = vec4(sum / 8.0 * Step.y, 1.0);
    } else if (Step.x < 3.5) {
        vec3 sum = vec3(0.0);
        for (int y = -1; y <= 1; y += 2) {
            for (int x = -1; x <= 1; x += 2) {
                sum += take(texCoord + vec2(x, y) * one * 0.5) * 2.0;
                sum += take(texCoord + vec2(x + y, y - x) * 0.5 * one);
            }
        }
        fragColor = vec4(sum / 12.0 * Step.y, 1.0);
    } else if (Step.x > 4.5) {
        fragColor = vec4(take(texCoord), 1.0);
    } else {
        float cover = Step.z > 0.5 ? clamp((1.0 - length(texCoord * 2.0 - 1.0)) * Target.x * 0.5 + 0.5, 0.0, 1.0) : 1.0;
        if (cover <= 0.0) { discard; }
        float grain = fract(52.9829189 * fract(dot(floor(gl_FragCoord.xy), vec2(0.06711056, 0.00583715)) + 0.37));
        vec3 glow = 1.0 - exp(-take(texCoord)); // Added to the picture, so it eases off by itself.
        fragColor = vec4(floor(clamp(glow, 0.0, 1.0) * 255.0 + grain) / 255.0 * cover, 1.0);
    }
}
