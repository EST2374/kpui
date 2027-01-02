package dev.kpui.examples.platform

/**
 * The other programs of a computer, such as `systemctl` and `notify-send`, and the variables this one
 * was started with. Its calls wait for the program they start, so none belongs on the UI thread.
 */
interface Programs {
    /** The environment's variable [name]; `null` when it is not set or empty. */
    fun variable(name: String): String?

    /**
     * Starts [command], a program by its name or path with its arguments, which no shell reads, and
     * gives what it printed once it has ended: `null` when it failed, is not there, or took longer
     * than ten seconds, after which it is ended. Its complaints are thrown away.
     */
    fun run(command: List<String>): String?
}

/** [Programs.run] for a command written out. */
fun Programs.run(vararg command: String): String? = run(command.asList())

/** Whether there is a program called [tool] to be started. */
fun Programs.has(tool: String): Boolean = run("sh", "-c", "command -v \"\$1\"", "sh", tool) != null

/** Starts [command] with [variables] added to its environment and does not wait for it; it may outlive this program. */
fun Programs.start(command: List<String>, variables: Map<String, String> = emptyMap()) {
    // A shell starts it and ends, so that nobody here has to wait for its end.
    run(listOf("sh", "-c", "\"\$@\" </dev/null >/dev/null 2>&1 &", "sh", "env") + variables.map { "${it.key}=${it.value}" } + command)
}

/**
 * A small file that several programs take turns with. Whoever opens it holds it until [close]; the
 * others wait for that as they open it. It is made where there is none. Within one program the turns are
 * for the program to see to.
 */
interface HeldFile {
    /** All the text in it. */
    fun read(): String

    /** Makes [text] all there is in it. */
    fun write(text: String)

    /** Lets the next one have it. */
    fun close()
}
