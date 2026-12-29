package dev.kpui.examples.apps.weather

import dev.kpui.*
import kotlin.math.PI
import kotlin.math.atan
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.tan

/**
 * The ground of the day's scene in 3D (W5, with K16 and K17): the room of the hour in a house cut
 * open like a doll's house, the office, the train on its way past a town, or the park, and one of
 * the [ScenePerson]s in it. The sun or the moon lights it from its place on its arc, lamps light
 * the rooms, the train and the park at night, the air between fades it towards the sky's horizon,
 * and what stands on the ground casts a soft shadow that follows the hour.
 *
 * What is seen was modelled in Blender ([WeatherModels]): the files hold the shapes, their
 * colours with the shade in every corner baked in, the bones and their movements. Only what the
 * hour changes is made here: the sky in the windows, the lamps, what moves past the train.
 *
 * The sky, its lights, the clouds, the hills and the weather in front stay 2D ([DayScene]);
 * this draws between the hills and the rain. One stage belongs to one scene and keeps the
 * transforms and the window it fills each frame, so that a frame allocates little.
 */
internal class DayStage {
    private val place = Transform3D()

    // The people and the cat as this scene has them, each in a pose of its own, made when first seen.
    private val poses = HashMap<Model3D, ModelPose>()

    // The windows show the sky of the hour: four corners, recoloured when the sky's colours
    // change and left alone otherwise, since a mesh that was touched is worked out anew.
    private val window = Pane(1.22f, 2.58f, 1.1f, 2.36f)
    private val officeWindow = Pane(-1.95f, 2.95f, 1.2f, 2.5f)

    // Where 2D lights and particles go on the canvas, found while the 3D is drawn.
    private val lampsAt = ArrayList<Point>()
    private var headAt: Point? = null
    private var potAt: Point? = null
    private var screenAt: Point? = null

    /**
     * Draws it into [scope], with the ground's front edge at [groundTop] on the canvas, for
     * [activity] of [person] at [minute] of a day from [sunrise] to [sunset], [phase] seconds into
     * the animation, under [sky]; [clear] when the sun or the moon
     * shows, [snow] when it lies on everything outside. It can be turned by [turn] degrees, up to
     * [MOST_TURN] to each side, and stand alone without its [lawn] and
     * the shadows on it, which are longer than the picture when the sun is low.
     */
    fun draw(
        scope: PaintScope,
        groundTop: Float,
        minute: Int,
        sunrise: Int,
        sunset: Int,
        activity: Activity,
        person: ScenePerson,
        phase: Float,
        sky: Sky,
        clear: Boolean,
        snow: Boolean,
        turn: Float = 0f,
        lawn: Boolean = true,
    ): Unit = with(scope) {
        val view = StageView(width, height, groundTop, turn.coerceIn(-MOST_TURN, MOST_TURN))
        val lamp = sky.lamps
        lampsAt.clear()
        headAt = null; potAt = null; screenAt = null
        scene3d(view.camera, dayLight(minute, sunrise, sunset, sky, clear, view.distance, lamp, activity, shadows = lawn)) {
            smoothEdges = true
            if (lawn) ground(if (snow) WeatherModels.snowyLawn else if (activity == Activity.Outing) WeatherModels.forestFloor else WeatherModels.lawn)
            val who = WeatherModels.of(person)
            when (activity) {
                Activity.ToWork -> train(person, phase, lamp, snow, view.reach, 1f)
                Activity.Home -> train(person, phase, lamp, snow, view.reach, -1f)
                Activity.Sport -> park(who, phase, lamp, snow, view.reach)
                Activity.Outing -> forest(person, phase, snow, view.reach)
                Activity.Work -> office(who, phase, sky, snow)
                else -> house(activity, who, phase, sky, snow)
            }
        }

        // Lights glow through the air, and the room's small things rise as 2D.
        for (at in lampsAt) glow(at.x, at.y, if (lampsAt.size > 1) 46f else 80f, Lamp, 0.7f)
        screenAt?.let { glow(it.x, it.y, 26f, rgb(0xBFE0FF), 0.6f) }
        headAt?.let { head ->
            for (k in 0 until 3) {
                val t = ((phase * 0.5f + k / 3f) % 1f)
                zed(head.x + 10f + t * 26f + k * 4f, head.y - 12f - t * 40f, 5f + t * 4f, Color.White.withAlpha(1f - t))
            }
        }
        potAt?.let { pot ->
            for (k in 0 until 2) {
                val t = (phase * 0.6f + k * 0.5f) % 1f
                quad(Rect(pot.x - 2f + sin(t * 6f + k) * 2.5f, pot.y - 3f - t * 15f, 4f, 4f), Color.White.withAlpha(0.5f * (1f - t)), radius = 2f)
            }
        }
    }

    // The pose of a model at a moment of one of its movements.
    private fun moving(model: Model3D, clip: String, seconds: Float): ModelPose =
        poses.getOrPut(model) { model.pose() }.animate(WeatherModels.clip(model, clip), seconds)

    // -----------------------------------------------------------------------------------------
    // The rooms
    //
    // From the back to the front, each layer over the one before, as from this camera nothing of
    // a later one is behind an earlier one: the shell, the sky in its window, frames and panels on
    // the walls, what hangs and lies there, the furniture, who is in the room, and the lamps.
    // -----------------------------------------------------------------------------------------

    private fun Scene3DScope.house(activity: Activity, who: PersonModels, phase: Float, sky: Sky, snow: Boolean) {
        val room = when (activity) {
            Activity.Sleep, Activity.WakeUp -> WeatherModels.bedroom
            Activity.Breakfast -> WeatherModels.kitchen
            else -> WeatherModels.living
        }
        castShadow(WeatherModels.houseShadow)
        model(WeatherModels.house.under(snow), layer = -1)
        model(room.paper, layer = -1)
        mesh(window.under(sky), lit = false, layer = 0)
        model(WeatherModels.houseWindow, layer = 1)
        model(room.frames, layer = 1)
        model(WeatherModels.houseSill, layer = 2)
        model(room.wall, layer = 2)
        model(room.things, layer = 3)
        model(WeatherModels.garden.under(snow), castsShadow = true, layer = 3)
        if (snow) model(WeatherModels.houseSnow, layer = 3)
        when (activity) {
            Activity.Sleep -> {
                model(moving(who.sleeper, "Sleep", phase), layer = 4)
                headAt = project(Point3D(-2f, 1.2f, -0.45f))
            }
            Activity.WakeUp -> {
                model(WeatherModels.quilt, layer = 4)
                model(moving(who.riser, "Stretch", phase), place.reset().translate(0.95f, FLOOR, 0.35f).rotateY(-12f), layer = 4)
            }
            Activity.Breakfast -> {
                model(moving(who.riser, "Eat", phase), place.reset().translate(-1.86f, FLOOR, 0.2f).rotateY(58f), layer = 3)
                potAt = project(Point3D(-0.95f, 1.2f, 0.45f))
            }
            else -> {
                model(moving(who.reader, "Read", phase), place.reset().translate(-0.85f, FLOOR, -0.45f).rotateY(38f), layer = 3)
                model(moving(WeatherModels.cat, "Breathe", phase), place.reset().translate(0.95f, FLOOR + 0.012f, 0.55f).rotateY(-18f), layer = 3)
            }
        }
        val lit = sky.lamps && activity != Activity.Sleep
        model(WeatherModels.houseLights, lit = !lit, layer = 5)
        if (lit) project(Point3D(-1.4f, 2.35f, 0.3f))?.let(lampsAt::add)
    }

    private fun Scene3DScope.office(who: PersonModels, phase: Float, sky: Sky, snow: Boolean) {
        val room = WeatherModels.office
        castShadow(WeatherModels.officeShadow)
        model(WeatherModels.officeShell.under(snow), layer = -1)
        mesh(officeWindow.under(sky), lit = false, layer = 0)
        model(room.frames, layer = 1)
        model(room.wall, layer = 2)
        model(room.things, layer = 3)
        model(WeatherModels.garden.under(snow), castsShadow = true, layer = 3)
        if (snow) model(WeatherModels.officeSnow, layer = 3)
        model(moving(who.worker, "Type", phase), place.reset().translate(-1.25f, FLOOR, 0.15f).rotateY(58f), layer = 3)
        model(WeatherModels.officeLights, lit = !sky.lamps, layer = 5)
        if (sky.lamps) for (x in OFFICE_LAMPS) project(Point3D(x, 2.35f, 0.3f))?.let(lampsAt::add)
        screenAt = project(Point3D(-0.76f, 1.05f, 0.45f))
    }

    // -----------------------------------------------------------------------------------------
    // The train and the park
    // -----------------------------------------------------------------------------------------

    /** The train stays in the middle and the town goes by, to the left on the way to work ([ahead] 1), to the right on the way home (-1). */
    private fun Scene3DScope.train(person: ScenePerson, phase: Float, lamp: Boolean, snow: Boolean, reach: Float, ahead: Float) {
        model(WeatherModels.ballast.under(snow), layer = -1)
        model(WeatherModels.rails, layer = 1)
        val gone = -ahead * (phase * TRAIN_SPEED) % TOWN_LENGTH
        val towns = ceil((reach * 1.5f + TOWN_LENGTH / 2f) / TOWN_LENGTH).toInt()
        for (k in -towns..towns) {
            place.reset().translate(gone + k * TOWN_LENGTH, 0f, 0f)
            model(WeatherModels.town.under(snow), place, layer = 0)
            model(WeatherModels.townFronts.under(snow), place, layer = 1)
            if (lamp) model(WeatherModels.townGlass, place, layer = 2)
            model(if (lamp) WeatherModels.townLit else WeatherModels.townGlass, place, lit = !lamp, layer = if (lamp) 3 else 2)
            model(WeatherModels.line.under(snow), place, layer = 4)
            model(WeatherModels.sleepers.under(snow), place, layer = 0)
            model(WeatherModels.verge.under(snow), place, layer = 8)
        }
        // The carriage in its layers, its far side first, and as many before and after it as are in sight.
        val carriages = ceil((reach - CARRIAGE / 2f) / CARRIAGE).toInt().coerceAtLeast(0)
        for (k in -carriages..carriages) {
            place.reset().translate(k * CARRIAGE, 0f, 0f)
            model(WeatherModels.carriageInside, place, layer = 5)
            model(WeatherModels.carriageLamps, place, lit = !lamp, layer = 6)
            model(WeatherModels.carriage.under(snow), place, castsShadow = true, layer = 7)
        }
        model(moving(WeatherModels.of(person).worker, "Ride", phase), place.reset().translate(-0.42f, DECK, -0.05f).rotateY(82f), layer = 6)
        // Two of the others ride along, at the next windows, and sit still.
        for (k in 1..2) {
            val side = if (k == 1) 1f else -1f
            val other = WeatherModels.of(ScenePerson.entries[(person.ordinal + k) % ScenePerson.entries.size]).worker
            val pose = poses.getOrPut(other) { other.pose().animate(WeatherModels.clip(other, "Ride"), 3f * k) }
            model(pose, place.reset().translate(side * 3.42f, DECK, -0.05f).rotateY(-side * 82f), layer = 6)
        }
    }

    private fun Scene3DScope.park(who: PersonModels, phase: Float, lamp: Boolean, snow: Boolean, reach: Float) {
        // The path lies under everything else, the flower beds in front lie over it; only what is
        // tall throws a shadow.
        model(WeatherModels.parkPath.under(snow), layer = -1)
        model(WeatherModels.parkFront.under(snow), layer = 1)
        model(WeatherModels.park.under(snow), castsShadow = true)
        model(WeatherModels.parkLamp, lit = !lamp)
        if (lamp) project(Point3D(0f, 2.95f, -0.4f))?.let(lampsAt::add)
        val span = 2f * reach + 2f
        val x = (phase * RUN_SPEED + RUN_AHEAD) % span - reach - 1f
        model(moving(who.runner, "Run", phase * STRIDE), place.reset().translate(x, 0f, 0.9f).rotateY(90f), castsShadow = true)
    }

    /** The walk through the forest at the weekend, with one of the others a few steps behind. */
    private fun Scene3DScope.forest(person: ScenePerson, phase: Float, snow: Boolean, reach: Float) {
        model(WeatherModels.forestWay.under(snow), layer = -1)
        model(WeatherModels.forestFront.under(snow), layer = 1)
        model(WeatherModels.forest.under(snow), castsShadow = true)
        val span = 2f * reach + 4f
        val x = (phase * WALK_SPEED + WALK_AHEAD) % span - reach - 2f
        model(moving(WeatherModels.of(person).runner, "Walk", phase), place.reset().translate(x, 0f, WAY + 0.12f).rotateY(90f), castsShadow = true)
        // The friend walks with them on the far side, a step behind and out of step.
        val friend = WeatherModels.of(ScenePerson.entries[(person.ordinal + 1) % ScenePerson.entries.size]).runner
        val pose = poses.getOrPut(friend) { friend.pose() }.animate(WeatherModels.clip(friend, "Walk"), phase + 0.45f)
        model(pose, place.reset().translate(x - 0.7f, 0f, WAY - 0.3f).rotateY(90f), castsShadow = true)
    }

    companion object {
        /** How far the scene can be turned: the houses are open in front, and the layers they are drawn in hold no further. */
        const val MOST_TURN = 30f

        /** Where the houses' floors lie, and the train's. */
        private const val FLOOR = 0.2f
        private const val DECK = 0.8f

        private const val TRAIN_SPEED = 4.5f

        /** After so much way the town comes again, and after so much the next carriage. */
        private const val TOWN_LENGTH = 18f
        private const val CARRIAGE = 8.36f

        /** How much faster than drawn they run, so that their feet keep to the ground. */
        private const val STRIDE = 0.92f
        private const val RUN_SPEED = 2.4f

        // So that a picture that stands still, four seconds in, has the runner in its middle.
        private const val RUN_AHEAD = 9.6f

        /** How fast they walk, so that their feet keep to the ground, and where the forest's way runs. */
        private const val WALK_SPEED = 1.15f
        private const val WAY = 0.85f

        // So that a picture that stands still, four seconds in, has the walkers in its middle.
        private const val WALK_AHEAD = 3.15f

        private val OFFICE_LAMPS = floatArrayOf(-1.4f, 0.35f, 2.1f)
    }
}

/** A window's glass in the back wall, from [left] to [right] and [low] to [high]: the sky behind it. */
private class Pane(private val left: Float, private val right: Float, private val low: Float, private val high: Float) {
    private val glass = Mesh()
    private var zenith = 0
    private var horizon = 0

    /** The glass with the colours of [sky]. */
    fun under(sky: Sky): Mesh {
        if (glass.triangleCount == 0 || sky.top.argb != zenith || sky.horizon.argb != horizon) {
            zenith = sky.top.argb
            horizon = sky.horizon.argb
            glass.clear()
            val a = glass.vertex(left, low, Z, 0f, 0f, 1f, Color(horizon))
            val b = glass.vertex(right, low, Z, 0f, 0f, 1f, Color(horizon))
            val c = glass.vertex(right, high, Z, 0f, 0f, 1f, Color(zenith))
            val d = glass.vertex(left, high, Z, 0f, 0f, 1f, Color(zenith))
            glass.triangle(a, b, c).triangle(a, c, d)
        }
        return glass
    }

    private companion object {
        const val Z = -1.536f
    }
}

/** Whether it is dark enough for the lamps in the room and in the park. */
internal val Sky.lamps: Boolean get() = night > 0.4f

/**
 * How a canvas of [width] by [height] looks at the scene, whoever draws it: the house, eaves and
 * all, about 310 px wide where it stands on [groundTop], seen from a little above the ground,
 * looking up enough that the ground lies low. Turned by [turn] degrees, the camera goes around the
 * house the other way.
 */
internal class StageView(width: Float, height: Float, groundTop: Float, turn: Float = 0f) {
    private val half = tan(FOV / 2f * PI.toFloat() / 180f)

    /** Pixels of the canvas to one unit of the scene, where the house stands. */
    val unit = min(310f, width - 60f) / HOUSE_W

    /** How far away the camera is. */
    val distance = (height / 2f) / (unit * half)

    /** Half the width the camera sees where the house stands: what a train or a runner crosses. */
    val reach = distance * half * width / height

    val camera: Camera = run {
        val pitch = atan((groundTop - height / 2f) / (height / 2f) * half) - atan(EYE / distance)
        val around = -turn * PI.toFloat() / 180f
        Camera(
            Point3D(distance * sin(around), EYE, distance * cos(around)),
            target = Point3D(0f, EYE + distance * tan(pitch), 0f),
            fieldOfView = FOV,
            near = 0.5f,
            far = distance * 5f,
        )
    }

    private companion object {
        const val FOV = 40f
        const val HOUSE_W = 7.6f
        const val EYE = 1.4f
    }
}

/**
 * The light of the hour: the sun on its arc by day, warm when low and gone at the horizon,
 * the moon by night, dimmer behind clouds; ambient light from the sky; a lamp in the room
 * or the park at night; fog in the colour of the far hills.
 */
internal fun dayLight(
    minute: Int,
    sunrise: Int,
    sunset: Int,
    sky: Sky,
    clear: Boolean,
    distance: Float,
    lamp: Boolean,
    activity: Activity,
    shadows: Boolean = true,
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
        direction = Point3D(-cos(PI.toFloat() * f) * 0.9f, height + 0.08f, 0.55f)
        strength = min(1f, height * 4f) * veil
        color = rgb(0xFFF2DC).mix(rgb(0xFF9F5E), (1f - min(1f, height * 2.5f))) * strength
    } else {
        val f = Math.floorMod(minute - sunset, 1440) / (1440 - dayLength).toFloat()
        val height = sin(PI.toFloat() * f)
        direction = Point3D(-cos(PI.toFloat() * f) * 0.9f, height * 0.8f + 0.1f, 0.55f)
        strength = min(1f, height * 4f) * veil * 0.5f
        color = rgb(0x8E9AD0) * strength
    }
    val night = sky.night
    // Bright and a little warm by day, as Samsung's scenes are: no side falls into grey.
    val ambient = rgb(0x9CA5BA).mix(rgb(0x404C80), night).mix(sky.horizon, 0.2f)
    val points = when {
        !lamp -> emptyList()
        activity == Activity.Sport -> listOf(PointLight(Point3D(0f, 3f, -0.4f), Lamp, range = 6f))
        activity == Activity.Sleep || activity == Activity.Outing -> emptyList()
        activity == Activity.ToWork || activity == Activity.Home ->
            listOf(-2.8f, 0f, 2.8f).map { PointLight(Point3D(it, 2.4f, 0.7f), Lamp, range = 8f) }
        else -> listOf(PointLight(Point3D(-1.4f, 2.2f, 0.3f), Lamp, range = 5.5f))
    }
    val far = sky.horizon.mix(sky.top, 0.4f).mix(Deep, 0.25f + night * 0.45f)
    return Lighting(
        direction = direction,
        color = color,
        ambient = ambient,
        points = points,
        // The models' colours are chosen to be seen as they are: the air begins behind the house.
        fog = Fog(far, distance * 1.03f, distance * 2.6f),
        shadows = CastShadows(if (shadows) Color.Black.withAlpha(0.32f * strength + 0.04f) else Color.Transparent, softness = 0.12f),
    )
}

