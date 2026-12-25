package dev.kpui.editor.model.debug

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Debugs a program on the JVM (Kotlin, Java) that was started to wait for a debugger: stops it at
 * lines, goes on by steps, and reads its calls and variables. It speaks JDWP itself, so it needs
 * no JDK on its own side and is the same in the native editor.
 *
 * Everything here runs on the one thread that [run] was called on; [onChange] says that
 * [state], [frames] or [bound] are others now.
 */
class JvmDebugger(link: ByteLink) {
    /** What the program does. */
    var state: DebugState = DebugState.Connecting
        private set

    /** The calls of the thread that is looked at, the innermost first, while the program is held. */
    var frames: List<DebugFrame> = emptyList()
        private set

    /** The threads while the program is held, the one that stopped it first. */
    var threads: List<DebugThread> = emptyList()
        private set

    /** Whose [frames] these are; [look] goes to another one. */
    var thread: DebugThread? = null
        private set

    /** The lines (from 0) of each file at which the program really stops: their code has been loaded. */
    val bound: Map<DebugFile, Set<Int>>
        get() = watched.values.associate { file -> file.file to file.lines.filterValues { it.isNotEmpty() }.keys.toSet() }

    /** Called when something here changed. */
    var onChange: () -> Unit = {}

    private val jvm = JdwpConnection(link)

    // A file with lines to stop at: the requests for each line, by class, and the one that says when a class of it is loaded.
    private class Watched(val file: DebugFile, val request: Int) {
        val lines = HashMap<Int, ArrayList<Int>>()
        val classes = LinkedHashMap<Long, JvmClass>()
    }

    private val watched = LinkedHashMap<DebugFile, Watched>()
    private var wanted: Map<DebugFile, Set<Int>> = emptyMap()
    private val placing = Mutex()

    // What a request to stop belongs to.
    private val stops = HashMap<Int, JdwpLocation>()

    private class JvmMethod(val id: Long, val name: String, val signature: String, val modifiers: Int) {
        // The code's index and the line of each run, in the order of the code.
        var indexes = LongArray(0)
        var lines = IntArray(0)

        fun lineAt(index: Long): Int {
            var found = -1
            var best = -1L
            for (i in indexes.indices) if (indexes[i] in (best + 1)..index) {
                best = indexes[i]
                found = lines[i]
            }
            return found
        }
    }

    private class JvmClass(val id: Long, val tag: Int, val signature: String) {
        var source: String? = null
        var map: SourceMap? = null
        var methods: List<JvmMethod> = emptyList()
        var hasLines = false
        var fields: List<JvmField>? = null
        var superclass: Long? = null
        var interfaces: List<Long>? = null

        /** `a.b.Outer$Inner` */
        val name: String get() = signature.removePrefix("L").removeSuffix(";").replace('/', '.')
        val inPackage: String get() = name.substringBeforeLast('.', "")
        val isLibrary: Boolean get() = LIBRARIES.any { signature.startsWith(it) }

        fun placeOf(line: Int): SourceMap.Place? = when {
            line < 0 -> null
            else -> map?.of(line) ?: source?.let { SourceMap.Place(it, inPackage.replace('.', '/'), line) }
        }
    }

    private class JvmField(val id: Long, val name: String, val signature: String, val modifiers: Int)

    private val classes = HashMap<Long, JvmClass>()

    // Of the held program. Whatever asks about it holds [looking]; [pauses] tells an answer that comes too late.
    private class Held(val thread: Long, val byEvent: Boolean)

    private var held: Held? = null
    private val nextHeld = ArrayDeque<Held>()
    private var pauses = 0
    private val looking = Mutex()

    // The step that is on its way: where it began, to tell whether it has got anywhere.
    private class Stepping(val how: DebugStep, val thread: Long, val fromCopy: Boolean, var request: Int)

    private var stepping: Stepping? = null
    private var lastStop: Triple<JdwpLocation, Long, Int>? = null
    private var hasNameFilter = false
    private var scope: CoroutineScope? = null

    /**
     * Connects to the program, with [lines] to stop at by file, lets it go and returns when it has
     * ended; false when who answers is no JVM.
     */
    suspend fun run(lines: Map<DebugFile, Set<Int>>): Boolean = coroutineScope {
        scope = this
        try {
            if (!jvm.greet()) return@coroutineScope false
            launch { jvm.run() }
            jvm.learnSizes()
            val can = jvm.command(1, 17)
            repeat(18) { can.boolean() }
            hasNameFilter = can.boolean()
            stopAt(lines)
            state = DebugState.Running
            onChange()
            for (events in jvm.events) handle(events)
        } catch (ended: JdwpClosed) {
            // As good as any other end.
        } finally {
            jvm.close()
            held = null
            frames = emptyList()
            threads = emptyList()
            state = DebugState.Ended
            onChange()
        }
        true
    }

    /** Lets the program run on without a debugger. */
    fun leave() = jvm.close()

    // -----------------------------------------------------------------------------------------
    // Lines to stop at
    // -----------------------------------------------------------------------------------------

    /** Stops at [lines] (from 0) of each file, and at no others, from now on. */
    suspend fun stopAt(lines: Map<DebugFile, Set<Int>>) {
        wanted = lines
        try {
            placing.withLock {
                for (file in watched.keys.toList()) if (wanted[file].isNullOrEmpty()) {
                    val gone = watched.remove(file) ?: continue
                    clear(CLASS_PREPARE, gone.request)
                    for (requests in gone.lines.values) for (request in requests) clear(BREAKPOINT, request)
                }
                for ((file, want) in wanted) {
                    if (want.isEmpty()) continue
                    val before = watched[file]
                    if (before == null) {
                        val now = Watched(file, watchClasses(file))
                        watched[file] = now
                        for (line in want) now.lines[line] = ArrayList()
                        for (loaded in loadedClasses(file)) place(now, loaded, want)
                    } else {
                        for (line in before.lines.keys.toList()) if (line !in want) before.lines.remove(line)?.forEach { clear(BREAKPOINT, it) }
                        val added = want.filter { it !in before.lines }.toSet()
                        for (line in added) before.lines[line] = ArrayList()
                        if (added.isNotEmpty()) for (known in before.classes.values.toList()) place(before, known, added)
                    }
                }
            }
        } catch (ended: JdwpClosed) {
            return
        }
        onChange()
    }

    // Asks to hear of each class of [file] as it is loaded; its thread waits until the lines are set.
    private suspend fun watchClasses(file: DebugFile): Int = jvm.command(15, 1) {
        byte(CLASS_PREPARE); byte(EVENT_THREAD); int(1)
        if (hasNameFilter) byte(12).string(file.name) else byte(5).string(if (file.inPackage.isEmpty()) "*" else file.inPackage + ".*")
    }.int()

    private suspend fun loadedClasses(file: DebugFile): List<JvmClass> {
        val answer = jvm.command(1, 3)
        val found = ArrayList<JvmClass>()
        val start = "L" + if (file.inPackage.isEmpty()) "" else file.inPackage.replace('.', '/') + "/"
        repeat(answer.int()) {
            val tag = answer.byte()
            val id = answer.typeId()
            val signature = answer.string()
            // Prepared: before that a class has no methods to ask for.
            if (answer.int() and PREPARED == 0) return@repeat
            if (signature.startsWith(start) && '/' !in signature.substring(start.length)) found += classes.getOrPut(id) { JvmClass(id, tag, signature) }
        }
        return found
    }

    private suspend fun place(watched: Watched, loaded: JvmClass, lines: Set<Int>) {
        readLines(loaded)
        if (loaded.map == null && loaded.source != watched.file.name) return
        val folder = watched.file.inPackage.replace('.', '/')
        for (method in loaded.methods) for (i in method.lines.indices) {
            val at = loaded.placeOf(method.lines[i]) ?: continue
            if (at.name != watched.file.name || at.folder != folder) continue
            watched.classes[loaded.id] = loaded
            if (at.line - 1 !in lines) continue
            val location = JdwpLocation(loaded.tag, loaded.id, method.id, method.indexes[i])
            val request = jvm.command(15, 1) { byte(BREAKPOINT); byte(ALL); int(1); byte(7).location(location) }.int()
            stops[request] = location
            watched.lines.getOrPut(at.line - 1) { ArrayList() } += request
        }
    }

    private suspend fun clear(kind: Int, request: Int) {
        stops.remove(request)
        jvm.command(15, 2) { byte(kind); int(request) }
    }

    // -----------------------------------------------------------------------------------------
    // What happens
    // -----------------------------------------------------------------------------------------

    private suspend fun handle(events: JdwpEvents) {
        val reader = events.reader
        var thread = 0L
        var stop: JdwpLocation? = null
        var stepped: JdwpLocation? = null
        var loaded = false
        repeat(reader.int()) {
            val kind = reader.byte()
            val request = reader.int()
            when (kind) {
                VM_START, THREAD_START, THREAD_DEATH -> thread = reader.objectId()
                BREAKPOINT -> {
                    thread = reader.objectId()
                    val at = reader.location()
                    // One that was taken away while the program ran into it.
                    if (request in stops) stop = at
                }
                SINGLE_STEP -> {
                    thread = reader.objectId()
                    val at = reader.location()
                    if (request == stepping?.request) stepped = at
                }
                CLASS_PREPARE -> {
                    thread = reader.objectId()
                    val tag = reader.byte()
                    val id = reader.typeId()
                    val signature = reader.string()
                    reader.int()
                    val new = classes.getOrPut(id) { JvmClass(id, tag, signature) }
                    try {
                        placing.withLock { for (file in watched.values.toList()) if (id !in file.classes) place(file, new, file.lines.keys.toSet()) }
                    } catch (failure: JdwpException) {
                        // A class it cannot say anything about; the program goes on.
                    }
                    loaded = true
                }
                // Nothing else was asked for, and what follows cannot be read.
                else -> return@repeat
            }
        }
        if (loaded) onChange()
        val here = held
        when {
            stop == null && stepped == null -> letGo(events.policy, thread)
            // It came by here for the debugger, which called one of its methods.
            here != null && invoking > 0 && thread == here.thread -> letGo(events.policy, thread)
            // Several threads can run into a line before all are held: one after the other.
            here != null -> nextHeld += Held(thread, true)
            stop != null && isSameStop(stop, thread) && stepped == null -> letGo(events.policy, thread)
            stop == null && !hasArrived(stepped!!, thread) -> letGo(events.policy, thread)
            else -> {
                endStep()
                hold(Held(thread, true))
            }
        }
    }

    // A call over several lines comes back to its first line when its arguments are there: once is enough.
    private suspend fun isSameStop(at: JdwpLocation, thread: Long): Boolean {
        val depth = depthOf(thread)
        val before = lastStop
        lastStop = Triple(at, thread, depth)
        if (before == null || before.second != thread || before.third != depth) return false
        val from = before.first
        if (from.type != at.type || from.method != at.method || at.index <= from.index) return false
        val method = classes[at.type]?.methods?.firstOrNull { it.id == at.method } ?: return false
        return method.lineAt(at.index) == method.lineAt(from.index)
    }

    private suspend fun depthOf(thread: Long): Int = try {
        jvm.command(11, 7) { objectId(thread) }.int()
    } catch (failure: JdwpException) {
        0
    }

    private suspend fun letGo(policy: Int, thread: Long) {
        try {
            if (policy == ALL) jvm.command(1, 9) else if (policy == EVENT_THREAD) jvm.command(11, 3) { objectId(thread) }
        } catch (failure: JdwpException) {
            // A thread that has ended meanwhile.
        }
    }

    private suspend fun hold(now: Held) {
        held = now
        pauses++
        tooSlow = false
        val pause = pauses
        // Looking around takes many questions; the program's events do not wait for them.
        scope?.launch {
            try {
                val calls = framesOf(now.thread)
                val names = threadsNow(now.thread)
                if (pause != pauses || held !== now) return@launch
                frames = calls
                threads = names
                thread = names.firstOrNull()
                state = DebugState.Paused
                onChange()
            } catch (ended: JdwpClosed) {
                // [run] tells of it.
            } catch (failure: JdwpException) {
                if (pause == pauses && held === now) resume()
            }
        }
    }

    private suspend fun threadsNow(first: Long): List<DebugThread> {
        val answer = jvm.command(1, 4)
        val ids = List(answer.int()) { answer.objectId() }
        val names = ids.map { id -> id to jvm.start(11, 1) { objectId(id) } }
        val all = names.mapNotNull { (id, name) ->
            try {
                DebugThread(id, name.await().string())
            } catch (gone: JdwpException) {
                null
            }
        }
        return all.sortedWith(compareBy({ it.id != first }, { it.name.lowercase() }))
    }

    // -----------------------------------------------------------------------------------------
    // Going on
    // -----------------------------------------------------------------------------------------

    /** Lets the program go on until the next line to stop at. */
    suspend fun resume() {
        val now = held ?: return
        endStep()
        goOn(now)
    }

    /** Goes on until the next line, by [how]. */
    suspend fun step(how: DebugStep) {
        val now = held ?: return
        if (!now.byEvent) return resume()
        val at = try {
            locationOf(now.thread)
        } catch (failure: JdwpException) {
            null
        } ?: return resume()
        endStep()
        val line = methodAt(at)?.lineAt(at.index) ?: -1
        val step = Stepping(how, now.thread, classOf(at.type).map?.isCopied(line) == true, 0)
        if (!ask(step, how)) return resume()
        stepping = step
        goOn(now)
    }

    private suspend fun goOn(now: Held) {
        if (held !== now) return
        val waiting = nextHeld.removeFirstOrNull()
        pauses++
        if (waiting != null) {
            // It is held once for each thread that ran into a line.
            letGo(ALL, now.thread)
            held = waiting
            val calls = try {
                framesOf(waiting.thread)
            } catch (gone: JdwpException) {
                emptyList()
            }
            frames = calls
            thread = threads.firstOrNull { it.id == waiting.thread } ?: thread
            onChange()
            return
        }
        held = null
        frames = emptyList()
        threads = emptyList()
        thread = null
        state = DebugState.Running
        onChange()
        letGo(ALL, now.thread)
    }

    /** Holds the program where it is, and looks at a thread that runs its own code. */
    suspend fun pause() {
        if (held != null || state != DebugState.Running) return
        jvm.command(1, 8)
        endStep()
        val all = threadsNow(0)
        var chosen: DebugThread? = null
        var calls = emptyList<DebugFrame>()
        for (each in all.sortedBy { it.name != "main" }) {
            val its = try {
                framesOf(each.id)
            } catch (gone: JdwpException) {
                continue
            }
            if (its.isEmpty()) continue
            if (chosen == null || its.any { it.isOwn }) {
                chosen = each
                calls = its
            }
            if (its.any { it.isOwn }) break
        }
        if (chosen == null) return letGo(ALL, 0)
        held = Held(chosen.id, false)
        pauses++
        frames = calls
        threads = listOf(chosen) + (all - chosen)
        thread = chosen
        state = DebugState.Paused
        onChange()
    }

    /** Shows the calls of [other], another of the held program's [threads]. */
    suspend fun look(other: DebugThread) {
        val now = held ?: return
        val pause = pauses
        val calls = try {
            framesOf(other.id)
        } catch (gone: JdwpException) {
            emptyList()
        }
        if (held !== now || pause != pauses) return
        thread = other
        frames = calls
        onChange()
    }

    private suspend fun ask(step: Stepping, how: DebugStep): Boolean = try {
        val skipped = if (how == DebugStep.Into) LIBRARIES.map { it.removePrefix("L").replace('/', '.') + "*" } else emptyList()
        step.request = jvm.command(15, 1) {
            byte(SINGLE_STEP); byte(ALL); int(1 + skipped.size)
            byte(10).objectId(step.thread).int(LINE).int(when (how) { DebugStep.Into -> 0; DebugStep.Over -> 1; DebugStep.Out -> 2 })
            for (each in skipped) byte(6).string(each)
        }.int()
        true
    } catch (failure: JdwpException) {
        false
    }

    private suspend fun endStep() {
        val step = stepping ?: return
        stepping = null
        try {
            clear(SINGLE_STEP, step.request)
        } catch (failure: JdwpException) {
            // Its thread has ended.
        }
    }

    // Whether the step has come to a line one can look at; else it is asked for once more.
    private suspend fun hasArrived(at: JdwpLocation, thread: Long): Boolean {
        val step = stepping ?: return true
        val on = classOf(at.type)
        val method = methodAt(at)
        val line = method?.lineAt(at.index) ?: -1
        val next = when {
            // Out of a function that Java or Kotlin called: on to who called them.
            on.isLibrary -> DebugStep.Out
            line <= 0 || method == null -> step.how
            method.modifiers and (SYNTHETIC or BRIDGE) != 0 && method.name.startsWith("access$") -> step.how
            // The body of an inline function is in the caller's code; "over" means over it as well.
            step.how == DebugStep.Over && !step.fromCopy && on.map?.isCopied(line) == true -> DebugStep.Over
            else -> return true
        }
        clear(SINGLE_STEP, step.request)
        if (ask(step, next)) return false
        stepping = null
        return true
    }

    // -----------------------------------------------------------------------------------------
    // Calls
    // -----------------------------------------------------------------------------------------

    private suspend fun rawFrames(thread: Long, from: Int, count: Int): List<Pair<Long, JdwpLocation>> {
        val answer = jvm.command(11, 6) { objectId(thread); int(from); int(count) }
        return List(answer.int()) { answer.frameId() to answer.location() }
    }

    private suspend fun locationOf(thread: Long): JdwpLocation? = rawFrames(thread, 0, 1).firstOrNull()?.second

    private suspend fun framesOf(thread: Long): List<DebugFrame> {
        val count = jvm.command(11, 7) { objectId(thread) }.int()
        if (count <= 0) return emptyList()
        return rawFrames(thread, 0, minOf(count, MOST_FRAMES)).mapIndexed { index, (_, at) -> frameAt(index, at) }
    }

    private suspend fun frameAt(index: Int, at: JdwpLocation): DebugFrame {
        val on = classOf(at.type)
        val method = methodAt(at)
        val place = on.placeOf(method?.lineAt(at.index) ?: -1)
        val first = method?.lines?.filter { it > 0 && on.map?.isCopied(it) != true }?.minOrNull() ?: 0
        val isCopy = place != null && on.map?.isCopied(method?.lineAt(at.index) ?: -1) == true
        return DebugFrame(
            index, readable(method?.name.orEmpty(), on.name, on.isLibrary), readableClass(on.name),
            place?.let { DebugFile(it.name, it.folder.replace('/', '.')) }, (place?.line ?: 0) - 1,
            // What the compiler adds to call a function, as it does for `main`, has no line.
            !on.isLibrary && (place?.line ?: 0) > 0,
            if (isCopy) -1 else first - 1,
        )
    }

    private suspend fun classOf(id: Long): JvmClass {
        val known = classes[id] ?: JvmClass(id, 1, jvm.command(2, 1) { typeId(id) }.string()).also { classes[id] = it }
        return known
    }

    private suspend fun methodAt(at: JdwpLocation): JvmMethod? {
        val on = classOf(at.type)
        readLines(on)
        return on.methods.firstOrNull { it.id == at.method }
    }

    private suspend fun readLines(on: JvmClass) {
        if (on.hasLines) return
        on.source = orNull { jvm.command(2, 7) { typeId(on.id) }.string() }
        on.map = orNull { jvm.command(2, 12) { typeId(on.id) }.string() }?.let { SourceMap.parse(it) }
        readMethods(on)
        // All at once: a class can have hundreds, and each answer is a way there and back.
        val tables = on.methods.map { method -> method to jvm.start(6, 1) { typeId(on.id); methodId(method.id) } }
        for ((method, answer) in tables) {
            val table = orNull { answer.await() } ?: continue
            table.long()
            table.long()
            val count = table.int()
            val indexes = LongArray(count)
            val lines = IntArray(count)
            for (i in 0 until count) {
                indexes[i] = table.long()
                lines[i] = table.int()
            }
            method.indexes = indexes
            method.lines = lines
        }
        on.hasLines = true
    }

    private suspend fun readMethods(on: JvmClass) {
        if (on.methods.isNotEmpty()) return
        val answer = orNull { jvm.command(2, 5) { typeId(on.id) } } ?: return
        on.methods = List(answer.int()) { JvmMethod(answer.methodId(), answer.string(), answer.string(), answer.int()) }
    }

    private suspend fun <T> orNull(ask: suspend () -> T): T? = try {
        ask()
    } catch (failure: JdwpException) {
        null
    }

    // -----------------------------------------------------------------------------------------
    // Variables
    // -----------------------------------------------------------------------------------------

    /** The variables of [frame], one of [frames], `this` first; empty when the program has gone on. */
    suspend fun variables(frame: DebugFrame): List<DebugValue> = lookAt { pause ->
        val thread = thread?.id ?: return@lookAt emptyList()
        val (id, at) = rawFrames(thread, frame.index, 1).firstOrNull() ?: return@lookAt emptyList()
        val method = methodAt(at) ?: return@lookAt emptyList()
        val self = orNull { jvm.command(16, 3) { objectId(thread); frameId(id) }.value() }
        val table = orNull { jvm.command(6, 2) { typeId(at.type); methodId(at.method) } }
        val slots = ArrayList<Triple<String, String, Int>>()
        if (table != null) {
            table.int()
            repeat(table.int()) {
                val from = table.long()
                val name = table.string()
                val signature = table.string()
                val length = table.int()
                val slot = table.int()
                if (at.index >= from && at.index < from + length) slots += Triple(name, signature, slot)
            }
        }
        val copied = classOf(at.type).map?.isCopied(method.lineAt(at.index)) == true
        val shown = slots.filter { it.first != "this" && isShown(it.first, copied) }.sortedBy { it.third }
        // All before the first text: asking an object for it runs the thread, which ends the frame's id.
        val values = if (shown.isEmpty()) emptyList() else orNull {
            val answer = jvm.command(16, 1) {
                objectId(thread); frameId(id); int(shown.size)
                for ((_, signature, slot) in shown) int(slot).byte(signature[0].code)
            }
            List(answer.int()) { answer.value() }
        }.orEmpty()
        val out = ArrayList<DebugValue>()
        if (self != null && self.bits != 0L) out += show("this", self)
        for ((i, value) in values.withIndex()) {
            if (pause != pauses) break
            out += show(readableName(shown[i].first), value)
        }
        out.distinctBy { it.name }
    } ?: emptyList()

    /** What is in [value]: the fields of an object, the elements of a list. */
    suspend fun inside(value: DebugValue): List<DebugValue> = lookAt { pause ->
        val id = value.value.bits
        val on = classOfObject(id)
        val out = ArrayList<DebugValue>()
        suspend fun elements(array: Long, name: suspend (Int, JdwpValue) -> DebugValue) {
            val length = jvm.command(13, 1) { objectId(array) }.int()
            val end = minOf(length, value.from + PAGE)
            if (end > value.from) for ((i, each) in arrayValues(array, value.from, end - value.from).withIndex()) {
                if (pause != pauses) return
                out += name(value.from + i, each)
            }
            if (end < length) out += DebugValue("…", "${length - end} more", "", true, value.value, end)
        }
        when {
            on.signature.startsWith("[") -> elements(id) { i, each -> show("$i", each) }
            isA(on, COLLECTION) && on.isLibrary -> call(value.value, on, "toArray", "()[Ljava/lang/Object;")?.let { all -> elements(all.bits) { i, each -> show("$i", each) } }
            isA(on, MAP) && on.isLibrary -> call(value.value, on, "entrySet", "()Ljava/util/Set;")?.let { set ->
                call(set, classOfObject(set.bits), "toArray", "()[Ljava/lang/Object;")
            }?.let { all ->
                elements(all.bits) { _, entry ->
                    val its = classOfObject(entry.bits)
                    val key = call(entry, its, "getKey", "()Ljava/lang/Object;")
                    val under = call(entry, its, "getValue", "()Ljava/lang/Object;")
                    if (key == null || under == null) show("?", entry) else show(show("", key).text, under)
                }
            }
            else -> {
                val fields = ArrayList<JvmField>()
                var its: JvmClass? = on
                while (its != null) {
                    fields.addAll(0, fieldsOf(its).filter { it.modifiers and STATIC == 0 })
                    its = superOf(its)
                }
                if (fields.isNotEmpty()) {
                    val answer = jvm.command(9, 2) { objectId(id); int(fields.size); for (field in fields) fieldId(field.id) }
                    val values = List(answer.int()) { answer.value() }
                    for ((i, each) in values.withIndex()) {
                        if (pause != pauses) break
                        out += show(readableName(fields[i].name), each)
                    }
                }
            }
        }
        out
    } ?: emptyList()

    // One question about the held program at a time; `null` when it went on meanwhile.
    private suspend fun <T> lookAt(ask: suspend (pause: Int) -> T): T? {
        val pause = pauses
        return looking.withLock {
            if (held == null || pause != pauses) return@withLock null
            try {
                ask(pause).takeIf { pause == pauses }
            } catch (gone: JdwpException) {
                null
            } catch (ended: JdwpClosed) {
                null
            }
        }
    }

    private suspend fun arrayValues(array: Long, from: Int, count: Int): List<JdwpValue> {
        val answer = jvm.command(13, 2) { objectId(array); int(from); int(count) }
        val tag = answer.byte()
        val isObject = JdwpValue(tag, 0).isObject
        return List(answer.int()) { if (isObject) answer.value() else answer.untagged(tag) }
    }

    private suspend fun classOfObject(id: Long): JvmClass {
        val answer = jvm.command(9, 1) { objectId(id) }
        answer.byte()
        return classOf(answer.typeId())
    }

    private suspend fun fieldsOf(on: JvmClass): List<JvmField> = on.fields ?: run {
        val answer = jvm.command(2, 4) { typeId(on.id) }
        List(answer.int()) { JvmField(answer.fieldId(), answer.string(), answer.string(), answer.int()) }.also { on.fields = it }
    }

    private suspend fun superOf(on: JvmClass): JvmClass? {
        val id = on.superclass ?: (orNull { jvm.command(3, 1) { typeId(on.id) }.typeId() } ?: 0L).also { on.superclass = it }
        return if (id == 0L) null else classOf(id)
    }

    private suspend fun isA(on: JvmClass, signature: String): Boolean {
        var here: JvmClass? = on
        while (here != null) {
            if (here.signature == signature) return true
            val now = here
            val its = now.interfaces ?: jvm.command(2, 10) { typeId(now.id) }.let { answer -> List(answer.int()) { answer.typeId() } }.also { now.interfaces = it }
            for (each in its) if (isA(classOf(each), signature)) return true
            here = superOf(now)
        }
        return false
    }

    private suspend fun show(name: String, value: JdwpValue): DebugValue {
        val bits = value.bits
        fun plain(text: String, type: String) = DebugValue(name, text, type, false, value)
        when (value.tag.toChar()) {
            'Z' -> return plain((bits != 0L).toString(), "Boolean")
            'B' -> return plain(bits.toString(), "Byte")
            'C' -> return plain("'" + escaped(bits.toInt().toChar().toString()) + "'", "Char")
            'S' -> return plain(bits.toString(), "Short")
            'I' -> return plain(bits.toString(), "Int")
            'J' -> return plain(bits.toString(), "Long")
            'F' -> return plain(Float.fromBits(bits.toInt()).toString(), "Float")
            'D' -> return plain(Double.fromBits(bits).toString(), "Double")
            'V' -> return plain("Unit", "Unit")
            's' -> if (bits != 0L) return plain("\"" + shortened(escaped(textOf(bits))) + "\"", "String")
        }
        if (bits == 0L) return plain("null", "")
        return try {
            val on = classOfObject(bits)
            val type = readableClass(on.name)
            if (on.signature.startsWith("[")) return showArray(name, value, on)
            BOXED[on.signature]?.let { field ->
                val its = fieldsOf(on).firstOrNull { it.name == field } ?: return@let
                return show(name, jvm.command(9, 2) { objectId(bits); int(1); fieldId(its.id) }.let { it.int(); it.value() })
            }
            if (on.isLibrary && (isA(on, COLLECTION) || isA(on, MAP))) {
                val size = call(value, on, "size", "()I")?.bits
                return DebugValue(name, if (size == null) type else "$type, size $size", type, size != 0L, value)
            }
            val fields = hasFields(on)
            val text = textMethod(on)?.let { said(value, on, it) }
            // An object of no name is asked in vain: what it says is only its class and a number.
            val isPlain = text == null || PLAIN.matches(text)
            DebugValue(name, if (isPlain) type else shortened(escaped(text)), type, fields, value)
        } catch (gone: JdwpException) {
            plain("(gone)", "")
        }
    }

    private suspend fun showArray(name: String, value: JdwpValue, on: JvmClass): DebugValue {
        val length = jvm.command(13, 1) { objectId(value.bits) }.int()
        val element = on.signature.substring(1)
        val type = readableSignature(on.signature)
        val head = if (element.length == 1 && length > 0) {
            val some = arrayValues(value.bits, 0, minOf(length, SHOWN_OF_ARRAY)).map { show("", it).text }
            some.joinToString(", ", "[", if (length > SHOWN_OF_ARRAY) ", …]" else "]")
        } else {
            type
        }
        return DebugValue(name, "$head, size $length", type, length > 0, value)
    }

    private suspend fun hasFields(on: JvmClass): Boolean {
        var its: JvmClass? = on
        while (its != null) {
            if (fieldsOf(its).any { it.modifiers and STATIC == 0 }) return true
            its = superOf(its)
        }
        return false
    }

    private suspend fun textOf(string: Long): String = jvm.command(10, 1) { objectId(string) }.string()

    // Who says what the object is, when not every object's own method.
    private suspend fun textMethod(on: JvmClass): JvmClass? {
        var its: JvmClass? = on
        while (its != null) {
            if (its.signature == "Ljava/lang/Object;") return null
            readMethods(its)
            if (its.methods.any { it.name == "toString" && it.signature == "()Ljava/lang/String;" }) return its
            its = superOf(its)
        }
        return null
    }

    private suspend fun said(value: JdwpValue, on: JvmClass, declared: JvmClass): String? {
        val text = call(value, on, "toString", "()Ljava/lang/String;", declared) ?: return null
        return if (text.bits == 0L) null else textOf(text.bits)
    }

    // -----------------------------------------------------------------------------------------
    // Calls for the debugger
    // -----------------------------------------------------------------------------------------

    private var invoking = 0
    private var tooSlow = false

    // Has the held thread call a method of [value] that takes nothing; `null` when it cannot, or throws, or takes too long.
    private suspend fun call(value: JdwpValue, on: JvmClass, name: String, signature: String, declared: JvmClass? = null): JdwpValue? {
        val now = held ?: return null
        // Only a thread that stopped at an event can be asked, and one that hangs already not once more.
        if (!now.byEvent || tooSlow) return null
        val (owner, method) = (declared ?: on).let { start -> find(start, name, signature) } ?: return null
        invoking++
        val answer = try {
            jvm.start(9, 6) { objectId(value.bits); objectId(now.thread); typeId(owner.id); methodId(method.id); int(0); int(SINGLE_THREADED) }
        } catch (failure: Exception) {
            invoking--
            throw failure
        }
        var isDone = false
        answer.invokeOnCompletion { isDone = true }
        val came = try {
            withTimeoutOrNull(PATIENCE) { answer.await() }
        } catch (failure: JdwpException) {
            invoking--
            return null
        } catch (failure: CancellationException) {
            if (isDone) invoking-- else awaitLate(answer, now)
            throw failure
        }
        if (came == null) {
            tooSlow = true
            awaitLate(answer, now)
            return null
        }
        invoking--
        val result = came.value()
        val thrown = came.value()
        return if (thrown.bits != 0L) null else result
    }

    // The method goes on in the program. Its thread is held again at the end, by itself, also when
    // everything else runs by then.
    private fun awaitLate(answer: Deferred<JdwpReader>, asked: Held) {
        val scope = scope ?: return
        scope.launch {
            try {
                answer.await()
            } catch (failure: JdwpException) {
                // It has ended all the same.
            } catch (ended: JdwpClosed) {
                return@launch
            }
            invoking--
            if (held !== asked) letGo(EVENT_THREAD, asked.thread)
        }
    }

    private suspend fun find(from: JvmClass, name: String, signature: String): Pair<JvmClass, JvmMethod>? {
        var its: JvmClass? = from
        while (its != null) {
            readMethods(its)
            its.methods.firstOrNull { it.name == name && it.signature == signature && it.modifiers and ABSTRACT == 0 }?.let { return its to it }
            its = superOf(its)
        }
        return null
    }

    internal companion object {
        const val SINGLE_STEP = 1
        const val BREAKPOINT = 2
        const val THREAD_START = 6
        const val THREAD_DEATH = 7
        const val CLASS_PREPARE = 8
        const val VM_START = 90

        const val EVENT_THREAD = 1
        const val ALL = 2
        const val LINE = 1
        const val PREPARED = 2
        const val SINGLE_THREADED = 1

        const val STATIC = 0x0008
        const val BRIDGE = 0x0040
        const val ABSTRACT = 0x0400
        const val SYNTHETIC = 0x1000

        const val COLLECTION = "Ljava/util/Collection;"
        const val MAP = "Ljava/util/Map;"

        const val MOST_FRAMES = 200
        const val PAGE = 100
        const val SHOWN_OF_ARRAY = 10
        const val LONGEST_TEXT = 300

        // How long an object may take to say what it is.
        const val PATIENCE = 1_000L

        private val LIBRARIES = listOf("Ljava/", "Ljavax/", "Ljdk/", "Lsun/", "Lcom/sun/", "Lkotlin/", "Lkotlinx/", "Lscala/", "Lorg/junit/", "Lorg/gradle/", "Lworker/org/gradle/")

        private val BOXED = listOf("Integer", "Long", "Short", "Byte", "Character", "Boolean", "Float", "Double").associate { "Ljava/lang/$it;" to "value" }

        // What Object.toString() makes.
        private val PLAIN = Regex("""[\w.$/]+@[0-9a-f]+""")

        private fun shortened(text: String): String = if (text.length <= LONGEST_TEXT) text else text.substring(0, LONGEST_TEXT) + "…"

        private fun escaped(text: String): String {
            val cut = if (text.length > LONGEST_TEXT * 2) text.substring(0, LONGEST_TEXT * 2) else text
            return cut.replace("\\", "\\\\").replace("\n", "\\n").replace("\r", "\\r").replace("\t", "\\t")
        }

        /** Whether the compiler's variable [name] is one of the program: it adds some of its own. */
        fun isShown(name: String, inCopy: Boolean): Boolean = when {
            name.startsWith("\$i$") || name.startsWith("\$completion") || name.startsWith("\$result") || name.startsWith("\$continuation") -> false
            "\$iv" in name -> inCopy
            else -> true
        }

        /** The [name] that the source has for a variable or a field. */
        fun readableName(name: String): String {
            val bare = name.replace("\$iv", "").removeSuffix("\$delegate")
            return when {
                bare.startsWith("\$this\$") -> "this@" + bare.removePrefix("\$this\$").substringBefore('$')
                bare.startsWith("this\$") && bare.length > 5 -> "this@outer"
                bare == "this_" -> "this@inline"
                bare.startsWith("$") && bare.length > 1 -> bare.substring(1)
                else -> bare
            }
        }

        /** The function that a method belongs to: the compiler names the lambdas in it after it. */
        fun readable(method: String, inClass: String, isLibrary: Boolean = false): String = when {
            method.startsWith("lambda\$") -> method.removePrefix("lambda\$").substringBeforeLast('$') + ", lambda"
            "\$lambda" in method -> method.substringBefore("\$lambda").ifEmpty { "?" } + ", lambda"
            !isLibrary && (method == "invokeSuspend" || method == "invoke") -> inClass.substringAfterLast('.').split('$').lastOrNull { it.toIntOrNull() == null }.orEmpty() + ", lambda"
            method == "<init>" -> "constructor"
            method == "<clinit>" -> "static initializer"
            method.endsWith("\$default") -> method.removeSuffix("\$default")
            else -> method.substringBefore('-')
        }

        /** `a.b.Outer$Inner` as `Outer.Inner`, without the numbers of what has no name. */
        fun readableClass(name: String): String {
            if (name.startsWith("[")) return readableSignature(name)
            // A class that Java makes as it runs has an address behind its name.
            val given = name.substringBefore(".0x").substringBefore("/0x")
            val parts = given.substringAfterLast('.').split('$').filter { it.isNotEmpty() && it.toIntOrNull() == null && it != "sam" && it != "inlined" }
            return parts.joinToString(".").ifEmpty { given.substringAfterLast('.') }
        }

        private fun readableSignature(signature: String): String = when (signature[0]) {
            '[' -> readableSignature(signature.substring(1)) + "[]"
            'L' -> readableClass(signature.substring(1).removeSuffix(";").replace('/', '.'))
            'Z' -> "boolean"
            'B' -> "byte"
            'C' -> "char"
            'S' -> "short"
            'I' -> "int"
            'J' -> "long"
            'F' -> "float"
            else -> "double"
        }
    }
}
