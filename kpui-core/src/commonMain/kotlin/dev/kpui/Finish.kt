package dev.kpui

/**
 * How a [Mesh]'s surface answers light, beyond the colour it has: metal or not, smooth or
 * rough, and whether it glows. A mesh with a finish is lit at every pixel where the renderer can
 * do that, so that a lamp's highlight is round and wanders over it as it turns, and it mirrors
 * the [Surroundings] of the scene:
 *
 * ```
 * val ball = Mesh.sphere(1f, color = Color(0xFFE0B050)).apply { finish = Finish(metallic = 1f, roughness = 0.25f) }
 * ```
 *
 * [metallic] is 1 for metal, whose colour is that of what it mirrors, and 0 for everything else
 * (paint, wood, skin), which shows its own colour under a colourless shine. [roughness] is 0 for
 * a mirror and 1 for chalk. [glow] is light the surface gives off itself, whatever falls on it,
 * [glowStrength] times as bright.
 *
 * The pictures vary this over the surface, as a glTF model brings them ([Model3D.gltf]); they
 * lie on it as the mesh's own picture does. [roughMetalPicture] multiplies [roughness] by its
 * green and [metallic] by its blue, and its red is how much of the light from all around gets
 * into the surface's creases. [normalPicture] tilts the surface at each pixel, by [normalScale],
 * which makes scratches and seams that have no triangles. [glowPicture] multiplies [glow].
 *
 * It costs the graphics card work at every pixel the mesh covers, several times that of a mesh
 * without: leave it off what is matt anyway. Where it cannot be drawn (Android before 13, a
 * canvas that is not hardware accelerated, [Lighting.finishes] off) the mesh shows its colours
 * lit at its vertices, as one without a finish does, and an even [glow] on top.
 */
class Finish(
    metallic: Float = 0f,
    roughness: Float = 0.5f,
    val glow: Color = Color.Black,
    val glowStrength: Float = 1f,
    val roughMetalPicture: TrianglePicture? = null,
    val normalPicture: TrianglePicture? = null,
    val normalScale: Float = 1f,
    val glowPicture: TrianglePicture? = null,
) {
    /** From 0, not metal, to 1. */
    val metallic: Float = metallic.coerceIn(0f, 1f)

    /** From 0, a mirror, to 1. */
    val roughness: Float = roughness.coerceIn(0f, 1f)

    internal val hasPictures: Boolean get() = roughMetalPicture != null || normalPicture != null || glowPicture != null

    /** The same without its pictures, for a mesh that no longer knows where they lie on it. */
    internal fun plain(): Finish = if (hasPictures) Finish(metallic, roughness, glow, glowStrength) else this

    override fun toString(): String = "Finish(metallic=$metallic, roughness=$roughness)"
}

/**
 * What the shiny things in a scene ([Finish]) mirror: a sky that is [above] overhead and
 * [horizon] where it meets the ground, and the ground [below]. Nothing of it is drawn itself.
 */
class Surroundings(val above: Color, val horizon: Color, val below: Color)

/**
 * The light on the triangles with a [Finish] of one [Scene.triangles], for a renderer that works
 * it out at each pixel, as [numbers] that can go to a shader as they are: rows of four floats,
 * all directions and places as the camera sees them (it looks along -z).
 *
 * | row | numbers |
 * | --- | --- |
 * | 0 | the way to the sun; how many lamps |
 * | 1 | the sun's colour; 1 with fog, else 0 |
 * | 2 | the light from all around; the distance at which fog begins |
 * | 3 | the fog's colour; the distance at which nothing else is seen |
 * | 4 | the way up; 0 |
 * | 5, 6, 7 | the [Surroundings]: above, horizon, below; 0 |
 * | 8 + 2n | lamp n: its place; its range |
 * | 9 + 2n | its colour; s |
 * | 16 + n | the way lamp n shines; t |
 *
 * A lamp that shines in a cone ([SpotLight]) gives a place this share of its light:
 * `c * s + 1 + t`, not less than 0 nor more than 1, where `c` is the cosine of the angle between
 * the way it shines and the way from it to the place. For one that shines all around the
 * numbers are 0 and the share is 1.
 *
 * Colours are as they are shown, not as linear light.
 */
class FinishLight {
    val numbers: FloatArray = FloatArray(4 * ROWS)

    internal fun row(row: Int, x: Float, y: Float, z: Float, w: Float) {
        val at = row * 4
        numbers[at] = x; numbers[at + 1] = y; numbers[at + 2] = z; numbers[at + 3] = w
    }

    internal fun copyFrom(other: FinishLight) { other.numbers.copyInto(numbers) }

    companion object {
        /** How many lamps ([Lighting.points]) a finish shows at most: the first that reach something with one. */
        const val LAMPS: Int = 4

        /** The rows of [numbers]. */
        const val ROWS: Int = 8 + 3 * LAMPS
    }
}
