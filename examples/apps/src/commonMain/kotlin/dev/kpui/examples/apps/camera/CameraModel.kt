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
import kotlin.time.TimeSource

/** Which way the camera looks. */
enum class Facing { Back, Front }

/** The flash for a photo: never, when the scene is dark, always. */
enum class Flash(val label: String) { Off("Flash off"), Auto("Flash auto"), On("Flash on") }

/** What the shutter makes: a photo, or a video while it is held on. */
enum class CaptureMode(val label: String) { Photo("Photo"), Video("Video") }

/** A wait between the shutter and the photo, for a picture one is in. */
enum class SelfTimer(val seconds: Int, val label: String) { Off(0, "Timer off"), Three(3, "3 seconds"), Ten(10, "10 seconds") }

/**
 * What a camera that opened can do: a camera facing the other way, a flash, its zoom from
 * [minZoom] to [maxZoom] (below 1 a wider lens), its preview's shape upright,
 * [aspect] = height over width (4:3 sensors give 4/3, a video's 16:9 gives 16/9), and how
 * much brighter or darker it can expose than it would by itself, from [minExposure] to
 * [maxExposure] in steps of [exposureStep], all in EV (0 to 0 where it cannot).
 */
data class CameraInfo(
    val hasOtherSide: Boolean,
    val hasFlash: Boolean,
    val minZoom: Float,
    val maxZoom: Float,
    val aspect: Float = 4f / 3f,
    val minExposure: Float = 0f,
    val maxExposure: Float = 0f,
    val exposureStep: Float = 1f / 3f,
    /** Whether [CameraHardware.capture] works while a video is recorded. */
    val photoWhileFilming: Boolean = false,
)

/**
 * What an app that asks for a video wants of it: at most [seconds] long, in a file of at most
 * [bytes], and [small], for sending rather than keeping. `null` is no limit.
 */
class VideoLimits(val seconds: Int? = null, val bytes: Long? = null, val small: Boolean = false)

/** A photo or a [video] that was taken: [uri] names it for other apps, [picture] shows it. */
class Shot(val uri: String, val picture: ImageRequest?, val video: Boolean = false)

/** What the camera hardware tells the model, always on the UI thread. */
interface CameraListener {
    /** The camera is open and its preview runs. */
    fun opened(info: CameraInfo)

    /** The camera could not be opened or was lost (another app took it); [reason] says why. */
    fun failed(reason: String)

    /**
     * A photo was taken and kept, or a video's recording ended and was kept: after
     * [CameraHardware.stopRecording], or by itself when its file reached its size.
     */
    fun captured(shot: Shot)

    /** Taking a photo failed, or a [video] could not be started or kept. */
    fun captureFailed(video: Boolean)

    /** A video's recording runs (after [CameraHardware.startRecording]). */
    fun recordingStarted() {}

    /**
     * How the phone is turned in the plane of its screen, from 0 to 359 degrees clockwise from
     * upright, or `null` while it lies flat and no side is up.
     */
    fun tilted(degrees: Int?) {}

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

    /**
     * Opens the camera facing [facing], ready for [mode] (a video has a stream of its own and
     * the 16:9 shape), and tells [listener] how it went; closes the one open.
     */
    fun open(facing: Facing, mode: CaptureMode, listener: CameraListener)

    /** Closes the camera: the app is in the background. */
    fun close()

    /** Sets the zoom, between [CameraInfo.minZoom] and [CameraInfo.maxZoom]. */
    fun zoom(ratio: Float)

    /** Focuses and meters on the point [x], [y] of the preview, each from 0 to 1. */
    fun focus(x: Float, y: Float)

    /** Exposes [ev] brighter (or darker, below 0) than the camera would by itself. */
    fun exposure(ev: Float) {}

    /** The flash's light kept on while filming, or off again. */
    fun torch(on: Boolean) {}

    /**
     * Starts a video, with the microphone's sound if [audio], with the start's sound if
     * [sound]; [CameraListener.recordingStarted] or [CameraListener.captureFailed] follows.
     */
    fun startRecording(audio: Boolean, sound: Boolean)

    /** Ends the video and keeps it; [CameraListener.captured] or [CameraListener.captureFailed] follows. */
    fun stopRecording()

    /** Holds the video: until [resumeRecording] nothing goes into it. `false` where it runs on. */
    fun pauseRecording(): Boolean = false

    /** Goes on with a video that [pauseRecording] held, in the same file. */
    fun resumeRecording() {}

    /**
     * Whether the law of the place wants every photo heard (Japan and Korea, for one): then
     * the shutter sounds whatever the camera's setting says.
     */
    val soundRequired: Boolean get() = false

    /**
     * Takes a photo with [flash], with the shutter's sound if [sound] (and the phone is not
     * silenced); the answer comes through the listener. Also while a video is recorded, where
     * [CameraInfo.photoWhileFilming] says so.
     */
    fun capture(flash: Flash, sound: Boolean)

    /** Looks for QR codes in the preview, or stops; the codes come through [CameraListener.codeSeen]. */
    fun scanCodes(on: Boolean) {}

    /** Opens [code] in the app that fits it: a link in the browser, a number in the dialer. */
    fun openCode(code: ScannedCode) {}

    /** Shows [shot] in the gallery. */
    fun review(shot: Shot) {}

    /** Opens the gallery, for when there is no photo to show. */
    fun openGallery() {}

    /** The newest photo or video of the gallery, for the picture beside the shutter. */
    suspend fun newest(): Shot? = null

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
 * The camera app of APPS-ROADMAP.md (W6): a preview with a shutter, photos and videos, the
 * front and back cameras, the flash (a light while filming), a self-timer, zoom by pinch or by
 * the steps of the lenses, a tap to focus with a slider for the exposure beside it, a grid
 * with a level, and the last photo or video, which opens in the gallery. When another app asks
 * for a photo or a video ([request], [startIn]), what was taken is shown to be kept or taken
 * again. A video can be held and gone on with, and photos be taken while it runs.
 *
 * The flash, the timer, the grid and the side are kept in [settings]; the camera is opened in
 * [resume] and closed in [pause], as Android wants it given back while the app is away.
 */
class CameraModel(
    val hardware: CameraHardware,
    private val settings: SettingsStore = SettingsStore.inMemory(),
    private val asker: PlatformAsker? = null,
    /**
     * Whether another app asked for one photo (`ACTION_IMAGE_CAPTURE`), or one video
     * (`ACTION_VIDEO_CAPTURE`, with [startIn] video); the mode cannot change then.
     */
    val request: Boolean = false,
    /** The mode the camera opens in: video for `VIDEO_CAMERA` and `VIDEO_CAPTURE`. */
    startIn: CaptureMode = CaptureMode.Photo,
    /** What the app that asked for a video wants of it. */
    val limits: VideoLimits = VideoLimits(),
    /** Milliseconds that only go forward, for how long a video runs. */
    private val now: () -> Long = SinceStart,
) : Entity(), CameraListener {
    var status: CameraState by state(CameraState.Opening)
        private set

    var facing: Facing by state(if (settings[FACING] == Facing.Front.name) Facing.Front else Facing.Back)
        private set

    var flash: Flash by state(Flash.entries.firstOrNull { it.name == settings[FLASH] } ?: Flash.Auto)
        private set

    var timer: SelfTimer by state(SelfTimer.entries.firstOrNull { it.name == settings[TIMER] } ?: SelfTimer.Off)
        private set

    var grid: Boolean by saved(GRID, false, settings)
        private set

    /**
     * Whether a photo makes the shutter's sound: the owner's choice, kept. Where the law wants
     * the sound ([CameraHardware.soundRequired]) it sounds anyway.
     */
    var sound: Boolean by saved(SOUND, true, settings)
        private set

    /** Whether the next photo will sound: the setting, or the law. */
    val soundOn: Boolean get() = sound || hardware.soundRequired

    /** Photo or video; the app starts with photos, as phones' cameras do, unless asked for a video. */
    var mode: CaptureMode by state(startIn)
        private set

    /** Whether a video is being recorded. */
    var recording: Boolean by state(false)
        private set

    /** Whether the video being recorded is held: nothing goes into it until [togglePause]. */
    var paused: Boolean by state(false)
        private set

    /** Whether a photo is being taken while a video runs. */
    var snapping: Boolean by state(false)
        private set

    /** How long the video being recorded runs, in seconds, without the time it was held. */
    var recordedSeconds: Int by state(0)
        private set

    /** Whether the flash's light is on while filming: the flash button in video mode. */
    var light: Boolean by state(false)
        private set

    /** The exposure set by the slider beside the focus ring, in EV; 0 is the camera's own. */
    var exposure: Float by state(0f)
        private set

    /**
     * How the phone is turned, from 0 to 359 degrees clockwise from upright, `null` when it
     * lies flat: the grid's level follows it.
     */
    var tilt: Int? by state(null)
        private set

    // Whether videos may have sound: `null` until the microphone was asked for.
    private var microphone: Boolean? = null
    private var recordJob: Job? = null

    // How long the video ran up to its last pause, and when it went on after it.
    private var recordedBefore = 0L
    private var recordedSince = 0L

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

    /**
     * The round picture beside the shutter: the gallery's newest photo or video when the app
     * comes to the front, then each one taken.
     */
    var last: Shot? by state(null)
        private set

    // Counts what was taken, so that the gallery's answer does not cover a newer photo.
    private var taken = 0

    /** The photo or video taken for the app that asked ([request]), to keep or to take again. */
    var pending: Shot? by state(null)
        private set

    /**
     * Where the user tapped to focus last, from 0 to 1 over the preview; `null` once the ring
     * and its exposure slider faded.
     */
    var focusPoint: Pair<Float, Float>? by state(null)
        private set

    private var ringJob: Job? = null

    /**
     * Whether the camera looks for QR codes in the preview, as Samsung's does: on unless the
     * owner turned it off, kept.
     */
    var scanning: Boolean by state(settings.boolean(SCAN) ?: true)
        private set

    init {
        // The settings app (W9) may switch it while the camera is open; the camera follows.
        own(settings.observe(SCAN) { scan(it?.toBooleanStrictOrNull() ?: true) })
    }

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
        if (!request) {
            val before = taken
            launch {
                val newest = hardware.newest()
                if (newest != null && taken == before) last = newest
            }
        }
        val asker = asker
        if (asker == null) {
            open()
            return
        }
        launch {
            when (asker.ask(PermissionRequest(listOf(CAMERA), ask = status !is CameraState.NoAccess))[CAMERA]) {
                PermissionState.Granted -> {
                    if (visible) open()
                    // Opened for a video: the microphone is asked for after the camera, one
                    // question at a time.
                    if (mode == CaptureMode.Video && microphone == null) askMicrophone()
                }
                PermissionState.DeniedForGood -> status = CameraState.NoAccess(forGood = true)
                PermissionState.Denied -> if (status !is CameraState.NoAccess) status = CameraState.NoAccess(forGood = false)
            }
        }
    }

    /** The app went away: the camera is given back, a video is kept, and a running self-timer stops. */
    fun pause() {
        visible = false
        cancelTimer()
        if (recording) endRecording()
        codeJob?.cancel()
        codeJob = null
        code = null
        capturing = false
        snapping = false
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

    /** Opens the camera again after it failed ([CameraState.Failed]): the other app may be done with it. */
    fun tryAgain() {
        if (status is CameraState.Failed) resume()
    }

    /**
     * Whether the camera that failed is another than the one the app starts out with: the front
     * one, which some phones lack, or one for videos, which some cannot record. Without a way
     * back the app would fail at each start, since the side is kept.
     */
    val canStartOver: Boolean get() = !request && (facing == Facing.Front || mode == CaptureMode.Video)

    /** After a failure, back to photos with the camera on the back, where [canStartOver]. */
    fun startOver() {
        if (status !is CameraState.Failed || !canStartOver) return
        facing = Facing.Back
        settings[FACING] = facing.name
        mode = CaptureMode.Photo
        resume()
    }

    private fun open() {
        status = CameraState.Opening
        hardware.open(facing, mode, this)
    }

    override fun opened(info: CameraInfo) {
        status = CameraState.Ready(info)
        hardware.scanCodes(scanning && pending == null)
        zoom = 1f.coerceIn(info.minZoom, info.maxZoom)
        hardware.zoom(zoom)
        // A camera opened again starts from its own exposure, and the light comes back on.
        exposure = 0f
        if (mode == CaptureMode.Video && light && info.hasFlash) hardware.torch(true)
    }

    override fun failed(reason: String) {
        cancelTimer()
        capturing = false
        snapping = false
        stopClock()
        status = CameraState.Failed(reason)
    }

    override fun captured(shot: Shot) {
        if (shot.video) {
            // It may have ended by itself, at the size another app allows.
            stopClock()
            capturing = false
        } else if (snapping) {
            snapping = false
        } else {
            capturing = false
        }
        taken++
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
            CodeAction.Open, CodeAction.SignIn, CodeAction.Add -> {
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
        scan(!scanning)
        say(if (scanning) "Scanning QR codes" else "QR codes are not scanned")
    }

    // Looks for QR codes or stops, kept for the next start: from the camera's button, or from the
    // settings app, whose write comes back here and finds it done.
    private fun scan(on: Boolean) {
        if (scanning == on) return
        scanning = on
        settings[SCAN] = on
        if (!on) {
            codeJob?.cancel()
            codeJob = null
            code = null
        }
        if (status is CameraState.Ready) hardware.scanCodes(on)
    }

    override fun captureFailed(video: Boolean) {
        if (!video && snapping) {
            // The video it was taken beside goes on.
            snapping = false
        } else {
            capturing = false
            if (video) stopClock()
        }
        say(if (video) "Could not record the video" else "Could not take the photo")
    }

    override fun recordingStarted() {
        capturing = false
        recording = true
        recordedSeconds = 0
        recordedBefore = 0
        startClock()
    }

    // By the time that passed and not by counting waits, each of which ends a little late: over
    // a long video those add up to seconds.
    private fun startClock() {
        recordedSince = now()
        recordJob?.cancel()
        recordJob = launch {
            while (true) {
                delay(1000 - recordedMillis() % 1000)
                recordedSeconds = (recordedMillis() / 1000).toInt()
                val most = limits.seconds
                if (most != null && recordedSeconds >= most) {
                    endRecording()
                    return@launch
                }
            }
        }
    }

    private fun recordedMillis(): Long = recordedBefore + if (paused) 0 else now() - recordedSince

    /** Holds the video being recorded, or goes on with it in the same file. */
    fun togglePause() {
        if (!recording) return
        if (paused) {
            hardware.resumeRecording()
            paused = false
            startClock()
            return
        }
        if (!hardware.pauseRecording()) {
            say("This video cannot be paused")
            return
        }
        recordedBefore = recordedMillis()
        paused = true
        recordJob?.cancel()
        recordJob = null
    }

    /** Whether the button for a photo beside the video shows: not in a video for another app. */
    val canSnap: Boolean get() = recording && !request && (status as? CameraState.Ready)?.info?.photoWhileFilming == true

    /** Takes a photo while the video goes on; without the shutter's sound, which the video would hold. */
    fun snap() {
        if (!canSnap || snapping) return
        snapping = true
        shots++
        hardware.capture(Flash.Off, sound = false)
    }

    private fun endRecording() {
        stopClock()
        capturing = true
        hardware.stopRecording()
    }

    private fun stopClock() {
        recordJob?.cancel()
        recordJob = null
        recording = false
        paused = false
    }

    /**
     * The shutter: a photo now, or after the self-timer; in video mode the start of a video
     * (after the timer too), and its end. A second press stops the timer.
     */
    fun shutter() {
        if (status !is CameraState.Ready || pending != null) return
        if (recording) {
            endRecording()
            return
        }
        if (capturing) return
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
        if (mode == CaptureMode.Video) {
            hardware.startRecording(audio = microphone ?: (asker == null), sound = soundOn)
            return
        }
        shots++
        hardware.capture(flash, soundOn)
    }

    /**
     * Photos or videos: the camera opens again for the other, as a video wants a stream and a
     * shape of its own. Not while a photo or a video is being taken, nor for another app's
     * photo. The first time videos are chosen, the microphone is asked for.
     */
    fun switchMode(to: CaptureMode) {
        if (to == mode || request || recording || capturing || snapping) return
        cancelTimer()
        mode = to
        light = false
        focusPoint = null
        if (to == CaptureMode.Video) askMicrophone()
        if (status is CameraState.Ready) open()
    }

    /** The mode on the other side of [mode], for a swipe that way: [next] towards the end. */
    fun swipeMode(next: Boolean) {
        val index = mode.ordinal + if (next) 1 else -1
        CaptureMode.entries.getOrNull(index)?.let { switchMode(it) }
    }

    private fun askMicrophone() {
        val asker = asker ?: return
        launch {
            val first = microphone == null
            val allowed = asker.ask(PermissionRequest(listOf(MICROPHONE), ask = first))[MICROPHONE] == PermissionState.Granted
            microphone = allowed
            if (!allowed && first) say("Videos are recorded without sound")
        }
    }

    private fun cancelTimer() {
        timerJob?.cancel()
        timerJob = null
        countdown = null
    }

    /** Turns to the camera on the other side. */
    fun switchSide() {
        val ready = status as? CameraState.Ready ?: return
        if (!ready.info.hasOtherSide || capturing || recording || snapping) return
        cancelTimer()
        facing = if (facing == Facing.Back) Facing.Front else Facing.Back
        settings[FACING] = facing.name
        focusPoint = null
        open()
    }

    /** The next flash mode: off, auto, on; while filming, the light on or off. */
    fun nextFlash() {
        if (mode == CaptureMode.Video) {
            light = !light
            if (status is CameraState.Ready) hardware.torch(light)
            return
        }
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
        say(if (sound) "Shutter sound on" else "Shutter sound off")
    }

    /** Shows or hides the grid of thirds over the preview. */
    fun toggleGrid() {
        grid = !grid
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

    /**
     * A tap on the preview at [x], [y] (0 to 1): focus and exposure there. The exposure the
     * slider set for the last point starts again from the camera's own.
     */
    fun focusAt(x: Float, y: Float) {
        if (status !is CameraState.Ready) return
        focusPoint = x.coerceIn(0f, 1f) to y.coerceIn(0f, 1f)
        hardware.focus(x, y)
        if (exposure != 0f) {
            exposure = 0f
            hardware.exposure(0f)
        }
        keepRing()
    }

    // The ring shows where it focused for a moment, as cameras do; moving its slider keeps it.
    private fun keepRing() {
        ringJob?.cancel()
        ringJob = launch {
            delay(FOCUS_RING_MILLIS)
            focusPoint = null
            ringJob = null
        }
    }

    /** Whether the camera can expose brighter or darker than it would: the slider shows. */
    val canExpose: Boolean
        get() = (status as? CameraState.Ready)?.info?.let { it.maxExposure > it.minExposure } == true

    /** Sets the exposure to [ev], on the camera's steps and within its range. */
    fun exposeTo(ev: Float) {
        val info = (status as? CameraState.Ready)?.info ?: return
        if (info.maxExposure <= info.minExposure) return
        if (focusPoint != null) keepRing()
        val next = ((ev / info.exposureStep).roundToInt() * info.exposureStep).coerceIn(info.minExposure, info.maxExposure)
        if (next == exposure) return
        exposure = next
        hardware.exposure(next)
    }

    override fun tilted(degrees: Int?) {
        if (degrees != tilt) tilt = degrees
    }

    /** Opens the last photo in the gallery, or the gallery when it has none. */
    fun openLast() {
        val shot = last
        if (shot != null) hardware.review(shot) else hardware.openGallery()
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

        /** Android's microphone permission, for a video's sound. */
        const val MICROPHONE = "android.permission.RECORD_AUDIO"

        const val MESSAGE_MILLIS = 3000L

        /** How long the focus ring stays: long enough to reach for its exposure slider. */
        const val FOCUS_RING_MILLIS = 3000L

        private const val FACING = "facing"
        private const val FLASH = "flash"
        private const val TIMER = "timer"
        private const val GRID = "grid"
        private const val SOUND = "sound"
        private const val SCAN = "scan"

        /** How long a code's chip stays after the code left the picture. */
        // Long enough to reach for the chip: moving the hand takes the code out of the picture.
        const val CODE_MILLIS = 6000L

        private val Start = TimeSource.Monotonic.markNow()
        private val SinceStart: () -> Long = { Start.elapsedNow().inWholeMilliseconds }
    }
}

/**
 * A camera that is not there, for the desktop, the pictures and the tests: it opens at once
 * with [info], and each photo it "takes" is the next of [pictures] (or none).
 */
class SampleCamera(
    private val info: CameraInfo = CameraInfo(
        hasOtherSide = true, hasFlash = true, minZoom = 0.6f, maxZoom = 10f,
        minExposure = -2f, maxExposure = 2f, exposureStep = 1f / 3f, photoWhileFilming = true,
    ),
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

    override fun open(facing: Facing, mode: CaptureMode, listener: CameraListener) {
        calls.add(if (mode == CaptureMode.Video) "open $facing video" else "open $facing")
        this.listener = listener
        val reason = failure
        if (reason != null) listener.failed(reason) else listener.opened(if (mode == CaptureMode.Video) info.copy(aspect = 16f / 9f) else info)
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

    override fun exposure(ev: Float) {
        calls.add("exposure ${(ev * 100).roundToInt() / 100f}")
    }

    override fun torch(on: Boolean) {
        calls.add(if (on) "torch on" else "torch off")
    }

    private var videos = 0

    override fun startRecording(audio: Boolean, sound: Boolean) {
        calls.add(if (audio) "record" else "record silent")
        if (answerAtOnce) listener?.recordingStarted()
    }

    override fun stopRecording() {
        calls.add("stop")
        videos++
        listener?.captured(Shot("sample:video/$videos", pictures(videos), video = true))
    }

    /** Whether a video can be held, which [pauseRecording] answers. */
    var canPause = true

    override fun pauseRecording(): Boolean {
        if (canPause) calls.add("hold")
        return canPause
    }

    override fun resumeRecording() {
        calls.add("go on")
    }

    /** As if taking the photo that waits, or the video, failed. */
    fun fail(video: Boolean) {
        listener?.captureFailed(video)
    }

    /** As if the phone were turned [degrees] clockwise from upright, `null` lying flat. */
    fun turn(degrees: Int?) {
        listener?.tilted(degrees)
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

    /** What [newest] answers: the gallery's newest photo, or none. */
    var galleryNewest: Shot? = null

    override suspend fun newest(): Shot? = galleryNewest

    override fun openGallery() {
        calls.add("gallery")
    }

    override fun deliver(shot: Shot) {
        calls.add("deliver ${shot.uri}")
    }
}
