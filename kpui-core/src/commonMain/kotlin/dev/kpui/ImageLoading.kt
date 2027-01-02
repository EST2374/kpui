package dev.kpui

import kotlin.math.ceil
import kotlin.math.max
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch

/**
 * A picture that is loaded when it is shown, at the size it is shown at: a photo of the phone's
 * gallery, a contact's portrait, the picture of a message. Show it with [img]; the element draws
 * its background as a placeholder until the picture has come, and draws itself again then.
 *
 * Platforms give requests of their own (`dev.kpui.android.ContentImage` decodes a `content://`
 * URI, `dev.kpui.desktop.FileImage` a file); an app subclasses it for any other place.
 */
abstract class ImageRequest {
    /**
     * Names the picture: requests with equal keys are the same picture, whatever size they are
     * shown at, and share what was loaded. A URI or a path is a good key.
     */
    abstract val key: Any

    /**
     * Decodes the picture so that it covers [width] × [height] pixels, keeping its aspect ratio
     * (one side may come out larger), or at its own size where it is smaller; `null` when it
     * cannot be read. Called on the UI thread: switch to a background dispatcher for the work.
     * It is cancelled when no element shows the picture any more.
     */
    abstract suspend fun load(width: Int, height: Int): Image?

    /**
     * The picture as it moves, for an element that plays it ([LoadedImg.play]): every frame of
     * an animated GIF, WebP or PNG, or `null` for a picture that stands still, as here. An app's own
     * request reads its bytes with [AnimatedImage.read] and gives `null` for a single frame.
     * Called as [load] is, on the UI thread, and cancelled in the same way.
     */
    open suspend fun loadAnimation(): AnimatedImage? = null

    override fun toString(): String = "ImageRequest($key)"
}

/**
 * Loads the pictures of [ImageRequest]s and keeps them, for every window: [Kpui.images].
 *
 * It runs at most [parallel] loads at a time, the one asked for last first, so that a fling
 * through a gallery loads where it stopped, not every row it passed. A load that no element
 * waits for any more is cancelled, or never started. What was loaded stays until the pictures
 * together take more than [maxBytes] (four bytes a pixel); then the ones used longest ago go,
 * and are loaded again when shown again. What a window shows stays also past the limit, since
 * what it draws holds its pixels anyway.
 *
 * A picture that could not be read (its [ImageRequest.load] gave `null` or threw) is not tried
 * again while it is shown: its element keeps the placeholder. [forget] or [clear] let it be
 * tried again, for example once the app may read it.
 *
 * The frames of a picture that is played ([LoadedImg.play]) take far more than the picture, so
 * they are not kept for later: they stay as long as an element shows them, and [maxBytes] does
 * not count them.
 */
class ImageLoader(maxBytes: Long = 64L * 1024 * 1024, parallel: Int = 4) {
    /** The most the kept pictures may take together, in bytes. */
    var maxBytes: Long = maxBytes
        set(value) {
            field = value
            trimUnseen(value)
        }

    /** How many loads run at once. */
    var parallel: Int = parallel
        set(value) {
            require(value > 0)
            field = value
            startNext()
        }

    /** A kept picture; [whole] when it came smaller than asked for, so it is the picture's own size. */
    private class Entry(val image: Image, var used: Long, val whole: Boolean) {
        val bytes: Long get() = image.width.toLong() * image.height * 4
    }

    /** Stands for the animation of the picture [key] where the picture itself stands for [key]. */
    internal data class Moving(val key: Any)

    /** An animation that elements show, and how many of them. */
    private class Playing(val animation: AnimatedImage) {
        var shownBy = 0
    }

    /**
     * A load asked for, waiting to start or running, with the elements waiting for it: the
     * request's picture, or its animation where [key] is [Moving].
     */
    private inner class Load(val key: Any, val request: ImageRequest, var width: Int, var height: Int, var asked: Long) {
        val waiting = ArrayList<Waiter>(2)
        var job: Job? = null
    }

    /** An element that waits for a picture: drawn again when it comes. */
    internal class Waiter(val window: Window, val id: ElementId) {
        var load: Any? = null

        // For one that plays: the animation it holds on to, and what names it.
        var animation: AnimatedImage? = null
        var moving: Moving? = null
    }

    /** What an element drew when it was painted last, in the window's frame [frame]: the picture [key], or none. */
    internal class Showing(val window: Window, val state: ElementState) {
        var key: Any? = null
        var frame = 0L
    }

    private val showing = HashSet<Showing>()

    private val kept = LinkedHashMap<Any, Entry>()
    // Keys whose load failed, oldest first, so that an element showing one does not ask again
    // on every frame: each failure invalidates it, and the next paint would want it again.
    private val failed = LinkedHashSet<Any>()
    private val loads = LinkedHashMap<Any, Load>()
    private val playing = HashMap<Moving, Playing>()
    private var bytes = 0L
    private var clock = 0L
    private var running = 0
    // The dispatcher a start waits on: a test's window can be disposed with its dispatcher
    // before the start runs, and then another dispatcher has to take it.
    private var startScheduledOn: CoroutineDispatcher? = null
    private var scope: CoroutineScope? = null

    /** The bytes the kept pictures take. */
    val keptBytes: Long get() = bytes

    /** How many pictures are kept. */
    val keptCount: Int get() = kept.size

    /** How many animations are held because an element shows them. */
    internal val playingCount: Int get() = playing.size

    /** How many loads wait to start or run. */
    val pendingCount: Int get() = loads.size

    /** The picture of [key] if one was loaded and is still kept, at whatever size it came. */
    fun cached(key: Any): Image? = entry(key)?.image

    private fun entry(key: Any): Entry? {
        val entry = kept[key] ?: return null
        entry.used = ++clock
        return entry
    }

    /**
     * The kept picture of [key] when it covers [width] × [height] pixels or is the whole picture,
     * else `null`; [cached] gives a smaller one to show meanwhile.
     */
    internal fun enough(key: Any, width: Int, height: Int): Image? {
        val entry = entry(key) ?: return null
        val image = entry.image
        return if (entry.whole || (image.width >= width && image.height >= height) || covers(image, width, height)) image else null
    }

    // Kept the aspect ratio and filled the box on one side: that is what `load` promises.
    private fun covers(image: Image, width: Int, height: Int): Boolean =
        image.width.toLong() * height >= image.height.toLong() * width && image.height >= height ||
            image.width.toLong() * height <= image.height.toLong() * width && image.width >= width

    /** Forgets every kept picture, as on the platform's signal that memory is low. */
    fun clear() {
        kept.clear()
        failed.clear()
        bytes = 0
    }

    /** Whether the picture of [key] could not be read; it is not tried again until [forget]. */
    fun hasFailed(key: Any): Boolean = key in failed

    /** Forgets the picture of [key], which changed (an edited photo): it is loaded again when shown. */
    fun forget(key: Any) {
        failed.remove(key)
        val moving = Moving(key)
        failed.remove(moving)
        // Elements that play the old one go on until they are gone; the next one reads it anew.
        playing.remove(moving)
        val entry = kept.remove(key) ?: return
        bytes -= entry.bytes
    }

    /**
     * Has [request] loaded at [width] × [height] pixels for [waiter], unless it is loading at that
     * size already, and moves it to the front of the queue.
     */
    internal fun want(request: ImageRequest, width: Int, height: Int, waiter: Waiter) =
        want(request.key, request, width, height, waiter)

    /**
     * The animation of [request] for [waiter], which holds it until [release], or `null` while
     * it loads, which this asks for, and for good when the picture stands still.
     */
    internal fun animation(request: ImageRequest, waiter: Waiter): AnimatedImage? {
        var moving = waiter.moving
        if (moving == null || moving.key != request.key) {
            release(waiter)
            moving = Moving(request.key)
            waiter.moving = moving
        }
        waiter.animation?.let { return it }
        val there = playing[moving]
        if (there == null) {
            want(moving, request, 0, 0, waiter)
            return null
        }
        there.shownBy++
        waiter.animation = there.animation
        return there.animation
    }

    private fun want(key: Any, request: ImageRequest, width: Int, height: Int, waiter: Waiter) {
        // The element shows another picture now (a row of a list that was reused).
        if (waiter.load != null && waiter.load != key) release(waiter)
        if (key in failed) return
        val load = loads[key]
        if (load != null) {
            load.asked = ++clock
            if (waiter !in load.waiting) load.waiting += waiter
            waiter.load = key
            // A larger size than the one on its way: the one that comes is too small, so the
            // element asks again when it is drawn with it.
            if (load.job == null) {
                load.width = max(load.width, width)
                load.height = max(load.height, height)
            }
            return
        }
        val created = Load(key, request, width, height, ++clock)
        created.waiting += waiter
        waiter.load = key
        loads[key] = created
        scheduleStart()
    }

    // Loads start after the frame that asked for them, when all its wishes are known: the ones
    // painted last are not always the ones that matter, but those asked for in the last frame are.
    private fun scheduleStart() {
        val dispatcher = Kpui.uiDispatcher
        if (startScheduledOn === dispatcher) return
        startScheduledOn = dispatcher
        val current = scope ?: CoroutineScope(SupervisorJob()).also { scope = it }
        current.launch(dispatcher) {
            if (startScheduledOn === dispatcher) startScheduledOn = null
            startNext()
        }
    }

    /** [waiter]'s element is gone: a load nobody waits for any more is not needed, nor an animation nobody shows. */
    internal fun release(waiter: Waiter) {
        val shown = waiter.animation
        if (shown != null) {
            waiter.animation = null
            val moving = waiter.moving!!
            val entry = playing[moving]
            // Another one by now if the picture was forgotten in between.
            if (entry != null && entry.animation === shown && --entry.shownBy == 0) playing.remove(moving)
        }
        val key = waiter.load ?: return
        waiter.load = null
        val load = loads[key] ?: return
        load.waiting.remove(waiter)
        if (load.waiting.isNotEmpty()) return
        loads.remove(key)
        val job = load.job
        if (job != null) {
            job.cancel()
            running--
            startNext()
        }
    }

    private fun startNext() {
        while (running < parallel) {
            // The one asked for last: on screen now.
            var next: Load? = null
            for (load in loads.values) if (load.job == null && (next == null || load.asked > next.asked)) next = load
            if (next == null) return
            start(next)
        }
    }

    private fun start(load: Load) {
        running++
        val current = scope ?: CoroutineScope(SupervisorJob()).also { scope = it }
        // The UI thread's dispatcher as it is now: a test sets its own.
        load.job = current.launch(Kpui.uiDispatcher) {
            val moving = load.key as? Moving
            if (moving != null) {
                // Damaged, or no longer there: the still picture stays, as far as it can be read.
                finish(load, moving, orNull({ finish(load, moving, null) }) { load.request.loadAnimation() })
            } else {
                // A picture that cannot be read keeps its placeholder; the others go on.
                finish(load, orNull({ finish(load, null) }) { load.request.load(load.width, load.height) })
            }
        }
    }

    /**
     * What [read] gives, or `null` when it fails, a timeout of its own included, which is a
     * cancellation as well. Only the load that was given up ends here: [release] has counted it
     * out. An error goes on to whoever handles those, after [broken] has given its place to the next.
     */
    private suspend fun <T> orNull(broken: () -> Unit, read: suspend () -> T?): T? = try {
        read()
    } catch (e: CancellationException) {
        currentCoroutineContext().ensureActive()
        null
    } catch (e: Exception) {
        null
    } catch (e: Throwable) {
        broken()
        throw e
    }

    private fun finish(load: Load, moving: Moving, animation: AnimatedImage?) {
        if (loads[moving] !== load) return
        loads.remove(moving)
        running--
        if (animation == null) {
            // Not asked again while it is shown; what the elements show stays right.
            fail(moving)
            for (waiter in load.waiting) waiter.load = null
        } else {
            val entry = Playing(animation)
            playing[moving] = entry
            for (waiter in load.waiting) {
                waiter.load = null
                waiter.animation = animation
                entry.shownBy++
                if (!waiter.window.isDisposed) waiter.window.invalidate(waiter.id)
            }
        }
        startNext()
    }

    private fun fail(key: Any) {
        failed += key
        if (failed.size > MAX_FAILED) failed.remove(failed.first())
    }

    private fun finish(load: Load, image: Image?) {
        val key = load.key
        if (loads[key] !== load) return
        loads.remove(key)
        running--
        if (image == null) {
            fail(key)
            // Nothing new to draw: the elements keep their placeholder without a frame.
            for (waiter in load.waiting) waiter.load = null
            startNext()
            return
        }
        val old = kept.remove(key)
        if (old != null) bytes -= old.bytes
        val whole = !covers(image, load.width, load.height)
        // A smaller one than kept stays out: the larger one serves both sizes. If more than the
        // smaller one is not to be had, the larger one is all there is too, or it would be asked
        // for again in every frame.
        val entry = if (old != null && old.bytes > image.width.toLong() * image.height * 4) {
            if (whole && !old.whole) Entry(old.image, 0, true) else old
        } else {
            Entry(image, 0, whole)
        }
        entry.used = ++clock
        kept[key] = entry
        bytes += entry.bytes
        // The picture that came stays even past the limit: trimmed away now, it would draw its
        // elements again, which would ask for it again, a load on every frame.
        trimUnseen(maxBytes, came = key)
        for (waiter in load.waiting) {
            waiter.load = null
            if (!waiter.window.isDisposed) waiter.window.invalidate(waiter.id)
        }
        startNext()
    }

    private companion object {
        // Enough for a screen of broken files; a key that fell out is tried once more.
        const val MAX_FAILED = 512
    }

    /**
     * Forgets the pictures used longest ago until the others take [limit] bytes at most, as when
     * the app is out of sight: what was on the screen last stays and is there at once when the
     * user returns. The one used last stays also where it alone takes more.
     */
    internal fun shrinkTo(limit: Long) = trim(limit, keep = setOfNotNull(kept.entries.maxByOrNull { it.value.used }?.key))

    /** Counts what [shown] says it drew as in use, until [hides]. */
    internal fun shows(shown: Showing) {
        showing += shown
    }

    /** The element of [shown] is gone. */
    internal fun hides(shown: Showing) {
        showing -= shown
    }

    // Trims to [limit], but keeps what the windows show and the picture that just [came]. Several
    // large pictures shown at once (a zoomed photo and the ones beside it) would otherwise drive
    // each other out for as long as they are shown, each load drawing the elements of another
    // without its picture: the photo flickers and never comes to rest.
    private fun trimUnseen(limit: Long, came: Any? = null) {
        if (bytes <= limit) return
        val seen = HashSet<Any>()
        if (came != null) seen += came
        for (shown in showing) {
            val key = shown.key ?: continue
            if (shown.window.stillShows(shown.state, shown.frame)) seen += key
        }
        trim(limit, seen)
    }

    private fun trim(limit: Long, keep: Set<Any>) {
        if (bytes <= limit) return
        // Pairs, not the map's own entries: on Kotlin/Native and in the browser those must not be
        // read any more once something was removed.
        for ((key, entry) in kept.toList().sortedBy { (_, entry) -> entry.used }) {
            if (bytes <= limit) break
            if (key in keep) continue
            kept.remove(key)
            bytes -= entry.bytes
        }
    }
}

/**
 * Shows the picture of an [ImageRequest], loaded when it is shown and at the size it is shown
 * at (see [ImageLoader]). It is a box of the size it is given (`size(...)`, `w(...)`, a grid's
 * cell), whose background (`bg(...)`) is the placeholder until the picture has come; a smaller
 * version loaded before shows instead while a larger one loads, or the picture of another
 * request ([placeholder]).
 *
 * An animated GIF, WebP or PNG shows its first frame, so that a grid of them stands still;
 * [play] has it move.
 */
@KpuiDsl
class LoadedImg(val request: ImageRequest) : Div() {
    private var fit = ObjectFit.Cover
    private var tint: Color? = null
    private var filter: ColorMatrix? = null
    private var placeholder: ImageRequest? = null
    private var plays = false
    private var playing = false

    /** How the picture fills the box: [ObjectFit.Cover] by default, as a grid's cells want. */
    fun fit(value: ObjectFit): LoadedImg = apply { fit = value }

    /** Draws the picture's shape in [color], or the picture as it is with `null`: [Img.tint]. */
    fun tint(color: Color?): LoadedImg = apply { tint = color }

    /** Draws the picture with its colours changed by [matrix], or as it is with `null`: [Img.colorFilter]. */
    fun colorFilter(matrix: ColorMatrix?): LoadedImg = apply { filter = matrix }

    /**
     * Shows [request]'s picture until this one has come, and where this one cannot be read: the
     * thumbnail a grid has loaded already, while the photo itself is decoded. It is not drawn
     * under the picture, so it does not show through where that is clear.
     */
    fun placeholder(request: ImageRequest?): LoadedImg = apply { placeholder = request }

    /**
     * Plays the picture if it moves ([ImageRequest.loadAnimation]): its first frame shows as a
     * still picture does, and it starts once its frames are read. Like [AnimatedImg] it costs
     * nothing between two frames and out of sight. With [playing] `false` it stops where it is,
     * and one that has not begun stays the still picture.
     */
    fun play(playing: Boolean = true): LoadedImg = apply {
        plays = true
        this.playing = playing
    }

    override val kind: String get() = "img"

    override fun describe(into: MutableList<String>) {
        super.describe(into)
        into.add("request=${request.key}")
        into.add("fit=$fit")
        tint?.let { into.add("tint=$it") }
        filter?.let { into.add("colorFilter=$it") }
        placeholder?.let { into.add("placeholder=${it.key}") }
        if (plays) into.add("playing=$playing")
    }

    override fun paintOverlay(bounds: Rect, cx: Window) {
        if (bounds.isEmpty) return
        val loader = Kpui.images
        if (plays) {
            val animation = animation(loader, cx)
            if (animation != null) {
                // Its frames are held by themselves; the still picture may go.
                (cx.state(elementId).slots[SHOWING] as ImageLoader.Showing?)?.key = null
                paintAnimation(animation, playing, bounds, fit, cx.state(elementId), cx, tint, filter)
                return
            }
        } else {
            stopWaiting(ANIMATION_WAITER, loader, cx)
        }
        val width = ceil(bounds.width * cx.scale).toInt()
        val height = ceil(bounds.height * cx.scale).toInt()
        var key = request.key
        var image = loader.enough(key, width, height)
        if (image == null) {
            loader.want(request, width, height, waiter(WAITER, loader, cx))
            image = loader.cached(key)
        } else {
            // What it waited for before, another picture (a reused row) or a larger size.
            stopWaiting(WAITER, loader, cx)
        }
        val meanwhile = placeholder
        if (meanwhile != null) {
            if (image != null) {
                stopWaiting(PLACEHOLDER_WAITER, loader, cx)
            } else {
                // At whatever size it is there: a sharper one is on its way already.
                key = meanwhile.key
                image = loader.cached(key)
                if (image == null) loader.want(meanwhile, width, height, waiter(PLACEHOLDER_WAITER, loader, cx))
            }
        }
        val showing = showing(loader, cx)
        showing.key = if (image != null) key else null
        showing.frame = cx.frameNumber
        if (image != null) paintImage(image, bounds, fit, null, cx, tint, filter)
    }

    private fun stopWaiting(slot: Any, loader: ImageLoader, cx: Window) {
        (cx.state(elementId).slots[slot] as ImageLoader.Waiter?)?.let(loader::release)
    }

    private fun showing(loader: ImageLoader, cx: Window): ImageLoader.Showing {
        val state = cx.state(elementId)
        (state.slots[SHOWING] as ImageLoader.Showing?)?.let { return it }
        val created = ImageLoader.Showing(cx, state)
        state.slots[SHOWING] = created
        loader.shows(created)
        state.onDrop { loader.hides(created) }
        return created
    }

    private fun animation(loader: ImageLoader, cx: Window): AnimatedImage? {
        val state = cx.state(elementId)
        val held = state.slots[ANIMATION_WAITER] as ImageLoader.Waiter?
        val before = held?.animation
        // One that is stopped before it began reads nothing.
        if (!playing && (before == null || held.moving?.key != request.key)) return null
        val animation = loader.animation(request, held ?: waiter(ANIMATION_WAITER, loader, cx))
        // Another picture than the one this element played before: that starts at its beginning.
        if (before != null && animation !== before) restartAnimation(state)
        return animation
    }

    private fun waiter(slot: Any, loader: ImageLoader, cx: Window): ImageLoader.Waiter {
        val state = cx.state(elementId)
        (state.slots[slot] as ImageLoader.Waiter?)?.let { return it }
        val created = ImageLoader.Waiter(cx, elementId)
        state.slots[slot] = created
        state.onDrop { loader.release(created) }
        return created
    }

    private companion object {
        val WAITER = Any()
        val SHOWING = Any()
        val PLACEHOLDER_WAITER = Any()
        val ANIMATION_WAITER = Any()
    }
}

/** Shows [request]'s picture, loaded when shown (see [LoadedImg]). */
fun img(request: ImageRequest, block: LoadedImg.() -> Unit = {}): LoadedImg = LoadedImg(request).apply(block)

/** Adds an element that shows [request]'s picture, loaded when shown (see [LoadedImg]). */
fun ParentElement.img(request: ImageRequest, block: LoadedImg.() -> Unit = {}): LoadedImg =
    add(LoadedImg(request).apply(block))
