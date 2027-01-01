package dev.kpui.editor.model.debug

import dev.kpui.editor.model.PathText
import dev.kpui.editor.model.lsp.JsonRpc
import dev.kpui.editor.model.lsp.LspException
import dev.kpui.editor.model.lsp.LspTransport
import dev.kpui.editor.model.lsp.asBoolean
import dev.kpui.editor.model.lsp.asInt
import dev.kpui.editor.model.lsp.asList
import dev.kpui.editor.model.lsp.asString
import dev.kpui.editor.model.lsp.get
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Debugs a JavaScript or TypeScript program that Node.js runs. It speaks the inspector's
 * protocol itself, so nothing has to be installed beside Node. TypeScript works where Node runs
 * the files as they are, which leaves every line where it was; what a compiler wrote elsewhere
 * is shown as that. [isOwn] says whether a path is the project's own code.
 */
class NodeDebugger(transport: LspTransport, private val isOwn: (path: String) -> Boolean) : Debugger() {
    private val rpc = JsonRpc(transport, isPlain = true)

    // A line that was asked for, and how: a condition makes it another one.
    private class Placed(val line: Int, val condition: String, val id: String, var isBound: Boolean)

    // A value is found again by the number it was given; of a list the [length] is known.
    private class Handle(val id: String?, val length: Int)

    // A call that has not returned: its number, and what it can see.
    private class Call(val id: String, val scopes: List<Any?>, val self: Any?, val isInFunction: Boolean)

    private val placing = Mutex()
    private val placed = HashMap<DebugFile, List<Placed>>()
    private val scripts = HashMap<String, String>()

    // The scripts that are Node's own or a package's: nothing stops in them.
    private val hidden = HashSet<String>()
    private var calls: List<Call> = emptyList()
    private var allExceptions = false
    private var hasBegun = false
    private var pauses = 0
    private var scope: CoroutineScope? = null

    override val bound: Map<DebugFile, Set<Int>>
        get() = placed.mapValues { (_, all) -> all.filter { it.isBound }.map { it.line }.toSet() }

    override suspend fun run(lines: Map<DebugFile, Set<Int>>): Boolean = coroutineScope {
        scope = this
        val ended = CompletableDeferred<Unit>()
        rpc.onClose = { ended.complete(Unit) }
        rpc.onNotification = { method, params ->
            when (method) {
                "Debugger.scriptParsed" -> {
                    val url = params["url"].asString().orEmpty()
                    val id = params["scriptId"].asString()
                    if (id != null && HIDDEN.any { it.containsMatchIn(url) }) hidden += id
                    pathOf(url)?.let { path -> id?.let { scripts[it] = path } }
                }
                "Debugger.breakpointResolved" -> {
                    val id = params["breakpointId"].asString()
                    placed.values.forEach { all -> all.firstOrNull { it.id == id }?.isBound = true }
                    onChange()
                }
                "Debugger.paused" -> hold(params)
                "Debugger.resumed" -> if (state == DebugState.Paused) goOn()
                // The program is over, and waits for the debugger to go.
                "Runtime.executionContextDestroyed" -> if (params["executionContextId"].asInt() == 1) ended.complete(Unit)
            }
        }
        rpc.start(this)
        try {
            withTimeoutOrNull(PATIENCE) {
                rpc.request("Runtime.enable")
                rpc.request("Debugger.enable")
            } ?: return@coroutineScope false
            rpc.request("Debugger.setBlackboxPatterns", mapOf("patterns" to HIDDEN.map { it.pattern }))
            stopAt(lines)
            askForExceptions()
            state = DebugState.Running
            onChange()
            rpc.request("Runtime.runIfWaitingForDebugger")
            ended.await()
        } catch (failure: LspException) {
            // As good as any other end.
        } finally {
            leave()
            pauses++
            calls = emptyList()
            frames = emptyList()
            threads = emptyList()
            state = DebugState.Ended
            onChange()
        }
        true
    }

    override fun leave() = rpc.close()

    private suspend fun <T> orNull(work: suspend () -> T): T? = try {
        work()
    } catch (failure: LspException) {
        null
    }

    // -----------------------------------------------------------------------------------------
    // Where to stop
    // -----------------------------------------------------------------------------------------

    override suspend fun stopAt(lines: Map<DebugFile, Set<Int>>): Unit = placing.withLock {
        for (file in placed.keys + lines.keys) {
            val path = file.path ?: continue
            if (!takes(file.name)) continue
            val before = placed[file].orEmpty()
            val want = lines[file].orEmpty().sorted().map { it to conditions[file]?.get(it).orEmpty() }
            val now = before.filter { (it.line to it.condition) in want }.toMutableList()
            for (each in before - now.toSet()) orNull { rpc.request("Debugger.removeBreakpoint", mapOf("breakpointId" to each.id)) }
            for ((line, condition) in want) {
                if (now.any { it.line == line }) continue
                // A module is known by its address, TypeScript and what `require` reads by the bare path.
                val place = linkedMapOf<String, Any?>("lineNumber" to line, "urlRegex" to urlsOf(path))
                if (condition.isNotEmpty()) place["condition"] = condition
                val said = orNull { rpc.request("Debugger.setBreakpointByUrl", place) } ?: continue
                now += Placed(line, condition, said["breakpointId"].asString() ?: continue, !said["locations"].asList().isNullOrEmpty())
            }
            placed[file] = now
        }
        onChange()
    }

    override suspend fun stopAtExceptions(all: Boolean) {
        if (allExceptions == all) return
        allExceptions = all
        if (state == DebugState.Running || state == DebugState.Paused) orNull { askForExceptions() }
    }

    private suspend fun askForExceptions() {
        rpc.request("Debugger.setPauseOnExceptions", mapOf("state" to if (allExceptions) "all" else "uncaught"))
    }

    // -----------------------------------------------------------------------------------------
    // Stops and steps
    // -----------------------------------------------------------------------------------------

    private fun hold(params: Any?) {
        val reason = params["reason"].asString().orEmpty()
        if (!hasBegun) {
            hasBegun = true
            // Node holds a program before its first line, so that a debugger comes in time.
            if (reason.startsWith("Break on start") && params["hitBreakpoints"].asList().isNullOrEmpty()) {
                scope?.launch { orNull { rpc.request("Debugger.resume") } }
                return
            }
        }
        val all = params["callFrames"].asList().orEmpty()
        if ((reason == "exception" || reason == "promiseRejection") && isHidden(all, params["data"]["uncaught"].asBoolean() == true)) {
            scope?.launch { orNull { rpc.request("Debugger.resume") } }
            return
        }
        pauses++
        calls = all.map { call ->
            Call(call["callFrameId"].asString().orEmpty(), call["scopeChain"].asList().orEmpty(), call["this"], call["functionName"].asString().orEmpty().isNotEmpty())
        }
        frames = all.mapIndexed { i, call ->
            val path = call["location"]["scriptId"].asString()?.let { scripts[it] } ?: pathOf(call["url"].asString().orEmpty())
            val line = call["location"]["lineNumber"].asInt() ?: -1
            DebugFrame(
                i, call["functionName"].asString().orEmpty().ifEmpty { if (i == all.lastIndex || call["scopeChain"].asList()?.firstOrNull()["type"].asString() == "module") "module" else "anonymous" },
                "", path?.let { DebugFile(PathText.name(it), "", it) }, line, path != null && PathText.isAbsolute(path) && isOwn(path),
            )
        }
        threads = listOf(MAIN)
        thread = MAIN
        val thrown = params["data"]
        note = when (reason) {
            "exception", "promiseRejection" -> shortened((thrown["description"].asString()?.lineSequence()?.firstOrNull() ?: textOf(thrown)).trim())
            "OOM" -> "Out of memory"
            else -> null
        }
        state = DebugState.Paused
        onChange()
    }

    // An error that hidden code throws and catches, or passes on once the program's code has been
    // left: a module's last error is thrown again by the code of Node that loaded it. Node is told
    // to pass over such code, but from Node 24 on it stops there all the same.
    private fun isHidden(frames: List<Any?>, isUncaught: Boolean): Boolean {
        fun isHidden(frame: Any?): Boolean = frame["location"]["scriptId"].asString() in hidden
        if (frames.isEmpty() || !isHidden(frames[0])) return false
        return !isUncaught || frames.all { isHidden(it) }
    }

    private fun goOn() {
        pauses++
        calls = emptyList()
        frames = emptyList()
        note = null
        state = DebugState.Running
        onChange()
    }

    override suspend fun resume() = go("Debugger.resume")

    override suspend fun step(how: DebugStep) = go(
        when (how) {
            DebugStep.Over -> "Debugger.stepOver"
            DebugStep.Into -> "Debugger.stepInto"
            DebugStep.Out -> "Debugger.stepOut"
        },
    )

    private suspend fun go(command: String) {
        if (state != DebugState.Paused) return
        goOn()
        orNull { rpc.request(command) }
    }

    override suspend fun pause() {
        if (state == DebugState.Running) orNull { rpc.request("Debugger.pause") }
    }

    override suspend fun look(other: DebugThread) {}

    // -----------------------------------------------------------------------------------------
    // Variables
    // -----------------------------------------------------------------------------------------

    override suspend fun variables(frame: DebugFrame): List<DebugValue> = whileHeld { pause ->
        val call = calls.getOrNull(frame.index) ?: return@whileHeld emptyList()
        val out = LinkedHashMap<String, DebugValue>()
        // Outside of functions it is the module, or nothing.
        if (call.isInFunction && call.self["type"].asString() == "object" && call.self["className"].asString() !in GLOBALS) out["this"] = valueOf("this", call.self)
        for (scope in call.scopes) {
            // The inner ones first: of two that are called the same the inner one is meant.
            if (scope["type"].asString() == "global") continue
            val id = scope["object"]["objectId"].asString() ?: continue
            if (pause != pauses) return@whileHeld emptyList()
            for (each in membersOf(id)) if (each.name !in out && each.name !in OF_A_MODULE) out[each.name] = each
        }
        out.values.toList()
    }.orEmpty()

    override suspend fun inside(value: DebugValue): List<DebugValue> = whileHeld {
        val handle = value.value as Handle
        val id = handle.id ?: return@whileHeld emptyList()
        if (handle.length <= PAGE) return@whileHeld membersOf(id)
        // All at once a long list would be some megabytes.
        val piece = rpc.request(
            "Runtime.callFunctionOn",
            mapOf("objectId" to id, "functionDeclaration" to "function(from, to) { return Array.prototype.slice.call(this, from, to) }", "arguments" to listOf(mapOf("value" to value.from), mapOf("value" to value.from + PAGE)), "silent" to true),
        )["result"]["objectId"].asString() ?: return@whileHeld emptyList()
        val out = membersOf(piece).mapNotNullTo(ArrayList()) { each -> each.name.toIntOrNull()?.let { DebugValue("${value.from + it}", each.text, each.type, each.hasInside, each.value) } }
        val left = handle.length - value.from - PAGE
        if (left > 0) out += DebugValue("…", "$left more", "", true, handle, value.from + PAGE)
        out
    }.orEmpty()

    private suspend fun membersOf(id: String): List<DebugValue> {
        val answer = rpc.request("Runtime.getProperties", mapOf("objectId" to id, "ownProperties" to true, "generatePreview" to true))
        // What a Map or a Set has is no property of it.
        val entries = answer["internalProperties"].asList()?.firstOrNull { it["name"].asString() == "[[Entries]]" }["value"]["objectId"].asString()
        if (entries != null) {
            return rpc.request("Runtime.getProperties", mapOf("objectId" to entries, "ownProperties" to true, "generatePreview" to true))["result"].asList().orEmpty()
                .filter { it["enumerable"].asBoolean() == true }.map { entry ->
                    val parts = entry["value"]["preview"]["entries"].asList()?.firstOrNull() ?: entry["value"]["preview"]["properties"].asList()?.let { all -> mapOf("key" to all.firstOrNull { it["name"].asString() == "key" }, "value" to all.firstOrNull { it["name"].asString() == "value" }) }
                    val name = parts["key"]?.let { textOfPreview(it) } ?: entry["name"].asString().orEmpty()
                    val under = rpc.request("Runtime.getProperties", mapOf("objectId" to entry["value"]["objectId"], "ownProperties" to true, "generatePreview" to true))["result"].asList()
                        ?.firstOrNull { it["name"].asString() == "value" }["value"]
                    valueOf(name, under)
                }.take(PAGE)
        }
        val out = ArrayList<DebugValue>()
        for (each in answer["result"].asList().orEmpty()) {
            val name = each["name"].asString() ?: continue
            val value = each["value"]
            when {
                // A getter runs the program's code: it is only named.
                value == null -> if (each["get"]["type"].asString() == "function") out += DebugValue(name, "getter", "", false, Handle(null, 0))
                each["enumerable"].asBoolean() == false && (value["type"].asString() == "function" || name == "length") -> {}
                else -> out += valueOf(name, value)
            }
        }
        return out
    }

    private fun valueOf(name: String, value: Any?): DebugValue {
        val type = value["type"].asString().orEmpty()
        val kind = value["subtype"].asString()
        val isThing = type == "object" && kind != "null" || type == "function"
        val length = if (kind == "array" || kind == "typedarray") LENGTH.find(value["description"].asString().orEmpty())?.groupValues?.get(1)?.toIntOrNull() ?: 0 else 0
        val shown = when {
            type == "object" && isThing -> value["className"].asString().orEmpty()
            kind == "null" || type == "undefined" -> ""
            else -> type
        }
        return DebugValue(name, shortened(textOf(value)), shown, isThing && type != "function" && value["description"].asString() != "Array(0)", Handle(value["objectId"].asString(), length))
    }

    private fun textOf(value: Any?): String {
        val description = value["description"].asString()
        val preview = value["preview"]
        return when (value["type"].asString()) {
            "undefined" -> "undefined"
            "string" -> quoted(value["value"].asString().orEmpty())
            "function" -> description.orEmpty().substringBefore('{').substringBefore("=>").trim().replace('\n', ' ').ifEmpty { "function" }
            "object" -> when (value["subtype"].asString()) {
                "null" -> "null"
                "error", "date", "regexp" -> description.orEmpty().lineSequence().first()
                else -> if (preview == null) description.orEmpty() else contentOf(preview, description.orEmpty())
            }
            else -> description ?: value["value"].toString()
        }
    }

    // `Item {name: "tea", price: 3}`, `[1, 2, 3]`: what the inspector tells about a value with it.
    private fun contentOf(preview: Any?, description: String): String {
        val isList = preview["subtype"].asString().let { it == "array" || it == "typedarray" }
        val entries = preview["entries"].asList()
        val parts = if (entries != null) entries.map { each -> listOfNotNull(each["key"], each["value"]).joinToString(" => ") { textOfPreview(it) } }
        else preview["properties"].asList().orEmpty().map { each -> (if (isList) "" else each["name"].asString() + ": ") + textOfPreview(each) }
        val all = parts.joinToString(", ") + if (preview["overflow"].asBoolean() == true) ", …" else ""
        return when {
            isList -> "[$all]"
            description == "Object" -> "{$all}"
            else -> "$description {$all}"
        }
    }

    private fun textOfPreview(part: Any?): String {
        // In an entry it is a preview again, among the properties a value that is text already.
        val text = part["value"].asString() ?: part["description"].asString().orEmpty()
        return when (part["type"].asString()) {
            "string" -> quoted(text)
            "function" -> "function"
            "undefined" -> "undefined"
            else -> if (part["subtype"].asString() == "null") "null" else text
        }
    }

    private fun quoted(text: String): String = "\"" + text.replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", "\\n") + "\""

    override suspend fun evaluate(text: String, frame: DebugFrame): DebugValue {
        val wanted = text.trim()
        val call = calls.getOrNull(frame.index) ?: throw ExpressionProblem("The program went on")
        val answer = withTimeoutOrNull(PATIENCE) {
            orNull { rpc.request("Debugger.evaluateOnCallFrame", mapOf("callFrameId" to call.id, "expression" to wanted, "generatePreview" to true, "silent" to true)) }
        } ?: throw ExpressionProblem("The program gave no answer")
        val failed = answer["exceptionDetails"]
        if (failed != null) throw ExpressionProblem((failed["exception"]["description"] ?: failed["text"]).asString().orEmpty().lineSequence().first())
        return valueOf(wanted, answer["result"])
    }

    // `null` when it went on meanwhile.
    private suspend fun <T> whileHeld(ask: suspend (pause: Int) -> T): T? {
        if (state != DebugState.Paused) return null
        val pause = pauses
        return orNull { ask(pause) }.takeIf { pause == pauses }
    }

    internal companion object {
        private const val PATIENCE = 10_000L
        private val MAIN = DebugThread(1, "Main thread")
        private val GLOBALS = setOf("global", "Window")
        private val LENGTH = Regex("""\((\d+)\)$""")

        // What a program's author did not write: Node's own code, and the packages.
        private val HIDDEN = listOf(Regex("^node:"), Regex("""[/\\]node_modules[/\\]"""))

        // What Node gives each file that is no ES module.
        private val OF_A_MODULE = setOf("exports", "require", "module", "__filename", "__dirname")

        fun takes(name: String): Boolean = name.substringAfterLast('.', "").lowercase() in setOf("js", "mjs", "cjs", "ts", "mts", "cts")

        /** The path of a script that is called [url]: an address, or a path already; `null` for what Node made itself. */
        fun pathOf(url: String): String? = when {
            // In front of a drive the address has a slash more: file:///C:/shop.js.
            url.startsWith("file://") -> decoded(url.removePrefix("file://")).let { if (DRIVE.containsMatchIn(it)) it.substring(1) else it }
            PathText.isAbsolute(url) -> PathText.slashed(url)
            else -> null
        }

        private val DRIVE = Regex("^/[A-Za-z]:")

        /** What Node may call the script at [path], as a pattern: its address, or the path as the system writes it. */
        fun urlsOf(path: String): String {
            val slashed = PathText.slashed(path)
            val isWindows = !slashed.startsWith("/")
            val bare = escaped(slashed).let { if (isWindows) it.replace("\\/", """[/\\]""") else it }
            return "^(?:file://" + (if (isWindows) "/" else "") + ")?(?:" + bare + "|" + escaped(encoded(slashed)) + ")$"
        }

        private fun decoded(text: String): String {
            if ('%' !in text) return text
            val out = ArrayList<Byte>()
            val bytes = text.encodeToByteArray()
            var i = 0
            while (i < bytes.size) {
                val byte = if (bytes[i] == '%'.code.toByte() && i + 2 < bytes.size) bytes.decodeToString(i + 1, i + 3).toIntOrNull(16) else null
                out += byte?.toByte() ?: bytes[i]
                i += if (byte == null) 1 else 3
            }
            return out.toByteArray().decodeToString()
        }

        // As Node writes a path into an address.
        private fun encoded(path: String): String = buildString {
            for (byte in path.encodeToByteArray()) {
                val char = (byte.toInt() and 0xFF).toChar()
                if (char in 'a'..'z' || char in 'A'..'Z' || char in '0'..'9' || char in "/-_.!~*'()@:&=+$,;") append(char)
                else append('%').append((byte.toInt() and 0xFF).toString(16).uppercase().padStart(2, '0'))
            }
        }

        private fun escaped(text: String): String = text.replace(Regex("""[\\^$.|?*+()\[\]{}/]""")) { "\\" + it.value }
    }
}
