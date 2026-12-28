@file:OptIn(ExperimentalKpuiApi::class)

package dev.kpui.editor.svg

import dev.kpui.Color
import dev.kpui.ExperimentalKpuiApi
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SvgReaderTest {
    private fun svg(inside: String, box: String = "0 0 100 100") = "<svg xmlns=\"http://www.w3.org/2000/svg\" viewBox=\"$box\">$inside</svg>"
    private fun read(inside: String) = assertNotNull(VectorPicture.read(svg(inside)))
    private fun shapes(inside: String) = read(inside).marks.map { it as VectorPicture.Shape }
    private fun colors(inside: String) = shapes(inside).map { it.paint.color.argb.toUInt().toString(16) }
    private fun box(shape: VectorPicture.Shape): String {
        val box = Bounds.of(shape.path, 0.01f)
        return listOf(box.left, box.top, box.right, box.bottom).joinToString(" ") { (kotlin.math.round(it * 10) / 10).toString().removeSuffix(".0") }
    }

    // Whether a renderer paints the point: what the path winds around.
    private fun covers(shape: VectorPicture.Shape, x: Float, y: Float): Boolean {
        var winding = 0
        for (line in flattened(shape.path, 0.01f)) for (i in 0 until line.count) {
            val k = (i + 1) % line.count
            val y0 = line.points[2 * i + 1]
            val y1 = line.points[2 * k + 1]
            if (y0 <= y == y1 <= y) continue
            val at = line.points[2 * i] + (y - y0) / (y1 - y0) * (line.points[2 * k] - line.points[2 * i])
            if (at > x) winding += if (y1 > y0) 1 else -1
        }
        return winding != 0
    }

    @Test
    fun theSizeIsSaidOrThatOfTheBox() {
        fun size(attributes: String) = VectorPicture.read("<svg $attributes/>")?.let { "${it.width} ${it.height}".replace(".0", "") }
        assertEquals("24 48", size("viewBox='0 0 24 48'"))
        assertEquals("100 200", size("viewBox='0 0 24 48' width='100'"))
        assertEquals("96 48", size("width='1in' height='48px'"))
        assertEquals("24 48", size("viewBox='0 0 24 48' width='100%' height='100%'"))
        assertEquals("300 150", size(""))
        assertNull(VectorPicture.read("<html><svg/></html>"))
        assertNull(VectorPicture.read("nothing at all"))
        assertNull(VectorPicture.read(""))
    }

    @Test
    fun coloursAreReadAsCssWritesThem() {
        assertEquals(Color(0xFFFF0000.toInt()), SvgColors.read("red"))
        assertEquals(Color(0xFF112233.toInt()), SvgColors.read("#123"))
        assertEquals(Color(0x80112233.toInt()), SvgColors.read("#11223380"))
        assertEquals(Color(0xFF0A141E.toInt()), SvgColors.read("rgb(10, 20, 30)"))
        assertEquals(Color(0x80FF0000.toInt()), SvgColors.read("rgb(100% 0% 0% / 50%)"))
        assertEquals(Color(0xFF00FF00.toInt()), SvgColors.read("hsl(120, 100%, 50%)"))
        for (wrong in listOf("", "none", "#12", "#ggg", "rgb(1,2)", "rgb(a,b,c)", "hsl(NaN 1% 1%)", "url(#a)", "rgb(")) assertNull(SvgColors.read(wrong), wrong)
    }

    @Test
    fun aColourComesFromTheNearestThatSaysOne() {
        val two = "<rect width='1' height='1'/>"
        assertEquals(listOf("ff000000"), colors(two))
        assertEquals(listOf("ff0000ff"), colors("<g fill='blue'>$two</g>"))
        assertEquals(listOf("80ff0000"), colors("<g fill='red' opacity='.5'>$two</g>"))
        assertEquals(listOf("ff008000"), colors("<g color='green'><rect fill='currentColor' width='1' height='1'/></g>"))
        // Attributes, then rules by how exact they are, then the element's own style, then what is important.
        val rules = "<style>/* x */ rect{fill:#010101} .a{fill:#020202} #b{fill:#030303} g > .c{fill:#040404} svg .d.e{fill:#050505} .f{fill:#060606!important} @media print{rect{fill:red}} .g:hover{fill:red}</style>"
        fun with(attributes: String) = colors("$rules<g><rect width='1' height='1' fill='white' $attributes/></g>").single().removePrefix("ff")
        assertEquals("010101", with(""))
        assertEquals("020202", with("class='a'"))
        assertEquals("030303", with("class='a' id='b'"))
        assertEquals("040404", with("class='c'"))
        assertEquals("050505", with("class='d e'"))
        assertEquals("070707", with("id='b' style='fill:#070707'"))
        assertEquals("060606", with("class='f' style='fill:#070707'"))
        assertEquals("010101", with("class='g'"))
    }

    @Test
    fun shapesLieWhereTheirGroupsPutThem() {
        assertEquals("10 20 40 60", box(shapes("<rect x='10' y='20' width='30' height='40' rx='5'/>").single()))
        assertEquals("30 30 70 70", box(shapes("<circle cx='50' cy='50' r='20'/>").single()))
        assertEquals("20 25 40 45", box(shapes("<g transform='translate(10 5)'><g transform='scale(2)'><rect x='5' y='10' width='10' height='10'/></g></g>").single()))
        assertEquals("40 0 50 20", box(shapes("<rect width='20' height='10' transform='rotate(90 0 0) translate(0 -50)'/>").single()))
        assertEquals("0 0 50 50", box(shapes("<svg width='50' height='50' viewBox='0 0 5 5'><rect width='5' height='5'/></svg>").single()))
        assertEquals("30 30 50 50", box(shapes("<symbol id='s' viewBox='0 0 10 10'><path d='M0 0h10v10H0z'/></symbol><use href='#s' x='30' y='30' width='20' height='20'/>").single()))
        // A picture that is not as wide as its place lies in the middle of it.
        val wide = assertNotNull(VectorPicture.read("<svg width='200' height='100' viewBox='0 0 10 10'><rect width='10' height='10'/></svg>"))
        assertEquals("50 0 150 100", box(wide.marks.single() as VectorPicture.Shape))
    }

    @Test
    fun whatIsNotToBeSeenIsNotDrawn() {
        assertEquals(0, shapes("<defs><rect width='9' height='9'/></defs><g display='none'><rect width='9' height='9'/></g><rect width='9' height='9' visibility='hidden'/><rect width='9' height='9' fill='none'/><rect width='0' height='9'/><rect width='9' height='9' opacity='0'/><use href='#gone'/>").size)
    }

    @Test
    fun aRingHasAHole() {
        val ring = "M0 0h30v30H0z M10 10h10v10H10z"
        val odd = shapes("<path fill-rule='evenodd' d='$ring'/>").single()
        assertTrue(covers(odd, 5f, 15f))
        assertTrue(!covers(odd, 15f, 15f))
        assertTrue(covers(shapes("<path d='$ring'/>").single(), 15f, 15f))
    }

    @Test
    fun linesHaveTheirWidthEndsAndCorners() {
        fun line(attributes: String, d: String = "M20 50H80") = shapes("<path fill='none' stroke='red' stroke-width='10' $attributes d='$d'/>").single()
        assertEquals("20 45 80 55", box(line("")))
        assertEquals("15 45 85 55", box(line("stroke-linecap='square'")))
        assertEquals("15 45 85 55", box(line("stroke-linecap='round'")))
        val dashed = line("stroke-dasharray='10 10'")
        assertEquals(listOf(true, false, true, false), listOf(25f, 35f, 45f, 55f).map { covers(dashed, it, 50f) })
        val moved = line("stroke-dasharray='10 10' stroke-dashoffset='10'")
        assertEquals(listOf(false, true, false, true), listOf(25f, 35f, 45f, 55f).map { covers(moved, it, 50f) })
        // The tip of a corner is there, or cut off.
        val corner = "M20 80V20H80"
        assertTrue(covers(line("", corner), 15.5f, 15.5f))
        assertTrue(!covers(line("stroke-linejoin='bevel'", corner), 15.5f, 15.5f))
        assertTrue(!covers(line("stroke-linejoin='round'", corner), 15.5f, 15.5f))
        // A closed one has a corner where it began.
        assertTrue(covers(line("", "M20 20H80V80H20z"), 15.5f, 15.5f))
        assertTrue(!covers(line("", "M20 20H80V80H20z"), 50f, 50f))
        // Round a circle there is no gap, and its middle stays free.
        val circle = shapes("<circle cx='50' cy='50' r='20' fill='none' stroke='red' stroke-width='10'/>").single()
        for (turn in 0 until 360 step 7) {
            val at = Affine.turned(turn.toFloat())
            assertTrue(covers(circle, 50 + at.x(20f, 0f), 50 + at.y(20f, 0f)), "$turn")
        }
        assertTrue(!covers(circle, 50f, 50f))
    }

    @Test
    fun gradientsAndClipsGoAlong() {
        val defs = "<defs><linearGradient id='a'><stop stop-color='red'/><stop offset='100%' style='stop-color:blue;stop-opacity:.5'/></linearGradient>" +
            "<linearGradient id='b' href='#a' x1='1' x2='0'/><clipPath id='c'><circle cx='5' cy='5' r='5'/></clipPath><clipPath id='all'><rect width='100' height='100'/></clipPath><clipPath id='none'/></defs>"
        val shape = shapes("$defs<rect x='10' width='20' height='10' fill='url(#a)'/>").single()
        val gradient = assertNotNull(shape.paint.gradient)
        assertEquals(10f to 20f, gradient.tx to gradient.a)
        assertEquals(listOf(0xFFFF0000.toInt(), 0x800000FF.toInt()), gradient.stops.map { it.color.argb })
        val other = assertNotNull(shapes("$defs<rect x='10' width='20' height='10' fill='url(#b)'/>").single().paint.gradient)
        assertEquals(30f to -20f, other.tx to other.a)
        val cut = shapes("$defs<g transform='translate(10 0)' clip-path='url(#c)'><rect width='50' height='50'/></g>").single().paint.clips.single()
        assertEquals("10 0 20 10", Bounds.of(cut.shapes.single(), 0.01f).let { "${it.left} ${it.top} ${it.right} ${it.bottom}".replace(".0", "") })
        // One as large as the picture cuts nothing, an empty one all.
        assertTrue(shapes("$defs<rect width='5' height='5' clip-path='url(#all)'/>").single().paint.clips.isEmpty())
        assertEquals(0, shapes("$defs<rect width='5' height='5' clip-path='url(#none)'/>").size)
        // Without its gradient a shape has the colour named behind it.
        assertEquals(listOf("ff00ff00"), colors("<rect width='5' height='5' fill='url(#gone) lime'/><rect width='5' height='5' fill='url(#gone)'/>"))
    }

    @Test
    fun arrowheadsPointAlongTheLine() {
        val marks = shapes("<marker id='m' viewBox='0 0 10 10' refX='10' refY='5' markerWidth='5' markerHeight='5' orient='auto'><path d='M0 0L10 5L0 10z'/></marker><path d='M50 10V50' stroke='red' stroke-width='2' fill='none' marker-end='url(#m)'/>")
        assertEquals("45 40 55 50", box(marks.last()))
    }

    @Test
    fun textKeepsItsPartsAndPlace() {
        val words = read("<text x='10' y='20' font-size='8' text-anchor='middle' font-weight='600'>\n  One <tspan fill='red'>two</tspan>  three </text>").marks.single() as VectorPicture.Words
        assertEquals("One |two| three", words.runs.joinToString("|") { it.text })
        assertEquals(listOf(10f, 20f, 0.5f), listOf(words.x, words.y, words.anchor))
        assertEquals(listOf(600, 600, 600), words.runs.map { it.weight })
        assertEquals(Color(0xFFFF0000.toInt()), words.runs[1].color)
        val lines = read("<text transform='rotate(90)'><tspan x='0' y='5'>a</tspan><tspan x='0' y='10'>b</tspan></text>").marks.map { it as VectorPicture.Words }
        assertEquals(listOf("a", "b"), lines.map { it.runs.single().text })
        assertTrue(abs(lines[1].degrees - 90f) < 0.01f && abs(lines[1].x + 10f) < 0.01f)
    }

    @Test
    fun whatIsLeftOutIsNamed() {
        assertEquals(listOf("filters", "embedded pictures", "HTML"), read("<g filter='url(#f)'><rect width='1' height='1'/></g><image/><foreignObject/>").leftOut)
        assertEquals(emptyList(), read("<filter id='f'/><rect width='1' height='1'/>").leftOut)
    }

    // It is read while it is typed.
    @Test
    fun aFileBrokenOffAnywhereIsRead() {
        val whole = svg("<style>.a{fill:red} g .b{stroke:blue}</style><g transform='rotate(4) scale(2,3)'><path class='a b' d='M10 10 C20 20 30 30 40.5 -4e1 A5 5 0 0 1 9 9z m1 1'/></g><text x='1'>a &amp; b<tspan dy='1em'>c</tspan></text><polyline points='1,2 3,4 5'/>")
        for (end in 0..whole.length) VectorPicture.read(whole.substring(0, end))
        for (cut in whole.indices step 3) VectorPicture.read(whole.removeRange(cut, minOf(whole.length, cut + 5)))
        // A path is drawn up to its mistake.
        for (d in listOf("M0 0H10V10 L", "M0 0H10V10 L5", "M0 0H10V10z 5", "M0 0H10V10z e", "M0 0H10V10 X9", "M0 0H10V10 l 5 -"))
            assertEquals("0 0 10 10", box(shapes("<path d='$d'/>").single()), d)
        assertEquals(0, shapes("<path d='nothing'/><path d=''/><path d='5 5'/>").size)
    }
}
