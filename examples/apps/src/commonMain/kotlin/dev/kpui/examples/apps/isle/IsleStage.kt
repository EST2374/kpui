package dev.kpui.examples.apps.isle

import dev.kpui.*
import dev.kpui.examples.apps.launcher.LauncherApp
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tan

/** Everything the stage shows, read from the model by the view that draws it. */
internal data class IsleWorld(
    val page: IslePage,
    val front: Int,
    val apps: List<LauncherApp>,
    val pixels: AppPixels,
    /** The minute of the day; parts of one count, for whoever lets a day go by in seconds. */
    val minute: Float,
    val playing: Boolean,
    val weather: IsleWeather,
    val season: IsleSeason,
    val wind: Float,
    val haze: Float,
    val shadow: Float,
    val softness: Float,
    val lighthouse: Boolean,
    val campfire: Boolean,
    val ringTurns: Boolean,
    /** Whether anything moves by itself, and whether what changes glides there. */
    val moves: Boolean,
    val glides: Boolean,
    val labels: Boolean,
    /** What a panel covers at the right, in logical pixels; 0 without one. */
    val panel: Float,
)

/** A number on its way to another, as a spring without overshoot takes it there. */
internal class Glide(var value: Float) {
    private var speed = 0f

    /** Moves on by [dt] seconds; true while it is still on its way. */
    fun step(target: Float, dt: Float, stiffness: Float): Boolean {
        val off = value - target
        if (abs(off) < 0.0005f && abs(speed) < 0.001f) {
            jump(target)
            return false
        }
        val c = speed + stiffness * off
        val e = exp(-stiffness * dt)
        value = target + (off + c * dt) * e
        speed = (speed - stiffness * c * dt) * e
        return true
    }

    fun jump(target: Float) {
        value = target
        speed = 0f
    }
}

/**
 * [speed], or the nearest to it that goes through a [whole] so and so many times in [round]
 * seconds, at least once: what moves that way is then where it was. It is [speed] if [round] is 0.
 */
internal fun inRounds(speed: Float, round: Float, whole: Float = 2f * PI.toFloat()): Float =
    if (round == 0f) speed else max(1, (speed * round / whole).roundToInt()) * whole / round

/**
 * The island and the ring of apps about it, in 3D, with the sky behind and the lights in front.
 *
 * The camera, the ring and the weather glide towards what an [IsleWorld] says, frame by frame,
 * so that the launcher's three pages are one place looked at from three sides. The stage also
 * answers what is under a finger, from where things were last drawn.
 *
 * With [round], a film's length in seconds, everything that moves by itself is after that long
 * where it was, so the film's end goes over into its beginning; and nothing moves in steps.
 */
internal class IsleStage(private val round: Float = 0f) {
    // --- The camera -------------------------------------------------------------------------
    // Turned by the finger, freely; the rest is where the page wants it.
    private var yaw = 0f
    private var yawSpeed = 0f
    private val turnHome = Glide(0f)
    private var turningHome = false
    private var userPitch = 0f
    private var userZoom = 1f
    private val zoom = Glide(1f)
    private val pitch = Glide(0f)
    private val distance = Glide(0f)
    private val aimX = Glide(0f)
    private val aimY = Glide(0f)
    /** 0 looks at the island, 1 at the app in front. */
    private val focus = Glide(0f)
    private val arrival = Glide(0f)
    private val lift = Glide(0f)

    /** 0 on the island, 1 when one looks up and sees nothing but the sky. */
    val rise: Float get() = lift.value

    // --- The ring ---------------------------------------------------------------------------
    /** Which app is in front, as a place on an endless row of them. */
    private var place = 0f
    private val placeGlide = Glide(0f)
    private var goal = 0
    private var held = false
    // How fast the finger goes, for a mouse, whose events do not say; and what it moved since the last frame.
    private var dragSpeed = 0f
    private var dragged = 0f
    private var draggedUp = 0f

    /** How fast the finger goes down, in pixels a second; measured from frame to frame. */
    var downSpeed = 0f
        private set
    private var slotPixels = 160f
    private var appCount = 0
    private val tileSize = Glide(0.8f)
    private var page = IslePage.Island

    private class Tile(val app: LauncherApp, val model: IsleMeshes.TileModel, val born: Float)

    private val tiles = LinkedHashMap<String, Tile>()

    /** The app under the finger, which gives way a little. */
    var pressed: String? = null

    // --- The weather and the hour --------------------------------------------------------------
    private var minute = -1f
    private val cover = Glide(0f)
    private val rain = Glide(0f)
    private val snow = Glide(0f)
    private val storm = Glide(0f)
    private val haze = Glide(0f)
    private var seasonFrom = IsleSeason.Summer
    private var seasonTo = IsleSeason.Summer
    private var seasonPart = 1f
    private var landPart = -1f

    // Clocks of what moves by itself, in seconds, and metres for what falls.
    private var last = 0L
    // Whether the last frame was one of the few a calm island asks for.
    private var calm = false
    // How long nobody has touched it and nothing was on its way, in seconds.
    private var quiet = 0f
    private var phase = 0f
    private var seaPhase = 0f
    private var bladeTurn = 0f
    private var fallen = 0f
    private var age = 0f

    private val land = Mesh()
    private val sea = Mesh()
    private val farSea = Mesh()
    private var farSeaCold = -1f
    private val falling = Mesh()
    private val at = Transform3D()
    private val part = Transform3D()

    // --- What was drawn, for fingers and for the Studio ---------------------------------------
    private class Spot(var app: Int = 0, var x: Float = 0f, var y: Float = 0f, var half: Float = 0f, var front: Boolean = false)

    private val spots = Array(SLOTS + 1) { Spot() }
    private var spotCount = 0
    private val order = IntArray(SLOTS + 1)
    private val landmarks = arrayOfNulls<Point>(IsleLandmark.entries.size)
    private var landmarkReach = 40f

    /** The milliseconds between the last frames, oldest at [frameIndex]. */
    val frames = FloatArray(FRAMES)
    var frameIndex = 0
        private set
    var triangles = 0
        private set

    private class Label(val text: String, val x: Float, val y: Float)

    private val labels = ArrayList<Label>()

    // --- Fingers ----------------------------------------------------------------------------

    /** The app at the front of the ring now, an index into the world's apps. */
    val front: Int get() = if (appCount == 0) 0 else place.roundToInt().mod(appCount)

    fun hold() {
        held = true
        yawSpeed = 0f
        dragSpeed = 0f
        dragged = 0f
        downSpeed = 0f
        draggedUp = 0f
        turningHome = false
    }

    /** A finger moved by ([dx], [dy]): the island turns with it, or the ring in front of it. */
    fun drag(dx: Float, dy: Float) {
        held = true
        dragged += dx
        draggedUp += dy
        if (page == IslePage.Apps) {
            place -= dx / slotPixels
            placeGlide.jump(place)
        } else {
            turn(-dx * TURN)
            userPitch = (userPitch + dy * 0.12f).coerceIn(-9f, 32f)
        }
    }

    /**
     * The finger let go at [flick] pixels a second, 0 for a mouse, which is measured here. The island turns on for a while; the ring
     * goes to the app it returns, an index into the world's apps.
     */
    fun release(flick: Float): Int {
        held = false
        val velocity = if (flick != 0f) flick else dragSpeed
        if (page == IslePage.Apps) {
            goal = (place - (velocity / slotPixels * 0.22f).coerceIn(-5f, 5f)).roundToInt()
            return if (appCount == 0) 0 else goal.mod(appCount)
        }
        yawSpeed = (-velocity * TURN).coerceIn(-5f, 5f)
        return front
    }

    fun zoomBy(factor: Float) {
        userZoom = (userZoom * factor).coerceIn(0.62f, 1.9f)
    }

    /** Back to where the page's camera stands on its own. */
    fun resetView() {
        userZoom = 1f
        userPitch = 0f
        yawSpeed = 0f
        turnHome.jump(yaw)
        turningHome = true
    }

    /** The finger flicked the island down to look up: when one comes back it stands straight. */
    fun lookUp() {
        yawSpeed = 0f
        userPitch = 0f
    }

    /** The app drawn at ([x], [y]), an index into the world's apps, or -1. */
    fun appAt(x: Float, y: Float): Int {
        val i = spotAt(x, y, anywhere = true)
        return if (i < 0) -1 else spots[i].app
    }

    /** Where app [index] was drawn, on the stage; the one furthest in front if it is there twice. */
    fun boundsOf(index: Int): Rect? {
        for (i in spotCount - 1 downTo 0) {
            val s = spots[i]
            if (s.app == index) return Rect(s.x - s.half, s.y - s.half, 2f * s.half, 2f * s.half)
        }
        return null
    }

    fun landmarkAt(x: Float, y: Float): IsleLandmark? = IsleLandmark.entries.firstOrNull { mark ->
        val p = landmarks[mark.ordinal]
        p != null && abs(p.x - x) < landmarkReach && abs(p.y - y) < landmarkReach
    }

    /** Which spot covers a point: nearer ones are later. The tiles behind the island may be hidden. */
    private fun spotAt(x: Float, y: Float, anywhere: Boolean): Int {
        for (i in spotCount - 1 downTo 0) {
            val s = spots[i]
            if (!anywhere && !s.front) continue
            // A finger is wider than a far tile.
            val reach = if (anywhere) max(s.half, 24f) else s.half
            if (abs(x - s.x) <= reach && abs(y - s.y) <= reach) return i
        }
        return -1
    }

    /** Turns the island by [angle] radians, and the ring with it, as if both were one thing. */
    private fun turn(angle: Float) {
        yaw += angle
        place += angle / slotAngle()
        placeGlide.jump(place)
    }

    private fun slots(): Int = min(SLOTS, max(1, appCount))

    private fun slotAngle(): Float = 2f * PI.toFloat() / slots()

    // --- Drawing ----------------------------------------------------------------------------

    /** The sky's colour at the status bar's lower edge in the last frame, `null` before the first. */
    var skyBehindBar: Color? = null
        private set

    fun draw(scope: PaintScope, world: IsleWorld) = with(scope) {
        val now = frameTimeNanos
        val first = minute < 0f
        val passed = if (first) 0f else (now - last) / 1_000_000_000f
        last = now
        // The Studio's meter shows how fast frames can come, not how long a calm island waited.
        if (passed > 0f && !calm) {
            frames[frameIndex] = passed * 1000f
            frameIndex = (frameIndex + 1) % FRAMES
        }
        // After a pause everything goes on from where it stood.
        val dt = min(passed, 0.06f)
        val tanV = tan(FOV / 2f * PI.toFloat() / 180f)
        val tanH = tanV * width / height
        val busy = move(world, dt, first, tanV, tanH, width, height)

        val sky = IsleSky.at(minute, cover.value)
        val camera = camera(tanV, tanH)
        val flash = if (world.moves && storm.value > 0.5f) max(0f, 1f - phase.mod(STORM_EVERY) / 0.5f) else 0f
        sky(sky, tanV, flash)
        labels.clear()
        triangles = 0
        // Up in the sky nothing of the island is to be seen, and nothing asks for frames.
        val above = lift.value > 0.97f
        if (above) spotCount = 0 else {
            scene3d(camera, light(world, sky, flash)) { island(world, sky) }
            glows(world, sky)
            if (world.labels && lift.value < 0.03f) names(width, height)
        }
        // Every frame the screen has while something is on its way, a finger is down, or the
        // Studio measures. What only moves by itself (the sea, the clouds, the fire) is slow
        // enough for fewer: the window draws nothing in between, which on a screen of 120 Hz
        // leaves three frames of four out. An island nobody has touched for a while, as a home
        // screen mostly is, does with fewer still: every frame costs the phone, whatever it
        // shows. Only drops fall too far from one to the next for that.
        val eager = busy || held || world.page == IslePage.Studio
        calm = !eager
        quiet = if (eager) 0f else quiet + dt
        when {
            eager -> nextFrame()
            world.moves && !above -> nextFrame(if (quiet > QUIET_AFTER && rain.value < 0.02f) QUIET_FRAME_MILLIS else CALM_FRAME_MILLIS)
        }
    }

    /** Moves everything on by [dt] seconds; true while something is still on its way. */
    private fun move(w: IsleWorld, dt: Float, first: Boolean, tanV: Float, tanH: Float, width: Float, height: Float): Boolean {
        val arrives = page != w.page
        page = w.page
        appCount = w.apps.size
        val tall = height > width
        val free = (width - w.panel) / width
        if (dt > 0f) {
            dragSpeed += (dragged / dt - dragSpeed) * 0.35f
            dragged = 0f
            downSpeed += (draggedUp / dt - downSpeed) * 0.35f
            draggedUp = 0f
        }
        var busy = false

        // Where the page's camera stands.
        val apps = w.page == IslePage.Apps
        val studio = w.page == IslePage.Studio
        val wanted = when {
            apps -> max(2.15f / tanH, 2.3f / tanV)
            studio && w.panel == 0f -> max(3.9f / tanH, 6.6f / tanV)
            else -> max((if (tall) 4.5f else 5.7f) / (tanH * free), (if (tall) 3.5f else 5.1f) / tanV)
        }
        val leans = if (apps) 7f else if (studio && w.panel == 0f) 20f else 16f
        val y = when {
            apps -> 0.1f
            studio && w.panel == 0f -> 0.5f
            tall -> -0.24f
            else -> -0.04f
        }
        fun Glide.to(target: Float, stiffness: Float = 5.2f) {
            if (first || !w.glides) jump(target) else if (step(target, dt, stiffness)) busy = true
        }
        distance.to(wanted)
        pitch.to(leans + if (apps) 0f else userPitch, 7f)
        lift.to(if (w.page == IslePage.Sky) 1f else 0f, 4.2f)
        aimX.to(-(1f - free))
        aimY.to(y)
        focus.to(if (apps) 1f else 0f)
        tileSize.to(if (apps) 1.5f else if (tall) 0.95f else 0.85f)
        zoom.to(if (apps) 1f else userZoom, 12f)
        if (first && w.glides) arrival.jump(0f)
        if (w.glides) { if (arrival.step(1f, dt, 2.6f)) busy = true } else arrival.jump(1f)

        // The ring: held by a finger, on its way to an app, or drifting about the island.
        if (appCount > 0) {
            if (apps && !held) {
                // The way to the app the model names is the shorter one round the ring.
                if (goal.mod(appCount) != w.front || arrives) goal = nearest(w.front, place)
                placeGlide.to(goal.toFloat(), 8f)
                place = placeGlide.value
            } else if (!held) {
                if (abs(yawSpeed) > 0.01f && w.glides) {
                    turn(yawSpeed * dt)
                    yawSpeed *= exp(-1.9f * dt)
                    busy = true
                }
                if (turningHome) {
                    val before = yaw
                    val home = (yaw / FULL).roundToInt() * FULL
                    turnHome.to(home)
                    turn(turnHome.value - before)
                    if (abs(yaw - home) < 0.001f) turningHome = false
                }
                if (w.ringTurns && w.moves && !studio) {
                    // In a film to and fro: once about the island would be a carousel.
                    place += dt * if (round == 0f) 0.085f else 0.2f * cos(phase * FULL / round)
                    placeGlide.jump(place)
                }
            }
        }

        // The hour runs to the one that is set, the shorter way round the clock; a day that is
        // played sets it so often that it is simply followed.
        val target = w.minute
        if (first || !w.glides) minute = target else {
            val off = (target - minute + 720f).mod(1440f) - 720f
            if (abs(off) < 0.4f) minute = target else {
                minute = (minute + off * (1f - exp(-(if (w.playing) 14f else 6f) * dt))).mod(1440f)
                busy = true
            }
        }
        cover.to(when (w.weather) { IsleWeather.Clear -> 0f; IsleWeather.Clouds -> 0.55f; IsleWeather.Snow -> 0.7f; IsleWeather.Rain -> 0.8f; IsleWeather.Storm -> 1f }, 2.6f)
        rain.to(when (w.weather) { IsleWeather.Rain -> 0.6f; IsleWeather.Storm -> 1f; else -> 0f }, 3f)
        snow.to(if (w.weather == IsleWeather.Snow) 1f else 0f, 3f)
        storm.to(if (w.weather == IsleWeather.Storm) 1f else 0f, 3f)
        haze.to(w.haze, 7f)

        if (first) { seasonFrom = w.season; seasonTo = w.season }
        if (w.season != seasonTo) {
            if (seasonPart > 0.5f) seasonFrom = seasonTo
            seasonTo = w.season
            seasonPart = 0f
        }
        if (seasonPart < 1f) {
            seasonPart = if (w.glides) min(1f, seasonPart + dt / 1.5f) else 1f
            busy = true
        }
        if (landPart != seasonPart || first) {
            IsleMeshes.land(land, seasonFrom, seasonTo, seasonPart)
            landPart = seasonPart
        }

        age += dt
        if (w.moves) {
            val blow = w.wind + 0.5f * storm.value
            phase += dt
            seaPhase += dt * (0.7f + 1.1f * blow)
            bladeTurn += dt * inRounds(12f + 260f * blow, round, 360f)
            fallen += dt * if (snow.value > rain.value) 1.1f else 11f
        }
        return busy
    }

    /** The place nearest to [from] on the endless row at which app [index] stands. */
    private fun nearest(index: Int, from: Float): Int {
        val here = from.roundToInt()
        val ahead = (index - here).mod(appCount)
        return here + if (ahead > appCount / 2) ahead - appCount else ahead
    }

    // Where the last camera looked, for the horizon.
    private var looksDown = 0f
    // Where it stood, for which tiles show it their front.
    private var eye = Point3D.Origin

    private fun camera(tanV: Float, tanH: Float): Camera {
        val far = 1f + 0.9f * (1f - arrival.value)
        val f = focus.value
        // From the middle of the island to the app in front.
        val cx = sin(yaw) * RING * f
        val cz = cos(yaw) * RING * f
        val cy = 0.55f * (1f - f) + RING_FOCUS_Y * f
        val d = distance.value * far / zoom.value
        val lean = (pitch.value + 16f * (1f - arrival.value)) * RAD
        eye = Point3D(cx + d * sin(yaw) * cos(lean), cy + d * sin(lean), cz + d * cos(yaw) * cos(lean))
        // Turned away a little, so that what it looks at is not in the middle but at the aim.
        val down = lean + atan(aimY.value * tanV) - LOOK_UP * lift.value
        val side = yaw + atan(aimX.value * tanH)
        looksDown = down
        val target = Point3D(eye.x - sin(side) * cos(down), eye.y - sin(down), eye.z - cos(side) * cos(down))
        return Camera(eye, target, fieldOfView = FOV, near = 0.4f, far = 200f)
    }

    private fun light(world: IsleWorld, sky: IsleSky, flash: Float): Lighting {
        val points = ArrayList<PointLight>(4)
        if (sky.dark > 0.02f) {
            val lamp = sky.dark
            if (world.lighthouse) {
                val p = IsleMeshes.LighthouseAt
                points += PointLight(Point3D(p.x, IsleMeshes.LAMP + 0.1f, p.z), rgb(0xFFDFA0).dimmed(0.75f * lamp), range = 6.5f)
            }
            val h = IsleMeshes.HouseAt
            points += PointLight(Point3D(h.x, 0.45f, h.z + 0.95f), rgb(0xFFC56B).dimmed(0.8f * lamp), range = 2.1f)
        }
        if (world.campfire) {
            val p = IsleMeshes.FireAt
            // By day nobody sees it flicker, and what it shines on can stay as it is lit.
            val flicker = 0.82f + if (sky.dark > 0.02f) 0.12f * sin(phase * inRounds(11f, round)) + 0.06f * sin(phase * inRounds(23f, round)) else 0f
            points += PointLight(Point3D(p.x, 0.5f, p.z), rgb(0xFF9A4A).dimmed(flicker * (0.25f + 0.75f * sky.dark)), range = 3.4f)
        }
        // From near, a little light of the viewer's own on the app in front.
        if (focus.value > 0.05f && sky.dark > 0.05f) {
            val r = RING + 3.2f
            points += PointLight(Point3D(r * sin(yaw), RING_FOCUS_Y + 1.6f, r * cos(yaw)), rgb(0xDCE4FF).dimmed(0.85f * sky.dark * focus.value), range = 6.5f)
        }
        val from = distance.value * (1f + 0.4f * (1f - arrival.value))
        val thick = min(1f, haze.value + 0.25f * max(rain.value, snow.value))
        val start = from + 9f - thick * (from * 0.55f + 9f)
        return Lighting(
            direction = sky.direction,
            color = sky.light,
            ambient = sky.ambient.mix(rgb(0xDDE6FF), flash * 0.55f),
            points = points,
            fog = Fog(sky.horizon.mix(rgb(0xDDE6FF), flash * 0.3f), start, start + 62f - 40f * thick),
            shadows = CastShadows(Color.Black.withAlpha(0.6f * world.shadow * sky.strength), softness = world.softness),
        )
    }

    private fun PaintScope.sky(sky: IsleSky, tanV: Float, flash: Float) {
        val horizon = (height / 2f * (1f - tan(looksDown) / tanV)).coerceIn(-height, height * 1.5f)
        // Above the air it is night at any hour, and no cloud is in the way.
        val up = lift.value
        val low = sky.horizon.mix(rgb(0xDDE6FF), flash * 0.3f).mix(rgb(0x1A2350), up)
        val top = sky.top.mix(rgb(0xDDE6FF), flash * 0.22f).mix(rgb(0x05081A), up)
        // Where the bar ends, so that no step is seen below one that has a single colour.
        val behindBar = if (horizon <= 0f) low else top.mix(low, SystemAppearance.safeArea.top / horizon)
        if (behindBar != skyBehindBar) {
            skyBehindBar = behindBar
            reportContentBehindBars(dark = true, color = behindBar)
        }
        quad(Rect(0f, 0f, width, height), low)
        if (horizon <= 0f) return
        quad(Rect(0f, 0f, width, horizon), linearGradient(90f, top, low))

        val shown = 1f - 0.85f * cover.value * (1f - up)
        val dark = max(sky.dark, up)
        // The stars turn with the island, a few times round for one turn of it.
        if (dark > 0.45f) {
            val night = ((dark - 0.45f) / 0.55f).pow(1.5f) * shown
            for (i in 0 until STARS) {
                val x = (scatter(i * 2 + 900) - yaw * 0.32f).mod(1f) * width
                val y = scatter(i * 2 + 901).pow(1.25f) * horizon * 0.96f
                val twinkle = 0.62f + 0.38f * sin(phase * inRounds(0.8f + scatter(i), round) + i)
                val side = 1f + 1.6f * scatter(i + 77).pow(3f)
                quad(Rect(x, y, side, side), Color.White.withAlpha(night * twinkle * (1f - 0.75f * y / horizon)), radius = side / 2f)
            }
        }

        if (up > 0.6f) return
        val length = (IsleSky.SUNSET - IsleSky.SUNRISE).toFloat()
        val way = if (sky.sun) (minute - IsleSky.SUNRISE) / length else (minute - IsleSky.SUNSET).mod(1440f) / (1440f - length)
        // Sun and moon come out of the haze and go into it: one follows the other in the same minute.
        val risen = min(1f, min(way, 1f - way) / 0.06f)
        val discs = shown * (1f - up / 0.6f) * risen
        val turned = (yaw + PI.toFloat()).mod(FULL) - PI.toFloat()
        val x = width * (0.5f - 0.40f * cos(PI.toFloat() * way) - turned * 0.8f)
        val y = horizon * (1.02f - 0.80f * sin(PI.toFloat() * way))
        val r = min(width, height) * 0.052f
        fun disc(radius: Float, color: Color, blur: Float) =
            soft(Rect(x - radius, y - radius, 2f * radius, 2f * radius), color, blur)
        if (sky.sun) {
            val warm = rgb(0xFFB265).mix(rgb(0xFFF6DC), min(1f, sky.strength + cover.value))
            disc(r * 3.4f, warm.withAlpha(0.26f * discs), r * 4f)
            disc(r * 1.4f, warm.withAlpha(0.6f * discs), r * 1.4f)
            quad(Rect(x - r, y - r, 2f * r, 2f * r), warm.lighten(0.25f).withAlpha(discs), radius = r)
        } else {
            val pale = rgb(0xE9EEFA)
            disc(r * 2.6f, rgb(0xA9BCF2).withAlpha(0.2f * discs), r * 3f)
            quad(Rect(x - r, y - r, 2f * r, 2f * r), pale.withAlpha(discs), radius = r)
            for ((dx, dy, k) in Craters) {
                quad(Rect(x + dx * r - k * r, y + dy * r - k * r, 2f * k * r, 2f * k * r), rgb(0xC3CCE2).withAlpha(0.8f * discs), radius = k * r)
            }
        }

        if (flash > 0f) bolt(horizon, flash)
    }

    /** A bolt from the clouds to the sea, another one each time. */
    private fun PaintScope.bolt(horizon: Float, flash: Float) {
        val seed = (phase / STORM_EVERY).toInt() * 17
        val path = Path()
        var x = width * (0.15f + 0.7f * scatter(seed))
        path.moveTo(x, 0f)
        for (k in 1..9) {
            x += width * 0.09f * (scatter(seed + k) - 0.5f)
            path.lineTo(x, horizon * k / 9f)
        }
        path(path, stroke = Color.White.withAlpha(flash * 0.9f), strokeWidth = 2.2f)
    }

    // --- The scene --------------------------------------------------------------------------

    private fun Scene3DScope.put(
        mesh: Mesh, transform: Transform3D? = null, lit: Boolean = true, layer: Int = ISLAND, shadow: Boolean = false,
        opacity: Float = 1f,
    ) {
        triangles += mesh.triangleCount
        mesh(mesh, transform, lit, layer, castsShadow = shadow, tint = Color.White.withAlpha(opacity))
    }

    private fun Scene3DScope.put(model: Model3D, transform: Transform3D? = null, lit: Boolean = true, layer: Int = ISLAND) {
        triangles += model.triangleCount
        model(model, transform, lit, layer)
    }

    private fun Scene3DScope.name(text: String, x: Float, y: Float, z: Float) {
        project(Point3D(x, y, z))?.let { labels.add(Label(text, it.x, it.y)) }
    }

    private fun Scene3DScope.island(world: IsleWorld, sky: IsleSky) {
        val named = world.labels
        val m = IsleMeshes
        val blow = world.wind + 0.5f * storm.value

        val cold = if (seasonTo == IsleSeason.Winter) seasonPart else 0f
        if (cold != farSeaCold) {
            m.farSea(farSea, cold)
            farSeaCold = cold
        }
        put(farSea, layer = FAR_SEA)
        // The sea's own clock goes faster than the others the more the wind blows.
        val seaRound = round * (0.7f + 1.1f * blow)
        m.sea(sea, seaPhase, seaRound, 0.07f + 0.1f * blow, cold)
        put(sea, layer = UNDER)
        triangles += land.triangleCount
        ground(land)
        // Snow lies on what stands on the island while its plants are winter's.
        val winter = (if (seasonPart < 0.5f) seasonFrom else seasonTo) == IsleSeason.Winter
        put(if (winter) m.thingsSnowy else m.things)
        castShadow(m.thingsShadow)
        put(m.jetty, at.reset().translate(m.JettyAt.x, m.JettyAt.y, m.JettyAt.z).rotateY(m.JETTY_TURN))

        // The lighthouse, and its beam once it is dark enough to see one.
        val tower = m.LighthouseAt
        at.reset().translate(tower.x, tower.y, tower.z)
        put(if (winter) m.lighthouseSnowy else m.lighthouse, at)
        castShadow(m.lighthouseShadow, at)
        val burns = world.lighthouse && sky.dark > 0.02f
        if (burns) {
            put(m.lampLit, at, lit = false)
            for (side in 0 until 2) {
                val turned = part.reset().translate(tower.x, m.LAMP, tower.z).rotateY(phase * inRounds(26f, round, 180f) + 180f * side)
                put(m.beam, turned, lit = false, layer = DECALS, opacity = sky.dark)
            }
        }

        val mill = m.WindmillAt
        at.reset().translate(mill.x, mill.y, mill.z).rotateY(16f)
        put(if (winter) m.windmillSnowy else m.windmill, at)
        castShadow(m.windmillShadow, at)
        put(m.blades, part.set(at).translate(0f, m.HUB, m.SAILS).rotateZ(bladeTurn))
        castShadow(m.bladesShadow, part)

        val home = m.HouseAt
        at.reset().translate(home.x, home.y, home.z)
        put(if (winter) m.houseSnowy else m.house, at)
        castShadow(m.houseShadow, at)
        // The windows are in the walls; lit ones are a hair before them, so nothing shows through.
        if (sky.dark > 0.3f) put(m.houseLights, at, lit = false)
        for (k in 0 until 7) {
            val t = (phase * inRounds(0.16f, round, 1f) + k / 7f).mod(1f)
            val size = 0.05f + 0.17f * t
            at.reset().translate(
                home.x + m.Chimney.x + blow * 1.5f * t * t + 0.05f * sin(k + t * 7f), m.Chimney.y + 1.35f * t * (1f - 0.35f * blow), home.z + m.Chimney.z,
            ).scale(size)
            put(m.puff, at, opacity = 1f - t)
        }

        val fire = m.FireAt
        if (world.campfire) {
            val lick = 1f + 0.2f * sin(phase * inRounds(9f, round)) + 0.12f * sin(phase * inRounds(17f, round) + 1f)
            at.reset().translate(fire.x, 0.05f, fire.z).rotateZ(-14f * blow + 5f * sin(phase * inRounds(6f, round))).rotateY(phase * inRounds(70f, round, 360f))
            put(m.flame, part.set(at).scale(1f, lick, 1f), lit = false)
            // The flame's core is inside it and would be drawn first: it stands as far towards
            // the eye as the flame is thick, where it looks the same and is the nearer one.
            val far = sqrt((eye.x - fire.x) * (eye.x - fire.x) + eye.y * eye.y + (eye.z - fire.z) * (eye.z - fire.z))
            val near = 0.16f / max(far, 0.16f)
            at.reset().translate(fire.x + (eye.x - fire.x) * near, 0.05f + (eye.y - 0.05f) * near, fire.z + (eye.z - fire.z) * near)
                .rotateZ(-14f * blow + 5f * sin(phase * 6f)).rotateY(phase * 70f)
            put(m.flameCore, part.set(at).scale(1f, 2f - lick, 1f), lit = false)
        }

        // The old season's plants shrink away one after the other and the new ones grow.
        for (i in m.plants.indices) {
            val plant = m.plants[i]
            val t = (seasonPart * 2.2f - 1.2f * i / m.plants.size).coerceIn(0f, 1f)
            val season = if (t < 0.5f) seasonFrom else seasonTo
            val grown = if (seasonFrom == seasonTo) 1f else max(0.04f, abs(2f * t - 1f))
            // By a fifth of a degree at a time, less than a pixel at its top: in most frames of a
            // calm day the plant is where it was, and is copied.
            val sway = steps(blow * 3.2f * sin(phase * inRounds(1.6f + blow, round) + i * 1.3f) + blow * -2.5f, 0.2f)
            at.reset().translate(plant.x, 0f, plant.z).rotateZ(sway).scale(grown)
            put(m.plant(i, season), at.rotateY(m.plantTurn(i)).scale(plant.size))
            // Its shadow is its outline's, sways in steps nobody sees, and mostly stands.
            castShadow(m.plantShadow(i, season), part.reset().translate(plant.x, 0f, plant.z).rotateZ(steps(sway, 1f)).scale(grown))
        }

        // The boat sails about the island.
        val sail = phase * inRounds(0.07f, round) + 0.35f
        val bx = 4.3f * sin(sail)
        val bz = 4.3f * cos(sail)
        val by = m.SEA + 0.05f + 0.05f * sin(seaPhase * inRounds(1.6f, seaRound))
        at.reset().translate(bx, by, bz).rotateY(sail / RAD).rotateX(5f * sin(seaPhase * inRounds(1.1f, seaRound))).rotateZ(3f * sin(seaPhase * inRounds(1.7f, seaRound)))
        put(m.boat, at)

        if (rain.value < 0.3f && snow.value < 0.3f && sky.dark < 0.6f) {
            for (k in 0 until m.GULLS) {
                // Each flies its own circle about the island, leaning into it, beats its wings a
                // few times and glides with them bent.
                val turn = phase * inRounds(0.16f + 0.03f * k, round) + k * 1.7f
                val r = 2.6f + 0.55f * k
                val beats = 0.5f + 0.5f * sin(phase * inRounds(0.6f, round) + k)
                val beat = phase * inRounds(7f, round) + k * 2f
                at.reset().translate(r * sin(turn), 2.5f + 0.35f * k + 0.2f * sin(phase * inRounds(0.7f, round) + k), r * cos(turn))
                    .rotateY(turn / RAD).rotateX(-10f)
                put(m.gullBody, at)
                for (wing in 0 until 2) {
                    val side = if (wing == 0) 1f else -1f
                    // The hand follows the arm a little later, as a wing that is not stiff does.
                    part.set(at).translate(m.GullShoulder.x, m.GullShoulder.y, side * m.GullShoulder.z)
                        .rotateX(-side * (10f + 28f * beats * sin(beat)))
                    put(m.gullArms[wing], part)
                    part.translate(0f, 0f, side * m.GULL_ARM).rotateX(side * (12f - 18f * beats * sin(beat - 1f)))
                    put(m.gullHands[wing], part)
                }
            }
        }

        val models = if (rain.value > 0.3f) m.stormClouds else m.clouds
        for (i in 0 until CLOUDS) {
            // More of them the more the sky is covered; a clear one has a few far away.
            val size = ((0.28f + cover.value * 1.1f) * CLOUDS - i).coerceIn(0f, 1f) * (0.75f + 0.5f * scatter(i * 5))
            if (size <= 0.01f) continue
            val drifted = if (round == 0f) phase * (0.0035f + 0.008f * blow) else 0.03f * sin(phase * FULL / round + i)
            val drift = (scatter(i) + drifted).mod(1f)
            // They stay behind the island for whoever looks at it, or they would hide it.
            val angle = yaw + PI.toFloat() + (drift - 0.5f) * 2.5f
            val r = 15f + 14f * scatter(i * 3 + 1)
            at.reset().translate(r * sin(angle), 4.4f + 3.6f * scatter(i * 7 + 2), r * cos(angle)).rotateY(angle / RAD).scale(size * r / 17f)
            put(models[i % models.size], at, layer = SKY)
            if (named && i == 1) name("Model3D.recolored", r * sin(angle), 6f, r * cos(angle))
        }

        val drops = max(rain.value, snow.value)
        if (drops > 0.02f) {
            val snows = snow.value > rain.value
            m.falling(falling, (drops * if (snows) 260 else 240).toInt(), snows, fallen, blow * if (snows) 0.35f else 0.4f, phase, yaw)
            put(falling, lit = false, layer = WEATHER)
        }

        ring(world, glowing = sky.dark > 0.12f)

        landmarks[IsleLandmark.Lighthouse.ordinal] = project(Point3D(tower.x, 1.7f, tower.z))
        landmarks[IsleLandmark.Windmill.ordinal] = project(Point3D(mill.x, 1.3f, mill.z))
        landmarks[IsleLandmark.Campfire.ordinal] = project(Point3D(fire.x, 0.2f, fire.z))
        landmarkReach = max(24f, 0.75f * pixelsPerUnit(tower.x, tower.z))

        if (named) {
            name("Model3D.gltf", tower.x, 1.4f, tower.z)
            if (burns) name("PointLight", tower.x, m.LAMP + 0.1f, tower.z)
            name("Transform3D.rotateZ", mill.x, m.HUB, mill.z + 0.3f)
            name("CastShadows", home.x + 0.2f, 0f, home.z + 1.1f)
            name(if (world.campfire) "PointLight + soft()" else "Mesh.cone", fire.x, 0.25f, fire.z)
            name("sea: a Mesh built every frame", 0f, m.SEA, 4.1f)
            name("ground(mesh)", 1.4f, 0f, 1f)
        }
    }

    /** Whether the camera sees the front of the tile of [size] that [at] puts at ([x], [y], [z]). */
    private fun showsFront(x: Float, y: Float, z: Float, size: Float): Boolean {
        val out = at.apply(Point3D(0f, 0f, 1f))
        // The way the front looks, [size] long, and how far before its plane the camera stands.
        return (eye.x - x) * (out.x - x) + (eye.y - y) * (out.y - y) + (eye.z - z) * (out.z - z) >
            size * size * IsleMeshes.TILE_DEPTH / 2f
    }

    private fun steps(value: Float, step: Float): Float = if (round == 0f) (value / step).roundToInt() * step else value

    /** How many logical pixels one unit is at ([x], 0, [z]). */
    private fun Scene3DScope.pixelsPerUnit(x: Float, z: Float): Float {
        val a = project(Point3D(x, 0f, z)) ?: return 0f
        val b = project(Point3D(x, 1f, z)) ?: return 0f
        return abs(a.y - b.y)
    }

    private fun Scene3DScope.ring(world: IsleWorld, glowing: Boolean) {
        spotCount = 0
        if (appCount == 0) return
        val count = slots()
        val step = slotAngle()
        val middle = place.roundToInt()
        // From the back to the front, each on layers of its own.
        for (k in 0 until count) order[k] = middle - count / 2 + k
        for (i in 1 until count) {
            val slot = order[i]
            val far = abs(slot - place)
            var j = i - 1
            while (j >= 0 && abs(order[j] - place) < far) { order[j + 1] = order[j]; j-- }
            order[j + 1] = slot
        }
        var building = 2
        var behind = 0
        var before = RING_LAYER
        for (i in 0 until count) {
            val slot = order[i]
            val off = slot - place
            val angle = off * step
            val index = slot.mod(appCount)
            val app = world.apps[index]
            var tile = tiles[app.id]
            if (tile == null || tile.app != app) {
                // Two in a frame at most: an icon is read and cut into squares for each.
                if (building-- <= 0) continue
                tile = Tile(app, IsleMeshes.tile(app, world.pixels), age)
                tiles[app.id] = tile
            }
            val inFront = cos(angle) > 0f
            val grown = if (world.glides) ((age - tile.born) / 0.45f).coerceIn(0f, 1f).let { 1f - (1f - it).pow(3f) } else 1f
            // The one at the very back changes to another app: it is small while it does.
            val back = if (appCount > count) ((count / 2f - abs(off)) * 1.5f).coerceIn(0f, 1f) else 1f
            val near = (1f - abs(off)).coerceIn(0f, 1f) * focus.value
            var size = tileSize.value * grown * back * (1f + 0.16f * near)
            if (app.id == pressed) size *= 0.93f
            if (size < 0.02f) continue
            val a = yaw + angle
            val bob = 0.07f * sin(phase * inRounds(1.3f, round) + slot * 0.9f) * (1f - 0.7f * focus.value)
            val y = 0.62f * (1f - focus.value) + RING_FOCUS_Y * focus.value + bob
            val x = RING * sin(a)
            val z = RING * cos(a)
            // Leaning back a little, towards a camera that looks down.
            at.reset().translate(x, y, z).rotateY(a / RAD + 4f * sin(phase * inRounds(0.9f, round) + slot)).rotateX(-8f * (1f - focus.value)).scale(size)
            val layer = if (inFront) before else behind
            // In the dark the signs shine by themselves, or one could not tell the apps apart.
            // Those that turn their back show only the plate: no icon, which is most of a tile.
            val parts = tile.model.parts
            val shown = if (tile.model.flat && !showsFront(x, y, z, size)) 1 else parts.size
            for (p in 0 until shown) put(parts[p], at, lit = p == 0 || !glowing, layer = layer + p)
            if (focus.value < 0.5f) castShadow(IsleMeshes.plateShadow, at)
            if (inFront) before += TILE_LAYERS else behind += TILE_LAYERS

            val p = project(Point3D(x, y, z)) ?: continue
            val top = project(Point3D(x, y + size / 2f, z)) ?: continue
            val spot = spots[spotCount++]
            spot.app = index
            spot.x = p.x
            spot.y = p.y
            spot.half = abs(p.y - top.y) + 1f
            spot.front = inFront
            if (abs(off) < 0.5f && world.labels) name("Mesh.extrude(Path)", x, y - size / 2f, z)
        }
        if (focus.value > 0.5f) {
            val a = project(Point3D(RING * sin(yaw), RING_FOCUS_Y, RING * cos(yaw)))
            val b = project(Point3D(RING * sin(yaw + step), RING_FOCUS_Y, RING * cos(yaw + step)))
            if (a != null && b != null) slotPixels = max(60f, abs(b.x - a.x))
        }
        // Tiles of apps that have long gone by; the ring makes them again when they come back.
        if (tiles.size > KEPT) {
            val shown = HashSet<String>()
            for (k in 0 until count) shown += world.apps[order[k].mod(appCount)].id
            tiles.keys.retainAll { it in shown }
        }
    }

    // --- In front of the scene ----------------------------------------------------------------

    /** Light that hangs in the air about a lamp and the fire, unless a tile is in front of them. */
    private fun PaintScope.glows(world: IsleWorld, sky: IsleSky) {
        fun glow(p: Point?, radius: Float, color: Color) {
            if (p == null || spotAt(p.x, p.y, anywhere = false) >= 0) return
            soft(Rect(p.x - radius, p.y - radius, 2f * radius, 2f * radius), color, radius * 1.3f)
        }
        val unit = landmarkReach
        if (world.lighthouse && sky.dark > 0.05f) {
            val p = landmarks[IsleLandmark.Lighthouse.ordinal]
            val lamp = p?.let { Point(it.x, it.y - unit * 1.25f) }
            glow(lamp, unit * 0.62f, rgb(0xFFE3A0).withAlpha(0.42f * sky.dark))
        }
        if (world.campfire) {
            val flicker = 0.85f + 0.15f * sin(phase * inRounds(11f, round))
            glow(landmarks[IsleLandmark.Campfire.ordinal], unit * 0.55f, rgb(0xFF9A4A).withAlpha((0.1f + 0.3f * sky.dark) * flicker))
        }
    }

    /** The names of what is drawn, on little signs beside it, none over another. */
    private fun PaintScope.names(w: Float, h: Float) {
        labels.add(Label("linearGradient", w * 0.5f, h * 0.03f + 60f))
        labels.sortBy { it.y }
        val style = textStyle.copy(color = Color.White, fontSize = 11f, fontWeight = FontWeight.Medium, shadow = null)
        val placed = ArrayList<Rect>()
        for (label in labels) {
            if (label.x < 0f || label.x > w || label.y < 0f || label.y > h) continue
            val size = layout(label.text, style)
            val wide = size.width + 14f
            val x = (label.x - wide / 2f).coerceIn(6f, max(6f, w - wide - 6f))
            var y = label.y - 34f
            // Down until it is free of those above it.
            for (r in placed) if (x < r.right + 4f && x + wide > r.x - 4f && y < r.bottom + 4f && y + 20f > r.y - 4f) y = r.bottom + 4f
            val box = Rect(x, y, wide, 20f)
            placed.add(box)
            line(Point(label.x.coerceIn(x + 6f, x + wide - 6f), if (label.y > y) y + 20f else y), Point(label.x, label.y), Color.White.withAlpha(0.75f))
            quad(Rect(label.x - 2.5f, label.y - 2.5f, 5f, 5f), Color.White, radius = 2.5f)
            quad(box, rgb(0x10151C).withAlpha(0.74f), radius = 6f)
            text(label.text, x + 7f, y + (20f - size.height) / 2f, style)
        }
    }

    companion object {
        private const val FOV = 50f
        private const val RAD = PI.toFloat() / 180f
        private const val FULL = 2f * PI.toFloat()

        /** How far the island turns for a pixel under the finger, in radians. */
        private const val TURN = 0.0062f

        /** How far the camera turns up for the sky, in radians. */
        private const val LOOK_UP = 1.05f

        /** The ring: how far out it is, how many tiles it has room for, how high it is on Apps. */
        private const val RING = 5f
        private const val SLOTS = 14
        private const val RING_FOCUS_Y = 1.05f
        private const val KEPT = 60

        // The layers, back to front: the ring's far half, the island, the ring's near half.
        private const val FAR_SEA = -5
        private const val UNDER = -4
        private const val SKY = -3
        private const val TILE_LAYERS = 4
        private const val ISLAND = 28
        private const val DECALS = 29
        private const val RING_LAYER = 30
        private const val WEATHER = 63

        private const val STARS = 130
        private const val CLOUDS = 9
        private const val STORM_EVERY = 6.5f
        const val FRAMES = 96

        /** After how many seconds without a finger the island takes fewer frames, and how few: 20 a second. */
        const val QUIET_AFTER = 15f
        const val QUIET_FRAME_MILLIS = 1000L / 20

        /** Between the frames of an island on which nothing but the sea and the weather moves: 30 a second. */
        const val CALM_FRAME_MILLIS = 1000L / 30

        private val Craters = listOf(Triple(-0.35f, -0.2f, 0.2f), Triple(0.25f, 0.3f, 0.26f), Triple(0.35f, -0.4f, 0.13f))
    }
}
