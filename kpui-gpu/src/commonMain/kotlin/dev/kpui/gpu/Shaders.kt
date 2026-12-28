package dev.kpui.gpu

import dev.kpui.FinishLight

/**
 * The shaders of the GPU renderer, in WGSL: [CpuRenderer] line for line, so that what the tests
 * check on the CPU is what the GPU draws. Kept in common code, where any backend can reach it.
 *
 * Bindings: group 0 holds the viewport (its size in device pixels) and the instances of the
 * draw call's kind as an array of `vec4`s; group 1 the texture an atlas page, an image or a
 * layer is in.
 * Every instance is drawn as two triangles over its box; the fragment shader works out what
 * covers each pixel and returns a premultiplied colour, blended with `one, one - src alpha`.
 * Triangle instances are the exception: they are drawn as the triangle they are, and the
 * last three of the six vertices fall onto the first, where they cover nothing.
 */
object Shaders {
    /** Entry points, in pairs of vertex and fragment shader. */
    const val QUAD_VERTEX = "quad_vertex"
    const val QUAD_FRAGMENT = "quad_fragment"
    const val SHADOW_VERTEX = "shadow_vertex"
    const val SHADOW_FRAGMENT = "shadow_fragment"
    const val GLYPH_VERTEX = "glyph_vertex"
    const val GLYPH_FRAGMENT = "glyph_fragment"
    const val COLOR_GLYPH_FRAGMENT = "color_glyph_fragment"
    const val IMAGE_VERTEX = "image_vertex"
    const val IMAGE_FRAGMENT = "image_fragment"
    const val LAYER_VERTEX = "layer_vertex"
    const val LAYER_FRAGMENT = "layer_fragment"

    /**
     * The fragment shader of a layer that mixes with what is below it ([GpuFrame.layerBlend]),
     * with [LAYER_VERTEX]. It reads the texture of the outer layer as group 2 beside its own as
     * group 1, and gives every pixel of the two mixed: draw it into a cleared texture.
     */
    const val BLEND_FRAGMENT = "blend_fragment"
    const val TRIANGLE_VERTEX = "triangle_vertex"
    const val TRIANGLE_FRAGMENT = "triangle_fragment"

    /**
     * The fragment shader of [GpuFrame.DRAW_DEPTH_TRIANGLES], with [TRIANGLE_VERTEX]: as
     * [TRIANGLE_FRAGMENT], but a pixel outside the clip writes no depth either. Its pipeline
     * has a depth buffer of [DEPTH_FORMAT_NAME], compared with `less-equal` and written.
     */
    const val DEPTH_TRIANGLE_FRAGMENT = "depth_triangle_fragment"

    /** The shaders of [GpuFrame.DRAW_PICTURE_TRIANGLES] and, with a depth buffer, [GpuFrame.DRAW_DEPTH_PICTURE_TRIANGLES]. */
    const val PICTURE_TRIANGLE_VERTEX = "picture_triangle_vertex"
    const val PICTURE_TRIANGLE_FRAGMENT = "picture_triangle_fragment"

    /** The shaders of [GpuFrame.DRAW_FINISH_TRIANGLES] and, with a depth buffer, [GpuFrame.DRAW_DEPTH_FINISH_TRIANGLES]. */
    const val FINISH_TRIANGLE_VERTEX = "finish_triangle_vertex"
    const val FINISH_TRIANGLE_FRAGMENT = "finish_triangle_fragment"

    /** The depth buffer's format for [DEPTH_TRIANGLE_FRAGMENT]: 32-bit floats, which every WebGPU has. */
    const val DEPTH_FORMAT_NAME = "depth32float"

    val WGSL: String = """
struct Viewport {
    size: vec2<f32>,
    unused: vec2<f32>,
}

@group(0) @binding(0) var<uniform> viewport: Viewport;
@group(0) @binding(1) var<storage, read> instances: array<vec4<f32>>;
@group(1) @binding(0) var page: texture_2d<f32>;
@group(2) @binding(0) var backdrop: texture_2d<f32>;

struct Varyings {
    @builtin(position) position: vec4<f32>,
    @location(0) @interpolate(flat) instance: u32,
}

// Corner v (0 to 5) of the two triangles of a box from lo to hi, in clip space.
fn place(lo: vec2<f32>, hi: vec2<f32>, v: u32, instance: u32) -> Varyings {
    var corners = array<vec2<f32>, 6>(
        vec2<f32>(0.0, 0.0), vec2<f32>(1.0, 0.0), vec2<f32>(0.0, 1.0),
        vec2<f32>(1.0, 0.0), vec2<f32>(1.0, 1.0), vec2<f32>(0.0, 1.0),
    );
    let p = mix(lo, hi, corners[v]);
    var out: Varyings;
    out.position = vec4<f32>(p.x / viewport.size.x * 2.0 - 1.0, 1.0 - p.y / viewport.size.y * 2.0, 0.0, 1.0);
    out.instance = instance;
    return out;
}

// Signed distance to a box from lo to hi with corner radii r (top left, top right, bottom
// right, bottom left), each clamped to half the shorter side. Negative inside.
fn rounded_box(p: vec2<f32>, lo: vec2<f32>, hi: vec2<f32>, r: vec4<f32>) -> f32 {
    let half = (hi - lo) * 0.5;
    let q = p - (lo + hi) * 0.5;
    var corner = r.z;
    if (q.x < 0.0) {
        if (q.y < 0.0) { corner = r.x; } else { corner = r.w; }
    } else if (q.y < 0.0) {
        corner = r.y;
    }
    let radius = min(corner, min(half.x, half.y));
    let d = abs(q) - half + vec2<f32>(radius);
    return length(max(d, vec2<f32>(0.0))) + min(max(d.x, d.y), 0.0) - radius;
}

fn coverage(distance: f32) -> f32 {
    return clamp(0.5 - distance, 0.0, 1.0);
}

// How much of the pixel at p a rounded box covers: at most the area of the pixel inside its
// rectangle, which is exact for straight edges and boxes thinner than a pixel, while the
// distance shapes the rounded corners. See CpuRenderer.boxCoverage.
fn box_coverage(p: vec2<f32>, lo: vec2<f32>, hi: vec2<f32>, r: vec4<f32>) -> f32 {
    let x = clamp(min(p.x + 0.5, hi.x) - max(p.x - 0.5, lo.x), 0.0, 1.0);
    let y = clamp(min(p.y + 0.5, hi.y) - max(p.y - 0.5, lo.y), 0.0, 1.0);
    let area = x * y;
    if (area <= 0.0) {
        return 0.0;
    }
    return min(area, coverage(rounded_box(p, lo, hi, r)));
}

// How much of the pixel at p a clip (left, top, right, bottom and radii) leaves.
fn clip_coverage(p: vec2<f32>, rect: vec4<f32>, radii: vec4<f32>) -> f32 {
    if (any(radii > vec4<f32>(0.0))) {
        return coverage(rounded_box(p, rect.xy, rect.zw, radii));
    }
    let x = clamp(min(p.x + 0.5, rect.z) - max(p.x - 0.5, rect.x), 0.0, 1.0);
    let y = clamp(min(p.y + 0.5, rect.w) - max(p.y - 0.5, rect.y), 0.0, 1.0);
    return x * y;
}

// ---------------------------------------------------------------------------------------------
// Quads: 13 vec4s. Bounds, radii, border widths (top, right, bottom, left), border colour,
// clip, clip radii, gradient line, stop positions, four stop colours, stop count.
// ---------------------------------------------------------------------------------------------

struct QuadVaryings {
    @builtin(position) position: vec4<f32>,
    @location(0) @interpolate(flat) instance: u32,
    // The colour of a plain quad, premultiplied; its alpha is negative for any other.
    @location(1) @interpolate(flat) plain: vec4<f32>,
}

// Most of a window's pixels belong to plain quads, the grounds of its panes and rows: one
// colour, no border, no round corner, edges and clip between pixels. Such a quad covers each
// of its pixels whole. It is cut to its clip here, so that a pixel of it costs no more than its
// colour, instead of eight reads and the distance to two boxes.
fn quad_is_plain(base: u32) -> bool {
    let b = instances[base];
    let clip = instances[base + 4u];
    return instances[base + 12u].x <= 1.0
        && all(instances[base + 1u] <= vec4<f32>(0.0))
        && all(instances[base + 5u] <= vec4<f32>(0.0))
        && (instances[base + 3u].a <= 0.0 || all(instances[base + 2u] <= vec4<f32>(0.0)))
        && all(b == floor(b)) && all(clip == floor(clip));
}

@vertex
fn quad_vertex(@builtin(vertex_index) v: u32, @builtin(instance_index) i: u32) -> QuadVaryings {
    let base = i * 13u;
    let b = instances[base];
    var lo = b.xy - vec2<f32>(1.0);
    var hi = b.xy + b.zw + vec2<f32>(1.0);
    var plain = vec4<f32>(-1.0);
    if (quad_is_plain(base)) {
        let clip = instances[base + 4u];
        lo = max(b.xy, clip.xy);
        hi = max(lo, min(b.xy + b.zw, clip.zw));
        let fill = instances[base + 8u];
        plain = vec4<f32>(fill.rgb * fill.a, fill.a);
    }
    let placed = place(lo, hi, v, i);
    var out: QuadVaryings;
    out.position = placed.position;
    out.instance = i;
    out.plain = plain;
    return out;
}

fn fill_at(base: u32, p: vec2<f32>) -> vec4<f32> {
    let count = u32(instances[base + 12u].x);
    if (count <= 1u) {
        return instances[base + 8u];
    }
    let line = instances[base + 6u];
    let d = line.zw - line.xy;
    let length2 = dot(d, d);
    var t = 0.0;
    if (length2 > 0.0) {
        t = dot(p - line.xy, d) / length2;
    }
    let positions = instances[base + 7u];
    if (t <= positions.x) {
        return instances[base + 8u];
    }
    for (var k = 1u; k < count; k++) {
        let p1 = positions[k];
        if (t <= p1) {
            let p0 = positions[k - 1u];
            var f = 1.0;
            if (p1 > p0) {
                f = (t - p0) / (p1 - p0);
            }
            return mix(instances[base + 7u + k], instances[base + 8u + k], f);
        }
    }
    return instances[base + 7u + count];
}

@fragment
fn quad_fragment(input: QuadVaryings) -> @location(0) vec4<f32> {
    if (input.plain.a >= 0.0) {
        return input.plain;
    }
    let base = input.instance * 13u;
    let p = input.position.xy;
    let clip = clip_coverage(p, instances[base + 4u], instances[base + 5u]);
    if (clip <= 0.0) {
        return vec4<f32>(0.0);
    }
    let b = instances[base];
    let lo = b.xy;
    let hi = b.xy + b.zw;
    let radii = instances[base + 1u];
    let outer = box_coverage(p, lo, hi, radii);
    if (outer <= 0.0) {
        return vec4<f32>(0.0);
    }
    let fill = fill_at(base, p);
    var color = vec4<f32>(fill.rgb * fill.a, fill.a) * outer;
    let widths = instances[base + 2u];
    let border = instances[base + 3u];
    if (border.a > 0.0 && any(widths > vec4<f32>(0.0))) {
        // The inner edge of the border; its corners are rounded less by the widths that meet there.
        let inner_lo = lo + vec2<f32>(widths.w, widths.x);
        let inner_hi = hi - vec2<f32>(widths.y, widths.z);
        var inner = 0.0;
        if (inner_hi.x > inner_lo.x && inner_hi.y > inner_lo.y) {
            let meet = vec4<f32>(
                max(widths.x, widths.w), max(widths.x, widths.y), max(widths.z, widths.y), max(widths.z, widths.w),
            );
            inner = box_coverage(p, inner_lo, inner_hi, max(vec4<f32>(0.0), radii - meet));
        }
        // The border is drawn over the fill, as two draws would be.
        let cover = outer * (1.0 - inner) * border.a;
        color = vec4<f32>(border.rgb * cover, cover) + color * (1.0 - cover);
    }
    return color * clip;
}

// ---------------------------------------------------------------------------------------------
// Shadows: 8 vec4s. Bounds, radii, colour, sigma, clip, clip radii, the box casting it, its radii.
// ---------------------------------------------------------------------------------------------

@vertex
fn shadow_vertex(@builtin(vertex_index) v: u32, @builtin(instance_index) i: u32) -> Varyings {
    let b = instances[i * 8u];
    let reach = 3.0 * instances[i * 8u + 3u].x + 1.0;
    return place(b.xy - vec2<f32>(reach), b.xy + b.zw + vec2<f32>(reach), v, i);
}

// The error function, to within 0.0005: Abramowitz and Stegun 7.1.27.
fn erf(x: f32) -> f32 {
    let a = abs(x);
    var t = 1.0 + (0.278393 + (0.230389 + 0.078108 * (a * a)) * a) * a;
    t = t * t;
    let value = 1.0 - 1.0 / (t * t);
    return select(value, -value, x < 0.0);
}

fn gaussian(x: f32, sigma: f32) -> f32 {
    return exp(-(x * x) / (2.0 * sigma * sigma)) / (sqrt(2.0 * 3.14159265) * sigma);
}

fn blurred_row(x: f32, y: f32, sigma: f32, corner: f32, half: vec2<f32>) -> f32 {
    let delta = min(half.y - corner - abs(y), 0.0);
    let curved = half.x - corner + sqrt(max(0.0, corner * corner - delta * delta));
    let scale = sqrt(0.5) / sigma;
    return 0.5 * (erf((x + curved) * scale) - erf((x - curved) * scale));
}

// A box of half size `half` with corners of `corner`, blurred with a Gaussian of `sigma`, at p
// from its centre: exact along x, four samples along y. Evan Wallace's method, as in GPUI.
fn blurred_box(p: vec2<f32>, half: vec2<f32>, sigma: f32, corner: f32) -> f32 {
    let radius = min(corner, min(half.x, half.y));
    let low = p.y - half.y;
    let high = p.y + half.y;
    let start = clamp(-3.0 * sigma, low, high);
    let end = clamp(3.0 * sigma, low, high);
    let step = (end - start) / 4.0;
    var y = start + step * 0.5;
    var value = 0.0;
    for (var i = 0; i < 4; i++) {
        value += blurred_row(p.x, p.y - y, sigma, radius, half) * gaussian(y, sigma) * step;
        y += step;
    }
    return clamp(value, 0.0, 1.0);
}

@fragment
fn shadow_fragment(input: Varyings) -> @location(0) vec4<f32> {
    let base = input.instance * 8u;
    let p = input.position.xy;
    let clip = clip_coverage(p, instances[base + 4u], instances[base + 5u]);
    if (clip <= 0.0) {
        return vec4<f32>(0.0);
    }
    let hole_box = instances[base + 6u];
    let hole = box_coverage(p, hole_box.xy, hole_box.xy + hole_box.zw, instances[base + 7u]);
    if (hole >= 1.0) {
        return vec4<f32>(0.0);
    }
    let b = instances[base];
    let lo = b.xy;
    let hi = b.xy + b.zw;
    let r = instances[base + 1u];
    let sigma = instances[base + 3u].x;
    var shade = 0.0;
    if (sigma < 0.05) {
        shade = box_coverage(p, lo, hi, r);
    } else {
        let center = (lo + hi) * 0.5;
        // Each quarter of the box blurs with the radius of its own corner.
        var corner = r.z;
        if (p.x < center.x) {
            if (p.y < center.y) { corner = r.x; } else { corner = r.w; }
        } else if (p.y < center.y) {
            corner = r.y;
        }
        shade = blurred_box(p - center, (hi - lo) * 0.5, sigma, corner);
    }
    let color = instances[base + 2u];
    let cover = shade * (1.0 - hole) * clip * color.a;
    return vec4<f32>(color.rgb * cover, cover);
}

// ---------------------------------------------------------------------------------------------
// Glyphs: 5 vec4s. Bounds on whole pixels, tile in the atlas page, colour, clip, clip radii.
// ---------------------------------------------------------------------------------------------

@vertex
fn glyph_vertex(@builtin(vertex_index) v: u32, @builtin(instance_index) i: u32) -> Varyings {
    let b = instances[i * 5u];
    return place(b.xy, b.xy + b.zw, v, i);
}

// The texel of the tile under p: the tile shows texel for pixel.
fn tile_texel(base: u32, p: vec2<f32>) -> vec4<f32> {
    let b = instances[base];
    let tile = instances[base + 1u].xy;
    return textureLoad(page, vec2<i32>(tile + floor(p - b.xy)), 0);
}

@fragment
fn glyph_fragment(input: Varyings) -> @location(0) vec4<f32> {
    let base = input.instance * 5u;
    let p = input.position.xy;
    let clip = clip_coverage(p, instances[base + 3u], instances[base + 4u]);
    let color = instances[base + 2u];
    let cover = tile_texel(base, p).r * color.a * clip;
    return vec4<f32>(color.rgb * cover, cover);
}

@fragment
fn color_glyph_fragment(input: Varyings) -> @location(0) vec4<f32> {
    let base = input.instance * 5u;
    let p = input.position.xy;
    let clip = clip_coverage(p, instances[base + 3u], instances[base + 4u]);
    // Colour glyphs bring their own colour, premultiplied; the text's alpha still applies.
    return tile_texel(base, p) * (instances[base + 2u].a * clip);
}

// ---------------------------------------------------------------------------------------------
// Images: 11 vec4s. Bounds, source rectangle in texels, radii, clip, clip radii, opacity
// and the colour of a tinted image, whose red is -1 for one in its own colours and -2 for one
// that goes through the colour matrix in the last five: four rows, then what is added.
// ---------------------------------------------------------------------------------------------

@vertex
fn image_vertex(@builtin(vertex_index) v: u32, @builtin(instance_index) i: u32) -> Varyings {
    let b = instances[i * 11u];
    return place(b.xy - vec2<f32>(1.0), b.xy + b.zw + vec2<f32>(1.0), v, i);
}

fn image_texel(x: i32, y: i32, size: vec2<i32>) -> vec4<f32> {
    return textureLoad(page, clamp(vec2<i32>(x, y), vec2<i32>(0), size - vec2<i32>(1)), 0);
}

@fragment
fn image_fragment(input: Varyings) -> @location(0) vec4<f32> {
    let base = input.instance * 11u;
    let p = input.position.xy;
    let b = instances[base];
    let source = instances[base + 1u];
    let clip = clip_coverage(p, instances[base + 3u], instances[base + 4u]);
    let cover = box_coverage(p, b.xy, b.xy + b.zw, instances[base + 2u]) * clip * instances[base + 5u].x;
    if (cover <= 0.0) {
        discard;
    }
    // Bilinear by hand, from inside the source rectangle only (Skia's strict drawing): the
    // same samples on every GPU, and the same as CpuRenderer's.
    let lo = source.xy + vec2<f32>(0.5);
    let hi = max(lo, source.xy + source.zw - vec2<f32>(0.5));
    let uv = clamp(source.xy + (p - b.xy) / b.zw * source.zw, lo, hi) - vec2<f32>(0.5);
    let f = floor(uv);
    let w = uv - f;
    let i = vec2<i32>(f);
    let size = vec2<i32>(textureDimensions(page));
    let top = mix(image_texel(i.x, i.y, size), image_texel(i.x + 1, i.y, size), w.x);
    let low = mix(image_texel(i.x, i.y + 1, size), image_texel(i.x + 1, i.y + 1, size), w.x);
    let texel = mix(top, low, w.y);
    let tint = instances[base + 5u].yzw;
    if (tint.x < -1.5) {
        // The matrix is for plain colours: the alpha is taken out before and put in again.
        let plain = vec4<f32>(select(vec3<f32>(0.0), texel.rgb / texel.a, texel.a > 0.0), texel.a);
        let rows = vec4<f32>(
            dot(instances[base + 6u], plain), dot(instances[base + 7u], plain),
            dot(instances[base + 8u], plain), dot(instances[base + 9u], plain),
        );
        let changed = clamp(rows + instances[base + 10u], vec4<f32>(0.0), vec4<f32>(1.0));
        return vec4<f32>(changed.rgb * changed.a, changed.a) * cover;
    }
    let color = texel * cover;
    return select(vec4<f32>(tint * color.a, color.a), color, tint.x < 0.0);
}

// ---------------------------------------------------------------------------------------------
// Triangles: 8 vec4s. Corners 0 and 1, corner 2, a colour per corner, clip, clip radii, the
// depth of each corner. Not anti-aliased: the rasteriser covers the pixels whose centres are
// inside. The depths are blended across the triangle on the screen and only matter where the
// pass has a depth buffer (DRAW_DEPTH_TRIANGLES).
// ---------------------------------------------------------------------------------------------

struct TriangleVaryings {
    @builtin(position) position: vec4<f32>,
    @location(0) @interpolate(flat) instance: u32,
    @location(1) color: vec4<f32>,
}

@vertex
fn triangle_vertex(@builtin(vertex_index) v: u32, @builtin(instance_index) i: u32) -> TriangleVaryings {
    let base = i * 8u;
    let k = select(v, 0u, v > 2u);
    var p = instances[base + 1u].xy;
    if (k == 0u) {
        p = instances[base].xy;
    } else if (k == 1u) {
        p = instances[base].zw;
    }
    let c = instances[base + 2u + k];
    let z = instances[base + 7u][k];
    var out: TriangleVaryings;
    out.position = vec4<f32>(p.x / viewport.size.x * 2.0 - 1.0, 1.0 - p.y / viewport.size.y * 2.0, z, 1.0);
    out.instance = i;
    // Premultiplied before it is blended across the triangle, as CpuRenderer does it.
    out.color = vec4<f32>(c.rgb * c.a, c.a);
    return out;
}

@fragment
fn triangle_fragment(input: TriangleVaryings) -> @location(0) vec4<f32> {
    let base = input.instance * 8u;
    let clip = clip_coverage(input.position.xy, instances[base + 5u], instances[base + 6u]);
    return input.color * clip;
}

@fragment
fn depth_triangle_fragment(input: TriangleVaryings) -> @location(0) vec4<f32> {
    let base = input.instance * 8u;
    let clip = clip_coverage(input.position.xy, instances[base + 5u], instances[base + 6u]);
    if (clip <= 0.0) {
        discard;
    }
    return input.color * clip;
}

// ---------------------------------------------------------------------------------------------
// Triangles with a picture: 11 vec4s. A triangle's eight, then the places of corners 0 and 1 in
// the picture; the place of corner 2, how the picture repeats and whether it is smooth; and the
// part of the texture that is the picture, in the size that fits.
// ---------------------------------------------------------------------------------------------

struct PictureTriangleVaryings {
    @builtin(position) position: vec4<f32>,
    @location(0) @interpolate(flat) instance: u32,
    @location(1) color: vec4<f32>,
    @location(2) place: vec2<f32>,
}

@vertex
fn picture_triangle_vertex(@builtin(vertex_index) v: u32, @builtin(instance_index) i: u32) -> PictureTriangleVaryings {
    let base = i * 11u;
    let k = select(v, 0u, v > 2u);
    var p = instances[base + 1u].xy;
    var at = instances[base + 9u].xy;
    if (k == 0u) {
        p = instances[base].xy;
        at = instances[base + 8u].xy;
    } else if (k == 1u) {
        p = instances[base].zw;
        at = instances[base + 8u].zw;
    }
    let c = instances[base + 2u + k];
    let z = instances[base + 7u][k];
    var out: PictureTriangleVaryings;
    out.position = vec4<f32>(p.x / viewport.size.x * 2.0 - 1.0, 1.0 - p.y / viewport.size.y * 2.0, z, 1.0);
    out.instance = i;
    out.color = vec4<f32>(c.rgb * c.a, c.a);
    out.place = at;
    return out;
}

// Which of size texels i is, beyond them as repeat says: 0 the last one, 1 again, 2 mirrored.
fn wrap(i: i32, size: i32, repeat: i32) -> i32 {
    if (repeat == 0) {
        return clamp(i, 0, size - 1);
    }
    let period = size * repeat;
    // Not i % period: the remainder of a negative number is undefined in Vulkan, and NVIDIA's
    // driver takes it as unsigned.
    var m = i - (i / period) * period;
    if (m < 0) {
        m += period;
    }
    return select(2 * size - 1 - m, m, m < size);
}

// What the picture in part of the texture shows at place, beyond its edges as repeats says.
fn picture_at(place: vec2<f32>, part: vec4<i32>, repeats: i32, smoothness: f32) -> vec4<f32> {
    let repeat_x = repeats % 3;
    let repeat_y = repeats / 3;
    // Bilinear by hand, as for images, or the texel the place is in.
    let uv = place * vec2<f32>(part.zw) - vec2<f32>(0.5 * smoothness);
    let f = floor(uv);
    let w = (uv - f) * smoothness;
    let i = vec2<i32>(f);
    let x0 = part.x + wrap(i.x, part.z, repeat_x);
    let x1 = part.x + wrap(i.x + 1, part.z, repeat_x);
    let y0 = part.y + wrap(i.y, part.w, repeat_y);
    let y1 = part.y + wrap(i.y + 1, part.w, repeat_y);
    let top = mix(textureLoad(page, vec2<i32>(x0, y0), 0), textureLoad(page, vec2<i32>(x1, y0), 0), w.x);
    let low = mix(textureLoad(page, vec2<i32>(x0, y1), 0), textureLoad(page, vec2<i32>(x1, y1), 0), w.x);
    return mix(top, low, w.y);
}

@fragment
fn picture_triangle_fragment(input: PictureTriangleVaryings) -> @location(0) vec4<f32> {
    let base = input.instance * 11u;
    let clip = clip_coverage(input.position.xy, instances[base + 5u], instances[base + 6u]);
    if (clip <= 0.0) {
        discard;
    }
    let how = instances[base + 9u];
    let seen = picture_at(input.place, vec4<i32>(instances[base + 10u]), i32(how.z), how.w);
    // Where the picture shows nothing there is no depth either; less than half a step of alpha
    // is nothing, however a GPU rounds.
    if (seen.a < 0.002) {
        discard;
    }
    return input.color * seen * clip;
}

// ---------------------------------------------------------------------------------------------
// Triangles with a finish, lit at each pixel: 22 vec4s, FinishTriangleInstance has them. The
// lights are among the instances as well, 20 vec4s each (kpui-core's FinishLight), behind the
// triangles. What is blended across a triangle is divided by how far each corner is and
// multiplied by it again at the pixel, so that it lies as the camera sees it. What the light
// is made of is explained in kpui-core's FinishShader.
// ---------------------------------------------------------------------------------------------

struct FinishTriangleVaryings {
    @builtin(position) position: vec4<f32>,
    @location(0) @interpolate(flat) instance: u32,
    @location(1) color: vec4<f32>,
    // The corner's place in space, x and y, its nearness, and nothing.
    @location(2) at: vec4<f32>,
    @location(3) face: vec4<f32>,
    @location(4) place: vec2<f32>,
}

@vertex
fn finish_triangle_vertex(@builtin(vertex_index) v: u32, @builtin(instance_index) i: u32) -> FinishTriangleVaryings {
    let base = i * 22u;
    let k = select(v, 0u, v > 2u);
    var p = instances[base + 1u].xy;
    var place = instances[base + 15u].xy;
    if (k == 0u) {
        p = instances[base].xy;
        place = instances[base + 14u].xy;
    } else if (k == 1u) {
        p = instances[base].zw;
        place = instances[base + 14u].zw;
    }
    let z = instances[base + 7u][k];
    let at = instances[base + 8u + k].xyz;
    let near = 1.0 / at.z;
    var out: FinishTriangleVaryings;
    out.position = vec4<f32>(p.x / viewport.size.x * 2.0 - 1.0, 1.0 - p.y / viewport.size.y * 2.0, z, 1.0);
    out.instance = i;
    out.color = instances[base + 2u + k] * near;
    out.at = vec4<f32>(at.xy * near, near, 0.0);
    out.face = vec4<f32>(instances[base + 11u + k].xyz * near, 0.0);
    out.place = place * near;
    return out;
}

// What picture n of a triangle with a finish shows at place.
fn finish_picture(base: u32, n: u32, place: vec2<f32>) -> vec4<f32> {
    let how = i32(instances[base + 21u][n]);
    return picture_at(place, vec4<i32>(instances[base + 17u + n]), how % 9, f32(how / 9));
}

// The highlight of a light from l on a surface that faces n, seen from v.
fn shine(n: vec3<f32>, v: vec3<f32>, l: vec3<f32>, nv: f32, a: f32, f0: vec3<f32>) -> vec3<f32> {
    let h = (l + v) / max(length(l + v), 1e-10);
    let nl = max(dot(n, l), 0.0);
    let nh = max(dot(n, h), 0.0);
    let vh = clamp(dot(v, h), 0.0, 1.0);
    let a2 = a * a;
    let d = nh * nh * (a2 - 1.0) + 1.0;
    let seen = 0.5 / max(nl * sqrt(nv * nv * (1.0 - a2) + a2) + nv * sqrt(nl * nl * (1.0 - a2) + a2), 1e-4);
    return (f0 + (vec3<f32>(1.0) - f0) * pow(1.0 - vh, 5.0)) * (a2 / (d * d) * seen * nl);
}

@fragment
fn finish_triangle_fragment(input: FinishTriangleVaryings) -> @location(0) vec4<f32> {
    let base = input.instance * 22u;
    let clip = clip_coverage(input.position.xy, instances[base + 5u], instances[base + 6u]);
    if (clip <= 0.0) {
        discard;
    }
    let away = 1.0 / input.at.z;
    let at = vec3<f32>(input.at.xy * away, away);
    let place = input.place * away;
    var color = input.color * away;
    if (instances[base + 17u].z > 0.0) {
        let seen = finish_picture(base, 0u, place);
        if (seen.a < 0.002) {
            discard;
        }
        color = vec4<f32>(color.rgb * seen.rgb / seen.a, color.a * seen.a);
    }
    var metal = instances[base + 8u].w;
    var rough = instances[base + 9u].w;
    var open = 1.0;
    if (instances[base + 18u].z > 0.0) {
        let seen = finish_picture(base, 1u, place);
        open = seen.r;
        rough *= seen.g;
        metal *= seen.b;
    }
    var n = normalize(input.face.xyz * away);
    if (instances[base + 19u].z > 0.0) {
        let seen = finish_picture(base, 2u, place);
        let e1 = instances[base + 9u].xyz - instances[base + 8u].xyz;
        let e2 = instances[base + 10u].xyz - instances[base + 8u].xyz;
        let u1 = instances[base + 14u].zw - instances[base + 14u].xy;
        let u2 = instances[base + 15u].xy - instances[base + 14u].xy;
        let turn = sign(u1.x * u2.y - u1.y * u2.x);
        if (turn != 0.0) {
            var along = (e1 * u2.y - e2 * u1.y) * turn;
            var down = (e2 * u1.x - e1 * u2.x) * turn;
            along -= n * dot(n, along);
            down -= n * dot(n, down);
            let lean = (seen.rg * 2.0 - vec2<f32>(1.0 + 1.0 / 255.0)) * instances[base + 1u].w;
            let rest = sqrt(max(1.0 - dot(lean, lean), 0.02));
            n = normalize(n * rest + along * (lean.x / sqrt(max(dot(along, along), 1e-20)))
                - down * (lean.y / sqrt(max(dot(down, down), 1e-20))));
        }
    }
    var glow = instances[base + 16u].rgb;
    if (instances[base + 20u].z > 0.0) {
        glow *= finish_picture(base, 3u, place).rgb;
    }
    var extra = glow * glow;

    let light = u32(instances[base + 1u].z);
    let away_from_eye = length(at);
    let v = -at / away_from_eye;
    let nv = max(dot(n, v), 0.02);
    rough = clamp(rough, 0.05, 1.0);
    let a = rough * rough;
    let f0 = mix(vec3<f32>(0.04), color.rgb * color.rgb, metal);
    let sun = instances[light];
    let sun_color = instances[light + 1u];
    var lit = instances[light + 2u].rgb * open + sun_color.rgb * max(dot(n, sun.xyz), 0.0);
    extra += shine(n, v, sun.xyz, nv, a, f0) * sun_color.rgb * sun_color.rgb;
    for (var i = 0u; i < min(u32(sun.w), ${FinishLight.LAMPS}u); i++) {
        let lamp = instances[light + 8u + 2u * i];
        let way = lamp.xyz - at;
        let far = length(way);
        if (far >= lamp.w || far == 0.0) {
            continue;
        }
        let l = way / far;
        let left = 1.0 - far / lamp.w;
        let beam = instances[light + 9u + 2u * i];
        let aim = instances[light + ${8 + 2 * FinishLight.LAMPS}u + i];
        let cone = clamp(1.0 + aim.w - dot(l, aim.xyz) * beam.w, 0.0, 1.0);
        let ray = beam.rgb * (left * left * cone);
        lit += ray * max(dot(n, l), 0.0);
        extra += shine(n, v, l, nv, a, f0) * ray * ray;
    }
    let rx = 1.0 - rough;
    let k = min(rx * rx, exp2(-9.28 * nv)) * rx + 0.0425 - 0.0275 * rough;
    let mirrored = f0 * (-1.04 * k + 1.04 - 0.572 * rough) + vec3<f32>(1.04 * k - 0.04 + 0.022 * rough);
    let up = dot(2.0 * dot(n, v) * n - v, instances[light + 4u].xyz);
    let spread = 0.05 + 0.95 * rough;
    let sky = mix(instances[light + 6u].rgb, instances[light + 5u].rgb, smoothstep(0.0, 0.6 + 0.4 * rough, up));
    let around = mix(instances[light + 7u].rgb, sky, smoothstep(-spread, spread * 0.6, up));
    extra += mirrored * around * around * open;

    let plain = min(color.rgb * lit, vec3<f32>(1.0));
    var shown = min(sqrt(plain * plain * (1.0 - metal) + extra), vec3<f32>(1.0));
    if (sun_color.w > 0.0) {
        let begins = instances[light + 2u].w;
        let fog = instances[light + 3u];
        shown = mix(shown, fog.rgb, clamp((away_from_eye - begins) / (fog.w - begins), 0.0, 1.0));
    }
    return vec4<f32>(shown * color.a, color.a) * clip;
}

// ---------------------------------------------------------------------------------------------
// Layers: a texture as large as the target, drawn onto it with an opacity, four vec4 per layer:
// the opacity, how many times its size it is drawn and the point it grows and turns around;
// the cosine and the sine of the angle it is turned by, clockwise; and the clip it is drawn
// through with its radii, which only a turned layer has. A layer at its own size that is not
// turned takes each pixel as it is; another takes what the layer has where the pixel came
// from, between the four pixels around that place.
// ---------------------------------------------------------------------------------------------

@vertex
fn layer_vertex(@builtin(vertex_index) v: u32, @builtin(instance_index) i: u32) -> Varyings {
    return place(vec2<f32>(0.0), viewport.size, v, i);
}

fn layer_texel(at: vec2<i32>, size: vec2<i32>) -> vec4<f32> {
    if (at.x < 0 || at.y < 0 || at.x >= size.x || at.y >= size.y) {
        return vec4<f32>(0.0);
    }
    return textureLoad(page, at, 0);
}

fn layer_color(instance: u32, position: vec2<f32>) -> vec4<f32> {
    let first = 4u * instance;
    let layer = instances[first];
    let turn = instances[first + 1u];
    let opacity = layer.x;
    var scale = layer.y;
    if (scale <= 0.0) {
        scale = 1.0;
    }
    if (scale == 1.0 && turn.x == 1.0 && turn.y == 0.0) {
        return textureLoad(page, vec2<i32>(floor(position)), 0) * opacity;
    }
    let origin = layer.zw;
    // Back by the angle, then by the size: where this pixel came from.
    let d = position - origin;
    let back = vec2<f32>(d.x * turn.x + d.y * turn.y, d.y * turn.x - d.x * turn.y);
    let source = origin + back / scale - vec2<f32>(0.5);
    let base = floor(source);
    let f = source - base;
    let at = vec2<i32>(base);
    let size = vec2<i32>(textureDimensions(page));
    let top = mix(layer_texel(at, size), layer_texel(at + vec2<i32>(1, 0), size), f.x);
    let bottom = mix(layer_texel(at + vec2<i32>(0, 1), size), layer_texel(at + vec2<i32>(1, 1), size), f.x);
    let clip = clip_coverage(position, instances[first + 2u], instances[first + 3u]);
    return mix(top, bottom, f.y) * (opacity * clip);
}

@fragment
fn layer_fragment(input: Varyings) -> @location(0) vec4<f32> {
    return layer_color(input.instance, input.position.xy);
}

// The blend modes, numbered as BlendMode; BlendPixel says the same in Kotlin.
fn hard_light(b: vec3<f32>, s: vec3<f32>) -> vec3<f32> {
    let bright = 2.0 * s - 1.0;
    return select(b + bright - b * bright, 2.0 * b * s, s <= vec3<f32>(0.5));
}

fn soft_light(b: vec3<f32>, s: vec3<f32>) -> vec3<f32> {
    let lifted = select(sqrt(b), ((16.0 * b - 12.0) * b + 4.0) * b, b <= vec3<f32>(0.25));
    return select(b + (2.0 * s - 1.0) * (lifted - b), b - (1.0 - 2.0 * s) * b * (1.0 - b), s <= vec3<f32>(0.5));
}

fn color_dodge(b: vec3<f32>, s: vec3<f32>) -> vec3<f32> {
    let lifted = min(vec3<f32>(1.0), b / max(1.0 - s, vec3<f32>(1e-6)));
    return select(lifted, vec3<f32>(0.0), b <= vec3<f32>(0.0));
}

fn color_burn(b: vec3<f32>, s: vec3<f32>) -> vec3<f32> {
    let left = 1.0 - min(vec3<f32>(1.0), (1.0 - b) / max(s, vec3<f32>(1e-6)));
    return select(left, vec3<f32>(1.0), b >= vec3<f32>(1.0));
}

fn luminosity(c: vec3<f32>) -> f32 {
    return dot(c, vec3<f32>(0.3, 0.59, 0.11));
}

fn saturation(c: vec3<f32>) -> f32 {
    return max(c.x, max(c.y, c.z)) - min(c.x, min(c.y, c.z));
}

fn saturated(c: vec3<f32>, s: f32) -> vec3<f32> {
    let range = saturation(c);
    if (range <= 0.0) {
        return vec3<f32>(0.0);
    }
    return (c - min(c.x, min(c.y, c.z))) * s / range;
}

fn lit(color: vec3<f32>, l: f32) -> vec3<f32> {
    var c = color + (l - luminosity(color));
    let least = min(c.x, min(c.y, c.z));
    let most = max(c.x, max(c.y, c.z));
    if (least < 0.0) {
        c = l + (c - l) * l / (l - least);
    }
    if (most > 1.0) {
        c = l + (c - l) * (1.0 - l) / (most - l);
    }
    return c;
}

fn mixed(mode: i32, b: vec3<f32>, s: vec3<f32>) -> vec3<f32> {
    switch mode {
        case 1: { return b * s; }
        case 2: { return b + s - b * s; }
        case 3: { return hard_light(s, b); }
        case 4: { return min(b, s); }
        case 5: { return max(b, s); }
        case 6: { return color_dodge(b, s); }
        case 7: { return color_burn(b, s); }
        case 8: { return hard_light(b, s); }
        case 9: { return soft_light(b, s); }
        case 10: { return abs(b - s); }
        case 11: { return b + s - 2.0 * b * s; }
        case 12: { return lit(saturated(s, saturation(b)), luminosity(b)); }
        case 13: { return lit(saturated(b, saturation(s)), luminosity(b)); }
        case 14: { return lit(s, luminosity(b)); }
        case 15: { return lit(b, luminosity(s)); }
        default: { return s; }
    }
}

@fragment
fn blend_fragment(input: Varyings) -> @location(0) vec4<f32> {
    let over = layer_color(input.instance, input.position.xy);
    let under = textureLoad(backdrop, vec2<i32>(floor(input.position.xy)), 0);
    let mode = i32(instances[4u * input.instance + 1u].z);
    if (mode == 16) {
        return min(vec4<f32>(1.0), over + under);
    }
    if (mode >= 17) {
        let covers = select(over.w, dot(over.xyz, vec3<f32>(0.2126, 0.7152, 0.0722)), mode >= 19);
        return under * select(covers, 1.0 - covers, mode == 18 || mode == 20);
    }
    var color = over * (1.0 - under.w) + under * (1.0 - over.w);
    color.w = over.w + under.w * (1.0 - over.w);
    if (over.w <= 0.0 || under.w <= 0.0) {
        return color;
    }
    let b = min(vec3<f32>(1.0), under.xyz / under.w);
    let s = min(vec3<f32>(1.0), over.xyz / over.w);
    return vec4<f32>(color.xyz + over.w * under.w * mixed(mode, b, s), color.w);
}
"""
}
