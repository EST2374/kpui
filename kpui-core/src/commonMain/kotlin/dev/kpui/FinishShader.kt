package dev.kpui

import kotlin.math.max

/**
 * How Skia draws triangles with a [Finish], on the desktop and inside Android: a program in its
 * shading language and the numbers it takes. Skia blends a colour and one place in a picture
 * across a triangle and nothing else, so the place says which triangle and where on it (its
 * cell in a grid and two shares of its corners), and the program looks up what it needs to know
 * about the corners in a picture that [FinishCorners] makes of them.
 */
internal object FinishShader {
    // The triangles lie in rows of so many in the picture of corners, each a row of texels.
    const val ROW = 128
    const val TEXELS = 11

    // The cells are far enough apart that a pixel at a triangle's rim, whose middle is a little
    // outside, is not taken for one of the next triangle's.
    const val CELL = 8f
    const val MARGIN = 3f

    /** The rows of four floats before the light's in the uniforms: see [uniforms]. */
    const val OWN_ROWS = 2
    const val UNIFORMS = 4 * (OWN_ROWS + FinishLight.ROWS)

    /**
     * Whether [a] and [b] can be drawn at once: what differs between them is in the picture of
     * the corners, except for their pictures and what goes with those.
     */
    fun together(a: Finish, b: Finish): Boolean = a === b ||
        a.roughMetalPicture === b.roughMetalPicture && a.normalPicture === b.normalPicture && a.glowPicture === b.glowPicture &&
        (a.normalPicture == null || a.normalScale == b.normalScale)

    /**
     * Writes what [PROGRAM] takes for [finish] in [light] into [into]: the normals' scale and
     * whether there is a picture of the colour, whether there are those of the finish, and the
     * light.
     */
    fun uniforms(finish: Finish, pictured: Boolean, light: FinishLight, into: FloatArray) {
        into[0] = finish.normalScale
        into[1] = if (pictured) 1f else 0f
        into[2] = 0f
        into[3] = 0f
        into[4] = if (finish.roughMetalPicture != null) 1f else 0f
        into[5] = if (finish.normalPicture != null) 1f else 0f
        into[6] = if (finish.glowPicture != null) 1f else 0f
        into[7] = 0f
        light.numbers.copyInto(into, 4 * OWN_ROWS)
    }

    /** Writes the places by which [PROGRAM] knows triangle [t] and where on it a pixel is, six floats. */
    fun place(t: Int, into: FloatArray, at: Int) {
        val x = t % ROW * CELL + MARGIN
        val y = t / ROW * CELL + MARGIN
        into[at] = x; into[at + 1] = y
        into[at + 2] = x + 1f; into[at + 3] = y
        into[at + 4] = x; into[at + 5] = y + 1f
    }

    /**
     * The program. What a surface that is neither metal nor shiny shows is what [Scene3DScope]
     * works out at a vertex, the light times the colour as both are shown; the shine, what it
     * mirrors and its glow are added in linear light, for which a square and a root stand in.
     *
     * The shine is that of glTF's materials (GGX, with the height-correlated visibility and
     * Schlick's Fresnel term); of what a surface mirrors, how much it is comes from Karis'
     * approximation, and the surroundings blend into each other the wider the rougher it is.
     */
    const val PROGRAM = """
uniform float4 own[$OWN_ROWS];
uniform float4 light[${FinishLight.ROWS}];
uniform shader corners;
uniform shader picture;
uniform shader shares;
uniform shader relief;
uniform shader glows;

float4 corner(float2 cell, float k) {
    return corners.eval(float2(cell.x * $TEXELS.0 + k + 0.5, cell.y + 0.5));
}

float3 around(float up, float rough) {
    float spread = 0.05 + 0.95 * rough;
    float3 sky = mix(light[6].rgb, light[5].rgb, smoothstep(0.0, 0.6 + 0.4 * rough, up));
    return mix(light[7].rgb, sky, smoothstep(-spread, spread * 0.6, up));
}

float3 shine(float3 n, float3 v, float3 l, float nv, float a, float3 f0) {
    float3 h = normalize(l + v);
    float nl = max(dot(n, l), 0.0);
    float nh = max(dot(n, h), 0.0);
    float vh = max(dot(v, h), 0.0);
    float a2 = a * a;
    float d = nh * nh * (a2 - 1.0) + 1.0;
    float seen = 0.5 / max(nl * sqrt(nv * nv * (1.0 - a2) + a2) + nv * sqrt(nl * nl * (1.0 - a2) + a2), 1e-4);
    return (f0 + (1.0 - f0) * pow(1.0 - vh, 5.0)) * (a2 / (d * d) * seen * nl);
}

half4 main(float2 at) {
    float2 cell = floor(at / $CELL);
    float2 s = at - cell * $CELL - $MARGIN;
    float4 t0 = corner(cell, 0.0);
    float4 t1 = corner(cell, 1.0);
    float4 t2 = corner(cell, 2.0);
    float4 t3 = corner(cell, 3.0);
    float4 t4 = corner(cell, 4.0);
    float4 t5 = corner(cell, 5.0);
    float4 t6 = corner(cell, 6.0);
    float3 b = float3(1.0 - s.x - s.y, s.x, s.y) / float3(t0.z, t0.z + t1.z, t0.z + t2.z);
    b /= b.x + b.y + b.z;
    float3 place = t0.xyz + t1.xyz * b.y + t2.xyz * b.z;
    float3 n = normalize(t3.xyz * b.x + t4.xyz * b.y + t5.xyz * b.z);
    float2 u1 = float2(t4.w, t5.w);
    float2 u2 = t6.xy;
    float2 uv = float2(t0.w + t2.w, t1.w + t3.w) + u1 * b.y + u2 * b.z;
    float4 tint = corner(cell, 7.0) * b.x + corner(cell, 8.0) * b.y + corner(cell, 9.0) * b.z;
    float3 color = tint.rgb;
    float alpha = tint.a;
    if (own[0].y > 0.0) {
        float4 p = picture.eval(uv);
        color *= p.rgb / max(p.a, 0.004);
        alpha *= p.a;
    }
    float metal = t6.z;
    float rough = t6.w;
    float open = 1.0;
    if (own[1].x > 0.0) {
        float3 p = shares.eval(uv).rgb;
        open = p.r;
        rough *= p.g;
        metal *= p.b;
    }
    if (own[1].y > 0.0) {
        float turn = u1.x * u2.y - u1.y * u2.x;
        if (turn != 0.0) {
            float3 along = (t1.xyz * u2.y - t2.xyz * u1.y) * sign(turn);
            float3 down = (t2.xyz * u1.x - t1.xyz * u2.x) * sign(turn);
            along -= n * dot(n, along);
            down -= n * dot(n, down);
            float2 lean = (relief.eval(uv).rg * 2.0 - 1.0 - 1.0 / 255.0) * own[0].x;
            float rest = sqrt(max(1.0 - dot(lean, lean), 0.02));
            n = normalize(n * rest + along * (lean.x * inversesqrt(max(dot(along, along), 1e-20)))
                - down * (lean.y * inversesqrt(max(dot(down, down), 1e-20))));
        }
    }
    float3 v = -normalize(place);
    float nv = max(dot(n, v), 0.02);
    rough = clamp(rough, 0.05, 1.0);
    float a = rough * rough;
    float3 base = color * color;
    float3 f0 = mix(float3(0.04), base, metal);

    float sun = max(dot(n, light[0].xyz), 0.0);
    float3 lit = light[2].rgb * open + light[1].rgb * sun;
    float3 extra = shine(n, v, light[0].xyz, nv, a, f0) * light[1].rgb * light[1].rgb;
    for (int i = 0; i < ${FinishLight.LAMPS}; i++) {
        if (float(i) >= light[0].w) break;
        float4 lamp = light[8 + 2 * i];
        float3 to = lamp.xyz - place;
        float far = length(to);
        if (far >= lamp.w || far == 0.0) continue;
        to /= far;
        float fade = 1.0 - far / lamp.w;
        float4 beam = light[9 + 2 * i];
        float4 aim = light[${8 + 2 * FinishLight.LAMPS} + i];
        float cone = clamp(1.0 + aim.w - dot(to, aim.xyz) * beam.w, 0.0, 1.0);
        float3 ray = beam.rgb * (fade * fade * cone);
        lit += ray * max(dot(n, to), 0.0);
        extra += shine(n, v, to, nv, a, f0) * ray * ray;
    }
    float4 r = rough * float4(-1.0, -0.0275, -0.572, 0.022) + float4(1.0, 0.0425, 1.04, -0.04);
    float k = min(r.x * r.x, exp2(-9.28 * nv)) * r.x + r.y;
    float3 mirrored = f0 * (-1.04 * k + r.z) + (1.04 * k + r.w);
    float3 seen = around(dot(reflect(-v, n), light[4].xyz), rough);
    extra += mirrored * seen * seen * open;
    float3 glow = corner(cell, 10.0).rgb;
    if (own[1].z > 0.0) glow *= glows.eval(uv).rgb;
    extra += glow * glow;

    float3 plain = min(color * lit, 1.0);
    float3 shown = min(sqrt(plain * plain * (1.0 - metal) + extra), 1.0);
    if (light[1].w > 0.0) {
        shown = mix(shown, light[3].rgb, clamp((length(place) - light[2].w) / (light[3].w - light[2].w), 0.0, 1.0));
    }
    return half4(half3(shown * alpha), half(alpha));
}
"""
}

/**
 * What [FinishShader.PROGRAM] looks up about the corners of triangles, as the texels of a
 * picture of half floats, [FinishShader.TEXELS] for each triangle: its first corner's place and
 * the ways from there to the others, the ways the surface faces at each, where they are in its
 * pictures, how metallic and how rough it is, their colours and its glow. Half floats have eleven bits, too few for a place in a large
 * picture, so that is kept in two parts.
 */
internal class FinishCorners {
    /** The half floats, low byte first; [height] rows of [WIDTH] texels are in use. */
    var bytes = ByteArray(0)
        private set
    var height = 0
        private set

    fun fill(count: Int, pictures: TrianglePictures) {
        height = max(1, (count + FinishShader.ROW - 1) / FinishShader.ROW)
        room(height)
        val faces = pictures.faces
        val places = pictures.places
        val tints = pictures.tints
        for (t in 0 until count) {
            val finish = pictures.finishes[t] ?: continue
            val f = t * 18
            val p = t * 6
            val x = faces[f]; val y = faces[f + 1]; val z = faces[f + 2]
            // Whole turns of a picture that repeats say nothing, and the rest is finer without.
            val u = places[p]; val v = places[p + 1]
            val roughU = halfOf(u)
            val roughV = halfOf(v)
            var at = (t / FinishShader.ROW * WIDTH + t % FinishShader.ROW * FinishShader.TEXELS) * 8
            at = put(at, x, y, z, u)
            at = put(at, faces[f + 6] - x, faces[f + 7] - y, faces[f + 8] - z, v)
            at = put(at, faces[f + 12] - x, faces[f + 13] - y, faces[f + 14] - z, u - roughU)
            at = put(at, faces[f + 3], faces[f + 4], faces[f + 5], v - roughV)
            at = put(at, faces[f + 9], faces[f + 10], faces[f + 11], places[p + 2] - u)
            at = put(at, faces[f + 15], faces[f + 16], faces[f + 17], places[p + 3] - v)
            at = put(at, places[p + 4] - u, places[p + 5] - v, finish.metallic, finish.roughness)
            for (k in 0 until 3) {
                val argb = tints[t * 3 + k]
                at = put(at, SHARES[(argb ushr 16) and 0xFF], SHARES[(argb ushr 8) and 0xFF], SHARES[argb and 0xFF], SHARES[argb ushr 24])
            }
            val glow = finish.glow
            val strength = finish.glowStrength
            put(at, SHARES[glow.red] * strength, SHARES[glow.green] * strength, SHARES[glow.blue] * strength, 1f)
        }
    }

    /** Makes [bytes] long enough for [rows] rows. */
    fun room(rows: Int) {
        if (bytes.size < rows * WIDTH * 8) bytes = bytes.copyOf(max(rows * WIDTH * 8, bytes.size * 2))
    }

    private fun put(at: Int, a: Float, b: Float, c: Float, d: Float): Int {
        put(at, toHalf(a)); put(at + 2, toHalf(b)); put(at + 4, toHalf(c)); put(at + 6, toHalf(d))
        return at + 8
    }

    private fun put(at: Int, half: Int) {
        bytes[at] = half.toByte()
        bytes[at + 1] = (half shr 8).toByte()
    }

    companion object {
        /** How many texels a row of the picture has. */
        const val WIDTH = FinishShader.ROW * FinishShader.TEXELS

        private val SHARES = FloatArray(256) { it / 255f }

        /** [value] as a half float: a sign, five bits of exponent and ten more; too small is 0, too large the largest. */
        fun toHalf(value: Float): Int {
            val bits = value.toRawBits()
            val sign = (bits ushr 16) and 0x8000
            // Rounded to the nearest, by half of the last bit that stays.
            val rest = (bits and 0x7FFFFFFF) + 0x1000
            if (rest < 0x38800000) {
                // Below the smallest with a full mantissa: a count of 2^-24ths.
                return sign or ((Float.fromBits(bits and 0x7FFFFFFF) * 16777216f + 0.5f).toInt())
            }
            if (rest >= 0x47800000) return sign or 0x7BFF
            return sign or ((rest - 0x38000000) ushr 13)
        }

        /** [value] as it is once it was a half float. */
        fun halfOf(value: Float): Float {
            val half = toHalf(value)
            val exponent = (half ushr 10) and 0x1F
            val size = if (exponent == 0) (half and 0x3FF) / 16777216f
            else Float.fromBits(((half and 0x7FFF) shl 13) + 0x38000000)
            return if (half and 0x8000 != 0) -size else size
        }
    }
}
