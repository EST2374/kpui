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

    internal fun reset() {
        renderNanos = 0L
        layoutNanos = 0L
        paintNanos = 0L
        totalNanos = 0L
        drawOps = 0
        viewsRendered = 0
    }
}
