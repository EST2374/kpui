package dev.kpui

import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Shows or hides the inspector of the window it is sent to (see [Window.inspecting]). The
 * window takes it when no element does, so binding a key is all an app does:
 *
 * ```
 * Kpui.keymap.bind("ctrl-shift-i", ToggleInspector)   // in debug builds
 * ```
 */
@ExperimentalKpuiApi
object ToggleInspector : Action

/**
 * What the inspector of one window collects and draws: the boxes painted in the frame, the views
 * that rendered or were laid out and why, and the timings of the frames before. It exists only
 * while [Window.inspecting] is on; the window asks whether it is there and does nothing else
 * while it is not.
 */
internal class Inspector {
    class Box(val id: ElementId?, val bounds: Rect, val label: String, val view: String?)

    class ViewEvent(val name: String, val rendered: Boolean, val why: String)

    /** [scene3d] says what the frame's 3D scenes cost, `null` when it drew none. */
    class Timing(val render: Float, val layout: Float, val paint: Float, val total: Float, val scene3d: String?)

    /** Boxes painted in this frame, each before those inside it, so the last that contains a point is the innermost. */
    val boxes = ArrayList<Box>()

    /** Whether paint records boxes; not while the inspector paints itself. */
    var recording = true

    /** Why the view that is about to render could not be reused, set where the window decides it. */
    var renderReason = "it is new"

    private val events = ArrayList<ViewEvent>()

    // What the last frame that rendered or laid out anything did, and which frame that was:
    // frames that only move the overlay along with the pointer do nothing worth showing.
    private var shownEvents: List<ViewEvent> = emptyList()
    private var shownFrame = 0L
    private var shownReused = 0

    private val timings = ArrayDeque<Timing>()

    fun beginFrame() {
        boxes.clear()
        events.clear()
        recording = true
        renderReason = "it is new"
    }

    fun rendered(view: View) {
        events.add(ViewEvent(nameOf(view), rendered = true, why = renderReason))
    }

    fun laidOut(view: View, why: String) {
        events.add(ViewEvent(nameOf(view), rendered = false, why = why))
    }

    /** Called after the frame's layout, when it is known how many views it showed. */
    fun viewsShown(frame: Long, shown: Int) {
        if (events.isEmpty() && shownFrame != 0L) return
        shownEvents = ArrayList(events)
        shownFrame = frame
        shownReused = max(0, shown - events.size)
    }

    fun endFrame(stats: FrameStats) {
        timings.addLast(
            Timing(
                stats.renderNanos / 1e6f, stats.layoutNanos / 1e6f, stats.paintNanos / 1e6f, stats.totalNanos / 1e6f,
                if (stats.scenes3d == 0) null else describe3d(stats),
            ),
        )
        while (timings.size > HISTORY) timings.removeFirst()
    }

    /** The innermost box under [point], if any. */
    fun boxAt(point: Point): Box? {
        for (i in boxes.indices.reversed()) if (boxes[i].bounds.contains(point)) return boxes[i]
        return null
    }

    /**
     * Draws the overlay on top of everything [window] painted: an outline and a tag for the box
     * under [pointer], and a panel with the timeline, the views and the box. Its elements take
     * no input, so the window below goes on working as usual.
     */
    fun paint(window: Window, pointer: Point?, engine: LayoutEngine) {
        recording = false
        val hovered = pointer?.let { boxAt(it) }
        window.pushTextStyle(TextStyle(color = TEXT, fontSize = 11f))
        try {
            if (hovered != null) {
                val b = hovered.bounds
                window.scene.quad(b, Corners.Zero, ACCENT.withAlpha(0.14f), Edges.all(1.5f), ACCENT)
                val tag = tag(hovered)
                val node = layOut(tag, window, engine, window.width, window.height)
                val above = b.y - node.height - 2f
                val x = (b.x).coerceIn(0f, max(0f, window.width - node.width))
                val y = if (above >= 0f) above else min(b.bottom + 2f, max(0f, window.height - node.height))
                tag.paint(Point(x - node.x, y - node.y), window)
            }
            val panel = panel(hovered)
            val node = layOut(panel, window, engine, min(PANEL_WIDTH, window.width), window.height)
            // In the corner away from the pointer, so that the panel does not hide what it describes.
            val right = window.width - node.width - MARGIN
            val bottom = window.height - node.height - MARGIN
            val onRight = pointer == null || !(pointer.x >= right && pointer.y >= bottom)
            val x = max(0f, if (onRight) right else MARGIN)
            panel.paint(Point(x - node.x, max(0f, bottom) - node.y), window)
        } finally {
            window.popTextStyle()
            recording = true
        }
    }

    private fun layOut(element: Div, window: Window, engine: LayoutEngine, width: Float, height: Float): LayoutNode {
        window.pushId("kpui.inspector")
        try {
            val node = element.layout(window)
            val root = LayoutNode(Style(display = Display.Flex, direction = FlexDirection.Column, alignItems = Align.Start), listOf(node))
            engine.compute(root, width, height, window.replacedNodes)
            window.replacedNodes.clear()
            return node
        } finally {
            window.popId()
        }
    }

    private fun tag(box: Box): Div = Div().apply {
        p(3.px, 6.px); rounded(4.px); bg(ACCENT); textColor(Color.White)
        add(Text(describe(box)))
    }

    private fun panel(hovered: Box?): Div {
        val panel = Div()
        panel.apply {
            col(); gap(6.px); p(10.px); w(Fraction(1f)); rounded(8.px)
            bg(BACKGROUND); border(1.px, Color.White.withAlpha(0.12f))
            add(Div().apply {
                row(); itemsCenter(); gap(8.px)
                add(Text("Inspector").weight(FontWeight.SemiBold).apply { style.fontSize = 12f })
                add(Text(if (shownFrame > 0) "frame $shownFrame" else "").apply { style.textColor = MUTED })
            })
            add(timeline())
            val last = timings.lastOrNull()
            if (last != null) {
                add(Text("last frame ${ms(last.total)} ms: render ${ms(last.render)}, layout ${ms(last.layout)}, paint ${ms(last.paint)}").apply { style.textColor = MUTED })
            }
            // Of the last frame that drew any: others come in between, for the pointer or a caret.
            val scene3d = timings.lastOrNull { it.scene3d != null }?.scene3d
            if (scene3d != null) add(Text(scene3d).apply { style.textColor = MUTED })
            val rendered = shownEvents.count { it.rendered }
            add(Text("$rendered rendered, ${shownEvents.size - rendered} laid out, $shownReused reused"))
            for (event in shownEvents.take(MAX_EVENTS)) {
                add(Div().apply {
                    row(); gap(6.px)
                    add(Div().apply { size(6.px); mt(4.px); flexNone(); rounded(3.px); bg(if (event.rendered) RENDER else LAYOUT) })
                    add(Text("${event.name}: ${event.why}").ellipsis().apply { style.grow = 1f; style.shrink = 1f; style.basis = Px.Zero })
                })
            }
            if (shownEvents.size > MAX_EVENTS) add(Text("and ${shownEvents.size - MAX_EVENTS} more").apply { style.textColor = MUTED })
            add(Div().apply { h(1.px); w(Fraction(1f)); bg(Color.White.withAlpha(0.12f)) })
            if (hovered == null) {
                add(Text("Point at something to see its box.").apply { style.textColor = MUTED })
            } else {
                add(Text(describe(hovered)).weight(FontWeight.SemiBold))
                if (hovered.id != null) add(Text("id ${hovered.id}").ellipsis().apply { style.textColor = MUTED })
                if (hovered.view != null) add(Text("in ${hovered.view}").apply { style.textColor = MUTED })
            }
        }
        return panel
    }

    /** One bar per frame, render, layout and paint stacked from the bottom; the line is 16.7 ms. */
    private fun timeline(): Div = Div().apply {
        row(); itemsEnd(); gap(1.px); h(TIMELINE_HEIGHT.px); w(Fraction(1f))
        style.position = Position.Relative
        add(Div().apply {
            absolute(); style.left = Px(0f); style.bottom = Px(16.7f * PX_PER_MS); w(Fraction(1f)); h(1.px)
            bg(Color.White.withAlpha(0.25f))
        })
        for (timing in timings) {
            add(Div().apply {
                col(); w(3.px); flexNone()
                val scale = min(1f, TIMELINE_HEIGHT / max(0.001f, timing.total * PX_PER_MS))
                add(Div().apply { h((timing.paint * PX_PER_MS * scale).px); bg(PAINT) })
                add(Div().apply { h((timing.layout * PX_PER_MS * scale).px); bg(LAYOUT) })
                add(Div().apply { h((timing.render * PX_PER_MS * scale).px); bg(RENDER) })
            })
        }
    }

    private fun describe(box: Box): String =
        "${box.label} · ${box.bounds.width.roundToInt()} × ${box.bounds.height.roundToInt()}"

    private fun describe3d(stats: FrameStats): String {
        val all = stats.trianglesCopied + stats.trianglesWorkedOut
        return "3D ${ms(stats.scene3dNanos / 1e6f)} ms: $all triangles, " +
            "${stats.trianglesWorkedOut} worked out, ${stats.trianglesSorted} sorted"
    }

    private fun ms(value: Float): String = ((value * 10f).roundToInt() / 10f).toString()

    private fun nameOf(view: View): String = view::class.simpleName ?: "View"

    companion object {
        /** Frames in the timeline. */
        const val HISTORY = 90
        const val MAX_EVENTS = 8
        const val PANEL_WIDTH = 340f
        const val MARGIN = 12f
        const val TIMELINE_HEIGHT = 40f
        const val PX_PER_MS = 2f

        val BACKGROUND = rgb(0x16181C)
        val TEXT = rgb(0xE6E8EC)
        val MUTED = rgb(0x9AA0AB)
        val ACCENT = rgb(0xE5407F)
        val RENDER = rgb(0x4C8DFF)
        val LAYOUT = rgb(0xF5A623)
        val PAINT = rgb(0x3DBE7A)
    }
}
