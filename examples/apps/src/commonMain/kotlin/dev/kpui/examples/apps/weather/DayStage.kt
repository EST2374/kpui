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

    // The room's window shows the sky of the hour: four corners recoloured each frame.
    private val window = Mesh()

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
        val pixels = min(230f, w - 60f) / HOUSE_W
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
        val ambient = rgb(0x9CA5BA).mix(rgb(0x2B3252), night).mix(sky.horizon, 0.2f)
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
        window.clear()
        val top = sky.top.argb
        val low = sky.horizon.argb
        val a = window.vertex(-0.65f, 0.55f, 0f, 0f, 0f, 1f, Color(low))
        val b = window.vertex(0.65f, 0.55f, 0f, 0f, 0f, 1f, Color(low))
        val c = window.vertex(0.65f, 1.65f, 0f, 0f, 0f, 1f, Color(top))
        val d = window.vertex(-0.65f, 1.65f, 0f, 0f, 0f, 1f, Color(top))
        window.triangle(a, b, c).triangle(a, c, d)
        mesh(window, place.reset().translate(1.9f, 0.6f, -1.53f), lit = false, layer = 2)
        if (lamp && activity != Activity.Sleep) {
            mesh(Models.lamp, place.reset().translate(-1.4f, 0f, 0.3f))
            mesh(Models.lampShade, place, lit = false)
            lampAt = project(Point3D(-1.4f, 2.35f, 0.3f))
        }
        val floor = Models.FLOOR
        when (activity) {
            Activity.Sleep -> {
                mesh(Models.bed, place.reset().translate(-1.2f, floor, -0.7f))
                mesh(Models.blanket, place)
                root.reset().translate(-2.25f, floor + 0.72f, -0.7f)
                mesh(Models.head, root)
                mesh(Models.hair, joint.set(root).translate(-0.05f, 0.02f, 0f))
                headAt = project(Point3D(-2.25f, floor + 0.9f, -0.7f))
            }
            Activity.WakeUp -> {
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
                mesh(Models.laptop, place.reset().translate(0.65f, floor + 0.98f, -0.5f).rotateY(-90f))
                mesh(Models.screen, place, lit = false, layer = 1)
                mesh(Models.plant, place.reset().translate(2.6f, floor, -1.1f))
                screenAt = project(Point3D(0.85f, floor + 1.2f, -0.5f))
                val tap = abs(sin(phase * 9f)) * 12f
                root.reset().translate(-0.6f, floor + 0.5f, -0.5f).rotateY(90f)
                sitting(forearm = 85f + tap)
            }
            else -> {
                mesh(Models.armchair, place.reset().translate(-0.6f, floor, -0.4f).rotateY(90f))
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
        mesh(Models.torso, joint.set(root).translate(0f, hip, 0f), castsShadow = shadow)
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
        mesh(Models.thigh, part.set(joint).translate(0f, -Models.LEG, 0f), castsShadow = shadow)
        // The knee bends backwards, more as the leg swings back.
        val knee = bend + max(0f, -forward) * 0.8f
        mesh(Models.shin, part.set(joint).translate(0f, -Models.LEG, 0f).rotateX(knee).translate(0f, -Models.LEG, 0f), castsShadow = shadow)
    }

    private fun Scene3DScope.arm(x: Float, shoulder: Float, forward: Float, out: Float, elbow: Float, shadow: Boolean) {
        joint.set(root).translate(x, shoulder, 0f).rotateZ(if (x < 0f) -out else out).rotateX(-forward)
        mesh(Models.upperArm, part.set(joint).translate(0f, -Models.ARM, 0f), castsShadow = shadow)
        mesh(Models.forearm, part.set(joint).translate(0f, -Models.ARM, 0f).rotateX(-elbow).translate(0f, -Models.ARM, 0f), castsShadow = shadow)
    }

    private fun Scene3DScope.headOn(neck: Float, shadow: Boolean) {
        joint.set(root).translate(0f, neck + 0.2f, 0f)
        mesh(Models.head, joint, castsShadow = shadow)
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
            mesh(Models.buildings[i], place.reset().translate(x, 0f, -11f - (i % 3) * 1.6f), castsShadow = true)
            if (lit) mesh(Models.townWindows[i], place, lit = false, layer = 1)
        }
        mesh(Models.track, layer = -1)
        val length = Models.CARRIAGE
        val span = 2f * reach + length + 4f
        val run = (phase * 3.2f) % span
        val x = if (forward) -reach - length / 2f - 2f + run else reach + length / 2f + 2f - run
        // In front of the town and its windows, whatever the sort would make of them.
        mesh(Models.carriage, place.reset().translate(x, 0f, 0f), castsShadow = true, layer = 2)
        mesh(if (lit) Models.trainWindowsLit else Models.trainWindows, place, lit = !lit, layer = 3)
        // The person at the second window, others as shadows.
        mesh(Models.head, root.reset().translate(x - length / 2f + 2.18f, 1.32f, 1.02f).scale(1f, 1f, 0.35f), layer = 4)
        mesh(Models.hair, root.translate(-0.06f, 0.04f, -0.02f), layer = 4)
    }

    private fun Scene3DScope.park(phase: Float, lamp: Boolean, reach: Float) {
        for (i in 0 until 4) {
            val x = -reach * 0.8f + i * reach * 0.55f
            mesh(Models.tree, place.reset().translate(x, 0f, -2.2f - (i % 2) * 1.2f).rotateY(i * 47f), castsShadow = true)
        }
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

    private val Wall = rgb(0xF3E9E2)
    private val OfficeWall = rgb(0xDCE3F1)
    private val Grass = rgb(0x6FB08A)
    private val Dark = rgb(0x343A52)
    private val Floorboards = rgb(0xD9A77F)

    /** A box with softly rounded edges, standing on y = 0. */
    private fun soft(width: Float, height: Float, depth: Float, color: Color, radius: Float = 0.06f, segments: Int = 2) =
        Mesh.roundedBox(width, height, depth, radius, color, segments)

    /** A capsule [length] long and [radius] thick, standing on y = 0: a limb, a leg of a table. */
    private fun capsule(radius: Float, length: Float, color: Color) =
        Mesh.roundedBox(2 * radius, length, 2 * radius, radius, color, segments = 3)

    val lawn = Mesh.plane(90f, 34f, Grass, segments = 18).also { lawn ->
        // Moved back so that the house stands in its front part; the camera is far in front.
        val moved = Mesh().add(lawn, Transform3D().translate(0f, 0f, -8f))
        lawn.clear().add(moved)
    }

    private fun shell(wall: Color, roof: Color) = Mesh().apply {
        add(soft(6.9f, FLOOR, 3.5f, Floorboards, radius = 0.08f))
        add(soft(6.8f, 2.8f, 0.16f, wall), Transform3D().translate(0f, FLOOR, -1.62f))
        add(soft(0.16f, 2.8f, 3.4f, wall), Transform3D().translate(-3.32f, FLOOR, 0f))
        add(soft(0.16f, 2.8f, 3.4f, wall), Transform3D().translate(3.32f, FLOOR, 0f))
        // The gable behind, in the wall's colour, and the roof as two thick rounded slabs.
        val gable = Path().moveTo(-3.4f, 0f).lineTo(3.4f, 0f).lineTo(0f, -1.34f).close()
        add(Mesh.extrude(gable, 0.16f, wall), Transform3D().translate(0f, FLOOR + 2.8f, -1.62f))
        val slope = atan(1.5f / 3.8f) * 180f / PI.toFloat()
        val run = 4.15f
        for (side in listOf(-1f, 1f)) {
            add(
                soft(run, 0.2f, 4f, roof, radius = 0.09f),
                Transform3D().translate(side * 1.9f, FLOOR + 2.8f + 0.68f, 0f).rotateZ(-side * slope).translate(0f, -0.1f, 0f),
            )
        }
    }

    val room = shell(Wall, rgb(0xE07F67))
    val office = shell(OfficeWall, rgb(0x6F86C8))

    val windowFrame = soft(1.5f, 1.3f, 0.06f, Color.White, radius = 0.05f).let {
        Mesh().add(it, Transform3D().translate(1.9f, 1.05f, -1.58f))
    }

    val lamp = Mesh().apply {
        add(Mesh.cylinder(0.015f, 0.55f, Dark, segments = 6), Transform3D().translate(0f, 2.45f, 0f))
    }
    val lampShade = Mesh.lathe(
        listOf(Point(0f, 0f), Point(0.24f, 0f), Point(0.2f, 0.08f), Point(0.08f, 0.2f), Point(0f, 0.21f)),
        Lamp, segments = 18,
    ).let { Mesh().add(it, Transform3D().translate(0f, 2.3f, 0f)) }

    val bed = Mesh().apply {
        add(soft(2.4f, 0.45f, 1.2f, Floorboards.mix(Wood, 0.5f), radius = 0.1f))
        add(soft(0.14f, 0.85f, 1.2f, Floorboards.mix(Wood, 0.5f), radius = 0.07f), Transform3D().translate(-1.2f, 0f, 0f))
        add(soft(0.5f, 0.16f, 0.8f, Color.White, radius = 0.08f, segments = 3), Transform3D().translate(-0.88f, 0.45f, 0f))
    }
    private val Blanket = rgb(0x7D8FE0)
    val blanket = soft(1.65f, 0.26f, 1.14f, Blanket, radius = 0.12f, segments = 3).let { Mesh().add(it, Transform3D().translate(0.3f, 0.42f, 0f)) }
    val blanketBack = soft(1.25f, 0.22f, 1.14f, Blanket, radius = 0.1f, segments = 3).let { Mesh().add(it, Transform3D().translate(0.5f, 0.42f, 0f)) }

    val table = Mesh().apply {
        add(soft(1.5f, 0.08f, 0.9f, Floorboards, radius = 0.04f), Transform3D().translate(0f, 0.94f, 0f))
        add(capsule(0.06f, 0.96f, Floorboards.mix(Wood, 0.4f)))
    }
    val chair = Mesh().apply {
        val wood = Floorboards.mix(Wood, 0.4f)
        add(soft(0.52f, 0.07f, 0.52f, wood, radius = 0.035f), Transform3D().translate(0f, 0.43f, 0f))
        add(soft(0.07f, 0.62f, 0.52f, wood, radius = 0.035f), Transform3D().translate(-0.25f, 0.5f, 0f))
        for (x in listOf(-0.2f, 0.2f)) for (z in listOf(-0.2f, 0.2f)) add(capsule(0.03f, 0.46f, wood), Transform3D().translate(x, 0f, z))
    }
    val breakfast = Mesh().apply {
        add(Mesh.cylinder(0.07f, 0.14f, Color.White, segments = 16), Transform3D().translate(0.15f, 1.02f, 0f))
        add(soft(0.3f, 0.06f, 0.2f, rgb(0xE8B872), radius = 0.03f), Transform3D().translate(0.45f, 1.02f, 0.1f))
    }
    val desk = Mesh().apply {
        val metal = rgb(0x8C99BA)
        add(soft(1.7f, 0.08f, 0.8f, metal, radius = 0.04f), Transform3D().translate(0f, 0.94f, 0f))
        add(soft(0.08f, 0.96f, 0.7f, metal, radius = 0.04f), Transform3D().translate(0.75f, 0f, 0f))
    }
    val laptop = Mesh().apply {
        add(soft(0.5f, 0.03f, 0.35f, rgb(0x3A4264), radius = 0.015f))
        add(soft(0.5f, 0.34f, 0.03f, rgb(0x3A4264), radius = 0.015f), Transform3D().translate(0f, 0.02f, -0.17f).rotateX(-12f))
    }
    val screen = Mesh.plane(0.44f, 0.28f, rgb(0xA8D8F0)).let {
        Mesh().add(it, Transform3D().translate(0f, 0.02f, -0.15f).rotateX(-12f).translate(0f, 0.18f, 0f).rotateX(90f))
    }
    val plant = Mesh().apply {
        add(Mesh.lathe(listOf(Point(0f, 0f), Point(0.14f, 0f), Point(0.19f, 0.35f), Point(0f, 0.35f)), rgb(0xE59A7E), segments = 16))
        add(Mesh.sphere(0.3f, rgb(0x5FA77F), segments = 16, rings = 10), Transform3D().translate(0f, 0.6f, 0f))
    }
    val armchair = Mesh().apply {
        val cloth = rgb(0x9B84C4)
        add(soft(0.84f, 0.5f, 0.84f, cloth, radius = 0.14f, segments = 3))
        add(soft(0.84f, 0.64f, 0.22f, cloth, radius = 0.1f, segments = 3), Transform3D().translate(0f, 0.46f, -0.31f))
        for (x in listOf(-0.38f, 0.38f)) add(soft(0.18f, 0.3f, 0.84f, cloth, radius = 0.08f, segments = 3), Transform3D().translate(x, 0.42f, 0f))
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
        add(soft(0.44f, 0.62f, 0.26f, Coat, radius = 0.11f, segments = 3))
        add(Mesh.cylinder(0.05f, 0.1f, Skin, segments = 10), Transform3D().translate(0f, 0.6f, 0f))
    }
    val thigh = capsule(0.078f, LEG + 0.06f, Trousers).let { Mesh().add(it, Transform3D().translate(0f, -0.03f, 0f)) }
    val shin = capsule(0.066f, LEG + 0.05f, Trousers).let { Mesh().add(it, Transform3D().translate(0f, -0.03f, 0f)) }
    val upperArm = capsule(0.058f, ARM + 0.05f, Coat).let { Mesh().add(it, Transform3D().translate(0f, -0.02f, 0f)) }
    val forearm = Mesh().apply {
        add(capsule(0.052f, ARM, Coat), Transform3D().translate(0f, 0.04f, 0f))
        add(Mesh.sphere(0.052f, Skin, segments = 10, rings = 6), Transform3D().translate(0f, 0.02f, 0f))
    }
    val head = Mesh.sphere(0.14f, Skin, segments = 18, rings = 12)
    val hair = Mesh.sphere(0.15f, Hair, segments = 18, rings = 12).let {
        // A cap over the back and the top, the face left free.
        Mesh().add(it, Transform3D().scale(1f, 1f, 0.85f))
    }

    // The train, the track and the town.
    val track = Mesh().apply {
        add(Mesh.box(120f, 0.06f, 2.6f, rgb(0x8A8580)))
        for (z in listOf(-0.72f, 0.72f)) add(Mesh.box(120f, 0.1f, 0.08f, rgb(0x4A4F66)), Transform3D().translate(0f, 0.06f, z))
    }
    val carriage = Mesh().apply {
        add(soft(CARRIAGE, 1.6f, 2f, rgb(0xF4F6FA), radius = 0.42f, segments = 4), Transform3D().translate(0f, 0.42f, 0f))
        // The stripe along it, a hair outside the body, as a decal would sort badly.
        add(soft(CARRIAGE - 0.5f, 0.18f, 2.04f, rgb(0xE07F67), radius = 0.09f, segments = 2), Transform3D().translate(0f, 0.66f, 0f))
        // Wheels on the side that shows, under the body.
        for (k in 0 until 4) {
            val wheel = Mesh.cylinder(0.2f, 0.12f, Dark, segments = 16)
            add(wheel, Transform3D().translate(-CARRIAGE / 2f + 0.9f + k * 1.73f, 0.22f, 0.92f).rotateX(90f))
        }
    }
    private fun windows(color: Color) = Mesh().apply {
        for (k in 0 until 5) {
            add(soft(1f, 0.56f, 0.02f, color, radius = 0.1f, segments = 2), Transform3D().translate(-CARRIAGE / 2f + 0.85f + k * 1.33f, 1.07f, 1.0f))
        }
    }
    val trainWindows = windows(rgb(0x5C7BB0))
    val trainWindowsLit = windows(Lamp)

    private val Facades = listOf(rgb(0xF2C9A8), rgb(0xB4CDEB), rgb(0xF3E2AE), rgb(0xCDBDE8), rgb(0xB9E0CB), rgb(0xEFB9B4))

    val buildings: List<Mesh> = List(TOWN) { i ->
        soft(1.6f + hash(i, 20) * 1.4f, TOWN_LOW + hash(i, 21) * TOWN_RISE, 1.8f, Facades[i % Facades.size], radius = 0.16f, segments = 2)
    }
    val townWindows: List<Mesh> = List(TOWN) { i ->
        val height = TOWN_LOW + hash(i, 21) * TOWN_RISE
        Mesh().apply {
            for (k in 0 until 4) {
                if (hash(i * 4 + k, 22) > 0.45f) {
                    add(
                        soft(0.28f, 0.34f, 0.02f, Lamp.withAlpha(0.85f), radius = 0.06f, segments = 1),
                        Transform3D().translate(-0.45f + (k % 2) * 0.7f, 0.63f + hash(i, 23 + k) * (height - 1.6f), 0.9f),
                    )
                }
            }
        }
    }

    // The park: trees as clusters of round crowns.
    val tree = Mesh().apply {
        add(Mesh.lathe(listOf(Point(0f, 0f), Point(0.16f, 0f), Point(0.1f, 1.5f), Point(0f, 1.5f)), Wood, segments = 12))
        val leaves = rgb(0x5DA07A)
        add(Mesh.sphere(0.8f, leaves, segments = 18, rings = 12), Transform3D().translate(0f, 2.05f, 0f))
        add(Mesh.sphere(0.55f, leaves.mix(Color.White, 0.08f), segments = 16, rings = 10), Transform3D().translate(0.45f, 2.45f, 0.25f))
        add(Mesh.sphere(0.5f, leaves.mix(Deep, 0.08f), segments = 16, rings = 10), Transform3D().translate(-0.5f, 1.8f, -0.1f))
    }
    val lampPost = Mesh().apply {
        add(Mesh.cylinder(0.06f, 2.9f, Dark, segments = 12))
        add(Mesh.cone(0.2f, 0.18f, Dark, segments = 14), Transform3D().translate(0f, 3.12f, 0f).rotateX(180f))
    }
    val lampGlobe = Mesh.sphere(0.14f, Lamp, segments = 14, rings = 9).let { Mesh().add(it, Transform3D().translate(0f, 3.0f, 0f)) }
}
