package dev.kpui.editor.model.debug

import dev.kpui.editor.model.PathText
import dev.kpui.editor.model.lsp.ContentLengthFraming
import dev.kpui.editor.model.lsp.Json
import dev.kpui.editor.model.lsp.LspTransport
import dev.kpui.editor.model.lsp.asBoolean
import dev.kpui.editor.model.lsp.asInt
import dev.kpui.editor.model.lsp.asList
import dev.kpui.editor.model.lsp.asString
import dev.kpui.editor.model.lsp.get
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull

/** What the debug adapters differ in: the protocol leaves these to each. */
class DebugAdapter internal constructor(
    /** What the program is attached to with. */
    internal val attach: Map<String, Any?>,
    /** The endings of the files that it stops in. */
    private val endings: Set<String>,
    /** Its names for exceptions that nothing catches, and for all of them. */
    internal val uncaught: List<String>,
    internal val raised: List<String>,
    /** Whether the program is held before its first line, and has to be let go there. */
    internal val stopsAtStart: Boolean,
    /** What an assignment is evaluated as; an expression is always a `watch`. */
    internal val changes: String,
) {
    internal fun takes(name: String): Boolean = name.substringAfterLast('.', "").lowercase() in endings

    companion object {
        /** debugpy, which the program itself listens with. */
        val Python = DebugAdapter(mapOf("justMyCode" to true), setOf("py"), listOf("uncaught"), listOf("raised", "uncaught"), false, "repl")

        /** gdb (from version 14 on), for a program that `gdbserver` started and holds at [port]. */
        fun native(port: Int) = DebugAdapter(
            mapOf("target" to "127.0.0.1:$port"), setOf("c", "cc", "cpp", "cxx", "h", "hh", "hpp", "hxx", "inl", "ipp"), emptyList(), listOf("throw"), true, "watch",
        )
    }
}

/**
 * Debugs a program through a debug adapter, by the protocol that Visual Studio Code brought up
 * for it (DAP): Python through debugpy, C and C++ through gdb. [isOwn] says whether a path is
 * the project's own code.
 */
class AdapterDebugger(private val transport: LspTransport, private val adapter: DebugAdapter, private val isOwn: (path: String) -> Boolean) : Debugger() {
    private class Problem(message: String) : Exception(message)

    // A line that was asked for, by the number that the adapter gave it.
    private class Placed(val file: DebugFile, val line: Int, var isBound: Boolean)

    // How to ask for what is in a value: a list, of [count] elements, comes in pieces.
    private class Handle(val reference: Int, val count: Int)

    private val outgoing = Channel<String>(Channel.UNLIMITED)
    private val waiting = HashMap<Int, CompletableDeferred<Any?>>()
    private var sent = 0
    private var isGone = false
    private var isLeft = false
    private val isReady = CompletableDeferred<Unit>()
    private val isSet = CompletableDeferred<Unit>()

    private val placing = Mutex()
    private val asked = HashMap<DebugFile, Map<Int, String>>()
    private val placed = HashMap<DebugFile, List<Placed>>()
    private val byNumber = HashMap<Int, Placed>()
    private val early = HashMap<Int, Boolean>()

    private var allExceptions = false
    private var tellsExceptions = false
    private var hasBegun = false
    private var pauses = 0
    private var frameIds: List<Int> = emptyList()
    private var lastThread: Long? = null

    override val bound: Map<DebugFile, Set<Int>>
        get() = placed.mapValues { (_, all) -> all.filter { it.isBound }.map { it.line }.toSet() }

    override suspend fun run(lines: Map<DebugFile, Set<Int>>): Boolean = coroutineScope {
        val writer = launch {
            try {
                for (message in outgoing) transport.send(message)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                // It went away, which the reader sees as well.
                transport.close()
            }
        }
        val reader = launch {
            try {
                while (true) {
                    val text = transport.receive() ?: break
                    val message = try {
                        Json.parse(text)
                    } catch (bad: IllegalArgumentException) {
                        continue
                    }
                    if (!heard(message, this@coroutineScope)) break
                }
            } finally {
                gone()
            }
        }
        try {
            val can = withTimeoutOrNull(PATIENCE) {
                request(
                    "initialize",
                    mapOf(
                        "clientID" to "kpui", "clientName" to "kpui Editor", "adapterID" to "kpui", "pathFormat" to "path",
                        "linesStartAt1" to true, "columnsStartAt1" to true, "supportsVariableType" to true, "supportsVariablePaging" to true,
                    ),
                )
            } ?: throw Problem("No answer")
            tellsExceptions = can["supportsExceptionInfoRequest"].asBoolean() == true
            // Its answer comes only once it was told that all is set.
            val attached = ask("attach", adapter.attach)
            attached.invokeOnCompletion { failure -> if (failure != null) isReady.completeExceptionally(failure) }
            isReady.await()
            stopAt(lines)
            askForExceptions()
            request("configurationDone")
            isSet.complete(Unit)
            attached.await()
            if (state == DebugState.Connecting) {
                state = DebugState.Running
                onChange()
            }
            reader.join()
            true
        } catch (problem: Problem) {
            // It did not get to the program, or that ended meanwhile.
            state != DebugState.Connecting
        } finally {
            leave()
            reader.cancel()
            writer.cancel()
            pauses++
            frames = emptyList()
            threads = emptyList()
            state = DebugState.Ended
            onChange()
        }
    }

    override fun leave() {
        if (isLeft) return
        isLeft = true
        // Also after the program's end: an adapter stays, and keeps the port, until the connection is closed.
        val last = message("disconnect", mapOf("terminateDebuggee" to false))
        gone()
        if (transport is FramedLink) transport.close(last) else transport.close()
    }

    private fun gone() {
        if (isGone) return
        isGone = true
        outgoing.close()
        val all = waiting.values.toList()
        waiting.clear()
        for (each in all) each.completeExceptionally(Problem("The debugger is gone"))
        for (each in listOf(isReady, isSet)) each.completeExceptionally(Problem("The debugger is gone"))
    }

    // -----------------------------------------------------------------------------------------
    // Messages
    // -----------------------------------------------------------------------------------------

    private fun message(command: String, arguments: Any?): String {
        val out = linkedMapOf<String, Any?>("seq" to ++sent, "type" to "request", "command" to command)
        if (arguments != null) out["arguments"] = arguments
        return Json.write(out)
    }

    private fun ask(command: String, arguments: Any? = null): Deferred<Any?> {
        val answer = CompletableDeferred<Any?>()
        if (isGone) return answer.also { it.completeExceptionally(Problem("The debugger is gone")) }
        val text = message(command, arguments)
        waiting[sent] = answer
        outgoing.trySend(text)
        return answer
    }

    private suspend fun request(command: String, arguments: Any? = null): Any? = ask(command, arguments).await()

    // Whether there is more to come.
    private fun heard(message: Any?, scope: CoroutineScope): Boolean {
        val body = message["body"]
        when (message["type"].asString()) {
            "response" -> {
                val answer = waiting.remove(message["request_seq"].asInt() ?: return true) ?: return true
                if (message["success"].asBoolean() == false) {
                    answer.completeExceptionally(Problem(body["error"]["format"].asString() ?: message["message"].asString() ?: "The debugger refused"))
                } else {
                    // Without a body it still is an answer.
                    answer.complete(body ?: emptyMap<String, Any?>())
                }
            }
            "event" -> when (message["event"].asString()) {
                "initialized" -> isReady.complete(Unit)
                "stopped" -> scope.launch { orNull { hold(body) } }
                "continued" -> if (state == DebugState.Paused) goOn()
                "breakpoint" -> {
                    val number = body["breakpoint"]["id"].asInt() ?: return true
                    val isBound = body["breakpoint"]["verified"].asBoolean() == true && body["reason"].asString() != "removed"
                    val at = byNumber[number]
                    // The answer that says which line it is may only be on its way to who asked.
                    if (at == null) early[number] = isBound else if (at.isBound != isBound) {
                        at.isBound = isBound
                        onChange()
                    }
                }
                "terminated" -> return false
            }
            // It wants a terminal or the like, which was not offered.
            "request" -> outgoing.trySend(
                Json.write(mapOf("seq" to ++sent, "type" to "response", "request_seq" to message["seq"], "success" to false, "command" to message["command"], "message" to "Not supported")),
            )
        }
        return true
    }

    private suspend fun <T> orNull(work: suspend () -> T): T? = try {
        work()
    } catch (problem: Problem) {
        null
    }

    // -----------------------------------------------------------------------------------------
    // Where to stop
    // -----------------------------------------------------------------------------------------

    override suspend fun stopAt(lines: Map<DebugFile, Set<Int>>): Unit = placing.withLock {
        for (file in asked.keys + lines.keys) {
            if (file.path == null || !adapter.takes(file.name)) continue
            val want = lines[file].orEmpty().sorted().associateWith { conditions[file]?.get(it).orEmpty() }
            if (want == asked[file].orEmpty()) continue
            asked[file] = want
            // All of a file at once, in place of those before.
            val answer = orNull {
                request(
                    "setBreakpoints",
                    mapOf(
                        "source" to mapOf("name" to file.name, "path" to file.path),
                        "breakpoints" to want.map { (line, condition) -> if (condition.isEmpty()) mapOf("line" to line + 1) else mapOf("line" to line + 1, "condition" to condition) },
                    ),
                )
            }?.get("breakpoints").asList().orEmpty()
            for (each in byNumber.filterValues { it.file == file }.keys) byNumber.remove(each)
            placed[file] = want.keys.mapIndexed { i, line ->
                val said = answer.getOrNull(i)
                val number = said["id"].asInt()
                Placed(file, line, number?.let { early.remove(it) } ?: (said["verified"].asBoolean() == true)).also { if (number != null) byNumber[number] = it }
            }
        }
        onChange()
    }

    override suspend fun stopAtExceptions(all: Boolean) {
        if (allExceptions == all) return
        allExceptions = all
        if (state == DebugState.Running || state == DebugState.Paused) orNull { askForExceptions() }
    }

    private suspend fun askForExceptions() {
        request("setExceptionBreakpoints", mapOf("filters" to if (allExceptions) adapter.raised else adapter.uncaught))
    }

    // -----------------------------------------------------------------------------------------
    // Stops and steps
    // -----------------------------------------------------------------------------------------

    private suspend fun hold(body: Any?) {
        val pause = ++pauses
        val stopped = body["threadId"].asInt()?.toLong() ?: lastThread
        val reason = body["reason"].asString()
        if (adapter.stopsAtStart && !hasBegun) {
            hasBegun = true
            // Held before its first line, by who started it and not by one of the lines.
            if (body["hitBreakpointIds"].asList().isNullOrEmpty()) {
                // gdb gets there while it is still told where to stop.
                isSet.await()
                request("continue", mapOf("threadId" to (stopped ?: 1)))
                return
            }
        }
        val all = request("threads")["threads"].asList().orEmpty().map { DebugThread((it["id"].asInt() ?: 0).toLong(), it["name"].asString() ?: "?") }
        val first = all.firstOrNull { it.id == stopped } ?: all.firstOrNull() ?: DebugThread(stopped ?: 0, "Main")
        val calls = framesOf(first.id)
        val said = when (reason) {
            "exception" -> whatWasThrown(first.id, body)
            "signal" -> whichSignal(calls.firstOrNull()?.first)
            else -> null
        }
        if (pause != pauses) return
        lastThread = first.id
        threads = listOf(first) + all.filter { it.id != first.id }
        thread = first
        note = said
        show(calls)
        state = DebugState.Paused
        onChange()
    }

    private suspend fun whatWasThrown(thread: Long, body: Any?): String {
        val info = if (tellsExceptions) orNull { request("exceptionInfo", mapOf("threadId" to thread)) } else null
        val name = info["exceptionId"].asString()?.substringAfterLast('/')
        val text = (info["description"] ?: body["text"] ?: body["description"]).asString()?.trim()?.lineSequence()?.firstOrNull()
        return shortened(listOfNotNull(name, text?.takeIf { it != name }).joinToString(": ").ifEmpty { "Stopped by an exception" })
    }

    // gdb says only that there was one; which it is can be asked for like a variable.
    private suspend fun whichSignal(frame: Int?): String {
        val number = orNull { request("evaluate", mapOf("expression" to "\$_siginfo.si_signo", "frameId" to frame, "context" to "watch")) }["result"].asString()?.toIntOrNull()
        return SIGNALS[number] ?: if (number == null) "Stopped by a signal" else "Stopped by signal $number"
    }

    private suspend fun framesOf(thread: Long): List<Pair<Int, DebugFrame>> =
        request("stackTrace", mapOf("threadId" to thread, "startFrame" to 0, "levels" to MOST_FRAMES))["stackFrames"].asList().orEmpty().mapIndexed { i, call ->
            val path = call["source"]["path"].asString()?.let { PathText.normalize(it) }
            val line = (call["line"].asInt() ?: 0) - 1
            val name = call["name"].asString() ?: "?"
            val file = path?.takeIf { line >= 0 }?.let { DebugFile(PathText.name(it), "", it) }
            (call["id"].asInt() ?: 0) to DebugFrame(i, name, "", file, line, path != null && line >= 0 && isOwn(path))
        }

    private fun show(calls: List<Pair<Int, DebugFrame>>) {
        frameIds = calls.map { it.first }
        frames = calls.map { it.second }
    }

    private fun goOn() {
        pauses++
        frames = emptyList()
        note = null
        state = DebugState.Running
        onChange()
    }

    override suspend fun resume() = go("continue")

    override suspend fun step(how: DebugStep) = go(
        when (how) {
            DebugStep.Over -> "next"
            DebugStep.Into -> "stepIn"
            DebugStep.Out -> "stepOut"
        },
    )

    private suspend fun go(command: String) {
        val now = thread ?: return
        if (state != DebugState.Paused) return
        goOn()
        orNull { request(command, mapOf("threadId" to now.id)) }
    }

    override suspend fun pause() {
        if (state != DebugState.Running) return
        orNull {
            val any = lastThread ?: request("threads")["threads"].asList()?.firstOrNull()["id"].asInt()?.toLong() ?: 1L
            request("pause", mapOf("threadId" to any))
        }
    }

    override suspend fun look(other: DebugThread) {
        val pause = pauses
        val calls = orNull { framesOf(other.id) }.orEmpty()
        if (pause != pauses || state != DebugState.Paused) return
        thread = other
        show(calls)
        onChange()
    }

    // -----------------------------------------------------------------------------------------
    // Variables
    // -----------------------------------------------------------------------------------------

    override suspend fun variables(frame: DebugFrame): List<DebugValue> = whileHeld { pause ->
        val id = frameIds.getOrNull(frame.index) ?: return@whileHeld emptyList()
        val out = LinkedHashMap<String, DebugValue>()
        val scopes = request("scopes", mapOf("frameId" to id))["scopes"].asList().orEmpty()
        for (scope in scopes) {
            // What the whole program has is found by its name.
            if (scope["expensive"].asBoolean() == true || scope["presentationHint"].asString() == "registers" || scope["name"].asString() in LEFT_OUT) continue
            if (pause != pauses) return@whileHeld emptyList()
            // Of two that are called the same the inner one is meant, which gdb tells first.
            for (each in childrenOf(scope["variablesReference"].asInt() ?: continue, 0, 0)) if (each.name !in out) out[each.name] = each
        }
        out.values.toList()
    }.orEmpty()

    override suspend fun inside(value: DebugValue): List<DebugValue> = whileHeld {
        val handle = value.value as Handle
        childrenOf(handle.reference, value.from, handle.count)
    }.orEmpty()

    // The elements from [from] on of a list of [count], or all of what has names.
    private suspend fun childrenOf(reference: Int, from: Int, count: Int): List<DebugValue> {
        val arguments = LinkedHashMap<String, Any?>()
        arguments["variablesReference"] = reference
        if (count > PAGE) {
            arguments["filter"] = "indexed"
            arguments["start"] = from
            // gdb refuses to be asked for more than there are.
            arguments["count"] = minOf(PAGE, count - from)
        }
        val all = request("variables", arguments)["variables"].asList().orEmpty()
        val out = ArrayList<DebugValue>()
        for (each in all) {
            val name = each["name"].asString() ?: continue
            if (name in GROUPS) continue
            out += valueOf(name, each["value"].asString().orEmpty(), each)
        }
        if (count > from + PAGE) out += DebugValue("…", "${count - from - PAGE} more", "", true, Handle(reference, count), from + PAGE)
        return out
    }

    private fun valueOf(name: String, text: String, said: Any?): DebugValue {
        val reference = said["variablesReference"].asInt() ?: 0
        return DebugValue(name, shortened(text.replace("\n", "\\n").replace(OBJECT, "<$1>")), said["type"].asString().orEmpty(), reference > 0, Handle(reference, said["indexedVariables"].asInt() ?: 0))
    }

    override suspend fun evaluate(text: String, frame: DebugFrame): DebugValue {
        val wanted = text.trim()
        val id = frameIds.getOrNull(frame.index)?.takeIf { state == DebugState.Paused } ?: throw ExpressionProblem("The program went on")
        suspend fun ask(what: String, context: String): Any? = withTimeoutOrNull(PATIENCE) {
            request("evaluate", mapOf("expression" to what, "frameId" to id, "context" to context))
        } ?: throw ExpressionProblem("The program gave no answer")
        try {
            if (!isChange(wanted) || adapter.changes == "watch") return ask(wanted, "watch").let { valueOf(wanted, it["result"].asString().orEmpty(), it) }
            // A statement has no value of its own: what was changed is asked for.
            ask(wanted, adapter.changes)
            val target = TARGET.find(wanted)?.groupValues?.get(1)?.trim().orEmpty()
            return ask(target, "watch").let { valueOf(wanted, it["result"].asString().orEmpty(), it) }
        } catch (problem: Problem) {
            // Python's says where it happened first.
            throw ExpressionProblem(problem.message.orEmpty().trim().lines().last().trim())
        }
    }

    // `null` when it went on meanwhile.
    private suspend fun <T> whileHeld(ask: suspend (pause: Int) -> T): T? {
        if (state != DebugState.Paused) return null
        val pause = pauses
        return orNull { ask(pause) }.takeIf { pause == pauses }
    }

    private companion object {
        // How long the adapter may take for what is no matter of the program, and a function that was called.
        const val PATIENCE = 10_000L

        val LEFT_OUT = setOf("Globals", "Global", "Registers", "Static")

        // debugpy's rows for what every module and class has.
        val GROUPS = setOf("special variables", "function variables", "class variables")

        // What Python calls an object whose class says nothing about it: `<__main__.Item object at 0x7f…>`.
        val OBJECT = Regex("""<(?:[\w.]+\.)?(\w+) object at 0x[0-9a-f]+>""")

        // The ones that a mistake in the program raises, as the shell calls them.
        val SIGNALS = mapOf(
            4 to "Illegal instruction (SIGILL)", 5 to "Trap (SIGTRAP)", 6 to "Aborted (SIGABRT)", 7 to "Bus error (SIGBUS)",
            8 to "Arithmetic exception (SIGFPE)", 11 to "Segmentation fault (SIGSEGV)", 13 to "Broken pipe (SIGPIPE)", 31 to "Bad system call (SIGSYS)",
        )

        val TARGET = Regex("""^(.*?)(?:\*\*|//|<<|>>|[-+*/%&|^@:])?=(?!=)""")
    }
}

/** An adapter's messages, each with its length before it, over a connection to a port. */
internal class FramedLink(private val link: ByteLink) : LspTransport {
    private val decoder = ContentLengthFraming.Decoder()
    private val ready = ArrayDeque<String>()

    override suspend fun send(message: String) = link.send(ContentLengthFraming.frame(message))

    override suspend fun receive(): String? {
        while (ready.isEmpty()) {
            val bytes = link.receive() ?: return null
            try {
                ready += decoder.feed(bytes)
            } catch (other: IllegalArgumentException) {
                // Who listens there speaks something else.
                return null
            }
        }
        return ready.removeFirst()
    }

    override fun close() = link.close()

    /** Ends the connection once [last] is on its way. */
    fun close(last: String) = link.close(ContentLengthFraming.frame(last))
}
