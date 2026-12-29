// Waves on still water, and what they mirror: the picture of the frame before, which holds all directions, so a
// reflection has no edges where one view ends.

float knot(vec2 p, float around) {
    vec2 q = fract(mod(p, around) * vec2(0.1031, 0.1030));
    q += dot(q, q.yx + 33.33);
    return fract((q.x + q.y) * q.x * 41.7);
}

// The slope of smooth noise that repeats after so many cells.
vec2 slope(vec2 p, float around) {
    vec2 i = floor(p);
    vec2 f = p - i;
    vec2 u = f * f * f * (f * (f * 6.0 - 15.0) + 10.0);
    vec2 du = 30.0 * f * f * (f * (f - 2.0) + 1.0);
    float a = knot(i, around);
    float b = knot(i + vec2(1.0, 0.0), around);
    float c = knot(i + vec2(0.0, 1.0), around);
    float d = knot(i + vec2(1.0, 1.0), around);
    return du * (vec2(b - a, c - a) + (a - b - c + d) * u.yx);
}

// place: repeats after 1024 blocks. foot: how much water one pixel covers; finer waves than that are left out.
vec3 waves(vec2 place, float time, float foot) {
    vec2 s = slope(place * 0.28125 + time * vec2(0.17, 0.09), 288.0) * 0.050 * (1.0 - smoothstep(0.5, 2.0, foot * 0.28));
    s += slope(place * 0.65625 + time * vec2(-0.21, 0.26), 672.0) * 0.050 * (1.0 - smoothstep(0.5, 2.0, foot * 0.66));
    s += slope(place.yx * 1.5 + time * vec2(0.38, -0.30), 1536.0).yx * 0.036 * (1.0 - smoothstep(0.5, 2.0, foot * 1.5));
    s += slope(place * 3.125 + time * vec2(0.50, 0.61), 3200.0) * 0.022 * (1.0 - smoothstep(0.5, 2.0, foot * 3.1));
    return normalize(vec3(-s.x, 1.0, -s.y));
}

// Where the picture before this one has a direction.
vec2 pastPlace(vec3 w) {
    vec3 d = normalize(vec3(dot(PastX.xyz, w), dot(PastY.xyz, w), dot(PastZ.xyz, w)));
    vec2 p;
    if (Past.x < 1.5) {
        p = vec2(atan(d.x, -d.z) / PI, asin(clamp(d.y, -1.0, 1.0)) / (PI * 0.5));
    } else {
        float r = min(acos(clamp(d.y, -1.0, 1.0)) / Past.y, 0.985);
        p = d.xz / max(length(d.xz), 1e-5) * r;
    }
    return vec2(p.x, -p.y) * 0.5 + 0.5;
}

vec3 mirrored(vec3 from, vec3 ray) {
    if (Past.z < 0.5) { return Fog.rgb; }
    from += vec3(PastX.w, PastY.w, PastZ.w);
    vec3 towards = ray;
    float before = 0.0;
    float t = 0.7;
    for (int i = 0; i < 13; i++) {
        vec3 q = from + ray * t;
        float there = textureLod(PastRaysSampler, pastPlace(q), 0.0).g * 1000.0;
        float len = length(q);
        if (there > 0.0 && len > there && len < there + 1.5 + (t - before) * 1.5) {
            for (int j = 0; j < 4; j++) {
                float middle = (before + t) * 0.5;
                q = from + ray * middle;
                there = textureLod(PastRaysSampler, pastPlace(q), 0.0).g * 1000.0;
                if (there > 0.0 && length(q) > there) { t = middle; } else { before = middle; }
            }
            towards = from + ray * t;
            break;
        }
        before = t;
        t *= 1.6;
    }
    return textureLod(PastSampler, pastPlace(towards), 0.0).rgb;
}
