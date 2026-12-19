package dev.kpui.desktop

import dev.kpui.DrawOp
import dev.kpui.Element
import dev.kpui.Modifiers
import dev.kpui.Scene
import dev.kpui.Terminal
import dev.kpui.TerminalPalette
import dev.kpui.View
import dev.kpui.div
import dev.kpui.p
import dev.kpui.px
import dev.kpui.size
import dev.kpui.terminalGrid
import dev.kpui.textSize
import java.io.File
import java.lang.management.ManagementFactory
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertTrue

private class TerminalView(val terminal: Terminal, val width: Int, val height: Int, val palette: TerminalPalette) : View() {
    override fun render(): Element = div {
        size(width.px, height.px)
        terminalGrid(terminal) {
            palette(palette)
            size(width.px, height.px)
            p(6.px)
            textSize(14.px)
        }
    }
}

/** The terminal grid with Skia's fonts: glyphs in their cells, pictures, and what frames allocate. */
class TerminalSkiaTest {
    private val esc = "\u001b"
    private val out = File("build/terminal").apply { mkdirs() }

    private fun window(terminal: Terminal, width: Int, height: Int, scale: Float = 1f, palette: TerminalPalette = TerminalPalette.Dark) =
        HeadlessWindow(width, height, scale) { TerminalView(terminal, width, height, palette) }

    // What a shell session in a terminal looks like: a prompt, colours, attributes, line drawing,
    // wide characters and a full-screen program's bar.
    private fun session(t: Terminal) {
        t.write("$esc]0;kpui terminal\u0007")
        t.write("$esc[1;32mest@laptop$esc[0m:$esc[1;34m~/kpui$esc[0m$ ls --color\r\n")
        t.write("$esc[1;34mdocs$esc[0m  $esc[1;34mkpui-core$esc[0m  $esc[1;32mgradlew$esc[0m  README.md  $esc[4mCHANGELOG.md$esc[0m\r\n")
        t.write("$esc[1mbold$esc[0m $esc[3mitalic$esc[0m $esc[4munderline$esc[0m $esc[9mstrike$esc[0m $esc[2mdim$esc[0m $esc[7minverse$esc[0m\r\n")
        for (i in 0 until 16) t.write("$esc[48;5;${i}m  ")
        t.write("$esc[0m\r\n")
        for (i in 0 until 36) t.write("$esc[48;5;${16 + i * 6}m ")
        for (i in 0 until 24) t.write("$esc[48;5;${232 + i}m ")
        t.write("$esc[0m\r\n")
        for (i in 0 until 40) t.write("$esc[48;2;${i * 6};${100 + i * 3};${200 - i * 4}m ")
        t.write("$esc[0m\r\n")
        t.write("$esc(0lqqqqqqqqqqqk$esc(B\r\n")
        t.write("$esc(0x$esc(B 日本語 OK $esc(0x$esc(B\r\n")
        t.write("$esc(0mqqqqqqqqqqqj$esc(B\r\n")
        t.write("Ünïcödé: é, Ω, →, ✓\r\n")
        t.write("$esc[30;47m NORMAL $esc[0m$esc[7m main.kt                         $esc[0m\r\n")
        t.write("$esc[1;32mest@laptop$esc[0m:$esc[1;34m~/kpui$esc[0m$ echo hello")
    }

    @Test
    fun aSessionAsPictures() {
        val terminal = Terminal(80, 24)
        val window = window(terminal, 560, 280)
        try {
            session(terminal)
            window.renderFrame()
            window.window.mouseDown(10f, 10f)
            window.window.mouseUp(10f, 10f)
            window.screenshot(File(out, "terminal-dark.png"))
        } finally {
            window.dispose()
        }
        val light = Terminal(80, 24)
        val lightWindow = window(light, 560, 280, scale = 2f, palette = TerminalPalette.Light)
        try {
            session(light)
            lightWindow.renderFrame()
            // A selection over the second and third lines.
            lightWindow.window.mouseDown(40f, 30f)
            lightWindow.window.mouseMove(120f, 48f)
            lightWindow.window.mouseUp(120f, 48f)
            lightWindow.screenshot(File(out, "terminal-light@2x.png"))
        } finally {
            lightWindow.dispose()
        }
    }

    // Frames, a table and bars as programs draw them with line-drawing and block characters.
    private fun boxes(t: Terminal) {
        t.write("┌──────────┬───────┐ ┏━━━━━━━━━━┳━━━━━━━┓ ╔══════════╦═══════╗ ╭──────────────╮\r\n")
        t.write("│ name     │ size  │ ┃ name     ┃ size  ┃ ║ name     ║ size  ║ │ $esc[1mrounded$esc[0m      │\r\n")
        t.write("├──────────┼───────┤ ┣━━━━━━━━━━╋━━━━━━━┫ ╠══════════╬═══════╣ │ ┄┄┄┄ ╌╌╌╌ ┈┈ │\r\n")
        t.write("│ kpui     │ 12 MB │ ┃ kpui     ┃ 12 MB ┃ ║ kpui     ║ 12 MB ║ │ ┆ ┊ ╎ ┇ ┋ ╏  │\r\n")
        t.write("└──────────┴───────┘ ┗━━━━━━━━━━┻━━━━━━━┛ ╚══════════╩═══════╝ ╰──────────────╯\r\n")
        t.write("╒═════╤═════╕ ╓─────╥─────╖ ┍━━━━━┯━━━━━┑ ┎─────┰─────┒  $esc[32m┌─┐$esc[0m$esc[44m┌─┐$esc[0m$esc[7m┌─┐$esc[0m ╴╵╶╷ ╸╹╺╻\r\n")
        t.write("╞═════╪═════╡ ╟─────╫─────╢ ┝━━━━━┿━━━━━┥ ┠─────╂─────┨  $esc[32m└─┘$esc[0m$esc[44m└─┘$esc[0m$esc[7m└─┘$esc[0m ╼╽╾╿ ╱╲╳\r\n")
        t.write("╘═════╧═════╛ ╙─────╨─────╜ ┕━━━━━┷━━━━━┙ ┖─────┸─────┚\r\n")
        t.write("\r\n")
        t.write("$esc[32m████████████▌$esc[90m░░░░░░░░░░░░$esc[0m 52 %   ▁▂▃▄▅▆▇█  ▏▎▍▌▋▊▉█  ░▒▓█  ▖▗▘▙▚▛▜▝▞▟  ▀▄▌▐ ▔▕\r\n")
        t.write("$esc[38;5;208m▄▄▄▄$esc[38;5;39m▀▀▀▀$esc[48;5;208m▀▀▀▀$esc[0m$esc[38;5;196m▄$esc[38;5;202m▅$esc[38;5;208m▆$esc[38;5;214m▇$esc[38;5;220m█$esc[38;5;214m▇$esc[38;5;208m▆$esc[38;5;202m▅$esc[38;5;196m▄$esc[0m\r\n")
        t.write("$ ")
    }

    @Test
    fun boxesAsPictures() {
        for ((name, scale) in listOf("terminal-boxes.png" to 1f, "terminal-boxes@1.5x.png" to 1.5f, "terminal-boxes@2x.png" to 2f)) {
            val terminal = Terminal(80, 24)
            val window = window(terminal, 580, 190, scale = scale)
            try {
                boxes(terminal)
                window.renderFrame()
                window.window.mouseDown(10f, 10f)
                window.window.mouseUp(10f, 10f)
                window.screenshot(File(out, name))
            } finally {
                window.dispose()
            }
        }
    }

    @Test
    fun glyphsStandInTheirCells() {
        val terminal = Terminal(80, 24)
        val window = window(terminal, 400, 200)
        try {
            terminal.write("ab日c→d$esc[1mBold$esc[0m")
            val scene = window.renderFrame()
            val runs = scene.ops.filterIsInstance<DrawOp.Glyphs>()
            assertTrue(runs.isNotEmpty())
            // The x of every glyph, by the character it stands for.
            val xs = HashMap<Char, Float>()
            for (op in runs) {
                val run = op.run
                for (g in run.glyphs.indices) xs.putIfAbsent(run.text[run.clusters[g]], op.x + run.positions[g * 2])
            }
            val origin = xs.getValue('a')
            val cell = xs.getValue('b') - origin
            assertTrue(cell > 6f && cell < 12f, "a cell is $cell px wide")
            fun column(c: Char) = (xs.getValue(c) - origin) / cell
            for ((c, expected) in listOf('日' to 2f, 'c' to 4f, '→' to 5f, 'd' to 6f, 'B' to 7f, 'o' to 8f, 'l' to 9f)) {
                assertTrue(abs(column(c) - expected) < 0.01f, "'$c' is in column ${column(c)}, not $expected")
            }
        } finally {
            window.dispose()
        }
    }

    private fun allocatedBytes(): Long {
        val bean = ManagementFactory.getThreadMXBean() as com.sun.management.ThreadMXBean
        return bean.getThreadAllocatedBytes(Thread.currentThread().id)
    }

    /** What drawing [frames] frames allocates, the median. */
    private fun HeadlessWindow.measure(frames: Int, change: (Int) -> Unit): Long {
        val samples = LongArray(frames)
        for (i in 0 until frames) {
            change(i)
            val before = allocatedBytes()
            window.draw(width.toFloat(), height.toFloat(), scale, 0L)
            samples[i] = allocatedBytes() - before
        }
        samples.sort()
        return samples[frames / 2]
    }

    @Test
    fun aFullScreenThatWasDrawnBeforeAllocatesNothing() {
        val terminal = Terminal(80, 40)
        val window = window(terminal, 80 * 9, 40 * 18)
        try {
            window.renderFrame()
            val columns = terminal.columns
            val rows = terminal.rows
            assertTrue(columns >= 80 && rows >= 38, "the grid has $columns × $rows cells")
            // Every line full, in several colours.
            for (r in 0 until rows) {
                terminal.write("$esc[${r + 1};1H")
                for (c in 0 until columns) terminal.write("$esc[3${(r + c) % 8}m${'a' + (c + r) % 26}")
            }
            // And a frame around it, which the grid draws itself.
            terminal.write("$esc[1;1H╭" + "─".repeat(columns - 2) + "╮")
            for (r in 1 until rows - 1) terminal.write("$esc[${r + 1};1H│$esc[${r + 1};${columns}H║")
            terminal.write("$esc[$rows;1H╰" + "═".repeat(columns - 2) + "╝")
            terminal.write("$esc[0m")
            window.renderFrame()
            window.renderFrame()
            // Moving the cursor has the whole grid painted again, from the lines it kept.
            val steady = window.measure(21) { i -> terminal.write("$esc[${i % rows + 1};${i % columns + 1}H") }
            // What a frame of the window costs whatever it shows, measured with a grid of a few cells.
            val tiny = Terminal(80, 40)
            val small = window(tiny, 40, 40)
            val base = try {
                small.renderFrame()
                small.renderFrame()
                small.measure(21) { i -> tiny.write("$esc[${i % 2 + 1};1H") }
            } finally {
                small.dispose()
            }
            assertTrue(steady - base < 256, "a frame of $columns × $rows cells allocated $steady bytes, one of a few cells $base")
            // A line that changes is shaped again, and only that one.
            val oneLine = window.measure(21) { i -> terminal.write("$esc[${i % rows + 1};1H${'A' + i % 26}") }
            assertTrue(oneLine < 64_000, "a frame with one new line allocated $oneLine bytes")
        } finally {
            window.dispose()
        }
    }

    @Test
    fun copyingUsesTheClipboard() {
        val terminal = Terminal(80, 24)
        val window = window(terminal, 400, 200)
        try {
            terminal.write("copy me")
            window.renderFrame()
            window.window.mouseDown(10f, 10f, clickCount = 2)
            window.window.mouseUp(10f, 10f, clickCount = 2)
            window.window.keyDown("c", Modifiers(control = true, shift = true))
            assertTrue(window.clipboardText == "copy", "copied ${window.clipboardText}")
        } finally {
            window.dispose()
        }
    }

    @Suppress("unused")
    private fun Scene.glyphCount(): Int = ops.filterIsInstance<DrawOp.Glyphs>().sumOf { it.run.glyphs.size }
}
