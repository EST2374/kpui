package dev.kpui

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * What a [Window] keeps of a [View] it rendered: the element tree, its layout nodes, the draw
 * operations and the hitboxes. While the view is unchanged, the window hands all of that out
 * again instead of rendering, laying out and painting the view (see `ViewElement`).
 *
 * The elements are those of one `render`; a view that renders again gets a new cache. That
 * keeps the question "does the view have to render?" to comparing what was recorded here with
 * the present. Layout nodes, operations and hitboxes are replaced whenever the kept elements
 * are laid out or painted again, which is what happens when only [stale] is set.
 */
internal class ViewCache(
    val window: Window,
    val view: View,
    /** Id of the view's own scope: [view] as a key under the element around it. */
    val id: ElementId,
    /** [Window] bumps its epoch when everything has to render again. */
    val epoch: Int,
    /** Text attributes the view inherited when it was laid out; different ones mean different text inside it. */
    var textStyle: TextStyle,
) {
    /** The [Inherited] values where the view rendered; `render` may have read any of them. */
    var inherited: InheritedValues? = null

    /** Id of the element around the view; with [view] it says where in the window the cache belongs. */
    val parentId: ElementId? get() = id.parent

    /** Taken before `render` runs, so a change that arrives while it runs is not lost. */
    val version: Any = view.version

    /**
     * Set when something only this window knows about changed: hover, focus, scrolling, time.
     * `render` cannot see any of that, so the elements it returned still stand; they are laid
     * out and painted again.
     */
    var stale = false

    /** Counts the layouts of the kept elements; [states] are listed once per pass. */
    var pass = 0

    /** False until render and layout went through; an exception in between leaves a husk. */
    var ready = false

    // The lists below stay `null` while they are empty. A window with thousands of cached views
    // walks all of them in every frame, and each list would be one more object to fetch.

    /** Other entities whose `state` was read while rendering or painting, and their versions then. */
    private var dependencies: ArrayList<Entity>? = null
    private var dependencyVersions: ArrayList<Any>? = null

    /**
     * Caches of the views embedded directly in this one: the first [childCount] of the array.
     * A plain array, because a list of thousands of rows adds to it in every frame it is laid
     * out, and Kotlin/Native's `ArrayList.add` is a call chain the JVM inlines away (M9).
     */
    var children: Array<ViewCache?>? = null
        private set

    /** How many of [children] are in use. */
    var childCount = 0
        private set

    /** Element state used by this view's own elements; kept alive while the cache is reused. */
    var states: ArrayList<ElementState>? = null
        private set

    var lastFrame = 0L
    var checkedFrame = 0L
    var checkedClean = false

    /** The frame in which the view rendered these elements. */
    var renderedFrame = 0L

    /** Set once `Kpui.staleReadCheck` heard about this view, so that it hears only once. */
    var staleReported = false

    var content: Element? = null
    var node: LayoutNode? = null

    // --- What painting produced -----------------------------------------------------------------

    var painted = false

    /** [LayoutNode.layoutPass] of [node] when it was painted: unchanged means same geometry. */
    var paintedPass = 0

    /**
     * Draw operations in window coordinates, valid while the view's box is at ([opsX], [opsY]);
     * `null` while the view draws nothing.
     */
    var ops: Scene? = null
    var opsX = 0f
    var opsY = 0f

    /**
     * True if [ops] lack something: a view inside this one lay outside the clip while this one
     * was painted and was left out. Such a picture is right only where it was taken, at
     * ([opsX], [opsY]) under [opsClip]; anywhere else other parts could be the visible ones.
     */
    val partial: Boolean get() = hidden != null
    var opsClip: Rect? = null

    /** False once another cache took this one's place in the window. */
    var registered = true

    /**
     * Hitboxes in paint order, valid while the box is at ([hitboxX], [hitboxY]) under [clip];
     * `null` while the view has none. They move in every frame the view moves, the operations
     * only when they are visible, which is why the two keep separate positions.
     */
    var hitboxes: HitboxList? = null
    var hitboxX = 0f
    var hitboxY = 0f
    var clip: Rect? = null

    // Bounds of everything [ops] draw, measured on first use.
    private var inkMeasured = false
    private var inkLeft = 0f
    private var inkTop = 0f
    private var inkRight = 0f
    private var inkBottom = 0f
    private var inkUnboundedX = false

    // Bounds of what was left out of a partial picture, so that the view as a whole can still
    // be told to lie outside a clip. An object of its own because few caches need it, and each
    // field here is more memory to fetch for all the others.
    private var hidden: Extent? = null

    private class Extent {
        var left = Float.POSITIVE_INFINITY
        var top = Float.POSITIVE_INFINITY
        var right = Float.NEGATIVE_INFINITY
        var bottom = Float.NEGATIVE_INFINITY
        var unboundedX = false

        fun include(left: Float, top: Float, right: Float, bottom: Float, unboundedX: Boolean) {
            this.left = min(this.left, left)
            this.top = min(this.top, top)
            this.right = max(this.right, right)
            this.bottom = max(this.bottom, bottom)
            if (unboundedX) this.unboundedX = true
        }
    }

    // --- Scratch values while this view is being laid out or painted ----------------------------

    var outer: ViewCache? = null
    var opStart = 0
    var floatStart = 0
    var intStart = 0
    var objectStart = 0
    var hitboxStart = 0
    var deferredStart = 0

    /** The popovers the view's elements deferred when it painted, see `Window.replayView`. */
    var popovers: ArrayList<KeptPopover>? = null
    var clipDepth = 0

    /** Records that the view read `state` of [entity], so a change of it renders the view again. */
    fun dependOn(entity: Entity) {
        if (entity.trackedBy === this) return
        entity.trackedBy = this
        val known = dependencies ?: ArrayList<Entity>(2).also { dependencies = it }
        val versions = dependencyVersions ?: ArrayList<Any>(2).also { dependencyVersions = it }
        // Views in between may have taken the mark over; repainting must not add the entity twice.
        if (ready) for (i in known.indices) if (known[i] === entity) return
        known.add(entity)
        versions.add(entity.version)
        entity.retainedBy(window)
    }

    fun addChild(cache: ViewCache) {
        var array = children
        if (array == null) {
            array = arrayOfNulls(2)
            children = array
        } else if (childCount == array.size) {
            array = array.copyOf(childCount * 2)
            children = array
        }
        array[childCount++] = cache
    }

    fun addState(state: ElementState) {
        (states ?: ArrayList<ElementState>(2).also { states = it }).add(state)
    }

    /**
     * Starts another layout of the kept elements. They say again which views are embedded in
     * this one and which element state they use, and what they painted before is void.
     */
    fun beginLayout() {
        children?.fill(null, 0, childCount)
        childCount = 0
        states?.clear()
        pass++
        stale = false
        painted = false
    }

    /**
     * Whether the view and everything it read are as they were when it rendered, so that
     * `render` would return the same elements again. Says nothing about [stale].
     */
    /** For the inspector: why [isCurrent] is false. */
    fun whyNotCurrent(): String {
        if (!ready) return "its last render did not finish"
        if (!view.cacheable) return "it is not cacheable"
        if (view.version !== version) return "it changed (state of its own, or notify)"
        val known = dependencies
        val versions = dependencyVersions
        if (known != null && versions != null) {
            for (i in known.indices) {
                if (known[i].version !== versions[i]) return "it read ${known[i]::class.simpleName ?: "an entity"}, which changed"
            }
        }
        return "it changed"
    }

    fun isCurrent(): Boolean {
        if (!ready || !view.cacheable || view.version !== version) return false
        val known = dependencies ?: return true
        val versions = dependencyVersions ?: return true
        for (i in known.indices) if (known[i].version !== versions[i]) return false
        return true
    }

    /** Ends this cache's claim on its entities; they stop asking [window] for frames. */
    fun release() {
        if (view.cache === this) view.cache = null
        view.releasedBy(window)
        view.hidden()
        val known = dependencies ?: return
        for (i in known.indices) {
            val entity = known[i]
            // The mark would otherwise keep this cache, and with it the view's elements, alive.
            if (entity.trackedBy === this) entity.trackedBy = null
            entity.releasedBy(window)
            if (entity is View) entity.hidden()
        }
    }

    /**
     * Takes over the arrays [replaced] kept its operations and hitboxes in. This view is about
     * to paint about as much as it did before, into memory that is already there.
     */
    fun takeBuffersOf(replaced: ViewCache) {
        ops = replaced.ops
        hitboxes = replaced.hitboxes
        replaced.ops = null
        replaced.hitboxes = null
    }

    fun opsChanged() { inkMeasured = false }

    /** Called before the view paints: what it left out last time no longer counts. */
    fun startCapture() {
        hidden = null
    }

    /**
     * Records that the picture being taken of this view lacks part of [inner], a view inside
     * it that is ([dx], [dy]) away from where its operations are valid. With [whole], all of
     * [inner] was left out; otherwise its operations are there and only what it lacks itself
     * is missing here too.
     */
    fun leftOut(inner: ViewCache, dx: Float, dy: Float, whole: Boolean) {
        val innerHidden = inner.hidden
        val innerOps = inner.ops
        // A view that draws nothing is not missing from anything.
        if (innerHidden == null && (!whole || innerOps == null || innerOps.size == 0)) return
        val extent = hidden ?: Extent().also { hidden = it }
        if (whole) {
            if (!inner.inkMeasured) inner.measureInk(innerOps)
            if (inner.inkTop <= inner.inkBottom) {
                extent.include(
                    inner.inkLeft + dx, inner.inkTop + dy, inner.inkRight + dx, inner.inkBottom + dy,
                    inner.inkUnboundedX,
                )
            }
        }
        if (innerHidden != null) {
            extent.include(
                innerHidden.left + dx, innerHidden.top + dy, innerHidden.right + dx, innerHidden.bottom + dy,
                innerHidden.unboundedX,
            )
        }
    }

    /** Moves [ops] by a whole number of device pixels of a window with the given [scale]. */
    fun translateOps(dx: Float, dy: Float, scale: Float) {
        ops?.translate(dx, dy, scale)
        if (inkMeasured) {
            inkLeft += dx; inkRight += dx
            inkTop += dy; inkBottom += dy
        }
    }

    /**
     * Whether the view, moved by ([dx], [dy]), can touch [area] with anything it draws: its
     * [ops] and what a [partial] picture left out. Errs on the side of `true`: the answer only
     * decides whether operations that would draw nothing are left out of the scene.
     */
    fun drawsInto(area: Rect, dx: Float, dy: Float): Boolean {
        val extent = hidden
        if (extent == null) {
            val scene = ops
            if (scene == null || scene.size == 0) return false
            if (!inkMeasured) measureInk(scene)
            if (inkBottom + dy < area.top || inkTop + dy > area.bottom) return false
            return inkUnboundedX || (inkRight + dx >= area.left && inkLeft + dx <= area.right)
        }
        if (!inkMeasured) measureInk(ops)
        val top = min(inkTop, extent.top)
        val bottom = max(inkBottom, extent.bottom)
        if (top > bottom || bottom + dy < area.top || top + dy > area.bottom) return false
        if (inkUnboundedX || extent.unboundedX) return true
        return max(inkRight, extent.right) + dx >= area.left && min(inkLeft, extent.left) + dx <= area.right
    }

    /** Measures what [scene], the view's [ops], draws; nothing if there is none. */
    private fun measureInk(scene: Scene?) {
        inkMeasured = true
        inkUnboundedX = false
        inkLeft = Float.POSITIVE_INFINITY
        inkTop = Float.POSITIVE_INFINITY
        inkRight = Float.NEGATIVE_INFINITY
        inkBottom = Float.NEGATIVE_INFINITY
        if (scene == null) return
        val f = scene.floats
        var at = 0
        var obj = 0
        for (i in 0 until scene.size) {
            val kind = scene.kinds[i].toInt()
            when (kind) {
                Scene.QUAD, Scene.PICTURE -> include(f[at], f[at + 1], f[at] + f[at + 2], f[at + 1] + f[at + 3])
                Scene.SHADOW -> {
                    val shadow = scene.objects[obj] as BoxShadow
                    // A blur reaches about three sigma, and sigma is half the blur radius.
                    val reach = max(0f, shadow.spread) + 2f * shadow.blur + 1f
                    include(
                        f[at] + shadow.offsetX - reach, f[at + 1] + shadow.offsetY - reach,
                        f[at] + f[at + 2] + shadow.offsetX + reach, f[at + 1] + f[at + 3] + shadow.offsetY + reach,
                    )
                }
                Scene.TEXT -> {
                    // A layout does not say how wide the box is that its lines are aligned in, so
                    // only the vertical extent is known; one line of slack covers tall glyphs.
                    val layout = scene.objects[obj] as TextLayout
                    val line = layout.height / max(1, layout.lineCount)
                    inkTop = min(inkTop, f[at + 1] - line)
                    inkBottom = max(inkBottom, f[at + 1] + layout.height + line)
                    inkUnboundedX = true
                }
                Scene.GLYPHS -> {
                    // The font is not at hand here. Ascenders, descenders and what leans out of
                    // a run to its sides all stay well within one font size of it.
                    val run = scene.objects[obj] as GlyphRun
                    val reach = run.size + 1f
                    val x = f[at] + f[at + 2]
                    val y = f[at + 1] + f[at + 3]
                    include(x - reach, y - 1.5f * reach, x + run.advance + reach, y + reach)
                }
                Scene.VECTOR -> {
                    val points = (scene.objects[obj] as Path).points
                    val scaleX = f[at + 2]
                    val scaleY = f[at + 3]
                    // The stroke may be absent; allowing for it anyway only errs on the safe side.
                    val reach = f[at + 4] * max(abs(scaleX), abs(scaleY)) + 1f
                    var j = 0
                    while (j + 1 < points.size) {
                        val x = f[at] + points[j] * scaleX
                        val y = f[at + 1] + points[j + 1] * scaleY
                        include(x - reach, y - reach, x + reach, y + reach)
                        j += 2
                    }
                }
            }
            at += Scene.FLOATS[kind]
            obj += Scene.OBJECTS[kind]
        }
    }

    private fun include(left: Float, top: Float, right: Float, bottom: Float) {
        inkLeft = min(inkLeft, left)
        inkTop = min(inkTop, top)
        inkRight = max(inkRight, right)
        inkBottom = max(inkBottom, bottom)
    }
}
