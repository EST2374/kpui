package dev.kpui.editor.model.debug

import dev.kpui.editor.model.ImportLine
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

    /** What there is to say about the stop: the exception that was thrown there, or why a condition could not be checked. */
    var note: String? = null
        private set

    /** For lines (from 0) of a file with a breakpoint what has to be true there for the program to stop. */
    var conditions: Map<DebugFile, Map<Int, String>> = emptyMap()

    /** What [file] imports, for the names in an expression: its lines by [dev.kpui.editor.model.Imports.read]. */
    var importsOf: suspend (file: DebugFile) -> List<ImportLine> = { emptyList() }
    private val imports = HashMap<DebugFile, List<ImportLine>>()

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
    private class Stop(val file: DebugFile, val line: Int)

    private val stops = HashMap<Int, Stop>()
    private var exceptions = 0
    private var allExceptions = false

    // One exception is thrown again by each `finally` on its way; once is enough.
    private var lastThrown = 0L

    private class JvmMethod(val id: Long, val name: String, val signature: String, val modifiers: Int) {
        // The code's index and the line of each run, in the order of the code.
        var indexes = LongArray(0)
        var lines = IntArray(0)
        var hasLines = false
        var slots: List<JvmSlot>? = null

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

    // Where a method keeps a variable, and for which part of its code.
    private class JvmSlot(val from: Long, val length: Int, val name: String, val signature: String, val slot: Int)

    private class JvmClass(val id: Long, val tag: Int, val signature: String) {
        var source: String? = null
        var map: SourceMap? = null
        var methods: List<JvmMethod> = emptyList()
        var hasSource = false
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
    private class Held(val thread: Long, val byEvent: Boolean, val condition: String? = null, val thrown: JdwpValue? = null, val caughtAt: JdwpLocation? = null)

    private var held: Held? = null
    private val nextHeld = ArrayDeque<Held>()
    private var pauses = 0
    private val looking = Mutex()

    // The button was pressed while a condition was checked.
    private var wantsPause = false

    // Classes that an expression named and the program does not have.
    private val missing = HashSet<String>()

    // What an expression made in the program: kept from its garbage collector until the program goes on.
    private val kept = ArrayList<Long>()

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
            askForExceptions()
            state = DebugState.Running
            onChange()
            for (events in jvm.events) handle(events)
        } catch (ended: JdwpClosed) {
            // As good as any other end.
        } finally {
            leave()
            held = null
            frames = emptyList()
            threads = emptyList()
            state = DebugState.Ended
            onChange()
        }
        true
    }

    /** Lets the program run on without a debugger. */
    // One more than is known: it may be stopping just now, and to go on without a stop does nothing.
    fun leave() = jvm.close((if (held == null) 0 else 1) + nextHeld.size + 1)

    // -----------------------------------------------------------------------------------------
    // Lines to stop at
    // -----------------------------------------------------------------------------------------

    /** Stops at [lines] (from 0) of each file, and at no others, from now on. */
    suspend fun stopAt(lines: Map<DebugFile, Set<Int>>) {
        wanted = lines
        imports.clear()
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
                        val all = loadedClasses(setOf(file.inPackage))
                        readSources(all)
                        for (loaded in all) place(now, loaded, want)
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

    // Those of [packages], `a.b`. All of the program's come for it, tens of thousands: one question for many packages.
    private suspend fun loadedClasses(packages: Set<String>): List<JvmClass> {
        val answer = jvm.command(1, 3)
        val found = ArrayList<JvmClass>()
        val folders = packages.mapTo(HashSet()) { it.replace('.', '/') }
        repeat(answer.int()) {
            val tag = answer.byte()
            val id = answer.typeId()
            val signature = answer.string()
            // Prepared: before that a class has no methods to ask for.
            if (answer.int() and PREPARED == 0) return@repeat
            if (signature.startsWith("L") && signature.substring(1).substringBeforeLast('/', "") in folders) found += classes.getOrPut(id) { JvmClass(id, tag, signature) }
        }
        return found
    }

    private suspend fun place(watched: Watched, loaded: JvmClass, lines: Set<Int>) {
        readSources(listOf(loaded))
        // Its lines are asked for only when they can be the file's: a package can have hundreds of classes.
        if (loaded.map == null && loaded.source != watched.file.name) return
        readMethods(loaded)
        readLines(loaded, loaded.methods)
        val folder = watched.file.inPackage.replace('.', '/')
        for (method in loaded.methods) for (i in method.lines.indices) {
            val at = loaded.placeOf(method.lines[i]) ?: continue
            if (at.name != watched.file.name || at.folder != folder) continue
            watched.classes[loaded.id] = loaded
            if (at.line - 1 !in lines) continue
            val location = JdwpLocation(loaded.tag, loaded.id, method.id, method.indexes[i])
            val request = jvm.command(15, 1) { byte(BREAKPOINT); byte(ALL); int(1); byte(7).location(location) }.int()
            stops[request] = Stop(watched.file, at.line - 1)
            watched.lines.getOrPut(at.line - 1) { ArrayList() } += request
        }
    }

    /**
     * Where to stop for exceptions: always where one ends its thread; with [all] at every one that
     * comes through the program's own code, also when something catches it, as a test's runner does.
     */
    suspend fun stopAtExceptions(all: Boolean) {
        if (allExceptions == all) return
        allExceptions = all
        if (exceptions == 0) return
        try {
            clear(EXCEPTION, exceptions)
            askForExceptions()
        } catch (ended: JdwpClosed) {
            // The next program hears of it as it starts.
        }
    }

    private suspend fun askForExceptions() {
        exceptions = jvm.command(15, 1) { byte(EXCEPTION); byte(ALL); int(1); byte(8).typeId(0).boolean(allExceptions).boolean(true) }.int()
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
        var condition: String? = null
        var thrown: JdwpValue? = null
        var caughtAt: JdwpLocation? = null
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
                    stops[request]?.let {
                        stop = at
                        condition = conditions[it.file]?.get(it.line)?.ifBlank { null }
                    }
                }
                SINGLE_STEP -> {
                    thread = reader.objectId()
                    val at = reader.location()
                    if (request == stepping?.request) stepped = at
                }
                EXCEPTION -> {
                    thread = reader.objectId()
                    reader.location()
                    val its = reader.value()
                    val at = reader.location()
                    if (request == exceptions && its.bits != lastThrown) {
                        thrown = its
                        caughtAt = at.takeIf { it.type != 0L }
                    }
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
        val at = stop
        val step = stepped
        when {
            at == null && step == null && thrown == null -> letGo(events.policy, thread)
            // It came by here for the debugger, which called one of its methods.
            here != null && invoking > 0 && thread == here.thread -> letGo(events.policy, thread)
            // Several threads can run into a line before all are held: one after the other.
            here != null -> nextHeld += Held(thread, true, condition.takeIf { step == null }, thrown, caughtAt)
            thrown != null -> hold(Held(thread, true, null, thrown, caughtAt))
            at != null && isSameStop(at, thread) && step == null -> letGo(events.policy, thread)
            step != null && !hasArrived(step, thread) -> if (at == null) letGo(events.policy, thread) else hold(Held(thread, true, condition))
            step == null && condition != null -> hold(Held(thread, true, condition))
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

    // With a condition or an exception that was caught it is looked at first whether it is worth a stop.
    private suspend fun hold(now: Held) {
        held = now
        pauses++
        tooSlow = false
        val pause = pauses
        // Looking around takes many questions; the program's events do not wait for them.
        scope?.launch {
            try {
                var said: String? = null
                if (now.condition != null) {
                    val isMet = try {
                        lookAt { Evaluator(Here(now.thread, 0)).isTrue(Expressions.parse(now.condition)) } ?: true
                    } catch (failure: ExpressionProblem) {
                        said = "“${now.condition}” cannot be checked: ${failure.message}"
                        true
                    }
                    if (held !== now) return@launch
                    if (!isMet && !wantsPause) return@launch goOn(now)
                }
                val calls = framesOf(now.thread)
                if (now.thrown != null) {
                    if (!wantsPause && !isOwnAffair(now, calls)) return@launch goOn(now)
                    lastThrown = now.thrown.bits
                    said = lookAt { describe(now.thrown) }
                }
                endStep()
                val names = threadsNow(now.thread)
                if (pause != pauses || held !== now) return@launch
                wantsPause = false
                note = said
                frames = calls
                threads = names
                thread = names.firstOrNull()
                state = DebugState.Paused
                onChange()
            } catch (ended: JdwpClosed) {
                // [run] tells of it.
            } catch (failure: JdwpException) {
                if (pause == pauses && held === now) {
                    endStep()
                    goOn(now)
                }
            }
        }
    }

    // Whether an exception comes through the program's own code before something catches it. Java and its
    // libraries throw and catch many among themselves.
    private suspend fun isOwnAffair(now: Held, calls: List<DebugFrame>): Boolean {
        val until = now.caughtAt ?: return true
        val own = calls.firstOrNull { it.isOwn }?.index ?: return false
        val all = rawFrames(now.thread, 0, calls.size)
        val catcher = all.indexOfFirst { (_, at) -> at.type == until.type && at.method == until.method }
        return catcher < 0 || own <= catcher
    }

    private suspend fun describe(thrown: JdwpValue): String {
        val on = classOfObject(thrown.bits)
        val message = call(thrown, on, "getMessage", "()Ljava/lang/String;")?.takeIf { it.bits != 0L }?.let { textOf(it.bits) }
        return if (message.isNullOrBlank()) readableClass(on.name) else "${readableClass(on.name)}: ${shortened(message.trim())}"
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
        val now = held?.takeIf { state == DebugState.Paused } ?: return
        endStep()
        goOn(now)
    }

    /** Goes on until the next line, by [how]. */
    suspend fun step(how: DebugStep) {
        val now = held?.takeIf { state == DebugState.Paused } ?: return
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
        // It is held once for each thread that ran into a line.
        val waiting = nextHeld.removeFirstOrNull()
        pauses++
        held = waiting
        note = null
        frames = emptyList()
        threads = emptyList()
        thread = null
        if (state != DebugState.Running) {
            state = DebugState.Running
            onChange()
        }
        val made = kept.toList()
        kept.clear()
        for (id in made) orNull { jvm.command(9, 8) { objectId(id) } }
        letGo(ALL, now.thread)
        if (waiting != null) hold(waiting)
    }

    /** Holds the program where it is, and looks at a thread that runs its own code. */
    suspend fun pause() {
        if (state != DebugState.Running) return
        if (held != null) {
            wantsPause = true
            return
        }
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
        readSources(listOf(on))
        readMethods(on)
        // Only its own: a class can have hundreds, and there is one of these for each call.
        return on.methods.firstOrNull { it.id == at.method }?.also { readLines(on, listOf(it)) }
    }

    // All at once, as below: each answer is a way there and back, to a phone a long one.
    private suspend fun readSources(of: List<JvmClass>) {
        val asked = of.filterNot { it.hasSource }.map { Triple(it, jvm.start(2, 7) { typeId(it.id) }, jvm.start(2, 12) { typeId(it.id) }) }
        for ((on, source, map) in asked) {
            on.source = orNull { source.await().string() }
            on.map = orNull { map.await().string() }?.let { SourceMap.parse(it) }
            on.hasSource = true
        }
    }

    private suspend fun readLines(on: JvmClass, of: List<JvmMethod>) {
        val tables = of.filterNot { it.hasLines }.map { method -> method to jvm.start(6, 1) { typeId(on.id); methodId(method.id) } }
        for ((method, answer) in tables) {
            val table = orNull { answer.await() }
            method.hasLines = true
            if (table == null) continue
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
        val shown = slotsAt(at, method)
        // All before the first text: asking an object for it runs the thread, which ends the frame's id.
        val values = if (shown.isEmpty()) emptyList() else orNull {
            val answer = jvm.command(16, 1) {
                objectId(thread); frameId(id); int(shown.size)
                for (each in shown) int(each.slot).byte(each.signature[0].code)
            }
            List(answer.int()) { answer.value() }
        }.orEmpty()
        val out = ArrayList<DebugValue>()
        held?.thrown?.let { out += show("exception", it) }
        if (self != null && self.bits != 0L) out += show("this", self)
        for ((i, value) in values.withIndex()) {
            if (pause != pauses) break
            out += show(readableName(shown[i].name), value)
        }
        // Of two that are called the same the inner one is meant.
        out.associateBy { it.name }.values.toList()
    } ?: emptyList()

    // The variables that a method has at [at], those of the program only, the inner ones last.
    private suspend fun slotsAt(at: JdwpLocation, method: JvmMethod): List<JvmSlot> {
        val all = method.slots ?: orNull { jvm.command(6, 2) { typeId(at.type); methodId(at.method) } }?.let { table ->
            table.int()
            List(table.int()) {
                val from = table.long()
                val name = table.string()
                val signature = table.string()
                JvmSlot(from, table.int(), name, signature, table.int())
            }
        }.orEmpty().also { method.slots = it }
        val copied = classOf(at.type).map?.isCopied(method.lineAt(at.index)) == true
        return all.filter { at.index >= it.from && at.index < it.from + it.length && it.name != "this" && isShown(it.name, copied) }.sortedBy { it.slot }
    }

    /**
     * What [text] is where [frame] is: a variable, a calculation, or what a function of the program
     * says; `name = value` changes a variable. Throws an [ExpressionProblem] that says why it has no value.
     */
    suspend fun evaluate(text: String, frame: DebugFrame): DebugValue {
        val expression = Expressions.parse(text)
        return lookAt {
            val thread = thread?.id ?: return@lookAt null
            // The variables are read once more afterwards, and an object that hung before may be asked again.
            tooSlow = false
            val value = Evaluator(Here(thread, frame.index)).evaluate(expression)
            show(text.trim(), value)
        } ?: throw ExpressionProblem("The program gave no answer")
    }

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
            val its = now.interfaces ?: orNull { jvm.command(2, 10) { typeId(now.id) } }?.let { answer -> List(answer.int()) { answer.typeId() } }.orEmpty().also { now.interfaces = it }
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
            if (on.signature.startsWith(CAPTURED)) return show(name, unwrapped(value))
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

    // A variable that a lambda changes is in an object of Kotlin's, which nobody wants to see.
    private suspend fun unwrapped(value: JdwpValue): JdwpValue {
        if (!value.isObject || value.bits == 0L) return value
        val on = classOfObject(value.bits)
        if (!on.signature.startsWith(CAPTURED)) return value
        val field = fieldsOf(on).firstOrNull { it.name == "element" } ?: return value
        return fieldOf(value, field)
    }

    private suspend fun fieldOf(value: JdwpValue, field: JvmField): JdwpValue =
        jvm.command(9, 2) { objectId(value.bits); int(1); fieldId(field.id) }.let { it.int(); it.value() }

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
    private var invocations = 0
    private var tooSlow = false

    // Has the held thread call a method of [value] that takes nothing; `null` when it cannot, or throws, or takes too long.
    private suspend fun call(value: JdwpValue, on: JvmClass, name: String, signature: String, declared: JvmClass? = null): JdwpValue? {
        val (owner, method) = (declared ?: on).let { start -> find(start, name, signature) } ?: return null
        val made = invoke { thread -> jvm.start(9, 6) { objectId(value.bits); objectId(thread); typeId(owner.id); methodId(method.id); int(0); int(SINGLE_THREADED) } }
        return made?.value?.takeIf { made.thrown.bits == 0L }
    }

    // What a method gave back, or threw.
    private class Invoked(val value: JdwpValue, val thrown: JdwpValue)

    private suspend fun invoke(patience: Long = PATIENCE, start: suspend (thread: Long) -> Deferred<JdwpReader>): Invoked? {
        val now = held ?: return null
        // Only a thread that stopped at an event can be asked, and one that hangs already not once more.
        if (!now.byEvent || tooSlow) return null
        invoking++
        invocations++
        val answer = try {
            start(now.thread)
        } catch (failure: Exception) {
            invoking--
            throw failure
        }
        var isDone = false
        answer.invokeOnCompletion { isDone = true }
        val came = try {
            withTimeoutOrNull(patience) { answer.await() }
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
        return Invoked(came.value(), came.value())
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

    // -----------------------------------------------------------------------------------------
    // Expressions
    // -----------------------------------------------------------------------------------------

    // The call number [frame] of [thread], for an [Evaluator].
    private inner class Here(private val thread: Long, private val frame: Int) : HeldProgram {
        private var known: Pair<Long, JdwpLocation>? = null
        private var knownSince = -1

        // Asked for again once a method ran in the thread, which made the frame's id another.
        private suspend fun frame(): Pair<Long, JdwpLocation> {
            known?.takeIf { knownSince == invocations }?.let { return it }
            val now = rawFrames(thread, frame, 1).firstOrNull() ?: throw ExpressionProblem("The program has gone on")
            known = now
            knownSince = invocations
            return now
        }

        private suspend fun currentClass(): JvmClass = classOf(frame().second.type)

        private suspend fun slots(): List<JvmSlot> = frame().second.let { at -> methodAt(at)?.let { slotsAt(at, it) }.orEmpty() }

        private suspend fun read(slot: JvmSlot): JdwpValue {
            val id = frame().first
            return jvm.command(16, 1) { objectId(thread); frameId(id); int(1); int(slot.slot).byte(slot.signature[0].code) }.let { it.int(); it.value() }
        }

        override suspend fun self(): JdwpValue? {
            // In an extension it is what stands before the dot.
            slots().lastOrNull { readableName(it.name).let { name -> name.startsWith("this@") && name != "this@outer" } }?.let { return read(it) }
            return owner()
        }

        private suspend fun owner(): JdwpValue? {
            val id = frame().first
            return orNull { jvm.command(16, 3) { objectId(thread); frameId(id) }.value() }?.takeIf { it.bits != 0L }
        }

        // `this`, and those around it whose members are seen without a name before them.
        private suspend fun selves(): List<JdwpValue> {
            val out = ArrayList<JdwpValue>()
            self()?.let { out += it }
            var its = owner()
            while (its != null && out.size < MOST_OUTER) {
                if (out.none { it.bits == its.bits }) out += its
                val value: JdwpValue = its
                val on = classOfObject(value.bits)
                its = fieldsOf(on).firstOrNull { it.name.startsWith("this\$") }?.let { fieldOf(value, it) }?.takeIf { it.bits != 0L }
            }
            return out
        }

        private suspend fun slotCalled(name: String): JvmSlot? = slots().lastOrNull { readableName(it.name) == name }

        override suspend fun named(name: String): JdwpValue? {
            slotCalled(name)?.let { return unwrapped(read(it)) }
            for (self in selves()) member(self, name)?.let { return it }
            for (type in classesAround()) memberOfType(type.id, name)?.let { return it }
            if (name == "exception") held?.thrown?.let { return it }
            return null
        }

        // The class of the code, those around it, and Kotlin's files of the same package.
        private suspend fun classesAround(): List<JvmClass> = surroundings ?: findAround().also { surroundings = it }

        private var surroundings: List<JvmClass>? = null

        private suspend fun findAround(): List<JvmClass> {
            val here = currentClass()
            val out = arrayListOf(here)
            var name = here.signature.removeSuffix(";")
            while ('$' in name.substringAfterLast('/')) {
                name = name.substringBeforeLast('$')
                classWith("$name;")?.let { out += it }
            }
            // What stands in the same file beside the class; its code may not have needed it yet.
            here.source?.takeIf { it.endsWith(".kt") && !here.isLibrary }?.let { file ->
                val path = (if (here.inPackage.isEmpty()) "" else here.inPackage.replace('.', '/') + "/") + file.removeSuffix(".kt").replaceFirstChar { it.uppercaseChar() } + "Kt"
                (classWith("L$path;") ?: load(path))?.let { type -> if (out.none { it.id == type.id }) out += type }
            }
            // A function or a property can be imported by its name, too.
            val packages = imported().map { it.target.substringBeforeLast('.', "") }.filter { it.isNotEmpty() && it.substringAfterLast('.')[0].isLowerCase() }
            val files = loadedClasses(packages.toSet() + here.inPackage).filter { it.signature.endsWith("Kt;") }
            val (near, far) = files.partition { it.inPackage == here.inPackage }
            for (each in near + far.filterNot { it.isLibrary }) if (out.none { it.id == each.id }) out += each
            return out
        }

        private suspend fun classWith(signature: String): JvmClass? {
            classes.values.firstOrNull { it.signature == signature }?.let { return it }
            val answer = jvm.command(1, 2) { string(signature) }
            if (answer.int() == 0) return null
            val tag = answer.byte()
            val id = answer.typeId()
            return classes.getOrPut(id) { JvmClass(id, tag, signature) }
        }

        override suspend fun typeCalled(name: String): Long? {
            val inside = name.replace('.', '$')
            var around = currentClass().signature.removeSuffix(";")
            while (true) {
                classWith("$around$$inside;")?.let { return it.id }
                if ('$' !in around.substringAfterLast('/')) break
                around = around.substringBeforeLast('$')
            }
            val places = listOf(around.substringBeforeLast('/', "").removePrefix("L"), "java/lang", "java/util", "kotlin")
            JAVA_NAMES[name]?.let { java -> classWith("Ljava/$java;")?.let { return it.id } }
            for (place in places) classWith(if (place.isEmpty()) "L$inside;" else "L$place/$inside;")?.let { return it.id }
            val named = imported()
            val outer = name.substringBefore('.')
            for (each in named) {
                if (each.alias == null && each.target.substringAfterLast('.') != outer || each.alias != null && each.alias != outer) continue
                val path = each.target.replace('.', '/') + inside.substring(outer.length)
                (classWith("L$path;") ?: load(path))?.let { return it.id }
            }
            // One of the program's own is meant before a library's.
            val answer = jvm.command(1, 3)
            val found = ArrayList<JvmClass>()
            repeat(answer.int()) {
                val tag = answer.byte()
                val id = answer.typeId()
                val signature = answer.string()
                answer.int()
                if (signature.endsWith("/$inside;") || signature.endsWith("$$inside;")) found += classes[id] ?: JvmClass(id, tag, signature)
            }
            found.minByOrNull { (if (it.isLibrary) 1000 else 0) + it.signature.length }?.let { return it.also { classes[it.id] = it }.id }
            around = currentClass().signature.removeSurrounding("L", ";")
            while (true) {
                load("$around$$inside")?.let { return it.id }
                if ('$' !in around.substringAfterLast('/')) break
                around = around.substringBeforeLast('$')
            }
            val all = named.filter { it.target.endsWith(".*") }.map { it.target.removeSuffix(".*").replace('.', '/') }
            for (place in places + all) load(if (place.isEmpty()) inside else "$place/$inside")?.let { return it.id }
            return null
        }

        private suspend fun imported(): List<ImportLine> {
            val file = frameAt(frame, frame().second).file ?: return emptyList()
            return imports.getOrPut(file) { importsOf(file) }
        }

        // Has the program load a class that its code has not needed yet, `a/b/C`.
        private suspend fun load(path: String): JvmClass? {
            if (path in missing) return null
            val loader = currentClass().id.let { here -> jvm.command(2, 2) { typeId(here) } }.objectId()
            val classes = classWith("Ljava/lang/Class;") ?: return null
            val name = string(path.replace('/', '.'))
            val forName = methodOf(classes, "forName", listOf(name, Evaluator.truth(true), JdwpValue('l'.code, loader)), true) ?: return null
            val made = invokedWith(null, forName) ?: return null
            if (made.thrown.bits != 0L || made.value.bits == 0L) {
                missing += path
                return null
            }
            val type = jvm.command(17, 1) { objectId(made.value.bits) }
            val tag = type.byte()
            val id = type.typeId()
            return this@JvmDebugger.classes.getOrPut(id) { JvmClass(id, tag, "L$path;") }
        }

        private suspend fun parentsOf(on: JvmClass): List<JvmClass> {
            val out = ArrayList<JvmClass>()
            suspend fun add(each: JvmClass) {
                if (out.any { it.id == each.id }) return
                out += each
                superOf(each)?.let { add(it) }
                isA(each, "")
                for (above in each.interfaces.orEmpty()) add(classOf(above))
            }
            add(on)
            return out
        }

        private suspend fun fieldCalled(on: JvmClass, isStatic: Boolean, matches: (JvmField) -> Boolean): Pair<JvmClass, JvmField>? {
            for (each in parentsOf(on)) fieldsOf(each).firstOrNull { (it.modifiers and STATIC != 0) == isStatic && matches(it) }?.let { return each to it }
            return null
        }

        override suspend fun member(of: JdwpValue, name: String): JdwpValue? {
            if (!of.isObject) return boxed(of).let { box -> if (box.isObject) member(box, name) else null }
            val on = classOfObject(of.bits)
            if (on.signature.startsWith("[")) {
                val length = jvm.command(13, 1) { objectId(of.bits) }.int()
                return when (name) {
                    "size", "length" -> Evaluator.int(length)
                    "lastIndex" -> Evaluator.int(length - 1)
                    else -> null
                }
            }
            // In a class of a library a field is its own affair: a map's `values` is null until somebody asks for them.
            if (!on.isLibrary) fieldCalled(on, false) { it.name == name }?.let { return unwrapped(fieldOf(of, it.second)) }
            val given = name.replaceFirstChar { it.uppercaseChar() }
            for (getter in listOf("get$given", "is$given", BARE[name] ?: name)) {
                // Without its brackets a function is not called, but where Kotlin or a record has a property of that name.
                if (getter == name && name !in BARE && !IS.containsMatchIn(name) && superOf(on)?.signature != "Ljava/lang/Record;") continue
                methodOf(on, getter, emptyList(), false)?.let { if (held?.byEvent == true) return invoked(of, it) }
            }
            fieldCalled(on, false) { readableName(it.name) == name }?.let { return unwrapped(fieldOf(of, it.second)) }
            // `8.px`: a property that a file adds to the type.
            for (type in classesAround()) for (getter in listOf("get$given", name).take(if (IS.containsMatchIn(name)) 2 else 1)) {
                methodOf(type, getter, listOf(of), true)?.let { return invoked(null, it) }
            }
            return extension("get$given", listOf(of))
        }

        override suspend fun memberOfType(type: Long, name: String): JdwpValue? {
            val on = classOf(type)
            fieldCalled(on, true) { it.name == name }?.let { return staticField(it) }
            val given = name.replaceFirstChar { it.uppercaseChar() }
            methodOf(on, "get$given", emptyList(), true)?.let { return invoked(null, it) }
            return objectOf(on)?.let { member(it, name) }
        }

        private suspend fun staticField(field: Pair<JvmClass, JvmField>): JdwpValue =
            jvm.command(2, 6) { typeId(field.first.id); int(1); fieldId(field.second.id) }.let { it.int(); it.value() }

        // Kotlin's `object` and `companion object`.
        private suspend fun objectOf(on: JvmClass): JdwpValue? =
            fieldsOf(on).firstOrNull { it.modifiers and STATIC != 0 && (it.name == "INSTANCE" || it.name == "Companion") }?.let { staticField(on to it) }?.takeIf { it.bits != 0L }

        override suspend fun call(of: JdwpValue?, name: String, arguments: List<JdwpValue>): JdwpValue {
            if (of == null) {
                for (self in selves()) methodOf(classOfObject(self.bits), name, arguments, false)?.let { return invoked(self, it) }
                for (type in classesAround()) {
                    methodOf(type, name, arguments, true)?.let { return invoked(null, it) }
                    objectOf(type)?.let { single -> methodOf(classOfObject(single.bits), name, arguments, false)?.let { return invoked(single, it) } }
                }
                typeCalled(name)?.let { type -> methodOf(classOf(type), "<init>", arguments, false)?.let { return invoked(null, it) } }
                extension(name, arguments)?.let { return it }
                for (self in selves()) withDefaults(classOfObject(self.bits), name, self, arguments)?.let { return invoked(null, it) }
                for (type in classesAround()) withDefaults(type, name, null, arguments)?.let { return invoked(null, it) }
                throw ExpressionProblem("${name}() with ${counted(arguments)} is not known here")
            }
            if (!of.isObject) converted(of, name)?.let { return it }
            val self = boxed(of)
            val on = classOfObject(self.bits)
            methodOf(on, name, arguments, false)?.let { return invoked(self, it) }
            for (type in classesAround()) methodOf(type, name, listOf(of) + arguments, true)?.let { return invoked(null, it) }
            extension(name, listOf(of) + arguments)?.let { return it }
            for (type in listOf(on) + classesAround() + facades()) withDefaults(type, name, self, arguments)?.let { return invoked(null, it) }
            // `list.size()` for who comes from Java, `text.length()` the other way round is there already.
            if (arguments.isEmpty()) member(of, name)?.let { return it }
            throw ExpressionProblem("${readableClass(on.name)} has no $name() with ${counted(arguments)}")
        }

        private fun counted(arguments: List<JdwpValue>) = when (arguments.size) {
            0 -> "no arguments"
            1 -> "such an argument"
            else -> "${arguments.size} such arguments"
        }

        private fun converted(of: JdwpValue, name: String): JdwpValue? {
            val tag = of.tag.toChar()
            if (tag == 'Z') return null
            val number = when (tag) {
                'D' -> Double.fromBits(of.bits)
                'F' -> Float.fromBits(of.bits.toInt()).toDouble()
                else -> null
            }
            return when (name) {
                "toInt" -> Evaluator.int(number?.toInt() ?: of.bits.toInt())
                "toLong" -> Evaluator.long(number?.toLong() ?: of.bits)
                "toDouble" -> Evaluator.double(number ?: of.bits.toDouble())
                "toFloat" -> Evaluator.float(number?.toFloat() ?: of.bits.toFloat())
                "toChar" -> JdwpValue('C'.code, (number?.toLong() ?: of.bits) and 0xFFFF)
                else -> null
            }
        }

        override suspend fun callOfType(type: Long, name: String, arguments: List<JdwpValue>): JdwpValue {
            val on = classOf(type)
            methodOf(on, name, arguments, true)?.let { return invoked(null, it) }
            objectOf(on)?.let { return call(it, name, arguments) }
            throw ExpressionProblem("${readableClass(on.name)} has no $name() with ${counted(arguments)}")
        }

        // One of the functions that Kotlin's library adds to Java's classes.
        private suspend fun extension(name: String, arguments: List<JdwpValue>): JdwpValue? {
            for (each in facades()) methodOf(each, name, arguments, true)?.let { return invoked(null, it) }
            return null
        }

        private suspend fun facades(): List<JvmClass> = FACADES.mapNotNull { classWith("L$it;") ?: load(it) }

        private inner class Chosen(val owner: JvmClass, val method: JvmMethod, val arguments: List<JdwpValue>, val cost: Int)

        // The method that a compiler would take for these arguments, with them as it wants them.
        private suspend fun methodOf(on: JvmClass, name: String, arguments: List<JdwpValue>, isStatic: Boolean): Chosen? =
            exactly(on, name, arguments, isStatic) ?: withMany(on, name, arguments, isStatic)

        // A method whose last parameter takes any number of arguments: `listOf(1, 2)`, `String.format("%s", x)`.
        private suspend fun withMany(on: JvmClass, name: String, arguments: List<JdwpValue>, isStatic: Boolean): Chosen? {
            for (owner in if (name == "<init>") listOf(on) else parentsOf(on)) for (method in owner.methods) {
                if (method.name != name || method.modifiers and VARARGS == 0 || method.modifiers and ABSTRACT != 0 || (method.modifiers and STATIC != 0) != isStatic) continue
                val wanted = parameters(method.signature)
                if (arguments.size < wanted.size - 1) continue
                val all = arguments.mapIndexed { i, each -> fit(each, wanted.getOrNull(i)?.takeIf { i < wanted.size - 1 } ?: wanted.last().substring(1))?.first ?: return@mapIndexed null }
                if (all.any { it == null }) continue
                val type = classWith(wanted.last()) ?: continue
                val many = all.drop(wanted.size - 1).map { checkNotNull(it) }
                val array = jvm.command(4, 1) { typeId(type.id); int(many.size) }.value()
                keep(array)
                if (many.isNotEmpty()) jvm.command(13, 3) { objectId(array.bits); int(0); int(many.size); for (each in many) untagged(each) }
                return Chosen(owner, method, all.take(wanted.size - 1).map { checkNotNull(it) } + array, 0)
            }
            return null
        }

        // A function of Kotlin's that is called without all of its arguments: the compiler makes a second one
        // for that, which takes a bit for each that is missing. [of] is its object, or what it extends.
        private suspend fun withDefaults(on: JvmClass, name: String, of: JdwpValue?, arguments: List<JdwpValue>): Chosen? {
            val given = listOfNotNull(of) + arguments
            for (owner in parentsOf(on)) {
                readMethods(owner)
                for (method in owner.methods) {
                    if (method.name != "$name\$default") continue
                    val wanted = parameters(method.signature)
                    val own = if (of == null) 0 else 1
                    val rest = wanted.size - own - 1
                    val count = rest - (rest + BITS) / (BITS + 1)
                    if (arguments.size >= count) continue
                    val fitting = given.mapIndexed { i, each -> fit(each, wanted[i])?.first }
                    if (fitting.any { it == null }) continue
                    val missing = (given.size until own + count).map { i -> wanted[i][0].let { if (it == 'L' || it == '[') Expressions.NULL else JdwpValue(it.code, 0) } }
                    val masks = List(rest - count) { word ->
                        var bits = 0
                        for (i in arguments.size until count) if (i / BITS == word) bits = bits or (1 shl i % BITS)
                        Evaluator.int(bits)
                    }
                    return Chosen(owner, method, fitting.map { checkNotNull(it) } + missing + masks + Expressions.NULL, 0)
                }
            }
            return null
        }

        private suspend fun exactly(on: JvmClass, name: String, arguments: List<JdwpValue>, isStatic: Boolean): Chosen? {
            var best: Chosen? = null
            for (owner in if (name == "<init>") listOf(on) else parentsOf(on)) {
                readMethods(owner)
                for (method in owner.methods) {
                    // `internal` functions have their module's name at the end.
                    if (method.name != name && !(method.name.startsWith("$name$") && !method.name.endsWith("\$default") && "lambda" !in method.name)) continue
                    if (method.modifiers and ABSTRACT != 0 || (method.modifiers and STATIC != 0) != isStatic) continue
                    val wanted = parameters(method.signature)
                    if (wanted.size != arguments.size) continue
                    var cost = if (method.modifiers and BRIDGE != 0) 1 else 0
                    val fitting = ArrayList<JdwpValue>()
                    for ((i, want) in wanted.withIndex()) {
                        val (value, price) = fit(arguments[i], want) ?: break
                        fitting += value
                        cost += price
                    }
                    if (fitting.size == wanted.size && cost < (best?.cost ?: Int.MAX_VALUE)) best = Chosen(owner, method, fitting, cost)
                }
                if (best != null && best.cost == 0) return best
            }
            return best
        }

        private fun parameters(signature: String): List<String> {
            val out = ArrayList<String>()
            var at = 1
            while (signature[at] != ')') {
                val start = at
                while (signature[at] == '[') at++
                at = if (signature[at] == 'L') signature.indexOf(';', at) + 1 else at + 1
                out += signature.substring(start, at)
            }
            return out
        }

        // [value] as something of the type [signature], and how far that is from what it was; null when it is none.
        private suspend fun fit(value: JdwpValue, signature: String): Pair<JdwpValue, Int>? {
            val tag = value.tag.toChar()
            val wanted = signature[0]
            if (!value.isObject) {
                if (tag == wanted) return value to 0
                if (wanted == 'L') {
                    val box = "Ljava/lang/${BOXES[tag] ?: return null};"
                    val cost = when (signature) {
                        box -> 3
                        "Ljava/lang/Number;" -> if (tag == 'C' || tag == 'Z') return null else 4
                        "Ljava/lang/Comparable;", "Ljava/io/Serializable;" -> 5
                        "Ljava/lang/Object;" -> 6
                        else -> return null
                    }
                    return boxed(value) to cost
                }
                if (tag in "ZFDC") return if (tag == 'F' && wanted == 'D') Evaluator.double(Float.fromBits(value.bits.toInt()).toDouble()) to 1 else null
                return when (wanted) {
                    'J' -> Evaluator.long(value.bits) to 1
                    'I' -> if (tag == 'J') null else Evaluator.int(value.bits.toInt()) to 1
                    'D' -> Evaluator.double(value.bits.toDouble()) to 2
                    'F' -> Evaluator.float(value.bits.toFloat()) to 2
                    'S' -> if (tag == 'I' && value.bits in Short.MIN_VALUE..Short.MAX_VALUE) JdwpValue('S'.code, value.bits) to 3 else null
                    'B' -> if (tag == 'I' && value.bits in Byte.MIN_VALUE..Byte.MAX_VALUE) JdwpValue('B'.code, value.bits) to 3 else null
                    else -> null
                }
            }
            if (wanted != 'L' && wanted != '[') return unboxed(value).takeIf { !it.isObject }?.let { fit(it, signature) }?.let { it.first to it.second + 1 }
            if (value.bits == 0L) return value to 1
            if (signature == "Ljava/lang/Object;") return value to 2
            val on = classOfObject(value.bits)
            if (signature == "[Ljava/lang/Object;" && on.signature.length > 2 && on.signature[0] == '[') return value to 1
            return if (isA(on, signature)) value to (if (on.signature == signature) 0 else 1) else null
        }

        private suspend fun invokedWith(of: JdwpValue?, chosen: Chosen): Invoked? {
            val owner = chosen.owner
            val isNew = chosen.method.name == "<init>"
            return invoke(LONG_PATIENCE) { thread ->
                val write: JdwpWriter.() -> Unit = {
                    if (of != null) objectId(of.bits)
                    if (of == null) typeId(owner.id)
                    objectId(thread)
                    if (of != null) typeId(owner.id)
                    methodId(chosen.method.id)
                    int(chosen.arguments.size)
                    for (each in chosen.arguments) value(each)
                    int(SINGLE_THREADED)
                }
                if (of != null) jvm.start(9, 6, write) else if (isNew) jvm.start(3, 4, write) else jvm.start(if (owner.tag == INTERFACE) 5 else 3, if (owner.tag == INTERFACE) 1 else 3, write)
            }
        }

        private suspend fun invoked(of: JdwpValue?, chosen: Chosen): JdwpValue {
            val said = if (chosen.method.name == "<init>") readableClass(chosen.owner.name) else chosen.method.name.removeSuffix("\$default")
            val made = invokedWith(of, chosen) ?: throw ExpressionProblem(
                if (tooSlow) "$said() takes too long" else "Functions can be called only where the program stopped at a line",
            )
            if (made.thrown.bits != 0L) throw ExpressionProblem("$said() throws ${describe(made.thrown)}")
            keep(made.value)
            return made.value
        }

        private suspend fun keep(value: JdwpValue) {
            if (!value.isObject || value.bits == 0L) return
            orNull { jvm.command(9, 7) { objectId(value.bits) } }
            kept += value.bits
        }

        private suspend fun boxed(value: JdwpValue): JdwpValue {
            val name = BOXES[value.tag.toChar()] ?: return value
            val on = classWith("Ljava/lang/$name;") ?: return value
            return methodOf(on, "valueOf", listOf(value), true)?.let { invoked(null, it) } ?: value
        }

        override suspend fun unboxed(value: JdwpValue): JdwpValue {
            if (!value.isObject || value.bits == 0L) return value
            val on = classOfObject(value.bits)
            val field = BOXED[on.signature] ?: return value
            return fieldsOf(on).firstOrNull { it.name == field }?.let { fieldOf(value, it) } ?: value
        }

        override suspend fun isA(value: JdwpValue, type: Long): Boolean {
            val signature = classOf(type).signature
            return if (value.isObject) isA(classOfObject(value.bits), signature) || signature == "Ljava/lang/Object;"
            else signature == "Ljava/lang/${BOXES[value.tag.toChar()]};" || signature == "Ljava/lang/Object;"
        }

        // The length of [of] when it is an array and has an element at [index].
        private suspend fun isElement(of: JdwpValue, index: Int): Boolean {
            if (!of.isObject || !classOfObject(of.bits).signature.startsWith("[")) return false
            val length = jvm.command(13, 1) { objectId(of.bits) }.int()
            if (index !in 0 until length) throw ExpressionProblem("There is no element $index, the size is $length")
            return true
        }

        override suspend fun element(of: JdwpValue, index: Int): JdwpValue? = if (isElement(of, index)) arrayValues(of.bits, index, 1).firstOrNull() else null

        override suspend fun textIn(value: JdwpValue): String? = if (value.tag.toChar() == 's' && value.bits != 0L) textOf(value.bits) else null

        override suspend fun string(text: String): JdwpValue = JdwpValue('s'.code, jvm.command(1, 11) { string(text) }.objectId()).also { keep(it) }

        override suspend fun said(value: JdwpValue): String {
            if (value.isObject && value.bits == 0L) return "null"
            textIn(value)?.let { return it }
            val plain = unboxed(value)
            if (!plain.isObject) return if (plain.tag.toChar() == 'C') plain.bits.toInt().toChar().toString() else show("", plain).text
            val on = classOfObject(plain.bits)
            return methodOf(on, "toString", emptyList(), false)?.let { textIn(invoked(plain, it)) } ?: readableClass(on.name)
        }

        override suspend fun typeOf(value: JdwpValue): String =
            if (value.isObject) readableClass(classOfObject(value.bits).name) else readableSignature(value.tag.toChar().toString())

        private suspend fun fitting(value: JdwpValue, signature: String): JdwpValue =
            fit(value, signature)?.first ?: throw ExpressionProblem("${said(value)} is no ${readableSignature(signature)}")

        override suspend fun setNamed(name: String, value: JdwpValue) {
            val slot = slotCalled(name)
            if (slot != null) {
                val before = read(slot)
                if (slot.signature.startsWith(CAPTURED)) return setMember(before, "element", value)
                val now = fitting(value, slot.signature)
                val id = frame().first
                jvm.command(16, 2) { objectId(thread); frameId(id); int(1); int(slot.slot).value(now) }
                return
            }
            for (self in selves()) if (member(self, name) != null) return setMember(self, name, value)
            for (type in classesAround()) if (memberOfType(type.id, name) != null) return setMemberOfType(type.id, name, value)
            throw ExpressionProblem("$name is not known here")
        }

        override suspend fun setMember(of: JdwpValue, name: String, value: JdwpValue) {
            val on = classOfObject(of.bits)
            val field = fieldCalled(on, false) { it.name == name } ?: fieldCalled(on, false) { readableName(it.name) == name && !it.name.endsWith("\$delegate") }
            if (field != null) {
                if (field.second.signature.startsWith(CAPTURED)) return setMember(fieldOf(of, field.second), "element", value)
                val now = fitting(value, field.second.signature)
                jvm.command(9, 3) { objectId(of.bits); int(1); fieldId(field.second.id); untagged(now) }
                return
            }
            val setter = methodOf(on, "set" + name.replaceFirstChar { it.uppercaseChar() }, listOf(value), false)
                ?: throw ExpressionProblem("$name of ${readableClass(on.name)} cannot be changed to ${said(value)}")
            invoked(of, setter)
        }

        override suspend fun setMemberOfType(type: Long, name: String, value: JdwpValue) {
            val on = classOf(type)
            val field = fieldCalled(on, true) { it.name == name }
            if (field == null) {
                val single = objectOf(on) ?: throw ExpressionProblem("${readableClass(on.name)} has no $name that can be changed")
                return setMember(single, name, value)
            }
            val now = fitting(value, field.second.signature)
            jvm.command(3, 2) { typeId(field.first.id); int(1); fieldId(field.second.id); untagged(now) }
        }

        override suspend fun setElement(of: JdwpValue, index: Int, value: JdwpValue) {
            val now = fitting(value, classOfObject(of.bits).signature.substring(1))
            jvm.command(13, 3) { objectId(of.bits); int(index); int(1); untagged(now) }
        }
    }

    internal companion object {
        const val INTERFACE = 2
        const val MOST_OUTER = 8
        const val VARARGS = 0x80

        // So many arguments share a number that says which of them are missing.
        const val BITS = 32
        const val SINGLE_STEP = 1
        const val BREAKPOINT = 2
        const val EXCEPTION = 4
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
        const val CAPTURED = "Lkotlin/jvm/internal/Ref$"

        const val MOST_FRAMES = 200
        const val PAGE = 100
        const val SHOWN_OF_ARRAY = 10
        const val LONGEST_TEXT = 300

        // How long an object may take to say what it is.
        const val PATIENCE = 1_000L

        // How long a function may take that somebody called on purpose.
        const val LONG_PATIENCE = 10_000L

        // The classes with Kotlin's own functions, which `text.isBlank()` and `list.first()` are.
        private val FACADES = listOf(
            "collections/CollectionsKt", "text/StringsKt", "collections/MapsKt", "collections/SetsKt", "collections/ArraysKt",
            "ranges/RangesKt", "comparisons/ComparisonsKt", "sequences/SequencesKt", "math/MathKt",
        ).map { "kotlin/$it" }

        // What Kotlin calls classes of Java's.
        private val JAVA_NAMES = mapOf(
            "Any" to "lang/Object", "Int" to "lang/Integer", "Char" to "lang/Character", "MutableList" to "util/List", "MutableMap" to "util/Map",
            "MutableSet" to "util/Set", "MutableCollection" to "util/Collection",
        )

        // Properties in Kotlin that are functions in Java's own classes.
        private val BARE = mapOf("size" to "size", "length" to "length", "name" to "name", "ordinal" to "ordinal", "values" to "values", "keys" to "keySet", "entries" to "entrySet")
        private val IS = Regex("^is[A-Z]")

        private val BOXES = mapOf('Z' to "Boolean", 'B' to "Byte", 'C' to "Character", 'S' to "Short", 'I' to "Integer", 'J' to "Long", 'F' to "Float", 'D' to "Double")

        private val LIBRARIES = listOf("Ljava/", "Ljavax/", "Ljdk/", "Lsun/", "Lcom/sun/", "Landroid/", "Landroidx/", "Ldalvik/", "Llibcore/", "Lcom/android/", "Lkotlin/", "Lkotlinx/", "Lscala/", "Lorg/junit/", "Lorg/gradle/", "Lworker/org/gradle/")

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
