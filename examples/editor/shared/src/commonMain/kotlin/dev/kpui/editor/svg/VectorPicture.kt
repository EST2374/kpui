@file:OptIn(ExperimentalKpuiApi::class)

package dev.kpui.editor.svg

import dev.kpui.Color
import dev.kpui.ExperimentalKpuiApi
import dev.kpui.Path
import dev.kpui.PathPaint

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

    companion object {
        /** The largest file that is read as one. */
        const val MAX_BYTES: Int = 4 * 1024 * 1024

        /** Whether a file called [name] is one by its ending. */
        fun canRead(name: String): Boolean = name.substringAfterLast('.', "").lowercase() == "svg"

        /** The picture that the SVG file [text] describes, or `null` when it is none. */
        fun read(text: String): VectorPicture? = SvgReader(text).read()
    }
}
