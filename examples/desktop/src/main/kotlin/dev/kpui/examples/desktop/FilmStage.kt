package dev.kpui.examples.desktop

import dev.kpui.Found
import dev.kpui.Keys
import dev.kpui.Modifiers
import dev.kpui.Point
import dev.kpui.Themes
import dev.kpui.View
import dev.kpui.VirtualClock
import dev.kpui.boundsOf
import dev.kpui.desktop.HeadlessWindow
import dev.kpui.desktop.SkiaSceneRenderer
import dev.kpui.find
import dev.kpui.themes
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.Paint
import org.jetbrains.skia.PaintMode
import org.jetbrains.skia.Surface
import java.io.File
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.roundToInt

/**
 * A short film of a window for the project site: [width] × [height] pixels of it, [rate] pictures
 * a second. [play] does what a person would do in the window, and the frames in between are
 * drawn as time passes there; [scale] is how many of the film's pixels one of the window has.
 * [touch] shows a finger in place of a pointer. The picture at the second [poster] stands on the
 * page until the film plays. [crf] are x264's and SVT-AV1's qualities: the less, the sharper and
 * the larger. Without a [view] the frames come from another program.
 */
internal class SiteFilm(
    val name: String,
    val width: Int,
    val height: Int,
    val rate: Int,
    val seconds: Int,
    val poster: Float,
    val crf: Pair<Int, Int>,
    val scale: Float = 1f,
    val touch: Boolean = false,
    val themes: Themes? = null,
    /** Called once the film's window is gone, for what its view left on the disk. */
    val end: () -> Unit = {},
    /** Whether the models leave work to other threads, which every frame then waits for. */
    val background: Boolean = false,
    val view: (() -> View)? = null,
    val play: FilmStage.() -> Unit = {},
)

/**
 * The window of a [SiteFilm] and the hand that moves in it. Time passes here only by frames:
 * every action takes as long as it would take a person, and each of its frames is drawn and
 * written to [directory], all of them or only the [wanted] ones. The same film comes out every time.
 */
internal class FilmStage(private val film: SiteFilm, private val directory: File, private val wanted: (Int) -> Boolean) {
    private val clock = VirtualClock()

    /** The window that is filmed, for what the actions below do not have. */
    val window = HeadlessWindow((film.width / film.scale).roundToInt(), (film.height / film.scale).roundToInt(), clock = clock, root = film.view!!)

    private val surface = Surface.makeRasterN32Premul(film.width, film.height)
    private val renderer = SkiaSceneRenderer(surface.canvas)
    private val frames = film.seconds * film.rate
    private var frame = 0

    /** Where the hand is. */
    var hand = Point(window.width * 0.5f, window.height * 0.62f)
        private set

    // Whether it presses, how much of it shows, and since when a press spreads its ring.
    private var pressed = false
    private var press = 0f
    private var shown = if (film.touch) 0f else 1f
    private var ring = Float.MAX_VALUE

    /** How many seconds of the film are over. */
    val now: Float get() = frame / film.rate.toFloat()

    /** Plays the whole film. */
    fun shoot() {
        directory.mkdirs()
        directory.listFiles { file -> file.extension == "png" }?.forEach { it.delete() }
        film.themes?.let { window.window.themes = it }
        // What a new window still has to get done is not part of the film.
        window.advance(0)
        window.settle(background = film.background)
        film.play(this)
        check(frame <= frames) { "${film.name}: the script takes $now s, the film has ${film.seconds}" }
        until(film.seconds.toFloat())
        window.dispose()
        film.end()
        println("filmed ${directory.absolutePath}")
    }

    // ---- Time ------------------------------------------------------------------------------

    /** One frame: time goes on, the window is drawn, and the frame is written if it is wanted. */
    private fun frame() {
        check(frame < frames) { "${film.name}: the script is longer than the film's ${film.seconds} s" }
        // Whole milliseconds that add up: 16, 17, 17 at 60 pictures a second.
        window.advance((frame + 1) * 1000L / film.rate - frame * 1000L / film.rate)
        if (film.background) clock.awaitBackground()
        val scene = window.window.draw(window.width.toFloat(), window.height.toFloat(), film.scale, window.timeNanos)
        moveHand()
        if (wanted(frame)) {
            val canvas = surface.canvas
            canvas.clear(-1)
            canvas.save()
            canvas.scale(film.scale, film.scale)
            renderer.render(scene)
            drawHand()
            canvas.restore()
            surface.makeImageSnapshot().use { File(directory, "%04d.png".format(frame)).writeBytes(it.encodeToData(EncodedImageFormat.PNG)!!.bytes) }
        }
        frame++
    }

    /** Lets [seconds] pass. [each] is told how much of them is over, 0 to 1, before every frame. */
    fun during(seconds: Float, each: (Float) -> Unit) {
        val count = (seconds * film.rate).roundToInt().coerceAtLeast(1)
        for (i in 1..count) {
            each(i / count.toFloat())
            frame()
        }
    }

    /** Lets [seconds] pass. */
    fun wait(seconds: Float) = repeat((seconds * film.rate).roundToInt()) { frame() }

    /** Lets time pass up to the film's second [second]; a script that is later than that says so. */
    fun until(second: Float) {
        val target = (second * film.rate).roundToInt()
        if (frame > target) println("${film.name}: ${"%.2f".format(now)} s where the script says $second")
        while (frame < target) frame()
    }

    // ---- The hand --------------------------------------------------------------------------

    private fun smooth(t: Float) = t * t * (3f - 2f * t)

    private fun millis() = 1_000_000L + window.timeNanos / 1_000_000L

    /** Moves the hand to [to], as fast as a hand goes that far, or in [seconds]. */
    fun move(to: Point, seconds: Float = (0.25f + hypot(to.x - hand.x, to.y - hand.y) / 1400f).coerceAtMost(0.7f)) {
        val from = hand
        if (film.touch && shown == 0f) {
            hand = to
            return
        }
        during(seconds) { t ->
            hand = Point(from.x + (to.x - from.x) * smooth(t), from.y + (to.y - from.y) * smooth(t))
            if (!film.touch) window.window.mouseMove(hand.x, hand.y)
        }
    }

    private fun down(felt: Boolean = true) {
        pressed = true
        ring = 0f
        if (!felt) return
        if (film.touch) window.window.touchDown(0, hand.x, hand.y, millis()) else window.window.mouseDown(hand.x, hand.y)
    }

    private fun up(felt: Boolean = true) {
        pressed = false
        if (!felt) return
        if (film.touch) window.window.touchUp(0, hand.x, hand.y, millis()) else window.window.mouseUp(hand.x, hand.y)
    }

    /** Goes to [at] and presses there; [hold] seconds later it lets go. */
    fun tap(at: Point, hold: Float = 0.09f) {
        move(at)
        if (film.touch) wait(0.12f)
        down()
        wait(hold)
        up()
        wait(1f / film.rate)
    }

    /** Taps the text that reads [text], [within] the element with that id if one is given. */
    fun tapText(text: String, within: Any? = null) = tap(textAt(text, within))

    /** Taps the element that was given `id(key)`. */
    fun tapId(key: Any) = tap(at(key))

    /**
     * Presses at [from], goes to [to] in [seconds] and lets go after [rest] more; [lift] before it
     * starts is a long press. A gesture of the phone itself, which its app never hears of, is not [felt].
     */
    fun drag(from: Point, to: Point, seconds: Float, rest: Float = 0f, lift: Float = 0f, felt: Boolean = true) {
        move(from)
        if (film.touch) wait(0.1f)
        down(felt)
        wait(lift)
        during(seconds) { t ->
            // A flick leaves with its speed, so it must not slow down at its end.
            val way = if (rest > 0f) smooth(t) else t
            hand = Point(from.x + (to.x - from.x) * way, from.y + (to.y - from.y) * way)
            if (!felt) return@during
            if (film.touch) window.window.touchMove(0, hand.x, hand.y, millis()) else window.window.mouseMove(hand.x, hand.y)
        }
        wait(rest)
        up(felt)
    }

    /** Scrolls what is under the hand by [distance] in [seconds], as two fingers on a touchpad do. */
    fun scroll(distance: Float, seconds: Float) {
        var gone = 0f
        during(seconds) { t ->
            val to = distance * smooth(t)
            window.window.scroll(hand.x, hand.y, 0f, to - gone)
            gone = to
        }
    }

    /** Flings what is under the hand: it starts with [speed] pixels a second and runs out in [seconds]. */
    fun fling(speed: Float, seconds: Float) = during(seconds) { t ->
        window.window.scroll(hand.x, hand.y, 0f, speed / film.rate * minOf(1f, t * 12f) * (exp(-4f * t) - exp(-4f)))
    }

    /** Types [text], [perSecond] characters a second. */
    fun type(text: String, perSecond: Float = 14f) {
        var due = 0f
        for (char in text) {
            window.window.textInput(char.toString())
            due += film.rate / perSecond
            while (due >= 1f) {
                frame()
                due--
            }
        }
    }

    /** Presses the key [key] of [Keys] with [modifiers]. */
    fun key(key: String, modifiers: Modifiers = Modifiers.None) {
        window.window.keyDown(key, modifiers)
        frame()
        window.window.keyUp(key, modifiers)
    }

    // ---- Where things are ------------------------------------------------------------------

    /** The middle of the element that was given `id(key)`. */
    fun at(key: Any): Point = window.boundsOf(key).center

    /** The middle of the line that reads [text], the last one painted where there are several. */
    fun textAt(text: String, within: Any? = null): Point {
        // A message ends in spaces that keep room for its time.
        val accepts = { found: Found -> found.text?.trimEnd() == text && found.isVisible }
        val found = if (within == null) window.find(accepts) else window.find(within, accepts)
        check(found.isNotEmpty()) {
            "${film.name} at $now s: no \"$text\" among " + window.find { it.text != null && it.isVisible }.joinToString { "\"${it.text}\"" }
        }
        return found.last().center
    }

    // ---- What is drawn of the hand ---------------------------------------------------------

    private fun moveHand() {
        val step = 1f / film.rate
        press = (press + (if (pressed) step else -step) / 0.1f).coerceIn(0f, 1f)
        // A finger is there only while it is needed.
        if (film.touch) shown = (shown + if (pressed) step / 0.05f else -step / 0.35f).coerceIn(0f, 1f)
        ring += step
    }

    private fun drawHand() {
        val canvas = surface.canvas
        val radius = (if (film.touch) 17f else 9f) * (1f - 0.18f * smooth(press))
        Paint().use { paint ->
            paint.isAntiAlias = true
            val spread = ring / 0.45f
            if (spread < 1f) {
                paint.mode = PaintMode.STROKE
                paint.strokeWidth = 2f
                paint.color = color(0x2F6FEB, 0.7f * (1f - spread))
                canvas.drawCircle(hand.x, hand.y, radius + 18f * (1f - (1f - spread) * (1f - spread)), paint)
            }
            if (shown == 0f) return
            paint.mode = PaintMode.FILL
            // Its shadow in a few rings, light enough to read through and dark enough to be seen on white.
            for (i in 1..3) {
                paint.color = color(0x000000, 0.07f * shown)
                canvas.drawCircle(hand.x, hand.y + 1f, radius + i * 1.5f, paint)
            }
            paint.color = color(0xFFFFFF, (0.62f + 0.2f * press) * shown)
            canvas.drawCircle(hand.x, hand.y, radius, paint)
            paint.mode = PaintMode.STROKE
            paint.strokeWidth = 1.5f
            paint.color = color(0x2F6FEB, 0.9f * shown)
            canvas.drawCircle(hand.x, hand.y, radius - 0.75f, paint)
        }
    }

    private fun color(rgb: Int, alpha: Float): Int = (alpha * 255).roundToInt().coerceIn(0, 255) shl 24 or rgb
}
