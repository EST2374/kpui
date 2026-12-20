package dev.kpui

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Line-drawing and block characters as a terminal grid draws them: which pixels of a cell they fill. */
class TerminalBoxesTest {
    private val ink = Color(0xFF112233.toInt())

    // The character in a cell of [width] by [height] pixels with lines one pixel wide, as rows
    // of '#' and '.'.
    private fun cell(ch: Char, width: Int = 7, height: Int = 7): String {
        val scene = Scene()
        scene.terminalBox(ch.code, 0f, 0f, width.toFloat(), height.toFloat(), 1f, 1f, ink, ink)
        return picture(scene, width, height)
    }

    private fun picture(scene: Scene, width: Int, height: Int): String {
        val filled = BooleanArray(width * height)
        for (op in scene.ops) {
            op as DrawOp.Quad
            assertEquals<Fill?>(ink, op.fill)
            val b = op.bounds
            assertTrue(b.width > 0f && b.height > 0f, "an empty box: $b")
            for (edge in listOf(b.x, b.y, b.right, b.bottom)) assertEquals(edge.toInt().toFloat(), edge, "on a pixel")
            assertTrue(b.x >= 0f && b.y >= 0f && b.right <= width && b.bottom <= height, "inside the cell: $b")
            for (y in b.y.toInt() until b.bottom.toInt()) for (x in b.x.toInt() until b.right.toInt()) filled[y * width + x] = true
        }
        return (0 until height).joinToString("\n") { y -> (0 until width).joinToString("") { x -> if (filled[y * width + x]) "#" else "." } }
    }

    private fun assertCell(expected: String, ch: Char, width: Int = 7, height: Int = 7) =
        assertEquals(expected.trimIndent(), cell(ch, width, height), "U+${ch.code.toString(16)} $ch")

    @Test
    fun lightLinesReachTheEdgesAndMeetInTheMiddle() {
        assertCell(
            """
            .......
            .......
            .......
            #######
            .......
            .......
            .......
            """,
            '─',
        )
        assertCell(
            """
            ...#...
            ...#...
            ...#...
            ...#...
            ...#...
            ...#...
            ...#...
            """,
            '│',
        )
        assertCell(
            """
            .......
            .......
            .......
            ...####
            ...#...
            ...#...
            ...#...
            """,
            '┌',
        )
        assertCell(
            """
            ...#...
            ...#...
            ...#...
            ####...
            .......
            .......
            .......
            """,
            '┘',
        )
        assertCell(
            """
            ...#...
            ...#...
            ...#...
            ...####
            ...#...
            ...#...
            ...#...
            """,
            '├',
        )
        assertCell(
            """
            ...#...
            ...#...
            ...#...
            #######
            ...#...
            ...#...
            ...#...
            """,
            '┼',
        )
    }

    @Test
    fun aLineThatGoesThroughIsOneBox() {
        for (ch in "─━│┃") {
            val scene = Scene()
            scene.terminalBox(ch.code, 0f, 0f, 8f, 17f, 1f, 1f, ink, ink)
            assertEquals(1, scene.ops.size, "$ch")
        }
        val cross = Scene()
        cross.terminalBox('┼'.code, 0f, 0f, 8f, 17f, 1f, 1f, ink, ink)
        assertEquals(2, cross.ops.size)
    }

    @Test
    fun heavyLinesAreTwiceAsWide() {
        assertCell(
            """
            ........
            ........
            ........
            ########
            ########
            ........
            ........
            ........
            """,
            '━', 8, 8,
        )
        assertCell(
            """
            ........
            ........
            ........
            ...#####
            ...#####
            ...##...
            ...##...
            ...##...
            """,
            '┏', 8, 8,
        )
        // A heavy line crossed by a light one, and a heavy one that goes on as a light one.
        assertCell(
            """
            ...#....
            ...#....
            ...#....
            ########
            ########
            ...#....
            ...#....
            ...#....
            """,
            '┿', 8, 8,
        )
        assertCell(
            """
            ........
            ........
            ........
            ########
            ####....
            ........
            ........
            ........
            """,
            '╾', 8, 8,
        )
    }

    @Test
    fun doubleLinesTurnAndBranchLineByLine() {
        assertCell(
            """
            .......
            .......
            #######
            .......
            #######
            .......
            .......
            """,
            '═',
        )
        assertCell(
            """
            .......
            .......
            ..#####
            ..#....
            ..#.###
            ..#.#..
            ..#.#..
            """,
            '╔',
        )
        assertCell(
            """
            ..#.#..
            ..#.#..
            ###.#..
            ....#..
            #####..
            .......
            .......
            """,
            '╝',
        )
        assertCell(
            """
            ..#.#..
            ..#.#..
            ###.###
            .......
            ###.###
            ..#.#..
            ..#.#..
            """,
            '╬',
        )
        assertCell(
            """
            ..#.#..
            ..#.#..
            ..#.###
            ..#....
            ..#.###
            ..#.#..
            ..#.#..
            """,
            '╠',
        )
        assertCell(
            """
            .......
            .......
            #######
            .......
            ###.###
            ..#.#..
            ..#.#..
            """,
            '╦',
        )
    }

    @Test
    fun singleAndDoubleLinesJoin() {
        assertCell(
            """
            ...#...
            ...#...
            #######
            ...#...
            #######
            ...#...
            ...#...
            """,
            '╪',
        )
        assertCell(
            """
            ..#.#..
            ..#.#..
            ..#.#..
            #######
            ..#.#..
            ..#.#..
            ..#.#..
            """,
            '╫',
        )
        assertCell(
            """
            ..#.#..
            ..#.#..
            ..#.#..
            ..#.###
            ..#.#..
            ..#.#..
            ..#.#..
            """,
            '╟',
        )
        assertCell(
            """
            .......
            .......
            #######
            .......
            #######
            ...#...
            ...#...
            """,
            '╤',
        )
        assertCell(
            """
            .......
            .......
            ...####
            ...#...
            ...####
            ...#...
            ...#...
            """,
            '╒',
        )
        assertCell(
            """
            .......
            .......
            .......
            ..#####
            ..#.#..
            ..#.#..
            ..#.#..
            """,
            '╓',
        )
        assertCell(
            """
            ...#...
            ...#...
            ####...
            ...#...
            ####...
            ...#...
            ...#...
            """,
            '╡',
        )
    }

    @Test
    fun halfLinesEndInTheMiddle() {
        assertCell(
            """
            .......
            .......
            .......
            ####...
            .......
            .......
            .......
            """,
            '╴',
        )
        assertCell(
            """
            .......
            .......
            .......
            ...#...
            ...#...
            ...#...
            ...#...
            """,
            '╷',
        )
    }

    @Test
    fun dashesLeaveGaps() {
        assertCell(
            """
            ........
            ........
            ........
            ###.###.
            ........
            ........
            ........
            """,
            '╌', 8, 7,
        )
        assertCell(
            """
            ........
            ........
            ........
            #.#.#.#.
            ........
            ........
            ........
            """,
            '┈', 8, 7,
        )
        assertCell(
            """
            ...#...
            ...#...
            ...#...
            .......
            ...#...
            ...#...
            ...#...
            .......
            ...#...
            ...#...
            ...#...
            .......
            """,
            '┆', 7, 12,
        )
    }

    @Test
    fun blocksFillTheirPartOfTheCell() {
        assertCell("####\n####\n....\n....", '▀', 4, 4)
        assertCell("....\n....\n####\n####", '▄', 4, 4)
        assertCell("##..\n##..\n##..\n##..", '▌', 4, 4)
        assertCell("..##\n..##\n..##\n..##", '▐', 4, 4)
        assertCell("####\n####\n####\n####", '█', 4, 4)
        assertCell("........\n".repeat(7) + "########", '▁', 8, 8)
        assertCell("........\n".repeat(5) + "########\n".repeat(3).trimEnd(), '▃', 8, 8)
        assertCell("#.......\n".repeat(8).trimEnd(), '▏', 8, 8)
        assertCell("######..\n".repeat(8).trimEnd(), '▊', 8, 8)
        assertCell("########\n" + "........\n".repeat(7).trimEnd(), '▔', 8, 8)
        assertCell(".......#\n".repeat(8).trimEnd(), '▕', 8, 8)
        assertCell("....\n....\n##..\n##..", '▖', 4, 4)
        assertCell("##..\n##..\n..##\n..##", '▚', 4, 4)
        assertCell("..##\n..##\n####\n####", '▟', 4, 4)
        assertCell("####\n####\n##..\n##..", '▛', 4, 4)
        // A thin part of a small cell is still a pixel.
        assertCell("...\n...\n###", '▁', 3, 3)
        assertCell("#..\n#..\n#..", '▏', 3, 3)
    }

    @Test
    fun aRoundedCornerIsAQuarterOfABorderCutToItsCell() {
        // Where the arc's two ends leave an 8 by 17 cell: the middle of the edges it joins.
        for ((ch, toRight, toBottom) in listOf(Triple('╭', true, true), Triple('╮', false, true), Triple('╯', false, false), Triple('╰', true, false))) {
            val scene = Scene()
            scene.terminalBox(ch.code, 16f, 34f, 8f, 17f, 1f, 1f, ink, ink)
            val ops = scene.ops
            assertEquals(3, ops.size, "$ch")
            val clip = (ops[0] as DrawOp.PushClip).bounds
            assertEquals(Rect(16f, 34f, 8f, 17f), clip)
            val ring = ops[1] as DrawOp.Quad
            assertEquals(null, ring.fill)
            assertEquals(ink, ring.borderColor)
            assertEquals(Edges(1f, 1f, 1f, 1f), ring.borderWidths)
            assertTrue(ops[2] is DrawOp.PopClip)
            val b = ring.bounds
            // The side that carries the line: at x 19 (to 20) and y 42 (to 43), as `│` and `─` are.
            if (toRight) assertEquals(19f, b.x) else assertEquals(20f, b.right)
            if (toBottom) assertEquals(42f, b.y) else assertEquals(43f, b.bottom)
            // The other sides and the three other corners are outside the cell.
            val r = ring.radii.topLeft
            assertTrue(r in 4f..5f, "radius $r")
            if (toRight) assertTrue(b.right - r >= clip.right) else assertTrue(b.x + r <= clip.x)
            if (toBottom) assertTrue(b.bottom - r >= clip.bottom) else assertTrue(b.y + r <= clip.y)
            // The arc ends where the cell does, so the straight part of the next cell goes on from it.
            if (toRight) assertEquals(clip.right, b.x + r) else assertEquals(clip.x, b.right - r)
        }
    }

    @Test
    fun everyCharacterOfTheTwoBlocksDrawsSomethingInsideItsCell() {
        for (code in 0x2500..0x259F) {
            if (!isTerminalBox(code)) continue
            if (code in 0x256D..0x2570) continue
            for ((w, h) in listOf(7 to 15, 8 to 17, 9 to 18, 10 to 20)) {
                val scene = Scene()
                scene.terminalBox(code, 0f, 0f, w.toFloat(), h.toFloat(), 1f, 1f, ink, ink)
                assertTrue(scene.ops.isNotEmpty(), "U+${code.toString(16)}")
                assertTrue('#' in picture(scene, w, h))
            }
        }
        assertTrue(!isTerminalBox('╱'.code) && !isTerminalBox('╳'.code), "diagonals are the font's")
        assertTrue(!isTerminalBox(0x24FF) && !isTerminalBox(0x25A0))
    }

    @Test
    fun linesOfNeighbouringCellsMeetAtEveryScale() {
        // A cell that is not a whole number of pixels wide: the grid snaps its edges, and the
        // line of a cell must start where it would in any other.
        for (scale in listOf(1f, 1.25f, 1.5f, 2f, 3f)) {
            val thin = maxOf(1f, kotlin.math.floor(scale + 0.5f)) / scale
            val heights = HashSet<Float>()
            for (column in 0 until 12) {
                val x0 = kotlin.math.round(column * 8.4f * scale) / scale
                val x1 = kotlin.math.round((column + 1) * 8.4f * scale) / scale
                val scene = Scene()
                val y0 = kotlin.math.round(17f * scale) / scale
                scene.terminalBox('─'.code, x0, y0, x1 - x0, kotlin.math.round(34f * scale) / scale - y0, thin, scale, ink, ink)
                val line = (scene.ops.single() as DrawOp.Quad).bounds
                assertEquals(x0, line.x)
                assertEquals(x1, line.right, 0.001f)
                heights += line.y
                assertEquals(thin, line.height)
                val onPixel = line.y * scale
                assertEquals(kotlin.math.round(onPixel), onPixel, 0.001f, "y on a device pixel at $scale")
            }
            assertEquals(1, heights.size, "one y for the whole row at $scale")
        }
    }
}
