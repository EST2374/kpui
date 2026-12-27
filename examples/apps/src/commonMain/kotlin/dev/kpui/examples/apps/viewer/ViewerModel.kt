package dev.kpui.examples.apps.viewer

import dev.kpui.*
import dev.kpui.examples.apps.files.formatSize
import dev.kpui.examples.apps.reasonOf
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.withContext

/** What is behind the thing shown. */
enum class Backdrop(val title: String) {
    Light("Light"),
    Dark("Dark"),

    /** Squares, to see where a picture lets through what is behind it. */
    Squares("Squares"),
}

/** One entry of the viewer's list: a sample it came with ([sample]) or a file that was opened. */
class ViewerItem internal constructor(internal val file: ViewerFile, val sample: Boolean) {
    val name: String get() = file.name

    /** Kept once it was read, so that coming back to it takes no time. */
    internal var content: ViewerContent? = null
    internal var bytes: Long? = file.size

    /** The kind the name promises, for the list. */
    val kind: String
        get() = when (endingOf(name)) {
            "glb", "gltf" -> "3D"
            "json", "lottie" -> "Lottie"
            "gif" -> "GIF"
            "webp" -> "WebP"
            "apng" -> "APNG"
            "zip" -> "ZIP"
            in PICTURES -> "Picture"
            else -> "File"
        }
}

/**
 * The animation viewer: 3D models as Blender exports them (glTF), Lottie animations, GIFs,
 * animated WebPs and PNGs, opened with the system's picker, dropped onto the window or taken from the
 * [samples] its host brings; the roadmap's K17 to try with files of one's own. It plays what
 * moves at a [speed] of choice, stops it and looks at any moment of it ([seek]), and turns and
 * zooms what it shows.
 */
class ViewerModel(samples: List<ViewerFile> = emptyList(), private val work: CoroutineDispatcher = Dispatchers.Default) : Entity() {
    val samples: List<ViewerItem> = samples.map { ViewerItem(it, sample = true) }

    /** The files opened, the newest first. */
    var opened: List<ViewerItem> by state(emptyList())
        private set

    /** The entry shown or being read; `null` before the first. */
    var selected: ViewerItem? by state(null)
        private set

    /** What [selected] holds; `null` while it is read, or when it cannot be shown. */
    var content: ViewerContent? by state(null)
        private set

    /** Why the last file was not shown. */
    var failure: String? by state(null)

    // --- Playing ------------------------------------------------------------------------------

    var playing: Boolean by state(true)
        private set

    /** How fast it plays: 1 as the file says. */
    var speed: Float by state(1f)

    /** Which of the model's animations plays; [ALL] of them, or [NONE], as the file stands. */
    var animation: Int by state(NONE)
        private set

    /** Counts what moves the picture while nothing plays, so that the views draw it again. */
    internal var moved: Int by state(0)
        private set

    // Where the animation is, and the frame that was last asked about while it played. Not
    // `state`: it moves with every frame, and the canvases that show it ask for their own.
    private var held = 0.0
    private var asked = -1L

    /** Whether the model's animations are the parts of one scene, one for each object, which belong together. */
    val oneScene: Boolean
        get() {
            val all = (content as? ViewerContent.Model)?.model?.animations ?: return false
            return all.size > 1 && all.indices.all { i -> (0 until i).none { all[i].sharesNodesWith(all[it]) } }
        }

    /** How long [content] takes from its start to its start again, in seconds; 0 for what stands still. */
    val duration: Float
        get() = when (val shown = content) {
            is ViewerContent.Model -> when (animation) {
                NONE -> 0f
                ALL -> shown.model.animations.maxOf { it.duration }
                else -> shown.model.animations[animation].duration
            }
            is ViewerContent.Vector -> shown.animation.durationMillis / 1000f
            is ViewerContent.Frames -> if (shown.animation.frameCount > 1) shown.animation.durationMillis / 1000f else 0f
            is ViewerContent.Still, null -> 0f
        }

    /** Where the animation is in the frame of [frameNanos], in seconds from its start; both canvases ask. */
    internal fun secondsAt(frameNanos: Long): Float {
        val length = duration
        if (length <= 0f) return 0f
        if (playing) {
            // The first frame after a stop, or after another window was in front, takes no step.
            val step = if (asked < 0L) 0L else (frameNanos - asked).coerceIn(0L, LONGEST_STEP)
            asked = frameNanos
            held = (held + step / 1e9 * speed) % length
        }
        return held.toFloat().coerceIn(0f, length)
    }

    /**
     * How long after [seconds] to draw [animation] again: as often as its file has frames in a
     * second, on a screen of any rate, and at every [speed]. Slowed down it stays as smooth, with
     * moments between the file's frames; sped up it leaves some out. The stage and the timeline
     * both ask, so that one frame of the window serves both.
     */
    internal fun millisToNextFrame(animation: Lottie, seconds: Float): Long {
        val step = 1000f / animation.frameRate
        val left = step - (seconds * 1000f / speed) % step
        // A frame comes a few milliseconds before the time asked for (PaintScope.nextFrame).
        // One that near counts as the one meant, or there would be two for each.
        return (if (left < NEAR_MILLIS) left + step else left).coerceAtLeast(NEAR_MILLIS).toLong()
    }

    /**
     * How long after [seconds] the next picture of [animation] is due: when the time of the one
     * shown is up, not at the screen's next refresh, and not a little before it either, or the
     * one shown would be drawn once more.
     */
    internal fun millisToNextFrame(animation: AnimatedImage, seconds: Float): Long =
        (animation.millisLeft((seconds * 1000f).toLong()) / speed + NEAR_MILLIS).toLong()

    /** Where it was in the last frame drawn, in seconds from its start. */
    val position: Float get() = held.toFloat()

    /** Goes to [seconds] from the start and stays there while it is stopped. */
    fun seek(seconds: Float) {
        // Just before the end, which is the start again.
        held = seconds.coerceIn(0f, (duration - 0.0001f).coerceAtLeast(0f)).toDouble()
        moved++
    }

    fun play(on: Boolean) {
        asked = -1L
        playing = on
    }

    fun choose(index: Int) {
        animation = index
        held = 0.0
        play(true)
    }

    // --- Looking ------------------------------------------------------------------------------

    /** Where the camera stands around a model, in degrees, and how close; the zoom of a flat picture. */
    var yaw: Float by state(START_YAW)
        private set
    var pitch: Float by state(START_PITCH)
        private set
    var zoom: Float by state(1f)
        private set

    /** How far the picture was moved from the middle of the stage, in pixels. */
    var panX: Float by state(0f)
        private set
    var panY: Float by state(0f)
        private set

    /** Whether a model turns by itself. */
    var turning: Boolean by state(false)

    // How far it has turned, and the frame that was last asked about while it did.
    private var turned = 0f
    private var turnAsked = -1L

    /** How far a model that turns by itself has got in the frame of [frameNanos], in degrees; it stays where it is stopped. */
    internal fun turnedAt(frameNanos: Long): Float {
        if (turning) {
            val step = if (turnAsked < 0L) 0L else (frameNanos - turnAsked).coerceIn(0L, LONGEST_STEP)
            turnAsked = frameNanos
            turned = (turned + step / 1e9f * TURN_PER_SECOND) % 360f
        } else {
            turnAsked = -1L
        }
        return turned
    }

    /** Whether a model stands on a ground that takes its shadow. */
    var ground: Boolean by state(true)

    /** `null` follows the theme. */
    var backdrop: Backdrop? by state(null)

    val is3D: Boolean get() = content is ViewerContent.Model

    /** The cameras the model's file brings. */
    val cameras: List<ModelCamera> get() = (content as? ViewerContent.Model)?.model?.cameras.orEmpty()

    /** Which of [cameras] the model is seen through; [AROUND] for the viewer's own, which a drag turns. */
    var seenThrough: Int by state(AROUND)
        private set

    /** Whether the model stands in the light its file brings and not in the viewer's; it counts only if there is one. */
    var ownLight: Boolean by state(true)

    /** Looks through the camera [index] of [cameras], or from [AROUND]. */
    fun lookThrough(index: Int) {
        seenThrough = index
        // What turns with its camera stands still in the picture, and would only cost frames.
        if (index != AROUND) turning = false
    }

    /** Turns the camera around a model by a drag of [dx], [dy] pixels. */
    fun orbit(dx: Float, dy: Float) {
        if (dx == 0f && dy == 0f) return
        seenThrough = AROUND
        yaw = (yaw - dx * TURN) % 360f
        pitch = (pitch + dy * TURN).coerceIn(-85f, 85f)
    }

    fun pan(dx: Float, dy: Float) {
        if (dx == 0f && dy == 0f) return
        seenThrough = AROUND
        panX += dx
        panY += dy
    }

    /** Zooms by [factor]; what is ([x], [y]) pixels from the middle of the stage stays under the pointer. */
    fun zoomBy(factor: Float, x: Float = 0f, y: Float = 0f) {
        if (factor != 1f) seenThrough = AROUND
        val before = zoom
        zoom = (zoom * factor).coerceIn(0.1f, 20f)
        val k = zoom / before
        panX = x - (x - panX) * k
        panY = y - (y - panY) * k
    }

    /** Looks at it as when it was opened. */
    fun resetView() {
        seenThrough = AROUND
        yaw = START_YAW; pitch = START_PITCH; zoom = 1f; panX = 0f; panY = 0f
        turned = 0f
        moved++
    }

    // --- Files --------------------------------------------------------------------------------

    private var reader: Job? = null

    /** Shows the first sample, for a start without a file. */
    fun start() {
        if (selected == null) samples.firstOrNull()?.let(::select)
    }

    /** Adds [files] to the list and shows the first of them. */
    fun open(files: List<ViewerFile>) {
        if (files.isEmpty()) {
            failure = "There is nothing here that the viewer shows: glTF, Lottie, GIF, WebP or APNG"
            return
        }
        val items = files.map { ViewerItem(it, sample = false) }
        // Opened again, as after another export from Blender, a file takes the place of its older self.
        val names = items.mapTo(HashSet()) { it.name }
        opened = items + opened.filter { it.name !in names }
        select(items.first())
    }

    /** Asks for files with [window]'s picker and opens them. */
    fun pick(window: Window) = opening { window.pickFiles(multiple = true) }

    /** Opens [files] another app handed over: a `.gltf` finds its buffer and pictures among them. */
    fun openPicked(files: List<PickedFile>) = opening { files }

    private fun opening(files: suspend () -> List<PickedFile>) {
        launch {
            try {
                val picked = files()
                if (picked.isNotEmpty()) open(viewerFilesOf(picked))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                failure = "The files could not be read. ${reasonOf(e)}"
            }
        }
    }

    /** Shows [item], reading it first if that was not done yet. */
    fun select(item: ViewerItem) {
        reader?.cancel()
        selected = item
        failure = null
        val kept = item.content
        if (kept != null) return show(kept)
        content = null
        reader = launch {
            try {
                val bytes = item.file.read()
                val read = withContext(work) { contentOf(item.name, bytes, item.file.beside) }
                item.bytes = bytes.size.toLong()
                item.content = read
                show(read)
            } catch (e: CancellationException) {
                throw e
            } catch (e: ViewerException) {
                failure = e.message
            } catch (e: Exception) {
                failure = "${item.name} could not be read. ${reasonOf(e)}"
            } catch (e: OutOfMemoryError) {
                // Of the file's bytes alone, which a phone gives an app far less room for than a desktop.
                failure = "${item.name} is too large to be shown"
            }
        }
    }

    /** Shows the entry [by] places further down the list, over its end to the other. */
    fun step(by: Int) {
        val all = opened + samples
        if (all.isEmpty()) return
        select(all[(all.indexOf(selected) + by).mod(all.size)])
    }

    private fun show(what: ViewerContent) {
        content = what
        resetView()
        val animations = (what as? ViewerContent.Model)?.model?.animations.orEmpty()
        choose(
            when {
                animations.isEmpty() -> NONE
                oneScene -> ALL
                else -> 0
            },
        )
        turning = what is ViewerContent.Model && animations.isEmpty()
    }

    /** What there is to say about [content], in one line. */
    val facts: String
        get() {
            val facts = ArrayList<String>()
            when (val shown = content) {
                is ViewerContent.Model -> {
                    facts += "${grouped(shown.model.triangleCount)} triangles"
                    val count = shown.model.animations.size
                    facts += if (count == 0) "no animation" else if (count == 1) "1 animation" else "$count animations"
                    if (shown.model.hasLights) facts += "own light"
                }
                is ViewerContent.Vector -> {
                    facts += "${shown.animation.width} × ${shown.animation.height}"
                    facts += "${rounded(shown.animation.frameRate)} frames a second"
                }
                is ViewerContent.Frames -> {
                    facts += "${shown.animation.width} × ${shown.animation.height} pixels"
                    facts += if (shown.animation.frameCount == 1) "1 frame" else "${shown.animation.frameCount} frames"
                }
                is ViewerContent.Still -> facts += "${shown.image.width} × ${shown.image.height} pixels"
                null -> return ""
            }
            selected?.bytes?.let { facts += formatSize(it) }
            return facts.joinToString(" · ")
        }

    internal companion object {
        const val NONE = -1
        const val ALL = -2

        /** For [seenThrough]: none of the file's cameras. */
        const val AROUND = -1
        const val START_YAW = 28f
        const val START_PITCH = 16f

        /** Degrees the camera turns for a pixel of a drag. */
        const val TURN = 0.4f

        /** A turn in a quarter of a minute. */
        const val TURN_PER_SECOND = 24f

        /** How much sooner than asked for a frame of the window may come, in milliseconds. */
        const val NEAR_MILLIS = 7f

        /** The longest step between two frames that counts as playing, in nanoseconds: a quarter of a second. */
        const val LONGEST_STEP = 250_000_000L

        val SPEEDS = listOf(0.25f, 0.5f, 1f, 2f)

        private fun rounded(value: Float): String = if (value % 1f == 0f) value.toInt().toString() else ((value * 100).toInt() / 100f).toString()

        /** 12345 as `12,345`. */
        fun grouped(value: Int): String = value.toString().reversed().chunked(3).joinToString(",").reversed()
    }
}
