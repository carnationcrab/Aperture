package com.carnationcrab.aperture.camera

/** The Moskva's lens and film in one pass. Plain GLSL ES 3.00, kept apart so that it can be tried outside a phone. */
object DarkroomShader {
    const val VERTEX = """#version 300 es
in vec4 position;
out vec2 at;
void main() {
    gl_Position = position;
    at = position.xy * 0.5 + 0.5;
}"""

    const val FRAGMENT = """#version 300 es
precision highp float;
precision highp sampler2D;
in vec2 at;
out vec4 developed;

uniform sampler2D picture;  // linear when read, with smaller copies of itself
// Red: distance in dioptres / 4. Green: how far that is from the distance set, likewise. Worked out before it is smoothed,
// or halfway between something near and something far there would seem to be something sharp.
uniform sampler2D relief;
uniform sampler2D curves;   // Emulsion.table
uniform sampler2D noise;    // independent bell-shaped noise in each colour, 0.5 in the middle, 1/8 to a deviation
uniform vec2 strip;         // the part of the picture drawn now: from, height
uniform vec2 size;          // of the picture in pixels
uniform float pixelMm;      // on the negative
uniform float own;          // blur the phone's lens has already given, pixels of diameter to a dioptre
uniform float blur;         // blur the Moskva's lens gives, likewise
uniform float widest;       // greatest blur anywhere, pixels of radius
uniform float open;         // Moskva.Lens.open
uniform vec3 lines;         // lines to the millimetre: middle, rim, limit set by the opening
uniform float stops;        // over- or underexposure
uniform vec3 sees;          // colour response; all ones for colour film
uniform float mono;
uniform float grain;        // density noise of one pixel
uniform vec2 seed;

const float FOCAL = 105.0;
const float CORNER = 50.478;
const float TURN = 2.39996323;
const float LOG_LOW = -4.0;
const float LOG_HIGH = 3.0;

vec2 distanceAt(vec2 p) { return texture(relief, p).rg * 4.0; }

// Radius in pixels of what still has to be blurred at a point: what the Moskva does, less what the phone has done.
float coc(float away, float soft) {
    float d = away * 0.5;
    float more = max(blur * blur - own * own, 0.0) * d * d;
    return sqrt(more + soft * soft);
}

float curve(float row, float x) {
    // By hand between two places: not every phone smooths tables this exact.
    float w = float(textureSize(curves, 0).x);
    float p = clamp(x, 0.0, 1.0) * (w - 1.0);
    int i = int(min(floor(p), w - 2.0));
    return mix(texelFetch(curves, ivec2(i, int(row)), 0).r, texelFetch(curves, ivec2(i + 1, int(row)), 0).r, p - float(i));
}

void main() {
    vec2 p = vec2(at.x, strip.x + at.y * strip.y);
    vec2 texel = 1.0 / size;
    vec2 place = (p - 0.5) * size * pixelMm;      // on the negative, millimetres from its middle
    float r = length(place);
    float edge = min(r / CORNER, 1.0);

    // The lens's own softness, as the disc of the same spread.
    float sharp = mix(lines.x, lines.y, edge * edge);
    float perMm = 1.0 / sqrt(1.0 / (sharp * sharp) + 1.0 / (lines.z * lines.z));
    float soft = 2.0 * 0.31 / perMm / pixelMm;

    vec2 here = distanceAt(p);
    float mine = coc(here.g, soft);

    // Light gathered over a spiral. A point gives light here if its own blur reaches this far; what lies behind
    // something sharp must not spill over it.
    vec3 sum = texture(picture, p).rgb;
    float total = 1.0;
    float reach = max(widest, mine);
    float pace = max(0.45, reach * reach / 300.0);
    float radius = pace;
    float angle = 0.0;
    // Wide open the barrel cuts the opening into a cat's eye towards the corners.
    vec2 barrel = place / CORNER * 0.55 * open;
    for (int i = 0; i < 170; i++) {
        if (radius > reach) break;
        vec2 way = vec2(cos(angle), sin(angle));
        vec2 q = p + way * radius * texel;
        vec2 there = distanceAt(q);
        float theirs = coc(there.g, soft);
        // Farther things (fewer dioptres) are kept from bleeding over nearer, sharper ones.
        if (there.r < here.r) theirs = min(theirs, mine * 2.0);
        float m = smoothstep(radius - 0.75, radius + 0.75, theirs);
        vec2 pupil = way * radius / max(theirs, 0.75) + barrel;
        m *= 1.0 - smoothstep(0.95, 1.1, length(pupil)) * step(2.0, theirs) * step(0.001, open);
        vec3 light = textureLod(picture, q, log2(max(1.0, sqrt(pace) * 1.1))).rgb;
        sum += mix(sum / total, light, m);
        total += 1.0;
        radius += pace / radius;
        angle += TURN;
    }
    vec3 light = sum / total;

    // Falling off towards the corners.
    float natural = 1.0 / (1.0 + r * r / (FOCAL * FOCAL));
    light *= natural * natural * (1.0 - 0.5 * open * edge * edge * edge);

    // One thin coat on six surfaces: some light wanders and lands everywhere, most of it near where it came from.
    vec3 all = textureLod(picture, vec2(0.5), 20.0).rgb;
    vec3 around = textureLod(picture, p, log2(max(size.x, size.y) / 9.0)).rgb;
    light = light * 0.955 + all * 0.025 + around * 0.020;

    light *= exp2(stops);
    if (mono > 0.5) light = vec3(dot(light, sees));

    vec3 x = (log(max(light, 1e-6) / 0.18) / log(10.0) - LOG_LOW) / (LOG_HIGH - LOG_LOW);
    vec3 density = vec3(curve(0.0, x.r), curve(1.0, x.g), curve(2.0, x.b));

    // Grain: clumps a little larger than a pixel. There is none where there is no silver, most in the greys.
    vec2 g = p * size / vec2(textureSize(noise, 0)) + seed;
    vec3 fine = (texture(noise, g).rgb - 0.5) * 8.0;
    vec3 coarse = (texture(noise, g * 0.47 + 0.31).rgb - 0.5) * 8.0;
    vec3 speck = fine * 0.75 + coarse * 0.9;
    if (mono > 0.5) speck = speck.ggg;
    density += speck * grain * sqrt(clamp((density - 0.08) / 0.8, 0.0, 1.6));

    vec3 d = density / 3.0;
    developed = vec4(curve(3.0, d.r), curve(4.0, d.g), curve(5.0, d.b), 1.0);
}"""
}
