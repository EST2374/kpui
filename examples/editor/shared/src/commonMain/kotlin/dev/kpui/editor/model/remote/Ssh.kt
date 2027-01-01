package dev.kpui.editor.model.remote

import dev.kpui.editor.model.Shell
import dev.kpui.editor.model.Shells
import dev.kpui.editor.model.lsp.ServerCommand

/**
 * Where a project over SSH is: the [destination] as `ssh` takes it (`user@host`, or a name
 * from the user's `~/.ssh/config`), another [port] than the usual one, and the [path] of the
 * folder there, `null` for the folder the user arrives in. A path that does not start with
 * `/` is counted from that folder.
 */
class SshAddress(val destination: String, val port: Int? = null, val path: String? = null) {
    /** The machine's name, without the user's. */
    val host: String get() = destination.substringAfterLast('@')

    /** The whole of it as one word that [parse] reads again, with [path] in the place of its own. */
    fun url(path: String? = this.path): String {
        val machine = if (':' in host) destination.substringBeforeLast('@', "").let { if (it.isEmpty()) "[$host]" else "$it@[$host]" } else destination
        val place = when {
            path == null -> ""
            path.startsWith('/') -> path
            else -> "/~/$path"
        }
        return SCHEME + machine + (port?.let { ":$it" } ?: "") + place
    }

    override fun toString(): String = url()

    /**
     * The command that reaches the machine: `ssh`, how it connects, and then either the
     * [subsystem] of the server to speak to or a [remote] command line for the shell there (see
     * [ShellWords.forAnyShell]), at a [terminal] where it shows something to a person.
     *
     * It never asks at a keyboard nobody sits at ([askable] says that the desktop has a window
     * for passwords, `SSH_ASKPASS`), gives up after a quarter of a minute, notices a
     * connection that went away, and shares one connection between all that the editor starts
     * where [shared], the path of a socket, is given: signing in takes its time only once.
     */
    fun command(remote: String? = null, subsystem: String? = null, terminal: Boolean = false, shared: String? = null, askable: Boolean = false): List<String> = buildList {
        add("ssh")
        if (!askable && !terminal) addAll(listOf("-o", "BatchMode=yes"))
        addAll(listOf("-o", "ConnectTimeout=15", "-o", "ServerAliveInterval=15", "-o", "ServerAliveCountMax=3"))
        if (shared != null) addAll(listOf("-o", "ControlMaster=auto", "-o", "ControlPath=$shared", "-o", "ControlPersist=60"))
        port?.let { addAll(listOf("-p", it.toString())) }
        if (terminal) add("-t")
        if (subsystem != null) add("-s")
        // Nothing after this is an option, whatever the destination looks like.
        add("--")
        add(destination)
        (subsystem ?: remote)?.let { add(it) }
    }

    companion object {
        /** What an address in one word starts with. */
        const val SCHEME: String = "ssh://"

        /**
         * Reads `ssh://user@host:port/path` (`/~/path` for one in the user's folder),
         * `user@host:path` as `scp` has it, or a machine alone; `null` for what is none of them
         * or could be taken for an option of `ssh`.
         */
        fun parse(text: String): SshAddress? {
            val word = text.trim()
            val machine: String
            var port: Int? = null
            var path: String?
            if (word.startsWith(SCHEME)) {
                val rest = word.removePrefix(SCHEME)
                val slash = rest.indexOf('/')
                var first = if (slash < 0) rest else rest.substring(0, slash)
                path = if (slash < 0) null else rest.substring(slash)
                val colon = first.lastIndexOf(':')
                if (colon > first.lastIndexOf(']') && colon > first.lastIndexOf('@')) {
                    port = first.substring(colon + 1).toIntOrNull()?.takeIf { it in 1..65535 } ?: return null
                    first = first.substring(0, colon)
                }
                machine = first
                if (path != null && (path == "/~" || path.startsWith("/~/"))) path = path.removePrefix("/~").removePrefix("/")
            } else {
                // The first colon outside of an address in brackets parts the machine from the path.
                val bracket = word.indexOf(']')
                val colon = word.indexOf(':', startIndex = if (bracket >= 0) bracket else 0)
                machine = if (colon < 0) word else word.substring(0, colon)
                path = if (colon < 0) null else word.substring(colon + 1)
                if (path != null && (path == "~" || path.startsWith("~/"))) path = path.removePrefix("~").removePrefix("/")
            }
            val user = machine.substringBeforeLast('@', "")
            val host = machine.substringAfterLast('@').removeSurrounding("[", "]")
            val destination = if (user.isEmpty()) host else "$user@$host"
            if (host.isEmpty() || destination.startsWith('-') || destination.any { it.isWhitespace() || it < ' ' || it == '/' }) return null
            if ('@' in machine && user.isEmpty()) return null
            if (path != null && path.any { it < ' ' }) return null
            return SshAddress(destination, port, path?.ifEmpty { null })
        }
    }
}

/** Words for shells: of this machine, and of the one a command is sent to. */
object ShellWords {
    /** [word] so that `sh` reads it as one word and changes nothing in it. */
    fun quoted(word: String): String =
        if (word.isNotEmpty() && word.all { it.isLetterOrDigit() && it < '\u0080' || it in "_@%+=:,./-" }) word else "'" + word.replace("'", "'\\''") + "'"

    /** [words] as one line for `sh`. */
    fun line(words: List<String>): String = words.joinToString(" ") { quoted(it) }

    /**
     * [script], written for `sh`, as a command line for whichever shell the user has on the
     * other machine: `ssh` hands a command to that one, and fish, for one, quotes differently.
     * The script travels as one word in which nothing needs quoting, and `sh` there takes it
     * out again.
     */
    fun forAnyShell(script: String): String {
        val word = StringBuilder()
        for (char in script) {
            when (char) {
                '\\' -> word.append("\\0134")
                '\'' -> word.append("\\0047")
                '\n' -> word.append("\\n")
                '!' -> word.append("\\0041")
                else -> word.append(char)
            }
        }
        return "exec sh -c 'eval \"\$(printf %b \"\$0\")\"' '$word'"
    }

    /**
     * Why `ssh` could not reach [address], from what it wrote ([complaints]), in words that say
     * what to do; `null` where it wrote nothing.
     */
    fun reason(complaints: String, address: SshAddress): String? {
        val lines = complaints.lines().map { it.trim() }.filter { it.isNotEmpty() && !it.startsWith("Warning: Permanently added") && !it.startsWith("** ") }
        if (lines.isEmpty()) return null
        val all = lines.joinToString("\n")
        val name = address.destination
        return when {
            "Host key verification failed" in all && "REMOTE HOST IDENTIFICATION HAS CHANGED" in all ->
                "${address.host} shows another key than the one this machine remembers. ssh says more about it in a terminal: ssh $name"
            "Host key verification failed" in all ->
                "This machine has not met ${address.host} before. Connect once in a terminal (ssh $name) and answer its question; the editor asks nothing."
            "Permission denied" in all || "Too many authentication failures" in all ->
                "${address.host} did not let $name in. The editor signs in with a key and types no password: ssh-copy-id $name puts yours there."
            "Could not resolve hostname" in all -> "There is no machine called ${address.host}"
            else -> lines.last().removePrefix("ssh: ").replaceFirstChar { it.uppercase() }
        }
    }
}

/**
 * What a machine has that the editor can use: the user's folder ([home]) and shell there
 * ([shell]), the search path of a shell the user signs in to ([path]), and the [programs] that
 * were found among those asked for, by name. [real] has where a program's file is in the end,
 * behind every link, and [there] the other files that were asked about and are there.
 */
class SshMachine(
    val home: String, val shell: String, val path: String?, val programs: Map<String, String>,
    private val real: Map<String, String> = emptyMap(), private val there: Set<String> = emptySet(),
) {
    /** The command that starts [server] there, its program with its whole path; `null` where neither it nor one of its others is installed. */
    fun installed(server: ServerCommand): List<String>? = server.installed(find = { programs[it] }, exists = { it in there }, resolve = { real[it] ?: it })

    /** [script] with the search path that the user has after signing in: `ssh` runs a command with less. */
    fun withPath(script: String): String = if (path == null) script else "PATH=${ShellWords.quoted(path)}; export PATH; $script"

    companion object {
        /**
         * A script for `sh` that looks for the programs called [names] on the search path and in
         * the folders where tools are often installed beside it ([ServerCommand.usualFolders]),
         * and prints what [parse] reads.
         */
        fun script(names: List<String>): String = buildString {
            append("login=\$(\"\${SHELL:-/bin/sh}\" -lc 'echo \"\$PATH\"' 2>/dev/null </dev/null | tail -n 1)\n")
            append("case \$login in /*:*|/*) PATH=\$login:\$PATH; printf 'path\\t%s\\n' \"\$PATH\";; esac\n")
            append("printf 'home\\t%s\\n' \"\$HOME\"\n")
            append("printf 'shell\\t%s\\n' \"\${SHELL:-/bin/sh}\"\n")
            append("for name in ${names.distinct().joinToString(" ") { ShellWords.quoted(it) }}; do\n")
            append("  found=\$(command -v \"\$name\" 2>/dev/null) || found=\n")
            // A function or an alias of that name is no program.
            append("  case \$found in /*) ;; *) found=;; esac\n")
            append("  if [ -z \"\$found\" ]; then for folder in ${ServerCommand.usualFolders.joinToString(" ") { ShellWords.quoted(it) }}; do\n")
            append("    if [ -f \"\$HOME/\$folder/\$name\" ] && [ -x \"\$HOME/\$folder/\$name\" ]; then found=\$HOME/\$folder/\$name; break; fi\n")
            append("  done; fi\n")
            append("  [ -n \"\$found\" ] || continue\n")
            append("  printf 'found\\t%s\\t%s\\n' \"\$name\" \"\$found\"\n")
            append("  real=\$(readlink -f \"\$found\" 2>/dev/null) || real=\$found\n")
            append("  printf 'real\\t%s\\t%s\\n' \"\$found\" \"\$real\"\n")
            // What tells an older TypeScript from the one that speaks the protocol itself (ServerCommand.installed).
            append("  if [ \"\$name\" = tsc ] && [ -e \"\${real%/*}/../lib/tsserver.js\" ]; then printf 'there\\t%s\\n' \"\${real%/*}/../lib/tsserver.js\"; fi\n")
            append("done\n")
        }

        /** What a run of [script] printed, as a machine; `null` where that was something else. */
        fun parse(printed: String): SshMachine? {
            var home: String? = null
            var shell = "/bin/sh"
            var path: String? = null
            val programs = HashMap<String, String>()
            val real = HashMap<String, String>()
            val there = HashSet<String>()
            for (line in printed.lines()) {
                val parts = line.split('\t')
                when (parts[0]) {
                    "home" -> home = parts.getOrNull(1)
                    "shell" -> parts.getOrNull(1)?.let { shell = it }
                    "path" -> path = parts.getOrNull(1)
                    "found" -> if (parts.size == 3) programs[parts[1]] = parts[2]
                    "real" -> if (parts.size == 3) real[parts[1]] = parts[2]
                    "there" -> parts.getOrNull(1)?.let { there += it }
                }
            }
            return SshMachine(home ?: return null, shell, path, programs, real, there)
        }
    }
}

/**
 * The terminal of a project over SSH: the user's shell on the other machine, at a terminal
 * that [local] starts here with `ssh` in it. [home] is a folder of this machine to start
 * that in, and [command] gives the words of `ssh` for a script (see [SshAddress.command]).
 */
class SshShells(
    private val local: Shells, private val home: String, shell: String, private val command: (remote: String) -> List<String>,
) : Shells {
    override val name: String = shell.substringAfterLast('/')

    override suspend fun start(folder: String, columns: Int, rows: Int, command: String?): Shell {
        val there = "cd -- ${ShellWords.quoted(folder)} && export COLORTERM=truecolor TERM_PROGRAM=kpui-editor && " +
            // As on this machine: the user's own shell, signed in, so that their tools are found.
            if (command == null) "exec \"\${SHELL:-/bin/sh}\" -l"
            else "KPUI_EDITOR_RUN=${ShellWords.quoted(command)} exec \"\${SHELL:-/bin/sh}\" -l -c 'exec /bin/sh -c \"\$KPUI_EDITOR_RUN\"'"
        return local.start(home, columns, rows, "exec " + ShellWords.line(this.command(ShellWords.forAnyShell(there))))
    }
}
