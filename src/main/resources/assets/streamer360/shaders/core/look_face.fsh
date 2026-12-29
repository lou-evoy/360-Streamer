#version 330
#extension GL_ARB_separate_shader_objects : require
#extension GL_ARB_texture_gather : enable

// project_face.fsh with sun shadows and clouds, worked out once for each pixel of the picture.

#include <streamer360:look.glsl>
#include <streamer360:look_sky.glsl>
#include <streamer360:look_clouds.glsl>

uniform sampler2D InSampler;
uniform sampler2D DepthSampler;
uniform sampler2D SunSampler;
uniform sampler2D CloudSampler;
uniform sampler2D CloudsSampler;
uniform sampler2D RaysSampler;
uniform sampler2D PastSampler;
uniform sampler2D PastRaysSampler;
uniform sampler2D WaveSampler;
uniform sampler2D WeatherSampler;

#include <streamer360:look_water.glsl>
#include <streamer360:look_lava.glsl>

layout(location = 0) in vec2 texCoord;

layout(location = 0) out vec4 fragColor;


vec3 seen(vec3 d) {
    return textureLod(InSampler, placeOf(d), 0.0).rgb;
}

// See project_face.fsh.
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
    vec3 sum = centre * w12.x * w12.y + left * w0.x * w12.y + right * w3.x * w12.y + below * w12.x * w0.y
        + above * w12.x * w3.y;
    float weight = w12.x * w12.y + (w0.x + w3.x) * w12.y + w12.x * (w0.y + w3.y);
    vec3 low = min(centre, min(min(left, right), min(below, above)));
    vec3 high = max(centre, max(max(left, right), max(below, above)));
    vec3 slack = (high - low) * 0.1;
    return clamp(sum / weight, low - slack, high + slack);
}

// The point a pixel of the view shows, relative to the camera, in the world.
vec3 pointAt(ivec2 pixel, vec2 size) {
    vec2 tangent = Bounds.xy + (vec2(pixel) + 0.5) / size * Bounds.zw;
    vec3 d = AxisForward.xyz + AxisRight.xyz * tangent.x + AxisUp.xyz * tangent.y;
    return toWorld(d) * along(texelFetch(DepthSampler, pixel, 0).r);
}

// The surface's direction, from the neighbours on the same surface.
vec3 normalAt(ivec2 pixel, vec2 size, vec3 middle) {
    ivec2 last = ivec2(size) - 1;
    vec3 l = middle - pointAt(clamp(pixel - ivec2(1, 0), ivec2(0), last), size);
    vec3 r = pointAt(clamp(pixel + ivec2(1, 0), ivec2(0), last), size) - middle;
    vec3 b = middle - pointAt(clamp(pixel - ivec2(0, 1), ivec2(0), last), size);
    vec3 t = pointAt(clamp(pixel + ivec2(0, 1), ivec2(0), last), size) - middle;
    vec3 across = dot(l, l) < dot(r, r) ? l : r;
    vec3 upward = dot(b, b) < dot(t, t) ? b : t;
    vec3 n = cross(across, upward);
    float len = length(n);
    if (len < 1e-12) { return Light.xyz; }
    n /= len;
    return dot(n, middle) > 0.0 ? -n : n;
}

// 1 in the light. Averages 7 x 7 points of the map, smoothly between them, so an edge glides from point to point.
float sunlit(vec3 p) {
    vec3 place = sunPlace(p);
    vec2 size = vec2(textureSize(SunSampler, 0));
    vec2 at = place.xy * size - 0.5;
    vec2 first = floor(at);
    vec2 f = at - first;
    vec4 z = vec4(place.z);
    float sum = 0.0;
    for (int y = 0; y < 4; y++) {
        vec2 high = y == 0 ? vec2(1.0 - f.y, 1.0) : y < 3 ? vec2(1.0) : vec2(1.0, f.y);
        for (int x = 0; x < 4; x++) {
            vec2 wide = x == 0 ? vec2(1.0 - f.x, 1.0) : x < 3 ? vec2(1.0) : vec2(1.0, f.x);
            vec4 lit = step(textureGather(SunSampler, (first + vec2(x, y) * 2.0 - 2.0) / size), z);
            sum += dot(lit, vec4(wide.x * high.y, wide.y * high.y, wide.y * high.x, wide.x * high.x));
        }
    }
    return sum / 49.0;
}

// The same for leaves: their shadows on one another are what gives them depth.
// What lies within half a block does not count, and what is further darkens it little by little,
// or it would flicker in its own shadow as the sun moves.
float sunlitLeaf(vec3 p) {
    vec3 place = sunPlace(p);
    vec2 size = vec2(textureSize(SunSampler, 0));
    vec2 at = place.xy * size - 0.5;
    vec2 first = floor(at);
    vec2 f = at - first;
    float soft = 1.0 / (1.00 * length(SunZ.xyz));
    float sum = 0.0;
    for (int i = 0; i < 16; i++) {
        ivec2 k = ivec2(i % 4, i / 4);
        vec2 wide = k.x == 0 ? vec2(1.0 - f.x, 1.0) : k.x < 3 ? vec2(1.0) : vec2(1.0, f.x);
        vec2 high = k.y == 0 ? vec2(1.0 - f.y, 1.0) : k.y < 3 ? vec2(1.0) : vec2(1.0, f.y);
        vec4 lit = clamp(1.0 + (place.z - textureGather(SunSampler, (first + vec2(k) * 2.0 - 2.0) / size)) * soft, 0.0, 1.0);
        sum += dot(lit, vec4(wide.x * high.y, wide.y * high.y, wide.y * high.x, wide.x * high.x));
    }
    return sum / 49.0;
}

// Light through the clouds.
float cloudShade(vec3 p) {
    if (Clouds.w <= 0.0 || Light.y < 0.05) { return 1.0; }
    float t = (Clouds.z + 7.0 - p.y) / Light.y;
    if (t < 0.0) { return 1.0; }
    float edge = textureLod(CloudSampler, (Clouds.xy + p.xz + Light.xz * t) / CloudColor.w, 0.0).r;
    return 1.0 - 0.5 * smoothstep(6.0, -10.0, edge);
}

// The small picture of the rays, from its points at the same distance as this one.
float rays(float far) {
    ivec2 last = textureSize(RaysSampler, 0) - 1;
    ivec2 corner = ivec2(floor(texCoord * vec2(last + 1) - 0.5));
    float sum = 0.0;
    float weight = 1e-6;
    for (int i = 0; i < 4; i++) {
        vec2 r = texelFetch(RaysSampler, clamp(corner + ivec2(i & 1, i >> 1), ivec2(0), last), 0).rg;
        float apart = abs(r.g - far) / (min(r.g, far) + 0.001);
        float w = step(1e-6, r.g) / (0.01 + apart * apart * 8.0);
        sum += r.r * w;
        weight += w;
    }
    return sum / weight;
}

void main() {
    vec2 p = texCoord * 2.0 - 1.0;
    p.y *= Mode.x < 2.5 ? -1.0 : 1.0;
    float cover = 1.0;
    if (Mode.x > 1.5 && Mode.x < 2.5) {
        cover = clamp((1.0 - length(p)) * Size.x * 0.5 + 0.5, 0.0, 1.0);
        if (cover <= 0.0) { discard; }
    }
    vec3 d = direction(p);
    if (faceOf(d) != int(Mode.z + 0.5)) { discard; }

    int samples = int(Mode.w + 0.5);
    vec3 color = vec3(0.0);
    if (samples == 0) {
        color = seenSharp(d);
    } else {
        for (int y = 0; y < samples; y++) {
            for (int x = 0; x < samples; x++) {
                vec2 offset = (vec2(x, y) + 0.5) / float(samples) - 0.5;
                color += seen(direction(p + offset * 2.0 * Size.zw));
            }
        }
        color /= float(samples * samples);
    }

    vec2 size = vec2(textureSize(DepthSampler, 0));
    ivec2 pixel = clamp(ivec2(placeOf(d) * size), ivec2(0), ivec2(size) - 1);
    float raw = texelFetch(DepthSampler, pixel, 0).r;
    vec3 ray = toWorld(d);
    float day = Light.w * Depth.w;
    vec3 look = normalize(ray);
    float towards = max(dot(look, Light.xyz), 0.0);
    float limit = 6e4;
    float disc = 0.0;
    float shine = 0.0; // What bloom starts from; kept in the picture's alpha until look_glow.fsh.
    if (raw > 0.0) {
        vec3 surface = ray / dot(d, AxisForward.xyz) * along(raw);
        limit = length(surface);
        // Written by the terrain's shaders, see compat/TerrainMarks.java.
        float mark = texelFetch(InSampler, pixel, 0).a;
        float lamp = clamp((1.0 - mark) / 0.4, 0.0, 1.0);
        bool molten = mark > 0.31 && mark < 0.46;
        shine = mark < 0.31 ? clamp((0.3 - mark) / 0.3, 0.0, 1.0) : 0.0;
        vec3 centre = pointAt(pixel, size);
        bool wet = mark > 0.46 && surface.y < 0.0 && Past.x > 0.5 && isWater(centre);
        bool leaf = !wet && mark > 0.468 && mark < 0.592;
        if (leaf) { lamp = clamp((0.585 - mark) / 0.11, 0.0, 1.0); }
        vec3 n = wet || Light.w > 0.0 ? normalAt(pixel, size, centre) : vec3(0.0, 1.0, 0.0);
        wet = wet && n.y > 0.9; // Sides cross that height too.
        vec3 wave = vec3(0.0);
        if (wet) {
            wave = waves(Place.xz + surface.xz, limit, -look.y);
            if (limit < 48.0) { color = underWater(surface, wave.xy * smoothstep(48.0, 24.0, limit), size, color); }
        }
        float lit = 0.0;
        if (Light.w > 0.0) {
            // The sun shines through leaves, so they are bright from behind as well.
            lit = smoothstep(0.0, 0.4, dot(n, Light.xyz));
            if (leaf) { lit = mix(lit, 1.0, 0.8); }
            float near = 1.0 - smoothstep(ShadeColor.w * 0.8, ShadeColor.w * 0.97, limit);
            if (lit > 0.0 && near > 0.0) {
                float texel = 2.0 * ShadeColor.w / float(textureSize(SunSampler, 0).x);
                lit *= mix(1.0, leaf ? sunlitLeaf(surface + n * texel * 1.5 + Light.xyz * 0.45)
                    : sunlit(surface + n * texel * 3.6 + Light.xyz * 0.03), near);
            }
            lit *= cloudShade(surface);
            // Minecraft darkens sides whatever the sun does; those it shines on get that back.
            float fixedShade = dot(n * n, vec3(0.6, n.y > 0.0 ? 1.0 : 0.5, 0.8));
            vec3 shade = leaf ? ShadeColor.rgb * mix(vec3(1.0), vec3(0.66, 0.71, 0.69), day) : ShadeColor.rgb;
            vec3 sunny = leaf ? LightColor.rgb * mix(vec3(1.0), vec3(1.18, 1.21, 1.06), day) : LightColor.rgb;
            vec3 light = mix(mix(shade, vec3(1.0), lamp * lamp * 0.8), sunny / mix(1.0, fixedShade, 0.65), lit);
            color *= mix(vec3(1.0), light, Light.w);
        }
        // Lamps are warm, most of all where the sun is not.
        color *= 1.0 + vec3(0.68, 0.36, 0.02) * lamp * lamp * lamp * (1.0 - lit * day) * (molten ? 0.0 : 1.0);
        color *= 1.0 + shine * vec3(0.24, 0.20, 0.14);
        if (molten) {
            shine = lava(color, surface, (0.45 - mark) / 0.13);
        } else if (wet) {
            shine = water(color, wave, surface, look, lit) * 0.4;
        }
    } else {
        float orb = 1.0;
        if (Backdrop.w > 0.5) {
            // Sun, moon and stars lie on one even colour; the sky takes its place.
            vec3 body = max(color - Backdrop.rgb, 0.0) / max(1.0 - Backdrop.rgb, 0.1) * smoothstep(-0.02, 0.05, look.y);
            // Darker than that colour are the edges of leaves, as far as they reach into this pixel.
            vec3 edge = (color + 0.05) / (Backdrop.rgb + 0.05);
            body *= unpainted(look);
            orb = smoothstep(0.25, 0.6, max(body.r, max(body.g, body.b))); // Not the bright air around it, or it would lose its corners.
            color = skyColor(look);
            orb *= 1.0 - 0.7 * smoothstep(0.62, 0.80, min(color.r, min(color.g, color.b))); // Nor glare on a sky as pale as itself.
            if (Horizon.w > 0.0) { body += stars(look) * Horizon.w * smoothstep(0.02, 0.35, look.y); }
            color += body * (1.0 - color);
            color = mix(color, vec3(1.0), body.r * step(0.98, dot(look, Sun.xyz)) * 0.7 * (1.0 - Dusk.w)); // The sun is white by day.
            color *= clamp(min(edge.r, min(edge.g, edge.b)), 0.0, 1.0);
        }
        disc = orb * smoothstep(0.93, 0.965, dot(look, Light.xyz)) * smoothstep(0.80, 0.97, min(color.r, min(color.g, color.b)));
        shine = disc * mix(0.35, 0.9, Depth.w) * step(0.0, Light.y);
    }

    if (raw > 0.0) {
        float hidden = mist(look, min(limit, 700.0));
        vec3 air = Fog.rgb;
        if (Backdrop.w > 0.5) {
            // Where the world ends, nothing is left of it but the sky.
            hidden = max(hidden, smoothstep(Zenith.w * 0.78, Zenith.w * 0.97, length(look.xz) * limit));
            if (hidden > 0.002) { air = skyColor(look); }
        }
        color = mix(color, air, hidden);
        shine *= 1.0 - hidden;
    }

    // Richer colours, bark and leaves in the shade kept from going black, and what is too bright eases into white.
    float grey = dot(color, vec3(0.3, 0.59, 0.11));
    float wet = clamp(Backdrop.w - 1.0, 0.0, 1.0);
    if (raw > 0.0) { color *= 1.0 + (0.25 * day + 0.50 * wet) * exp(-grey * mix(11.0, 5.0, wet)); }
    color = max(mix(vec3(grey), color, 1.0 + 0.06 * day - 0.35 * wet * (1.0 - smoothstep(0.12, 0.40, grey))), 0.0);
    color = mix(color, color * color * (3.0 - 2.0 * min(color, 1.0)), 0.24 * day);
    if (raw > 0.0) { color = mix(color, 0.8 + 0.2 * (1.0 - exp((0.8 - color) * 5.0)), step(0.8, color)); }

    vec2 slab = cloudSlab(look);
    if (Clouds.w > 0.0 && limit > slab.x) {
        vec2 half1 = 0.5 / vec2(textureSize(CloudsSampler, 0));
        vec4 cloud = 0.25 * (textureLod(CloudsSampler, texCoord - half1, 0.0) + textureLod(CloudsSampler, texCoord + half1, 0.0)
            + textureLod(CloudsSampler, texCoord + vec2(half1.x, -half1.y), 0.0)
            + textureLod(CloudsSampler, texCoord + vec2(-half1.x, half1.y), 0.0));
        cloud *= raw > 0.0 ? clamp((limit - slab.x) / 40.0, 0.0, 1.0) : 1.0;
        color = color * (1.0 - cloud.a) + cloud.rgb;
        shine *= 1.0 - cloud.a;
    }
    if (Light.w > 0.0 && towards > 0.3) {
        vec3 beams = min(LightColor.rgb * (raw > 0.0 ? 0.8 : 0.4) * rays(limit / 1000.0), 1.0);
        color = 1.0 - (1.0 - min(color, 1.0)) * (1.0 - beams);
    }
    // Rain and snow, nearer than all of that. A single point stands for dry weather.
    if (textureSize(WeatherSampler, 0).x > 1) {
        vec4 wet = textureLod(WeatherSampler, placeOf(d), 0.0);
        // Drops take their colour from what is around them more than from their own blue.
        float pale = dot(wet.rgb, vec3(0.3, 0.45, 0.25));
        color = color * (1.0 - wet.a) + mix(vec3(pale) * vec3(1.95, 2.05, 2.20), wet.rgb, 0.15);
        shine *= 1.0 - wet.a;
    }
    // Rounded up or down by chance, so that smooth colours show no steps.
    color = floor(clamp(color, 0.0, 1.0) * 255.0 + grain(gl_FragCoord.xy)) / 255.0;
    fragColor = vec4(color * cover, shine * cover);
}
