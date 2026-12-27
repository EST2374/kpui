package dev.kpui.examples.apps.isle

import dev.kpui.*
import dev.kpui.examples.apps.launcher.LauncherApp
import kotlin.io.encoding.Base64
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

/** A number from 0 to 1 that is always the same for [n]: scattered, but not random. */
internal fun scatter(n: Int): Float {
    var h = n * 374761393 + 668265263
    h = (h xor (h ushr 13)) * 1274126177
    return ((h xor (h ushr 16)) and 0xFFFF) / 65535f
}

/** A triangle with a flat face of its own, turned so that it looks the way ([nx], [ny], [nz]) does. */
private fun Mesh.face(a: Point3D, b: Point3D, c: Point3D, color: Color) {
    val n = (b - a) cross (c - a)
    triangle(
        vertex(a.x, a.y, a.z, n.x, n.y, n.z, color),
        vertex(b.x, b.y, b.z, n.x, n.y, n.z, color),
        vertex(c.x, c.y, c.z, n.x, n.y, n.z, color),
    )
}

// A .glb file kept as pieces of base64, read when first asked for.
private fun model(text: () -> Array<String>): Lazy<Model3D> = lazy { Model3D.gltf(Base64.decode(text().joinToString(""))) }

/**
 * The models of the island, each made once. One unit is about a storey. The buildings, what
 * lies about, what grows, the boat and the clouds are modelled in Blender
 * (`examples/apps/models/isle`), the gulls too, in pieces that are turned here; what changes from
 * frame to frame, the land, the sea, the flame and the apps, is built here. A shape "Shadow" is the outline of a model: a shadow
 * needs no more, and costs as much as its mesh.
 */
internal object IsleMeshes {
    val LighthouseAt = Point3D(-1.75f, 0f, -0.95f)
    val WindmillAt = Point3D(1.65f, 0f, -0.85f)
    val HouseAt = Point3D(0.35f, 0f, 0.15f)
    val FireAt = Point3D(-0.95f, 0f, 1.35f)

    /** Where the lamp, the hub of the blades, the chimney's top are, above their models' feet. */
    const val LAMP = 2.62f
    const val HUB = 1.62f

    /** How far before the mill's middle its sails turn. */
    const val SAILS = 0.47f
    val Chimney = Point3D(0.306f, 1.22f, -0.185f)

    private val Stone = rgb(0x8B8F98)
    private val Snow = rgb(0xF4F8FC)

    /**
     * [model] in winter: snow on what of it looks up, where [lies] holds for the place. The
     * same triangles in other colours, so nothing has to be modelled twice for it.
     */
    private fun snowy(model: Model3D, lies: (Point3D) -> Boolean = { true }): Model3D = model.recolored { place, normal, color ->
        if (lies(place)) color.mix(Snow, 0.94f * ((normal.y - 0.4f) / 0.3f).coerceIn(0f, 1f)) else color
    }
    private val Bark = rgb(0x7A5438)
    private val Plank = rgb(0x9C7148)

    /** How far the shore is from the middle, in the direction of [angle] (radians). */
    fun shore(angle: Float): Float =
        3.05f + 0.22f * sin(angle * 2f + 0.6f) + 0.16f * sin(angle * 3f + 2.1f) + 0.07f * sin(angle * 7f)

    // --- The land ---------------------------------------------------------------------------

    private class Ground(val grass: Color, val grassToo: Color, val sand: Color)

    private val grounds = mapOf(
        IsleSeason.Spring to Ground(rgb(0x86C46A), rgb(0x79B95F), rgb(0xEBD6A6)),
        IsleSeason.Summer to Ground(rgb(0x69AD55), rgb(0x5C9F4C), rgb(0xEBD6A6)),
        IsleSeason.Autumn to Ground(rgb(0xB3A24E), rgb(0xA08F45), rgb(0xE2CB9A)),
        IsleSeason.Winter to Ground(rgb(0xD9E3EB), rgb(0xCBD8E3), rgb(0xCFCDC6)),
    )

    /**
     * Builds the land into [mesh]: a meadow that lies flat, so that shadows fall on it, in soft
     * patches of two greens, and a beach that curves down into the water, darker where it is
     * wet. Its colours are [t] of the way from season [from] to [to].
     */
    fun land(mesh: Mesh, from: IsleSeason, to: IsleSeason, t: Float) {
        val a = grounds.getValue(from)
        val b = grounds.getValue(to)
        val grass = a.grass.mix(b.grass, t)
        val grassToo = a.grassToo.mix(b.grassToo, t)
        val sand = a.sand.mix(b.sand, t)
        mesh.clear()
        // Corners share their colour with the triangles about them, so a patch has no edges: the
        // meadow in a colour for each triangle was a dartboard of facets.
        val light = grass.lighten(0.05f)
        val dark = grassToo.darken(0.07f)
        fun patch(x: Float, z: Float) =
            light.mix(dark, 0.5f + 0.27f * sin(1.3f * x + 0.8f * z + 0.6f) + 0.23f * sin(1.9f * z - 1.1f * x + 2.1f))
        mesh.vertex(0f, 0f, 0f, 0f, 1f, 0f, patch(0f, 0f))
        var before = 0
        for (ring in 1 until MEADOW.size) {
            val row = mesh.vertexCount
            val stride = STEPS / MEADOW_STEPS[ring]
            for (step in 0 until STEPS step stride) {
                val r = meadowEnds[step] * MEADOW[ring]
                val x = r * sines[step]
                val z = r * cosines[step]
                mesh.vertex(x, 0f, z, 0f, 1f, 0f, patch(x, z))
            }
            if (ring == 1) for (step in 0 until MEADOW_STEPS[1]) mesh.triangle(0, row + step, row + (step + 1) % MEADOW_STEPS[1])
            else band(mesh, before, MEADOW_STEPS[ring - 1], row, MEADOW_STEPS[ring])
            before = row
        }
        // The beach begins where the meadow ends, in corners of its own: the line between them.
        for (ring in BEACH.indices) {
            val row = mesh.vertexCount
            val color = sand.darken(BEACH_WET[ring])
            val slope = BEACH_SLOPES[ring]
            for (step in 0 until STEPS) {
                val r = meadowEnds[step] + (shores[step] - meadowEnds[step]) * BEACH[ring]
                mesh.vertex(r * sines[step], BEACH_LEVELS[ring], r * cosines[step], slope * sines[step], 1f, slope * cosines[step], color)
            }
            if (ring > 0) band(mesh, before, STEPS, row, STEPS)
            before = row
        }
    }

    /**
     * Triangles between two rows of corners that go round the middle, [inner] the first of the
     * [innerSteps] of the row further in, [outer] of the [outerSteps] of the row further out.
     * One row has as many corners as the other, or a whole number of times as many: where little
     * changes a row needs fewer.
     */
    private fun band(mesh: Mesh, inner: Int, innerSteps: Int, outer: Int, outerSteps: Int) {
        if (outerSteps >= innerSteps) {
            val k = outerSteps / innerSteps
            val half = (k + 1) / 2
            for (i in 0 until innerSteps) {
                val p = inner + i
                val q = inner + (i + 1) % innerSteps
                for (j in 0 until k) {
                    mesh.triangle(if (j < half) p else q, outer + i * k + j, outer + (i * k + j + 1) % outerSteps)
                }
                mesh.triangle(p, outer + (i * k + half) % outerSteps, q)
            }
        } else {
            val k = innerSteps / outerSteps
            val half = (k + 1) / 2
            for (i in 0 until outerSteps) {
                val p = outer + i
                val q = outer + (i + 1) % outerSteps
                for (j in 0 until k) {
                    mesh.triangle(inner + i * k + j, if (j < half) p else q, inner + (i * k + j + 1) % innerSteps)
                }
                mesh.triangle(inner + (i * k + half) % innerSteps, p, q)
            }
        }
    }

    /** In how many steps the shore goes round: enough that it is a curve from as near as one gets. */
    private const val STEPS = 96
    private val sines = FloatArray(STEPS) { sin(2f * PI.toFloat() * it / STEPS) }
    private val cosines = FloatArray(STEPS) { cos(2f * PI.toFloat() * it / STEPS) }
    private val shores = FloatArray(STEPS) { shore(2f * PI.toFloat() * it / STEPS) }

    // Where the meadow ends: the beach is wider in some places than in others.
    private val meadowEnds = FloatArray(STEPS) { shores[it] * (0.85f + 0.018f * sin(2f * PI.toFloat() * it / STEPS * 5f + 1f)) }

    // The meadow's rows, as parts of the way to its end, and in how many steps each goes round;
    // the beach's rows, as parts of the way from there to the shore.
    private val MEADOW = floatArrayOf(0f, 0.3f, 0.56f, 0.8f, 1f)
    private val MEADOW_STEPS = intArrayOf(1, 16, 32, 32, STEPS)
    private val BEACH = floatArrayOf(0f, 0.5f, 1f)
    private val BEACH_LEVELS = floatArrayOf(0f, -0.055f, SEA)
    private val BEACH_SLOPES = floatArrayOf(0f, 0.45f, 0.62f)
    private val BEACH_WET = floatArrayOf(0f, 0.02f, 0.13f)

    /** How high the sea stands: the grass is at 0. */
    const val SEA = -0.2f

    // --- Buildings --------------------------------------------------------------------------

    val lighthouse by model { IsleModels.lighthouse }

    /** The lamp's glass, lit: a hair outside the dark glass of [lighthouse]. */
    /** In winter: snow on its rock, its gallery and its roof. */
    val lighthouseSnowy by lazy { snowy(lighthouse) { it.y < 0.55f || it.y > 2.3f } }

    val lampLit by model { IsleModels.lampLit }

    val lighthouseShadow = Mesh().apply {
        // A rock under it, then the tower, a gallery and a roof.
        add(Mesh.lathe(listOf(Point(0f, 0f), Point(0.78f, 0f), Point(0.6f, 0.26f), Point(0.36f, 0.42f), Point(0f, 0.45f)), Stone, 7, smooth = false))
        val bands = 5
        fun radius(k: Int) = 0.27f - 0.024f * k
        for (k in 0 until bands) {
            val low = 0.42f + k * 0.4f
            add(
                Mesh.lathe(listOf(Point(radius(k), low), Point(radius(k + 1), low + 0.4f)), if (k % 2 == 0) rgb(0xF6F3EC) else rgb(0xD2503F), 12),
            )
        }
        add(Mesh.cylinder(0.24f, 0.06f, rgb(0x3A4150), 12), Transform3D().translate(0f, 2.42f, 0f))
        add(Mesh.cone(0.2f, 0.22f, rgb(0xD2503F), 12), Transform3D().translate(0f, 2.76f, 0f))
    }

    /**
     * The lighthouse's beam, as one sees light in the air: bright at the lamp and gone at the far
     * end. A flat fan seen from above and below and an upright one, which make a beam from any
     * side.
     */
    val beam = Mesh().apply {
        val near = rgb(0xFFE9A8).withAlpha(0.46f)
        val far = near.withAlpha(0f)
        fun fan(ux: Float, uy: Float) {
            for (side in intArrayOf(1, -1)) {
                val a = vertex(0f, 0f, 0f, 0f, 1f, 0f, near)
                val b = vertex(5.2f, uy * side, ux * side, 0f, 1f, 0f, far)
                val c = vertex(5.2f, -uy * side, -ux * side, 0f, 1f, 0f, far)
                triangle(a, b, c)
            }
        }
        fan(0.62f, 0f)
        fan(0f, 0.62f)
    }

    /** A puff of smoke, just out of the chimney. */
    val puff = Mesh.sphere(1f, rgb(0xE8E8EC).withAlpha(0.62f), 7, 4)

    /** The two tongues of a flame, one inside the other. */
    val flame = Mesh.cone(0.13f, 0.42f, rgb(0xFF7A2E), 6, smooth = false)
    val flameCore = Mesh.cone(0.075f, 0.27f, rgb(0xFFD75E), 6, smooth = false)

    val windmill by model { IsleModels.windmill }

    /** In winter: snow on its cap. */
    val windmillSnowy by lazy { snowy(windmill) { it.y > 1.44f } }

    /** Four sails about the z axis. */
    val blades by model { IsleModels.blades }

    val windmillShadow = Mesh().apply {
        add(Mesh.lathe(listOf(Point(0.44f, 0f), Point(0.27f, 1.45f)), rgb(0xEFE4D2), 8, smooth = false))
        add(Mesh.cone(0.34f, 0.36f, rgb(0x5B6B8C), 8, smooth = false), Transform3D().translate(0f, 1.45f, 0f))
        add(Mesh.cylinder(0.05f, 0.2f, rgb(0x4A3626), 6), Transform3D().translate(0f, HUB, 0.24f).rotateX(90f))
    }

    val bladesShadow = Mesh().apply {
        for (k in 0 until 4) {
            val turn = Transform3D().rotateZ(k * 90f)
            add(Mesh.box(0.045f, 1.02f, 0.03f, rgb(0x6A4B33)), turn)
            add(Mesh.box(0.2f, 0.74f, 0.018f, rgb(0xF6F1E6)), Transform3D().set(turn).translate(0.11f, 0.26f, 0f).rotateY(14f))
        }
    }

    val house by model { IsleModels.house }

    /** The house in winter: snow on its roof and on the chimney's rim. */
    val houseSnowy by model { IsleModels.houseSnowy }

    /** The house's windows alone, lit: a hair before the dark ones of [house]. */
    val houseLights by model { IsleModels.houseLights }

    val houseShadow = Mesh().apply {
        add(Mesh.box(0.98f, 0.56f, 0.74f, rgb(0xF3E7D3)))
        val gable = Path().moveTo(-0.6f, 0f).lineTo(0.6f, 0f).lineTo(0f, -0.5f).close()
        add(Mesh.extrude(gable, 0.9f, rgb(0xC2603F)), Transform3D().translate(0f, 0.56f, 0f))
        add(Mesh.box(0.12f, 0.48f, 0.12f, rgb(0x9B5A44)), Transform3D().translate(Chimney.x, 0.72f, Chimney.z))
    }

    /** What always lies about: rocks, the logs of the fire with stones round them, a bench. */
    val things by model { IsleModels.things }

    /** In winter: snow on the rocks and the bench, none on the fire's logs and the stones round it. */
    val thingsSnowy by lazy {
        snowy(things) { it.y > 0.15f || (it.x - FireAt.x) * (it.x - FireAt.x) + (it.z - FireAt.z) * (it.z - FireAt.z) > 0.33f * 0.33f }
    }

    val thingsShadow = Mesh().apply {
        fun rock(x: Float, z: Float, r: Float, seed: Int) = add(
            Mesh.sphere(r, Stone.mix(rgb(0xA9A79F), scatter(seed)), 6, 3, smooth = false),
            Transform3D().translate(x, r * 0.35f, z).rotateY(scatter(seed + 1) * 90f).scale(1f, 0.75f, 0.85f),
        )
        rock(-2.3f, 0.75f, 0.19f, 1); rock(-2.05f, 0.95f, 0.11f, 2); rock(2.35f, 0.35f, 0.16f, 3)
        rock(0.85f, -2.15f, 0.2f, 4); rock(-0.35f, 2.2f, 0.12f, 5)
        for (k in 0 until 7) {
            val angle = 2f * PI.toFloat() * k / 7
            rock(FireAt.x + 0.24f * sin(angle), FireAt.z + 0.24f * cos(angle), 0.065f, 20 + k)
        }
        for (k in 0 until 3) {
            add(Mesh.cylinder(0.04f, 0.34f, Bark, 5), Transform3D().translate(FireAt.x, 0.03f, FireAt.z).rotateY(k * 60f).rotateX(74f).translate(0f, -0.15f, 0f))
        }
        // A bench by the fire.
        add(Mesh.box(0.6f, 0.06f, 0.16f, Plank), Transform3D().translate(-1.4f, 0.15f, 0.95f).rotateY(-42f))
        add(Mesh.box(0.44f, 0.15f, 0.08f, Bark), Transform3D().translate(-1.4f, 0f, 0.95f).rotateY(-42f))
    }

    /** From the shore at the front right out over the water, out from the island along x. */
    val jetty by model { IsleModels.jetty }
    val JettyAt = Point3D(1.95f, 0f, 1.75f)
    const val JETTY_TURN = -42f

    /** Its bow looks along x. */
    val boat by model { IsleModels.boat }

    // --- What grows -------------------------------------------------------------------------

    class Plant(val x: Float, val z: Float, val pine: Boolean, val size: Float)

    val plants = listOf(
        Plant(-1.05f, -1.75f, true, 1.1f), Plant(-0.45f, -1.35f, true, 0.86f), Plant(0.15f, -1.85f, true, 1.16f),
        Plant(0.6f, -1.35f, false, 0.9f), Plant(2.3f, -0.25f, false, 0.82f), Plant(1.55f, 0.55f, false, 1.05f),
        Plant(1.2f, 1.75f, true, 0.8f), Plant(-2.2f, 0.05f, true, 0.92f), Plant(-1.55f, 0.35f, false, 0.95f),
        Plant(-0.65f, -0.35f, false, 1.02f), Plant(0.35f, 1.95f, false, 0.7f),
    )

    private val leafy = arrayOf(
        model { IsleModels.leafyASpring }, model { IsleModels.leafyASummerA }, model { IsleModels.bareA },
        model { IsleModels.leafyAAutumnA }, model { IsleModels.leafyAAutumnB }, model { IsleModels.leafyAAutumnC },
        model { IsleModels.leafyBSpring }, model { IsleModels.leafyBSummerB }, model { IsleModels.bareB },
        model { IsleModels.leafyBAutumnA }, model { IsleModels.leafyBAutumnB }, model { IsleModels.leafyBAutumnC },
    )
    private val pine by model { IsleModels.pine }
    private val pineSnowy by model { IsleModels.pineSnowy }

    /**
     * Plant number [index] of [plants], in [season], as it comes from Blender: a pine, green or
     * under snow, or one of two trees in blossom, in leaf, in one of autumn's three colours, or
     * bare. [plantTurn] and its size make each one of its own.
     */
    fun plant(index: Int, season: IsleSeason): Model3D {
        if (plants[index].pine) return if (season == IsleSeason.Winter) pineSnowy else pine
        val shape = if (index % 2 == 0) 0 else 6
        return when (season) {
            IsleSeason.Spring -> leafy[shape]
            IsleSeason.Summer -> leafy[shape + 1]
            IsleSeason.Winter -> leafy[shape + 2]
            IsleSeason.Autumn -> leafy[shape + 3 + index % 3]
        }.value
    }

    /** How far plant number [index] is turned about itself, in degrees. */
    fun plantTurn(index: Int): Float = scatter(index * 7 + 5) * 360f

    /** The outline of plant number [index] of [plants] in [season], standing at the origin, turned and as large as it is. */
    fun plantShadow(index: Int, season: IsleSeason): Mesh = grown.getOrPut(index * 4 + season.ordinal) {
        val plant = plants[index]
        val mesh = Mesh()
        val seed = index * 7
        if (plant.pine) {
            mesh.add(Mesh.cylinder(0.06f, 0.26f, Bark, 5))
            val green = rgb(0x2F7454).mix(rgb(0x3E8560), scatter(seed))
            for (k in 0 until 3) {
                val r = 0.38f - 0.09f * k
                val place = Transform3D().translate(0f, 0.2f + 0.25f * k, 0f).rotateY(k * 25f)
                mesh.add(Mesh.cone(r, 0.46f, green, 7, smooth = false), place)
                // Snow lies on the branches as a cap, a little wider than the tip it covers.
                if (season == IsleSeason.Winter) {
                    mesh.add(Mesh.cone(r * 0.66f, 0.32f, rgb(0xF4F8FC), 7, smooth = false), place.translate(0f, 0.17f, 0f))
                }
            }
        } else {
            mesh.add(Mesh.lathe(listOf(Point(0.075f, 0f), Point(0.045f, 0.5f), Point(0f, 0.62f)), Bark, 5))
            fun crown(y: Float, r: Float, color: Color, x: Float = 0f, z: Float = 0f) = mesh.add(
                Mesh.sphere(r, color, 7, 4, smooth = false), Transform3D().translate(x, y, z).rotateY(scatter(seed + 3) * 60f),
            )
            when (season) {
                IsleSeason.Spring -> {
                    val pink = rgb(0xF3A9C6).mix(rgb(0xF9CFDF), scatter(seed + 1))
                    crown(0.72f, 0.31f, pink); crown(0.92f, 0.2f, pink.lighten(0.2f), 0.12f, 0.05f)
                }
                IsleSeason.Summer -> {
                    val green = rgb(0x4C9A4A).mix(rgb(0x6BB155), scatter(seed + 1))
                    crown(0.72f, 0.34f, green); crown(0.96f, 0.22f, green.lighten(0.08f), 0.1f, 0.04f)
                }
                IsleSeason.Autumn -> {
                    val leaves = listOf(rgb(0xDB7A2B), rgb(0xC6492F), rgb(0xE3A93A))[index % 3]
                    crown(0.72f, 0.32f, leaves); crown(0.94f, 0.2f, leaves.lighten(0.12f), 0.1f, 0.04f)
                }
                // Bare, with branches and a little snow in the fork.
                IsleSeason.Winter -> {
                    for (k in 0 until 4) {
                        val branch = Transform3D().translate(0f, 0.36f + 0.05f * k, 0f).rotateY(k * 90f + 20f).rotateX(42f)
                        mesh.add(Mesh.cone(0.028f, 0.42f, Bark, 4), branch)
                    }
                    crown(0.6f, 0.1f, rgb(0xF4F8FC))
                }
            }
        }
        Mesh().add(mesh, Transform3D().rotateY(scatter(seed + 5) * 360f).scale(plant.size))
    }

    private val grown = HashMap<Int, Mesh>()

    /** Clouds, white, and the same ones heavy with rain. */
    val clouds: List<Model3D> by lazy { listOf(IsleModels.cloud0, IsleModels.cloud1, IsleModels.cloud2).map { Model3D.gltf(Base64.decode(it.joinToString(""))) } }
    val stormClouds: List<Model3D> by lazy { clouds.map { cloud -> cloud.recolored { _, _, color -> color.mix(Storm, 0.8f) } } }
    private val Storm = rgb(0x7D8794)

    // --- The apps ---------------------------------------------------------------------------

    /** A tile is one unit wide and tall; its icon covers this much of it. */
    const val ICON = 0.72f
    const val TILE_DEPTH = 0.18f
    private const val CELLS = 24

    // Just before the plate's front, where its icon lies.
    private const val FRONT = TILE_DEPTH / 2f + 0.012f

    /**
     * [app] as a thing: a drop, kpui's shape, with the app's icon on its front, or its sign
     * standing out in white. The parts go on layers one above the other: they lie too close to
     * sort by distance.
     */
    fun tile(app: LauncherApp, pixels: AppPixels): TileModel {
        val icon = pixels.of(app, CELLS)
        val base = if (icon != null) plateOf(icon) ?: tintOf(app) else tintOf(app)
        val plate = Mesh.extrude(drop(), TILE_DEPTH, base, tolerance = 0.006f)
        if (icon == null) return TileModel(listOf(plate) + sign(glyphOf(app), base), flat = false)
        val image = app.icon
        val front = if (image != null && pixels.pictures) Mesh.picture(image, ICON, ICON, segments = 3) else mosaic(icon)
        return TileModel(listOf(plate, Mesh().add(front, Transform3D().translate(0f, 0f, FRONT))), flat = true)
    }

    /** What a tile is made of, the plate first; [flat] when all the rest is seen from the front only. */
    class TileModel(val parts: List<Mesh>, val flat: Boolean)

    /** What casts every tile's shadow: its plate with fewer corners, which a soft rim hides. */
    val plateShadow: Mesh by lazy { Mesh.extrude(drop(), TILE_DEPTH, Color.Black, tolerance = 0.12f) }

    /** A tile's outline: round but for the top-right corner, which stays nearly square. */
    private fun drop(): Path {
        val r = 0.27f
        val small = 0.06f
        val h = 0.5f
        return Path().moveTo(-h + r, -h).lineTo(h - small, -h).quadTo(h, -h, h, -h + small)
            .lineTo(h, h - r).arcTo(r, r, 0f, false, true, h - r, h)
            .lineTo(-h + r, h).arcTo(r, r, 0f, false, true, -h, h - r)
            .lineTo(-h, -h + r).arcTo(r, r, 0f, false, true, -h + r, -h).close()
    }

    /** The colour of the plate behind an icon: the icon's average, darker, so that it stands out. */
    private fun plateOf(icon: IntArray): Color? {
        var r = 0L; var g = 0L; var b = 0L; var n = 0
        for (argb in icon) {
            if (argb ushr 24 < 128) continue
            r += (argb ushr 16) and 0xFF; g += (argb ushr 8) and 0xFF; b += argb and 0xFF; n++
        }
        if (n == 0) return null
        val average = rgba((r / n).toInt(), (g / n).toInt(), (b / n).toInt())
        // A white icon keeps a light plate, a black one gets a lighter one than itself.
        return average.mix(rgb(0x5B6472), 0.25f).darken(0.18f)
    }

    /**
     * One flat square per pixel, those of one colour side by side and below each other joined
     * into one: a ring full of them would be most of the triangles the island has.
     */
    private fun mosaic(icon: IntArray): Mesh {
        val mesh = Mesh()
        val cell = ICON / CELLS
        val done = BooleanArray(CELLS * CELLS)
        for (row in 0 until CELLS) for (column in 0 until CELLS) {
            val at = row * CELLS + column
            val argb = icon[at]
            if (done[at] || argb ushr 24 < 128) continue
            fun joins(r: Int, c: Int) = !done[r * CELLS + c] && near(icon[r * CELLS + c], argb)
            var end = column + 1
            while (end < CELLS && joins(row, end)) end++
            var below = row + 1
            while (below < CELLS && (column until end).all { joins(below, it) }) below++
            for (r in row until below) done.fill(true, r * CELLS + column, r * CELLS + end)
            val left = -ICON / 2f + column * cell
            val right = -ICON / 2f + end * cell
            val top = ICON / 2f - row * cell
            val bottom = ICON / 2f - below * cell
            val color = Color(argb).withAlpha(1f)
            val a = mesh.vertex(left, bottom, 0f, 0f, 0f, 1f, color)
            val b = mesh.vertex(right, bottom, 0f, 0f, 0f, 1f, color)
            val c = mesh.vertex(right, top, 0f, 0f, 0f, 1f, color)
            val d = mesh.vertex(left, top, 0f, 0f, 0f, 1f, color)
            mesh.triangle(a, b, c).triangle(a, c, d)
        }
        return mesh
    }

    private fun near(a: Int, b: Int): Boolean {
        if (a ushr 24 < 128) return false
        for (shift in intArrayOf(0, 8, 16)) {
            val d = ((a ushr shift) and 0xFF) - ((b ushr shift) and 0xFF)
            if (d > 10 || d < -10) return false
        }
        return true
    }

    private fun sign(glyph: IsleGlyph, tint: Color): List<Mesh> {
        val k = 0.62f / 24f
        fun layer(path: String?, color: Color, z: Float, depth: Float): Mesh? {
            if (path == null) return null
            // In the path's own units first, where the curves are cut, then down to the tile's.
            val shape = Mesh.extrude(Path.svg(path), depth / k, color, tolerance = 0.25f)
            return Mesh().add(shape, Transform3D().translate(-12f * k, 12f * k, TILE_DEPTH / 2f + z).scale(k))
        }
        return listOfNotNull(
            layer(glyph.shape, Color.White, 0.03f, 0.06f),
            layer(glyph.cut, tint, 0.066f, 0.012f),
            layer(glyph.inner, Color.White, 0.082f, 0.02f),
        )
    }

    // --- What is built again in every frame ---------------------------------------------------

    // How far out from the shore the rings of the sea that moves are, and of the sea beyond it,
    // with the steps in which each of those goes round: few where nothing is seen but the haze.
    private val SEA_OUT = floatArrayOf(0f, 0.14f, 0.5f, 1f, 1.65f, 2.45f, 3.5f, 5f, STILL)
    private val FAR_OUT = floatArrayOf(STILL - 0.3f, 12f, 18f, 27f, 43f, 77f)
    private val FAR_STEPS = intArrayOf(48, 48, 24, 24, 24, 24)
    private const val SEA_STEPS = 48

    /** From how far out the sea lies still: waves the long triangles there cannot show came out as blotches. */
    private const val STILL = 7.5f

    /** The shore's distance from the middle, were the island round. */
    private const val SHORE = 3.05f

    // Near the island the sea's rings have the shore's shape, so that the bright water lies about
    // the beach evenly; far out they are circles.
    private fun seaRadius(out: Float, step: Int) = SHORE + out + (shores[step] - SHORE) * (1f - out / 6f).coerceIn(0f, 1f)

    private fun seaColor(out: Float, cold: Float): Color {
        val shallow = rgb(0x62D0C8).mix(rgb(0xB7DDE6), cold)
        // A line of foam where the water meets the sand.
        return if (out <= 0.03f) shallow.mix(Color.White, 0.8f) else shallow.mix(rgb(0x1F6FA8).mix(rgb(0x3F7393), cold), min(1f, out / 3.3f))
    }

    /**
     * The sea about the island, its waves where they are [phase] seconds in, [height] high:
     * foam at the shore, bright over the sand and deep further out, icy the more [cold] it is.
     * It is built for every frame, so it is no more than what moves: [farSea] is the rest. After [round]
     * seconds, if that is not 0, the waves are where they were.
     */
    fun sea(mesh: Mesh, phase: Float, round: Float, height: Float, cold: Float) {
        mesh.clear()
        val east = phase * inRounds(1.1f, round)
        val south = phase * inRounds(0.9f, round)
        val stride = STEPS / SEA_STEPS
        for (ring in SEA_OUT.indices) {
            val out = SEA_OUT[ring]
            // The water is calm at the beach, and where the still sea begins.
            val h = height * min(min(1f, out), ((STILL - out) / 5f).coerceIn(0f, 1f))
            val color = seaColor(out, cold)
            for (step in 0 until STEPS step stride) {
                // The foam's edge goes in and out along the shore.
                val wash = if (ring == 1) 0.05f * sin(south + step * (2f * PI.toFloat() * 5f / STEPS)) else 0f
                val r = seaRadius(out + wash, step)
                val x = r * sines[step]
                val z = r * cosines[step]
                val a = x * 1.3f + east
                val b = z * 1.7f - south + x * 0.6f
                // The slope of the waves, drawn steeper than it is: it is what catches the light.
                val sx = h * 4f * (1.3f * cos(a) + 0.6f * cos(b))
                val sz = h * 4f * 1.7f * cos(b)
                mesh.vertex(x, SEA + h * (sin(a) + sin(b)) * 0.5f, z, -sx, 1f, -sz, color)
            }
            if (ring > 0) band(mesh, (ring - 1) * SEA_STEPS, SEA_STEPS, ring * SEA_STEPS, SEA_STEPS)
        }
    }

    /**
     * The sea that lies still, which is built once: far out, to where the haze hides it, and
     * under the land's edge, so that nothing shows between the beach and the water. It reaches
     * a little under the sea that moves, and is drawn before it.
     */
    fun farSea(mesh: Mesh, cold: Float) {
        mesh.clear()
        val foam = seaColor(0f, cold)
        mesh.vertex(0f, SEA, 0f, 0f, 1f, 0f, foam)
        for (step in 0 until STEPS) {
            val r = seaRadius(0.03f, step)
            mesh.vertex(r * sines[step], SEA, r * cosines[step], 0f, 1f, 0f, foam)
        }
        for (step in 0 until STEPS) mesh.triangle(0, 1 + step, 1 + (step + 1) % STEPS)
        var before = 0
        for (ring in FAR_OUT.indices) {
            val row = mesh.vertexCount
            val color = seaColor(FAR_OUT[ring], cold)
            for (step in 0 until STEPS step STEPS / FAR_STEPS[ring]) {
                val r = seaRadius(FAR_OUT[ring], step)
                mesh.vertex(r * sines[step], SEA, r * cosines[step], 0f, 1f, 0f, color)
            }
            if (ring > 0) band(mesh, before, FAR_STEPS[ring - 1], row, FAR_STEPS[ring])
            before = row
        }
    }

    // --- The gulls --------------------------------------------------------------------------

    const val GULLS = 4

    /** A gull's body, looking along x, and where its wings begin: the right one at +z, the left one at -z. */
    val gullBody by model { IsleModels.gullBody }
    val GullShoulder = Point3D(0f, 0.012f, 0.027f)

    /** How far it is from a shoulder to the wrist, where a wing bends. */
    const val GULL_ARM = 0.14f

    /** A wing from the shoulder to the wrist, and from the wrist to the tip: the right ones, then the left ones. */
    val gullArms: List<Model3D> by lazy { listOf(model { IsleModels.gullArmRight }.value, model { IsleModels.gullArmLeft }.value) }
    val gullHands: List<Model3D> by lazy { listOf(model { IsleModels.gullHandRight }.value, model { IsleModels.gullHandLeft }.value) }

    /**
     * Rain or snow about the island: [count] drops, or flakes with [snow], [fallen] metres into
     * their fall and blown [slant] sideways for each metre, turned to a camera at [yaw].
     */
    fun falling(mesh: Mesh, count: Int, snow: Boolean, fallen: Float, slant: Float, phase: Float, yaw: Float) {
        mesh.clear()
        val rx = cos(yaw)
        val rz = -sin(yaw)
        val color = if (snow) Color.White.withAlpha(0.9f) else rgb(0xCFE3F2).withAlpha(0.5f)
        val faint = if (snow) color else color.withAlpha(0.05f)
        val tall = 10f
        for (i in 0 until count) {
            val down = (scatter(i * 3) * tall + fallen * (0.8f + 0.4f * scatter(i * 3 + 1))).mod(tall)
            val sway = if (snow) 0.25f * sin(phase * 1.4f + i) else 0f
            // More of it in front of the island than behind, on the camera's side.
            val across = 14f * (scatter(i * 3 + 2) - 0.5f) + slant * (down - tall / 2f) + sway
            val along = 17f * scatter(i * 7 + 5) - 6f
            val x = across * rx + along * sin(yaw)
            val z = across * rz + along * cos(yaw)
            val y = tall + SEA - down
            val wide = if (snow) 0.022f + 0.022f * scatter(i) else 0.009f
            val high = if (snow) wide * 2f else 0.42f
            // The top of a streak lies where the drop came from.
            val lean = if (snow) 0f else -slant * high
            fun corner(side: Float, up: Float, shift: Float, tone: Color) =
                mesh.vertex(x + rx * (side + shift), y + up, z + rz * (side + shift), 0f, 1f, 0f, tone)
            val a = corner(-wide, 0f, 0f, color)
            val b = corner(wide, 0f, 0f, color)
            val c = corner(wide, high, lean, faint)
            val d = corner(-wide, high, lean, faint)
            mesh.triangle(a, b, c).triangle(a, c, d)
        }
    }
}
