package dev.kpui.examples.apps.gallery

import dev.kpui.Entity
import dev.kpui.Image
import dev.kpui.Point
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.roundToLong

/**
 * What an edit keeps of a video: from [from] to [to], in milliseconds ([END] is the video's own
 * end, however long it is), played [speed] times as fast, and [silent] without its sound.
 */
data class Clip(val from: Long = 0, val to: Long = END, val speed: Float = 1f, val silent: Boolean = false) {
    val isNone: Boolean get() = this == Clip()

    /** Where it ends in a video of [length] milliseconds. */
    fun end(length: Long): Long = min(to, length)

    /** How long the saved video of one of [length] milliseconds plays. */
    fun plays(length: Long): Long = ((end(length) - from) / speed.toDouble()).roundToLong()

    companion object {
        const val END = Long.MAX_VALUE
    }
}

/** The two ends of the strip of a video's pictures that a finger pulls. */
enum class ClipEnd { From, To }

/** How fast a video can be made to play. */
val SPEEDS: List<Float> = listOf(0.25f, 0.5f, 1f, 1.5f, 2f, 4f)

/** The shortest piece a video can be cut to, in milliseconds. */
const val SHORTEST_CLIP = 500L

/** The adjustments a video can have: those that are the same for every pixel and need no more than a colour matrix. */
val VIDEO_ADJUSTMENTS: List<Adjustment> =
    listOf(Adjustment.Brightness, Adjustment.Contrast, Adjustment.Saturation, Adjustment.Warmth, Adjustment.Tint)

/**
 * Where the point ([x], [y]) of the edited picture comes from, both in fractions: the edited one
 * cropped when [cropped], the picture it was made of upright and [w] × [h] large. It is the same
 * for every point ([PhotoEdit.apply] in reverse, without its pixels): three corners say how a
 * platform has to place a video's picture.
 */
fun PhotoEdit.cameFrom(x: Float, y: Float, w: Int, h: Int, cropped: Boolean = true): Point {
    val (tw, th) = turnedSize(w, h)
    val box = if (cropped) crop else CropBox()
    val px = (box.left + x * box.width) * tw
    val py = (box.top + y * box.height) * th
    val leaning = Leaning(tw.toFloat(), th.toFloat(), tilt)
    var u = leaning.backX(px, py) / tw
    var v = leaning.backY(px, py) / th
    if (mirrored) u = 1f - u
    repeat(((quarterTurns % 4) + 4) % 4) {
        // Before a quarter turn clockwise, what is at the top was at the left.
        val was = u
        u = v
        v = 1f - was
    }
    return Point(u, v)
}

/**
 * The size of the edited video, from one of [w] × [h]: even on both sides, as video encoders
 * need it, and no side longer than [longest].
 */
fun PhotoEdit.videoSize(w: Int, h: Int, longest: Int = Int.MAX_VALUE): Pair<Int, Int> {
    val (tw, th) = turnedSize(w, h)
    val cw = tw * crop.width
    val ch = th * crop.height
    val scale = min(1f, longest / max(cw, ch))
    fun even(side: Float) = max(2, (side * scale / 2f).roundToInt() * 2)
    return even(cw) to even(ch)
}

/**
 * What is drawn and written on a video, as one picture to lay over each of its own: [w] × [h]
 * pixels, the edited video's size, and clear wherever there is no mark. [write] makes a label's
 * words ([MediaSource.write]). `null` where the edit has no marks.
 */
fun PhotoEdit.markLayer(w: Int, h: Int, write: (LabelLook, Int) -> Pixels?): Pixels? {
    if (!hasMarks) return null
    // The whole turned picture, as large as it is where its kept part has this size.
    val fullW = max(1, (w / crop.width).roundToInt())
    val fullH = max(1, (h / crop.height).roundToInt())
    return marked(Pixels(w, h, IntArray(w * h)), fullW, fullH, cropped = true, mayChangeIt = true, written = written(fullW, fullH, write))
}

/**
 * The video in the editor (APPS-ROADMAP.md, G9): it plays the part that is kept, as fast as it
 * will play, and [strip] has a few of its pictures to find the ends by. The edit itself is
 * [editor]'s, with its steps: this only shows it.
 */
class Film internal constructor(private val source: MediaSource, private val editor: PhotoEditor) : Entity() {
    /** The player, paused at the beginning. */
    val video: VideoModel = VideoModel(editor.item, source, autoplay = false)

    /** Pictures from the whole video, evenly apart; `null` until each has come. */
    var strip: List<Image?> by state(List(STRIP) { null })
        private set

    /** How long the whole video is. */
    val length: Long get() = max(1L, video.duration)

    /** What is kept of it. */
    val from: Long get() = min(editor.edit.clip.from, length)
    val to: Long get() = editor.edit.clip.end(length)

    /** The place of the picture that the other panels show. */
    var still: Long = 0
        private set

    init {
        launch {
            val times = List(STRIP) { editor.item.durationMillis * (2 * it + 1) / (2 * STRIP) }
            source.frames(editor.item, times, STRIP_SIDE) { i, pixels ->
                val image = source.image(pixels)
                strip = strip.mapIndexed { at, old -> if (at == i) image else old }
            }
        }
    }

    /** Pulls [end] of the piece that is kept to [millis]; the player shows the picture there. */
    fun trim(end: ClipEnd, millis: Long, last: Boolean) {
        val clip = editor.edit.clip
        val shortest = min(SHORTEST_CLIP, length)
        val next = when (end) {
            ClipEnd.From -> clip.copy(from = millis.coerceIn(0, max(0, to - shortest)))
            ClipEnd.To -> {
                val at = millis.coerceIn(min(length, from + shortest), length)
                // At the very end it is the whole video again, and no change.
                clip.copy(to = if (at >= length) Clip.END else at)
            }
        }
        if (video.playing) video.pause()
        editor.cut(next, last)
        video.seek(if (end == ClipEnd.From) from else to, dragging = !last)
    }

    /** Shows the picture at [millis], as a finger moves over the strip. */
    fun seek(millis: Long, last: Boolean) {
        if (video.playing) video.pause()
        video.seek(millis.coerceIn(from, to), dragging = !last)
    }

    fun speed(speed: Float) = editor.cut(editor.edit.clip.copy(speed = speed), last = true)

    fun toggleSound() = editor.cut(editor.edit.clip.copy(silent = !editor.edit.clip.silent), last = true)

    /** The edit changed: the player plays it. */
    internal fun follow() {
        val clip = editor.edit.clip
        video.playPart(from, if (clip.to >= length) Clip.END else clip.to, clip.speed)
        if (video.muted != clip.silent) video.toggleMute()
        video.player?.show(editor.edit)
    }

    /** Another panel opens: the video pauses, and where it stands is the picture those show. Returns whether that is a new one. */
    internal fun rest(): Boolean {
        // Paused, it is where it was asked to be: a player still on its way there says where it was.
        if (video.playing) video.pause()
        if (video.position == still) return false
        still = video.position
        return true
    }

    override fun release() {
        video.release()
        super.release()
    }

    private companion object {
        const val STRIP = 10
        const val STRIP_SIDE = 160
    }
}

/**
 * Reads the pictures of a video at [times] (milliseconds from its start) and hands each to
 * [onFrame] with its index, as [MediaSource.frames] does. [read] gives the picture at a time:
 * the key frame near it, which comes at once, or with `exact` the very picture, for which a
 * decoder goes through every frame since the key frame before it.
 *
 * One picture is the one that is seen, and is read exactly. For a strip of them the key frames
 * come first, and will do where a video has enough. One with few of them (a recording of the
 * screen has one every few seconds, some videos only their first) gives the same picture for
 * places beside each other: those are read again, exactly, and take the place of what was shown.
 */
suspend fun readStills(times: List<Long>, read: suspend (millis: Long, exact: Boolean) -> Pixels?, onFrame: (Int, Pixels) -> Unit) {
    if (times.size == 1) {
        read(times[0], true)?.let { onFrame(0, it) }
        return
    }
    val again = BooleanArray(times.size)
    var before: Pixels? = null
    for (i in times.indices) {
        val pixels = read(times[i], false)
        if (pixels != null) {
            onFrame(i, pixels)
            val last = before
            if (last != null && last.width == pixels.width && last.argb.contentEquals(pixels.argb)) {
                again[i - 1] = true
                again[i] = true
            }
        }
        before = pixels
    }
    for (i in times.indices) if (again[i]) read(times[i], true)?.let { onFrame(i, it) }
}
