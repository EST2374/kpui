package dev.kpui.editor.model.debug

/**
 * What the editor's debugger asks of a program: to stop at lines, to go on by steps, and to say
 * what its calls and variables are. Each way to reach one is a class of its own: [JvmDebugger],
 * [AdapterDebugger] and [NodeDebugger].
 *
 * Everything here runs on the one thread that [run] was called on; [onChange] says that
 * [state], [frames] or [bound] are others now.
 */
abstract class Debugger {
    /** What the program does. */
    var state: DebugState = DebugState.Connecting
        protected set

    /** The calls of the thread that is looked at, the innermost first, while the program is held. */
    var frames: List<DebugFrame> = emptyList()
        protected set

    /** The threads while the program is held, the one that stopped it first. */
    var threads: List<DebugThread> = emptyList()
        protected set

    /** Whose [frames] these are; [look] goes to another one. */
    var thread: DebugThread? = null
        protected set

    /** What there is to say about the stop: the exception that was thrown there, or why a condition could not be checked. */
    var note: String? = null
        protected set

    /** For lines (from 0) of a file with a breakpoint what has to be true there for the program to stop. */
    var conditions: Map<DebugFile, Map<Int, String>> = emptyMap()

    /** The lines (from 0) of each file at which the program really stops: their code has been loaded. */
    abstract val bound: Map<DebugFile, Set<Int>>

    /** Called when something here changed. */
    var onChange: () -> Unit = {}

    /**
     * Connects to the program, with [lines] to stop at by file, lets it go and returns when it has
     * ended; false when who answers is no such program.
     */
    abstract suspend fun run(lines: Map<DebugFile, Set<Int>>): Boolean

    /** Lets the program run on without a debugger. */
    abstract fun leave()

    /** Stops at [lines] (from 0) of each file, and at no others, from now on. */
    abstract suspend fun stopAt(lines: Map<DebugFile, Set<Int>>)

    /** Stops where an exception is thrown that nothing catches, or at each one ([all]). */
    abstract suspend fun stopAtExceptions(all: Boolean)

    /** Lets the program go on. */
    abstract suspend fun resume()

    /** Goes on by one line. */
    abstract suspend fun step(how: DebugStep)

    /** Holds the program where it is. */
    abstract suspend fun pause()

    /** Shows the calls of the thread [other]. */
    abstract suspend fun look(other: DebugThread)

    /** The variables of [frame], one of [frames]; empty when the program has gone on. */
    abstract suspend fun variables(frame: DebugFrame): List<DebugValue>

    /**
     * What [text] is where [frame] is; `name = value` changes a variable. Throws an
     * [ExpressionProblem] that says why it has no value.
     */
    abstract suspend fun evaluate(text: String, frame: DebugFrame): DebugValue

    /** Whether [text] changes something by its form, so that it must not be asked again at each stop. */
    open fun isChange(text: String): Boolean = ASSIGNMENT.containsMatchIn(text)

    /** What is in [value]: the fields of an object, the elements of a list. */
    abstract suspend fun inside(value: DebugValue): List<DebugValue>

    internal companion object {
        /** A value longer than this is cut. */
        const val LONGEST_TEXT = 300

        /** So many elements of a list come at once. */
        const val PAGE = 100

        /** More calls than these are not read. */
        const val MOST_FRAMES = 200

        // `a = 1`, `a.b[0] += 1`, `i++`; not `a == 1`, `a <= 1` or `f(a=1)`.
        private val ASSIGNMENT = Regex("""^[^=<>!("']*(?:<<|>>)?=(?![=~>])|\+\+|--""")

        fun shortened(text: String): String = if (text.length <= LONGEST_TEXT) text else text.substring(0, LONGEST_TEXT) + "…"
    }
}
