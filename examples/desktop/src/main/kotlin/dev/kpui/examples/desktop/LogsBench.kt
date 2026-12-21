package dev.kpui.examples.desktop

import dev.kpui.Kpui
import dev.kpui.ThemeMode
import dev.kpui.desktop.HeadlessWindow
import dev.kpui.examples.apps.logs.LogFile
import dev.kpui.examples.apps.logs.LogLevel
import dev.kpui.examples.apps.logs.LogModel
import dev.kpui.examples.apps.logs.LogsView
import dev.kpui.examples.apps.logs.SampleLogs
import dev.kpui.examples.apps.logs.logsThemes
import java.io.File
import kotlin.coroutines.CoroutineContext
import kotlin.system.exitProcess
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Runnable

/**
 * What the log viewer costs on a log of a million lines (roadmap W11), measured as the scenarios
 * of M0 are (`benchmarks/`): off-screen, the whole frame (`Window.draw` and Skia replaying the
 * scene) together with the input that caused it, against the 16.7 ms of a 60 Hz display and the
 * 8.3 ms of a 120 Hz one. `./gradlew :examples:desktop:logsBench` ends up here; arguments are the
 * file for the Markdown table, optionally the number of lines and `memory` for a log kept in memory.
 *
 * It lives here and not in `benchmarks/`, whose scenarios also run on Kotlin/Native: the example
 * apps are built for the JVM and Android only.
 */
fun main(args: Array<String>) {
    val out = File(args.firstOrNull() ?: "build/results/logs-bench.md")
    val count = args.getOrNull(1)?.toIntOrNull() ?: 1_000_000
    val source = args.getOrNull(2) ?: "file"
    val rows = ArrayList<Row>()
    // The model's coroutines run a turn at a time, as on a UI thread's queue, so that a frame
    // can be drawn and timed between two slices of a filter's pass.
    Kpui.uiDispatcher = Turns

    // The log is a file read where it lies, as a file opened in the viewer is: pieces of 256 KB
    // read away from the UI thread and taken apart on it. `memory` hands the same text over as
    // logcat does, kept as bytes in memory.
    var text: String? = SampleLogs.text(count)
    val megabytes = text!!.length / (1024 * 1024)
    val model = LogModel("service.log")
    val pieces = ArrayList<Long>()
    val loadStarted = System.nanoTime()
    if (source == "memory") {
        var at = 0
        while (at < text!!.length) {
            val end = minOf(text.length, at + PIECE)
            val started = System.nanoTime()
            model.append(text.substring(at, end))
            pieces.add(System.nanoTime() - started)
            at = end
        }
        model.flush()
    } else {
        val file = File.createTempFile("kpui-logs-bench", ".log")
        file.deleteOnExit()
        file.writeText(text)
        model.openFile(file.name) { LogFile.Seekable(java.nio.channels.FileChannel.open(file.toPath())) }
        while (model.reading) {
            val started = System.nanoTime()
            if (Turns.runOne()) pieces.add(System.nanoTime() - started) else Thread.onSpinWait()
        }
    }
    val loadMillis = (System.nanoTime() - loadStarted) / 1e6
    rows.add(Row("load: a piece of 256 KB taken in", pieces))
    val lines = model.total

    // The heap with the text made up for the log still held, as measured before the lines were
    // read from where they lie, and without it: what the viewer itself keeps.
    val heap = usedHeap()
    text = null
    val heapOwn = usedHeap()

    val window = HeadlessWindow(1200, 780) { LogsView(model, logsThemes(ThemeMode.Light)) }
    val first = System.nanoTime()
    window.renderFrame()
    rows.add(Row("first frame", listOf(System.nanoTime() - first)))
    settle(window)

    // Scrolling needs a list that does not hold on to its end.
    model.follow = false
    settle(window)
    val list = window.boundsOf("log-lines")
    val x = list.x + list.width / 2
    val y = list.y + list.height / 2
    fun scrolling(amount: Float): () -> Unit {
        var direction = -1f
        return {
            if (!window.window.scroll(x, y, 0f, direction * amount)) {
                direction = -direction
                window.window.scroll(x, y, 0f, direction * amount)
            }
        }
    }
    rows.add(Row("scroll: a line per frame", measure(window, scrolling(24f))))
    rows.add(Row("jump: 20 000 lines per frame", measure(window, scrolling(24f * 20_000))))

    // A busy service: 500 new lines per frame, the newest kept in view.
    model.follow = true
    settle(window)
    val more = SampleLogs.text(500 * (WARMUP + FRAMES)).split('\n').filter { it.isNotEmpty() }.chunked(500)
    var batch = 0
    rows.add(Row("follow: 500 new lines per frame", measure(window) { model.addLines(more[batch++ % more.size]) }))

    // A line looked at: the details open below the list.
    model.follow = false
    settle(window)
    var row = 0
    rows.add(Row("select: another line per frame", measure(window) { model.select(model.shown.size - 2 - (row++ % 20)) }))
    model.selected = -1

    // The filter, a letter per frame and then until the whole log went through it; and a level.
    val word = "connection"
    var typed = 0
    val typing = ArrayList<Long>()
    val untilDone = ArrayList<Long>()
    repeat(3) {
        for (n in 1..word.length) {
            val started = System.nanoTime()
            model.filter(word.substring(0, n))
            window.renderFrame()
            typing.add(System.nanoTime() - started)
            typed++
        }
        val started = System.nanoTime()
        finish(window, model, typing)
        untilDone.add(System.nanoTime() - started)
        model.filter("")
        finish(window, model, null)
    }
    rows.add(Row("filter: a letter typed, and every slice of its pass with the frame after it", typing))
    rows.add(Row("filter: from the last letter until the list is right (a frame drawn after every slice)", untilDone, budget = false))
    val levels = ArrayList<Long>()
    val levelDone = ArrayList<Long>()
    repeat(6) { i ->
        val started = System.nanoTime()
        model.showFrom(if (i % 2 == 0) LogLevel.Warn else LogLevel.Trace)
        window.renderFrame()
        levels.add(System.nanoTime() - started)
        finish(window, model, levels)
        levelDone.add(System.nanoTime() - started)
    }
    rows.add(Row("level: warnings on and off, and every slice with the frame after it", levels))
    rows.add(Row("level: from the press until the list is right", levelDone, budget = false))
    window.dispose()

    val table = buildString {
        append("Log viewer, $lines lines ($megabytes MB) ${if (source == "memory") "kept in memory" else "read from a file"}, 1200 x 780, Skia on the CPU, off-screen.\n")
        append("Taking the log in: ${"%.0f".format(loadMillis)} ms in all; the heap holds $heap MB afterwards, $heapOwn MB without the text made up for it.\n\n")
        append("| What | median | p95 | worst | 60 Hz (16.7 ms) | 120 Hz (8.3 ms) |\n| --- | ---: | ---: | ---: | --- | --- |\n")
        for (r in rows) {
            val sorted = r.nanos.sorted()
            val median = sorted[sorted.size / 2] / 1e6
            val p95 = sorted[((sorted.size - 1) * 0.95).toInt()] / 1e6
            val worst = sorted.last() / 1e6
            fun verdict(limit: Double) = if (!r.budget) "" else if (worst <= limit) "within" else if (p95 <= limit) "p95 within" else "over"
            append("| ${r.name} | ${ms(median)} | ${ms(p95)} | ${ms(worst)} | ${verdict(16.7)} | ${verdict(8.3)} |\n")
        }
    }
    print(table)
    out.parentFile?.mkdirs()
    out.writeText(table)
    exitProcess(0)
}

private fun usedHeap(): Long {
    repeat(2) { System.gc() }
    return (Runtime.getRuntime().totalMemory() - Runtime.getRuntime().freeMemory()) / (1024 * 1024)
}

private class Row(val name: String, val nanos: List<Long>, val budget: Boolean = true)

private const val PIECE = 256 * 1024
private const val WARMUP = 60
private const val FRAMES = 240

private fun ms(value: Double): String = if (value >= 100) "%.0f ms".format(value) else "%.2f ms".format(value)

private fun settle(window: HeadlessWindow) {
    var frames = 0
    while (window.frameRequested && frames++ < 600) window.renderFrame()
}

/** Runs [step] and draws the frame it caused: first unmeasured to warm up, then timed, input and frame together. */
private fun measure(window: HeadlessWindow, step: () -> Unit): List<Long> {
    repeat(WARMUP) {
        step()
        window.renderFrame()
    }
    return List(FRAMES) {
        val started = System.nanoTime()
        step()
        window.renderFrame()
        System.nanoTime() - started
    }
}

/** Runs a slice of the filter's pass and draws a frame, timing both into [frames], until the pass is through. */
private fun finish(window: HeadlessWindow, model: LogModel, frames: MutableList<Long>?) {
    var n = 0
    while ((model.filtering || window.frameRequested) && n++ < 100_000) {
        val started = System.nanoTime()
        Turns.runOne()
        window.renderFrame()
        frames?.add(System.nanoTime() - started)
    }
}

/** A UI thread's queue, worked off one entry at a time by the measurement. */
private object Turns : CoroutineDispatcher() {
    private val queue = ArrayDeque<Runnable>()

    override fun dispatch(context: CoroutineContext, block: Runnable) {
        synchronized(queue) { queue.addLast(block) }
    }

    /** Runs the next entry, and says whether there was one. */
    fun runOne(): Boolean {
        val next = synchronized(queue) { queue.removeFirstOrNull() } ?: return false
        next.run()
        return true
    }
}
