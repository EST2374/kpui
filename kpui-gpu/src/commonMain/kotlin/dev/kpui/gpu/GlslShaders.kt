package dev.kpui.gpu

import dev.kpui.FinishLight

/**
 * The shaders of the GPU renderer once more, in GLSL ES 3.00, which WebGL 2 and OpenGL ES 3.0
 * read: for browsers without WebGPU and for machines without a usable Vulkan. They are [Shaders]
 * function for function, so that the two draw the same pixels. A change to one is a change to the
 * other; the galleries of `kpui-web` and `kpui-native` hold both against the same pictures.
 * [GlRenderer] draws with them.
 *
 * What OpenGL ES 3.0 lacks decides the differences:
 *
 * - **No storage buffers.** The instances are in a texture of four floats a texel,
 *   [INSTANCE_ROW] texels wide, and `at(index)` reads the `vec4` that WGSL's
 *   `instances[index]` is, as GPUI's WebGL shaders do.
 * - **No first instance.** `gl_InstanceID` counts from zero in every draw call, so the first
 *   instance of the call comes as the uniform `u_first`.
 * - **The window's origin is at the bottom left.** Clip space is the same, so pictures are the
 *   right way up, but `gl_FragCoord` counts rows from the bottom: `pixel()` turns it into the
 *   position the WGSL shaders get. A layer's texture is read back row for row as it was
 *   written, so it needs no turning over; one drawn at another size or turned counts its rows
 *   from the top to find where a pixel came from.
 * - **One shader per stage and program**, where WGSL has one module with entry points.
 */
object GlslShaders {
    private const val INSTANCE_SHIFT = 10

    /** Texels in a row of an instance texture: a power of two, so `at` finds a texel by shifting. */
    const val INSTANCE_ROW = 1 shl INSTANCE_SHIFT

    // `#version` must be the first line of a shader. `half`, `input`, `sample` and `filter` are
    // reserved words here, `distance` and `step` functions: the names differ from the WGSL's there.
    private const val COMMON = """#version 300 es
precision highp float;
precision highp int;
precision highp sampler2D;

uniform vec2 u_viewport;
uniform sampler2D u_instances;
uniform sampler2D u_page;

vec4 at(int index) {
    return texelFetch(u_instances, ivec2(index & ${INSTANCE_ROW - 1}, index >> $INSTANCE_SHIFT), 0);
}
"""

    private const val VERTEX = COMMON + """
uniform int u_first;
flat out int v_instance;

const vec2 CORNERS[6] = vec2[6](
    vec2(0.0, 0.0), vec2(1.0, 0.0), vec2(0.0, 1.0),
    vec2(1.0, 0.0), vec2(1.0, 1.0), vec2(0.0, 1.0)
);

vec4 clip_space(vec2 p) {
    return vec4(p.x / u_viewport.x * 2.0 - 1.0, 1.0 - p.y / u_viewport.y * 2.0, 0.0, 1.0);
}

// The corner of this vertex of the two triangles of a box from lo to hi.
void place(vec2 lo, vec2 hi, int instance) {
    gl_Position = clip_space(mix(lo, hi, CORNERS[gl_VertexID]));
    v_instance = instance;
}
"""

    private const val FRAGMENT = COMMON + """
flat in int v_instance;
out vec4 frag_color;

// The middle of this pixel, counted from the top left as the window counts.
vec2 pixel() {
    return vec2(gl_FragCoord.x, u_viewport.y - gl_FragCoord.y);
}

// Signed distance to a box from lo to hi with corner radii r (top left, top right, bottom
// right, bottom left), each clamped to half the shorter side. Negative inside.
float rounded_box(vec2 p, vec2 lo, vec2 hi, vec4 r) {
    vec2 half_size = (hi - lo) * 0.5;
    vec2 q = p - (lo + hi) * 0.5;
    float corner = r.z;
    if (q.x < 0.0) {
        if (q.y < 0.0) { corner = r.x; } else { corner = r.w; }
    } else if (q.y < 0.0) {
        corner = r.y;
    }
    float radius = min(corner, min(half_size.x, half_size.y));
    vec2 d = abs(q) - half_size + vec2(radius);
    return length(max(d, vec2(0.0))) + min(max(d.x, d.y), 0.0) - radius;
}

float coverage(float d) {
    return clamp(0.5 - d, 0.0, 1.0);
}

// How much of the pixel at p a rounded box covers; see Shaders.WGSL and CpuRenderer.boxCoverage.
float box_coverage(vec2 p, vec2 lo, vec2 hi, vec4 r) {
    float x = clamp(min(p.x + 0.5, hi.x) - max(p.x - 0.5, lo.x), 0.0, 1.0);
    float y = clamp(min(p.y + 0.5, hi.y) - max(p.y - 0.5, lo.y), 0.0, 1.0);
    float area = x * y;
    if (area <= 0.0) {
        return 0.0;
    }
    return min(area, coverage(rounded_box(p, lo, hi, r)));
}

// How much of the pixel at p a clip (left, top, right, bottom and radii) leaves.
float clip_coverage(vec2 p, vec4 rect, vec4 radii) {
    if (any(greaterThan(radii, vec4(0.0)))) {
        return coverage(rounded_box(p, rect.xy, rect.zw, radii));
    }
    float x = clamp(min(p.x + 0.5, rect.z) - max(p.x - 0.5, rect.x), 0.0, 1.0);
    float y = clamp(min(p.y + 0.5, rect.w) - max(p.y - 0.5, rect.y), 0.0, 1.0);
    return x * y;
}
"""

    // -----------------------------------------------------------------------------------------
    // Quads: 13 vec4s. Bounds, radii, border widths (top, right, bottom, left), border colour,
    // clip, clip radii, gradient line, stop positions, four stop colours, stop count.
    // -----------------------------------------------------------------------------------------

    const val QUAD_VERTEX = VERTEX + """
flat out vec4 v_plain;

// Whether each pixel of the quad has its one colour and nothing else: see Shaders.WGSL.
bool quad_is_plain(int base) {
    vec4 b = at(base);
    vec4 clip = at(base + 4);
    return at(base + 12).x <= 1.0
        && all(lessThanEqual(at(base + 1), vec4(0.0)))
        && all(lessThanEqual(at(base + 5), vec4(0.0)))
        && (at(base + 3).a <= 0.0 || all(lessThanEqual(at(base + 2), vec4(0.0))))
        && b == floor(b) && clip == floor(clip);
}

void main() {
    int i = gl_InstanceID + u_first;
    int base = i * 13;
    vec4 b = at(base);
    vec2 lo = b.xy - vec2(1.0);
    vec2 hi = b.xy + b.zw + vec2(1.0);
    v_plain = vec4(-1.0);
    if (quad_is_plain(base)) {
        vec4 clip = at(base + 4);
        lo = max(b.xy, clip.xy);
        hi = max(lo, min(b.xy + b.zw, clip.zw));
        vec4 fill = at(base + 8);
        v_plain = vec4(fill.rgb * fill.a, fill.a);
    }
    place(lo, hi, i);
}
"""

    const val QUAD_FRAGMENT = FRAGMENT + """
flat in vec4 v_plain;

vec4 fill_at(int base, vec2 p) {
    int count = int(at(base + 12).x);
    if (count <= 1) {
        return at(base + 8);
    }
    vec4 line = at(base + 6);
    vec2 d = line.zw - line.xy;
    float length2 = dot(d, d);
    float t = 0.0;
    if (length2 > 0.0) {
        t = dot(p - line.xy, d) / length2;
    }
    vec4 positions = at(base + 7);
    if (t <= positions.x) {
        return at(base + 8);
    }
    for (int k = 1; k < count; k++) {
        float p1 = positions[k];
        if (t <= p1) {
            float p0 = positions[k - 1];
            float f = 1.0;
            if (p1 > p0) {
                f = (t - p0) / (p1 - p0);
            }
            return mix(at(base + 7 + k), at(base + 8 + k), f);
        }
    }
    return at(base + 7 + count);
}

void main() {
    if (v_plain.a >= 0.0) {
        frag_color = v_plain;
        return;
    }
    int base = v_instance * 13;
    vec2 p = pixel();
    float clip = clip_coverage(p, at(base + 4), at(base + 5));
    if (clip <= 0.0) {
        frag_color = vec4(0.0);
        return;
    }
    vec4 b = at(base);
    vec2 lo = b.xy;
    vec2 hi = b.xy + b.zw;
    vec4 radii = at(base + 1);
    float outer = box_coverage(p, lo, hi, radii);
    if (outer <= 0.0) {
        frag_color = vec4(0.0);
        return;
    }
    vec4 fill = fill_at(base, p);
    vec4 color = vec4(fill.rgb * fill.a, fill.a) * outer;
    vec4 widths = at(base + 2);
    vec4 border = at(base + 3);
    if (border.a > 0.0 && any(greaterThan(widths, vec4(0.0)))) {
        // The inner edge of the border; its corners are rounded less by the widths that meet there.
        vec2 inner_lo = lo + vec2(widths.w, widths.x);
        vec2 inner_hi = hi - vec2(widths.y, widths.z);
        float inner = 0.0;
        if (inner_hi.x > inner_lo.x && inner_hi.y > inner_lo.y) {
            vec4 meet = vec4(
                max(widths.x, widths.w), max(widths.x, widths.y), max(widths.z, widths.y), max(widths.z, widths.w)
            );
            inner = box_coverage(p, inner_lo, inner_hi, max(vec4(0.0), radii - meet));
        }
        // The border is drawn over the fill, as two draws would be.
        float cover = outer * (1.0 - inner) * border.a;
        color = vec4(border.rgb * cover, cover) + color * (1.0 - cover);
    }
    frag_color = color * clip;
}
"""

    // -----------------------------------------------------------------------------------------
    // Shadows: 8 vec4s. Bounds, radii, colour, sigma, clip, clip radii, the box casting it, its radii.
    // -----------------------------------------------------------------------------------------

    const val SHADOW_VERTEX = VERTEX + """
void main() {
    int i = gl_InstanceID + u_first;
    vec4 b = at(i * 8);
    float reach = 3.0 * at(i * 8 + 3).x + 1.0;
    place(b.xy - vec2(reach), b.xy + b.zw + vec2(reach), i);
}
"""

    const val SHADOW_FRAGMENT = FRAGMENT + """
// The error function, to within 0.0005: Abramowitz and Stegun 7.1.27.
float erf(float x) {
    float a = abs(x);
    float t = 1.0 + (0.278393 + (0.230389 + 0.078108 * (a * a)) * a) * a;
    t = t * t;
    float value = 1.0 - 1.0 / (t * t);
    return x < 0.0 ? -value : value;
}

float gaussian(float x, float sigma) {
    return exp(-(x * x) / (2.0 * sigma * sigma)) / (sqrt(2.0 * 3.14159265) * sigma);
}

float blurred_row(float x, float y, float sigma, float corner, vec2 half_size) {
    float delta = min(half_size.y - corner - abs(y), 0.0);
    float curved = half_size.x - corner + sqrt(max(0.0, corner * corner - delta * delta));
    float scale = sqrt(0.5) / sigma;
    return 0.5 * (erf((x + curved) * scale) - erf((x - curved) * scale));
}

// A box of half size half_size with corners of corner, blurred with a Gaussian of sigma, at p
// from its centre: exact along x, four samples along y. Evan Wallace's method, as in GPUI.
float blurred_box(vec2 p, vec2 half_size, float sigma, float corner) {
    float radius = min(corner, min(half_size.x, half_size.y));
    float low = p.y - half_size.y;
    float high = p.y + half_size.y;
    float start = clamp(-3.0 * sigma, low, high);
    float end = clamp(3.0 * sigma, low, high);
    float stride = (end - start) / 4.0;
    float y = start + stride * 0.5;
    float value = 0.0;
    for (int i = 0; i < 4; i++) {
        value += blurred_row(p.x, p.y - y, sigma, radius, half_size) * gaussian(y, sigma) * stride;
        y += stride;
    }
    return clamp(value, 0.0, 1.0);
}

void main() {
    int base = v_instance * 8;
    vec2 p = pixel();
    float clip = clip_coverage(p, at(base + 4), at(base + 5));
    if (clip <= 0.0) {
        frag_color = vec4(0.0);
        return;
    }
    vec4 hole_box = at(base + 6);
    float hole = box_coverage(p, hole_box.xy, hole_box.xy + hole_box.zw, at(base + 7));
    if (hole >= 1.0) {
        frag_color = vec4(0.0);
        return;
    }
    vec4 b = at(base);
    vec2 lo = b.xy;
    vec2 hi = b.xy + b.zw;
    vec4 r = at(base + 1);
    float sigma = at(base + 3).x;
    float shade = 0.0;
    if (sigma < 0.05) {
        shade = box_coverage(p, lo, hi, r);
    } else {
        vec2 center = (lo + hi) * 0.5;
        // Each quarter of the box blurs with the radius of its own corner.
        float corner = r.z;
        if (p.x < center.x) {
            if (p.y < center.y) { corner = r.x; } else { corner = r.w; }
        } else if (p.y < center.y) {
            corner = r.y;
        }
        shade = blurred_box(p - center, (hi - lo) * 0.5, sigma, corner);
    }
    vec4 color = at(base + 2);
    float cover = shade * (1.0 - hole) * clip * color.a;
    frag_color = vec4(color.rgb * cover, cover);
}
"""

    // -----------------------------------------------------------------------------------------
    // Glyphs: 5 vec4s. Bounds on whole pixels, tile in the atlas page, colour, clip, clip radii.
    // -----------------------------------------------------------------------------------------

    const val GLYPH_VERTEX = VERTEX + """
void main() {
    int i = gl_InstanceID + u_first;
    vec4 b = at(i * 5);
    place(b.xy, b.xy + b.zw, i);
}
"""

    // The texel of the tile under p: the tile shows texel for pixel.
    private const val TILE_TEXEL = """
vec4 tile_texel(int base, vec2 p) {
    vec4 b = at(base);
    vec2 tile = at(base + 1).xy;
    return texelFetch(u_page, ivec2(tile + floor(p - b.xy)), 0);
}
"""

    const val GLYPH_FRAGMENT = FRAGMENT + TILE_TEXEL + """
void main() {
    int base = v_instance * 5;
    vec2 p = pixel();
    float clip = clip_coverage(p, at(base + 3), at(base + 4));
    vec4 color = at(base + 2);
    float cover = tile_texel(base, p).r * color.a * clip;
    frag_color = vec4(color.rgb * cover, cover);
}
"""

    const val COLOR_GLYPH_FRAGMENT = FRAGMENT + TILE_TEXEL + """
void main() {
    int base = v_instance * 5;
    vec2 p = pixel();
    float clip = clip_coverage(p, at(base + 3), at(base + 4));
    // Colour glyphs bring their own colour, premultiplied; the text's alpha still applies.
    frag_color = tile_texel(base, p) * (at(base + 2).a * clip);
}
"""

    // -----------------------------------------------------------------------------------------
    // Images: 11 vec4s. Bounds, source rectangle in texels, radii, clip, clip radii, opacity
    // and the colour of a tinted image, whose red is -1 for one in its own colours and -2 for one
    // that goes through the colour matrix in the last five: four rows, then what is added.
    // -----------------------------------------------------------------------------------------

    const val IMAGE_VERTEX = VERTEX + """
void main() {
    int i = gl_InstanceID + u_first;
    vec4 b = at(i * 11);
    place(b.xy - vec2(1.0), b.xy + b.zw + vec2(1.0), i);
}
"""

    const val IMAGE_FRAGMENT = FRAGMENT + """
vec4 image_texel(int x, int y, ivec2 size) {
    return texelFetch(u_page, clamp(ivec2(x, y), ivec2(0), size - ivec2(1)), 0);
}

void main() {
    int base = v_instance * 11;
    vec2 p = pixel();
    vec4 b = at(base);
    vec4 source = at(base + 1);
    float clip = clip_coverage(p, at(base + 3), at(base + 4));
    float cover = box_coverage(p, b.xy, b.xy + b.zw, at(base + 2)) * clip * at(base + 5).x;
    if (cover <= 0.0) {
        discard;
    }
    // Bilinear by hand, from inside the source rectangle only (Skia's strict drawing): the
    // same samples on every GPU, and the same as CpuRenderer's.
    vec2 lo = source.xy + vec2(0.5);
    vec2 hi = max(lo, source.xy + source.zw - vec2(0.5));
    vec2 uv = clamp(source.xy + (p - b.xy) / b.zw * source.zw, lo, hi) - vec2(0.5);
    vec2 f = floor(uv);
    vec2 w = uv - f;
    ivec2 i = ivec2(f);
    ivec2 size = textureSize(u_page, 0);
    vec4 top = mix(image_texel(i.x, i.y, size), image_texel(i.x + 1, i.y, size), w.x);
    vec4 low = mix(image_texel(i.x, i.y + 1, size), image_texel(i.x + 1, i.y + 1, size), w.x);
    vec4 texel = mix(top, low, w.y);
    vec3 tint = at(base + 5).yzw;
    if (tint.x < -1.5) {
        // The matrix is for plain colours: the alpha is taken out before and put in again.
        vec4 plain = vec4(texel.a > 0.0 ? texel.rgb / texel.a : vec3(0.0), texel.a);
        vec4 rows = vec4(dot(at(base + 6), plain), dot(at(base + 7), plain), dot(at(base + 8), plain), dot(at(base + 9), plain));
        vec4 changed = clamp(rows + at(base + 10), 0.0, 1.0);
        frag_color = vec4(changed.rgb * changed.a, changed.a) * cover;
        return;
    }
    vec4 color = texel * cover;
    frag_color = tint.x < 0.0 ? color : vec4(tint * color.a, color.a);
}
"""

    // -----------------------------------------------------------------------------------------
    // Triangles: 8 vec4s. Corners 0 and 1, corner 2, a colour per corner, clip, clip radii, the
    // depths of the corners. Not anti-aliased: the rasteriser covers the pixels whose centres
    // are inside. Drawn with three vertices an instance, not six with three that cover nothing.
    // With depths (DRAW_DEPTH_TRIANGLES) a corner's depth, from 0 to 1, goes to OpenGL's -1 to 1,
    // a hair inside so that the nearest corner is not clipped, and a pixel outside the clip
    // writes no depth.
    // -----------------------------------------------------------------------------------------

    private const val TRIANGLE_MAIN = """
out vec4 v_color;

void main() {
    int i = gl_InstanceID + u_first;
    int base = i * 8;
    int k = gl_VertexID;
    vec2 p = at(base + 1).xy;
    if (k == 0) {
        p = at(base).xy;
    } else if (k == 1) {
        p = at(base).zw;
    }
    vec4 c = at(base + 2 + k);
    gl_Position = clip_space(p);
    if (DEPTH) gl_Position.z = (at(base + 7)[k] * 2.0 - 1.0) * 0.9999;
    v_instance = i;
    // Premultiplied before it is blended across the triangle, as CpuRenderer does it.
    v_color = vec4(c.rgb * c.a, c.a);
}
"""

    const val TRIANGLE_VERTEX = VERTEX + "const bool DEPTH = false;\n" + TRIANGLE_MAIN

    /** [TRIANGLE_VERTEX] that places each corner at its depth, for [DEPTH_TRIANGLE_FRAGMENT]. */
    const val DEPTH_TRIANGLE_VERTEX = VERTEX + "const bool DEPTH = true;\n" + TRIANGLE_MAIN

    const val TRIANGLE_FRAGMENT = FRAGMENT + """
in vec4 v_color;

void main() {
    int base = v_instance * 8;
    float clip = clip_coverage(pixel(), at(base + 5), at(base + 6));
    frag_color = v_color * clip;
}
"""

    const val DEPTH_TRIANGLE_FRAGMENT = FRAGMENT + """
in vec4 v_color;

void main() {
    int base = v_instance * 8;
    float clip = clip_coverage(pixel(), at(base + 5), at(base + 6));
    if (clip <= 0.0) discard;
    frag_color = v_color * clip;
}
"""

    // -----------------------------------------------------------------------------------------
    // Triangles with a picture: 11 vec4s. A triangle's eight, then the places of corners 0 and 1
    // in the picture; the place of corner 2, how the picture repeats and whether it is smooth;
    // and the part of the texture that is the picture, in the size that fits.
    // -----------------------------------------------------------------------------------------

    private const val PICTURE_TRIANGLE_MAIN = """
out vec4 v_color;
out vec2 v_place;

void main() {
    int i = gl_InstanceID + u_first;
    int base = i * 11;
    int k = gl_VertexID;
    vec2 p = at(base + 1).xy;
    vec2 place = at(base + 9).xy;
    if (k == 0) {
        p = at(base).xy;
        place = at(base + 8).xy;
    } else if (k == 1) {
        p = at(base).zw;
        place = at(base + 8).zw;
    }
    vec4 c = at(base + 2 + k);
    gl_Position = clip_space(p);
    if (DEPTH) gl_Position.z = (at(base + 7)[k] * 2.0 - 1.0) * 0.9999;
    v_instance = i;
    v_color = vec4(c.rgb * c.a, c.a);
    v_place = place;
}
"""

    const val PICTURE_TRIANGLE_VERTEX = VERTEX + "const bool DEPTH = false;\n" + PICTURE_TRIANGLE_MAIN
    const val DEPTH_PICTURE_TRIANGLE_VERTEX = VERTEX + "const bool DEPTH = true;\n" + PICTURE_TRIANGLE_MAIN

    private const val PICTURE_AT = """
// Which of size texels i is, beyond them as repeat says: 0 the last one, 1 again, 2 mirrored.
int wrap(int i, int size, int repeat) {
    if (repeat == 0) {
        return clamp(i, 0, size - 1);
    }
    int period = size * repeat;
    // What % gives for a negative number is not defined here.
    int m = i - period * int(floor(float(i) / float(period)));
    m = clamp(m, 0, period - 1);
    return m < size ? m : 2 * size - 1 - m;
}

// What the picture in part of the texture shows at place, beyond its edges as repeats says.
vec4 picture_at(vec2 place, ivec4 part, int repeats, float smoothness) {
    int repeat_x = repeats % 3;
    int repeat_y = repeats / 3;
    // Bilinear by hand, as for images, or the texel the place is in.
    vec2 uv = place * vec2(part.zw) - vec2(0.5 * smoothness);
    vec2 f = floor(uv);
    vec2 w = (uv - f) * smoothness;
    ivec2 i = ivec2(f);
    int x0 = part.x + wrap(i.x, part.z, repeat_x);
    int x1 = part.x + wrap(i.x + 1, part.z, repeat_x);
    int y0 = part.y + wrap(i.y, part.w, repeat_y);
    int y1 = part.y + wrap(i.y + 1, part.w, repeat_y);
    vec4 top = mix(texelFetch(u_page, ivec2(x0, y0), 0), texelFetch(u_page, ivec2(x1, y0), 0), w.x);
    vec4 low = mix(texelFetch(u_page, ivec2(x0, y1), 0), texelFetch(u_page, ivec2(x1, y1), 0), w.x);
    return mix(top, low, w.y);
}
"""

    const val PICTURE_TRIANGLE_FRAGMENT = FRAGMENT + PICTURE_AT + """
in vec4 v_color;
in vec2 v_place;

void main() {
    int base = v_instance * 11;
    float clip = clip_coverage(pixel(), at(base + 5), at(base + 6));
    if (clip <= 0.0) discard;
    vec4 how = at(base + 9);
    vec4 seen = picture_at(v_place, ivec4(at(base + 10)), int(how.z), how.w);
    // Where the picture shows nothing there is no depth either; less than half a step of alpha
    // is nothing, however a GPU rounds.
    if (seen.a < 0.002) discard;
    frag_color = v_color * seen * clip;
}
"""

    // -----------------------------------------------------------------------------------------
    // Triangles with a finish, lit at each pixel: 22 vec4s, FinishTriangleInstance has them, and
    // behind the triangles the lights, 20 vec4s each.
    // -----------------------------------------------------------------------------------------

    private const val FINISH_TRIANGLE_MAIN = """
out vec4 v_color;
// The corner's place in space, x and y, and its nearness.
out vec3 v_at;
out vec3 v_face;
out vec2 v_place;

void main() {
    int i = gl_InstanceID + u_first;
    int base = i * 22;
    int k = gl_VertexID;
    vec2 p = at(base + 1).xy;
    vec2 place = at(base + 15).xy;
    if (k == 0) {
        p = at(base).xy;
        place = at(base + 14).xy;
    } else if (k == 1) {
        p = at(base).zw;
        place = at(base + 14).zw;
    }
    gl_Position = clip_space(p);
    if (DEPTH) gl_Position.z = (at(base + 7)[k] * 2.0 - 1.0) * 0.9999;
    v_instance = i;
    vec3 space = at(base + 8 + k).xyz;
    float near = 1.0 / space.z;
    v_color = at(base + 2 + k) * near;
    v_at = vec3(space.xy * near, near);
    v_face = at(base + 11 + k).xyz * near;
    v_place = place * near;
}
"""

    const val FINISH_TRIANGLE_VERTEX = VERTEX + "const bool DEPTH = false;\n" + FINISH_TRIANGLE_MAIN
    const val DEPTH_FINISH_TRIANGLE_VERTEX = VERTEX + "const bool DEPTH = true;\n" + FINISH_TRIANGLE_MAIN

    const val FINISH_TRIANGLE_FRAGMENT = FRAGMENT + PICTURE_AT + """
in vec4 v_color;
in vec3 v_at;
in vec3 v_face;
in vec2 v_place;

// What picture n of a triangle with a finish shows at place.
vec4 finish_picture(int base, int n, vec2 place) {
    int how = int(at(base + 21)[n]);
    return picture_at(place, ivec4(at(base + 17 + n)), how % 9, float(how / 9));
}

// The highlight of a light from l on a surface that faces n, seen from v.
vec3 shine(vec3 n, vec3 v, vec3 l, float nv, float a, vec3 f0) {
    vec3 h = (l + v) / max(length(l + v), 1e-10);
    float nl = max(dot(n, l), 0.0);
    float nh = max(dot(n, h), 0.0);
    float vh = clamp(dot(v, h), 0.0, 1.0);
    float a2 = a * a;
    float d = nh * nh * (a2 - 1.0) + 1.0;
    float seen = 0.5 / max(nl * sqrt(nv * nv * (1.0 - a2) + a2) + nv * sqrt(nl * nl * (1.0 - a2) + a2), 1e-4);
    return (f0 + (1.0 - f0) * pow(1.0 - vh, 5.0)) * (a2 / (d * d) * seen * nl);
}

void main() {
    int base = v_instance * 22;
    float clip = clip_coverage(pixel(), at(base + 5), at(base + 6));
    if (clip <= 0.0) discard;
    float away = 1.0 / v_at.z;
    vec3 space = vec3(v_at.xy * away, away);
    vec2 place = v_place * away;
    vec4 color = v_color * away;
    if (at(base + 17).z > 0.0) {
        vec4 seen = finish_picture(base, 0, place);
        if (seen.a < 0.002) discard;
        color = vec4(color.rgb * seen.rgb / seen.a, color.a * seen.a);
    }
    float metal = at(base + 8).w;
    float rough = at(base + 9).w;
    float open = 1.0;
    if (at(base + 18).z > 0.0) {
        vec4 seen = finish_picture(base, 1, place);
        open = seen.r;
        rough *= seen.g;
        metal *= seen.b;
    }
    vec3 n = normalize(v_face * away);
    if (at(base + 19).z > 0.0) {
        vec4 seen = finish_picture(base, 2, place);
        vec3 e1 = at(base + 9).xyz - at(base + 8).xyz;
        vec3 e2 = at(base + 10).xyz - at(base + 8).xyz;
        vec2 u1 = at(base + 14).zw - at(base + 14).xy;
        vec2 u2 = at(base + 15).xy - at(base + 14).xy;
        float turn = sign(u1.x * u2.y - u1.y * u2.x);
        if (turn != 0.0) {
            vec3 along = (e1 * u2.y - e2 * u1.y) * turn;
            vec3 down = (e2 * u1.x - e1 * u2.x) * turn;
            along -= n * dot(n, along);
            down -= n * dot(n, down);
            vec2 lean = (seen.rg * 2.0 - vec2(1.0 + 1.0 / 255.0)) * at(base + 1).w;
            float rest = sqrt(max(1.0 - dot(lean, lean), 0.02));
            n = normalize(n * rest + along * (lean.x / sqrt(max(dot(along, along), 1e-20)))
                - down * (lean.y / sqrt(max(dot(down, down), 1e-20))));
        }
    }
    vec3 glow = at(base + 16).rgb;
    if (at(base + 20).z > 0.0) glow *= finish_picture(base, 3, place).rgb;
    vec3 extra = glow * glow;

    int light = int(at(base + 1).z);
    float away_from_eye = length(space);
    vec3 v = -space / away_from_eye;
    float nv = max(dot(n, v), 0.02);
    rough = clamp(rough, 0.05, 1.0);
    float a = rough * rough;
    vec3 f0 = mix(vec3(0.04), color.rgb * color.rgb, metal);
    vec4 sun = at(light);
    vec4 sun_color = at(light + 1);
    vec3 lit = at(light + 2).rgb * open + sun_color.rgb * max(dot(n, sun.xyz), 0.0);
    extra += shine(n, v, sun.xyz, nv, a, f0) * sun_color.rgb * sun_color.rgb;
    for (int i = 0; i < min(int(sun.w), ${FinishLight.LAMPS}); i++) {
        vec4 lamp = at(light + 8 + 2 * i);
        vec3 way = lamp.xyz - space;
        float far = length(way);
        if (far >= lamp.w || far == 0.0) continue;
        vec3 l = way / far;
        float left = 1.0 - far / lamp.w;
        vec4 beam = at(light + 9 + 2 * i);
        vec4 aim = at(light + ${8 + 2 * FinishLight.LAMPS} + i);
        float cone = clamp(1.0 + aim.w - dot(l, aim.xyz) * beam.w, 0.0, 1.0);
        vec3 ray = beam.rgb * (left * left * cone);
        lit += ray * max(dot(n, l), 0.0);
        extra += shine(n, v, l, nv, a, f0) * ray * ray;
    }
    float rx = 1.0 - rough;
    float k = min(rx * rx, exp2(-9.28 * nv)) * rx + 0.0425 - 0.0275 * rough;
    vec3 mirrored = f0 * (-1.04 * k + 1.04 - 0.572 * rough) + vec3(1.04 * k - 0.04 + 0.022 * rough);
    float up = dot(2.0 * dot(n, v) * n - v, at(light + 4).xyz);
    float spread = 0.05 + 0.95 * rough;
    vec3 sky = mix(at(light + 6).rgb, at(light + 5).rgb, smoothstep(0.0, 0.6 + 0.4 * rough, up));
    vec3 around = mix(at(light + 7).rgb, sky, smoothstep(-spread, spread * 0.6, up));
    extra += mirrored * around * around * open;

    vec3 plain = min(color.rgb * lit, vec3(1.0));
    vec3 shown = min(sqrt(plain * plain * (1.0 - metal) + extra), vec3(1.0));
    if (sun_color.w > 0.0) {
        float begins = at(light + 2).w;
        vec4 fog = at(light + 3);
        shown = mix(shown, fog.rgb, clamp((away_from_eye - begins) / (fog.w - begins), 0.0, 1.0));
    }
    frag_color = vec4(shown * color.a, color.a) * clip;
}
"""

    // -----------------------------------------------------------------------------------------
    // Layers: a texture as large as the target, drawn onto it with an opacity, one vec4 per layer.
    // -----------------------------------------------------------------------------------------

    const val LAYER_VERTEX = VERTEX + """
void main() {
    place(vec2(0.0), u_viewport, gl_InstanceID + u_first);
}
"""

    private const val LAYER_COLOR = FRAGMENT + """
// The layer's pixel in column p.x and row p.y from the top, nothing beyond its edges. The
// texture's rows count from the bottom, as it was drawn.
vec4 layer_texel(ivec2 p, ivec2 size) {
    if (p.x < 0 || p.y < 0 || p.x >= size.x || p.y >= size.y) {
        return vec4(0.0);
    }
    return texelFetch(u_page, ivec2(p.x, size.y - 1 - p.y), 0);
}

vec4 layer_color() {
    int first = 4 * v_instance;
    vec4 layer = at(first);
    vec4 turn = at(first + 1);
    float scale = layer.y <= 0.0 ? 1.0 : layer.y;
    if (scale == 1.0 && turn.x == 1.0 && turn.y == 0.0) {
        // Row for row as the layer was drawn: both count from the bottom.
        return texelFetch(u_page, ivec2(gl_FragCoord.xy), 0) * layer.x;
    }
    vec2 origin = layer.zw;
    // Back by the angle, then by the size: where this pixel came from.
    vec2 d = pixel() - origin;
    vec2 back = vec2(d.x * turn.x + d.y * turn.y, d.y * turn.x - d.x * turn.y);
    vec2 source = origin + back / scale - vec2(0.5);
    vec2 base = floor(source);
    vec2 f = source - base;
    ivec2 p = ivec2(base);
    ivec2 size = textureSize(u_page, 0);
    vec4 top = mix(layer_texel(p, size), layer_texel(p + ivec2(1, 0), size), f.x);
    vec4 bottom = mix(layer_texel(p + ivec2(0, 1), size), layer_texel(p + ivec2(1, 1), size), f.x);
    float clip = clip_coverage(pixel(), at(first + 2), at(first + 3));
    return mix(top, bottom, f.y) * (layer.x * clip);
}
"""

    const val LAYER_FRAGMENT = LAYER_COLOR + """
void main() {
    frag_color = layer_color();
}
"""

    /** [Shaders.BLEND_FRAGMENT]: the outer layer's texture comes as `u_backdrop`. */
    const val BLEND_FRAGMENT = LAYER_COLOR + """
uniform sampler2D u_backdrop;

vec3 hard_light(vec3 b, vec3 s) {
    vec3 bright = 2.0 * s - 1.0;
    return mix(b + bright - b * bright, 2.0 * b * s, lessThanEqual(s, vec3(0.5)));
}

vec3 soft_light(vec3 b, vec3 s) {
    vec3 lifted = mix(sqrt(b), ((16.0 * b - 12.0) * b + 4.0) * b, lessThanEqual(b, vec3(0.25)));
    return mix(b + (2.0 * s - 1.0) * (lifted - b), b - (1.0 - 2.0 * s) * b * (1.0 - b), lessThanEqual(s, vec3(0.5)));
}

vec3 color_dodge(vec3 b, vec3 s) {
    return mix(min(vec3(1.0), b / max(1.0 - s, vec3(1e-6))), vec3(0.0), lessThanEqual(b, vec3(0.0)));
}

vec3 color_burn(vec3 b, vec3 s) {
    return mix(1.0 - min(vec3(1.0), (1.0 - b) / max(s, vec3(1e-6))), vec3(1.0), greaterThanEqual(b, vec3(1.0)));
}

float luminosity(vec3 c) {
    return dot(c, vec3(0.3, 0.59, 0.11));
}

float saturation(vec3 c) {
    return max(c.x, max(c.y, c.z)) - min(c.x, min(c.y, c.z));
}

vec3 saturated(vec3 c, float s) {
    float range = saturation(c);
    return range <= 0.0 ? vec3(0.0) : (c - min(c.x, min(c.y, c.z))) * s / range;
}

vec3 lit(vec3 color, float l) {
    vec3 c = color + (l - luminosity(color));
    float least = min(c.x, min(c.y, c.z));
    float most = max(c.x, max(c.y, c.z));
    if (least < 0.0) {
        c = l + (c - l) * l / (l - least);
    }
    if (most > 1.0) {
        c = l + (c - l) * (1.0 - l) / (most - l);
    }
    return c;
}

vec3 mixed(int mode, vec3 b, vec3 s) {
    switch (mode) {
        case 1: return b * s;
        case 2: return b + s - b * s;
        case 3: return hard_light(s, b);
        case 4: return min(b, s);
        case 5: return max(b, s);
        case 6: return color_dodge(b, s);
        case 7: return color_burn(b, s);
        case 8: return hard_light(b, s);
        case 9: return soft_light(b, s);
        case 10: return abs(b - s);
        case 11: return b + s - 2.0 * b * s;
        case 12: return lit(saturated(s, saturation(b)), luminosity(b));
        case 13: return lit(saturated(b, saturation(s)), luminosity(b));
        case 14: return lit(s, luminosity(b));
        case 15: return lit(b, luminosity(s));
    }
    return s;
}

void main() {
    vec4 over = layer_color();
    // Row for row, as both layers were drawn.
    vec4 under = texelFetch(u_backdrop, ivec2(gl_FragCoord.xy), 0);
    int mode = int(at(4 * v_instance + 1).z);
    if (mode == 16) {
        frag_color = min(vec4(1.0), over + under);
        return;
    }
    if (mode >= 17) {
        float covers = mode >= 19 ? dot(over.xyz, vec3(0.2126, 0.7152, 0.0722)) : over.w;
        frag_color = under * (mode == 18 || mode == 20 ? 1.0 - covers : covers);
        return;
    }
    vec4 color = over * (1.0 - under.w) + under * (1.0 - over.w);
    color.w = over.w + under.w * (1.0 - over.w);
    if (over.w > 0.0 && under.w > 0.0) {
        vec3 b = min(vec3(1.0), under.xyz / under.w);
        vec3 s = min(vec3(1.0), over.xyz / over.w);
        color.xyz += over.w * under.w * mixed(mode, b, s);
    }
    frag_color = color;
}
"""
}
