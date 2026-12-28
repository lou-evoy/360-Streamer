#version 330
#extension GL_ARB_separate_shader_objects : require

// Fills the part of a picture that one rendered view covers. Directions: front -Z, top +Y (capture/Face.java).

layout(std140) uniform S360 {
    vec4 Mode;        // 1 equirectangular, 2 fisheye, 3 window; half the fisheye's angle; view; samples per side, 0 to sharpen
    vec4 Size;        // of the picture, and one over it
    vec4 Bounds;      // the view's left and bottom tangent, its width and height
    vec4 AxisRight;   // w: forward.z of the window
    vec4 AxisUp;
    vec4 AxisForward;
    vec4 WindowRight; // w: forward.x
    vec4 WindowUp;    // w: forward.y
};

uniform sampler2D InSampler;

layout(location = 0) in vec2 texCoord;

layout(location = 0) out vec4 fragColor;

const float PI = 3.14159265358979;

// p: -1 to 1 across the picture, y up.
vec3 direction(vec2 p) {
    if (Mode.x < 1.5) {
        float longitude = p.x * PI;
        float latitude = p.y * PI * 0.5;
        return vec3(sin(longitude) * cos(latitude), sin(latitude), -cos(longitude) * cos(latitude));
    }
    if (Mode.x < 2.5) {
        // Equidistant: the angle from the dome's centre grows evenly with the radius. The front is at the bottom.
        float r = length(p);
        float angle = r * Mode.y;
        vec2 around = r > 1e-6 ? p / r : vec2(0.0);
        return vec3(sin(angle) * around.x, cos(angle), sin(angle) * around.y);
    }
    return vec3(WindowRight.w, WindowUp.w, AxisRight.w) + WindowRight.xyz * p.x + WindowUp.xyz * p.y;
}

int faceOf(vec3 d) {
    vec3 a = abs(d);
    if (a.y > a.x && a.y > a.z) { return d.y > 0.0 ? 4 : 5; }
    if (a.x > a.z) { return d.x > 0.0 ? 1 : 3; }
    return d.z < 0.0 ? 0 : 2;
}

vec2 placeOf(vec3 d) {
    vec2 tangent = vec2(dot(d, AxisRight.xyz), dot(d, AxisUp.xyz)) / dot(d, AxisForward.xyz);
    return (tangent - Bounds.xy) / Bounds.zw;
}

vec3 seen(vec3 d) {
    return textureLod(InSampler, placeOf(d), 0.0).rgb;
}

// A cubic filter over 4 x 4 pixels, which keeps edges crisp when enlarging. The middle two of each row share a sample.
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
    // The four corners weigh next to nothing and are left out.
    vec3 sum = centre * w12.x * w12.y + left * w0.x * w12.y + right * w3.x * w12.y + below * w12.x * w0.y
        + above * w12.x * w3.y;
    float weight = w12.x * w12.y + (w0.x + w3.x) * w12.y + w12.x * (w0.y + w3.y);
    // Never far beyond what is there, which would draw halos.
    vec3 low = min(centre, min(min(left, right), min(below, above)));
    vec3 high = max(centre, max(max(left, right), max(below, above)));
    vec3 slack = (high - low) * 0.1;
    return clamp(sum / weight, low - slack, high + slack);
}

void main() {
    vec2 p = texCoord * 2.0 - 1.0;
    // Streamed pictures start at the top row, the game's textures at the bottom one.
    float down = Mode.x < 2.5 ? -1.0 : 1.0;
    p.y *= down;

    float cover = 1.0;
    if (Mode.x > 1.5 && Mode.x < 2.5) {
        // One pixel of fade, so the rim is smooth.
        cover = clamp((1.0 - length(p)) * Size.x * 0.5 + 0.5, 0.0, 1.0);
        if (cover <= 0.0) { discard; }
    }
    if (faceOf(direction(p)) != int(Mode.z + 0.5)) { discard; }

    int samples = int(Mode.w + 0.5);
    if (samples == 0) {
        fragColor = vec4(seenSharp(direction(p)) * cover, 1.0);
        return;
    }
    vec3 sum = vec3(0.0);
    for (int y = 0; y < samples; y++) {
        for (int x = 0; x < samples; x++) {
            vec2 offset = (vec2(x, y) + 0.5) / float(samples) - 0.5;
            sum += seen(direction(p + offset * 2.0 * Size.zw));
        }
    }
    fragColor = vec4(sum / float(samples * samples) * cover, 1.0);
}
