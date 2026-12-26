package dev.kpui

/**
 * Runs a test on a [VirtualClock] that is in place before anything else: models made in [block]
 * launch on it from their first moment on, and a `HeadlessWindow` made there uses it without
 * being told. What was the UI dispatcher before is back afterwards.
 *
 * ```
 * @Test
 * fun theNotesAreRead() = kpuiTest {
 *     val model = NotesModel(store)                     // launches its read in `init`
 *     val window = HeadlessWindow(400, 800) { NotesView(model) }
 *     window.settle()                                   // read, and slid in
 *     assertTrue(window.shows("Groceries"))
 * }
 * ```
 *
 * [block] gets the clock, for a test without a window: `kpuiTest { clock -> ... clock.advance(500) }`.
 * It returns nothing, as test runners want it.
 */
fun kpuiTest(clock: VirtualClock = VirtualClock(), block: (clock: VirtualClock) -> Unit) {
    val dispatcher = Kpui.hostDispatcher
    val outer = VirtualClock.current
    Kpui.hostDispatcher = clock
    VirtualClock.current = clock
    try {
        block(clock)
    } finally {
        Kpui.hostDispatcher = dispatcher
        VirtualClock.current = outer
    }
}

/**
 * Draws a window's frames until nothing asks for another and no coroutine of [clock] is at work,
 * see `HeadlessWindow.settle`. For the hosts of headless windows, which give it what it drives;
 * [drawFrame] may leave out turning the scene into pixels, which nobody sees on the way.
 */
@ExperimentalKpuiApi
fun settleFrames(
    clock: VirtualClock?,
    maxMillis: Long,
    background: Boolean,
    frameRequested: () -> Boolean,
    drawFrame: () -> Unit,
    advance: (millis: Long) -> Unit,
) {
    var moved = 0L
    drawFrame()
    while (true) {
        if (background) clock?.awaitBackground() else clock?.runCurrent()
        // A coroutine that waits for a frame's time is motion as well: a model that moves its
        // map or its list step by step.
        if (!frameRequested() && clock?.isDueWithin(FRAME_MILLIS) != true) return
        check(moved < maxMillis) {
            "The window still moves after $maxMillis ms, as if without an end. " +
                "Use advance(millis) there."
        }
        advance(FRAME_MILLIS)
        moved += FRAME_MILLIS
        drawFrame()
    }
}

private const val FRAME_MILLIS = 16L
