package dev.kpui

/**
 * Marks API that exists for kpui's own tooling (the benchmark harness, tests). It can change or
 * disappear in any release, so applications must not build on it.
 */
@RequiresOptIn(
    level = RequiresOptIn.Level.ERROR,
    message = "Internal kpui API for benchmarks and tooling; it may change without notice.",
)
@Retention(AnnotationRetention.BINARY)
@Target(AnnotationTarget.CLASS, AnnotationTarget.PROPERTY, AnnotationTarget.FUNCTION)
annotation class InternalKpuiApi

/**
 * Where the time of one [Window.draw] went. The window fills a single instance again for every
 * frame and passes it to [Window.onFrameStats], so copy what you want to keep.
 *
 * Replaying the scene is the host's job and therefore not part of these numbers.
 */
@InternalKpuiApi
class FrameStats internal constructor() {
    /** Time spent inside `View.render()`, summed over all views rendered in the frame. */
    var renderNanos = 0L
        internal set

    /** Resolving styles, building layout nodes, measuring text and running flexbox. */
    var layoutNanos = 0L
        internal set

    /** Emitting draw operations and registering hitboxes. */
    var paintNanos = 0L
        internal set

    /** The whole of `draw`, including the bookkeeping after paint (hover, stale state, text cache). */
    var totalNanos = 0L
        internal set

    /** Number of operations in the finished scene. */
    var drawOps = 0
        internal set

    /** How many views had `render()` called. */
    var viewsRendered = 0
        internal set

    /**
     * Which views those were, in the order they rendered: a test names with it what a gesture may
     * render, `stats.rendered.map { it::class.simpleName }`. The list is the window's own and is
     * filled again for the next frame.
     */
    val rendered: List<View> get() = renderedViews
    internal val renderedViews = ArrayList<View>()

    /** How many [PaintScope.scene3d] were drawn; one in a view that replays what it painted is not. */
    var scenes3d = 0
        internal set

    /** Time spent in [PaintScope.scene3d] with the blocks that fill it, part of [paintNanos]. */
    var scene3dNanos = 0L
        internal set

    /**
     * Of the triangles in those scenes that face the camera and are not outside its view, how
     * many were copied from the frame before, because their mesh, its place, the camera and the
     * light were the same ([Scene3DScope]).
     */
    var trianglesCopied = 0
        internal set

    /** The others: how many were moved into the view and lit in this frame. */
    var trianglesWorkedOut = 0
        internal set

    /**
     * How many triangles were sorted: none when nothing moved, only those worked out once the
     * rest has stood still for a few frames, else all of a scene.
     */
    var trianglesSorted = 0
        internal set

    internal fun reset() {
        renderNanos = 0L
        layoutNanos = 0L
        paintNanos = 0L
        totalNanos = 0L
        drawOps = 0
        viewsRendered = 0
        renderedViews.clear()
        scenes3d = 0
        scene3dNanos = 0L
        trianglesCopied = 0
        trianglesWorkedOut = 0
        trianglesSorted = 0
    }
}
