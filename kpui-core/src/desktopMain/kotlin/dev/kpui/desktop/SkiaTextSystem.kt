package dev.kpui.desktop

import dev.kpui.TextAlign
import dev.kpui.TextLayout
import dev.kpui.TextStyle
import dev.kpui.TextSystem
import org.jetbrains.skia.FontMgr
import org.jetbrains.skia.FontSlant
import org.jetbrains.skia.FontStyle
import org.jetbrains.skia.FontWidth
import org.jetbrains.skia.paragraph.Alignment
import org.jetbrains.skia.paragraph.DecorationLineStyle
import org.jetbrains.skia.paragraph.DecorationStyle
import org.jetbrains.skia.paragraph.FontCollection
import org.jetbrains.skia.paragraph.Paragraph
import org.jetbrains.skia.paragraph.ParagraphBuilder
import org.jetbrains.skia.paragraph.ParagraphStyle
import org.jetbrains.skia.paragraph.RectHeightMode
import org.jetbrains.skia.paragraph.RectWidthMode
import org.jetbrains.skia.paragraph.TextStyle as SkiaTextStyle

/** Text shaping and line breaking through Skia's paragraph module, using the system fonts. */
class SkiaTextSystem : TextSystem {
    private val fonts = FontCollection().apply { setDefaultFontManager(FontMgr.default) }

    override fun layout(text: String, style: TextStyle, maxWidth: Float, maxLines: Int, ellipsis: Boolean): TextLayout {
        val bounded = maxWidth.isFinite()
        val textStyle = SkiaTextStyle().apply {
            color = style.color.argb
            fontSize = style.fontSize
            fontStyle = FontStyle(
                style.fontWeight.value,
                FontWidth.NORMAL,
                if (style.italic) FontSlant.ITALIC else FontSlant.UPRIGHT,
            )
            fontFamilies = style.fontFamily?.let { arrayOf(it, *DEFAULT_FAMILIES) } ?: DEFAULT_FAMILIES
            style.lineHeight?.let { height = it }
            if (style.underline || style.strikethrough) {
                decorationStyle = DecorationStyle(
                    style.underline, false, style.strikethrough, true,
                    style.color.argb, DecorationLineStyle.SOLID, 1f,
                )
            }
        }
        val paragraphStyle = ParagraphStyle().apply {
            // Alignment needs a finite width to align against.
            alignment = if (!bounded) Alignment.START else when (style.align) {
                TextAlign.Start -> Alignment.START
                TextAlign.Center -> Alignment.CENTER
                TextAlign.End -> Alignment.END
            }
            if (maxLines != Int.MAX_VALUE) maxLinesCount = maxLines
            if (ellipsis && bounded) this.ellipsis = "…"
            this.textStyle = textStyle
        }
        val paragraph = ParagraphBuilder(paragraphStyle, fonts).pushStyle(textStyle).addText(text).build()
        // Skia treats very large widths as "do not wrap"; infinity itself is not safe to pass.
        paragraph.layout(if (bounded) maxWidth else UNBOUNDED)
        return SkiaTextLayout(text, paragraph)
    }

    private companion object {
        const val UNBOUNDED = 1_000_000f
        val DEFAULT_FAMILIES = arrayOf("Inter", "Noto Sans", "Segoe UI", "Helvetica Neue", "Roboto", "sans-serif")
    }
}

class SkiaTextLayout internal constructor(override val text: String, val paragraph: Paragraph) : TextLayout {
    // Skia reports the longest line of a paragraph without text as -Float.MAX_VALUE. Layout
    // adds these up, so one such value would push every sibling off-screen.
    override val width: Float = paragraph.longestLine.atLeastZero()
    override val height: Float = paragraph.height.atLeastZero()
    override val minIntrinsicWidth: Float = paragraph.minIntrinsicWidth.atLeastZero()
    override val maxIntrinsicWidth: Float = paragraph.maxIntrinsicWidth.atLeastZero()
    override val lineCount: Int = paragraph.lineNumber

    override fun caretX(offset: Int): Float {
        if (offset <= 0 || text.isEmpty()) return 0f
        val boxes = paragraph.getRectsForRange(0, offset.coerceAtMost(text.length), RectHeightMode.MAX, RectWidthMode.TIGHT)
        var right = 0f
        for (box in boxes) if (box.rect.right > right) right = box.rect.right
        return right
    }

    override fun offsetAt(x: Float, y: Float): Int =
        paragraph.getGlyphPositionAtCoordinate(x, y).position.coerceIn(0, text.length)
}

/** Maps negative and NaN measurements to 0; a size is never either. */
private fun Float.atLeastZero(): Float = if (this > 0f) this else 0f
