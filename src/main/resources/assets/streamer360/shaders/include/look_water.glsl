// Waves on still water, and what they mirror: the picture of the frame before, which holds all directions, so a
// reflection has no edges where one view ends.

// The angle one pixel covers.
float pixelAngle() {
    if (Mode.x < 1.5) { return 2.0 * PI * Size.z; }
    if (Mode.x < 2.5) { return 2.0 * Mode.y * Size.z; }
    return 2.0 * length(WindowUp.xyz) * Size.w;
}

// The same waves at three sizes, each turned another way. turn: tiles along 1024 blocks, whole numbers, so that nothing
// jumps where the place starts again. Gives the slope, and the square of what the smaller copies have averaged away.
void addWaves(inout vec3 sum, vec2 place, vec2 turn, vec2 drift, float strength, float foot) {
    vec2 at = (mat2(turn.x, -turn.y, turn.y, turn.x) * place) / 1024.0 + drift * Place.w;
    float lod = max(log2(foot * length(turn) * 0.25), 0.0); // 256 points in a tile, 1024 blocks.
    vec3 wave = textureLod(WaveSampler, at, lod).xyz;
    sum.xy += (wave.xy * mat2(turn.x, -turn.y, turn.y, turn.x)) * (strength / length(turn));
    sum.z += max(wave.z - dot(wave.xy, wave.xy), 0.0) * strength * strength;
}

vec3 waves(vec2 place, float limit, float down) {
    // A pixel covers a long and narrow piece of water.
    float across = limit * pixelAngle();
    float foot = across * pow(1.0 / max(down, 0.02), 0.85);
    vec3 sum = vec3(0.0);
    addWaves(sum, place, vec2(16.0, 11.0), vec2(0.0030, 0.0014), 0.034, foot);
    addWaves(sum, place, vec2(-23.0, 47.0), vec2(-0.0046, 0.0038), 0.019, foot);
    addWaves(sum, place, vec2(139.0, -86.0), vec2(0.0100, -0.0120), 0.006, foot);
    return sum;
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

// level: the way a still surface would mirror. What is met is looked for along that, so whether anything is does not change
// with every wave. rough: how far waves too small to see spread what they mirror, up and down more than sideways.
vec3 mirrored(vec3 from, vec3 level, vec3 ray, float rough) {
    if (Past.z < 0.5) { return Backdrop.w > 0.5 ? skyColor(ray) : Fog.rgb; }
    from += vec3(PastX.w, PastY.w, PastZ.w);
    vec3 towards = ray;
    bool sky = true;
    float before = 0.0;
    float t = max(0.4, length(from) * 0.03);
    for (int i = 0; i < 15; i++) {
        vec3 q = from + level * t;
        float there = textureLod(PastRaysSampler, pastPlace(q), 0.0).g * 1000.0;
        float len = length(q);
        // The water itself, seen from the side, is no obstacle.
        if (there > 0.0 && len > there && len < there + 1.5 + (t - before) * 1.5 && q.y * there / len > from.y + 0.2) {
            for (int j = 0; j < 4; j++) {
                float middle = (before + t) * 0.5;
                q = from + level * middle;
                there = textureLod(PastRaysSampler, pastPlace(q), 0.0).g * 1000.0;
                if (there > 0.0 && length(q) > there) { t = middle; } else { before = middle; }
            }
            towards = normalize(from + ray * t);
            sky = false;
            break;
        }
        before = t;
        t *= 1.4;
    }
    rough = max(rough, 0.018); // Leaves would sparkle otherwise.
    vec3 side = normalize(vec3(-towards.z, 0.0, towards.x) + 1e-5) * rough * 0.35;
    vec3 sum = vec3(0.0);
    for (int i = 0; i < 4; i++) {
        vec3 w = towards + side * (float(i % 2) * 2.0 - 1.0);
        w.y += rough * (float(i) * 0.6 - 0.8);
        if (sky) { w.y = abs(w.y) + 0.004; }
        sum += textureLod(PastSampler, pastPlace(w), 0.0).rgb;
    }
    return sum * 0.25;
}

// Still water ends a ninth of a block below the top, which nothing else does.
bool isWater(vec3 surface) {
    return abs(fract(Place.y + surface.y) - 0.8879) < 0.0035;
}

// What is under the surface, seen through its waves.
vec3 underWater(vec3 surface, vec2 slope, vec2 size, vec3 straight) {
    vec3 w = surface + vec3(slope.x, 0.0, slope.y) * 1.6;
    vec3 d = WorldX.xyz * w.x + WorldY.xyz * w.y + WorldZ.xyz * w.z;
    vec2 place = placeOf(d);
    if (dot(d, AxisForward.xyz) <= 0.0 || place != clamp(place, 0.0, 1.0)) { return straight; }
    vec3 other = d / dot(d, AxisForward.xyz) * along(texelFetch(DepthSampler, ivec2(place * size), 0).r);
    if (!isWater(toWorld(other))) { return straight; }
    return textureLod(InSampler, place, 0.0).rgb;
}

// Adds what the water mirrors to the light from below it. Gives how much it glitters.
float water(inout vec3 color, vec3 wave, vec3 surface, vec3 look, float lit) {
    vec3 n = normalize(vec3(-wave.x, 1.0, -wave.y));
    float rough = sqrt(wave.z);
    float facing = clamp(dot(-look, n), 0.0, 1.0);
    float back = 0.02 + 0.98 * pow(1.0 - min(facing + rough * 0.6, 1.0), 5.0);
    vec3 bounce = reflect(look, n);
    // Of waves too small to see, the sides that lean this way show most.
    bounce.y = abs(bounce.y) + 0.005 + 0.5 * rough * (1.0 - smoothstep(0.0, 2.5 * rough + 0.01, -look.y));
    bounce = normalize(bounce);
    // What lights it from above colours it, most of all at night, when the game's own light is a strong blue.
    if (Backdrop.w > 0.5) {
        const vec3 GREY = vec3(0.3, 0.59, 0.11);
        vec3 above = skyColor(vec3(0.0, 1.0, 0.0)) + 0.01;
        color = mix(color, above * (dot(color, GREY) / dot(above, GREY)), mix(0.7, 0.2, Depth.w));
    }
    color = mix(color, mirrored(surface, normalize(vec3(look.x, abs(look.y) + 0.01, look.z)), bounce, rough) * vec3(0.84, 0.93, 1.02), back * 0.9);
    // How far the slope here is from the one that would mirror the sun.
    vec3 between = normalize(Light.xyz - look);
    vec2 apart = between.xz / max(between.y, 0.05) + wave.xy;
    float spread = 0.0022 + wave.z;
    float glint = exp(-dot(apart, apart) / spread) * 0.0022 / spread * lit * Light.w;
    glint *= 0.5 + 0.5 * smoothstep(0.02, 0.4, back);
    color += LightColor.rgb * glint * (0.35 + 1.1 * Depth.w);
    return glint;
}
