#version 330
#extension GL_ARB_separate_shader_objects : require
layout(location = 0) in vec2 uiUv;
layout(location = 0) out vec4 fragColor;
layout(std140) uniform LandscapeFrame {
    vec4 Canvas; // attachment width, height, elapsed active seconds, title emphasis
};

float hash(vec2 p) {
    vec3 q = fract(vec3(p.xyx) * .1031);
    q += dot(q, q.yzx + 33.33);
    return fract((q.x + q.y) * q.z);
}

float variation(float x) {
    float cell = floor(x);
    float f = fract(x);
    return mix(hash(vec2(cell, 4.)), hash(vec2(cell + 1., 4.)), f * f * (3. - 2. * f));
}

float terrace(float y, float blockHeight) {
    return floor(y / blockHeight) * blockHeight;
}

bool box(vec2 p, vec2 low, vec2 high) {
    return all(greaterThanEqual(p, low)) && all(lessThan(p, high));
}

float ridge(float x, float base, float length, float offset, float height, float blockHeight) {
    float column = terrace(x, blockHeight);
    float hills = variation(column / length + offset);
    float shelf = variation(column / (length * .28) + offset + 36.);
    return terrace(base + (hills * .78 + shelf * .22) * height, blockHeight);
}

float pines(vec2 p, float ground, float spacing, float seed, float height) {
    float id = floor(p.x / spacing);
    float random = hash(vec2(id, seed));
    float stem = (id + .28 + .44 * random) * spacing;
    float crown = height * (.58 + .42 * hash(vec2(id + 15., seed)));
    float y = p.y - ground;
    float d = abs(p.x - stem);
    float stump = step(d, 1.) * step(0., y) * step(y, crown * .38);
    float tier = fract(y / (crown * .26));
    float needles = (1. - y / crown) * crown * (.26 - tier * .13);
    return max(stump, step(d, floor(needles)) * step(crown * .16, y) * step(y, crown));
}

// Small, stepped islands of cloud with the light catching their lower edges.
vec3 cloud(vec3 color, vec2 p, float bottom, float scale, float seed, vec3 shadow) {
    vec2 q = vec2(floor(p.x / 2.) * 2., p.y - bottom) / scale;
    if (q.y < -5. || q.y > 38.) return color;
    float body = 47. * variation(q.x / 47. + seed) + 15. * variation(q.x / 16. + seed * 3.)
               + 5. * variation(q.x / 5. - seed) - 29.;
    float floorY = floor(variation(q.x / 24. + 15. + seed) * 5.);
    float dy = q.y - floorY;
    if (dy < -2. && dy > -4. && body > 9.) return mix(color, vec3(1., .66, .45), .55);
    if (dy < 0. || dy > body) return color;
    float edge = min(dy, (body - dy) * 1.9);
    vec3 shade = mix(vec3(1., .65, .43), shadow, edge < 1.6 ? .14 : edge < 5. ? .62 : .91);
    return mix(color, shade, .81);
}

const vec2 SUN_POS = vec2(-39., 166.);

vec3 sky(vec2 p, float time) {
    vec3 color = mix(vec3(1., .78, .46), vec3(.96, .43, .36), smoothstep(136., 198., p.y));
    color = mix(color, vec3(.274, .308, .506), smoothstep(175., 250., p.y));
    color = mix(color, vec3(.051, .117, .212), smoothstep(222., 305., p.y));

    // One star per cell at most. The star map stays fixed when motion is disabled.
    vec2 cell = floor(p / 13.);
    float id = hash(cell);
    vec2 star = mod(p, 13.) - floor(2. + 9. * vec2(hash(cell + 1.), hash(cell + 2.)));
    if (id > .54 && abs(star.x) + abs(star.y) <= (id > .963 ? 1. : 0.))
        color += smoothstep(203., 266., p.y) * (.48 + .21 * sin(time * 1.5 + id * 70.)) * vec3(1., .92, .72);

    vec2 sun = p - SUN_POS;
    color += vec3(.26, .32, .13) * exp(-length(sun) / 45.);
    if (max(abs(sun.x), abs(sun.y)) <= 14.) color = vec3(1., 1., .81);
    color = cloud(color, p + vec2(time * .49, 0.), 231., 1.4, 8.3, vec3(.27, .25, .46));
    color = cloud(color, p - vec2(time * .77, 0.), 197., .92, 24.6, vec3(.59, .30, .43));
    return cloud(color, p - vec2(time * .35, 0.), 155., .46, 42.1, vec3(.89, .41, .38));
}

vec3 hills(vec3 color, vec2 p) {
    float dx = abs(p.x - SUN_POS.x);
    float peak = ridge(p.x, 107., 61., 4.8, 42., 2.) + floor(min(43., dx * .36));
    float rim = .55 * variation(p.x * .13) + .45 * variation(p.x * .043);
    if (p.y < peak) {
        float snow = peak - p.y - 13. * rim;
        color = snow < 0. && peak > 156. ? vec3(.94, .58, .46) : vec3(.58, .34, .44);
        if (p.y < peak - 25. * rim || p.x < SUN_POS.x && snow > 0.) color = vec3(.45, .32, .46);
        color = mix(color, vec3(1., .51, .39), .7 * exp(-abs(p.y - 111.) / 20.));
    }
    float mid = ridge(p.x, 91., 42., 17.4, 30., 2.) + floor(min(30., dx * .20));
    if (p.y <= mid + floor(6. * hash(vec2(p.x, 0.))))
        color = mix(vec3(.21, .24, .37), vec3(.69, .39, .45), exp(-abs(p.y - 89.) / 18.));
    float shoreline = ridge(p.x, 75., 36., 23.9, 22., 1.);
    float trees = pines(p, ridge(terrace(p.x, 6.) + 3., 75., 36., 23.9, 22., 1.) - 2., 6., 8., 18.);
    if (p.y < shoreline || trees > 0.) color = mix(vec3(.097, .17, .26), vec3(.28, .27, .35), exp(-dx / 42.));
    return color + vec3(.31, .12, .035) * exp(-length(p - SUN_POS) / 36.);
}

vec3 river(vec2 p, float time) {
    float depth = 75. - p.y;
    float row = floor(p.y / 2.);
    float wave = variation((p.x + time * 1.25) / 10. + hash(vec2(row, 20.)) * 40.);
    float dx = abs(p.x - SUN_POS.x + 5. * (wave - .45));
    vec3 color = mix(vec3(.046, .163, .23), vec3(.38, .34, .47), exp(-depth / 24.));
    color += (.10 * wave - .05) + vec3(.46, .122, .105) * exp(-dx / (24. + depth * .25));
    float glint = step(.43, wave) * step(.52, hash(vec2(p.y, 4.)));
    if (glint > 0.) color += vec3(.67, .48, .205) * exp(-dx / (10. + depth * .27));
    if (dx < 17. * wave && glint > 0.) color = vec3(1., .81, .47);
    return color;
}

vec3 stone(vec2 p, vec3 base) {
    float row = floor(p.y / 4.);
    vec2 brick = vec2(floor((p.x + mod(row, 2.) * 3.) / 6.), row);
    float mortar = max(1. - step(1., mod(p.y, 4.)), 1. - step(1., mod(p.x + mod(row, 2.) * 3., 6.)));
    return base * (.89 + .20 * hash(brick) - .20 * mortar);
}

vec3 outpost(vec3 color, vec2 p, float time) {
    // The dock and its reflection sit below the stair approach to the tower.
    if (box(p, vec2(-38., 58.), vec2(-19., 61.))) color = vec3(.122, .102, .082);
    if (box(p, vec2(-38., 61.), vec2(-19., 63.))) color = vec3(.315, .252, .183) * (.84 + .21 * hash(vec2(floor(p.x / 3.), 0.)));
    if (box(p, vec2(-36., 53.), vec2(-34., 68.)) || box(p, vec2(-24., 54.), vec2(-22., 66.))) color = vec3(.133, .112, .096);

    float footpath = 63. + clamp(floor((p.x + 20.) / 4.), 0., 9.) * 2.;
    if (p.x >= -20. && p.x < 18. && p.y >= footpath && p.y < footpath + 3.) color = vec3(.355, .309, .239);

    vec2 tower = p - vec2(8., 79.);
    float depth = floor(max(tower.x - 11., 0.) / 2.);
    bool front = box(tower, vec2(-12., 0.), vec2(11., 54.));
    bool side = tower.x >= 11. && tower.x < 24. && tower.y >= 0. && tower.y < 54. + depth;
    if (front) color = stone(tower, vec3(.428, .298, .296));
    if (side) color = stone(tower - vec2(0., depth), vec3(.185, .169, .256));

    // Battlements cap both faces with two depths of stone.
    float capY = tower.y - depth;
    if (tower.x >= -14. && tower.x < 25. && capY >= 52. && capY < 56.)
        color = tower.x < 11. ? vec3(.63, .415, .318) : vec3(.231, .266, .274);
    if (tower.x >= -14. && tower.x < 25. && capY >= 56. && capY < 61. &&
        (mod(tower.x + 14., 8.) < 5. || tower.x > 22.))
        color = stone(vec2(tower.x, capY), tower.x < 11. ? vec3(.62, .39, .31) : vec3(.240, .272, .278));

    float lamp = .94 + .06 * sin(time * .61) * sin(time * 1.37);
    if (box(tower, vec2(-5., 0.), vec2(3., 15.))) color = vec3(.096, .084, .075);
    if (box(tower, vec2(-4., 0.), vec2(2., 12.))) {
        color = mix(vec3(.357, .219, .117), vec3(.721, .465, .239), clamp(tower.y / 12., 0., 1.)) * lamp;
        if (mod(tower.x, 3.) == 0.) color *= .77;
    }
    if (box(tower, vec2(-5., 30.), vec2(2., 42.))) color = vec3(.096, .105, .101);
    if (box(tower, vec2(-4., 32.), vec2(1., 40.))) color = vec3(1., .87, .56) * lamp;
    if (box(tower, vec2(-2., 31.), vec2(-1., 41.))) color *= .34;
    if (box(tower, vec2(16., 35.), vec2(18., 43.))) color = vec3(.410, .306, .206) * lamp;

    color += vec3(.46, .155, .033) * exp(-length(tower - vec2(-1., 36.)) / 7.) * lamp;
    if (box(tower, vec2(6., 55.), vec2(8., 87.))) color = vec3(.158, .09, .15);
    vec2 flag = tower - vec2(7., 85.);
    flag.y -= floor(1.4 * sin(time * 1.7 + flag.x * .29));
    if (flag.y <= 0. && flag.y > -11. && flag.x < 0. && flag.x > -25. + abs(flag.y + 5.))
        color = flag.y == 0. ? vec3(1., .65, .31) : vec3(.79, .15, .14);
    return color;
}

// Mirroring local x puts the fire on the lit side of both travellers.
vec3 traveller(vec3 color, vec2 p, float facing, vec3 cloak, float light) {
    p.x *= facing;
    if (!box(p, vec2(-13., -1.), vec2(15., 34.))) return color;
    vec3 ink = vec3(.055, .056, .107);
    vec3 rim = vec3(1., .56, .23) * light;
    if (box(p, vec2(-9., 0.), vec2(13., 5.))) color = ink;
    if (box(p, vec2(6., 3.), vec2(13., 8.))) color = vec3(.26, .17, .19);
    if (box(p, vec2(10., 2.), vec2(15., 6.))) color = mix(ink, rim, .21);
    if (box(p, vec2(-8., 3.), vec2(9., 17.))) {
        color = cloak * (p.x <= -6. ? .53 : .80);
        if (p.x >= 4.) color = mix(cloak, rim, .28);
        if (p.x == 8. || p.y == 3.) color = mix(cloak, rim, .64);
    }
    // Hood, cheek and scarf.
    if (box(p, vec2(-9., 16.), vec2(9., 33.))) {
        color = cloak;
        if (p.y < 21. || p.x < -6.) color *= .68;
        if (p.x >= 5.) color = mix(cloak, rim, .48);
        if (p.y == 32. || p.x == 8.) color = rim;
        if (box(p, vec2(6., 18.), vec2(9., 28.))) color = vec3(.37, .18, .16);
        if (box(p, vec2(7., 18.), vec2(10., 25.))) color = vec3(.97, .58, .33) * light;
        if (p.x == 8. && p.y >= 21. && p.y <= 23.) color = ink;
    }
    if (box(p, vec2(-8., 14.), vec2(10., 18.))) color = mix(vec3(.34, .11, .12), rim, p.y == 17. ? .88 : .44);
    if (box(p, vec2(-11., 4.), vec2(3., 15.))) {
        color = p.x < -9. ? ink : vec3(.23, .14, .15);
        if (p.y >= 11.) color = vec3(.39, .22, .18);
        if (p.x == -8. || p.x == 1.) color *= .47;
        if (box(p, vec2(-5., 9.), vec2(-3., 12.))) color = vec3(.88, .57, .28);
    }
    return color;
}

vec3 campsite(vec3 color, vec2 p, float time) {
    if (p.y > 92.) return color;
    vec2 q = p - vec2(3., 39.);
    float flicker = .90 + .06 * sin(time * 4.) + .04 * sin(time * 7.);
    float turf = floor(13. - .20 * abs(q.x) + 8. * variation(p.x * .07));
    float grain = hash(floor(p / vec2(3., 2.)));
    float grass = floor(6. * hash(vec2(p.x, 31.)));
    if (q.y < turf + grass) {
        float pool = length(vec2(q.x, q.y * 2.1));
        color = mix(vec3(.036, .078, .109), vec3(.17, .236, .207), .26 * grain + .40 * step(turf - 3., q.y));
        color += vec3(.71, .29, .075) * flicker * exp(-pool / 24.) * (.75 + .38 * grain);
        if (q.y >= turf + 2. && grass == 5. && abs(q.x) > 42.) color += vec3(.45, .29, .11);
    }
    color = traveller(color, q + vec2(28., 1.), 1., vec3(.086, .43, .46), flicker);
    color = traveller(color, q - vec2(27., 3.), -1., vec3(.71, .235, .15), flicker);
    // Logs, angular tongues of flame and sparks.
    if (abs(q.x) < 13. && abs(q.y - 2.) <= 3.) {
        color = q.y < 2. ? vec3(.15, .081, .105) : vec3(.44, .152, .072);
        if (abs(q.x) >= 9. && q.y >= 0.) color = vec3(.72, .34, .16);
    }
    vec2 flame = floor(q * .5);
    float phase = floor(time * 9.);
    float height = 12. - abs(flame.x) * 2. + 5. * (hash(vec2(flame.x, phase)) - .5);
    float tip = abs(flame.x + floor(1.5 * sin(phase * .48 + flame.y * .83))) + flame.y * .40;
    if (flame.y >= 2. && (flame.y <= height || tip < 4.))
        color = tip < 3.5 ? vec3(1., .96, .59) : tip < 5. ? vec3(1., .55, .062) : vec3(.97, .209, .06);
    vec2 spark = q - vec2(floor(3. * sin(time + q.y * .15)), floor(time * 9.));
    if (abs(q.x) < 13. && q.y > 15. && q.y < 48. && hash(spark) > .988)
        color = vec3(1., .69, .28);
    return color + vec3(.57, .19, .018) * exp(-length(q - vec2(0., 11.)) / 14.) * flicker;
}

vec3 valley(vec2 world, float time) {
    vec2 pixel = floor(world);
    vec3 color = pixel.y < 75. ? river(pixel, time) : hills(sky(pixel, time), pixel);
    // Leave the sun's reflection visible between the trees and the dock.
    vec2 p = pixel - vec2(55., 0.);
    // An asymmetric island leaves the river open at the bottom of the frame.
    float islandOctaves = 12. * variation(p.x / 27. + 26.) + 6. * variation(p.x / 10. + 13.);
    float slope = 81. - .17 * abs(p.x - 91.) + islandOctaves;
    float foundation = 81. - max(0., abs(p.x - 14.) - 17.) * .65;
    float crest = terrace(max(slope, foundation), 2.);
    float bed = terrace(57. - 5. * variation(p.x / 31. + 8.) + .064 * abs(p.x - 61.), 2.);
    if (p.y >= bed && p.y < crest && p.x > -30.) {
        float rock = hash(vec2(floor(p.x / 5.) + mod(floor(p.y / 3.), 2.) * .5, floor(p.y / 3.)));
        float stratum = variation(p.x / 13. + floor(p.y / 5.) * .9);
        color = vec3(.164, .213, .21) * (.84 + .27 * rock + .14 * stratum);
        if (p.y > crest - 4.) color = vec3(.248, .315, .271) * (.82 + .20 * hash(vec2(floor(p.x / 2.), 5.)));
        if (p.y < bed + 2.) color *= .68;
    }
    if (p.x > 35.) {
        float root = terrace(81. - .17 * abs(terrace(p.x, 21.) + 10. - 91.)
            + 12. * variation((terrace(p.x, 21.) + 10.) / 27. + 26.)
            + 6. * variation((terrace(p.x, 21.) + 10.) / 10. + 13.), 2.) - 2.;
        if (pines(p, root, 21., 15., 36.) > 0.) color = vec3(.108, .182, .169) + .036 * hash(vec2(floor(p.x / 2.), floor(p.y / 4.)));
    }
    color = outpost(color, p, time);

    color = campsite(color, pixel, time);
    float bank = ridge(pixel.x, 9., 40., 66., 21., 2.) + min(58., max(0., abs(pixel.x) - 72.) * .43);
    if (pixel.y <= bank) color = vec3(.036, .079, .112) * (.8 + .29 * hash(floor(pixel / 3.)));
    if (pixel.x < -61. || pixel.x > 71.) {
        float height = min(195., 58. + abs(pixel.x - 1.) * .54);
        if (abs(terrace(pixel.x, 38.) + 19.) > 82. && pines(pixel, 28., 38., 44., height) > 0.) color = vec3(.032, .102, .133);
        if (abs(terrace(pixel.x, 54.) + 27.) > 90. && pines(pixel, 11., 54., 12., height * 1.43) > 0.) color = vec3(.029, .066, .092);
    }
    return color;
}

void main() {
    float aspect = Canvas.x / Canvas.y;
    float title = smoothstep(.35, 1., Canvas.w);
    float center = mix(.74, .68, smoothstep(1.0, 1.8, aspect));
    vec2 world = vec2((uiUv.x - center) * aspect * 300., uiUv.y * 300.);
    vec3 color = valley(world, Canvas.z);
    float open = smoothstep(.22, .615, uiUv.x);
    float reveal = (.09 + .91 * open) * (.14 + .86 * smoothstep(0., .12, uiUv.y));
    fragColor = vec4(mix(vec3(.026, .062, .092), color, reveal * (.36 + .64 * title)), 1.);
}
