// The shape of the clouds. CloudSampler holds the distance in blocks to the edge of Minecraft's cloud pattern, less than
// 0 inside, so corners come out rounded.

const float CLOUD_HEIGHT = 44.0;

float cloudDistance(sampler2D pattern, vec3 p) {
    float across = textureLod(pattern, (Clouds.xy + p.xz) / CloudColor.w, 0.0).r;
    const float ROUND = 5.0;
    vec2 low = vec2(across, abs(p.y - Clouds.z - 13.0) - 13.0) + ROUND;
    // Large clouds carry a second storey.
    vec2 high = vec2(across + 24.0, abs(p.y - Clouds.z - 28.0) - 16.0) + ROUND;
    float a = min(max(low.x, low.y), 0.0) + length(max(low, 0.0)) - ROUND;
    float b = min(max(high.x, high.y), 0.0) + length(max(high, 0.0)) - ROUND;
    return min(a, b);
}

// From where to where along the ray clouds can be.
vec2 cloudSlab(vec3 ray) {
    float y = abs(ray.y) < 1e-4 ? 1e-4 : ray.y;
    float a = Clouds.z / y;
    float b = (Clouds.z + CLOUD_HEIGHT) / y;
    return vec2(max(min(a, b), 0.0), max(a, b));
}
