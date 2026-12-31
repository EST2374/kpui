package dev.kpui.examples.apps.camera

import dev.kpui.*
import dev.kpui.examples.apps.Follows
import dev.kpui.examples.apps.AppLook
import dev.kpui.examples.apps.AppThemes
import dev.kpui.examples.apps.FeedbackButton
import dev.kpui.examples.apps.KpuiGreen
import dev.kpui.examples.apps.drop
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

private val White = Color.White
private val Dim = rgba(255, 255, 255, 0.7f)
private val Chip = rgba(255, 255, 255, 0.14f)

// The ground of what floats over the picture: a white sign on it has more than 3.5 to 1 over a
// white wall, and the picture still shows through.
private val Shade = rgba(0, 0, 0, 0.5f)

// Under small letters and numbers, darker than [Shade]: they are read outdoors, over a bright picture.
private val StepsShade = rgba(0, 0, 0, 0.6f)
private val Accent get() = AppLook.color?.dark ?: KpuiGreen.Dark

/** Text on [Accent], which is light enough to need dark type (6.9:1). */
private val OnAccent get() = AppLook.color?.onDark ?: KpuiGreen.OnDark
private val Sun = rgb(0xF2C14E)
private val Record = rgb(0xE5484D)

/** The camera's theme: dark whatever the system says, as a viewfinder is. */
fun cameraThemes(): Themes = AppThemes(
    light = Theme.dark().withAccent(KpuiGreen.Dark, onAccent = KpuiGreen.OnDark),
    dark = Theme.dark().withAccent(KpuiGreen.Dark, onAccent = KpuiGreen.OnDark),
    follows = Follows.ShapeAndColour,
    mode = ThemeMode.Dark,
)

/** The camera's glyphs, outlines on a 24-unit grid. */
object CameraIcons {
    const val Flash = "M13 2.5 5.5 13.5h5.5L10 21.5l8.5-11.5H13z"
    const val FlashOff = "M13 2.5 5.5 13.5h5.5L10 21.5l8.5-11.5H13zM3.5 3.5l17 17"
    const val Timer = "M12 7.5a6.5 6.5 0 1 1 0 13 6.5 6.5 0 0 1 0-13zM12 10.5V14l2 1.5M10 3h4"
    const val Grid = "M4 4h16v16H4zM9.33 4v16M14.67 4v16M4 9.33h16M4 14.67h16"
    const val Switch = "M4 12a8 8 0 0 1 13.7-5.6L20 8.5M20 4v4.5h-4.5M20 12a8 8 0 0 1-13.7 5.6L4 15.5M4 20v-4.5h4.5"
    const val Sound = "M4 9.5h3.5L12 5.5v13l-4.5-4H4zM15.5 9a4 4 0 0 1 0 6M18 6.5a7.5 7.5 0 0 1 0 11"
    const val SoundOff = "M4 9.5h3.5L12 5.5v13l-4.5-4H4zM15.5 9.5l5 5M20.5 9.5l-5 5"
    const val Qr = "M4 4h6v6H4zM14 4h6v6h-6zM4 14h6v6H4zM14 14h2.5v2.5H14zM17.5 17.5H20V20h-2.5zM14 20h2M20 14v2"
    const val Close = "M6 6l12 12M18 6 6 18"
    const val Camera = "M4 8h3.5l1.5-2.5h6L16.5 8H20v11H4zM12 10.5a3.5 3.5 0 1 1 0 7 3.5 3.5 0 0 1 0-7z"
    const val Light = "M9 3h6v4l-1.5 2.5V21h-3V9.5L9 7zM12 12.5v2"
    const val LightOff = "M9 3h6v4l-1.5 2.5V21h-3V9.5L9 7zM4 4l16 16"
    const val Exposure = "M12 8.5a3.5 3.5 0 1 1 0 7 3.5 3.5 0 0 1 0-7zM12 3v2.5M12 18.5V21M3 12h2.5M18.5 12H21M5.6 5.6l1.8 1.8M16.6 16.6l1.8 1.8M5.6 18.4l1.8-1.8M16.6 7.4l1.8-1.8"
    const val Play = "M9 7v10l8-5z"
    const val Pause = "M9 6v12M15 6v12"
}

/**
 * The camera's screen (APPS-ROADMAP.md, W6): the preview fills the window, behind the phone's
 * bars too, and everything else floats over it (K12 lets it lie on the picture): the settings at
 * the top, the zoom steps, photo or video and the shutter at the foot, the grid and its level,
 * the focus ring and its exposure slider. A swipe across the preview changes between photo and
 * video, one up or down turns to the other camera, as on Samsung's.
 *
 * A window is longer than the camera's picture, which therefore covers it and loses something at
 * its sides. The photo keeps the whole picture.
 */
class CameraView(val model: CameraModel, val themes: Themes = cameraThemes()) : View() {
    // Wishes and bugs, as an issue of the project (Feedback.kt).
    private val feedback = FeedbackButton("Camera", look = { textColor(Color.White) })

    // The level reads the phone's turn, which changes many times a second: a view of its own,
    // so that only it is rendered again.
    private val level = LevelView(model)

    // The exposure when a drag on the slider began; not state, as nothing on screen shows it.
    private var dragFromExposure = 0f

    override fun render(): Element = surface(themes) {
        col(); bg(Color.Black)
        // Nobody touches the phone while it films or counts down, and the screen going dark would
        // send the app away, which ends the video.
        if (model.recording || model.countdown != null) keepScreenOn()
        val pending = model.pending
        when (val status = model.status) {
            is CameraState.NoAccess -> noAccess(status.forGood)
            is CameraState.Failed -> notice(status.reason)
            else -> if (pending != null) review(pending) else camera(status as? CameraState.Ready)
        }
    }

    private fun Div.camera(ready: CameraState.Ready?) {
        val info = ready?.info
        val size = windowSize()
        val safe = SystemAppearance.safeArea
        val content = contentSize()
        val low = content.height < LOW && content.width > content.height
        val modes = !model.request
        val aspect = info?.aspect ?: (4f / 3f)
        // What the controls leave free of the picture, for what is laid over it.
        val free = if (low) {
            Edges(safe.top + EDGE, safe.right + CONTROLS, safe.bottom + EDGE, safe.left + SIDE)
        } else {
            Edges(safe.top + TOP_BAR + 8f, safe.right, safe.bottom + CONTROLS + (if (modes) MODES else 0f), safe.left)
        }
        div {
            // Out behind the phone's bars, which the surface's padding keeps clear.
            relative(); flex1(); minH(0.px)
            mt((-safe.top).px); mr((-safe.right).px); mb((-safe.bottom).px); ml((-safe.left).px)
            // The picture lies on its side as the phone does.
            preview(ready, Framing.of(size.width, size.height, if (low) 1 / aspect else aspect), free)
            barShade(safe.top, atTop = true)
            barShade(safe.bottom, atTop = false)
            if (low) {
                // Everything beside the middle of the picture.
                div {
                    absolute(); left(safe.left.px); top(safe.top.px); h(content.height.px); w(SIDE.px)
                    col(); itemsCenter(); justifyCenter(); gap(8.px)
                    topBar(info, low = true)
                    if (modes) modeBar(low = true)
                }
                div { absolute(); right(safe.right.px); top(safe.top.px); h(content.height.px); col(); controls(info, low = true) }
            } else {
                div { absolute(); left(safe.left.px); right(safe.right.px); top(safe.top.px); row(); justifyCenter(); topBar(info) }
                div {
                    absolute(); left(safe.left.px); right(safe.right.px); bottom(safe.bottom.px); col()
                    if (modes) modeBar()
                    controls(info)
                }
            }
        }
    }

    /**
     * A breath of shade behind one of the phone's bars, [bar] high, whose clock and signs are
     * white here whatever the camera sees. Long and soft, so that it has no edge.
     */
    private fun Div.barShade(bar: Float, atTop: Boolean) {
        if (bar <= 0f) return
        div {
            absolute(); left(0.px); right(0.px); h((bar + SHADE_TAIL).px)
            if (atTop) top(0.px) else bottom(0.px)
            val stops = Array(9) { i ->
                val t = i / 8f
                val from = if (atTop) t else 1 - t
                t to Color.Black.withAlpha(BAR_SHADE * (1 - from * from * (3 - 2 * from)))
            }
            bg(linearGradient(90f, *stops))
        }
    }

    /** What the camera sees, over the whole window, with all that lies on it inside of [free]. */
    private fun Div.preview(ready: CameraState.Ready?, picture: Framing, free: Edges) {
        div {
            id("preview"); absolute(); inset(0.px); overflowHidden()
            onDrag { drag ->
                if (drag.phase != GesturePhase.End || drag.cancelled) return@onDrag
                // A short flick counts too, by its speed.
                val across = abs(drag.movedX) > SWIPE || abs(drag.velocityX) > FLICK
                val along = abs(drag.movedY) > SWIPE || abs(drag.velocityY) > FLICK
                if (abs(drag.movedX) >= abs(drag.movedY)) {
                    // Content follows the finger: a swipe to the left brings the mode on the right.
                    if (across) model.swipeMode(next = drag.movedX < 0)
                } else if (along) {
                    model.switchSide()
                }
            }
            onClick { event ->
                val b = event.bounds
                model.focusAt((event.position.x - b.x - picture.x) / picture.width, (event.position.y - b.y - picture.y) / picture.height)
            }
            onPinch { event -> if (event.phase == GesturePhase.Move) model.zoomTo(model.zoom * event.scale) }
            platformView(model.hardware.previewKey) {
                absolute(); left(picture.x.px); top(picture.y.px); w(picture.width.px); h(picture.height.px)
                // What shows where the platform has no camera: the desktop and the tests.
                bg(linearGradient(90f, rgb(0x5E7C8A), rgb(0x2F3B2F)))
                col(); center()
                if (ready == null) text("Opening the camera…") { color(Dim) }
            }
            if (model.grid) {
                gridLines(picture.windowWidth)
                child(level)
            }
            model.focusPoint?.let { (x, y) ->
                val ringX = picture.x + x * picture.width
                val ringY = picture.y + y * picture.height
                div {
                    id("focus-ring"); absolute(); size(FOCUS_RING.px); roundedFull(); border(1.5f.px, Sun)
                    left((ringX - FOCUS_RING / 2).px); top((ringY - FOCUS_RING / 2).px)
                }
                if (model.canExpose) exposureSlider(ringX, ringY, picture, free)
            }
            if (model.focusPoint == null && model.exposure != 0f) exposureBadge(free)
            model.countdown?.let { left ->
                div {
                    absolute(); inset(0.px); col(); center()
                    text("$left") { size(120.px); weight(FontWeight.Light); color(White) }
                }
            }
            model.message?.let { said ->
                div {
                    absolute(); left(free.left.px); right(free.right.px); top((free.top + 8).px); row(); justifyCenter()
                    div {
                        px(16.px); py(8.px); drop(18f); bg(Shade)
                        text(said) { size(14.px); color(White) }
                    }
                }
            }
            val steps = model.zoomSteps()
            if (steps.isNotEmpty()) zoomSteps(steps, free)
            model.code?.let { codeChip(it, free, raised = steps.isNotEmpty()) }
        }
    }

    /**
     * The exposure beside the focus ring, as on phones' cameras: a sun on a line, dragged up
     * for brighter, down for darker. It sits on the ring's right, or its left near the edge.
     */
    private fun Div.exposureSlider(ringX: Float, ringY: Float, picture: Framing, free: Edges) {
        val info = (model.status as? CameraState.Ready)?.info ?: return
        val onLeft = ringX + FOCUS_RING / 2 + SLIDER_WIDTH > picture.windowWidth - free.right
        val sliderX = if (onLeft) ringX - FOCUS_RING / 2 - SLIDER_WIDTH else ringX + FOCUS_RING / 2
        // Between the controls, also for a ring near one of the window's ends.
        val sliderY = (ringY - SLIDER_HEIGHT / 2).coerceIn(free.top, (picture.windowHeight - free.bottom - SLIDER_HEIGHT).coerceAtLeast(free.top))
        val range = info.maxExposure - info.minExposure
        // 0 at the bottom, 1 at the top.
        val at = (model.exposure - info.minExposure) / range
        div {
            id("exposure"); absolute(); left(sliderX.px); top(sliderY.px); w(SLIDER_WIDTH.px); h(SLIDER_HEIGHT.px)
            role(Role.Slider); label("Exposure")
            onDrag { drag ->
                if (drag.phase == GesturePhase.Start) dragFromExposure = model.exposure
                model.exposeTo(dragFromExposure - drag.movedY / (SLIDER_HEIGHT - SUN) * range)
            }
            // A tap on it is not one on the preview, which would move the focus.
            onClick { }
            // The line, with a gap where the sun is.
            div { absolute(); left((SLIDER_WIDTH / 2 - 0.75f).px); top(0.px); bottom(0.px); w(1.5f.px); bg(Sun.withAlpha(0.6f)) }
            div {
                absolute(); left(((SLIDER_WIDTH - SUN) / 2).px); top(((1 - at) * (SLIDER_HEIGHT - SUN)).px); size(SUN.px)
                row(); center(); roundedFull(); bg(Shade)
                icon(CameraIcons.Exposure) { size(20.px); stroke(1.6f); color(Sun) }
            }
            if (model.exposure != 0f) {
                text(exposureLabel(model.exposure)) {
                    absolute(); top(((1 - at) * (SLIDER_HEIGHT - SUN) + SUN / 2 - 8).px)
                    if (onLeft) right((SLIDER_WIDTH - 4).px) else left((SLIDER_WIDTH - 4).px)
                    size(12.px); weight(FontWeight.SemiBold); color(Sun)
                }
            }
        }
    }

    /** The exposure the slider left, once the ring is gone: a tap gives the camera's own back. */
    private fun Div.exposureBadge(free: Edges) {
        div {
            id("exposure-reset"); absolute(); left((free.left + 12).px); top((free.top + 8).px); row(); itemsCenter(); gap(4.px)
            px(10.px); py(6.px); drop(16f); bg(Shade); cursorPointer()
            role(Role.Button); label("Reset exposure")
            onClick { model.exposeTo(0f) }
            icon(CameraIcons.Exposure) { size(16.px); stroke(1.6f); color(Sun) }
            text(exposureLabel(model.exposure)) { size(12.px); weight(FontWeight.SemiBold); color(Sun) }
        }
    }

    /** Photo or video, under the preview, or one above the other beside a [low] one; hidden while filming. */
    private fun Div.modeBar(low: Boolean = false) {
        div {
            if (low) col() else row().h(MODES.px)
            justifyCenter(); itemsCenter(); flexNone()
            if (model.recording) return@div
            div {
                if (low) col() else row(); drop(20f)
                p(4.px); gap(4.px); bg(StepsShade); occlude()
                for (mode in CaptureMode.entries) {
                    val on = mode == model.mode
                    div {
                        id("mode-${mode.name.lowercase()}"); h(32.px); px(14.px); row(); center(); drop(16f); cursorPointer()
                        role(Role.Button); label(mode.label); selected(on)
                        if (on) bg(Chip)
                        onClick { model.switchMode(mode) }
                        text(mode.label.uppercase()) { size(13.px); weight(FontWeight.SemiBold); color(if (on) Sun else White) }
                    }
                }
            }
        }
    }

    /** The camera's switches on one ground over the picture, or two by two at the side of a [low] window. */
    private fun Div.topBar(info: CameraInfo?, low: Boolean = false) {
        div {
            row(); itemsCenter(); flexNone()
            if (low) wrap().justifyCenter().w((2 * BUTTON).px) else justifyAround().flex1().minW(0.px).maxW(TOP_WIDTH.px).h(BUTTON.px).mx(EDGE.px).mt(8.px)
            if (model.recording) {
                recordingTime()
                return@div
            }
            drop(BUTTON / 2f); bg(Shade); occlude()
            val video = model.mode == CaptureMode.Video
            if (info?.hasFlash != false && video) {
                val on = model.light
                barButton("flash", if (on) CameraIcons.Light else CameraIcons.LightOff, if (on) "Light on" else "Light off", lit = on) { model.nextFlash() }
            } else if (info?.hasFlash != false) {
                val icon = if (model.flash == Flash.Off) CameraIcons.FlashOff else CameraIcons.Flash
                barButton("flash", icon, model.flash.label, badge = if (model.flash == Flash.Auto) "A" else null, lit = model.flash == Flash.On) { model.nextFlash() }
            }
            barButton("timer", CameraIcons.Timer, model.timer.label, badge = if (model.timer.seconds > 0) "${model.timer.seconds}" else null, lit = model.timer != SelfTimer.Off) { model.nextTimer() }
            barButton("scan", CameraIcons.Qr, if (model.scanning) "Stop scanning QR codes" else "Scan QR codes", lit = model.scanning) { model.toggleScanning() }
            barButton("grid", CameraIcons.Grid, if (model.grid) "Hide grid" else "Show grid", lit = model.grid) { model.toggleGrid() }
            val on = model.soundOn
            barButton("sound", if (on) CameraIcons.Sound else CameraIcons.SoundOff, if (on) "Turn shutter sound off" else "Turn shutter sound on") { model.toggleSound() }
            child(feedback)
        }
    }

    /**
     * The video's length while it is recorded, with a red dot, as on every camera; held, it says
     * so, and with an end set by the app that asked, that stands beside it.
     */
    private fun Div.recordingTime() {
        val held = model.paused
        val most = model.limits.seconds
        div {
            id("recording"); row(); itemsCenter(); gap(8.px); px(14.px); py(6.px); drop(16f); bg(Shade)
            if (held) icon(CameraIcons.Pause) { size(14.px); stroke(3f); color(White) } else div { size(10.px); roundedFull(); bg(Record) }
            text(clock(model.recordedSeconds)) { size(16.px); weight(FontWeight.Medium); color(White) }
            if (most != null) text("of ${clock(most)}") { size(14.px); color(Dim) }
            if (held) text("Paused") { size(14.px); color(Dim) }
        }
    }

    private fun Div.barButton(key: String, path: String, name: String, badge: String? = null, lit: Boolean = false, onTap: () -> Unit) {
        div {
            id(key); size(BUTTON.px); row(); center(); roundedFull(); cursorPointer(); relative(); flexNone()
            role(Role.Button); label(name)
            active { bg(Chip) }
            onClick { onTap() }
            icon(path) { size(24.px); stroke(1.8f); color(if (lit) Sun else White) }
            if (badge != null) {
                text(badge) { absolute(); right(4.px); bottom(6.px); size(11.px); weight(FontWeight.Bold); color(if (lit) Sun else White) }
            }
        }
    }

    /** The QR code in the picture: what it holds, and a button that opens or copies it. */
    private fun Div.codeChip(code: ScannedCode, free: Edges, raised: Boolean) {
        div {
            absolute(); left((free.left + 16).px); right((free.right + 16).px); bottom((free.bottom + if (raised) 64 else 8).px); row(); justifyCenter()
            div {
                id("code"); row(); itemsCenter(); gap(10.px); pl(14.px); pr(6.px); py(6.px); drop(20f); bg(Shade.withAlpha(0.7f))
                maxW(420.px); minW(0.px); shrink(); cursorPointer()
                // The whole chip does what its button says: a thumb that aims at it while the
                // phone shakes should not have to hit the button.
                onClick { event -> model.useCode()?.let { event.window.clipboardText = it } }
                icon(CameraIcons.Qr) { size(22.px); stroke(1.8f); color(Sun); flexNone() }
                div {
                    col(); minW(0.px); shrink()
                    text(code.title) { size(12.px); color(Dim) }
                    text(code.detail) { size(15.px); color(White); weight(FontWeight.Medium); ellipsis() }
                }
                div {
                    id("use-code"); row(); center(); h(40.px); px(16.px); drop(20f); bg(Accent); cursorPointer(); flexNone()
                    role(Role.Button); label(code.action.label)
                    active { opacity(0.85f) }
                    onClick { event -> model.useCode()?.let { event.window.clipboardText = it } }
                    text(code.action.label) { size(14.px); color(OnAccent); weight(FontWeight.Medium) }
                }
                div {
                    id("dismiss-code"); size(40.px); row(); center(); roundedFull(); cursorPointer(); flexNone()
                    role(Role.Button); label("Dismiss")
                    active { bg(Chip) }
                    onClick { model.dismissCode() }
                    icon(CameraIcons.Close) { size(18.px); stroke(2f); color(Dim) }
                }
            }
        }
    }

    private fun Div.gridLines(width: Float) {
        for (third in 1..2) {
            val at = third / 3f
            div { absolute(); top(0.px); bottom(0.px); w(1.px); left((at * width).px); bg(Dim.withAlpha(0.35f)) }
        }
        div {
            absolute(); inset(0.px); col()
            div { flex1() }
            div { h(1.px); bg(Dim.withAlpha(0.35f)) }
            div { flex1() }
            div { h(1.px); bg(Dim.withAlpha(0.35f)) }
            div { flex1() }
        }
    }

    private fun Div.zoomSteps(steps: List<Float>, free: Edges) {
        // The step the zoom is at or past shows the zoom itself: "2.4×".
        val current = steps.lastOrNull { model.zoom >= it - 0.01f } ?: steps.first()
        div {
            absolute(); left(free.left.px); right(free.right.px); bottom((free.bottom + 8).px); row(); justifyCenter()
            div {
                row(); gap(6.px); p(4.px); drop(24f); bg(StepsShade)
                for (step in steps) {
                    val on = step == current
                    div {
                        id("zoom-${label(step)}"); size(40.px); drop(20f); row(); center(); cursorPointer()
                        role(Role.Button); label("Zoom ${label(step)}")
                        if (on) bg(Chip)
                        onClick { model.zoomTo(step) }
                        text(if (on) "${label(model.zoom)}×" else label(step)) {
                            size(13.px); weight(if (on) FontWeight.SemiBold else FontWeight.Medium)
                            color(if (on) Sun else White)
                        }
                    }
                }
            }
        }
    }

    /** The last photo, the shutter and the other side, in a row or one below the other beside a [low] preview. */
    private fun Div.controls(info: CameraInfo?, low: Boolean = false) {
        div {
            if (low) col().w(CONTROLS.px).hFull().py(EDGE.px) else row().h(CONTROLS.px).px(32.px)
            itemsCenter(); justifyBetween(); flexNone()
            // While filming, the gallery and the other camera would end the video: their places
            // hold what one wants then.
            if (model.recording) {
                snapButton()
                shutterButton()
                pauseButton()
                return@div
            }
            val last = model.last
            div {
                id("last-photo"); size(56.px); roundedFull(); overflowHidden(); flexNone(); bg(Shade); cursorPointer(); relative()
                role(Role.Button); label(if (last != null) "Open the last photo" else "Open the gallery")
                border(2.px, White.withAlpha(0.8f))
                onClick { model.openLast() }
                if (last != null) {
                    val picture = last.picture
                    if (picture != null) img(picture) { sizeFull(); fit(ObjectFit.Cover) }
                    if (last.video) {
                        div {
                            absolute(); inset(0.px); row(); center()
                            icon(CameraIcons.Play) { size(22.px); color(White) }
                        }
                    }
                }
            }
            shutterButton()
            div {
                id("switch-camera"); size(56.px); roundedFull(); row(); center(); flexNone(); bg(Shade); cursorPointer()
                role(Role.Button); label("Switch camera")
                if (info?.hasOtherSide != true) opacity(0.3f) else onClick { model.switchSide() }
                active { bg(White.withAlpha(0.25f)) }
                icon(CameraIcons.Switch) { size(26.px); stroke(1.8f); color(White) }
            }
        }
    }

    /** A photo while the video goes on; an empty place where the camera cannot. */
    private fun Div.snapButton() {
        div {
            size(56.px); flexNone()
            if (!model.canSnap) return@div
            id("snap"); roundedFull(); row(); center(); bg(Shade); border(3.px, White); cursorPointer()
            role(Role.Button); label("Take a photo while recording")
            onClick { model.snap() }
            div {
                size(42.px); roundedFull(); bg(if (model.snapping) White.withAlpha(0.5f) else White)
                active { size(36.px) }
            }
        }
    }

    /** Holds the video, or goes on with it. */
    private fun Div.pauseButton() {
        val held = model.paused
        div {
            id("pause-video"); size(56.px); roundedFull(); row(); center(); flexNone(); bg(Shade); cursorPointer()
            role(Role.Button); label(if (held) "Resume recording" else "Pause recording")
            onClick { model.togglePause() }
            active { bg(White.withAlpha(0.25f)) }
            // Going on is recording again: the dot of a camera, not the arrow that plays.
            if (held) div { size(22.px); roundedFull(); bg(Record) } else icon(CameraIcons.Pause) { size(28.px); stroke(3.5f); color(White) }
        }
    }

    private fun Div.shutterButton() {
        val timing = model.countdown != null
        val video = model.mode == CaptureMode.Video
        val recording = model.recording
        div {
            id("shutter"); size(80.px); roundedFull(); row(); center(); flexNone(); cursorPointer()
            // White on a white wall without it.
            bg(Shade); border(4.px, White)
            role(Role.Button)
            label(
                when {
                    timing -> "Stop the timer"
                    recording -> "Stop recording"
                    video -> "Record a video"
                    else -> "Take a photo"
                },
            )
            onClick { model.shutter() }
            div {
                roundedFull(); flexNone()
                if (timing || recording) {
                    size(32.px); rounded(6.px); bg(if (recording) Record else rgb(0xD9534F))
                } else {
                    val fill = if (video) Record else White
                    size(64.px); bg(if (model.capturing) fill.withAlpha(0.5f) else fill)
                    active { size(56.px) }
                }
            }
        }
    }

    private fun Div.review(shot: Shot) {
        div {
            relative(); flex1(); minH(0.px)
            val picture = shot.picture
            if (picture != null) img(picture) { absolute(); inset(0.px); fit(ObjectFit.Contain) }
            if (shot.video) {
                // A video for another app is in the cache, which has no thumbnail: its length.
                div {
                    absolute(); inset(0.px); col(); center(); gap(12.px)
                    icon(CameraIcons.Play) { size(72.px); color(White) }
                    val seconds = model.recordedSeconds
                    text("Video, ${seconds / 60}:${pad(seconds % 60)}") { size(16.px); color(Dim) }
                }
            }
        }
        div {
            row(); itemsCenter(); justifyBetween(); h(CONTROLS.px); flexNone(); px(24.px)
            pill("retake", "Retake", filled = false) { model.retake() }
            pill("use-photo", if (shot.video) "Use video" else "Use photo", filled = true) { model.usePending() }
        }
    }

    private fun Div.noAccess(forGood: Boolean) {
        div {
            col(); flex1(); center(); gap(16.px); px(32.px)
            icon(CameraIcons.Camera) { size(64.px); stroke(1.4f); color(Dim) }
            text("The camera needs your permission") { size(20.px); color(White); textCenter() }
            text(if (forGood) "Allow it in the app's settings." else "Photos are kept on the phone only.") { color(Dim); textCenter() }
            pill("allow-camera", if (forGood) "Open settings" else "Allow", filled = true) { model.askAgain() }
        }
    }

    private fun Div.notice(reason: String) {
        div {
            col(); flex1(); center(); gap(12.px); px(32.px)
            icon(CameraIcons.Camera) { size(64.px); stroke(1.4f); color(Dim) }
            text(reason) { color(White); textCenter() }
            div {
                col(); itemsCenter(); gap(12.px); mt(8.px)
                pill("camera-again", "Try again", filled = true) { model.tryAgain() }
                if (model.canStartOver) pill("camera-back", "Take photos with the back camera", filled = false) { model.startOver() }
            }
        }
    }

    private fun Div.pill(key: String, title: String, filled: Boolean, onTap: () -> Unit) {
        div {
            id(key); row(); center(); h(48.px); px(28.px); drop(24f); cursorPointer()
            role(Role.Button)
            bg(if (filled) Accent else Chip)
            active { opacity(0.85f) }
            onClick { onTap() }
            text(title) { color(if (filled) OnAccent else White); weight(FontWeight.Medium) }
        }
    }

    private companion object {
        const val TOP_BAR = 64f
        const val TOP_WIDTH = 440f
        const val CONTROLS = 120f
        const val MODES = 44f
        const val BUTTON = 48f

        // A window lower than this and wider than high, as a phone on its side, has the controls beside the picture.
        const val LOW = 480f
        const val SIDE = 128f
        const val EDGE = 12f
        const val FOCUS_RING = 72f
        const val SLIDER_WIDTH = 44f
        const val SLIDER_HEIGHT = 150f
        const val SUN = 32f

        // The shade behind the phone's bars: how much black, and how far past them it fades out.
        const val BAR_SHADE = 0.45f
        const val SHADE_TAIL = 40f

        /** How far a finger moves across the preview for a swipe, and how fast for a flick. */
        const val SWIPE = 60f
        const val FLICK = 600f

        fun pad(value: Int) = if (value < 10) "0$value" else "$value"

        /** A video's length: "01:05", with hours only once there are any. */
        fun clock(seconds: Int) = "${pad(seconds / 3600)}:${pad(seconds / 60 % 60)}:${pad(seconds % 60)}".removePrefix("00:")

        /** An exposure as the slider writes it: "+0.7", "-1.3". */
        fun exposureLabel(ev: Float): String {
            val tenths = (ev * 10).roundToInt()
            val sign = if (tenths > 0) "+" else "-"
            val whole = abs(tenths)
            return "$sign${whole / 10}.${whole % 10}"
        }

        /** A zoom as the buttons write it: "0.6", "1", "2.4". */
        fun label(zoom: Float): String {
            val tenths = (zoom * 10).roundToInt()
            return if (tenths % 10 == 0) "${tenths / 10}" else "${tenths / 10}.${tenths % 10}"
        }
    }
}

/**
 * Where the camera's picture lies in a window [windowWidth] by [windowHeight]: it covers the
 * window, keeps its shape and has its middle in the window's.
 */
internal class Framing private constructor(
    val windowWidth: Float, val windowHeight: Float,
    val x: Float, val y: Float, val width: Float, val height: Float,
) {
    companion object {
        /**
         * [aspect] is the picture's height over its width. A window of quite another shape, wide
         * where the picture is tall, would show less than half of it: there it is seen whole.
         */
        fun of(windowWidth: Float, windowHeight: Float, aspect: Float): Framing {
            val byWidth = windowWidth
            val byHeight = windowHeight / aspect
            val covering = maxOf(byWidth, byHeight)
            val within = minOf(byWidth, byHeight)
            val width = if (within < covering * LEAST_SHOWN) within else covering
            val height = width * aspect
            return Framing(windowWidth, windowHeight, (windowWidth - width) / 2, (windowHeight - height) / 2, width, height)
        }

        private const val LEAST_SHOWN = 0.5f
    }
}

/**
 * The level over the grid's middle, as on Samsung's camera: a line that stays with the
 * horizon as the phone turns, between two marks that stay with the phone; level within a
 * degree, it turns yellow and joins them. Nothing while the phone lies flat.
 */
class LevelView(val model: CameraModel) : View() {
    override fun render(): Element {
        val degrees = model.tilt
        return canvas({ absolute(); inset(0.px) }) {
            if (degrees == null) return@canvas
            // The side that is up: the phone's own upright, or one of its sides held landscape.
            val upright = (degrees + 45) / 90 * 90 % 360
            var off = degrees - upright
            if (off > 180) off -= 360
            val level = abs(off) <= 1
            val cx = width / 2
            val cy = height / 2
            // The horizon turns against the phone; in the window's coordinates (y down) a turn
            // to the left is a negative angle.
            val horizon = -degrees * PI.toFloat() / 180f
            val phone = -upright * PI.toFloat() / 180f
            val mark = if (level) Sun else White
            for (side in listOf(-1f, 1f)) {
                line(
                    Point(cx + side * MARK_FROM * cos(phone), cy + side * MARK_FROM * sin(phone)),
                    Point(cx + side * MARK_TO * cos(phone), cy + side * MARK_TO * sin(phone)),
                    mark, 2f,
                )
            }
            val reach = if (level) MARK_FROM else LINE
            line(
                Point(cx - reach * cos(horizon), cy - reach * sin(horizon)),
                Point(cx + reach * cos(horizon), cy + reach * sin(horizon)),
                mark, 2f,
            )
        }
    }

    private companion object {
        const val LINE = 44f
        const val MARK_FROM = 52f
        const val MARK_TO = 76f
    }
}
