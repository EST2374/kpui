package dev.kpui.examples.apps.camera

import dev.kpui.*
import dev.kpui.examples.apps.FeedbackButton
import kotlin.math.roundToInt

private val White = Color.White
private val Dim = rgba(255, 255, 255, 0.7f)
private val Chip = rgba(255, 255, 255, 0.14f)
private val Shade = rgba(0, 0, 0, 0.45f)
private val Accent = rgb(0x2E8B57)
private val Sun = rgb(0xF2C14E)

/** The camera's theme: dark whatever the system says, as a viewfinder is. */
fun cameraThemes(): Themes = Themes(
    light = Theme.dark().withAccent(Accent, onAccent = White),
    dark = Theme.dark().withAccent(Accent, onAccent = White),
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
}

/**
 * The camera's screen (APPS-ROADMAP.md, W6): the preview, with the grid, the focus ring, the
 * zoom steps and the self-timer's count over it (K12 lets them lie on the picture), settings
 * above it and the shutter below.
 */
class CameraView(val model: CameraModel, val themes: Themes = cameraThemes()) : View() {
    // Wishes and bugs, as an issue of the project (Feedback.kt).
    private val feedback = FeedbackButton("Camera", look = { textColor(Color.White) })

    override fun render(): Element = surface(themes) {
        // Black under the system bars; `surface` keeps the camera out of them.
        col(); bg(Color.Black)
        val pending = model.pending
        when (val status = model.status) {
            is CameraState.NoAccess -> noAccess(status.forGood)
            is CameraState.Failed -> notice(status.reason)
            else -> if (pending != null) review(pending) else camera(status as? CameraState.Ready)
        }
    }

    private fun Div.camera(ready: CameraState.Ready?) {
        val info = ready?.info
        topBar(info)
        val size = windowSize()
        // The preview as wide as the screen, as tall as its shape says, leaving room for the
        // shutter's row below.
        val aspect = info?.aspect ?: (4f / 3f)
        // The window less the system's bars, which `surface` leaves free.
        val safe = SystemAppearance.safeArea
        val room = size.width - safe.left - safe.right
        val previewHeight = minOf(room * aspect, size.height - safe.top - safe.bottom - CONTROLS - TOP_BAR).coerceAtLeast(120f)
        // Narrower where the height runs out, so that the picture keeps its shape.
        val width = previewHeight / aspect
        div {
            id("preview"); relative(); w(width.px); selfCenter(); h(previewHeight.px); flexNone(); overflowHidden()
            onClick { event ->
                val b = event.bounds
                model.focusAt((event.position.x - b.x) / b.width, (event.position.y - b.y) / b.height)
            }
            onPinch { event -> if (event.phase == GesturePhase.Move) model.zoomTo(model.zoom * event.scale) }
            platformView(model.hardware.previewKey) {
                absolute(); inset(0.px)
                // What shows where the platform has no camera: the desktop and the tests.
                bg(linearGradient(90f, rgb(0x5E7C8A), rgb(0x2F3B2F)))
                col(); center()
                if (ready == null) text("Opening the camera...") { color(Dim) }
            }
            if (model.grid) gridLines(width)
            model.focusPoint?.let { (x, y) ->
                div {
                    id("focus-ring"); absolute(); size(FOCUS_RING.px); roundedFull(); border(1.5f.px, Sun)
                    left((x * width - FOCUS_RING / 2).px); top((y * previewHeight - FOCUS_RING / 2).px)
                }
            }
            model.countdown?.let { left ->
                div {
                    absolute(); inset(0.px); col(); center()
                    text("$left") { size(120.px); weight(FontWeight.Light); color(White) }
                }
            }
            model.message?.let { said ->
                div {
                    absolute(); left(0.px); right(0.px); top(16.px); row(); justifyCenter()
                    div {
                        px(16.px); py(8.px); roundedFull(); bg(Shade)
                        text(said) { size(14.px); color(White) }
                    }
                }
            }
            val steps = model.zoomSteps()
            if (steps.isNotEmpty()) zoomSteps(steps)
            model.code?.let { codeChip(it, raised = steps.isNotEmpty()) }
        }
        div { flex1() }
        controls(info)
    }

    private fun Div.topBar(info: CameraInfo?) {
        div {
            row(); itemsCenter(); justifyAround(); h(TOP_BAR.px); flexNone(); px(16.px)
            if (info?.hasFlash != false) {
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

    private fun Div.barButton(key: String, path: String, name: String, badge: String? = null, lit: Boolean = false, onTap: () -> Unit) {
        div {
            id(key); size(48.px); row(); center(); roundedFull(); cursorPointer(); relative(); flexNone()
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
    private fun Div.codeChip(code: ScannedCode, raised: Boolean) {
        div {
            absolute(); left(16.px); right(16.px); bottom((if (raised) 72 else 16).px); row(); justifyCenter()
            div {
                id("code"); row(); itemsCenter(); gap(10.px); pl(14.px); pr(6.px); py(6.px); rounded(20.px); bg(Shade.withAlpha(0.7f))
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
                    id("use-code"); row(); center(); h(40.px); px(16.px); roundedFull(); bg(Accent); cursorPointer(); flexNone()
                    role(Role.Button); label(code.action.label)
                    active { opacity(0.85f) }
                    onClick { event -> model.useCode()?.let { event.window.clipboardText = it } }
                    text(code.action.label) { size(14.px); color(White); weight(FontWeight.Medium) }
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

    private fun Div.zoomSteps(steps: List<Float>) {
        // The step the zoom is at or past shows the zoom itself: "2.4×".
        val current = steps.lastOrNull { model.zoom >= it - 0.01f } ?: steps.first()
        div {
            absolute(); left(0.px); right(0.px); bottom(16.px); row(); justifyCenter()
            div {
                row(); gap(6.px); p(4.px); roundedFull(); bg(Shade)
                for (step in steps) {
                    val on = step == current
                    div {
                        id("zoom-${label(step)}"); size(40.px); roundedFull(); row(); center(); cursorPointer()
                        role(Role.Button); label("Zoom ${label(step)}")
                        if (on) bg(Chip)
                        onClick { model.zoomTo(step) }
                        text(if (on) "${label(model.zoom)}×" else label(step)) {
                            size(if (on) 13.px else 12.px); weight(if (on) FontWeight.SemiBold else FontWeight.Normal)
                            color(if (on) Sun else White)
                        }
                    }
                }
            }
        }
    }

    private fun Div.controls(info: CameraInfo?) {
        div {
            row(); itemsCenter(); justifyBetween(); h(CONTROLS.px); flexNone(); px(32.px)
            val last = model.last
            div {
                id("last-photo"); size(56.px); roundedFull(); overflowHidden(); flexNone(); bg(Chip); cursorPointer()
                role(Role.Button); label("Open the last photo")
                border(2.px, White.withAlpha(0.8f))
                if (last != null) {
                    onClick { model.openLast() }
                    val picture = last.picture
                    if (picture != null) img(picture) { sizeFull(); fit(ObjectFit.Cover) }
                }
            }
            shutterButton()
            div {
                id("switch-camera"); size(56.px); roundedFull(); row(); center(); flexNone(); bg(Chip); cursorPointer()
                role(Role.Button); label("Switch camera")
                if (info?.hasOtherSide != true) opacity(0.3f) else onClick { model.switchSide() }
                active { bg(White.withAlpha(0.25f)) }
                icon(CameraIcons.Switch) { size(26.px); stroke(1.8f); color(White) }
            }
        }
    }

    private fun Div.shutterButton() {
        val timing = model.countdown != null
        div {
            id("shutter"); size(80.px); roundedFull(); row(); center(); flexNone(); cursorPointer()
            border(4.px, White)
            role(Role.Button); label(if (timing) "Stop the timer" else "Take a photo")
            onClick { model.shutter() }
            div {
                roundedFull(); flexNone()
                if (timing) {
                    size(32.px); rounded(6.px); bg(rgb(0xD9534F))
                } else {
                    size(64.px); bg(if (model.capturing) White.withAlpha(0.5f) else White)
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
        }
        div {
            row(); itemsCenter(); justifyBetween(); h(CONTROLS.px); flexNone(); px(24.px)
            pill("retake", "Retake", filled = false) { model.retake() }
            pill("use-photo", "Use photo", filled = true) { model.usePending() }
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
        }
    }

    private fun Div.pill(key: String, title: String, filled: Boolean, onTap: () -> Unit) {
        div {
            id(key); row(); center(); h(48.px); px(28.px); roundedFull(); cursorPointer()
            role(Role.Button)
            bg(if (filled) Accent else Chip)
            active { opacity(0.85f) }
            onClick { onTap() }
            text(title) { color(White); weight(FontWeight.Medium) }
        }
    }

    private companion object {
        const val TOP_BAR = 64f
        const val CONTROLS = 120f
        const val FOCUS_RING = 72f

        /** A zoom as the buttons write it: "0.6", "1", "2.4". */
        fun label(zoom: Float): String {
            val tenths = (zoom * 10).roundToInt()
            return if (tenths % 10 == 0) "${tenths / 10}" else "${tenths / 10}.${tenths % 10}"
        }
    }
}
