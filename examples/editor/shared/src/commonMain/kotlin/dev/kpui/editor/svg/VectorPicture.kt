@file:OptIn(ExperimentalKpuiApi::class)

package dev.kpui.editor.svg

import dev.kpui.Color
import dev.kpui.ExperimentalKpuiApi
import dev.kpui.Path
import dev.kpui.PathPaint
import dev.kpui.editor.model.Rope
import kotlin.math.abs

/**
 * A picture made of shapes, [width] by [height] of its own units. [marks] are what is drawn, the
 * first of them undermost. [leftOut] names what the file asks for and the editor does not draw,
 * for whoever wonders why it looks different elsewhere.
 */
internal class VectorPicture(val width: Float, val height: Float, val marks: List<Mark>, val leftOut: List<String>) {
    /** One thing that is drawn, its places in the units of the picture. */
    sealed interface Mark

    /** The inside of [path]; lines are shapes too. */
    class Shape(val path: Path, val paint: PathPaint) : Mark

    /**
     * A line of text that begins ([anchor] 0), has its middle (0.5) or ends (1) at ([x], [y]) on
     * its baseline, turned by [degrees] around that point.
     */
    class Words(val x: Float, val y: Float, val degrees: Float, val anchor: Float, val runs: List<Run>) : Mark

    /** A part of a line that looks the same, moved by ([dx], [dy]) from where the one before it ended. */
    class Run(
        val text: String, val size: Float, val color: Color, val weight: Int, val italic: Boolean, val family: String?,
        val dx: Float, val dy: Float,
    )

    /**
     * Whether what lies undermost and most of the rest is as light or as dark as [ground], so that
     * hardly anything would be seen on it: an app's icon is often white alone.
     */
    fun hidesOn(ground: Color): Boolean {
        if (marks.isEmpty()) return false
        val light = brightness(ground)
        fun isLost(color: Color) = abs(brightness(color) - light) * color.alpha / 255f < SEEN
        fun isLost(mark: Mark) = when (mark) {
            is Shape -> mark.paint.gradient?.stops?.all { isLost(it.color) } ?: isLost(mark.paint.color)
            is Words -> mark.runs.all { isLost(it.color) }
        }
        return isLost(marks[0]) && marks.count { isLost(it) } * 2 > marks.size
    }

    private fun brightness(color: Color): Float = (0.299f * color.red + 0.587f * color.green + 0.114f * color.blue) / 255f

    companion object {
        /** How much lighter or darker than what is under it a colour has to be. */
        private const val SEEN = 0.15f

        /** The largest file that is read as one. */
        const val MAX_BYTES: Int = 4 * 1024 * 1024

        /** Whether a file called [name] is one by its ending. */
        fun canRead(name: String): Boolean = name.substringAfterLast('.', "").lowercase() == "svg"

        /** Whether [text] is one of Android's vector drawables, whose name does not say it: other files of theirs are XML as well. */
        fun isDrawable(name: String, text: Rope): Boolean =
            name.endsWith(".xml", ignoreCase = true) && DrawableReader.isOne(text.substring(0, minOf(text.length, MOST_BEFORE)))

        // How far in the first element is looked for.
        private const val MOST_BEFORE = 16_000

        /** The picture that the SVG file [text] describes, or `null` when it is none. */
        fun read(text: String): VectorPicture? = SvgNode.read(text)?.let { SvgReader(it).read() }

        /** The picture that the vector drawable [text] describes, or `null`; [colors] are those that the project has names for. */
        fun readDrawable(text: String, colors: Map<String, String> = emptyMap()): VectorPicture? {
            val leftOut = LinkedHashSet<String>()
            return DrawableReader(leftOut, colors::get).read(text)?.let { SvgReader(it, leftOut).read() }
        }
    }
}
