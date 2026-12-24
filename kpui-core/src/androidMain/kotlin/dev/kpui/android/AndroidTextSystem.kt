package dev.kpui.android

import android.graphics.Paint
import android.graphics.Typeface
import android.os.Build
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import android.text.TextUtils
import dev.kpui.Caret
import dev.kpui.TextAlign
import dev.kpui.TextLayout
import dev.kpui.TextStyle
import dev.kpui.TextSystem
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min

/**
 * Text layout through Android's `StaticLayout`. All measurements are in logical pixels: the
 * view scales its canvas by the display density, so text is laid out as if the density were 1.
 */
class AndroidTextSystem : TextSystem {
    private val typefaces = HashMap<Triple<String?, Int, Boolean>, Typeface>()

    private fun typeface(style: TextStyle): Typeface =
        typefaces.getOrPut(Triple(style.fontFamily, style.fontWeight.value, style.italic)) {
            val base = style.fontFamily?.let { Typeface.create(it, Typeface.NORMAL) } ?: Typeface.DEFAULT
            if (Build.VERSION.SDK_INT >= 28) {
                Typeface.create(base, style.fontWeight.value, style.italic)
            } else {
                val bold = style.fontWeight.value >= 600
                val flags = when {
                    bold && style.italic -> Typeface.BOLD_ITALIC
                    bold -> Typeface.BOLD
                    style.italic -> Typeface.ITALIC
                    else -> Typeface.NORMAL
                }
                Typeface.create(base, flags)
            }
        }

    override fun layout(text: String, style: TextStyle, maxWidth: Float, maxLines: Int, ellipsis: Boolean): TextLayout {
        val paint = TextPaint(TEXT_PAINT_FLAGS).apply {
            color = style.color.argb
            textSize = style.fontSize
            typeface = typeface(style)
            isUnderlineText = style.underline
            isStrikeThruText = style.strikethrough
            // Where the font has them; ShapedTextSystem makes them for every font.
            if (style.tabularNums) fontFeatureSettings = "'tnum'"
        }
        val bounded = maxWidth.isFinite()
        val desired = Layout.getDesiredWidth(text, paint)
        val width = if (bounded) max(0, floor(maxWidth + 0.01f).toInt()) else ceil(desired).toInt()
        val alignment = if (!bounded) Layout.Alignment.ALIGN_NORMAL else when (style.align) {
            TextAlign.Start -> Layout.Alignment.ALIGN_NORMAL
            TextAlign.Center -> Layout.Alignment.ALIGN_CENTER
            TextAlign.End -> Layout.Alignment.ALIGN_OPPOSITE
        }
        val builder = StaticLayout.Builder.obtain(text, 0, text.length, paint, width)
            .setAlignment(alignment)
            .setIncludePad(false)
        style.lineHeight?.let { multiplier ->
            // kpui's line height is a multiple of the font size, Android's of the natural line height.
            val metrics = paint.fontMetrics
            val natural = metrics.descent - metrics.ascent
            if (natural > 0f) builder.setLineSpacing(0f, multiplier * style.fontSize / natural)
        }
        if (maxLines != Int.MAX_VALUE) builder.setMaxLines(maxLines)
        if (ellipsis && bounded) builder.setEllipsize(TextUtils.TruncateAt.END)
        return AndroidTextLayout(text, builder.build(), desired, longestWord(text, paint))
    }

    private fun longestWord(text: String, paint: TextPaint): Float {
        var longest = 0f
        var start = 0
        for (i in 0..text.length) {
            if (i == text.length || text[i].isWhitespace()) {
                if (i > start) longest = max(longest, paint.measureText(text, start, i))
                start = i + 1
            }
        }
        return longest
    }
}

class AndroidTextLayout internal constructor(
    override val text: String,
    val layout: StaticLayout,
    override val maxIntrinsicWidth: Float,
    override val minIntrinsicWidth: Float,
) : TextLayout {
    override val width: Float = run {
        var widest = 0f
        for (line in 0 until layout.lineCount) widest = max(widest, lineWidth(line))
        widest
    }

    /**
     * `getLineWidth` leaves out the spaces a line ends with. Where it was wrapped or cut off,
     * they hang over; before a hard break or at the end of the text they take room, up to the
     * layout's width, as in `ShapedTextLayout`.
     */
    private fun lineWidth(line: Int): Float {
        val visible = layout.getLineWidth(line)
        if (layout.getEllipsisCount(line) > 0) return visible
        val start = layout.getLineStart(line)
        var end = layout.getLineEnd(line)
        if (end > start && text[end - 1] == '\n') end-- else if (end < text.length) return visible
        if (end == start || !text[end - 1].isWhitespace()) return visible
        return max(visible, min(Layout.getDesiredWidth(text, start, end, layout.paint), layout.width.toFloat()))
    }

    override val height: Float = layout.height.toFloat()
    override val lineCount: Int = layout.lineCount
    override val firstBaseline: Float get() = layout.getLineBaseline(0).toFloat()

    override fun caretX(offset: Int): Float =
        if (text.isEmpty()) 0f else layout.getPrimaryHorizontal(offset.coerceIn(0, text.length))

    override fun offsetAt(x: Float, y: Float): Int {
        if (text.isEmpty()) return 0
        val line = layout.getLineForVertical(y.toInt().coerceAtLeast(0))
        return layout.getOffsetForHorizontal(line, x).coerceIn(0, text.length)
    }

    override fun lineAt(caret: Caret): Int {
        val offset = caret.offset.coerceIn(0, text.length)
        val line = layout.getLineForOffset(offset)
        // Where a line was wrapped, an upstream caret at the start of the next one ends it.
        val wrapped = line > 0 && layout.getLineStart(line) == offset && text[offset - 1] != '\n'
        return if (caret.upstream && wrapped) line - 1 else line
    }

    override fun lineStart(line: Int): Int = layout.getLineStart(line)

    override fun lineEnd(line: Int): Int {
        val end = layout.getLineEnd(line)
        return when {
            end > 0 && text[end - 1] == '\n' -> end - 1
            line == layout.lineCount - 1 -> end
            // Wrapped: the spaces it ends with hang over, where no caret goes.
            else -> layout.getLineVisibleEnd(line)
        }
    }

    override fun lineTop(line: Int): Float = layout.getLineTop(line).toFloat()

    override fun lineHeight(line: Int): Float = (layout.getLineBottom(line) - layout.getLineTop(line)).toFloat()
}
