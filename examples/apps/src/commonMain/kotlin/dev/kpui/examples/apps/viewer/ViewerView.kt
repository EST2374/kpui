package dev.kpui.examples.apps.viewer

import dev.kpui.*
import dev.kpui.examples.apps.fadingRow
import dev.kpui.examples.apps.AppIcons
import dev.kpui.examples.apps.drop
import dev.kpui.examples.apps.kpuiThemes
import java.io.File
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/** The viewer's light and dark theme, starting in [mode]: the default apps' look and green. */
fun viewerThemes(mode: ThemeMode = ThemeMode.System): Themes = kpuiThemes(mode, snackbars = true)

/**
 * The animation viewer's page: the list of files and samples at the side (on a narrow window
 * above), the stage with what is shown, and below it (in a low window beside it) the player: play and stop, the time, the
 * speed, a model's animations and what is behind it. A drag turns a model or moves a picture,
 * the wheel and two fingers zoom, a double click looks at it as in the beginning; space plays
 * and stops, the arrows up and down go through the list. Files dropped anywhere on it are opened,
 * and while they are held over it the stage says so.
 */
class ViewerView(val model: ViewerModel, val themes: Themes = viewerThemes()) : View() {
    private val stage = ViewerStage(model)
    private val timeline = ViewerTimeline(model)
    private var filesOver by state(false)

    override fun render(): Element = surface(themes) {
        val size = contentSize()
        val low = size.height < LOW && size.width >= LOW_WIDTH
        val narrow = low || size.width < NARROW
        relative(); bg(theme.palette.window)
        focusable(); autoFocus()
        onFileDrop { event ->
            // By their paths folders open too, and what a model needs from beside it is found.
            if (event.paths.isEmpty()) model.openPicked(event.files) else model.open(viewerFiles(event.paths.map(::File)))
        }
        onFilesOver { filesOver = it }
        onKeyDown { event ->
            when (event.key) {
                Keys.Space -> model.play(!model.playing)
                Keys.Up -> model.step(-1)
                Keys.Down -> model.step(1)
                Keys.Left -> model.seek(sought(-1f))
                Keys.Right -> model.seek(sought(1f))
                else -> event.propagate()
            }
        }
        if (narrow) {
            col()
            if (low) div {
                row(); itemsCenter(); gap(8.px); pl(12.px); py(10.px); flexNone()
                openButton { flexNone() }
                strip().flex1().minW(0.px)
            } else {
                header(narrow = true)
                strip().px(12.px).pb(10.px)
            }
        } else {
            row()
            div {
                col(); w(SIDE.px); flexNone(); hFull()
                header(narrow = false)
                div {
                    id("files"); col(); flex1(); minH(0.px); overflowYScroll(); gap(2.px); px(12.px); pb(16.px)
                    if (model.opened.isNotEmpty()) section("Opened", model.opened)
                    if (model.samples.isNotEmpty()) section("Samples", model.samples)
                }
            }
        }
        div {
            if (low) row() else col()
            flex1(); minW(0.px); minH(0.px); gap(12.px); px(12.px); pb(12.px)
            if (!narrow) pt(12.px)
            div {
                relative(); col(); flex1(); minW(0.px); minH(0.px)
                child(stage)
                caption()
                model.failure?.let { failed(it) }
                dropHint()
            }
            player().apply { if (low) w(PLAYER.px).hFull().overflowYScroll() }
        }
    }

    /** The files and samples in one row that scrolls. */
    private fun Div.strip() = fadingRow(theme.palette.window) {
        id("strip"); gap(8.px)
        for (item in model.opened + model.samples) chip(item.name, selected = item === model.selected) { flexNone(); onClick { model.select(item) } }
    }

    private fun Div.openButton(more: Div.() -> Unit) = button("Open files", ButtonVariant.Primary) {
        id("open"); onClick { model.pick(it.window) }
        more()
    }

    /** Where an arrow key goes from here: a twentieth of the whole, or a tenth of a second where that is more. */
    private fun sought(by: Float): Float {
        val length = model.duration
        if (length <= 0f) return 0f
        return (model.position + by * maxOf(length / 20f, 0.1f)).mod(length)
    }

    private fun Div.header(narrow: Boolean) = div {
        if (narrow) row().itemsCenter().justifyBetween() else col()
        gap(12.px); px(20.px); pt(20.px); pb(if (narrow) 12.px else 16.px); flexNone()
        div {
            col(); gap(2.px); minW(0.px)
            text("Animation viewer") { size(20.px); weight(FontWeight.Medium); role(Role.Heading) }
            if (!narrow) caption("glTF, Lottie, GIF, WebP, APNG")
        }
        openButton { if (!narrow) wFull().justifyCenter() }
        if (!narrow) caption("or drop them onto the window")
    }

    private fun Div.section(title: String, items: List<ViewerItem>) {
        text(title) { size(13.px); weight(FontWeight.Medium); color(theme.palette.textMuted); px(8.px); pt(10.px); pb(4.px); role(Role.Heading) }
        for (item in items) entry(item)
    }

    private fun Div.entry(item: ViewerItem) = div {
        val palette = theme.palette
        val on = item === model.selected
        id((if (item.sample) "sample:" else "file:") + item.name)
        row(); itemsCenter(); gap(10.px); h(44.px); px(8.px); flexNone(); minW(0.px); cursorPointer()
        drop(if (on) palette.surface else Color.Transparent, 10f)
        border(1.px, if (on) palette.border else Color.Transparent)
        hover { bg(palette.surfaceHover) }
        focusable(); focusVisible { shadow(palette.focusRing, blur = 0.px, spread = 2.px) }
        role(Role.Button); label("${item.name}, ${item.kind}")
        onClick { model.select(item) }
        text(item.name) { flex1(); minW(0.px); size(14.px); ellipsis(); if (on) weight(FontWeight.Medium) }
        text(item.kind) { size(12.px); color(if (on) palette.accent else palette.textMuted) }
    }

    /** The name of what is shown and what it is made of, on the stage's upper edge. */
    private fun Div.caption() = div {
        val ink = inkOn(model.shownBackdrop(theme.isDark))
        absolute(); left(18.px); top(14.px); right(18.px); col(); gap(2.px)
        text(model.selected?.name ?: "Nothing open") { size(15.px); weight(FontWeight.Medium); color(ink); ellipsis() }
        val facts = if (model.content != null) model.facts else if (model.failure == null && model.selected != null) "Reading" else ""
        text(facts) { size(12.px); color(ink.withAlpha(0.7f)); ellipsis() }
    }

    /** What letting go does, over the stage while files are held over the window. */
    private fun Div.dropHint() = div {
        val palette = theme.palette
        id("drop-hint"); absolute(); inset(0.px); center(); drop(palette.window.withAlpha(0.8f), 18f); border(2.px, palette.accent)
        animate(if (filesOver) 1f else 0f, if (filesOver) 150 else 100) { t -> opacity(t); if (t == 0f) hidden() }
        div {
            col(); itemsCenter(); gap(4.px); px(24.px); py(18.px); drop(palette.surface, 16f); border(1.px, palette.border)
            text("Drop to open") { size(17.px); weight(FontWeight.Medium) }
            text("glTF, Lottie, GIF and WebP") { size(13.px); color(palette.textMuted) }
        }
    }

    /** Why a file is not shown, whole: what it says to do instead may take three lines. */
    private fun Div.failed(why: String) = div {
        val palette = theme.palette
        absolute(); inset(0.px); center(); p(20.px)
        div {
            id("failure"); col(); gap(14.px); maxW(440.px); p(20.px); drop(palette.surface, 16f); border(1.px, palette.border); shadowMd()
            animate(1f, 180, from = 0f) { t -> opacity(t) }
            text(why) { size(15.px) }
            div { row(); justifyEnd(); button("OK") { onClick { model.failure = null } } }
        }
    }

    private fun Div.player() = div {
        val palette = theme.palette
        id("player"); col(); gap(12.px); flexNone(); p(14.px); drop(palette.surface, 14f); border(1.px, palette.border)
        val moves = model.duration > 0f
        div {
            row(); itemsCenter(); gap(12.px)
            iconButton(if (model.playing && moves) AppIcons.Pause else AppIcons.Play, if (model.playing && moves) "Stop" else "Play", enabled = moves, filled = true) {
                id("play"); bg(if (moves) palette.accent else palette.track); textColor(if (moves) palette.onAccent else palette.textMuted)
                onClick { model.play(!model.playing) }
            }
            div { col(); flex1(); minW(0.px); child(timeline) }
        }
        val animations = (model.content as? ViewerContent.Model)?.model?.animations.orEmpty()
        if (animations.isNotEmpty()) options("Animation", "animations") {
            if (model.oneScene) option("All", model.animation == ViewerModel.ALL) { model.choose(ViewerModel.ALL) }
            animations.forEachIndexed { index, animation ->
                option(animation.name.ifEmpty { "Animation ${index + 1}" }, model.animation == index) { model.choose(index) }
            }
            option("At rest", model.animation == ViewerModel.NONE) { model.choose(ViewerModel.NONE) }
        }
        val cameras = model.cameras
        if (cameras.isNotEmpty()) options("Camera", "cameras") {
            option("Around it", model.seenThrough == ViewerModel.AROUND) { model.lookThrough(ViewerModel.AROUND) }
            cameras.forEachIndexed { index, camera ->
                option(camera.name.ifEmpty { "Camera ${index + 1}" }, model.seenThrough == index) { model.lookThrough(index) }
            }
        }
        div {
            row(); wrap(); gapY(12.px); gapX(20.px)
            options("Speed", "speeds") {
                for (speed in ViewerModel.SPEEDS) option(speedName(speed), model.speed == speed) { model.speed = speed }
            }
            options("Behind it", "backdrops") {
                val shown = model.shownBackdrop(theme.isDark)
                for (backdrop in Backdrop.entries) option(backdrop.title, shown == backdrop) { model.backdrop = backdrop }
            }
            if (model.is3D) options("View", "view") {
                option("Turn", model.turning) {
                    model.lookThrough(ViewerModel.AROUND)
                    model.turning = !model.turning
                }
                option("Ground", model.ground) { model.ground = !model.ground }
                if ((model.content as? ViewerContent.Model)?.model?.hasLights == true) {
                    option("Its light", model.ownLight) { model.ownLight = !model.ownLight }
                }
                option("Reset", false) { model.resetView() }
            } else options("View", "view") {
                option("Reset", false) { model.resetView() }
            }
        }
    }

    private fun Div.options(title: String, key: String, content: Div.() -> Unit) = div {
        id(key); row(); itemsCenter(); gap(6.px); minW(0.px); maxW(100.percent); overflowXScroll()
        text(title) { size(13.px); color(theme.palette.textMuted); pr(4.px); flexNone() }
        content()
    }

    private fun Div.option(name: String, on: Boolean, choose: () -> Unit) =
        chip(name, selected = on) { flexNone(); onClick { choose() } }

    private fun speedName(speed: Float): String = when (speed) {
        0.25f -> "¼×"
        0.5f -> "½×"
        else -> "${speed.toInt()}×"
    }

    private companion object {
        /** Below this width the list of files lies above the stage. */
        const val NARROW = 760f
        const val SIDE = 260f

        /** Below this height, on a phone on its side, the player stands beside the stage, if the window is wide enough for both. */
        const val LOW = 480f
        const val LOW_WIDTH = 560f
        const val PLAYER = 320f
    }
}

/** The backdrop shown: the one chosen, or the theme's own. */
internal fun ViewerModel.shownBackdrop(dark: Boolean): Backdrop = backdrop ?: if (dark) Backdrop.Dark else Backdrop.Light

private fun inkOn(backdrop: Backdrop): Color = if (backdrop == Backdrop.Dark) rgb(0xF2F2F0) else rgb(0x1A1A1A)

/** What the viewer shows, played, turned and zoomed; a view of its own, so that a drag renders only it. */
private class ViewerStage(private val model: ViewerModel) : View() {
    private var from: Point? = null

    // Where the last frame saw the model from: yaw, pitch, zoom and pan.
    private var lastSeenFrom = FloatArray(0)

    // Made for one model and kept while it is shown.
    private var posed: Model3D? = null
    private var pose: ModelPose? = null
    private var posedFor = ViewerModel.NONE
    private val room = FloatArray(6)
    private val box = FloatArray(6)
    private val placed = Transform3D()
    private var squares: Path? = null
    private var squaresOf = Size(0f, 0f)

    override fun render(): Element {
        val content = model.content
        val backdrop = model.shownBackdrop(theme.isDark)
        // Read here, so that a change of any of them draws the stage again.
        val yaw = model.yaw
        val pitch = model.pitch
        val zoom = model.zoom
        val panX = model.panX
        val panY = model.panY
        val ground = model.ground
        val turning = model.turning
        val ownLight = model.ownLight
        val through = model.cameras.getOrNull(model.seenThrough)
        val animation = model.animation
        val moves = model.duration > 0f && model.playing
        model.moved
        return div {
            id("stage"); sizeFull(); overflowHidden(); drop(18f); bg(fillOf(backdrop)); cursor(Cursor.Grab)
            role(Role.Image); label(model.selected?.let { "${it.name}, ${it.kind}" } ?: "Nothing open")
            onMouseDown { from = it.position }
            onMouseMove { event ->
                val start = from
                if (!event.isDragging || start == null) return@onMouseMove
                val dx = event.position.x - start.x
                val dy = event.position.y - start.y
                from = event.position
                if (model.is3D && !event.modifiers.shift) model.orbit(dx, dy) else model.pan(dx, dy)
            }
            onMouseUp { from = null }
            onPressCancel { from = null }
            onScrollWheel(fingers = false) { event ->
                model.zoomBy(WHEEL.pow(-event.deltaY), event.position.x - event.bounds.x - event.bounds.width / 2f, event.position.y - event.bounds.y - event.bounds.height / 2f)
            }
            onPinch { event ->
                model.pan(event.panX, event.panY)
                model.zoomBy(event.scale, event.position.x - event.bounds.x - event.bounds.width / 2f, event.position.y - event.bounds.y - event.bounds.height / 2f)
            }
            onDoubleTap { model.resetView() }
            onClick { if (it.clickCount == 2) model.resetView() }
            canvas({ sizeFull() }) {
                if (backdrop == Backdrop.Squares) path(squaresFor(width, height), fill = rgb(0xD9D9D6))
                val seconds = model.secondsAt(frameTimeNanos)
                when (content) {
                    is ViewerContent.Model -> {
                        // A large model that moves takes a phone most of a frame as it is: what the
                        // sort gets wrong is put right once it stands.
                        val seenFrom = floatArrayOf(yaw, pitch, zoom, panX, panY)
                        val moved = moves || turning || !seenFrom.contentEquals(lastSeenFrom)
                        lastSeenFrom = seenFrom
                        val fine = !moved || content.model.triangleCount <= FINE_UP_TO
                        scene(content.model, yaw, pitch, zoom, animation, seconds, model.turnedAt(frameTimeNanos), ground, backdrop, panX, panY, fine, through, ownLight)
                        if (moves || turning) nextFrame() else if (!fine) nextFrame(SETTLED_AFTER)
                    }
                    is ViewerContent.Vector -> {
                        val box = placed(content.animation.width.toFloat(), content.animation.height.toFloat(), zoom, panX, panY)
                        lottie(content.animation, content.animation.frameAt((seconds * 1000f).toLong()), box.x, box.y, box.width, box.height)
                        if (moves) nextFrame(model.millisToNextFrame(content.animation, seconds))
                    }
                    is ViewerContent.Frames -> {
                        val shown = content.animation
                        val millis = (seconds * 1000f).toLong()
                        image(shown.frame(shown.frameAt(millis)), placed(shown.width.toFloat(), shown.height.toFloat(), zoom, panX, panY))
                        if (moves) nextFrame(model.millisToNextFrame(shown, seconds))
                    }
                    is ViewerContent.Still -> image(content.image, placed(content.image.width.toFloat(), content.image.height.toFloat(), zoom, panX, panY))
                    null -> {}
                }
            }
        }
    }

    /** Where a picture of [w] × [h] lies: as large as fits below the caption, zoomed and moved. */
    private fun PaintScope.placed(w: Float, h: Float, zoom: Float, panX: Float, panY: Float): Rect {
        val scale = min((width - 2 * MARGIN) / w, (height - 2 * TOP) / h).coerceAtLeast(0.01f) * zoom
        return Rect(width / 2f - w * scale / 2f + panX, height / 2f - h * scale / 2f + panY, w * scale, h * scale)
    }

    /**
     * Draws [shown] one unit large around the origin, whatever its own size is, so that the
     * camera and the ground are the same for a coin and a house.
     */
    private fun PaintScope.scene(
        shown: Model3D, yaw: Float, pitch: Float, zoom: Float, animation: Int, seconds: Float, turned: Float,
        ground: Boolean, backdrop: Backdrop, panX: Float, panY: Float, fine: Boolean, through: ModelCamera?, ownLight: Boolean,
    ) {
        if (posed !== shown || posedFor != animation) {
            if (posed !== shown) pose = shown.pose()
            posed = shown
            posedFor = animation
            measure(shown, pose!!, animation)
        }
        val pose = pose!!
        stand(shown, pose, animation, seconds)
        val sizeX = room[3] - room[0]
        val sizeY = room[4] - room[1]
        val sizeZ = room[5] - room[2]
        val radius = (sqrt(sizeX * sizeX + sizeY * sizeY + sizeZ * sizeZ) / 2f).takeIf { it > 0f } ?: 1f
        val scale = 1f / radius
        // Further away on a stage that is higher than wide, where the width is what it must fit.
        val distance = DISTANCE / zoom * maxOf(1f, height / width)
        // A pixel of the stage at the distance of the model's middle, by which a pan moves it.
        val pixel = 2f * distance * TAN_HALF_FIELD / height
        placed.reset().rotateY(turned).scale(scale)
            .translate(-(room[0] + room[3]) / 2f, -(room[1] + room[4]) / 2f, -(room[2] + room[5]) / 2f)
        val floor = -sizeY / 2f * scale
        val dark = backdrop == Backdrop.Dark
        val own = ownLight && shown.hasLights
        val light = if (dark) DarkLight(floor, own) else BrightLight(floor, own)
        val lighting = if (own) pose.lighting(light, placed) else light
        val camera = if (through != null) pose.camera(through, placed, aspect = width / height)
        else camera(yaw * RADIANS, pitch * RADIANS, distance, -panX * pixel, panY * pixel)
        val shadows = ground && shown.triangleCount <= SHADOWS_UP_TO
        scene3d(camera, lighting) {
            // Files bring parts that lie close together, a bottle in its holder.
            mendOverlaps = fine
            // Smooth edges on a large model that turns took a phone's battery nearly twice what stepped ones do.
            smoothEdges = fine
            if (ground) ground(if (dark) DarkGround else LightGround, Lift.reset().translate(0f, floor, 0f), lit = false)
            model(pose, placed, castsShadow = shadows)
        }
    }

    private fun stand(shown: Model3D, pose: ModelPose, animation: Int, seconds: Float) {
        pose.rest()
        when (animation) {
            ViewerModel.NONE -> {}
            ViewerModel.ALL -> for (one in shown.animations) pose.animate(one, seconds)
            else -> pose.animate(shown.animations[animation], seconds)
        }
    }

    /** Finds the [room] the model takes on its way through [animation], so that a jump stays in the picture. */
    private fun measure(shown: Model3D, pose: ModelPose, animation: Int) {
        for (i in 0 until 3) {
            room[i] = Float.MAX_VALUE
            room[i + 3] = -Float.MAX_VALUE
        }
        val length = model.duration
        val moments = if (length > 0f) MOMENTS else 1
        for (moment in 0 until moments) {
            stand(shown, pose, animation, length * moment / moments)
            if (!pose.bounds(box)) continue
            for (i in 0 until 3) {
                room[i] = min(room[i], box[i])
                room[i + 3] = maxOf(room[i + 3], box[i + 3])
            }
        }
        // Nothing to draw in any of them.
        if (room[0] > room[3]) room.fill(0f)
    }

    /** The camera [distance] away, turned by [yaw] and [pitch], and moved in its own picture by [right] and [up]. */
    private fun camera(yaw: Float, pitch: Float, distance: Float, right: Float, up: Float): Camera {
        val target = Point3D(cos(yaw) * right - sin(yaw) * sin(pitch) * up, cos(pitch) * up, -sin(yaw) * right - cos(yaw) * sin(pitch) * up)
        val position = Point3D(
            target.x + sin(yaw) * cos(pitch) * distance, target.y + sin(pitch) * distance, target.z + cos(yaw) * cos(pitch) * distance,
        )
        return Camera(position, target, FIELD, near = 0.02f, far = 200f)
    }

    private fun squaresFor(width: Float, height: Float): Path {
        squares?.let { if (squaresOf.width == width && squaresOf.height == height) return it }
        val path = Path()
        var row = 0
        while (row * SQUARE < height) {
            var x = if (row % 2 == 0) 0f else SQUARE
            val y = row * SQUARE
            while (x < width) {
                path.moveTo(x, y).lineTo(x + SQUARE, y).lineTo(x + SQUARE, y + SQUARE).lineTo(x, y + SQUARE).close()
                x += 2 * SQUARE
            }
            row++
        }
        squares = path
        squaresOf = Size(width, height)
        return path
    }

    private companion object {
        const val RADIANS = 0.017453292f
        const val FIELD = 32f
        const val TAN_HALF_FIELD = 0.28674538f

        /** From where a ball of radius 1 fills the field's height with some room. */
        const val DISTANCE = 4.1f

        /** What a pixel of the wheel's way zooms by. */
        const val WHEEL = 1.0022f

        const val MARGIN = 24f
        const val TOP = 56f
        const val SQUARE = 14f

        /** At how many moments of an animation a model is measured. */
        const val MOMENTS = 16

        /** Above this many triangles a model casts no shadow: its shadow costs as much as itself. */
        const val SHADOWS_UP_TO = 40_000

        /** The triangles up to which a model that moves has its overlaps mended and its edges smooth. */
        const val FINE_UP_TO = 10_000

        /** How long after the last drag or zoom a larger one counts as standing, in milliseconds. */
        const val SETTLED_AFTER = 120L

        /** Where the ground is this frame; one for all stages, which draw on one thread. */
        val Lift = Transform3D()

        val LightGround = ground(rgb(0xFFFFFF))
        val DarkGround = ground(rgb(0x4A5A66))

        fun fillOf(backdrop: Backdrop): Fill = when (backdrop) {
            Backdrop.Light -> linearGradient(90f, rgb(0xE9EDF0), rgb(0xCFD8DC))
            Backdrop.Dark -> linearGradient(90f, rgb(0x20262B), rgb(0x343F47))
            Backdrop.Squares -> rgb(0xF3F3F1)
        }

        // With the light of the file, [own], less of it is everywhere: it was set for a dim room.
        fun BrightLight(floor: Float, own: Boolean) = Lighting(
            direction = Point3D(-0.45f, 1f, 0.55f), color = rgb(0xC8C2B8), ambient = rgb(if (own) 0x4A4D54 else 0x70747E),
            shadows = CastShadows(Color(0x4A20303A), floor),
        )

        fun DarkLight(floor: Float, own: Boolean) = Lighting(
            direction = Point3D(-0.45f, 1f, 0.55f), color = rgb(0xC0BCB4), ambient = rgb(if (own) 0x353A44 else 0x5A6270),
            shadows = CastShadows(rgb(0x080C10).withAlpha(0.5f), floor),
        )

        /** A disc that fades out towards its rim, so that the ground ends nowhere. */
        fun ground(color: Color): Mesh = Mesh().apply {
            val rings = floatArrayOf(0f, 0.9f, 1.8f, 2.6f)
            val alphas = floatArrayOf(0.55f, 0.4f, 0.15f, 0f)
            for (ring in rings.indices) for (i in 0 until AROUND) {
                val angle = i * 2f * kotlin.math.PI.toFloat() / AROUND
                vertex(cos(angle) * rings[ring], 0f, -sin(angle) * rings[ring], 0f, 1f, 0f, color.withAlpha(alphas[ring]))
            }
            for (ring in 0 until rings.size - 1) for (i in 0 until AROUND) {
                val a = ring * AROUND + i
                val b = ring * AROUND + (i + 1) % AROUND
                if (ring > 0) triangle(a, a + AROUND, b)
                triangle(b, a + AROUND, b + AROUND)
            }
        }

        private const val AROUND = 48
    }
}

/** The time under the picture: how far it is, drawn anew while it plays; a press or a drag goes elsewhere. */
private class ViewerTimeline(private val model: ViewerModel) : View() {
    override fun render(): Element {
        val length = model.duration
        val playing = model.playing && length > 0f
        val palette = theme.palette
        model.moved
        fun seekTo(event: MouseEvent) {
            val room = event.bounds.width - TIME
            if (room > 0f) model.seek(event.localPosition.x / room * length)
        }
        return div {
            id("timeline"); h(32.px); wFull(); if (length > 0f) cursorPointer()
            onMouseDown { seekTo(it) }
            onMouseMove { if (it.isDragging) seekTo(it) }
            canvas({ sizeFull() }) {
                val seconds = model.secondsAt(frameTimeNanos)
                val room = width - TIME
                if (room < KNOB * 2f) return@canvas // a window too narrow for a track
                val middle = height / 2f
                val at = if (length > 0f) seconds / length * room else 0f
                quad(Rect(0f, middle - 2f, room, 4f), palette.track, radius = 2f)
                if (length > 0f) {
                    quad(Rect(0f, middle - 2f, at, 4f), palette.accent, radius = 2f)
                    circle(at.coerceIn(KNOB, room - KNOB), middle, KNOB, palette.accent)
                }
                val time = if (length > 0f) "${tenths(seconds)} / ${tenths(length)} s" else "Stands still"
                text(time, room + 14f, middle - 8f, textStyle.copy(fontSize = 13f, color = palette.textMuted))
                // Thirty times a second is enough for a mark that creeps. Beside a flat picture it
                // moves with that, in the same frames: the window draws none for the mark alone.
                // Only one that changes seldom would have it jump.
                val shown = model.content
                if (playing) nextFrame(
                    when {
                        shown is ViewerContent.Vector -> model.millisToNextFrame(shown.animation, seconds)
                        shown is ViewerContent.Frames && shown.animation.durationMillis / shown.animation.frameCount <= SELDOM ->
                            model.millisToNextFrame(shown.animation, seconds)
                        else -> 33L
                    },
                )
            }
        }
    }

    private companion object {
        /** The room for the time at the right. */
        const val TIME = 108f

        /** Above this many milliseconds a picture the mark does not wait for the next one. */
        const val SELDOM = 100L

        /** Half as wide as the mark on the track. */
        const val KNOB = 7f

        fun tenths(seconds: Float): String {
            val tenths = (seconds * 10f + 0.0001f).toInt()
            return "${tenths / 10}.${tenths % 10}"
        }
    }
}
