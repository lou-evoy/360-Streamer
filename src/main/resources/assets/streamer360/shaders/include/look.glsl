// What the passes of the mod's own look share. Directions: front -Z, top +Y (capture/Face.java); world positions are
// relative to the camera. Filled by capture/Look.java.

layout(std140) uniform S360Look {
    vec4 Mode;        // 1 equirectangular, 2 fisheye, 3 window; half the fisheye's angle; view; samples per side, 0 to sharpen
    vec4 Size;        // of the target, and one over it
    vec4 Bounds;      // the view's left and bottom tangent, its width and height
    vec4 AxisRight;   // w: forward.z of the window
    vec4 AxisUp;
    vec4 AxisForward;
    vec4 WindowRight; // w: forward.x
    vec4 WindowUp;    // w: forward.y
    vec4 WorldX;      // rows: from the picture's space to the world's
    vec4 WorldY;
    vec4 WorldZ;
    vec4 Depth;       // the projection's m22 and m32; 1 where depth is stored from 0 to 1; 1 by day, 0 at night
    vec4 SunX;        // rows: from the world to the sun map
    vec4 SunY;
    vec4 SunZ;
    vec4 Light;       // towards the sun or moon; how strong it is
    vec4 LightColor;  // w: godrays
    vec4 ShadeColor;  // w: blocks the sun map reaches
    vec4 Clouds;      // the camera's place in the pattern; the clouds' bottom above it; opacity
    vec4 CloudColor;  // w: blocks until the pattern repeats
    vec4 Dusk;        // the light of a low sun; how much of it there is
    vec4 Fog;         // its colour; how thick it is at sea level
    vec4 Place;       // the camera's place, x and z repeating after 1024 blocks; seconds
    vec4 PastX;       // rows: from the world to the space of the picture before; how far the camera moved since
    vec4 PastY;
    vec4 PastZ;
    vec4 Past;        // that picture's mode and half angle; 1 when there is one
    vec4 Zenith;      // the sky overhead; blocks the world is drawn to
    vec4 Horizon;     // the sky's edge; 1 at night
    vec4 Backdrop;    // what the game leaves behind sun, moon and stars; 1 where this look makes the sky, up to 2 in rain
    vec4 Sun;         // towards the sun, also when it is down; how much the air around it shines
};

const float PI = 3.14159265358979;

// p: -1 to 1 across the picture, y up.
vec3 direction(vec2 p) {
    if (Mode.x < 1.5) {
        float longitude = p.x * PI;
        float latitude = p.y * PI * 0.5;
        return vec3(sin(longitude) * cos(latitude), sin(latitude), -cos(longitude) * cos(latitude));
    }
    if (Mode.x < 2.5) {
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

vec3 toWorld(vec3 d) {
    return vec3(dot(WorldX.xyz, d), dot(WorldY.xyz, d), dot(WorldZ.xyz, d));
}

// How far along the view's axis; far away where nothing was drawn.
float along(float depth) {
    float z = Depth.z > 0.5 ? depth : depth * 2.0 - 1.0;
    return depth <= 0.0 ? 1e5 : Depth.y / (z + Depth.x);
}

vec3 sunPlace(vec3 p) {
    return vec3(dot(SunX.xyz, p) + SunX.w, dot(SunY.xyz, p) + SunY.w, dot(SunZ.xyz, p) + SunZ.w);
}

// How much of what is so far away the mist hides; it is thinner higher up.
float mist(vec3 ray, float far) {
    const float HIGH = 38.0;
    float rise = ray.y * far / HIGH;
    float mean = abs(rise) < 1e-3 ? 1.0 : (1.0 - exp(-clamp(rise, -40.0, 40.0))) / rise;
    return 1.0 - exp(-Fog.w * exp(-max(Place.y - 63.0, 0.0) / HIGH) * min(mean, 3.0) * far);
}

// Same for every frame, so a still picture stays still.
float grain(vec2 pixel) {
    return fract(52.9829189 * fract(dot(floor(pixel), vec2(0.06711056, 0.00583715))));
}
