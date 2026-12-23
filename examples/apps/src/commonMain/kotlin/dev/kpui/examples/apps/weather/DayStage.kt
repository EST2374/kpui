package dev.kpui.examples.apps.weather

import dev.kpui.*
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.tan

/**
 * The ground of the day's scene in 3D (W5, with K16): the room of the hour in a house cut open
 * like a doll's house, the train past a town, or the park with its lamp, and the person in it
 * with jointed limbs. The sun or the moon lights it from its place on its arc, a lamp lights
 * the room or the park at night, the air between fades it towards the sky's horizon, and
 * what stands on the ground casts a soft shadow that follows the hour.
 *
 * The sky, its lights, the clouds, the hills and the weather in front stay 2D ([DayScene]);
 * this draws between the hills and the rain. One stage belongs to one scene and keeps the
 * transforms and the window it fills each frame, so that a frame allocates little.
 */
internal class DayStage {
    // Scratch transforms: where the person stands, and one part at a time.
    private val root = Transform3D()
    private val joint = Transform3D()
    private val part = Transform3D()
    private val place = Transform3D()

    // The room's window shows the sky of the hour: four corners, recoloured when the sky's
    // colours change and left alone otherwise, since a mesh that was touched is worked out anew.
    private val window = Mesh()
    private var windowTop = 0
    private var windowLow = 0

    // Where 2D lights and particles go on the canvas, found while the 3D is drawn.
    private var lampAt: Point? = null
    private var headAt: Point? = null
    private var cupAt: Point? = null
    private var screenAt: Point? = null

    /**
     * Draws the ground and what is on it into [scope], with the ground's front edge at
     * [groundTop] on the canvas, for [activity] at [minute] of a day from [sunrise] to [sunset],
     * [phase] seconds into the animation, under [sky]; [clear] when the sun or the moon shows.
     */
    fun draw(
        scope: PaintScope,
        groundTop: Float,
        minute: Int,
        sunrise: Int,
        sunset: Int,
        activity: Activity,
        phase: Float,
        sky: Sky,
        clear: Boolean,
    ) = with(scope) {
        val w = width
        val h = height
        // The camera: the house, eaves and all, about as wide as the 2D one was, where it
        // stands on groundTop. From a little above the ground, looking up enough that the
        // ground lies low.
        val half = tan(FOV / 2f * PI.toFloat() / 180f)
        val pixels = min(310f, w - 60f) / HOUSE_W
        val distance = (h / 2f) / (pixels * half)
        val eye = 1.4f
        val pitch = atan((groundTop - h / 2f) / (h / 2f) * half) - atan(eye / distance)
        val camera = Camera(
            Point3D(0f, eye, distance),
            target = Point3D(0f, eye + distance * tan(pitch), 0f),
            fieldOfView = FOV,
            near = 0.5f,
            far = distance * 5f,
        )
        // Half the width the camera sees where the house stands: what a train crosses.
        val reach = distance * half * w / h

        val night = sky.night
        val lamp = night > 0.4f
        val lighting = light(minute, sunrise, sunset, sky, clear, distance, lamp, activity)

        lampAt = null; headAt = null; cupAt = null; screenAt = null
        scene3d(camera, lighting) {
            smoothEdges = true
            ground(Models.lawn)
            when (activity) {
                Activity.ToWork -> train(phase, sky, reach, forward = true)
                Activity.Home -> train(phase, sky, reach, forward = false)
                Activity.Sport -> park(phase, lamp, reach)
                else -> house(activity, phase, sky, lamp)
            }
        }

        // Lights glow through the air, and the room's small things rise as 2D.
        lampAt?.let { glow(it.x, it.y + 6f, 80f, Lamp, 0.7f) }
        screenAt?.let { glow(it.x, it.y, 26f, rgb(0xBFE0FF), 0.6f) }
        headAt?.let { head ->
            for (k in 0 until 3) {
                val t = ((phase * 0.5f + k / 3f) % 1f)
                zed(head.x + 10f + t * 26f + k * 4f, head.y - 12f - t * 40f, 5f + t * 4f, Color.White.withAlpha(1f - t))
            }
        }
        cupAt?.let { cup ->
            for (k in 0 until 2) {
                val t = (phase * 0.6f + k * 0.5f) % 1f
                quad(Rect(cup.x - 2.5f + sin(t * 6f + k) * 3f, cup.y - 6f - t * 18f, 5f, 5f), Color.White.withAlpha(0.5f * (1f - t)), radius = 2.5f)
            }
        }
    }

    /**
     * The light of the hour: the sun on its arc by day, warm when low and gone at the horizon,
     * the moon by night, dimmer behind clouds; ambient light from the sky; a lamp in the room
     * or the park at night; fog in the colour of the far hills.
     */
    private fun light(
        minute: Int,
        sunrise: Int,
        sunset: Int,
        sky: Sky,
        clear: Boolean,
        distance: Float,
        lamp: Boolean,
        activity: Activity,
    ): Lighting {
        val dayLength = (sunset - sunrise).coerceAtLeast(1)
        val veil = if (clear) 1f else 0.45f
        val direction: Point3D
        val color: Color
        val strength: Float
        if (minute in sunrise..sunset) {
            val f = (minute - sunrise) / dayLength.toFloat()
            val height = sin(PI.toFloat() * f)
            // From the left in the morning to the right in the evening, a little from in front,
            // as the 2D sun moves; warm and weak near the horizon.
            direction = Point3D(-kotlin.math.cos(PI.toFloat() * f) * 0.9f, height + 0.08f, 0.55f)
            strength = min(1f, height * 4f) * veil
            color = rgb(0xFFF2DC).mix(rgb(0xFF9F5E), (1f - min(1f, height * 2.5f))).scaled(strength)
        } else {
            val f = Math.floorMod(minute - sunset, 1440) / (1440 - dayLength).toFloat()
            val height = sin(PI.toFloat() * f)
            direction = Point3D(-kotlin.math.cos(PI.toFloat() * f) * 0.9f, height * 0.8f + 0.1f, 0.55f)
            strength = min(1f, height * 4f) * veil * 0.5f
            color = rgb(0x8E9AD0).scaled(strength)
        }
        val night = sky.night
        // Bright and a little warm by day, as Samsung's scenes are: no side falls into grey.
        val ambient = rgb(0x9CA5BA).mix(rgb(0x404C80), night).mix(sky.horizon, 0.2f)
        val points = when {
            !lamp -> emptyList()
            activity == Activity.Sport -> listOf(PointLight(Point3D(0f, 3f, -0.4f), Lamp, range = 6f))
            activity == Activity.Sleep || activity == Activity.ToWork || activity == Activity.Home -> emptyList()
            else -> listOf(PointLight(Point3D(-1.4f, 2.2f, 0.3f), Lamp, range = 5.5f))
        }
        val far = sky.horizon.mix(sky.top, 0.4f).mix(Deep, 0.25f + night * 0.45f)
        return Lighting(
            direction = direction,
            color = color,
            ambient = ambient,
            points = points,
            fog = Fog(far, distance * 0.5f, distance * 2.6f),
            shadows = CastShadows(Color.Black.withAlpha(0.32f * strength + 0.04f), softness = 0.12f),
        )
    }

    // -----------------------------------------------------------------------------------------
    // The house
    // -----------------------------------------------------------------------------------------

    private fun Scene3DScope.house(activity: Activity, phase: Float, sky: Sky, lamp: Boolean) {
        val office = activity == Activity.Work
        // The shell under everything in it: from this camera nothing in the room is behind
        // its walls, floor or ceiling, and their large faces would sort badly against it.
        mesh(if (office) Models.office else Models.room, castsShadow = true, layer = -1)
        mesh(Models.windowFrame, layer = 1)
        val top = sky.top.argb
        val low = sky.horizon.argb
        if (window.triangleCount == 0 || top != windowTop || low != windowLow) {
            windowTop = top
            windowLow = low
            window.clear()
            val a = window.vertex(-0.65f, 0.55f, 0f, 0f, 0f, 1f, Color(low))
            val b = window.vertex(0.65f, 0.55f, 0f, 0f, 0f, 1f, Color(low))
            val c = window.vertex(0.65f, 1.65f, 0f, 0f, 0f, 1f, Color(top))
            val d = window.vertex(-0.65f, 1.65f, 0f, 0f, 0f, 1f, Color(top))
            window.triangle(a, b, c).triangle(a, c, d)
        }
        mesh(window, place.reset().translate(1.9f, 0.6f, -1.53f), lit = false, layer = 2)
        mesh(Models.windowBars, layer = 3)
        mesh(Models.furnishing)
        mesh(Models.garden, castsShadow = true)
        if (lamp && activity != Activity.Sleep) {
            mesh(Models.lamp, place.reset().translate(-1.4f, 0f, 0.3f))
            mesh(Models.lampShade, place, lit = false)
            lampAt = project(Point3D(-1.4f, 2.35f, 0.3f))
        }
        val floor = Models.FLOOR
        when (activity) {
            Activity.Sleep -> {
                mesh(Models.nightstand, place.reset().translate(0.35f, floor, -1.05f))
                mesh(Models.bed, place.reset().translate(-1.2f, floor, -0.7f))
                mesh(Models.blanket, place)
                root.reset().translate(-2.25f, floor + 0.72f, -0.7f)
                mesh(Models.head, root)
                mesh(Models.hair, joint.set(root).translate(-0.05f, 0.02f, 0f))
                headAt = project(Point3D(-2.25f, floor + 0.9f, -0.7f))
            }
            Activity.WakeUp -> {
                mesh(Models.nightstand, place.reset().translate(0.35f, floor, -1.05f))
                mesh(Models.bed, place.reset().translate(-1.2f, floor, -0.7f))
                mesh(Models.blanketBack, place)
                // A stretch: arms up and swaying, facing the camera.
                val sway = sin(phase * 2f) * 15f
                root.reset().translate(1.2f, floor, 0.2f)
                standing(armL = 165f + sway, armR = 165f - sway, sideL = 20f, sideR = -20f)
            }
            Activity.Breakfast -> {
                mesh(Models.table, place.reset().translate(0.7f, floor, -0.3f))
                mesh(Models.chair, place.reset().translate(-0.55f, floor, -0.3f))
                mesh(Models.breakfast, place.reset().translate(0.7f, floor, -0.3f))
                cupAt = project(Point3D(0.85f, floor + 1.15f, -0.3f))
                val sip = ((sin(phase * 1.2f) + 1f) / 2f).let { if (it > 0.75f) (it - 0.75f) * 4f else 0f }
                root.reset().translate(-0.55f, floor + 0.5f, -0.3f).rotateY(90f)
                sitting(forearm = 70f + sip * 60f)
            }
            Activity.Work -> {
                mesh(Models.desk, place.reset().translate(0.7f, floor, -0.5f))
                mesh(Models.chair, place.reset().translate(-0.6f, floor, -0.5f))
                // Over the window's layers: the laptop's lid reaches up in front of the wall.
                mesh(Models.laptop, place.reset().translate(0.65f, floor + 1.0f, -0.5f).rotateY(-90f), layer = 4)
                mesh(Models.screen, place, lit = false, layer = 5)
                mesh(Models.deskThings, place.reset().translate(0.7f, floor, -0.5f), layer = 4)
                screenAt = project(Point3D(0.85f, floor + 1.2f, -0.5f))
                val tap = abs(sin(phase * 9f)) * 12f
                root.reset().translate(-0.6f, floor + 0.5f, -0.5f).rotateY(90f)
                sitting(forearm = 85f + tap)
            }
            else -> {
                mesh(Models.armchair, place.reset().translate(-0.6f, floor, -0.4f).rotateY(90f))
                mesh(Models.sideTable, place.reset().translate(-1.45f, floor, -0.55f))
                mesh(Models.cat, place.reset().translate(0.9f, floor, 0.4f).rotateY(-30f))
                root.reset().translate(-0.55f, floor + 0.5f, -0.4f).rotateY(90f)
                sitting(forearm = 100f)
                // The book in both hands, its page turning now and then.
                val turn = ((phase * 0.25f) % 1f).let { if (it > 0.9f) (it - 0.9f) * 10f else 0f }
                mesh(Models.book, joint.set(root).translate(0f, 0.62f, 0.5f).rotateX(-60f))
                mesh(Models.page, part.set(joint).rotateY(-turn * 170f))
            }
        }
    }

    // -----------------------------------------------------------------------------------------
    // The person
    // -----------------------------------------------------------------------------------------

    /**
     * The person standing at [root], facing +z: arms raised forwards by [armL] and [armR]
     * degrees and out to the side by [sideL] and [sideR], legs forwards by [legL] and [legR].
     */
    private fun Scene3DScope.standing(
        armL: Float,
        armR: Float,
        sideL: Float = 0f,
        sideR: Float = 0f,
        legL: Float = 0f,
        legR: Float = 0f,
        shadow: Boolean = false,
    ) {
        val hip = 0.92f
        leg(-0.11f, hip, legL, 5f, shadow)
        leg(0.11f, hip, legR, 5f, shadow)
        mesh(Models.torso, joint.set(root).translate(0f, hip, 0f))
        if (shadow) castShadow(Models.torsoShadow, joint)
        arm(-0.28f, hip + 0.56f, armL, -sideL, 15f, shadow)
        arm(0.28f, hip + 0.56f, armR, -sideR, 15f, shadow)
        headOn(hip + 0.62f, shadow)
    }

    /** The person sitting with the hips at [root], facing +z; [forearm] lifts the hands. */
    private fun Scene3DScope.sitting(forearm: Float) {
        // Thighs forwards on the seat, shins down.
        for (x in floatArrayOf(-0.11f, 0.11f)) {
            joint.set(root).translate(x, 0f, 0f).rotateX(-90f)
            mesh(Models.thigh, part.set(joint).translate(0f, -Models.LEG, 0f))
            mesh(Models.shin, part.set(joint).translate(0f, -Models.LEG, 0f).rotateX(90f).translate(0f, -Models.LEG, 0f))
        }
        mesh(Models.torso, joint.set(root))
        arm(-0.28f, 0.56f, 30f, 0f, forearm, false)
        arm(0.28f, 0.56f, 30f, 0f, forearm, false)
        headOn(0.62f, false)
    }

    private fun Scene3DScope.leg(x: Float, hip: Float, forward: Float, bend: Float, shadow: Boolean) {
        joint.set(root).translate(x, hip, 0f).rotateX(-forward)
        mesh(Models.thigh, part.set(joint).translate(0f, -Models.LEG, 0f))
        if (shadow) castShadow(Models.thighShadow, part)
        // The knee bends backwards, more as the leg swings back.
        val knee = bend + max(0f, -forward) * 0.8f
        mesh(Models.shin, part.set(joint).translate(0f, -Models.LEG, 0f).rotateX(knee).translate(0f, -Models.LEG, 0f))
        if (shadow) castShadow(Models.shinShadow, part)
    }

    private fun Scene3DScope.arm(x: Float, shoulder: Float, forward: Float, out: Float, elbow: Float, shadow: Boolean) {
        joint.set(root).translate(x, shoulder, 0f).rotateZ(if (x < 0f) -out else out).rotateX(-forward)
        mesh(Models.upperArm, part.set(joint).translate(0f, -Models.ARM, 0f))
        if (shadow) castShadow(Models.upperArmShadow, part)
        mesh(Models.forearm, part.set(joint).translate(0f, -Models.ARM, 0f).rotateX(-elbow).translate(0f, -Models.ARM, 0f))
        if (shadow) castShadow(Models.forearmShadow, part)
    }

    private fun Scene3DScope.headOn(neck: Float, shadow: Boolean) {
        joint.set(root).translate(0f, neck + 0.2f, 0f)
        mesh(Models.head, joint)
        if (shadow) castShadow(Models.headShadow, joint)
        mesh(Models.hair, part.set(joint).translate(0f, 0.03f, -0.05f))
    }

    // -----------------------------------------------------------------------------------------
    // The train and the park
    // -----------------------------------------------------------------------------------------

    private fun Scene3DScope.train(phase: Float, sky: Sky, reach: Float, forward: Boolean) {
        val lit = sky.night > 0.3f
        // The town behind, its windows lit in the dark.
        for (i in 0 until Models.TOWN) {
            val x = -reach * 2f + i * reach * 4f / (Models.TOWN - 1)
            // The facades, then their doors and glass over them, the lit windows over those, and
            // the trees in front over all of it: each a layer, as small faces on large ones
            // would sort badly.
            mesh(Models.buildings[i], place.reset().translate(x, 0f, -11f - (i % 3) * 1.6f), castsShadow = true)
            mesh(Models.townGlass[i], place, layer = 1)
            if (lit) mesh(Models.townWindows[i], place, lit = false, layer = 2)
            if (i % 2 == 1) mesh(Models.tree, place.reset().translate(x + 1.4f, 0f, -8.4f).scale(0.8f).rotateY(i * 61f), castsShadow = true, layer = 3)
        }
        mesh(Models.track, layer = -1)
        val length = Models.CARRIAGE
        val span = 2f * reach + length + 4f
        val run = (phase * 3.2f) % span
        val x = if (forward) -reach - length / 2f - 2f + run else reach + length / 2f + 2f - run
        // In front of the town and its windows, whatever the sort would make of them.
        mesh(Models.carriage, place.reset().translate(x, 0f, 0f), castsShadow = true, layer = 4)
        mesh(if (lit) Models.trainWindowsLit else Models.trainWindows, place, lit = !lit, layer = 5)
        // The person at the middle window.
        mesh(Models.head, root.reset().translate(x - length / 2f + 3.51f, 1.32f, 1.02f).scale(1f, 1f, 0.35f), layer = 6)
        mesh(Models.hair, root.translate(-0.06f, 0.04f, -0.02f), layer = 6)
    }

    private fun Scene3DScope.park(phase: Float, lamp: Boolean, reach: Float) {
        mesh(Models.path, layer = -1)
        for (i in 0 until 6) {
            val x = -reach * 1.1f + i * reach * 0.44f
            val tree = if (i % 3 == 1) Models.fir else Models.tree
            mesh(tree, place.reset().translate(x, 0f, -2.4f - (i % 2) * 1.4f).rotateY(i * 47f), castsShadow = true)
        }
        mesh(Models.bench, place.reset().translate(-2.2f, 0f, -0.6f), castsShadow = true)
        mesh(Models.bench, place.reset().translate(2.4f, 0f, -0.6f), castsShadow = true)
        mesh(Models.flowerBed, place.reset().translate(1.0f, 0f, 2.2f))
        mesh(Models.flowerBed, place.reset().translate(-3.4f, 0f, 2.0f).rotateY(40f))
        mesh(Models.lampPost, place.reset().translate(0f, 0f, -0.4f), castsShadow = true)
        if (lamp) {
            mesh(Models.lampGlobe, place, lit = false)
            lampAt = project(Point3D(0f, 3.05f, -0.4f))
        }
        // The runner across the park, arms and legs swinging, facing the way it runs.
        val span = 2f * reach + 2f
        val x = (phase * 1.9f) % span - reach - 1f
        val stride = sin(phase * 9f) * 40f
        val bob = abs(sin(phase * 9f)) * 0.06f
        root.reset().translate(x, bob, 0.9f).rotateY(90f)
        standing(armL = -stride * 0.8f, armR = stride * 0.8f, legL = stride, legR = -stride, shadow = true)
    }

    private companion object {
        const val FOV = 40f
        const val HOUSE_W = 7.6f
    }
}

/** This colour times [k], each channel, alpha kept. */
private fun Color.scaled(k: Float): Color =
    Color((alpha shl 24) or ((red * k).toInt().coerceIn(0, 255) shl 16) or ((green * k).toInt().coerceIn(0, 255) shl 8) or (blue * k).toInt().coerceIn(0, 255))

/**
 * The models of the stage, built once: soft and rounded as Samsung's weather draws its scenes,
 * boxes with rounded edges ([Mesh.roundedBox]), limbs as capsules, round things with enough
 * segments to shade smooth, in clear pastel colours.
 */
private object Models {
    const val FLOOR = 0.2f
    const val LEG = 0.44f
    const val ARM = 0.3f
    const val CARRIAGE = 7f
    const val TOWN = 12
    private const val TOWN_LOW = 1.8f
    private const val TOWN_RISE = 3f

    private val Wall = rgb(0xF7E8D8)
    private val Wainscot = rgb(0x8FC2A8)
    private val OfficeWall = rgb(0xE2E8F5)
    private val OfficeWainscot = rgb(0xA4B5E3)
    private val Grass = rgb(0x6FB08A)
    private val Dark = rgb(0x343A52)
    private val Floorboards = rgb(0xD39A66)
    private val Trim = rgb(0xFBF8F3)
    private val Leaf = rgb(0x4F9E6E)
    private val Curtain = rgb(0xE9A27C)
    private val Brick = rgb(0xB8664F)
    private val Bloom = listOf(rgb(0xEE6B6B), rgb(0xF6C343), rgb(0xF39BC4), rgb(0xFFFFFF), rgb(0xB28CE8))
    private val Spines = listOf(rgb(0xD9574F), rgb(0x3F7CC4), rgb(0xF0B440), rgb(0x4FA37A), rgb(0x8A62C9), rgb(0xEDE3D3), rgb(0xE07B39))

    /**
     * A box with softly rounded edges, standing on y = 0; with one segment a plain box, for the
     * small things (a book, a board) whose rounding would not show but would cost triangles.
     */
    private fun soft(width: Float, height: Float, depth: Float, color: Color, radius: Float = 0.06f, segments: Int = 2) =
        if (segments <= 1) Mesh.box(width, height, depth, color) else Mesh.roundedBox(width, height, depth, radius, color, segments)

    /** A thin round rod [length] long standing on y = 0: a leg, a stem, a pencil. */
    private fun rod(radius: Float, length: Float, color: Color) = Mesh.cylinder(radius, length, color, segments = 7)

    /** A capsule [length] long and [radius] thick, standing on y = 0: a limb, a leg of a table. */
    private fun capsule(radius: Float, length: Float, color: Color) =
        Mesh.roundedBox(2 * radius, length, 2 * radius, radius, color, segments = 2)

    private fun at(x: Float, y: Float, z: Float) = Transform3D().translate(x, y, z)

    /**
     * The lawn, mottled: each corner of its grid a little lighter, yellower or deeper, so the
     * grass is not one flat green.
     */
    val lawn = Mesh().also { lawn ->
        val segments = 24
        val width = 90f
        val depth = 34f
        for (row in 0..segments) {
            for (column in 0..segments) {
                val x = -width / 2f + width * column / segments
                val z = depth / 2f - depth * row / segments - 8f
                val k = row * 101 + column
                val color = Grass.mix(rgb(0x9CCF8A), hash(k, 70) * 0.45f).mix(rgb(0x3F8466), hash(k, 71) * 0.35f)
                lawn.vertex(x, 0f, z, 0f, 1f, 0f, color)
            }
        }
        for (row in 0 until segments) {
            for (column in 0 until segments) {
                val a = row * (segments + 1) + column
                lawn.triangle(a, a + 1, a + segments + 2)
                lawn.triangle(a, a + segments + 2, a + segments + 1)
            }
        }
    }

    private fun shell(wall: Color, lower: Color, roof: Color) = Mesh().apply {
        // The floor: a slab, and boards on it in three shades of wood.
        add(soft(6.9f, FLOOR, 3.5f, Floorboards.mix(Wood, 0.45f), radius = 0.08f))
        for (k in 0 until 9) {
            val shade = when (k % 3) { 0 -> Floorboards; 1 -> Floorboards.mix(Color.White, 0.12f); else -> Floorboards.mix(Wood, 0.22f) }
            add(soft(6.62f, 0.014f, 0.35f, shade, radius = 0.006f, segments = 1), at(0f, FLOOR - 0.004f, -1.36f + k * 0.37f))
        }
        add(soft(6.8f, 2.8f, 0.16f, wall), at(0f, FLOOR, -1.62f))
        add(soft(0.16f, 2.8f, 3.4f, wall), at(-3.32f, FLOOR, 0f))
        add(soft(0.16f, 2.8f, 3.4f, wall), at(3.32f, FLOOR, 0f))
        // Panelling to the height of a chair's back, a white rail on it and a skirting board.
        add(soft(6.44f, 0.95f, 0.04f, lower, radius = 0.015f, segments = 1), at(0f, FLOOR, -1.52f))
        add(soft(6.44f, 0.06f, 0.07f, Trim, radius = 0.02f, segments = 1), at(0f, FLOOR + 0.93f, -1.51f))
        for (x in listOf(-3.22f, 3.22f)) {
            add(soft(0.04f, 0.95f, 3.24f, lower, radius = 0.015f, segments = 1), at(x, FLOOR, 0.02f))
            add(soft(0.07f, 0.06f, 3.24f, Trim, radius = 0.02f, segments = 1), at(x, FLOOR + 0.93f, 0.02f))
        }
        // The fronts of the walls and the floor, trimmed white as a doll's house is.
        for (x in listOf(-3.32f, 3.32f)) add(soft(0.22f, 2.84f, 0.08f, Trim, segments = 1), at(x, FLOOR, 1.7f))
        // The gable behind, in the wall's colour, and the roof as two thick rounded slabs with
        // a white eave in front, and a chimney of brick.
        val gable = Path().moveTo(-3.4f, 0f).lineTo(3.4f, 0f).lineTo(0f, -1.34f).close()
        add(Mesh.extrude(gable, 0.16f, wall), at(0f, FLOOR + 2.8f, -1.62f))
        val slope = atan(1.5f / 3.8f) * 180f / PI.toFloat()
        val run = 4.15f
        for (side in listOf(-1f, 1f)) {
            val slab = Transform3D().translate(side * 1.9f, FLOOR + 2.8f + 0.68f, 0f).rotateZ(-side * slope).translate(0f, -0.1f, 0f)
            add(soft(run, 0.2f, 4f, roof, radius = 0.09f), slab)
            add(soft(run, 0.12f, 0.06f, Trim, radius = 0.03f, segments = 1), Transform3D().set(slab).translate(0f, 0.04f, 2.0f))
        }
        add(soft(0.42f, 1.1f, 0.42f, Brick, radius = 0.04f), at(1.75f, FLOOR + 3.2f, -0.7f))
        add(soft(0.5f, 0.1f, 0.5f, Brick.mix(Deep, 0.25f), segments = 1), at(1.75f, FLOOR + 4.28f, -0.7f))
    }

    val room = shell(Wall, Wainscot, rgb(0xD9694E))
    val office = shell(OfficeWall, OfficeWainscot, rgb(0x5A76C6))

    // The window: a white frame, over which its sky is laid, and bars over that.
    val windowFrame = soft(1.5f, 1.3f, 0.06f, Trim, radius = 0.05f).let { Mesh().add(it, at(1.9f, 1.05f, -1.58f)) }
    val windowBars = Mesh().apply {
        add(soft(0.05f, 1.1f, 0.03f, Trim, radius = 0.015f, segments = 1), at(1.9f, 1.15f, -1.5f))
        add(soft(1.3f, 0.05f, 0.03f, Trim, radius = 0.015f, segments = 1), at(1.9f, 1.68f, -1.5f))
    }

    // What every room has: a sill and curtains at the window, a rug, a bookcase, a picture, a
    // big plant and a clock.
    val furnishing = Mesh().apply {
        add(soft(1.72f, 0.07f, 0.22f, Trim, radius = 0.03f), at(1.9f, 1.0f, -1.44f))
        for (x in listOf(0.94f, 2.86f)) {
            add(soft(0.34f, 1.78f, 0.06f, Curtain, segments = 1), at(x, 0.82f, -1.44f))
            // Folds: lighter strips down the curtain.
            for (k in 0 until 2) add(soft(0.05f, 1.74f, 0.02f, Curtain.mix(Color.White, 0.22f), radius = 0.01f, segments = 1), at(x - 0.08f + k * 0.16f, 0.84f, -1.4f))
        }
        add(rod(0.025f, 2.2f, Wood), Transform3D().translate(0.8f, 2.62f, -1.44f).rotateZ(-90f))
        add(Mesh.cylinder(1f, 0.012f, rgb(0xE8B04A), segments = 28), Transform3D().translate(0.4f, FLOOR + 0.01f, 0.45f).scale(1.55f, 1f, 0.75f))
        add(Mesh.cylinder(0.86f, 0.014f, rgb(0xD96F5A), segments = 28), Transform3D().translate(0.4f, FLOOR + 0.012f, 0.45f).scale(1.55f, 1f, 0.75f))
        add(Mesh.cylinder(0.5f, 0.016f, rgb(0xF3DDBF), segments = 24), Transform3D().translate(0.4f, FLOOR + 0.014f, 0.45f).scale(1.55f, 1f, 0.75f))
        // The bookcase in the left corner, open in front, its shelves full of coloured spines.
        val shelfWood = Floorboards.mix(Color.White, 0.25f)
        add(soft(0.62f, 1.95f, 0.04f, shelfWood.mix(Wood, 0.2f), radius = 0.015f, segments = 1), at(-2.82f, FLOOR, -1.48f))
        for (x in listOf(-3.11f, -2.53f)) add(soft(0.04f, 1.95f, 0.34f, shelfWood, radius = 0.015f, segments = 1), at(x, FLOOR, -1.33f))
        for (k in 0 until 5) add(soft(0.62f, 0.035f, 0.34f, shelfWood, radius = 0.012f, segments = 1), at(-2.82f, FLOOR + k * 0.47f, -1.33f))
        for (shelf in 0 until 4) {
            var x = -3.07f
            var n = shelf * 7
            while (x < -2.62f) {
                val wide = 0.05f + hash(n, 80) * 0.04f
                val tall = 0.26f + hash(n, 81) * 0.12f
                val lean = if (hash(n, 82) > 0.85f) 12f else 0f
                add(
                    soft(wide, tall, 0.22f, Spines[(n * 5 + shelf) % Spines.size], radius = 0.01f, segments = 1),
                    Transform3D().translate(x + wide / 2f, FLOOR + 0.035f + shelf * 0.47f, -1.3f).rotateZ(-lean),
                )
                x += wide + 0.008f
                n++
            }
            // A pot or a box at the end of some shelves.
            if (shelf % 2 == 0) add(Mesh.cylinder(0.06f, 0.12f, rgb(0x6FB3C9), segments = 12), at(-2.6f + 0.02f, FLOOR + 0.035f + shelf * 0.47f, -1.3f))
        }
        // A picture of a sunset over the sea on the back wall.
        add(soft(1.0f, 0.72f, 0.04f, Wood, radius = 0.02f, segments = 1), at(-1.15f, 1.5f, -1.52f))
        add(soft(0.88f, 0.34f, 0.02f, rgb(0xF4A96B), radius = 0.008f, segments = 1), at(-1.15f, 1.9f, -1.49f))
        add(soft(0.88f, 0.26f, 0.02f, rgb(0x4F86B8), radius = 0.008f, segments = 1), at(-1.15f, 1.56f, -1.49f))
        add(Mesh.cylinder(0.09f, 0.02f, rgb(0xFFE08A), segments = 16), Transform3D().translate(-0.95f, 1.95f, -1.49f).rotateX(90f))
        // A round clock over the door side.
        add(Mesh.cylinder(0.17f, 0.04f, Trim, segments = 24), Transform3D().translate(0.35f, 2.3f, -1.52f).rotateX(90f))
        add(soft(0.02f, 0.11f, 0.01f, Dark, radius = 0.005f, segments = 1), at(0.35f, 2.3f, -1.47f))
        add(soft(0.08f, 0.02f, 0.01f, Dark, radius = 0.005f, segments = 1), Transform3D().translate(0.38f, 2.3f, -1.47f))
        add(bigPlant(), at(2.75f, FLOOR, 1.0f))
    }

    /** A plant in a pot as tall as a person's hip: leaves as flattened balls in several greens. */
    private fun bigPlant() = Mesh().apply {
        add(Mesh.lathe(listOf(Point(0f, 0f), Point(0.17f, 0f), Point(0.22f, 0.42f), Point(0.24f, 0.46f), Point(0f, 0.46f)), rgb(0xE28F6E), segments = 18))
        for (k in 0 until 7) {
            val angle = k * 51f
            val green = Leaf.mix(rgb(0x8ACB7E), hash(k, 90) * 0.6f).mix(Deep, hash(k, 91) * 0.15f)
            add(
                Mesh.sphere(0.22f, green, segments = 8, rings = 5),
                Transform3D().translate(0f, 0.5f, 0f).rotateY(angle).rotateZ(25f + hash(k, 92) * 30f)
                    .translate(0f, 0.32f + hash(k, 93) * 0.25f, 0f).scale(0.55f, 1f, 0.22f),
            )
        }
    }

    // Small trees, bushes in flower and stepping stones around the house.
    val garden = Mesh().apply {
        for ((x, z) in listOf(-3.95f to 1.55f, 3.95f to 1.35f, -4.1f to -0.6f)) {
            for (k in 0 until 3) {
                val green = Leaf.mix(rgb(0x8ACB7E), hash(k + (x * 10).toInt(), 94) * 0.5f).mix(Deep, 0.05f * k)
                add(Mesh.sphere(0.38f - k * 0.05f, green, segments = 10, rings = 7), at(x + (k - 1f) * 0.3f, 0.28f + (k % 2) * 0.16f, z + (k % 3) * 0.1f))
            }
            for (k in 0 until 5) {
                add(Mesh.sphere(0.05f, Bloom[(k + (x * 3).toInt().let { abs(it) }) % Bloom.size], segments = 6, rings = 4),
                    at(x - 0.4f + hash(k, 95) * 0.8f, 0.42f + hash(k, 96) * 0.25f, z + 0.18f + hash(k, 97) * 0.12f))
            }
        }
        // Flowers along the front of the floor.
        for (k in 0 until 18) {
            val x = -3.0f + k * 0.36f + hash(k, 98) * 0.1f
            if (x in -0.4f..1.2f) continue
            add(Mesh.box(0.025f, 0.16f, 0.025f, Leaf), at(x, 0f, 2.0f))
            add(Mesh.sphere(0.055f, Bloom[k % Bloom.size], segments = 6, rings = 4), at(x, 0.17f, 2.0f))
        }
        for ((k, p) in listOf(0.35f to 2.25f, 0.1f to 2.95f, 0.5f to 3.65f).withIndex()) {
            add(Mesh.cylinder(0.24f, 0.03f, rgb(0xC9C3B8).mix(Color.White, k * 0.05f), segments = 18), Transform3D().translate(p.first, 0f, p.second).scale(1.3f, 1f, 0.8f))
        }
    }

    val lamp = Mesh().apply {
        add(Mesh.cylinder(0.015f, 0.55f, Dark, segments = 6), Transform3D().translate(0f, 2.45f, 0f))
    }
    val lampShade = Mesh.lathe(
        listOf(Point(0f, 0f), Point(0.24f, 0f), Point(0.2f, 0.08f), Point(0.08f, 0.2f), Point(0f, 0.21f)),
        Lamp, segments = 18,
    ).let { Mesh().add(it, Transform3D().translate(0f, 2.3f, 0f)) }

    val bed = Mesh().apply {
        val frame = Floorboards.mix(Wood, 0.5f)
        add(soft(2.4f, 0.32f, 1.2f, frame, radius = 0.08f))
        add(soft(2.3f, 0.18f, 1.12f, Color.White, radius = 0.08f, segments = 2), at(0f, 0.3f, 0f))
        add(soft(0.14f, 1.0f, 1.24f, frame, radius = 0.07f), at(-1.2f, 0f, 0f))
        add(soft(0.12f, 0.55f, 1.24f, frame, radius = 0.06f), at(1.2f, 0f, 0f))
        add(soft(0.42f, 0.16f, 0.5f, rgb(0xF2C5B6), radius = 0.08f, segments = 2), at(-0.9f, 0.46f, -0.27f))
        add(soft(0.42f, 0.16f, 0.5f, rgb(0xFBF3E6), radius = 0.08f, segments = 2), at(-0.9f, 0.46f, 0.27f))
    }
    private val Blanket = rgb(0x6F86E0)
    val blanket = Mesh().apply {
        add(soft(1.65f, 0.24f, 1.16f, Blanket, radius = 0.12f, segments = 2), at(0.3f, 0.42f, 0f))
        // A turned-down top in white and a stripe across.
        add(soft(0.2f, 0.25f, 1.17f, Color.White, radius = 0.1f, segments = 2), at(-0.45f, 0.43f, 0f))
        add(soft(0.14f, 0.25f, 1.17f, rgb(0xF6C343), radius = 0.06f, segments = 2), at(0.75f, 0.43f, 0f))
    }
    val blanketBack = Mesh().apply {
        add(soft(1.25f, 0.22f, 1.16f, Blanket, radius = 0.1f, segments = 2), at(0.5f, 0.42f, 0f))
        add(soft(0.14f, 0.23f, 1.17f, rgb(0xF6C343), radius = 0.06f, segments = 2), at(0.75f, 0.43f, 0f))
    }
    val nightstand = Mesh().apply {
        add(soft(0.48f, 0.5f, 0.4f, Floorboards.mix(Color.White, 0.3f), radius = 0.05f))
        add(soft(0.36f, 0.04f, 0.02f, Wood, radius = 0.01f, segments = 1), at(0f, 0.33f, 0.2f))
        add(Mesh.cylinder(0.05f, 0.2f, Dark, segments = 10), at(0f, 0.5f, 0f))
        add(Mesh.lathe(listOf(Point(0f, 0f), Point(0.13f, 0f), Point(0.09f, 0.16f), Point(0f, 0.16f)), rgb(0xF7D9A8), segments = 16), at(0f, 0.68f, 0f))
    }

    val table = Mesh().apply {
        add(soft(1.5f, 0.08f, 0.9f, Floorboards, radius = 0.04f), Transform3D().translate(0f, 0.94f, 0f))
        add(rod(0.06f, 0.96f, Floorboards.mix(Wood, 0.4f)))
    }
    val chair = Mesh().apply {
        val wood = Floorboards.mix(Wood, 0.4f)
        add(soft(0.52f, 0.07f, 0.52f, wood, radius = 0.035f), Transform3D().translate(0f, 0.43f, 0f))
        add(soft(0.07f, 0.62f, 0.52f, wood, radius = 0.035f), Transform3D().translate(-0.25f, 0.5f, 0f))
        for (x in listOf(-0.2f, 0.2f)) for (z in listOf(-0.2f, 0.2f)) add(rod(0.03f, 0.46f, wood), Transform3D().translate(x, 0f, z))
    }
    val breakfast = Mesh().apply {
        add(Mesh.cylinder(0.07f, 0.14f, Color.White, segments = 16), Transform3D().translate(0.15f, 1.02f, 0f))
        add(soft(0.3f, 0.06f, 0.2f, rgb(0xE8B872), radius = 0.03f), Transform3D().translate(0.45f, 1.02f, 0.1f))
    }
    val desk = Mesh().apply {
        val top = rgb(0xEFE6DA)
        val metal = rgb(0x7E8DB4)
        add(soft(1.7f, 0.07f, 0.8f, top, radius = 0.035f), at(0f, 0.94f, 0f))
        // Drawers on the right, legs on the left.
        add(soft(0.5f, 0.9f, 0.72f, rgb(0xF5F1EA), radius = 0.04f), at(0.55f, 0.04f, 0f))
        for (k in 0 until 3) add(soft(0.18f, 0.035f, 0.03f, metal, radius = 0.012f, segments = 1), at(0.55f, 0.2f + k * 0.28f, 0.36f))
        for (z in listOf(-0.3f, 0.3f)) add(rod(0.025f, 0.94f, metal), at(-0.78f, 0f, z))
    }
    // On the desk: a stack of books, a mug, a pot of pencils and a small plant.
    val deskThings = Mesh().apply {
        add(soft(0.3f, 0.05f, 0.22f, rgb(0x3F7CC4), radius = 0.012f, segments = 1), at(-0.42f, 1.01f, -0.18f))
        add(soft(0.27f, 0.05f, 0.2f, rgb(0xF0B440), radius = 0.012f, segments = 1), at(-0.41f, 1.06f, -0.18f))
        add(soft(0.29f, 0.04f, 0.21f, rgb(0xD9574F), radius = 0.012f, segments = 1), at(-0.43f, 1.11f, -0.18f))
        add(Mesh.cylinder(0.05f, 0.1f, rgb(0xF2C5B6), segments = 14), at(0.3f, 1.01f, 0.22f))
        add(Mesh.cylinder(0.04f, 0.11f, rgb(0x4FA37A), segments = 12), at(-0.65f, 1.01f, -0.25f))
        for (k in 0 until 3) add(rod(0.008f, 0.12f, Spines[k]), Transform3D().translate(-0.66f + k * 0.012f, 1.06f, -0.25f).rotateZ(-8f + k * 8f))
        add(Mesh.lathe(listOf(Point(0f, 0f), Point(0.06f, 0f), Point(0.07f, 0.09f), Point(0f, 0.09f)), Trim, segments = 12), at(-0.42f, 1.15f, -0.18f))
        add(Mesh.sphere(0.08f, Leaf.mix(rgb(0x8ACB7E), 0.4f), segments = 12, rings = 8), at(-0.42f, 1.3f, -0.18f))
    }
    val laptop = Mesh().apply {
        add(soft(0.5f, 0.03f, 0.35f, rgb(0x3A4264), radius = 0.015f))
        add(soft(0.5f, 0.34f, 0.03f, rgb(0x3A4264), radius = 0.015f), Transform3D().translate(0f, 0.02f, -0.17f).rotateX(-12f))
    }
    val screen = Mesh.plane(0.44f, 0.28f, rgb(0xA8D8F0)).let {
        Mesh().add(it, Transform3D().translate(0f, 0.02f, -0.15f).rotateX(-12f).translate(0f, 0.18f, 0f).rotateX(90f))
    }
    val armchair = Mesh().apply {
        val cloth = rgb(0x2F9C95)
        add(soft(0.84f, 0.46f, 0.84f, cloth, radius = 0.14f, segments = 2), at(0f, 0.08f, 0f))
        add(soft(0.84f, 0.7f, 0.22f, cloth, radius = 0.1f, segments = 2), at(0f, 0.44f, -0.31f))
        for (x in listOf(-0.38f, 0.38f)) add(soft(0.18f, 0.3f, 0.84f, cloth.mix(Deep, 0.08f), radius = 0.08f, segments = 2), at(x, 0.42f, 0f))
        // A cushion in mustard and short wooden legs.
        add(soft(0.42f, 0.36f, 0.12f, rgb(0xF0B440), radius = 0.1f, segments = 2), Transform3D().translate(0.16f, 0.6f, -0.2f).rotateY(-10f))
        for (x in listOf(-0.36f, 0.36f)) for (z in listOf(-0.36f, 0.36f)) add(rod(0.025f, 0.12f, Wood), at(x, 0f, z))
    }
    val sideTable = Mesh().apply {
        add(Mesh.cylinder(0.24f, 0.04f, Floorboards.mix(Color.White, 0.2f), segments = 24), at(0f, 0.6f, 0f))
        add(rod(0.03f, 0.6f, Wood))
        add(Mesh.cylinder(0.045f, 0.1f, Trim, segments = 12), at(0.06f, 0.64f, 0.05f))
        add(soft(0.2f, 0.05f, 0.15f, rgb(0x8A62C9), radius = 0.012f, segments = 1), Transform3D().translate(-0.06f, 0.64f, -0.04f).rotateY(20f))
    }
    val book = soft(0.22f, 0.3f, 0.03f, rgb(0xD0645A), radius = 0.012f, segments = 1).let { Mesh().add(it, Transform3D().translate(-0.11f, 0f, 0f)) }
    val page = Mesh.box(0.21f, 0.28f, 0.01f, Color.White).let { Mesh().add(it, Transform3D().translate(0.105f, 0.01f, 0.02f)) }
    val cat = Mesh().apply {
        val fur = rgb(0xE3A971)
        add(Mesh.sphere(0.2f, fur, segments = 16, rings = 10), Transform3D().translate(0f, 0.14f, 0f).scale(1.3f, 0.7f, 1f))
        add(Mesh.sphere(0.11f, fur, segments = 14, rings = 9), Transform3D().translate(0.25f, 0.2f, 0.05f))
        for (z in listOf(-0.05f, 0.05f)) add(Mesh.cone(0.04f, 0.07f, fur, segments = 8), Transform3D().translate(0.27f, 0.28f, 0.05f + z))
    }

    // The person: a coat, trousers, skin and hair; limbs are capsules hanging from their joints.
    val torso = Mesh().apply {
        add(soft(0.44f, 0.62f, 0.26f, Coat, radius = 0.11f, segments = 2))
        add(Mesh.cylinder(0.05f, 0.1f, Skin, segments = 10), Transform3D().translate(0f, 0.6f, 0f))
        // A scarf in mustard, the coat's buttons and a belt.
        add(soft(0.34f, 0.09f, 0.28f, rgb(0xF0B440), radius = 0.045f, segments = 2), at(0f, 0.53f, 0f))
        add(soft(0.08f, 0.28f, 0.1f, rgb(0xF0B440), segments = 1), at(0.08f, 0.28f, 0.11f))
        add(soft(0.45f, 0.05f, 0.27f, Coat.mix(Deep, 0.35f), radius = 0.025f, segments = 1), at(0f, 0.2f, 0f))
        for (k in 0 until 2) add(Mesh.sphere(0.018f, Trim, segments = 8, rings = 5), at(-0.06f, 0.12f + k * 0.2f, 0.13f))
    }
    val thigh = capsule(0.078f, LEG + 0.06f, Trousers).let { Mesh().add(it, Transform3D().translate(0f, -0.03f, 0f)) }
    val shin = Mesh().apply {
        add(capsule(0.066f, LEG + 0.05f, Trousers), at(0f, -0.03f, 0f))
        // White trainers with a coral sole.
        add(soft(0.13f, 0.05f, 0.24f, rgb(0xE07B65), radius = 0.02f, segments = 1), at(0f, -0.05f, 0.05f))
        add(soft(0.12f, 0.08f, 0.22f, Trim, radius = 0.04f, segments = 2), at(0f, -0.02f, 0.05f))
    }
    val upperArm = capsule(0.058f, ARM + 0.05f, Coat).let { Mesh().add(it, Transform3D().translate(0f, -0.02f, 0f)) }
    val forearm = Mesh().apply {
        add(capsule(0.052f, ARM, Coat), Transform3D().translate(0f, 0.04f, 0f))
        add(Mesh.sphere(0.052f, Skin, segments = 10, rings = 6), Transform3D().translate(0f, 0.02f, 0f))
    }
    val head = Mesh.sphere(0.14f, Skin, segments = 18, rings = 12)
    val hair = Mesh.sphere(0.15f, Hair, segments = 14, rings = 9).let {
        // A cap over the back and the top, the face left free, and a bun at the back.
        Mesh().add(it, Transform3D().scale(1f, 1f, 0.85f))
            .add(Mesh.sphere(0.075f, Hair, segments = 12, rings = 8), at(0f, 0.1f, -0.12f))
    }

    // What throws the person's shadow: the same shapes with a fraction of the corners. Each edge
    // of a shadow's outline is given a soft rim, so on the ground the fine ones cost more than
    // the person, and a soft shadow shows nothing of a button or a cuff.
    val torsoShadow = Mesh.lathe(
        listOf(Point(0f, 0f), Point(0.19f, 0.02f), Point(0.22f, 0.12f), Point(0.22f, 0.5f), Point(0.19f, 0.6f), Point(0.05f, 0.62f), Point(0.05f, 0.72f), Point(0f, 0.72f)),
        Coat, segments = 8,
    ).let { Mesh().add(it, Transform3D().scale(1f, 1f, 0.6f)) }
    val thighShadow = pill(0.078f, -0.03f, LEG + 0.03f)
    val shinShadow = pill(0.066f, -0.03f, LEG + 0.02f).add(Mesh.box(0.13f, 0.11f, 0.23f, Trim), at(0f, -0.05f, 0.05f))
    val upperArmShadow = pill(0.058f, -0.02f, ARM + 0.03f)
    val forearmShadow = pill(0.052f, -0.03f, ARM + 0.04f)
    val headShadow = Mesh.sphere(0.14f, Skin, segments = 10, rings = 6)

    /** A limb in a few corners, from [bottom] to [top], for its shadow. */
    private fun pill(radius: Float, bottom: Float, top: Float) = Mesh.lathe(
        listOf(
            Point(0f, bottom), Point(radius * 0.7f, bottom + radius * 0.3f), Point(radius, bottom + radius),
            Point(radius, top - radius), Point(radius * 0.7f, top - radius * 0.3f), Point(0f, top),
        ),
        Trousers, segments = 6,
    )

    // The train, the track and the town.
    val track = Mesh().apply {
        add(Mesh.box(120f, 0.06f, 2.6f, rgb(0x8A8580)))
        for (z in listOf(-0.72f, 0.72f)) add(Mesh.box(120f, 0.1f, 0.08f, rgb(0x4A4F66)), Transform3D().translate(0f, 0.06f, z))
    }
    val carriage = Mesh().apply {
        add(soft(CARRIAGE, 1.6f, 2f, rgb(0xF4F6FA), radius = 0.42f, segments = 4), Transform3D().translate(0f, 0.42f, 0f))
        // The stripe along it, a hair outside the body, as a decal would sort badly.
        add(soft(CARRIAGE - 0.5f, 0.18f, 2.04f, rgb(0xE07F67), radius = 0.09f, segments = 2), Transform3D().translate(0f, 0.66f, 0f))
        // A grey roof with a pantograph and a lamp at each end.
        add(soft(CARRIAGE - 0.9f, 0.14f, 1.5f, rgb(0xB9C1D3), radius = 0.07f, segments = 2), at(0f, 1.98f, 0f))
        add(rod(0.025f, 0.5f, Dark), Transform3D().translate(-1.2f, 2.08f, 0f).rotateZ(35f))
        add(rod(0.025f, 0.5f, Dark), Transform3D().translate(-1.48f, 2.48f, 0f).rotateZ(-35f))
        for (x in listOf(-CARRIAGE / 2f + 0.25f, CARRIAGE / 2f - 0.25f)) add(Mesh.sphere(0.08f, Lamp, segments = 10, rings = 6), at(x, 0.75f, 0.85f))
        // Wheels on the side that shows, under the body.
        for (k in 0 until 4) {
            val wheel = Mesh.cylinder(0.2f, 0.12f, Dark, segments = 16)
            add(wheel, Transform3D().translate(-CARRIAGE / 2f + 0.9f + k * 1.73f, 0.22f, 0.92f).rotateX(90f))
        }
    }
    // The windows, with the doors where two of them would be: drawn over the body, which they
    // lie on.
    private fun windows(color: Color) = Mesh().apply {
        for (k in 0 until 2) {
            add(soft(0.62f, 1.05f, 0.03f, rgb(0xDDE3EE), radius = 0.08f, segments = 1), at(-CARRIAGE / 2f + 2.18f + k * 3.99f, 0.5f, 1.0f))
            add(soft(0.03f, 0.9f, 0.01f, rgb(0x9AA6BF), radius = 0.01f, segments = 1), at(-CARRIAGE / 2f + 2.18f + k * 3.99f, 0.56f, 1.02f))
        }
        for (k in 0 until 5) {
            if (k == 1 || k == 4) continue // a door there
            add(soft(1f, 0.56f, 0.02f, color, radius = 0.1f, segments = 2), Transform3D().translate(-CARRIAGE / 2f + 0.85f + k * 1.33f, 1.07f, 1.0f))
        }
    }
    val trainWindows = windows(rgb(0x6E95C9))
    val trainWindowsLit = windows(Lamp)

    private val Facades = listOf(rgb(0xF2C9A8), rgb(0xB4CDEB), rgb(0xF3E2AE), rgb(0xCDBDE8), rgb(0xB9E0CB), rgb(0xEFB9B4))

    // Where the windows of building [i] are: two columns, a row every 0.8 above the door.
    private fun townWindowRows(i: Int) = ((TOWN_LOW + hash(i, 21) * TOWN_RISE - 1.3f) / 0.8f).toInt().coerceAtLeast(1)

    val buildings: List<Mesh> = List(TOWN) { i ->
        val width = 1.6f + hash(i, 20) * 1.4f
        val height = TOWN_LOW + hash(i, 21) * TOWN_RISE
        val facade = Facades[i % Facades.size]
        Mesh().apply {
            add(soft(width, height, 1.8f, facade, radius = 0.16f, segments = 2))
            // A cornice on top, a door with a step and glass in every window.
            add(soft(width + 0.16f, 0.16f, 1.96f, facade.mix(Deep, 0.18f), radius = 0.06f, segments = 1), at(0f, height - 0.04f, 0f))
        }
    }
    val townGlass: List<Mesh> = List(TOWN) { i ->
        val width = 1.6f + hash(i, 20) * 1.4f
        val facade = Facades[i % Facades.size]
        Mesh().apply {
            add(soft(0.42f, 0.78f, 0.03f, facade.mix(Wood, 0.6f), radius = 0.05f, segments = 1), at(width / 2f - 0.5f, 0f, 0.9f))
            for (row in 0 until townWindowRows(i)) for (column in 0 until 2) {
                add(soft(0.3f, 0.38f, 0.02f, rgb(0x7E9CC8).mix(facade, 0.25f), radius = 0.04f, segments = 1), at(-0.45f + column * 0.6f, 1.1f + row * 0.8f, 0.9f))
                add(soft(0.36f, 0.04f, 0.06f, Trim, radius = 0.015f, segments = 1), at(-0.45f + column * 0.6f, 1.08f + row * 0.8f, 0.92f))
            }
        }
    }
    val townWindows: List<Mesh> = List(TOWN) { i ->
        Mesh().apply {
            for (row in 0 until townWindowRows(i)) for (column in 0 until 2) {
                if (hash(i * 16 + row * 2 + column, 22) > 0.45f) {
                    add(soft(0.3f, 0.38f, 0.02f, Lamp.withAlpha(0.9f), radius = 0.04f, segments = 1), at(-0.45f + column * 0.6f, 1.1f + row * 0.8f, 0.92f))
                }
            }
        }
    }

    // The park: trees as clusters of round crowns in several greens, firs, benches and beds.
    val tree = Mesh().apply {
        add(Mesh.lathe(listOf(Point(0f, 0f), Point(0.16f, 0f), Point(0.1f, 1.5f), Point(0f, 1.5f)), Wood, segments = 12))
        val leaves = rgb(0x56A274)
        add(Mesh.sphere(0.8f, leaves, segments = 14, rings = 9), at(0f, 2.05f, 0f))
        add(Mesh.sphere(0.55f, leaves.mix(rgb(0xA6D27E), 0.35f), segments = 12, rings = 8), at(0.45f, 2.45f, 0.25f))
        add(Mesh.sphere(0.5f, leaves.mix(Deep, 0.12f), segments = 12, rings = 8), at(-0.5f, 1.8f, -0.1f))
        add(Mesh.sphere(0.45f, leaves.mix(rgb(0x8ACB7E), 0.25f), segments = 12, rings = 8), at(-0.15f, 2.6f, 0.35f))
        add(Mesh.sphere(0.4f, leaves.mix(Deep, 0.05f), segments = 10, rings = 7), at(0.55f, 1.75f, -0.2f))
    }
    val fir = Mesh().apply {
        add(Mesh.cylinder(0.1f, 0.6f, Wood, segments = 10))
        val needles = rgb(0x2F7D5F)
        for (k in 0 until 4) {
            add(Mesh.cone(0.85f - k * 0.17f, 1.0f, needles.mix(rgb(0x6FB08A), k * 0.08f), segments = 12), at(0f, 0.45f + k * 0.55f, 0f))
        }
    }
    val bench = Mesh().apply {
        val slat = rgb(0xC98A55)
        for (k in 0 until 3) add(soft(1.5f, 0.05f, 0.12f, slat, radius = 0.02f, segments = 1), at(0f, 0.45f, -0.16f + k * 0.15f))
        for (k in 0 until 2) add(soft(1.5f, 0.12f, 0.05f, slat, radius = 0.02f, segments = 1), Transform3D().translate(0f, 0.62f + k * 0.17f, -0.25f).rotateX(-12f))
        for (x in listOf(-0.62f, 0.62f)) {
            add(soft(0.06f, 0.46f, 0.44f, Dark, radius = 0.02f, segments = 1), at(x, 0f, -0.02f))
            add(soft(0.06f, 0.5f, 0.06f, Dark, radius = 0.02f, segments = 1), at(x, 0.45f, -0.25f))
        }
    }
    val flowerBed = Mesh().apply {
        add(Mesh.cylinder(0.9f, 0.08f, rgb(0x8A6A54), segments = 28), Transform3D().scale(1.3f, 1f, 0.6f))
        for (k in 0 until 18) {
            val a = hash(k, 99) * 2f * PI.toFloat()
            val r = kotlin.math.sqrt(hash(k, 100)) * 0.8f
            val x = kotlin.math.cos(a) * r * 1.3f
            val z = sin(a) * r * 0.6f
            add(Mesh.sphere(0.15f, Leaf.mix(rgb(0x8ACB7E), hash(k, 101) * 0.5f), segments = 7, rings = 4), at(x, 0.12f, z))
            add(Mesh.sphere(0.07f, Bloom[k % Bloom.size], segments = 6, rings = 4), at(x + 0.03f, 0.27f, z + 0.03f))
        }
    }
    val path = Mesh.box(120f, 0.01f, 1.0f, rgb(0xE0CFAE)).let { Mesh().add(it, at(0f, 0f, 0.9f)) }
    val lampPost = Mesh().apply {
        add(Mesh.cylinder(0.06f, 2.9f, Dark, segments = 12))
        add(Mesh.cone(0.2f, 0.18f, Dark, segments = 14), Transform3D().translate(0f, 3.12f, 0f).rotateX(180f))
    }
    val lampGlobe = Mesh.sphere(0.14f, Lamp, segments = 14, rings = 9).let { Mesh().add(it, Transform3D().translate(0f, 3.0f, 0f)) }
}
