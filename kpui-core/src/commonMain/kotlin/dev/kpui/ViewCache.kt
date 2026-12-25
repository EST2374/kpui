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

    /** Counts the full layouts of the kept elements, see [adoptedPass]. */
    var pass = 0

    /** False until render and layout went through; an exception in between leaves a husk. */
    var ready = false

    // --- Where the view sits, and whether something below it changed ------------------------------
    //
    // A change marks the way from its view to the root (Window.markPath): the elements on it
    // get `Element.dirtyBelow`, the caches on it [pathDirty]. A frame visits only what is marked,
    // so views beside the way are neither looked at nor laid out nor painted.

    /** The cache of the view whose elements embed this one, as of the last layout that did. */
    var parentCache: ViewCache? = null

    /** The element that showed this view last; the way up starts at it. */
    var element: ViewElement? = null

    /** Position of this cache among the [children] of [parentCache]. */
    var slot = 0

    /** [pass] of [parentCache] when it took this cache in; an older one means it was left out. */
    var adoptedPass = 0

    /** A view inside this one has to be visited; this one's own elements stand. */
    var pathDirty = false

    /**
     * The elements show one view twice under the same element. The two places share an id, so
     * a mark finds one of them; this view is laid out in full whenever it is visited.
     */
    var showsTwice: Boolean
        get() = embedding?.showsTwice ?: false
        set(value) { if (value || embedding != null) embedding().showsTwice = value }

    // What only a view with views inside it needs, in an object of its own: the thousands of
    // rows of a list have none, and each field more in every cache is memory to fetch for each
    // of them when the list is painted (see ViewCache's other comments on that).
    private var embedding: Embedding? = null

    private fun embedding(): Embedding = embedding ?: Embedding().also { embedding = it }

    private class Embedding {
        var showsTwice = false
        var previousChildren: Array<ViewCache?>? = null
        var previousCount = 0
        var pictureMap: PictureMap? = null
        var dirtySlots: IntArray? = null
        var dirtyCount = 0
        var canRepaintAround = false
        var pictureLoose = false
    }

    /** The frame of the last full layout of the elements, after which their element state was in use again. */
    var fullFrame = 0L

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

    // The children of the full layout before this one, while that one runs: those it does not
    // take in again are gone. Kept as the spare array afterwards.
    private var previousChildren: Array<ViewCache?>?
        get() = embedding?.previousChildren
        set(value) { if (value != null || embedding != null) embedding().previousChildren = value }
    private var previousCount: Int
        get() = embedding?.previousCount ?: 0
        set(value) { if (value != 0 || embedding != null) embedding().previousCount = value }

    /** The frame that visited this cache last; a second visit in it means the view is shown twice. */
    var lastFrame = 0L

    /** The frame in which the view rendered these elements. */
    var renderedFrame = 0L

    /** Set once `Kpui.staleReadCheck` heard about this view, so that it hears only once. */
    var staleReported = false

    var content: Element? = null
    var node: LayoutNode? = null

    // --- What painting produced -----------------------------------------------------------------

    var painted = false

    /**
     * When a canvas of this view wants to be painted again (`PaintScope.nextFrame`), on the
     * clock of `Window.frameTimeNanos`: the first frame at or after it finds the view stale.
     * [WAKE_WHEN_DRAWN] for a canvas out of sight, which the next frame that is drawn
     * for another reason looks at again, and 0 for none. Taken anew each time the view paints.
     */
    var wakeNanos = 0L

    /** How long after one frame the canvas that set [wakeNanos] wants the next; 0 if it did not say. */
    var wakeEveryNanos = 0L

    /** Whether the window has this cache in its list of those with a [wakeNanos]. */
    var waking = false

    /** [Window.paintTransformDepth] as this view began to paint, see ViewElement.paint. */
    var paintTransformDepth = 0

    /** How many turns the window's hitboxes had as this view began to paint: those after it are the view's own. */
    var turnStart = 0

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

    /** [Window.partialWalk] of the view around this one, back in force when this one is done. */
    var outerPartial = false

    // --- Repainting only what changed -------------------------------------------------------

    /** Where the embedded views lie in the picture; made the first time this view paints one. */
    var pictureMap: PictureMap?
        get() = embedding?.pictureMap
        set(value) { if (value != null || embedding != null) embedding().pictureMap = value }

    /**
     * Slots of the embedded views that a layout visited since the last paint, because a mark
     * led to them. With [canRepaintAround], only they paint.
     */
    var dirtySlots: IntArray?
        get() = embedding?.dirtySlots
        set(value) { if (value != null || embedding != null) embedding().dirtySlots = value }
    var dirtyCount: Int
        get() = embedding?.dirtyCount ?: 0
        set(value) { if (value != 0 || embedding != null) embedding().dirtyCount = value }

    /** Only views inside changed since the last picture, which is still there to copy from. */
    var canRepaintAround: Boolean
        get() = embedding?.canRepaintAround ?: false
        set(value) { if (value || embedding != null) embedding().canRepaintAround = value }

    /** A view inside painted its elements outside the clip into the picture, see Window.endViewPaint. */
    var pictureLoose: Boolean
        get() = embedding?.pictureLoose ?: false
        set(value) { if (value || embedding != null) embedding().pictureLoose = value }

    fun addDirtySlot(slot: Int) {
        var slots = dirtySlots
        if (slots == null) {
            slots = IntArray(4)
            dirtySlots = slots
        } else if (dirtyCount == slots.size) {
            slots = slots.copyOf(dirtyCount * 2)
            dirtySlots = slots
        }
        slots[dirtyCount++] = slot
    }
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
        window.addDependent(entity, this)
    }

    /** Takes [cache] in as the next view embedded in this one. */
    fun addChild(cache: ViewCache) {
        var array = children
        if (array == null) {
            array = arrayOfNulls(2)
            children = array
        } else if (childCount == array.size) {
            array = array.copyOf(childCount * 2)
            children = array
        }
        // Written only when they change: a list of thousands of rows takes them all in again
        // in every frame it is laid out in full, and a write costs more than a read there.
        if (cache.parentCache !== this) cache.parentCache = this
        if (cache.slot != childCount) cache.slot = childCount
        if (cache.adoptedPass != pass) cache.adoptedPass = pass
        array[childCount++] = cache
    }

    /** Whether [cache] is the embedded view at its slot, as one kept from an earlier layout is. */
    fun holds(cache: ViewCache): Boolean {
        if (cache.parentCache !== this) return false
        return holdsAt(cache.slot, cache)
    }

    /** Whether [cache] is the embedded view at [slot]. */
    fun holdsAt(slot: Int, cache: ViewCache): Boolean {
        val array = children ?: return false
        return slot < childCount && array[slot] === cache
    }

    /** Puts [fresh] where [replaced], a cache of the same view that rendered again, was. */
    fun replaceChild(replaced: ViewCache, fresh: ViewCache) {
        children!![replaced.slot] = fresh
        fresh.parentCache = this
        fresh.slot = replaced.slot
        fresh.adoptedPass = pass
    }

    /**
     * Starts a full layout of the kept elements. They say again which views are embedded in
     * this one, and what they painted before is void.
     */
    fun beginLayout(frame: Long) {
        // The embedded views of the last layout are compared with the new ones in [endLayout].
        val spare = previousChildren
        previousChildren = children
        previousCount = childCount
        children = spare
        childCount = 0
        pass++
        stale = false
        pathDirty = false
        painted = false
        fullFrame = frame
    }

    /**
     * Ends a full layout: hands the views it no longer embeds to [gone], which releases them at
     * the end of the frame unless another view took them in meanwhile.
     */
    fun endLayout(gone: ArrayList<ViewCache>) {
        val previous = previousChildren ?: return
        val count = previousCount
        // Mostly the same views in the same order: then none is gone, and the caches themselves
        // need not be fetched to tell.
        var same = count == childCount
        // None before and none now: then [children] can be `null`, where the only array this
        // cache ever made is the one in [previousChildren].
        if (same && count > 0) {
            val current = children!!
            for (i in 0 until count) {
                if (previous[i] !== current[i]) {
                    same = false
                    break
                }
            }
        }
        if (!same) {
            for (i in 0 until count) {
                val child = previous[i]!!
                if (child.parentCache === this && child.adoptedPass != pass) gone.add(child)
            }
        }
        previous.fill(null, 0, count)
        previousCount = 0
    }

    /** Calls [action] for each view embedded in this one that still counts this one as its place. */
    inline fun forEachOwnChild(action: (ViewCache) -> Unit) {
        val array = children ?: return
        for (i in 0 until childCount) {
            val child = array[i] ?: continue
            if (child.parentCache === this) action(child)
        }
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

    /**
     * Takes back this cache's claim on its entities until [takeHold], see `Window.detach`. Unlike
     * after [release], the views are still shown to their owners: they come back as they were.
     */
    fun letGo() {
        if (view.cache === this) view.cache = null
        view.releasedBy(window)
        val known = dependencies ?: return
        for (i in known.indices) {
            val entity = known[i]
            if (entity.trackedBy === this) entity.trackedBy = null
            entity.releasedBy(window)
        }
    }

    /** Claims the entities again that [letGo] gave up. */
    fun takeHold() {
        if (view.cache == null) view.cache = this
        view.retainedBy(window)
        val known = dependencies ?: return
        for (i in known.indices) known[i].retainedBy(window)
    }

    /** Ends this cache's claim on its entities; they stop asking [window] for frames. */
    fun release() {
        wakeNanos = 0L
        if (view.cache === this) view.cache = null
        view.releasedBy(window)
        view.hidden()
        val known = dependencies ?: return
        for (i in known.indices) {
            val entity = known[i]
            // The mark would otherwise keep this cache, and with it the view's elements, alive.
            if (entity.trackedBy === this) entity.trackedBy = null
            window.removeDependent(entity, this)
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
                Scene.QUAD, Scene.PICTURE, Scene.PLATFORM_VIEW -> include(f[at], f[at + 1], f[at] + f[at + 2], f[at + 1] + f[at + 3])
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
                Scene.LINE -> {
                    val reach = f[at + 6] / 2f + 1f
                    include(
                        f[at] + min(f[at + 2], f[at + 4]) - reach, f[at + 1] + min(f[at + 3], f[at + 5]) - reach,
                        f[at] + max(f[at + 2], f[at + 4]) + reach, f[at + 1] + max(f[at + 3], f[at + 5]) + reach,
                    )
                }
                Scene.PATH -> {
                    val path = scene.objects[obj] as Path
                    val points = path.coordinates
                    val reach = path.softReach() + 1f
                    var j = 0
                    while (j + 1 < path.coordinateCount) {
                        val x = f[at] + points[j]
                        val y = f[at + 1] + points[j + 1]
                        include(x - reach, y - reach, x + reach, y + reach)
                        j += 2
                    }
                }
                Scene.CIRCLE -> {
                    val x = f[at] + f[at + 2]
                    val y = f[at + 1] + f[at + 3]
                    val reach = f[at + 4] + 1f
                    include(x - reach, y - reach, x + reach, y + reach)
                }
                Scene.TRIANGLES -> include(f[at] + f[at + 2], f[at + 1] + f[at + 3], f[at] + f[at + 4], f[at + 1] + f[at + 5])
                Scene.PUSH_LAYER -> if (f[at + 4] != 0f) {
                    // What is in a turned layer is drawn elsewhere than its numbers say: it may
                    // reach anywhere.
                    inkTop = Float.NEGATIVE_INFINITY
                    inkBottom = Float.POSITIVE_INFINITY
                    inkUnboundedX = true
                }
                Scene.VECTOR -> {
                    val path = scene.objects[obj] as Path
                    val points = path.coordinates
                    val count = path.coordinateCount
                    val scaleX = f[at + 2]
                    val scaleY = f[at + 3]
                    // The stroke may be absent; allowing for it anyway only errs on the safe side.
                    val reach = f[at + 4] * max(abs(scaleX), abs(scaleY)) + path.softReach(scaleX, scaleY) + 1f
                    var j = 0
                    while (j + 1 < count) {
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

/**
 * Where the views embedded in a cached view lie in that view's picture, by slot (see
 * [ViewCache.slot]): the operations, floats, ints, objects and hitboxes each one added, counted
 * from the start of the picture, and the clip, clip depth and origin it was painted with. A
 * view in which only embedded views changed paints those again where they were and copies the
 * rest of its picture around them (`Window.repaintAround`), without visiting the others.
 *
 * Such a repaint moves the parts after a view whose picture got longer or shorter. Instead of
 * changing the numbers of all the slots after it, each repaint is kept as a shift that applies
 * to the slots after its own, and the shifts are worked into the numbers once there are many.
 */
internal class PictureMap {
    /** Counts the pictures; a slot recorded in an earlier one is not known in this one. */
    var picture = 0
        private set

    private var recorded = IntArray(0)

    // The highest slot recorded in this picture, and whether each came after the ones before.
    private var lastSlot = -1

    /**
     * Whether the views were recorded in the order of their slots, which is the order the
     * shifts and `Window.repaintAround` take them to lie in the picture in. Not so where a view
     * was taken in before one that paints earlier: a row a list measured on a marked way.
     */
    var inOrder = true
        private set

    // [KINDS] start and end pairs per slot, without the shifts.
    private var ranges = IntArray(0)
    private var depths = IntArray(0)
    private var clips = arrayOfNulls<Rect>(0)
    private var origins = FloatArray(0)

    // How far the picture has been moved as a whole since it was taken ([moved]), and how far
    // it had been when each slot was recorded.
    private var movedX = 0f
    private var movedY = 0f
    private var movedAt = FloatArray(0)

    private var shiftSlots = IntArray(0)
    private var shifts = IntArray(0)
    private var shiftCount = 0

    /** The view paints a new picture from scratch; what was recorded is void. */
    fun newPicture() {
        picture++
        shiftCount = 0
        lastSlot = -1
        inOrder = true
        movedX = 0f
        movedY = 0f
    }

    /**
     * The picture was moved by ([dx], [dy]) as it is, without painting (`Window.replayView`, for
     * a view that scrolled): the views in it are that far from where they were recorded.
     */
    fun moved(dx: Float, dy: Float) {
        movedX += dx
        movedY += dy
    }

    /** Whether the picture was moved since the view at [slot] was recorded. */
    fun movedSince(slot: Int): Boolean = movedAt[slot * 2] != movedX || movedAt[slot * 2 + 1] != movedY

    fun isRecorded(slot: Int): Boolean = slot < recorded.size && recorded[slot] == picture

    /** Where the part of kind [kind] (see [OPS] and the others) of the view at [slot] starts. */
    fun start(slot: Int, kind: Int): Int = ranges[slot * PAIRS + kind * 2] + shift(slot, kind)

    /** Where it ends. */
    fun end(slot: Int, kind: Int): Int = ranges[slot * PAIRS + kind * 2 + 1] + shift(slot, kind)

    fun depth(slot: Int): Int = depths[slot]
    fun clip(slot: Int): Rect? = clips[slot]

    /** Where the view at [slot] is painted from now: where it was, moved as the picture was since. */
    fun originX(slot: Int): Float = origins[slot * 2] + (movedX - movedAt[slot * 2])
    fun originY(slot: Int): Float = origins[slot * 2 + 1] + (movedY - movedAt[slot * 2 + 1])

    /**
     * Records the view at [slot]: where it was painted from, with what around it, and the
     * ranges of operations, floats, ints, objects and hitboxes it added to the picture. One
     * call with plain numbers: a picture of thousands of views records each of them.
     */
    fun record(
        slot: Int, depth: Int, clip: Rect?, originX: Float, originY: Float,
        opStart: Int, opEnd: Int, floatStart: Int, floatEnd: Int, intStart: Int, intEnd: Int,
        objectStart: Int, objectEnd: Int, boxStart: Int, boxEnd: Int,
    ) {
        if (slot >= recorded.size) reserve(slot + 1)
        if (recorded[slot] != picture) {
            if (slot > lastSlot) lastSlot = slot else inOrder = false
        }
        recorded[slot] = picture
        depths[slot] = depth
        clips[slot] = clip
        origins[slot * 2] = originX
        origins[slot * 2 + 1] = originY
        movedAt[slot * 2] = movedX
        movedAt[slot * 2 + 1] = movedY
        val r = ranges
        val at = slot * PAIRS
        if (shiftCount == 0) {
            r[at] = opStart; r[at + 1] = opEnd
            r[at + 2] = floatStart; r[at + 3] = floatEnd
            r[at + 4] = intStart; r[at + 5] = intEnd
            r[at + 6] = objectStart; r[at + 7] = objectEnd
            r[at + 8] = boxStart; r[at + 9] = boxEnd
        } else {
            set(slot, OPS, opStart, opEnd)
            set(slot, FLOATS, floatStart, floatEnd)
            set(slot, INTS, intStart, intEnd)
            set(slot, OBJECTS, objectStart, objectEnd)
            set(slot, HITBOXES, boxStart, boxEnd)
        }
    }

    private fun set(slot: Int, kind: Int, start: Int, end: Int) {
        val shift = shift(slot, kind)
        ranges[slot * PAIRS + kind * 2] = start - shift
        ranges[slot * PAIRS + kind * 2 + 1] = end - shift
    }

    /** The parts of the slots after [slot] moved by [deltas] (one number per kind). */
    fun shiftAfter(slot: Int, deltas: IntArray) {
        var any = false
        for (kind in 0 until KINDS) if (deltas[kind] != 0) any = true
        if (!any) return
        if (shiftCount == MAX_SHIFTS) settle()
        if (shiftCount == shiftSlots.size) {
            shiftSlots = shiftSlots.copyOf(maxOf(4, shiftCount * 2))
            shifts = shifts.copyOf(shiftSlots.size * KINDS)
        }
        shiftSlots[shiftCount] = slot
        for (kind in 0 until KINDS) shifts[shiftCount * KINDS + kind] = deltas[kind]
        shiftCount++
    }

    private fun shift(slot: Int, kind: Int): Int {
        var total = 0
        for (i in 0 until shiftCount) if (shiftSlots[i] < slot) total += shifts[i * KINDS + kind]
        return total
    }

    /** Works the shifts into the numbers of the slots, once per [MAX_SHIFTS] repaints. */
    private fun settle() {
        val count = recorded.size
        for (i in 0 until shiftCount) {
            val after = shiftSlots[i]
            for (slot in after + 1 until count) {
                val at = slot * PAIRS
                for (kind in 0 until KINDS) {
                    val delta = shifts[i * KINDS + kind]
                    ranges[at + kind * 2] += delta
                    ranges[at + kind * 2 + 1] += delta
                }
            }
        }
        shiftCount = 0
    }

    private fun reserve(slots: Int) {
        if (slots <= recorded.size) return
        val capacity = maxOf(slots, recorded.size * 2, 4)
        val old = recorded.size
        recorded = recorded.copyOf(capacity)
        // Slots that were never recorded must not look recorded in picture 0.
        recorded.fill(-1, old, capacity)
        ranges = ranges.copyOf(capacity * PAIRS)
        depths = depths.copyOf(capacity)
        clips = clips.copyOf(capacity)
        origins = origins.copyOf(capacity * 2)
        movedAt = movedAt.copyOf(capacity * 2)
    }

    companion object {
        const val OPS = 0
        const val FLOATS = 1
        const val INTS = 2
        const val OBJECTS = 3
        const val HITBOXES = 4
        const val KINDS = 5
        private const val PAIRS = KINDS * 2
        private const val MAX_SHIFTS = 32
    }
}
