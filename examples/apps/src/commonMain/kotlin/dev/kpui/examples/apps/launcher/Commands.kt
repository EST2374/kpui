package dev.kpui.examples.apps.launcher

import dev.kpui.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.launch

/** What a command that runs tells of itself. */
sealed interface CommandEvent {
    /** The next piece of what it writes, in any size and cut anywhere, errors among it. */
    data class Output(val text: String) : CommandEvent

    /** It is over, with [code] as its exit code; nothing comes after this. */
    data class Ended(val code: Int) : CommandEvent
}

/**
 * What runs the commands of the search (roadmap H13a): the phone's shell on Android, the user's
 * on the desktop. A flow that cannot start its command fails; one that is cancelled ends it.
 */
fun interface CommandRunner {
    fun run(command: String): Flow<CommandEvent>
}

/**
 * A [command] and what came of it so far: its last [lines], the first of them number [first] of
 * all it wrote, and once it is no longer [running] its exit [code], or `null` if it was stopped
 * or never started ([failed]).
 */
data class CommandRun(
    val command: String,
    val lines: List<String> = emptyList(),
    val first: Int = 0,
    val running: Boolean = true,
    val code: Int? = null,
    val failed: Boolean = false,
)

/**
 * The search as a command line: what is typed after [PREFIX] runs with [runner], one command at a
 * time, and what it writes is kept in [current] until the search closes. The user can keep
 * commands to run again with a tap ([saved]), for which [onSave] is called.
 */
class LauncherCommands(private val runner: CommandRunner, saved: List<String>, private val onSave: () -> Unit) : Entity() {
    /** The commands that the user kept, in the order they were. */
    var saved by state(saved)
        private set

    /** The command that runs or ran last, `null` before the first. */
    var current by state<CommandRun?>(null)
        private set

    private var job: Job? = null

    /** Runs [command] in place of the one before. */
    fun start(command: String) {
        val text = command.trim()
        if (text.isEmpty()) return
        job?.cancel()
        val output = CommandOutput()
        current = CommandRun(text)
        job = launch {
            try {
                runner.run(text).collect { event ->
                    when (event) {
                        is CommandEvent.Output -> {
                            output.add(event.text)
                            current = current?.copy(lines = output.lines(), first = output.dropped)
                            // A command that writes without end waits for the screen, not the screen for it.
                            delay(PACE_MILLIS)
                        }
                        is CommandEvent.Ended -> current = current?.copy(running = false, code = event.code)
                    }
                }
                current = current?.copy(running = false)
            } catch (stopped: CancellationException) {
                throw stopped
            } catch (failure: Exception) {
                current = current?.copy(running = false, failed = true)
            }
        }
    }

    /** Ends the command that runs; what it wrote stays. */
    fun stop() {
        job?.cancel()
        job = null
        if (current?.running == true) current = current?.copy(running = false)
    }

    /** The search closed: nothing goes on running unseen, and the next search starts empty. */
    fun close() {
        stop()
        current = null
    }

    /** Keeps [command] for later, or forgets it if it is kept. */
    fun toggleSaved(command: String) {
        val text = command.trim()
        if (text.isEmpty()) return
        saved = if (text in saved) saved - text else (saved + text).takeLast(MAX_SAVED)
        onSave()
    }

    companion object {
        /** What a query starts with that is a command. */
        const val PREFIX = ">"

        /** How many commands the user can keep; the oldest goes for one more. */
        const val MAX_SAVED = 50

        private const val PACE_MILLIS = 16L

        /** The command in [query], empty after a lone [PREFIX], or `null` if it is a search. */
        fun of(query: String): String? = query.trim().takeIf { it.startsWith(PREFIX) }?.removePrefix(PREFIX)?.trim()
    }
}

/**
 * The last lines of what a program writes for a terminal, as plain text: colours and other escape
 * sequences are left out, and a line that is written over (a progress bar's) shows its last state.
 */
internal class CommandOutput {
    private val done = ArrayDeque<String>()
    private val line = StringBuilder()

    // The line starts over with the next character: a carriage return may also be half of a line's end.
    private var returned = false

    private enum class Escape { None, Started, Sequence, Title }

    // A sequence can be cut anywhere between two pieces.
    private var escape = Escape.None

    /** How many lines were written before the first of [lines]. */
    var dropped = 0
        private set

    fun add(text: String) {
        for (char in text) {
            when (escape) {
                Escape.Started -> escape = when (char) {
                    '[' -> Escape.Sequence
                    ']' -> Escape.Title
                    else -> Escape.None
                }
                // Parameters, then one letter that says what it was.
                Escape.Sequence -> if (char in '@'..'~') escape = Escape.None
                Escape.Title -> if (char == BELL) escape = Escape.None else if (char == ESCAPE) escape = Escape.Started
                Escape.None -> plain(char)
            }
        }
    }

    private fun plain(char: Char) {
        when {
            char == ESCAPE -> escape = Escape.Started
            char == '\n' -> endLine()
            char == '\r' -> returned = true
            char == '\b' -> if (line.isNotEmpty()) line.setLength(line.length - 1)
            char == '\t' -> repeat(TAB - line.length % TAB) { put(' ') }
            char < ' ' -> {}
            else -> put(char)
        }
    }

    private fun put(char: Char) {
        if (returned) {
            returned = false
            line.setLength(0)
        }
        // A file without line ends must not become one line that takes the screen seconds to lay out.
        if (line.length >= MAX_LINE) endLine()
        line.append(char)
    }

    private fun endLine() {
        returned = false
        done.addLast(line.toString())
        line.setLength(0)
        if (done.size > MAX_LINES) {
            done.removeFirst()
            dropped++
        }
    }

    /** What is kept, the line being written last. */
    fun lines(): List<String> = if (line.isEmpty()) done.toList() else done + line.toString()

    companion object {
        /** How many lines are kept: a long output's end is what tells how it went. */
        const val MAX_LINES = 1000

        /** Where a line is broken in two. */
        const val MAX_LINE = 500

        private const val TAB = 8
        private const val ESCAPE = '\u001b'
        private const val BELL = '\u0007'
    }
}
