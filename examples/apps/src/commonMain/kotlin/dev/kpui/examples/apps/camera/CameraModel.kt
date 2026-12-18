package dev.kpui.examples.apps.camera

import dev.kpui.Entity
import dev.kpui.ImageRequest
import dev.kpui.PermissionRequest
import dev.kpui.PermissionState
import dev.kpui.SettingsStore
import dev.kpui.examples.apps.PlatformAsker
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlin.math.roundToInt

/** Which way the camera looks. */
enum class Facing { Back, Front }

/** The flash for a photo: never, when the scene is dark, always. */
enum class Flash(val label: String) { Off("Flash off"), Auto("Flash auto"), On("Flash on") }

/** A wait between the shutter and the photo, for a picture one is in. */
enum class SelfTimer(val seconds: Int, val label: String) { Off(0, "Timer off"), Three(3, "3 seconds"), Ten(10, "10 seconds") }

/**
 * What a camera that opened can do: a camera facing the other way, a flash, its zoom from
 * [minZoom] to [maxZoom] (below 1 a wider lens), and its preview's shape upright,
 * [aspect] = height over width (4:3 sensors give 4/3).
 */
data class CameraInfo(
    val hasOtherSide: Boolean,
    val hasFlash: Boolean,
    val minZoom: Float,
    val maxZoom: Float,
    val aspect: Float = 4f / 3f,
)

/** A photo that was taken: [uri] names it for other apps, [picture] shows it. */
class Shot(val uri: String, val picture: ImageRequest?)

/** What the camera hardware tells the model, always on the UI thread. */
interface CameraListener {
    /** The camera is open and its preview runs. */
    fun opened(info: CameraInfo)

    /** The camera could not be opened or was lost (another app took it); [reason] says why. */
    fun failed(reason: String)

    /** A photo was taken and kept. */
    fun captured(shot: Shot)

    /** Taking a photo failed. */
    fun captureFailed()

    /**
     * The preview shows a QR code holding [text]; told again for every frame that shows it
     * while [CameraHardware.scanCodes] is on.
     */
    fun codeSeen(text: String) {}
}

/**
 * The camera of the platform. Android drives a Camera2 device into a `TextureView`, which the
 * view shows in the platform view [previewKey]; the desktop and the tests have [SampleCamera].
 */
interface CameraHardware {
    /** The key of the platform view the preview is drawn in. */
    val previewKey: Any

    /** Opens the camera facing [facing] and tells [listener] how it went; closes the one open. */
    fun open(facing: Facing, listener: CameraListener)

    /** Closes the camera: the app is in the background. */
    fun close()

    /** Sets the zoom, between [CameraInfo.minZoom] and [CameraInfo.maxZoom]. */
    fun zoom(ratio: Float)

    /** Focuses and meters on the point [x], [y] of the preview, each from 0 to 1. */
    fun focus(x: Float, y: Float)

    /**
     * Whether the law of the place wants every photo heard (Japan and Korea, for one): then
     * the shutter sounds whatever the camera's setting says.
     */
    val soundRequired: Boolean get() = false

    /**
     * Takes a photo with [flash], with the shutter's sound if [sound] (and the phone is not
     * silenced); the answer comes through the listener.
     */
    fun capture(flash: Flash, sound: Boolean)

    /** Looks for QR codes in the preview, or stops; the codes come through [CameraListener.codeSeen]. */
    fun scanCodes(on: Boolean) {}

    /** Opens [code] in the app that fits it: a link in the browser, a number in the dialer. */
    fun openCode(code: ScannedCode) {}

    /** Shows [shot] in the gallery. */
    fun review(shot: Shot) {}

    /** Hands [shot] to the app that asked for a photo, which ends the camera's part. */
    fun deliver(shot: Shot) {}
}

/** Where the camera stands. */
sealed class CameraState {
    /** Waiting for the permission or for the camera to open. */
    data object Opening : CameraState()

    /** The camera may not be used: the user said no. */
    data class NoAccess(val forGood: Boolean) : CameraState()

    /** The preview runs. */
    data class Ready(val info: CameraInfo) : CameraState()

    /** The camera could not be opened. */
    data class Failed(val reason: String) : CameraState()
}

/**
 * The camera app of APPS-ROADMAP.md (W6): a preview with a shutter, the front and back
 * cameras, the flash, a self-timer, zoom by pinch or by the steps of the lenses, a tap to
 * focus, a grid, and the last photo, which opens in the gallery. When another app asks for a
 * photo ([request]), the photo taken is shown to be kept or taken again.
 *
 * The flash, the timer, the grid and the side are kept in [settings]; the camera is opened in
 * [resume] and closed in [pause], as Android wants it given back while the app is away.
 */
class CameraModel(
    val hardware: CameraHardware,
    private val settings: SettingsStore = SettingsStore.inMemory(),
    private val asker: PlatformAsker? = null,
    /** Whether another app asked for one photo (`ACTION_IMAGE_CAPTURE`). */
    val request: Boolean = false,
) : Entity(), CameraListener {
    var status: CameraState by state(CameraState.Opening)
        private set

    var facing: Facing by state(if (settings[FACING] == Facing.Front.name) Facing.Front else Facing.Back)
        private set

    var flash: Flash by state(Flash.entries.firstOrNull { it.name == settings[FLASH] } ?: Flash.Auto)
        private set

    var timer: SelfTimer by state(SelfTimer.entries.firstOrNull { it.name == settings[TIMER] } ?: SelfTimer.Off)
        private set

    var grid: Boolean by state(settings.boolean(GRID) ?: false)
        private set

    /**
     * Whether a photo makes the shutter's sound: the owner's choice, kept. Where the law wants
     * the sound ([CameraHardware.soundRequired]) it sounds anyway.
     */
    var sound: Boolean by state(settings.boolean(SOUND) ?: true)
        private set

    /** Whether the next photo will sound: the setting, or the law. */
    val soundOn: Boolean get() = sound || hardware.soundRequired

    /** The zoom now, 1 for the main lens. */
    var zoom: Float by state(1f)
        private set

    /** The seconds the self-timer still waits, `null` when it does not run. */
    var countdown: Int? by state(null)
        private set

    /** Whether a photo is being taken: the shutter waits. */
    var capturing: Boolean by state(false)
        private set

    /** How many photos were taken since the app started; the screen blinks at each. */
    var shots: Int by state(0)
        private set

    /** The last photo taken, for the round picture beside the shutter. */
    var last: Shot? by state(null)
        private set

    /** The photo taken for the app that asked ([request]), to keep or to take again. */
    var pending: Shot? by state(null)
        private set

    /** Where the user tapped to focus last, from 0 to 1 over the preview, and how often. */
    var focusPoint: Pair<Float, Float>? by state(null)
        private set

    var focusTaps: Int by state(0)
        private set

    /**
     * Whether the camera looks for QR codes in the preview, as Samsung's does: on unless the
     * owner turned it off, kept.
     */
    var scanning: Boolean by state(settings.boolean(SCAN) ?: true)
        private set

    /** The QR code in the preview now, for the chip over it; `null` once none was seen for a moment. */
    var code: ScannedCode? by state(null)
        private set

    // The code the owner put away: it does not come back while it stays in the picture.
    private var dismissed: String? = null
    private var codeJob: Job? = null

    /** A short word the screen shows over the preview ("Could not take the photo"), or `null`. */
    var message: String? by state(null)
        private set

    private var timerJob: Job? = null
    private var visible = false

    /** The app is in front: asks for the camera where it must, and opens it. */
    fun resume() {
        visible = true
        val asker = asker
        if (asker == null) {
            open()
            return
        }
        launch {
            when (asker.ask(PermissionRequest(listOf(CAMERA), ask = status !is CameraState.NoAccess))[CAMERA]) {
                PermissionState.Granted -> if (visible) open()
                PermissionState.DeniedForGood -> status = CameraState.NoAccess(forGood = true)
                PermissionState.Denied -> if (status !is CameraState.NoAccess) status = CameraState.NoAccess(forGood = false)
            }
        }
    }

    /** The app went away: the camera is given back, and a running self-timer stops. */
    fun pause() {
        visible = false
        cancelTimer()
        codeJob?.cancel()
        codeJob = null
        code = null
        capturing = false
        hardware.close()
        if (status is CameraState.Ready) status = CameraState.Opening
    }

    /** Asks for the camera again after a refusal; for one for good, the app's page in the settings. */
    fun askAgain() {
        val asker = asker ?: return
        val forGood = (status as? CameraState.NoAccess)?.forGood == true
        launch {
            if (forGood) asker.openSettings()
            val answer = asker.ask(PermissionRequest(listOf(CAMERA), ask = !forGood))[CAMERA]
            if (answer == PermissionState.Granted) open() else status = CameraState.NoAccess(answer == PermissionState.DeniedForGood || forGood)
        }
    }

    private fun open() {
        status = CameraState.Opening
        hardware.open(facing, this)
    }

    override fun opened(info: CameraInfo) {
        status = CameraState.Ready(info)
        hardware.scanCodes(scanning && pending == null)
        zoom = 1f.coerceIn(info.minZoom, info.maxZoom)
        hardware.zoom(zoom)
    }

    override fun failed(reason: String) {
        cancelTimer()
        capturing = false
        status = CameraState.Failed(reason)
    }

    override fun captured(shot: Shot) {
        capturing = false
        if (request) {
            pending = shot
            code = null
            hardware.scanCodes(false)
        } else {
            last = shot
        }
    }

    override fun codeSeen(text: String) {
        if (!scanning || status !is CameraState.Ready || pending != null) return
        if (text == dismissed) {
            // Still in the picture: it stays away until it was out of sight for a moment.
            keepAway()
            return
        }
        dismissed = null
        val seen = ScannedCode.read(text)
        if (seen != code) code = seen
        codeJob?.cancel()
        codeJob = launch {
            delay(CODE_MILLIS)
            code = null
            codeJob = null
        }
    }

    private fun keepAway() {
        codeJob?.cancel()
        codeJob = launch {
            delay(CODE_MILLIS)
            dismissed = null
            codeJob = null
        }
    }

    /**
     * The chip's button: opens the code where it belongs, or hands back the text [copy] should
     * put on the clipboard (the view has the window's clipboard). The chip goes away.
     */
    fun useCode(): String? {
        val current = code ?: return null
        dismissCode()
        return when (current.action) {
            CodeAction.Open -> {
                hardware.openCode(current)
                null
            }
            CodeAction.Copy -> {
                say("Text copied")
                current.text
            }
            CodeAction.CopyPassword -> {
                say("Password copied")
                (current as? ScannedCode.Wifi)?.password
            }
        }
    }

    /** Puts the code's chip away; the same code does not show again while it stays in the picture. */
    fun dismissCode() {
        val current = code ?: return
        dismissed = current.text
        code = null
        keepAway()
    }

    /** Turns looking for QR codes off or on. */
    fun toggleScanning() {
        scanning = !scanning
        settings[SCAN] = scanning
        if (!scanning) {
            codeJob?.cancel()
            codeJob = null
            code = null
        }
        if (status is CameraState.Ready) hardware.scanCodes(scanning)
        say(if (scanning) "Scanning QR codes" else "QR codes are not scanned")
    }

    override fun captureFailed() {
        capturing = false
        say("Could not take the photo")
    }

    /** The shutter: a photo now, or after the self-timer. A second press stops the timer. */
    fun shutter() {
        if (status !is CameraState.Ready || capturing || pending != null) return
        if (timerJob != null) {
            cancelTimer()
            return
        }
        if (timer == SelfTimer.Off) {
            take()
            return
        }
        timerJob = launch {
            for (left in timer.seconds downTo 1) {
                countdown = left
                delay(1000)
            }
            countdown = null
            timerJob = null
            take()
        }
    }

    private fun take() {
        capturing = true
        shots++
        hardware.capture(flash, soundOn)
    }

    private fun cancelTimer() {
        timerJob?.cancel()
        timerJob = null
        countdown = null
    }

    /** Turns to the camera on the other side. */
    fun switchSide() {
        val ready = status as? CameraState.Ready ?: return
        if (!ready.info.hasOtherSide || capturing) return
        cancelTimer()
        facing = if (facing == Facing.Back) Facing.Front else Facing.Back
        settings[FACING] = facing.name
        focusPoint = null
        open()
    }

    /** The next flash mode: off, auto, on. */
    fun nextFlash() {
        flash = Flash.entries[(flash.ordinal + 1) % Flash.entries.size]
        settings[FLASH] = flash.name
    }

    /** The next self-timer: off, 3 s, 10 s. */
    fun nextTimer() {
        timer = SelfTimer.entries[(timer.ordinal + 1) % SelfTimer.entries.size]
        settings[TIMER] = timer.name
    }

    /** Turns the shutter's sound off or on; where the law wants it, says so instead. */
    fun toggleSound() {
        if (hardware.soundRequired) {
            say("The shutter sound cannot be turned off here")
            return
        }
        sound = !sound
        settings[SOUND] = sound
        say(if (sound) "Shutter sound on" else "Shutter sound off")
    }

    /** Shows or hides the grid of thirds over the preview. */
    fun toggleGrid() {
        grid = !grid
        settings[GRID] = grid
    }

    /** Sets the zoom to [ratio], kept within what the camera can. */
    fun zoomTo(ratio: Float) {
        val info = (status as? CameraState.Ready)?.info ?: return
        val next = ratio.coerceIn(info.minZoom, info.maxZoom)
        if (next == zoom) return
        zoom = next
        hardware.zoom(next)
    }

    /** The zoom steps offered as buttons: the wide lens, 1, 2, 5 and 10 where the camera has them. */
    fun zoomSteps(): List<Float> {
        val info = (status as? CameraState.Ready)?.info ?: return emptyList()
        val steps = buildList {
            if (info.minZoom < 0.95f) add((info.minZoom * 10).roundToInt() / 10f)
            for (step in listOf(1f, 2f, 5f, 10f)) if (step <= info.maxZoom + 0.01f) add(step)
        }
        return if (steps.size > 1) steps else emptyList()
    }

    /** A tap on the preview at [x], [y] (0 to 1): focus and exposure there. */
    fun focusAt(x: Float, y: Float) {
        if (status !is CameraState.Ready) return
        focusPoint = x.coerceIn(0f, 1f) to y.coerceIn(0f, 1f)
        focusTaps++
        hardware.focus(x, y)
        // The ring shows where it focused for a moment, as cameras do.
        val tap = focusTaps
        launch {
            delay(FOCUS_RING_MILLIS)
            if (focusTaps == tap) focusPoint = null
        }
    }

    /** Opens the last photo in the gallery. */
    fun openLast() {
        last?.let { hardware.review(it) }
    }

    /** Keeps the photo for the app that asked. */
    fun usePending() {
        pending?.let { hardware.deliver(it) }
    }

    /** Takes the asked-for photo again. */
    fun retake() {
        pending = null
        if (status is CameraState.Ready) hardware.scanCodes(scanning)
    }

    private fun say(text: String) {
        message = text
        launch {
            delay(MESSAGE_MILLIS)
            if (message == text) message = null
        }
    }

    companion object {
        /** Android's camera permission. */
        const val CAMERA = "android.permission.CAMERA"

        const val MESSAGE_MILLIS = 3000L

        /** How long the focus ring stays. */
        const val FOCUS_RING_MILLIS = 1500L

        private const val FACING = "facing"
        private const val FLASH = "flash"
        private const val TIMER = "timer"
        private const val GRID = "grid"
        private const val SOUND = "sound"
        private const val SCAN = "scan"

        /** How long a code's chip stays after the code left the picture. */
        // Long enough to reach for the chip: moving the hand takes the code out of the picture.
        const val CODE_MILLIS = 6000L
    }
}

/**
 * A camera that is not there, for the desktop, the pictures and the tests: it opens at once
 * with [info], and each photo it "takes" is the next of [pictures] (or none).
 */
class SampleCamera(
    private val info: CameraInfo = CameraInfo(hasOtherSide = true, hasFlash = true, minZoom = 0.6f, maxZoom = 10f),
    private val pictures: (Int) -> ImageRequest? = { null },
) : CameraHardware {
    override val previewKey: Any = "camera-preview"

    private var listener: CameraListener? = null

    /** What was asked of the camera, in order: "open Back", "zoom 2.0", "capture Auto", ... */
    val calls = ArrayList<String>()

    /** When set, [open] fails with this reason. */
    var failure: String? = null

    /** Whether the next [capture] answers at once; off, [finishCapture] answers. */
    var answerAtOnce = true

    private var taken = 0

    override fun open(facing: Facing, listener: CameraListener) {
        calls.add("open $facing")
        this.listener = listener
        val reason = failure
        if (reason != null) listener.failed(reason) else listener.opened(info)
    }

    override fun close() {
        calls.add("close")
    }

    override fun zoom(ratio: Float) {
        calls.add("zoom $ratio")
    }

    override fun focus(x: Float, y: Float) {
        calls.add("focus")
    }

    /** As [CameraHardware.soundRequired]: set it to try a place whose law wants the sound. */
    override var soundRequired = false

    override fun capture(flash: Flash, sound: Boolean) {
        calls.add(if (sound) "capture $flash" else "capture $flash silent")
        if (answerAtOnce) finishCapture()
    }

    /** Answers the capture that waits: the photo is kept. */
    fun finishCapture() {
        taken++
        listener?.captured(Shot("sample:photo/$taken", pictures(taken)))
    }

    override fun scanCodes(on: Boolean) {
        calls.add(if (on) "scan" else "no scan")
    }

    /** As if the preview showed a QR code with [text]. */
    fun showCode(text: String) {
        listener?.codeSeen(text)
    }

    override fun openCode(code: ScannedCode) {
        calls.add("open code ${code.text}")
    }

    override fun review(shot: Shot) {
        calls.add("review ${shot.uri}")
    }

    override fun deliver(shot: Shot) {
        calls.add("deliver ${shot.uri}")
    }
}
