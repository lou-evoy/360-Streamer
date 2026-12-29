// Lava. Its colours come from the terrain's shaders, see compat/TerrainMarks.java; here wide slow patches of it cool and
// glow, so that the pattern of its blocks does not show from far. Gives how much of it blooms.

float lava(inout vec3 color, vec3 surface, float hot) {
    vec2 at = Place.xz + surface.xz + vec2(0.31, 0.47) * (Place.y + surface.y);
    float a = textureLod(WaveSampler, at * (vec2(23.0) / 1024.0) + vec2(0.0021, 0.0013) * Place.w, 2.0).w;
    float b = textureLod(WaveSampler, at.yx * (vec2(9.0, -9.0) / 1024.0) - vec2(0.0009, 0.0011) * Place.w, 2.0).w;
    float heat = clamp(0.5 + 0.80 * (a * b - 1.1), 0.0, 1.0);
    color *= mix(vec3(0.56, 0.42, 0.34), vec3(1.12, 1.20, 1.30), heat);
    return (0.09 + 0.52 * hot * hot) * (0.5 + 0.7 * heat);
}
