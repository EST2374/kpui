package dev.kpui

import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

// ---------------------------------------------------------------------------------------------
// Text
// ---------------------------------------------------------------------------------------------

/**
 * A run of text. It inherits colour, size, weight and so on from its ancestors and wraps at the
 * width its parent gives it.
 *
 * Stretches of it can look their own way ([span]): `text("Read the guide").span(9, 14) { bold() }`,
 * or built piece by piece, `text { append("Read "); span("the guide") { bold() } }`. It stays
 * one text, shaped, wrapped and cut off as a whole.
 */
@KpuiDsl
class Text(content: String) : Element(), Styled {
    /** What the text says: what it was made with and what [append] and [span] added. */
    var content: String = content
        private set

    override val style = Style()

    // Stretches with a look of their own, in the order they were given, and what they come to
    // with the style the text inherits: the runs a text system gets.
    private var spans: ArrayList<TextSpan>? = null
    private var runs: List<StyleRun> = emptyList()

    // The spans that take clicks, each with an element that stands for it towards the window:
    // never part of the layout and never painted, but registered as a hitbox wherever the
    // span's characters are, so that clicks, the pointer's shape, Tab and a screen reader find
    // it as they find a button. And the spans' boxes in the layout painted last, four numbers
    // each, with where each span's boxes end.
    private var linkSpans: ArrayList<TextSpan>? = null
    internal var links: Array<Div>? = null
        private set
    // Per span that takes clicks, whether it is hovered or pressed where that changes its look.
    private var linkStates: IntArray? = null
    private var linkBoxes: FloatArray? = null
    private var linkEnds: IntArray? = null
    private var linkLayout: TextLayout? = null
    private var maxLines = Int.MAX_VALUE
    private var ellipsis = false
    private var oneLine = false
    private var resolved = Unresolved

    // What the last layout and paint of this element worked out. A view that is not rendered
    // again lays out and paints the same element many times, mostly to the same result.
    private var inherited: TextStyle? = null
    private var natural: TextLayout? = null
    private var painted: TextLayout? = null
    private var paintedWidth = 0f

    /** What a screen reader reads this text as; [Role.Text] by default, a heading for instance. */
    internal var semanticRole: Role? = null

    /** Sets what a screen reader reads this text as, e.g. [Role.Heading]. */
    fun role(role: Role): Text = apply { semanticRole = role }

    /**
     * A text has no id of its own: it takes no input, and lookups find it by what it says
     * (`shows("...")`, `clickText("...")`). This is here so that `id(...)` in a text's block is
     * an error that says so, instead of naming the element around it when that one is in reach
     * (FEEDBACK.md, apps 113). Give the id to a `div` around the text.
     */
    @Deprecated(
        "A text has no id: find it by what it says (shows, clickText), or put it in div { id(...) }.",
        level = DeprecationLevel.ERROR,
    )
    @Suppress("UNUSED_PARAMETER")
    fun id(key: Any): Text = this

    /** Adds [text] to the end of what this text says, in the text's own look. For building a text. */
    fun append(text: String): Text = apply { content += text }

    /**
     * Gives the characters from [start] up to [end] a look of their own: in [block], the
     * styling functions for text (`bold()`, `italic()`, `textColor(…)`, `fontWeight(…)`,
     * `fontFamily(…)`, `underline()`, `lineThrough()`) and `bg(…)` for a colour behind them.
     * Everything else stays the text's: its size, line height and alignment, and it is still
     * one text that wraps where a line is full, not where a span ends.
     *
     * Where spans overlap, a later one wins in what it sets.
     *
     * With [TextSpan.onClick] the stretch takes clicks, as a link in a sentence does.
     */
    fun span(start: Int, end: Int, block: TextSpan.() -> Unit): Text {
        require(start in 0..end && end <= content.length) { "A span from $start to $end in a text of ${content.length} characters" }
        if (end > start) {
            val list = spans ?: ArrayList<TextSpan>().also { spans = it }
            val span = TextSpan(start, end).apply(block)
            list.add(span)
            if (span.clickHandler != null) (linkSpans ?: ArrayList<TextSpan>().also { linkSpans = it }).add(span)
        }
        return this
    }

    /** Adds [text] to the end of this text with a look of its own, see [span]. */
    fun span(text: String, block: TextSpan.() -> Unit): Text {
        val start = content.length
        content += text
        return span(start, content.length, block)
    }

    /** Font size. */
    fun size(value: Px): Text = apply { style.fontSize = value.value }

    // Without this, a forgotten `.px` would compile: a spacing scale (as kpui-components has
    // one) adds `size(steps)` for every `Styled`, which sets the size of the box.
    @Deprecated(
        "On a text, size() is the font size and takes pixels: size(14.px). Give its box a size with w() and h().",
        level = DeprecationLevel.ERROR,
    )
    @Suppress("UNUSED_PARAMETER")
    fun size(steps: Int): Text = this

    // The same for half steps of the scale.
    @Deprecated(
        "On a text, size() is the font size and takes pixels: size(14.px). Give its box a size with w() and h().",
        level = DeprecationLevel.ERROR,
    )
    @Suppress("UNUSED_PARAMETER")
    fun size(steps: Float): Text = this

    fun color(value: Color): Text = apply { style.textColor = value }
    fun weight(value: FontWeight): Text = apply { style.fontWeight = value }
    fun maxLines(count: Int): Text = apply { maxLines = count }

    /**
     * Cuts the text off with "…" when it does not fit: on one line, or on as many as [maxLines]
     * says, whichever of the two is called first.
     */
    fun ellipsis(): Text = apply {
        if (maxLines == Int.MAX_VALUE) maxLines = 1
        ellipsis = true
    }

    /**
     * Keeps the text on one line, however narrow its box, and makes it exactly as wide as its
     * characters. Other texts are rounded up to a whole pixel, so that they never wrap at the
     * width they asked for; in a row of single-line texts each character stays where one text
     * of them all would put it, as in a line of code coloured token by token.
     */
    fun singleLine(): Text = apply { oneLine = true; maxLines = 1; ellipsis = false }

    // Stretches of the text that are marked, see [underline] and [highlight]: start, end and
    // colour (0 for the text's own) three by three, the underlined ones first; and their boxes
    // in the layout painted last, four numbers each, with where each mark's boxes end.
    private var marks: IntArray? = null
    private var markCount = 0
    private var underlines = 0
    private var markBoxes: FloatArray? = null
    private var markEnds: IntArray? = null
    private var markFills: Array<Fill?>? = null
    private var markedLayout: TextLayout? = null

    /**
     * Draws a line under the characters from [start] up to [end] (offsets into [content]), in
     * [color] or the text's own: the letter that chooses a menu's entry, a link inside a
     * sentence. The glyphs stay what they are, so the text takes the same room with it. Offsets
     * outside the text are cut to it.
     */
    fun underline(start: Int, end: Int, color: Color? = null): Text = apply { mark(start, end, color?.argb ?: 0, under = true) }

    /**
     * Paints [color] behind the characters from [start] up to [end] (offsets into [content]):
     * the letters a search matched. Like a selection, it covers the lines' height, and one
     * stretch per direction where the text changes it.
     */
    fun highlight(start: Int, end: Int, color: Color): Text = apply { mark(start, end, color.argb, under = false) }

    private fun mark(start: Int, end: Int, argb: Int, under: Boolean) {
        val from = start.coerceIn(0, content.length)
        val to = end.coerceIn(0, content.length)
        if (to <= from) return
        var list = marks ?: IntArray(3).also { marks = it }
        if (markCount * 3 == list.size) list = list.copyOf(list.size * 2).also { marks = it }
        var at = markCount * 3
        if (under) {
            // Underlines first: paint tells the two kinds apart by where they are.
            at = underlines * 3
            list.copyInto(list, at + 3, at, markCount * 3)
            underlines++
        }
        list[at] = from
        list[at + 1] = to
        list[at + 2] = argb
        markCount++
        markedLayout = null
    }

    /**
     * The boxes of the marks in [layout], worked out once for a layout so that paint only reads
     * them: for a highlight the stretch of its line, for an underline the line to draw.
     */
    private fun markBoxesIn(layout: TextLayout): FloatArray {
        val kept = markBoxes
        if (kept != null && markedLayout === layout) return kept
        val list = marks!!
        val ends = markEnds?.takeIf { it.size == markCount } ?: IntArray(markCount).also { markEnds = it }
        val fills = markFills?.takeIf { it.size == markCount } ?: arrayOfNulls<Fill>(markCount).also { markFills = it }
        var boxes = FloatArray(markCount * 4)
        var count = 0
        for (m in 0 until markCount) {
            val own = layout.selectionBoxes(list[m * 3], list[m * 3 + 1])
            if (count + own.size > boxes.size) boxes = boxes.copyOf(maxOf(count + own.size, boxes.size * 2))
            own.copyInto(boxes, count)
            if (m < underlines) {
                var at = count
                while (at < count + own.size) {
                    val shaped = (layout as? ShapedTextLayout)?.underlineAt(boxes[at + 1])
                    if (shaped != null) {
                        boxes[at + 1] = shaped.x
                        boxes[at + 3] = shaped.y
                    } else {
                        // A layout that does not say where its font draws the line: near the
                        // bottom of the line's box, where most do.
                        val thickness = max(1f, floor(resolved.fontSize / 14f + 0.5f))
                        boxes[at + 1] = boxes[at + 1] + boxes[at + 3] * 0.86f
                        boxes[at + 3] = thickness
                    }
                    at += 4
                }
            }
            count += own.size
            ends[m] = count
            val argb = list[m * 3 + 2]
            fills[m] = if (argb == 0) resolved.color else Color(argb)
        }
        markBoxes = boxes
        markedLayout = layout
        return boxes
    }

    override fun buildLayout(cx: Window): LayoutNode {
        val from = cx.textStyle
        val kept = keptNode
        val restyled = linkSpans != null && run {
            layoutLinks(cx)
            linkStatesChanged(cx)
        }
        // Everything else the node depends on is fixed when the element is built.
        if (kept != null && !restyled && (from === inherited || from == inherited)) {
            inherited = from
            return kept
        }
        inherited = from
        val textStyle = from.refine(style)
        resolved = textStyle
        val runs = resolveRuns(textStyle)
        this.runs = runs
        natural = null
        painted = null
        val measuring = measuring ?: Measuring().also { measuring = it }
        measuring.cx = cx
        return LayoutNode(style, measure = measuring).apply {
            // A paragraph from the right is the mirror image of its box: padding and border too.
            rtl = textStyle.direction == TextDirection.Rtl
            baseline = measuring
        }
    }

    // What the layout asks of this text, its size and its baseline, as one object that stays
    // with the element and answers in plain numbers ([LeafMeasure]). It reads what the last
    // [buildLayout] resolved, as the node that call made is the one that is asked.
    private var measuring: Measuring? = null

    private inner class Measuring : LeafMeasure() {
        lateinit var cx: Window

        override fun measurePacked(knownWidth: Float, knownHeight: Float, availableWidth: Float, availableHeight: Float): Long {
            val textStyle = resolved
            val layout = when {
                oneLine -> cx.text.layout(content, textStyle, runs, Float.POSITIVE_INFINITY, 1, ellipsis).also { natural = it }
                !knownWidth.isNaN() -> layoutAt(knownWidth, cx)
                // With its ellipsis: where a hard break cuts the text off, the ellipsis takes room
                // at any width, and painting needs that room to show every letter before it.
                availableWidth.isInfinite() ->
                    cx.text.layout(content, textStyle, runs, Float.POSITIVE_INFINITY, maxLines, ellipsis).also { natural = it }
                else -> {
                    val single = cx.text.layout(content, textStyle, runs, Float.POSITIVE_INFINITY, maxLines, ellipsis)
                    natural = single
                    val floor = if (ellipsis) 0f else single.minIntrinsicWidth
                    if (max(single.maxIntrinsicWidth, single.width) <= availableWidth) single
                    else cx.text.layout(content, textStyle, runs, max(availableWidth, ceil(floor)), maxLines, ellipsis)
                }
            }
            val width = if (!knownWidth.isNaN()) knownWidth else if (oneLine) layout.width else ceil(layout.width)
            return packSize(width, layout.height)
        }

        // At the width painting lays it out at, so the layout comes from the cache.
        override fun baseline(width: Float, height: Float): Float = layoutAt(width, cx).firstBaseline
    }

    /**
     * The layout in a box [width] wide inside. Most texts were measured without a width and
     * then given the room they asked for: that layout is the one at this width too, line for
     * line ([staysAt]), so no second one is made of every such text.
     */
    private fun layoutAt(width: Float, cx: Window): TextLayout {
        if (oneLine) return cx.text.layout(content, resolved, runs, Float.POSITIVE_INFINITY, maxLines, ellipsis)
        val free = natural
        if (free != null && free.staysAt(width)) return free
        return cx.text.layout(content, resolved, runs, width, maxLines, ellipsis)
    }

    /**
     * Makes the elements of the spans that take clicks, once, and gives each its id and its
     * look for this frame, as a `div` among the text's siblings would get them: the window reads
     * both from the element of a hitbox.
     */
    private fun layoutLinks(cx: Window) {
        val spans = linkSpans!!
        var links = links
        if (links == null || links.size != spans.size) {
            val text = content
            val index = indexInParent
            links = Array(spans.size) { n ->
                val span = spans[n]
                val link = Div()
                link.id(span.key ?: LinkKey(index, n))
                link.onClick(span.clickHandler!!)
                link.focusable()
                link.cursorPointer()
                link.label(text.substring(span.start, span.end).trim())
                // The window has what it hovers or presses laid out again only where a look
                // depends on it; the element itself paints nothing, the text takes the look.
                span.hoverStyle?.let { link.hover {} }
                span.activeStyle?.let { link.active {} }
                link
            }
            this.links = links
            linkLayout = null
        }
        for (link in links) link.layout(cx)
    }

    /**
     * Whether the spans that look different when hovered or pressed are so now, and keeps it
     * in [linkStates]; true when that changed since the last layout.
     */
    private fun linkStatesChanged(cx: Window): Boolean {
        val links = links ?: return false
        val spans = linkSpans!!
        var states = linkStates
        var changed = false
        if (states == null || states.size != links.size) {
            states = IntArray(links.size)
            linkStates = states
        }
        for (n in links.indices) {
            val span = spans[n]
            if (span.hoverStyle == null && span.activeStyle == null) continue
            val id = links[n].idOrNull ?: continue
            var state = 0
            if (span.hoverStyle != null && cx.isHovered(id)) state = state or TextSpan.HOVERED
            if (span.activeStyle != null && cx.isActive(id)) state = state or TextSpan.PRESSED
            if (state != states[n]) {
                states[n] = state
                changed = true
            }
        }
        return changed
    }

    /**
     * Registers the hitboxes of the spans that take clicks, one for each line a span is on,
     * and draws the focus ring of the one the keyboard is on. ([x], [y]) is where [layout]
     * starts, in layout coordinates.
     */
    private fun paintLinks(links: Array<Div>, layout: TextLayout, x: Float, y: Float, cx: Window) {
        val spans = linkSpans!!
        if (linkBoxes == null || linkEnds?.size != links.size || linkLayout !== layout) {
            val made = IntArray(links.size)
            var all = FloatArray(links.size * 4)
            var count = 0
            for (n in links.indices) {
                val start = spans[n].start
                val end = spans[n].end
                // Line by line, so that the spaces a wrapped line ends with, which hang over
                // its edge, are not part of the stretch that ends the line.
                for (line in layout.lineAt(Caret(start))..layout.lineAt(Caret(end, upstream = true))) {
                    val from = max(start, layout.lineStart(line))
                    val to = min(end, layout.lineEnd(line))
                    if (to <= from) continue
                    val own = layout.selectionBoxes(from, to)
                    if (count + own.size > all.size) all = all.copyOf(max(count + own.size, all.size * 2))
                    own.copyInto(all, count)
                    // A layout that knows only carets answers with a box as tall as itself.
                    val lineTop = layout.lineTop(line)
                    val lineBottom = lineTop + layout.lineHeight(line)
                    for (box in count until count + own.size step 4) {
                        val top = max(all[box + 1], lineTop)
                        all[box + 3] = min(all[box + 1] + all[box + 3], lineBottom) - top
                        all[box + 1] = top
                    }
                    count += own.size
                }
                made[n] = count
            }
            linkBoxes = all
            linkEnds = made
            linkLayout = layout
        }
        val boxes = linkBoxes!!
        val ends = linkEnds!!
        var at = 0
        for (n in links.indices) {
            val link = links[n]
            val id = link.idOrNull
            if (id == null) {
                at = ends[n]
                continue
            }
            val focused = cx.isFocusVisible(id)
            while (at < ends[n]) {
                val bounds = cx.transformedBounds(x + boxes[at], y + boxes[at + 1], boxes[at + 2], boxes[at + 3])
                cx.pushHitbox(id, bounds.x, bounds.y, bounds.width, bounds.height, link)
                cx.popHitbox()
                if (focused) {
                    val color = spanStyle(spans[n]).textColor ?: resolved.color
                    cx.scene.quad(bounds.inset(-FOCUS_RING), Corners.all(FOCUS_RING + 1f), null, Edges.all(FOCUS_RING), color)
                }
                at += 4
            }
        }
    }

    override fun keepText(cache: TextLayoutCache) {
        val runs = runs.takeIf { it.isNotEmpty() }
        natural?.let { cache.remember(content, resolved, Float.POSITIVE_INFINITY, maxLines, ellipsis, it, runs) }
        // The same layout twice is found again as the first: a new element is measured before it is painted.
        painted?.let { if (it !== natural) cache.remember(content, resolved, paintedWidth, maxLines, ellipsis, it, runs) }
    }

    /** The stretches of [content] with the look [spans] give them on top of [base]. */
    private fun resolveRuns(base: TextStyle): List<StyleRun> {
        val spans = spans ?: return emptyList()
        // Where a span starts or ends the look can change.
        val cuts = IntArray(spans.size * 2 + 1)
        var count = 0
        for (span in spans) {
            cuts[count++] = span.start
            cuts[count++] = span.end
        }
        cuts[count++] = content.length
        cuts.sort(0, count)
        val result = ArrayList<StyleRun>(count)
        var from = 0
        for (c in 0 until count) {
            val to = cuts[c]
            if (to <= from) continue
            var look = base
            var background: Fill? = null
            for (span in spans) {
                if (span.start > from || span.end < to) continue
                val own = spanStyle(span)
                look = look.refine(own)
                own.background?.let { background = it }
            }
            // Of a span's style only what a stretch can have of its own.
            if (look !== base) {
                look = look.copy(
                    fontSize = base.fontSize, lineHeight = base.lineHeight, align = base.align, shadow = base.shadow,
                    direction = base.direction,
                )
                if (look == base) look = base
            }
            val last = result.lastOrNull()
            if (last != null && last.style == look && last.background == background) {
                result[result.size - 1] = StyleRun(to, look, background)
            } else {
                result.add(StyleRun(to, look, background))
            }
            from = to
        }
        // One stretch in the text's own look: nothing a text system has to know.
        if (result.size == 1 && result[0].style === base && result[0].background == null) return emptyList()
        return result
    }

    /** [span]'s look now: its own, or the one it has while hovered or pressed. */
    private fun spanStyle(span: TextSpan): Style {
        if (span.hoverStyle == null && span.activeStyle == null) return span.style
        val states = linkStates ?: return span.style
        val n = linkSpans!!.indexOf(span)
        return if (n < 0 || n >= states.size) span.style else span.styleIn(states[n])
    }

    override val kind: String get() = "text"

    override fun describe(into: MutableList<String>) {
        into.add("content=\"$content\"")
        into.add("style=$style")
        spans?.forEach {
            into.add(
                "span=${it.start}..${it.end} ${it.style}" + (if (it.clickHandler != null) " onClick" else "") +
                    (it.key?.let { key -> " #$key" } ?: "") +
                    (it.hoverStyle?.let { block -> " hover=" + StyleScope(Style()).apply(block).style } ?: "") +
                    (it.activeStyle?.let { block -> " active=" + StyleScope(Style()).apply(block).style } ?: ""),
            )
        }
        if (maxLines != Int.MAX_VALUE) into.add("maxLines=$maxLines")
        if (ellipsis) into.add("ellipsis")
        if (oneLine) into.add("singleLine")
        marks?.let { list ->
            for (m in 0 until markCount) {
                val kind = if (m < underlines) "underline" else "highlight"
                into.add("$kind=${list[m * 3]}..${list[m * 3 + 1]}/${list[m * 3 + 2].toUInt().toString(16)}")
            }
        }
    }

    override fun paint(origin: Point, cx: Window) = paintAt(origin.x, origin.y, cx)

    internal override fun paintAt(originX: Float, originY: Float, cx: Window) {
        if (style.display == Display.None) return
        // The same numbers as `boundsAt` and adding up the insets give, without the objects:
        // a page of text paints thousands of these in every frame it scrolls.
        val padding = style.padding
        val border = style.borderWidths
        // From the right, what the style says of the left is the right side.
        val start = padding.left + border.left
        val end = padding.right + border.right
        val left = if (node.rtl) end else start
        val top = padding.top + border.top
        // Lay out at the width layout decided on, not at the pixel-snapped one: snapping can
        // shave off a fraction of a pixel, which would be enough to wrap the last character.
        val width = if (oneLine) Float.POSITIVE_INFINITY else (node.width - (start + end)).coerceAtLeast(0f)
        var layout = painted
        if (layout == null || width != paintedWidth) {
            layout = layoutAt(width, cx)
            painted = layout
            paintedWidth = width
        }
        // The box's corner is a layout point the transforms of the containers around make
        // painted; the insets come along, scaled as everything on the way is.
        val scale = cx.paintScale()
        val x = originX + node.x + style.translateX
        val y = originY + node.y + style.translateY
        val textX = cx.transformedPointX(x) + scale * left
        val textY = cx.transformedPointY(y) + scale * top
        val look = beginLook(style, originX, originY, cx)
        if (markCount == 0) {
            cx.scene.text(layout, textX, textY)
        } else {
            val boxes = markBoxesIn(layout)
            val ends = markEnds!!
            val fills = markFills!!
            // Highlights behind the glyphs, underlines over them.
            var at = if (underlines > 0) ends[underlines - 1] else 0
            for (m in underlines until markCount) {
                while (at < ends[m]) {
                    cx.scene.fill(textX + boxes[at], textY + boxes[at + 1], boxes[at + 2], boxes[at + 3], fills[m]!!)
                    at += 4
                }
            }
            cx.scene.text(layout, textX, textY)
            at = 0
            for (m in 0 until underlines) {
                while (at < ends[m]) {
                    cx.scene.fill(textX + boxes[at], textY + boxes[at + 1], boxes[at + 2], boxes[at + 3], fills[m]!!)
                    at += 4
                }
            }
        }
        if (cx.inspector != null) cx.inspectBox(null, boundsAt(Point(originX, originY), cx), "text \"${content.take(24)}\"")
        val links = links
        if (links != null) paintLinks(links, layout, x + left, y + top, cx)
        endLook(look, cx)
    }

    private companion object {
        /** How wide the ring around a span the keyboard is on is drawn. */
        const val FOCUS_RING = 1.5f
    }
}

// What a text's style is before its first layout: one for all of them, they are never read.
private val Unresolved = TextStyle()

/** The key of the element that stands for a span that takes clicks, among its text's siblings. */
private data class LinkKey(val text: Int, val span: Int)

/**
 * A stretch of a [Text] with a look of its own, from [start] up to [end]: what [Text.span]
 * hands to its block. It takes the styling functions every [Styled] takes; a text uses what
 * they say about the text (colour, weight, family, slant, underline, strikethrough) and the
 * background.
 */
@KpuiDsl
class TextSpan internal constructor(val start: Int, val end: Int) : Styled {
    override val style = Style()

    internal var clickHandler: ((ClickEvent) -> Unit)? = null
    internal var key: Any? = null
    internal var hoverStyle: (StyleScope.() -> Unit)? = null
    internal var activeStyle: (StyleScope.() -> Unit)? = null

    /**
     * Makes the stretch take clicks, as a link in a sentence: [handler] runs on a click or tap
     * anywhere on its characters, on every line it is on, and on Enter or Space when the
     * keyboard is on it, which Tab moves there. The pointer shows a hand over it, and a screen
     * reader finds it as a button named by its characters. How it looks stays what the span
     * says: give it a colour or an underline.
     */
    fun onClick(handler: (ClickEvent) -> Unit): TextSpan = apply { clickHandler = handler }

    /**
     * Names the stretch as `id(key)` names an element, for one that takes clicks ([onClick]):
     * a test finds it with `window.click(key)`, and the focus stays on it when the texts
     * around it change places. Unique among the elements beside the text.
     */
    fun id(key: Any): TextSpan = apply { this.key = key }

    /**
     * How the stretch looks while the pointer is over it, on top of its own look, as
     * `Div.hover` is for an element: `hover { bg(…) }`, `hover { textColor(…) }`. Only a
     * stretch that takes clicks ([onClick]) knows where the pointer is; the whole stretch
     * changes, on every line it is on. Of the block, what a stretch can have of its own counts
     * (see [Text.span]); a weight or a family that changes the width wraps the text anew.
     * Repeated calls add up.
     */
    fun hover(block: StyleScope.() -> Unit): TextSpan = apply { hoverStyle = chained(hoverStyle, block) }

    /** How the stretch looks while it is pressed, on top of [hover]'s look; see there. */
    fun active(block: StyleScope.() -> Unit): TextSpan = apply { activeStyle = chained(activeStyle, block) }

    /** The look of the stretch while it is hovered ([HOVERED]) or pressed ([PRESSED]) as [state] says. */
    internal fun styleIn(state: Int): Style {
        if (state == 0) return style
        val look = style.copy()
        val scope = StyleScope(look)
        if (state and HOVERED != 0) hoverStyle?.invoke(scope)
        if (state and PRESSED != 0) activeStyle?.invoke(scope)
        return look
    }

    internal companion object {
        const val HOVERED = 1
        const val PRESSED = 2

        private fun chained(first: (StyleScope.() -> Unit)?, second: StyleScope.() -> Unit): StyleScope.() -> Unit =
            if (first == null) second else { { first(this); second(this) } }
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
    private var tint: Color? = null
    private var tintsAsText = false
    private var filter: ColorMatrix? = null

    fun fit(value: ObjectFit): Img = apply { fit = value }

    /**
     * Draws the image's shape in [color], or the image as it is with `null`: only how opaque
     * each of its pixels is counts then. For an icon that comes as a picture, such as the white
     * one of another app's notification.
     */
    fun tint(color: Color?): Img = apply {
        tint = color
        tintsAsText = false
    }

    /** [tint] with the colour of the text around it, as an [icon] has it. */
    fun tint(): Img = apply { tintsAsText = true }

    /**
     * Draws the image with its colours changed by [matrix], or as it is with `null`: a photo's
     * filter or its brightness, a map's tiles in the dark. The renderer changes them as it
     * draws, in every frame; the image keeps its pixels. A [tint] leaves no colours to change
     * and wins over it.
     */
    fun colorFilter(matrix: ColorMatrix?): Img = apply { filter = matrix }

    override val kind: String get() = "img"

    override fun describe(into: MutableList<String>) {
        // An image has no equality of its own: the same object, or another one.
        into.add("image=${image.width}x${image.height}@${image.hashCode()}")
        into.add("style=$style")
        into.add("fit=$fit")
        if (tintsAsText) into.add("tint=text") else tint?.let { into.add("tint=$it") }
        filter?.let { into.add("colorFilter=$it") }
    }

    override fun buildLayout(cx: Window): LayoutNode {
        if (tintsAsText) tint = style.textColor ?: cx.textStyle.color
        return keptNode ?: LayoutNode(style, measure = { knownW, knownH, availW, _ ->
            imageSize(image.width.toFloat(), image.height.toFloat(), knownW, knownH, availW)
        })
    }

    override fun paint(origin: Point, cx: Window) {
        if (style.display == Display.None) return
        val bounds = boundsAt(origin, cx)
        if (bounds.isEmpty) return
        val look = beginLook(style, origin.x, origin.y, cx)
        paintImage(image, bounds, fit, null, cx, tint, filter)
        endLook(look, cx)
    }

}

/** The size of an image of [w] × [h] pixels with what is set of its box, keeping the aspect ratio. */
internal fun imageSize(w: Float, h: Float, knownW: Float?, knownH: Float?, availW: Float): Size = when {
    knownW != null && knownH != null -> Size(knownW, knownH)
    knownW != null -> Size(knownW, if (w > 0f) knownW * h / w else 0f)
    knownH != null -> Size(if (h > 0f) knownH * w / h else 0f, knownH)
    availW.isFinite() && w > availW && availW > 0f -> Size(availW, availW * h / w)
    else -> Size(w, h)
}

/**
 * Draws [image] into [bounds] as [fit] says, with rounded corners: [radii], or the style's of
 * the drawn area when `null`. With a [tint] it is the image's shape in that colour, else its
 * colours go through [filter] where there is one.
 */
internal fun Element.paintImage(
    image: Image,
    bounds: Rect,
    fit: ObjectFit,
    radii: Corners?,
    cx: Window,
    tint: Color? = null,
    filter: ColorMatrix? = null,
) {
    if (image.width == 0 || image.height == 0) return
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
    val corners = radii ?: (this as Styled).style.radii.clampTo(target.width, target.height)
    when {
        tint != null -> cx.scene.picture(image, target, source, corners, tint)
        filter != null -> cx.scene.picture(image, target, source, corners, filter)
        else -> cx.scene.picture(image, target, source, corners)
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

    fun color(value: Color): Icon = apply { style.textColor = value }

    /** Draws the outline instead of filling the shape; [width] is in view-box units. */
    fun stroke(width: Float = 2f): Icon = apply { strokeWidth = width }

    override val kind: String get() = "icon"

    override fun describe(into: MutableList<String>) {
        // A path made in `render` is a new object each time it runs: its outline is what counts.
        into.add("path=${path.verbCount} verbs #${path.outlineHash()}")
        into.add("viewBox=$viewBox")
        into.add("style=$style")
        if (strokeWidth != null) into.add("stroke=$strokeWidth")
    }

    override fun buildLayout(cx: Window): LayoutNode {
        color = style.textColor ?: cx.textStyle.color
        return keptNode ?: LayoutNode(style, measure = { knownW, knownH, _, _ ->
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
        val look = beginLook(style, origin.x, origin.y, cx)
        cx.scene.vector(
            path, x, y, scale, scale,
            fill = if (stroke == null) color else null,
            stroke = if (stroke != null) color else null,
            strokeWidth = stroke ?: 0f,
        )
        endLook(look, cx)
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
    // Where what [scene3d] keeps lives: in the state of what holds the canvas (its parent, or
    // the view whose root it is), under the canvas's place among its children. None outside a
    // canvas, or for a canvas that is a window's root.
    private val parentId: ElementId? = null,
    private val place: Int = 0,
) {
    private var scenes3d = 0

    /**
     * The time of the frame being painted, in nanoseconds of a monotonic clock (a headless
     * window's virtual one in tests): what a drawing that moves by itself computes its phase
     * from, together with [nextFrame].
     */
    val frameTimeNanos: Long get() = cx.frameTimeNanos

    /**
     * How many pixels of the screen one unit of the canvas is, for a drawing whose lines have to
     * be sharp: `floor(x * scale) / scale` is a whole pixel.
     */
    val scale: Float get() = cx.scale

    /**
     * Whether any of the canvas shows: `false` when it is scrolled out of what its surroundings
     * show, or lies beside the window. A drawing that costs something leaves it out then
     * (`if (!inSight) return`), after [nextFrame] if it moves; it is painted again as soon as
     * it comes into sight.
     */
    val inSight: Boolean get() = cx.inSight(origin.x, origin.y, width, height)

    /**
     * Has the canvas painted again in the next frame, for a drawing that moves by itself (a
     * spinner, a live chart). Call it in every frame that should be followed by another; a
     * canvas that stops calling it, or is no longer painted, costs nothing more.
     *
     * Out of sight ([inSight]) it asks for no frame: the window draws none for a canvas nobody
     * sees. Whatever frame comes next, for a scroll or anything else, paints the canvas again,
     * and it moves on once that finds it in sight.
     */
    fun nextFrame() {
        if (inSight) cx.requestAnimationFrame() else cx.wakeView(WAKE_WHEN_DRAWN)
    }

    /**
     * [nextFrame] for a drawing that moves more slowly than the screen refreshes (drifting
     * clouds, a clock's hand): has the canvas painted again about [afterMillis] after this
     * frame, at the screen's refresh nearest that time, so `nextFrame(1000L / 24)` gives some
     * 24 frames a second on a screen that shows 120. Frames that come sooner for something
     * else show the canvas as it was painted, without painting it; work out what moves from
     * [frameTimeNanos], since nothing promises the frames come evenly.
     */
    fun nextFrame(afterMillis: Long) {
        when {
            !inSight -> cx.wakeView(WAKE_WHEN_DRAWN)
            // The refresh nearest a time this close is the next one.
            afterMillis * 1_000_000L <= WAKE_EARLY_NANOS -> cx.requestAnimationFrame()
            else -> cx.wakeViewAfter(afterMillis)
        }
    }

    fun quad(
        bounds: Rect,
        fill: Fill?,
        radius: Float = 0f,
        borderWidth: Float = 0f,
        borderColor: Color = Color.Transparent,
    ) {
        cx.scene.quad(
            bounds.offset(origin.x, origin.y), Corners.all(radius).clampTo(bounds.width, bounds.height),
            fill, Edges.all(borderWidth), borderColor,
        )
    }

    /**
     * A soft, fully rounded shape filling [bounds] (a circle in a square), its edge blurred over
     * [blur] pixels: glows, haze and soft clouds, which hard quads with falling alpha show as
     * rings. Drawn as the shadow of a box of no area, which every renderer already blurs.
     */
    fun soft(bounds: Rect, color: Color, blur: Float) {
        val spread = minOf(bounds.width, bounds.height) / 2f
        if (spread <= 0f || color.isTransparent) return
        val core = Rect(
            origin.x + bounds.x + spread, origin.y + bounds.y + spread,
            bounds.width - 2f * spread, bounds.height - 2f * spread,
        )
        cx.scene.shadow(core, Corners.all(0f), BoxShadow(color, blur = blur, spread = spread))
    }

    fun path(path: Path, fill: Color? = null, stroke: Color? = null, strokeWidth: Float = 1f) {
        cx.scene.vector(path, origin.x, origin.y, 1f, 1f, fill, stroke, strokeWidth)
    }

    /** The inside of [path] filled as [paint] says: with a gradient across it, or cut by other paths. */
    @ExperimentalKpuiApi
    fun path(path: Path, paint: PathPaint) {
        cx.scene.path(path, origin.x, origin.y, paint)
    }

    internal fun paintLottie(animation: Lottie, frame: Float, x: Float, y: Float, width: Float, height: Float) {
        animation.paint(cx.scene, frame, origin.x + x, origin.y + y, width, height, cx.text)
    }

    /** A straight stroke of [width] with round ends. */
    fun line(from: Point, to: Point, color: Color, width: Float = 1f) = line(from.x, from.y, to.x, to.y, color, width)

    /**
     * [line] from ([x0], [y0]) to ([x1], [y1]) in plain numbers. It makes no object, neither here
     * nor where it is drawn, so a canvas can draw hundreds in every frame (rain, a chart's bars).
     */
    fun line(x0: Float, y0: Float, x1: Float, y1: Float, color: Color, width: Float = 1f) {
        cx.scene.line(origin.x, origin.y, x0, y0, x1, y1, color, width)
    }

    /**
     * A circle around ([centerX], [centerY]) filled with [color]: what [quad] draws for a square
     * box rounded by half its side, without an object, as [line] is.
     */
    fun circle(centerX: Float, centerY: Float, radius: Float, color: Color) {
        if (radius > 0f) cx.scene.circle(origin.x, origin.y, centerX, centerY, radius, color)
    }

    /**
     * Draws [image] into [bounds], all of it and stretched to their shape: a frame of an
     * [AnimatedImage] at a moment of the canvas's own choosing, a picture that is zoomed and
     * moved. What lies outside the canvas is drawn too; clip the element around it
     * (`overflowHidden()`) where that shows.
     */
    fun image(image: Image, bounds: Rect) = image(image, bounds, ColorMatrix.Identity)

    /** [image] in [bounds] with its colours changed by [filter], as [Img.colorFilter] has it. */
    fun image(image: Image, bounds: Rect, filter: ColorMatrix) {
        if (image.width == 0 || image.height == 0 || bounds.isEmpty) return
        val source = Rect(0f, 0f, image.width.toFloat(), image.height.toFloat())
        cx.scene.picture(image, bounds.offset(origin.x, origin.y), source, Corners.all(0f), filter)
    }

    fun text(content: String, x: Float, y: Float, style: TextStyle = textStyle) {
        cx.scene.text(cx.text.layout(content, style), origin.x + x, origin.y + y)
    }

    /**
     * Draws what [draw] draws turned by [degrees], clockwise, around [around] (the canvas's
     * middle unless given): a compass needle, the hand of a clock, a label along a line.
     * Inside, coordinates are the canvas's own, as if nothing were turned.
     *
     * The Skia and Android renderers turn the drawing itself. The GPU renderers draw each
     * turned group into a picture as large as the window and turn that, which is right for a
     * few groups in a frame and costly for hundreds; there, what lay outside the window before
     * the turn is missing.
     */
    fun rotate(degrees: Float, around: Point = Point(width / 2f, height / 2f), draw: () -> Unit) {
        if (degrees == 0f) return draw()
        cx.scene.pushLayer(1f, 1f, origin.x + around.x, origin.y + around.y, degrees)
        draw()
        cx.scene.popLayer()
    }

    /**
     * Lays out [content] in [style] on one line without drawing it, to measure it: where a
     * caret goes after its fifth character (`layout(line).caretX(5)`), how wide a label is.
     * Layouts are cached by the window, so asking again in the next frame costs nothing.
     */
    fun layout(content: String, style: TextStyle = textStyle): TextLayout = cx.text.layout(content, style)

    /**
     * Draws 3D: the meshes [draw] adds ([Scene3DScope.mesh]) as [camera] sees them, lit by
     * [lighting], filling the canvas and clipped to it. What the canvas drew before stays
     * behind, so a 2D sky and 3D ground go together; what it draws after lies in front.
     *
     * Each call works out the whole scene again (transform, light, sort), which is what lets
     * parts move from frame to frame; its arrays are kept with the canvas, so a frame like the
     * one before allocates nothing here. See [Scene3DScope] for what the sorting allows.
     */
    fun scene3d(camera: Camera, lighting: Lighting = Lighting.Default, draw: Scene3DScope.() -> Unit) {
        if (width <= 0f || height <= 0f) return
        val scope = scene3dScope(scenes3d++)
        val stats = cx.frameStats
        val started = if (stats != null) cx.statsNanos() else 0L
        scope.begin(camera, lighting, width, height, cx.scale)
        scope.draw()
        scope.finish(cx.scene, origin.x, origin.y, cx.hasDepthBuffer)
        if (stats != null) {
            stats.scenes3d++
            stats.scene3dNanos += cx.statsNanos() - started
            stats.trianglesCopied += scope.keptTriangles - scope.workedOutTriangles
            stats.trianglesWorkedOut += scope.workedOutTriangles
            stats.trianglesSorted += scope.sortedTriangles
        }
    }

    private fun scene3dScope(index: Int): Scene3DScope {
        val key = parentId ?: return Scene3DScope()
        val slots = cx.state(key).slots
        @Suppress("UNCHECKED_CAST")
        val byPlace = slots.getOrPut(SCENES_3D) { HashMap<Int, ArrayList<Scene3DScope>>() } as HashMap<Int, ArrayList<Scene3DScope>>
        val kept = byPlace.getOrPut(place) { ArrayList() }
        while (kept.size <= index) kept.add(Scene3DScope())
        return kept[index]
    }

    private companion object {
        const val SCENES_3D = "kpui.scene3d"
    }
}

/** An element you paint yourself, for charts, gauges and the like. Give it a size with `w`/`h`. */
@KpuiDsl
class Canvas(private val draw: PaintScope.() -> Unit) : Element(), Styled {
    override val style = Style()
    private var textStyle = TextStyle()

    override val kind: String get() = "canvas"

    // What it draws is a lambda, which cannot be compared.
    override fun describe(into: MutableList<String>) {
        into.add("style=$style")
    }

    // What holds the canvas, as laid out: its parent's id, or the view's when it is the root
    // of one, which has no parent element to keep a scene's work in.
    private var holderId: ElementId? = null

    override fun buildLayout(cx: Window): LayoutNode {
        textStyle = cx.textStyle.refine(style)
        holderId = cx.currentId
        return keptNode ?: LayoutNode(style, measure = { knownW, knownH, _, _ -> Size(knownW ?: 0f, knownH ?: 0f) })
    }

    override fun paint(origin: Point, cx: Window) {
        if (style.display == Display.None) return
        val bounds = boundsAt(origin, cx)
        // The size follows from edges that lie elsewhere in every frame of a scroll, and differs
        // in its last digits then. A drawing that keeps what it worked out for a size (a 3D
        // scene) must not take that for another one.
        val width = (bounds.width * cx.scale).roundToInt() / cx.scale
        val height = (bounds.height * cx.scale).roundToInt() / cx.scale
        val look = beginLook(style, origin.x, origin.y, cx)
        PaintScope(width, height, textStyle, bounds.origin, cx, parent?.idOrNull ?: holderId, indexInParent).draw()
        endLook(look, cx)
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
    private val handle: ListHandle? = null,
    private val item: Div.(Int) -> Unit,
) : Div() {
    // For places in the whole list, which a `Float` is too rough for once it is long.
    private val tall = itemHeight.toDouble()

    // The rows built so far, for the indices from [builtFrom] up to [builtTo]. The list is laid
    // out again whenever it scrolls; a row that stays in view is the same element then, with
    // its layout, and only the rows that come into view are built.
    private var built = ArrayList<Div>()
    private var spare = ArrayList<Div>()
    private var builtFrom = 0
    private var builtTo = 0

    // The boxes as tall as the rows above and below those built, see [spacer].
    private var above: Div? = null
    private var below: Div? = null

    // How much of the rows above is not in the layout, see [spacer].
    private var leftOut = 0.0

    init {
        style.overflowY = Overflow.Scroll
    }

    override val kind: String get() = "uniformList"

    override val leftOutAbove: Double get() = leftOut

    // Of a long list the layout's sum is as rough as a `Float` is there.
    override fun scrollRange(): Double {
        if (node.contentHeight < ROUGH_HEIGHT) return super.scrollRange()
        val s = node.style
        return max(0.0, count * tall + s.padding.vertical + s.borderWidths.vertical - node.height)
    }

    // The rows are built while the list is laid out, from [item], which cannot be compared.
    override val renderedChildren: List<Element> get() = emptyList()

    override fun describe(into: MutableList<String>) {
        into.add("count=$count")
        into.add("itemHeight=$itemHeight")
        super.describe(into)
    }

    override fun prepare(cx: Window) {
        val state = cx.state(elementId)
        // The viewport height is only known after layout, so the previous frame's value decides
        // which rows to build; the first frame assumes the list could fill the window.
        val known = state.slots[VIEWPORT] as? Float
        val viewport = known ?: cx.height
        val asked = handle != null && handle.isPending
        if (handle != null) {
            handle.attach(cx, elementId, state.slot(POSITION) { ListMemory() })
            // Before the first paint tells the list's height, only a place at its top is known.
            if (known != null) carryOut(handle, state, viewport)
        }
        // A list that sticks to its end and was there (a new one counts) is moved to the end
        // while it is painted, after the rows were chosen: choose the rows down there now, or
        // they come a frame late, after a blank one (FEEDBACK.md, apps 115).
        val keptAtEnd = !asked && sticksToBottom && !state.restoring && state.offsetY >= state.rangeY - ScrollHandle.AT_END_SLOP
        val firstVisible = if (keptAtEnd) {
            max(0, count - ceil(viewport / itemHeight).toInt())
        } else {
            floor(state.offsetY / tall).toInt()
        }
        // In the padding at the top as well, where the rows scroll up under a bar that floats
        // over the list (underTop): there they are seen.
        val under = ceil(style.padding.top / itemHeight).toInt()
        val from = (firstVisible - under - OVERSCAN).coerceIn(0, max(0, count))
        val to = (firstVisible + ceil((viewport + cx.roomUnderBar) / itemHeight).toInt() + OVERSCAN).coerceIn(from, count)
        if (from == builtFrom && to == builtTo && children.isNotEmpty()) return

        val rows = spare
        val build = item
        for (index in from until to) {
            if (index >= builtFrom && index < builtTo) {
                rows.add(built[index - builtFrom])
            } else {
                val row = filler(index, itemHeight)
                row.build(index)
                rows.add(row)
            }
        }
        spare = built
        spare.clear()
        built = rows
        builtFrom = from
        builtTo = to

        clearChildren()
        leftOut = leftOutOf(from * tall)
        if (from > 0) add(spacer(above, "kpui.before", (from * tall - leftOut).toFloat()).also { above = it })
        for (i in rows.indices) add(rows[i])
        // What is left out above counts here, so that the content is as tall as all its rows.
        if (to < count || leftOut > 0.0) add(spacer(below, "kpui.after", ((count - to) * tall + leftOut).toFloat()).also { below = it })
    }

    /** Scrolls to what [handle] was asked for, in a list whose box is [height] high. */
    private fun carryOut(handle: ListHandle, state: ElementState, height: Float) {
        val request = handle.take()
        if (request == ListHandle.NONE) return
        val room = height - style.padding.vertical - style.borderWidths.vertical
        val most = max(0.0, count * tall - room)
        val top = handle.index.coerceIn(0, max(0, count - 1)) * tall
        val y = when (request) {
            ListHandle.TOP -> top + handle.offset
            ListHandle.END -> most
            else -> if (top < state.offsetY || itemHeight > room) top else max(state.offsetY, top + tall - room)
        }
        // Kept within the range now and not only by the paint: the rows are chosen by it.
        state.offsetY = y.coerceIn(0.0, most)
    }

    private fun filler(key: Any, height: Float): Div {
        val box = Div()
        box.id(key)
        box.style.height = Px(height)
        return box
    }

    /**
     * The box that stands for the rows out of sight: [kept] with the height they have now. A
     * list that is scrolled changes both of its boxes with every row that comes in, so they
     * are kept and resized instead of made again. The one above is never as tall as those of a
     * long list, see [leftOutAbove].
     */
    private fun spacer(kept: Div?, key: String, height: Float): Div {
        if (kept == null) return filler(key, height)
        val current = kept.style.height
        if (current !is Px || current.value != height) {
            kept.style.height = Px(height)
            kept.restyled()
        }
        return kept
    }

    override fun paintOverlay(bounds: Rect, cx: Window) {
        val state = cx.state(elementId)
        val previous = state.slots[VIEWPORT] as? Float
        if (previous != bounds.height) state.slots[VIEWPORT] = bounds.height
        // If the guess was too small, rows are missing at the bottom: draw again.
        if (previous == null || previous < bounds.height) cx.requestAnimationFrame()
        // A ScrollHandle's offset is applied while the list is painted, after its rows were
        // chosen: when it moved past them, build the rows for where it is now in the next frame.
        val firstVisible = floor(state.offsetY / tall).toInt()
        val from = (firstVisible - OVERSCAN).coerceIn(0, max(0, count))
        val to = (firstVisible + ceil(bounds.height / itemHeight).toInt() + OVERSCAN).coerceIn(from, count)
        if (from < builtFrom || to > builtTo) cx.invalidate(elementId)
        if (handle == null) return
        val position = state.slot(POSITION) { ListMemory() }
        val inner = bounds.height - style.padding.vertical - style.borderWidths.vertical
        position.anchorIndex = firstVisible.coerceIn(0, max(0, count - 1))
        position.anchorOffset = max(0f, (state.offsetY - position.anchorIndex * tall).toFloat())
        position.lastIndex = min(count, ceil((state.offsetY + inner) / tall).toInt()) - 1
        position.atEnd = state.offsetY >= state.rangeY - ScrollHandle.AT_END_SLOP
        // Asked for before the list had a height: carried out before anyone sees this frame.
        if (previous == null && handle.isPending) cx.drawAgain(elementId) else handle.painted(cx)
    }

    private companion object {
        const val VIEWPORT = "kpui.viewport"
        const val POSITION = "kpui.position"
        const val OVERSCAN = 3
    }
}

// ---------------------------------------------------------------------------------------------
// Builder functions
// ---------------------------------------------------------------------------------------------
//
// Each comes twice. The one on `ParentElement` is what a block uses: it adds the element to the
// element the block belongs to. The one without a receiver only makes the element; it is what
// is found where there is no block around, at the root of `render()` and in a chain there:
// `div().row().child(text("Hi")).child(icon(path))`. The block is optional in both.

/** Creates a standalone [Div]; use it as the root of `render()`. */
fun div(block: Div.() -> Unit = {}): Div = Div().apply(block)

/** Adds a [Div] to this element. */
fun ParentElement.div(block: Div.() -> Unit = {}): Div = add(Div().apply(block))

/** Creates a standalone [Text]. */
fun text(content: String, block: Text.() -> Unit = {}): Text = Text(content).apply(block)

/**
 * Adds a [Text] to this element. It wraps at spaces where its box ends; a no-break space
 * (`\u00A0`) keeps two words on one line, a number and its unit for instance.
 */
fun ParentElement.text(content: String, block: Text.() -> Unit = {}): Text = add(Text(content).apply(block))

/**
 * Creates a standalone [Text] that [block] builds piece by piece:
 * `text { append("Read "); span("the guide") { bold() } }`.
 */
fun text(block: Text.() -> Unit): Text = Text("").apply(block)

/** Adds a [Text] that [block] builds piece by piece, see [Text.span]. */
fun ParentElement.text(block: Text.() -> Unit): Text = add(Text("").apply(block))

/** Creates a standalone [Img]. */
fun img(image: Image, block: Img.() -> Unit = {}): Img = Img(image).apply(block)

/** Adds an [Img] to this element. */
fun ParentElement.img(image: Image, block: Img.() -> Unit = {}): Img = add(Img(image).apply(block))

/**
 * Creates a standalone vector icon from SVG path data (the `d` attribute of a `<path>`). In a
 * frame, the window parses each piece of data once and hands every icon made from it the same
 * [Path]: leave the icon's path as it is, or give `icon` a path of your own.
 */
fun icon(svgPath: String, viewBox: Float = 24f, block: Icon.() -> Unit = {}): Icon =
    Icon(iconPath(svgPath), viewBox).apply(block)

/** Adds a vector icon from SVG path data (the `d` attribute of a `<path>`); see the other [icon]. */
fun ParentElement.icon(svgPath: String, viewBox: Float = 24f, block: Icon.() -> Unit = {}): Icon =
    add(Icon(iconPath(svgPath), viewBox).apply(block))

/** Creates a standalone vector icon. */
fun icon(path: Path, viewBox: Float = 24f, block: Icon.() -> Unit = {}): Icon = Icon(path, viewBox).apply(block)

/** Adds a vector icon. */
fun ParentElement.icon(path: Path, viewBox: Float = 24f, block: Icon.() -> Unit = {}): Icon =
    add(Icon(path, viewBox).apply(block))

/** Creates a standalone element that is painted by [draw]. Size it with [block] or in a chain. */
fun canvas(block: Canvas.() -> Unit = {}, draw: PaintScope.() -> Unit): Canvas = Canvas(draw).apply(block)

/** Adds an element that is painted by [draw]. Size it with [block], e.g. `{ h(120.px) }`. */
fun ParentElement.canvas(block: Canvas.() -> Unit = {}, draw: PaintScope.() -> Unit): Canvas =
    add(Canvas(draw).apply(block))

/** Creates a standalone virtualised list, see [ParentElement.uniformList]. */
fun uniformList(
    count: Int,
    itemHeight: Px,
    block: Div.() -> Unit = {},
    handle: ListHandle? = null,
    item: Div.(Int) -> Unit,
): UniformList = UniformList(count, itemHeight.value, handle, item).apply(block)

/**
 * Adds a virtualised list. [block] styles the list itself (give it a height or `flex1()`),
 * [item] builds the row for an index:
 *
 * ```
 * uniformList(count = names.size, itemHeight = 32.px, block = { flex1() }) { index ->
 *     text(names[index])
 * }
 * ```
 *
 * A [ListHandle] scrolls to an item from code and tells which are in view.
 */
fun ParentElement.uniformList(
    count: Int,
    itemHeight: Px,
    block: Div.() -> Unit = {},
    handle: ListHandle? = null,
    item: Div.(Int) -> Unit,
): UniformList = add(UniformList(count, itemHeight.value, handle, item).apply(block))

/** Creates standalone empty space that takes up all free room along a flex container's main axis. */
fun spacer(): Div = Div().flex1()

/** Adds empty space that takes up all free room along a flex container's main axis. */
fun ParentElement.spacer(): Div = add(Div().flex1())
