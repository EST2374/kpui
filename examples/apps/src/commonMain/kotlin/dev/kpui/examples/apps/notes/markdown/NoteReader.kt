package dev.kpui.examples.apps.notes.markdown

import dev.kpui.*
import dev.kpui.examples.apps.tickCorners
import dev.kpui.examples.apps.drop

/**
 * How [markdown] draws a note: [scale] times the reading view's type (the presentation's is
 * larger), [onToggle] ticks the checklist item on a line of the text, [onLink] opens an address,
 * and [image] gives a picture's request for its source, or `null` to show its description.
 */
class MdLook(
    val palette: Palette,
    val scale: Float = 1f,
    val onToggle: ((line: Int) -> Unit)? = null,
    val onLink: (String) -> Unit = {},
    val image: (String) -> ImageRequest? = { null },
    /** A prefix for the elements' ids, so that two views of a note do not share them. */
    val keys: String = "md",
    /** Which toggle lists are folded; `null` when the view keeps none and every list shows. */
    val toggles: MdToggles? = null,
) {
    /** The size of the text, of [base] pixels in the reading view. */
    fun size(base: Float): Px = (base * scale).px

    /** The text's size. */
    val body: Float get() = 17f * scale
}

/**
 * Which toggle lists are folded, kept by the view that shows the note: it lives as long as the
 * note is on the screen, and is not written into the file, for which no Markdown for toggles
 * exists that other readers agree on. A change runs [onChange], so the view renders again.
 */
class MdToggles(private val onChange: () -> Unit = {}) {
    private val folded = HashSet<String>()

    /** Whether the toggle with [key] shows the items under it. */
    fun isOpen(key: String): Boolean = key !in folded

    /** Folds the toggle with [key] away, or shows it again. */
    fun setOpen(key: String, open: Boolean) {
        if (open == isOpen(key)) return
        if (open) folded -= key else folded += key
        onChange()
    }
}

private val headingSizes = floatArrayOf(26f, 22f, 19f, 17f, 16f, 15f)

/**
 * Adds the [blocks] of a note's Markdown, one below the other, [previous] being the block shown
 * above them, if any. A bulleted or numbered item with deeper items after it is a toggle: a tap
 * on its chevron folds the items under it away, or shows them again, while the file keeps them
 * as they are written.
 */
fun ParentElement.markdown(blocks: List<MdBlock>, look: MdLook, previous: MdBlock? = null) {
    var last = previous
    var i = 0
    while (i < blocks.size) {
        val block = blocks[i]
        val item = block as? MdBlock.Item
        val children = item?.let { toggleChildren(blocks, it, i) }
        if (children == null || item == null) {
            mdBlock(block, look, last)
            last = block
            i++
        } else {
            val key = "${look.keys}-${block.line}"
            val open = look.toggles?.isOpen(key) ?: true
            mdItem(item, look, mdGap(last, block, look.scale), toggle = true, open = open) { openNow ->
                look.toggles?.setOpen(key, openNow)
            }
            if (open) markdown(blocks.subList(i + 1, i + 1 + children), look, item)
            // When folded, the next block's room above is measured from the item, not from the
            // hidden child it would follow.
            last = if (open) blocks[i + children] else block
            i += 1 + children
        }
    }
}

/** How many items follow [item] at [at] as the children it folds: the deeper ones until one of its own depth. */
private fun toggleChildren(blocks: List<MdBlock>, item: MdBlock.Item, at: Int): Int? {
    if (item.checked != null) return null
    var count = 0
    while (true) {
        val next = blocks.getOrNull(at + 1 + count) as? MdBlock.Item ?: break
        if (next.depth <= item.depth) break
        count++
    }
    return count.takeIf { it > 0 }
}

/** The room a block has above it: items of one list sit close together, everything else apart. */
private fun mdGap(previous: MdBlock?, block: MdBlock, scale: Float): Float = when {
    previous == null -> 0f
    block is MdBlock.Item && previous is MdBlock.Item -> 2f
    block is MdBlock.Heading -> 18f
    else -> 10f
} * scale

private fun ParentElement.mdBlock(block: MdBlock, look: MdLook, previous: MdBlock?) {
    val palette = look.palette
    val gapAbove = mdGap(previous, block, look.scale)
    when (block) {
        is MdBlock.Heading -> div {
            pt(gapAbove.px)
            inline(block.text, look, look.size(headingSizes[block.level - 1]), FontWeight.Medium, palette.text)
            if (block.level <= 2 && look.scale == 1f) {
                // The top two levels get a line under them, as a page's sections do.
                div { mt(6.px); h(1.px); bg(palette.border) }
            }
        }
        is MdBlock.Paragraph -> div {
            col(); pt(gapAbove.px); gap((2f * look.scale).px)
            for (line in block.lines) inline(line, look, look.size(17f), FontWeight.Normal, palette.text)
        }
        is MdBlock.Item -> mdItem(block, look, gapAbove)
        is MdBlock.Quote -> div {
            col(); mt(gapAbove.px); pl((14f * look.scale).px); py(2.px)
            // A quote's bar is a mark of the text, like a rule: grey, so that no accent stripe frames it.
            borderL(3.px); borderColor(palette.border)
            div {
                col()
                markdown(block.blocks, MdLook(palette.copy(text = palette.textMuted), look.scale, look.onToggle, look.onLink, look.image, look.keys + "-q", look.toggles))
            }
        }
        is MdBlock.Callout -> mdCallout(block, look, gapAbove)
        is MdBlock.Code -> div {
            col(); mt(gapAbove.px); p((12f * look.scale).px); drop(12f * look.scale); bg(codeBackground(palette)); overflowXScroll()
            if (block.language.isNotEmpty()) text(block.language) { size(look.size(11f)); color(palette.textMuted); pb(4.px) }
            text(block.text.ifEmpty { " " }) { size(look.size(14f)); fontFamily("monospace"); color(palette.text) }
        }
        is MdBlock.Rule -> div { mt((gapAbove + 6f).px); mb(6.px); h(1.px); bg(palette.border) }
        is MdBlock.Table -> mdTable(block, look, gapAbove)
        is MdBlock.Image -> {
            val request = look.image(block.source)
            if (request != null) {
                img(request) {
                    // Whole: a screenshot cut to the box would lose what it was taken for.
                    fit(ObjectFit.Contain)
                    mt(gapAbove.px); wFull(); h((220f * look.scale).px); drop(12f * look.scale); bg(codeBackground(palette))
                    label(block.alt.ifEmpty { "Picture" })
                    play()
                }
            } else {
                div {
                    row(); itemsCenter(); gap(8.px); mt(gapAbove.px); px(12.px); py(10.px); drop(12f); bg(codeBackground(palette))
                    text("Picture") { size(look.size(12f)); weight(FontWeight.Medium); color(palette.textMuted) }
                    text(block.alt.ifEmpty { block.source }) { flex1(); size(look.size(14f)); color(palette.text); ellipsis() }
                }
            }
        }
    }
}

/**
 * A callout as a card: its kind's colour as a wash behind it and on the icon and the title over
 * the note's text; no stripe down its left side (DESIGN-STANDARDS.md, "Plain interfaces"). The
 * colours are its own, not the theme's, so that the five kinds stay apart in the light and in the dark.
 */
private fun ParentElement.mdCallout(block: MdBlock.Callout, look: MdLook, gapAbove: Float) = div {
    val palette = look.palette
    val color = calloutColors.getValue(block.kind)
    col(); mt(gapAbove.px); px((14f * look.scale).px); py((10f * look.scale).px)
    drop(12f * look.scale); bg(color.withAlpha(0.12f))
    div {
        row(); itemsCenter(); gap((8f * look.scale).px); pb((4f * look.scale).px)
        icon(calloutIcons.getValue(block.kind)) { size((19f * look.scale).px); stroke(1.8f); color(color) }
        text(block.title.ifEmpty { calloutNames.getValue(block.kind) }) { size(look.size(15f)); weight(FontWeight.Medium); color(color) }
    }
    if (block.blocks.isNotEmpty()) {
        markdown(block.blocks, MdLook(palette, look.scale, look.onToggle, look.onLink, look.image, look.keys + "-c", look.toggles))
    }
}

// The names, colours and icons of the callouts; the hues read on the light and the dark window.
private val calloutNames = mapOf(
    MdCallout.Note to "Note", MdCallout.Tip to "Tip", MdCallout.Important to "Important",
    MdCallout.Warning to "Warning", MdCallout.Caution to "Caution",
)

// The chevrons of a toggle list: down while its children show, right while they are folded away.
private const val TOGGLE_OPEN = "M6 9.5l6 6 6-6"
private const val TOGGLE_FOLDED = "M9.5 6l6 6-6 6"

private val calloutColors = mapOf(
    MdCallout.Note to rgb(0x3B82C4), MdCallout.Tip to rgb(0x2E9E4F), MdCallout.Important to rgb(0x8A63D2),
    MdCallout.Warning to rgb(0xC98A1B), MdCallout.Caution to rgb(0xCC4B44),
)

private val calloutIcons = mapOf(
    MdCallout.Note to "M12 3a9 9 0 1 0 0 18 9 9 0 0 0 0-18zM12 7.8v.9M12 11v6",
    MdCallout.Tip to "M12 3a6 6 0 0 1 4 10.5c-.7.6-1 1.5-1 2.5h-6c0-1-.3-1.9-1-2.5A6 6 0 0 1 12 3zM9.5 19h5M10.5 21.5h3",
    MdCallout.Important to "M12 4v16M4.8 8l14.4 8M19.2 8 4.8 16",
    MdCallout.Warning to "M12 4 2.5 20h19zM12 10v4M12 17v.9",
    MdCallout.Caution to "M8 3h8l5 5v8l-5 5H8l-5-5V8zM9.5 9.5l5 5M14.5 9.5l-5 5",
)

private fun ParentElement.mdItem(
    block: MdBlock.Item,
    look: MdLook,
    gapAbove: Float,
    toggle: Boolean = false,
    open: Boolean = true,
    onToggle: ((open: Boolean) -> Unit)? = null,
) = div {
    val palette = look.palette
    row(); itemsStart(); pt(gapAbove.px); pl((block.depth * 22f * look.scale).px); gap((8f * look.scale).px)
    val checked = block.checked
    val marker = (look.body * 1.4f)
    if (toggle && onToggle != null) {
        div {
            id("${look.keys}-tg-${block.line}"); size(marker.px); flexNone(); row(); center(); cursorPointer()
            label(if (open) "Fold" else "Unfold")
            onClick { onToggle(!open) }
            icon(if (open) TOGGLE_OPEN else TOGGLE_FOLDED) { size((look.body * 0.8f).px); stroke(2f); color(palette.textMuted) }
        }
    }
    when {
        checked != null -> div {
            // The whole row ticks: a box alone is a small target on a phone.
            id("${look.keys}-tick-${block.line}"); size(marker.px); flexNone(); row(); center()
            label(if (checked) "Untick" else "Tick")
            look.onToggle?.let { toggle ->
                cursorPointer()
                onClick { toggle(block.line) }
            }
            readerTick(checked, look.body * 1.1f, palette)
        }
        block.number != null -> text("${block.number}.") {
            minW(marker.px); size(look.size(17f)); color(palette.textMuted); flexNone()
        }
        else -> div {
            size(marker.px); flexNone(); row(); center()
            div { size((look.body * 0.33f).px); roundedFull(); bg(if (block.depth == 0) palette.text else palette.textMuted) }
        }
    }
    div {
        flex1(); minW(0.px)
        val color = if (checked == true) palette.textMuted else palette.text
        inline(block.text, look, look.size(17f), FontWeight.Normal, color, strike = checked == true)
    }
}

private fun ParentElement.mdTable(block: MdBlock.Table, look: MdLook, gapAbove: Float) = div {
    val palette = look.palette
    // A wide table scrolls sideways instead of squeezing its columns.
    row(); mt(gapAbove.px); overflowXScroll()
    val columns = block.header.size
    div {
        // As wide as its columns, not the page: the row around it scrolls.
        col(); flexNone(); drop(12f * look.scale); border(1.px, palette.border); overflowHidden()
        fun row(cells: List<String>, header: Boolean, index: Int) = div {
            row()
            if (header) bg(codeBackground(palette))
            if (index > 0) { borderT(1.px); borderColor(palette.border) }
            for (c in 0 until columns) {
                div {
                    w((132f * look.scale).px); flexNone(); px((10f * look.scale).px); py((8f * look.scale).px)
                    if (c > 0) { borderL(1.px); borderColor(palette.border) }
                    when (block.align.getOrNull(c)) {
                        MdAlign.Center -> itemsCenter()
                        MdAlign.End -> itemsEnd()
                        else -> {}
                    }
                    col()
                    inline(cells.getOrElse(c) { "" }, look, look.size(15f), if (header) FontWeight.Medium else FontWeight.Normal, palette.text)
                }
            }
        }
        row(block.header, header = true, index = 0)
        block.rows.forEachIndexed { i, cells -> row(cells, header = false, index = i + 1) }
    }
}

/**
 * Adds a line of inline Markdown. Plain text is one [Text], which wraps and shapes as text does;
 * a line with bold, code or links is a wrapping row of its words, each with its look, since a
 * text of kpui has one look for all of it (FEEDBACK.md, apps 84).
 */
fun ParentElement.inline(
    source: String,
    look: MdLook,
    size: Px,
    weight: FontWeight,
    color: Color,
    strike: Boolean = false,
) {
    val spans = Markdown.inline(source)
    if (spans.all { it.plain }) {
        text(spans.joinToString("") { it.text }.ifEmpty { " " }) { size(size); weight(weight); color(color); lineThrough(strike) }
        return
    }
    val palette = look.palette
    div {
        row(); wrap(); itemsBaseline()
        for (span in spans) {
            for (word in words(span.text)) {
                val piece = Text(word).apply {
                    size(size)
                    weight(if (span.bold) FontWeight.Bold else weight)
                    italic(span.italic)
                    lineThrough(strike || span.strike)
                    when {
                        span.link != null -> { color(palette.accent); underline() }
                        else -> color(color)
                    }
                    if (span.code) fontFamily("monospace")
                }
                val link = span.link
                when {
                    span.code -> div {
                        px(3.px); bg(codeBackground(palette)); rounded(4.px)
                        add(piece)
                    }
                    span.highlight -> div {
                        px(3.px); bg(highlightWash); rounded(4.px)
                        add(piece)
                    }
                    link != null -> div {
                        cursorPointer()
                        label("Link $link")
                        onClick { look.onLink(link) }
                        add(piece)
                    }
                    else -> add(piece)
                }
            }
        }
    }
}

// Words with the spaces after them, so that a line breaks between words and nowhere else.
private val wordPattern = Regex("\\S+\\s*|\\s+")

private fun words(text: String): List<String> = wordPattern.findAll(text).map { it.value }.toList()

private fun codeBackground(palette: Palette): Color = palette.text.withAlpha(0.07f)

// The wash behind `==highlighted==` words, its own yellow like the callouts' colours, so that it
// reads on the light and on the dark window.
private val highlightWash = rgb(0xF2C240).withAlpha(0.34f)

/** A check box as the reader draws it, the same as the editor's. */
private fun ParentElement.readerTick(checked: Boolean, side: Float, palette: Palette) = div {
    size(side.px); flexNone(); row(); center(); tickCorners(side)
    if (checked) {
        bg(palette.accent)
        icon(dev.kpui.examples.apps.AppIcons.Check) { size((side * 0.8f).px); stroke(2.4f); color(palette.onAccent) }
    } else {
        border(1.6.px, palette.textMuted)
    }
}
