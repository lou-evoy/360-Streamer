// The shape of the clouds. CloudSampler holds the distance in blocks to the edge of Minecraft's cloud pattern, less than
// 0 inside, so corners come out rounded.

const float CLOUD_HEIGHT = 20.0;

float cloudDistance(sampler2D pattern, vec3 p) {
    const float ROUND = 7.5;
    const float HALF = CLOUD_HEIGHT * 0.5;
    float across = textureLod(pattern, (Clouds.xy + p.xz) / CloudColor.w, 0.0).r;
    across -= 64.0 * clamp(Backdrop.w - 1.0, 0.0, 1.0); // In rain they grow together.
    vec2 q = vec2(across, abs(p.y - Clouds.z - HALF) - HALF) + ROUND;
    return min(max(q.x, q.y), 0.0) + length(max(q, 0.0)) - ROUND;
}

// From where to where along the ray clouds can be.
vec2 cloudSlab(vec3 ray) {
    float y = abs(ray.y) < 1e-4 ? 1e-4 : ray.y;
    float a = Clouds.z / y;
    float b = (Clouds.z + CLOUD_HEIGHT) / y;
    return vec2(max(min(a, b), 0.0), max(a, b));
}
