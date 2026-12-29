// The sky's colour in a direction, which is the mist's in front of it as well, so distant land melts into it.

vec3 skyColor(vec3 ray) {
    float up = max(ray.y, 0.0);
    vec3 c = mix(Zenith.rgb, Horizon.rgb, exp(-up * 3.4));
    float towards = max(dot(ray, Sun.xyz), 0.0);
    if (Dusk.w > 0.0) {
        // 1 below the sun, 0 opposite of it; even overhead.
        float side = 0.5 + 0.5 * dot(ray.xz, normalize(Sun.xz + 1e-5));
        float warm = Dusk.w * side * side;
        c = mix(c, vec3(0.84, 0.44, 0.36), warm * 0.80 * exp(-up * 3.0));
        c = mix(c, Dusk.rgb, warm * 0.85 * exp(-up * 7.5));
        // Opposite, a band of rose over the haze.
        float band = (up - 0.16) * 7.0;
        c = mix(c, vec3(0.62, 0.45, 0.52), Dusk.w * (1.0 - side) * (1.0 - side) * 0.38 * exp(-band * band));
    }
    // The air shines around the sun, and a little around the moon.
    float wide = towards * towards;
    wide *= wide;
    c = mix(c, mix(vec3(1.0, 0.98, 0.94), vec3(1.0, 0.68, 0.36), Dusk.w), Sun.w * (0.20 * wide + 0.24 * pow(towards, 80.0)));
    return c + vec3(0.10, 0.13, 0.18) * Horizon.w * pow(max(-dot(ray, Sun.xyz), 0.0), 24.0) * (1.0 - c);
}

// Everything up there turns around this.
const vec3 AXIS = vec3(0.0, -0.573576, 0.819152);

// 0 for the glow in the game's pictures of sun and moon, a square of coarse points. The sky has a rounder one.
float unpainted(vec3 ray) {
    float ahead = dot(ray, Sun.xyz);
    float apart = max(abs(dot(ray, AXIS)), abs(dot(ray, cross(AXIS, Sun.xyz)))) / max(abs(ahead), 1e-3);
    vec2 edge = ahead > 0.0 ? vec2(0.075, 0.31) : vec2(0.050, 0.21);
    return apart > edge.y ? 1.0 : 1.0 - smoothstep(edge.x * 1.01, edge.x * 1.05, apart);
}

// Small stars between the game's own.
vec3 stars(vec3 ray) {
    vec3 q = vec3(dot(ray, AXIS), dot(ray, Sun.xyz), dot(ray, cross(AXIS, Sun.xyz))) * 70.0;
    vec3 cell = floor(q);
    vec3 r = fract(cell * vec3(0.1031, 0.1030, 0.0973));
    r += dot(r, r.yzx + 33.33);
    r = fract((r.xxy + r.yzz) * r.zyx);
    if (r.x > 0.10) { return vec3(0.0); }
    vec3 apart = q - cell - 0.25 - 0.5 * fract(r * vec3(97.0, 31.0, 57.0));
    float light = max(1.0 - dot(apart, apart) * 60.0, 0.0);
    return mix(vec3(0.75, 0.85, 1.0), vec3(1.0, 0.90, 0.78), r.y) * light * light * (0.15 + 0.5 * r.z);
}
