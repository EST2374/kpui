package dev.kpui

import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min

// ---------------------------------------------------------------------------------------------
// Text
// ---------------------------------------------------------------------------------------------

/**
 * A run of text. It inherits colour, size, weight and so on from its ancestors and wraps at the
 * width its parent gives it.
 */
@KpuiDsl
class Text(val content: String) : Element(), Styled {
    override val style = Style()
    private var maxLines = Int.MAX_VALUE
    private var ellipsis = false
    private var resolved = TextStyle()

    /** Font size. */
    fun size(value: Px) { style.fontSize = value.value }
    fun color(value: Color) { style.textColor = value }
    fun weight(value: FontWeight) { style.fontWeight = value }
    fun maxLines(count: Int) { maxLines = count }

    /** Keeps the text on one line and cuts it off with "…" when it does not fit. */
    fun ellipsis() { maxLines = 1; ellipsis = true }

    override fun buildLayout(cx: Window): LayoutNode {
        val textStyle = cx.textStyle.refine(style)
        resolved = textStyle
        return LayoutNode(style, measure = { knownWidth, _, availableWidth, _ ->
            val layout = when {
                knownWidth != null -> cx.text.layout(content, textStyle, knownWidth, maxLines, ellipsis)
                availableWidth.isInfinite() ->
                    cx.text.layout(content, textStyle, Float.POSITIVE_INFINITY, maxLines, false)
                else -> {
                    val single = cx.text.layout(content, textStyle, Float.POSITIVE_INFINITY, maxLines, false)
                    val floor = if (ellipsis) 0f else single.minIntrinsicWidth
                    if (single.maxIntrinsicWidth <= availableWidth) single
                    else cx.text.layout(content, textStyle, max(availableWidth, ceil(floor)), maxLines, ellipsis)
                }
            }
            Size(knownWidth ?: ceil(layout.width), layout.height)
        })
    }

    override fun paint(origin: Point, cx: Window) {
        if (style.display == Display.None) return
        val bounds = boundsAt(origin, cx)
        val insets = style.padding + style.borderWidths
        // Lay out at the width layout decided on, not at the pixel-snapped one: snapping can
        // shave off a fraction of a pixel, which would be enough to wrap the last character.
        val width = (node.width - insets.horizontal).coerceAtLeast(0f)
        val layout = cx.text.layout(content, resolved, width, maxLines, ellipsis)
        cx.scene.add(DrawOp.Text(layout, bounds.x + insets.left, bounds.y + insets.top))
    }
}

// ---------------------------------------------------------------------------------------------
// Images
// ---------------------------------------------------------------------------------------------

enum class ObjectFit { Fill, Contain, Cover }

/** Displays an [Image]. Without an explicit size it uses the image's own, keeping the aspect ratio. */
@KpuiDsl
class Img(val image: Image) : Element(), Styled {
    override val style = Style()
    private var fit = ObjectFit.Cover

    fun fit(value: ObjectFit) { fit = value }

    override fun buildLayout(cx: Window): LayoutNode = LayoutNode(style, measure = { knownW, knownH, availW, _ ->
        val w = image.width.toFloat()
        val h = image.height.toFloat()
        when {
            knownW != null && knownH != null -> Size(knownW, knownH)
            knownW != null -> Size(knownW, if (w > 0f) knownW * h / w else 0f)
            knownH != null -> Size(if (h > 0f) knownH * w / h else 0f, knownH)
            availW.isFinite() && w > availW && availW > 0f -> Size(availW, availW * h / w)
            else -> Size(w, h)
        }
    })

    override fun paint(origin: Point, cx: Window) {
        if (style.display == Display.None) return
        val bounds = boundsAt(origin, cx)
        if (bounds.isEmpty || image.width == 0 || image.height == 0) return
        val iw = image.width.toFloat()
        val ih = image.height.toFloat()
        var source = Rect(0f, 0f, iw, ih)
        var target = bounds
        when (fit) {
            ObjectFit.Fill -> {}
            ObjectFit.Cover -> {
                val scale = max(bounds.width / iw, bounds.height / ih)
                val sw = bounds.width / scale
                val sh = bounds.height / scale
                source = Rect((iw - sw) / 2f, (ih - sh) / 2f, sw, sh)
            }
            ObjectFit.Contain -> {
                val scale = min(bounds.width / iw, bounds.height / ih)
                val tw = iw * scale
                val th = ih * scale
                target = Rect(bounds.x + (bounds.width - tw) / 2f, bounds.y + (bounds.height - th) / 2f, tw, th)
            }
        }
        cx.scene.add(DrawOp.Picture(image, target, source, style.radii.clampTo(target.width, target.height)))
    }
}

// ---------------------------------------------------------------------------------------------
// Vector icons
// ---------------------------------------------------------------------------------------------

/**
 * A single-colour vector shape, GPUI's `svg()`. The path is given in a square view box (24 by
 * default, as most icon sets use) and scaled to the element's size. The colour is the inherited
 * text colour unless [color] is called.
 */
@KpuiDsl
class Icon(val path: Path, private val viewBox: Float = 24f) : Element(), Styled {
    override val style = Style()
    private var strokeWidth: Float? = null
    private var color = Color.Black

    fun color(value: Color) { style.textColor = value }

    /** Draws the outline instead of filling the shape; [width] is in view-box units. */
    fun stroke(width: Float = 2f) { strokeWidth = width }

    override fun buildLayout(cx: Window): LayoutNode {
        color = style.textColor ?: cx.textStyle.color
        return LayoutNode(style, measure = { knownW, knownH, _, _ ->
            Size(knownW ?: knownH ?: 16f, knownH ?: knownW ?: 16f)
        })
    }

    override fun paint(origin: Point, cx: Window) {
        if (style.display == Display.None) return
        val bounds = boundsAt(origin, cx).inset(style.padding)
        val side = min(bounds.width, bounds.height)
        if (side <= 0f) return
        val scale = side / viewBox
        val x = bounds.x + (bounds.width - side) / 2f
        val y = bounds.y + (bounds.height - side) / 2f
        val stroke = strokeWidth
        cx.scene.add(
            DrawOp.Vector(
                path, x, y, scale, scale,
                fill = if (stroke == null) color else null,
                stroke = if (stroke != null) color else null,
                strokeWidth = stroke ?: 0f,
            ),
        )
    }
}

// ---------------------------------------------------------------------------------------------
// Custom drawing
// ---------------------------------------------------------------------------------------------

/** Drawing surface handed to [Canvas]; coordinates are relative to the element's top-left corner. */
class PaintScope internal constructor(
    val width: Float,
    val height: Float,
    /** Text attributes inherited from the surrounding elements. */
    val textStyle: TextStyle,
    private val origin: Point,
    private val cx: Window,
) {
    fun quad(
        bounds: Rect,
        fill: Fill?,
        radius: Float = 0f,
        borderWidth: Float = 0f,
        borderColor: Color = Color.Transparent,
    ) {
        cx.scene.add(
            DrawOp.Quad(
                bounds.offset(origin.x, origin.y), Corners.all(radius).clampTo(bounds.width, bounds.height),
                fill, Edges.all(borderWidth), borderColor,
            ),
        )
    }

    fun path(path: Path, fill: Color? = null, stroke: Color? = null, strokeWidth: Float = 1f) {
        cx.scene.add(DrawOp.Vector(path, origin.x, origin.y, 1f, 1f, fill, stroke, strokeWidth))
    }

    fun line(from: Point, to: Point, color: Color, width: Float = 1f) {
        path(Path().moveTo(from.x, from.y).lineTo(to.x, to.y), stroke = color, strokeWidth = width)
    }

    fun text(content: String, x: Float, y: Float, style: TextStyle = textStyle) {
        cx.scene.add(DrawOp.Text(cx.text.layout(content, style), origin.x + x, origin.y + y))
    }
}

/** An element you paint yourself, for charts, gauges and the like. Give it a size with `w`/`h`. */
@KpuiDsl
class Canvas(private val draw: PaintScope.() -> Unit) : Element(), Styled {
    override val style = Style()
    private var textStyle = TextStyle()

    override fun buildLayout(cx: Window): LayoutNode {
        textStyle = cx.textStyle.refine(style)
        return LayoutNode(style, measure = { knownW, knownH, _, _ -> Size(knownW ?: 0f, knownH ?: 0f) })
    }

    override fun paint(origin: Point, cx: Window) {
        if (style.display == Display.None) return
        val bounds = boundsAt(origin, cx)
        PaintScope(bounds.width, bounds.height, textStyle, bounds.origin, cx).draw()
    }
}

// ---------------------------------------------------------------------------------------------
// Virtualised list
// ---------------------------------------------------------------------------------------------

/**
 * A vertically scrolling list of [count] rows that are all [itemHeight] tall, GPUI's
 * `uniform_list`. Only the rows in view are built, so it stays fast with very long lists.
 */
class UniformList(
    private val count: Int,
    private val itemHeight: Float,
    private val item: Div.(Int) -> Unit,
) : Div() {
    init {
        style.overflowY = Overflow.Scroll
    }

    override fun prepare(cx: Window) {
        val state = cx.state(elementId)
        // The viewport height is only known after layout, so the previous frame's value decides
        // which rows to build; the first frame assumes the list could fill the window.
        val viewport = (state.slots[VIEWPORT] as? Float) ?: cx.height
        val firstVisible = floor(state.scrollY / itemHeight).toInt()
        val from = (firstVisible - OVERSCAN).coerceIn(0, max(0, count))
        val to = (firstVisible + ceil(viewport / itemHeight).toInt() + OVERSCAN).coerceIn(from, count)

        children.clear()
        if (from > 0) child(filler("kpui.before", from * itemHeight))
        val build = item
        for (index in from until to) {
            val row = filler(index, itemHeight)
            row.build(index)
            child(row)
        }
        if (to < count) child(filler("kpui.after", (count - to) * itemHeight))
    }

    private fun filler(key: Any, height: Float): Div {
        val box = Div()
        box.id(key)
        box.style.height = Px(height)
        return box
    }

    override fun paintOverlay(bounds: Rect, cx: Window) {
        val state = cx.state(elementId)
        val previous = state.slots[VIEWPORT] as? Float
        state.slots[VIEWPORT] = bounds.height
        // If the guess was too small, rows are missing at the bottom: draw again.
        if (previous == null || previous < bounds.height) cx.requestAnimationFrame()
    }

    private companion object {
        const val VIEWPORT = "kpui.viewport"
        const val OVERSCAN = 3
    }
}

// ---------------------------------------------------------------------------------------------
// Builder functions
// ---------------------------------------------------------------------------------------------

/** Creates a standalone [Div]; use it as the root of `render()`. */
fun div(block: Div.() -> Unit = {}): Div = Div().apply(block)

/** Adds a [Div] to this element. */
fun ParentElement.div(block: Div.() -> Unit = {}): Div = child(Div().apply(block))

fun text(content: String, block: Text.() -> Unit = {}): Text = Text(content).apply(block)

fun ParentElement.text(content: String, block: Text.() -> Unit = {}): Text = child(Text(content).apply(block))

fun ParentElement.img(image: Image, block: Img.() -> Unit = {}): Img = child(Img(image).apply(block))

/** Adds a vector icon from SVG path data (the `d` attribute of a `<path>`). */
fun ParentElement.icon(svgPath: String, viewBox: Float = 24f, block: Icon.() -> Unit = {}): Icon =
    child(Icon(Path.svg(svgPath), viewBox).apply(block))

fun ParentElement.icon(path: Path, viewBox: Float = 24f, block: Icon.() -> Unit = {}): Icon =
    child(Icon(path, viewBox).apply(block))

/** Adds an element that is painted by [draw]. Size it with [block], e.g. `{ h(120.px) }`. */
fun ParentElement.canvas(block: Canvas.() -> Unit = {}, draw: PaintScope.() -> Unit): Canvas =
    child(Canvas(draw).apply(block))

/**
 * Adds a virtualised list. [block] styles the list itself (give it a height or `flex1()`),
 * [item] builds the row for an index:
 *
 * ```
 * uniformList(count = names.size, itemHeight = 32.px, block = { flex1() }) { index ->
 *     text(names[index])
 * }
 * ```
 */
fun ParentElement.uniformList(
    count: Int,
    itemHeight: Px,
    block: Div.() -> Unit = {},
    item: Div.(Int) -> Unit,
): UniformList = child(UniformList(count, itemHeight.value, item).apply(block))

/** Adds empty space that takes up all free room along a flex container's main axis. */
fun ParentElement.spacer(): Div = child(Div().apply { flex1() })
