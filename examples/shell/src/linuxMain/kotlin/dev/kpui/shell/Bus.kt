package dev.kpui.shell

import dev.kpui.shell.sdbus.*
import kotlinx.cinterop.*
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import platform.posix.*

/** A value sent in a D-Bus variant, with the signature that says what it is. */
internal class Variant(val signature: String, val value: Any?)

/** What came over the bus: a call to answer or a signal. [ticket] is what [BusListener.answer] knows a call by. */
internal class BusMessage(val sender: String, val path: String, val iface: String, val member: String, val args: List<Any?>, val ticket: Long = 0)

private typealias Raw = CPointer<cnames.structs.sd_bus_message>
private typealias RawBus = CPointer<cnames.structs.sd_bus>

/**
 * A D-Bus connection for calls. What it reads becomes plain values: strings, `Int` for whole
 * numbers up to 32 bits and `Long` for larger or unsigned ones, `Double`, `Boolean`, lists,
 * maps, `ByteArray` for bytes, a variant's content for the variant. A file descriptor is an `Int`
 * and the caller's to close.
 */
internal class Bus(private val system: Boolean) {
    private var bus: RawBus? = null
    // One connection serves one thread at a time.
    private val lock = Mutex()

    /** The answer's values, or null if the call failed. Blocks its thread until then. */
    suspend fun call(
        name: String, path: String, iface: String, member: String, signature: String = "", vararg args: Any?,
        seconds: Int = 5, onError: (String) -> Unit = {},
    ): List<Any?>? = lock.withLock {
        // A bus that ended, and maybe started again, shows only once its connection is read.
        bus?.let { if (!alive(it)) { sd_bus_flush_close_unref(it); bus = null } }
        val open = bus ?: openBus(system)?.also { bus = it } ?: return@withLock null
        busCall(open, name, path, iface, member, signature, args, seconds, onError)
    }

    suspend fun properties(name: String, path: String, iface: String): Map<*, *>? =
        call(name, path, PROPERTIES, "GetAll", "s", iface)?.firstOrNull() as? Map<*, *>

    suspend fun set(name: String, path: String, iface: String, property: String, signature: String, value: Any, onError: (String) -> Unit = {}) =
        call(name, path, PROPERTIES, "Set", "ssv", iface, property, Variant(signature, value), onError = onError)

    companion object {
        const val PROPERTIES = "org.freedesktop.DBus.Properties"

        /** A call on a connection of its own, for one that takes long and must not hold up the others. */
        fun callAlone(system: Boolean, name: String, path: String, iface: String, member: String, seconds: Int, onError: (String) -> Unit): List<Any?>? {
            val bus = openBus(system) ?: return null
            try {
                return busCall(bus, name, path, iface, member, "", emptyArray(), seconds, onError)
            } finally {
                sd_bus_flush_close_unref(bus)
            }
        }
    }
}

/**
 * A D-Bus connection that listens: to signals, and to calls under the names it owns. [run] keeps
 * its thread, and connects again should the bus end; [emit], [tell], [answer] and [refuse] may be
 * called from any.
 */
internal class BusListener(
    private val system: Boolean,
    private val names: List<String>,
    private val rules: List<String>,
    /** Answers a call with a signature and values, [LATER] to do so with [answer] or [refuse], or null for one that is none of ours. */
    private val onCall: (BusMessage) -> Pair<String, List<Any?>>? = { null },
    /** The bus is another than before: nobody on it knows what was said on the old one. */
    private val onReconnect: () -> Unit = {},
    /** It is on the bus, for the first time or again. */
    private val onConnect: () -> Unit = {},
    private val onSignal: (BusMessage) -> Unit,
) {
    /** What is to be sent, by the thread of [run]. */
    private val outbox = Channel<(RawBus) -> Unit>(Channel.UNLIMITED)
    /** The calls that wait for their answer; only that thread's. */
    private val waiting = HashMap<Long, Raw>()
    private var tickets = 0L
    private val wake = IntArray(2).also { ends -> ends.usePinned { pipe(it.addressOf(0)) } }

    fun emit(path: String, iface: String, member: String, signature: String, vararg args: Any?) = post { bus ->
        send(signature, args.asList()) { sd_bus_message_new_signal(bus, it, path, iface, member) }
    }

    /** Calls a method whose answer nobody waits for. */
    fun tell(name: String, path: String, iface: String, member: String, signature: String, vararg args: Any?) = post { bus ->
        send(signature, args.asList(), bus) { sd_bus_message_new_method_call(bus, it, name, path, iface, member) }
    }

    /** Answers the call [ticket], unless its bus ended meanwhile. */
    fun answer(ticket: Long, signature: String = "", vararg args: Any?) = post {
        val call = waiting.remove(ticket) ?: return@post
        send(signature, args.asList()) { sd_bus_message_new_method_return(call, it) }
        sd_bus_message_unref(call)
    }

    /** Answers the call [ticket] with the error of the name [error]. */
    fun refuse(ticket: Long, error: String, text: String) = post {
        val call = waiting.remove(ticket) ?: return@post
        memScoped {
            val about = alloc<sd_bus_error>()
            about.name = error.cstr.ptr
            about.message = text.cstr.ptr
            about._need_free = 0
            send("", emptyList()) { sd_bus_message_new_method_error(call, it, about.ptr) }
        }
        sd_bus_message_unref(call)
    }

    /** Whoever made the call [ticket] does not wait any longer. */
    fun drop(ticket: Long) = post { waiting.remove(ticket)?.let { sd_bus_message_unref(it) } }

    private fun post(action: (RawBus) -> Unit) {
        outbox.trySend(action)
        byteArrayOf(1).usePinned { write(wake[1], it.addressOf(0), 1.convert()) }
    }

    fun run() {
        var before = false
        while (true) {
            val bus = openBus(system)
            if (bus != null) {
                if (before) onReconnect()
                before = true
                follow(bus)
            }
            // Asleep in the kernel, which wakes nobody else, until whoever keeps the bus has it back.
            sleep(2u)
        }
    }

    /** Listens until [bus] ends. */
    private fun follow(bus: RawBus) {
        val self = StableRef.create(this)
        sd_bus_add_filter(bus, null, staticCFunction(::received), self.asCPointer())
        // Queued behind whoever owns a name now, so it comes to us once that program ends.
        for (name in names) sd_bus_request_name(bus, name, QUEUE)
        for (rule in rules) busCall(bus, DBUS, "/org/freedesktop/DBus", DBUS, "AddMatch", "s", arrayOf(rule), 5) {}
        onConnect()
        while (true) {
            while (true) (outbox.tryReceive().getOrNull() ?: break)(bus)
            var processed: Int
            do processed = sd_bus_process(bus, null) while (processed > 0)
            // Without a connection there is nothing to wait for below, and it would be waited for without end.
            if (processed < 0 || sd_bus_is_open(bus) <= 0) break
            sd_bus_flush(bus)
            memScoped {
                val fds = allocArray<pollfd>(2)
                fds[0].fd = sd_bus_get_fd(bus)
                fds[1].fd = wake[0]
                for (i in 0..1) fds[i].events = POLLIN.convert()
                poll(fds, 2.convert(), -1)
                if (fds[1].revents.toInt() != 0) ByteArray(64).usePinned { read(wake[0], it.addressOf(0), 64.convert()) }
            }
        }
        for (call in waiting.values) sd_bus_message_unref(call)
        waiting.clear()
        sd_bus_flush_close_unref(bus)
        self.dispose()
    }

    /** Sends the message [make] makes, on its own bus or on [bus], with [values] in it. */
    private fun send(signature: String, values: List<Any?>, bus: RawBus? = null, make: (CPointer<CPointerVar<cnames.structs.sd_bus_message>>) -> Int) = memScoped {
        val message = allocPointerTo<cnames.structs.sd_bus_message>()
        if (make(message.ptr) < 0) return@memScoped
        write(message.value!!, signature, values)
        sd_bus_send(bus, message.value, null)
        sd_bus_message_unref(message.value)
    }

    /** 1 for a call that is answered; 0 leaves the message to sd-bus, which refuses calls nobody takes. */
    fun handle(raw: Raw): Int = memScoped {
        val type = alloc<UByteVar>()
        sd_bus_message_get_type(raw, type.ptr)
        if (type.value.toInt() != CALL && type.value.toInt() != SIGNAL) return 0
        val ticket = ++tickets
        val message = BusMessage(
            sd_bus_message_get_sender(raw)?.toKString().orEmpty(), sd_bus_message_get_path(raw)?.toKString().orEmpty(),
            sd_bus_message_get_interface(raw)?.toKString().orEmpty(), sd_bus_message_get_member(raw)?.toKString().orEmpty(), readAll(raw), ticket,
        )
        if (type.value.toInt() == SIGNAL) { onSignal(message); return 0 }
        val answer = onCall(message) ?: return 0
        if (answer === LATER) waiting[ticket] = sd_bus_message_ref(raw)!!
        else send(answer.first, answer.second) { sd_bus_message_new_method_return(raw, it) }
        1
    }

    companion object {
        /** Says that a call is answered once somebody decided. */
        val LATER: Pair<String, List<Any?>> = "" to ArrayList()

        private const val DBUS = "org.freedesktop.DBus"
        private const val QUEUE: ULong = 4u
        private const val CALL = 1
        private const val SIGNAL = 4
    }
}

private fun received(message: Raw?, userdata: COpaquePointer?, error: CPointer<sd_bus_error>?): Int = try {
    userdata!!.asStableRef<BusListener>().get().handle(message!!)
} catch (_: Exception) {
    // A malformed message from some program must not end the shell.
    0
}

private fun openBus(system: Boolean): RawBus? = memScoped {
    val bus = allocPointerTo<cnames.structs.sd_bus>()
    val result = if (system) sd_bus_open_system(bus.ptr) else sd_bus_open_user(bus.ptr)
    if (result < 0) null else bus.value
}

private fun alive(bus: RawBus): Boolean {
    var processed: Int
    do processed = sd_bus_process(bus, null) while (processed > 0)
    return processed == 0 && sd_bus_is_open(bus) > 0
}

private fun busCall(
    bus: RawBus, name: String, path: String, iface: String, member: String, signature: String, args: Array<out Any?>,
    seconds: Int, onError: (String) -> Unit,
): List<Any?>? = memScoped {
    val message = allocPointerTo<cnames.structs.sd_bus_message>()
    // Refuses paths and names that are none, such as a broken program's.
    if (sd_bus_message_new_method_call(bus, message.ptr, name, path, iface, member) < 0) return null
    write(message.value!!, signature, args.asList())
    val error = alloc<sd_bus_error>()
    memset(error.ptr, 0, sizeOf<sd_bus_error>().convert())
    val reply = allocPointerTo<cnames.structs.sd_bus_message>()
    val result = sd_bus_call(bus, message.value, seconds.toULong() * 1_000_000uL, error.ptr, reply.ptr)
    sd_bus_message_unref(message.value)
    if (result < 0) {
        onError(error.message?.toKString() ?: "No answer")
        sd_bus_error_free(error.ptr)
        return null
    }
    readAll(reply.value!!).also { sd_bus_message_unref(reply.value) }
}

// ---------------------------------------------------------------------------------------------
// Values
// ---------------------------------------------------------------------------------------------

private fun code(char: Char): Byte = char.code.toByte()

private fun readAll(message: Raw): List<Any?> = memScoped {
    val values = ArrayList<Any?>()
    val type = alloc<ByteVar>()
    val contents = allocPointerTo<ByteVar>()
    while (sd_bus_message_peek_type(message, type.ptr, contents.ptr) > 0) {
        values.add(readValue(message, type.value.toInt().toChar(), contents.value?.toKString().orEmpty()))
    }
    values
}

private fun readValue(message: Raw, type: Char, contents: String): Any? = memScoped {
    when (type) {
        'a' -> {
            if (contents == "y") {
                val bytes = alloc<COpaquePointerVar>()
                val size = alloc<size_tVar>()
                check(sd_bus_message_read_array(message, code('y'), bytes.ptr, size.ptr) >= 0)
                return bytes.value?.readBytes(size.value.toInt()) ?: ByteArray(0)
            }
            val items = inside(message, type, contents)
            if (contents.startsWith("{")) items.associate { (it as List<*>)[0] to it[1] } else items
        }
        'r', 'e' -> inside(message, type, contents)
        'v' -> inside(message, type, contents).firstOrNull()
        else -> {
            // The largest a basic value takes.
            val place = alloc<LongVar>()
            place.value = 0
            check(sd_bus_message_read_basic(message, code(type), place.ptr) >= 0)
            when (type) {
                'y' -> place.reinterpret<UByteVar>().value.toInt()
                'b' -> place.reinterpret<IntVar>().value != 0
                'n' -> place.reinterpret<ShortVar>().value.toInt()
                'q' -> place.reinterpret<UShortVar>().value.toInt()
                'i' -> place.reinterpret<IntVar>().value
                'u' -> place.reinterpret<UIntVar>().value.toLong()
                'x', 't' -> place.value
                'd' -> place.reinterpret<DoubleVar>().value
                // The message's own is closed with it.
                'h' -> fcntl(place.reinterpret<IntVar>().value, F_DUPFD_CLOEXEC, 3)
                's', 'o', 'g' -> place.reinterpret<CPointerVar<ByteVar>>().value?.toKString().orEmpty()
                else -> null
            }
        }
    }
}

private fun inside(message: Raw, type: Char, contents: String): List<Any?> {
    check(sd_bus_message_enter_container(message, code(type), contents) >= 0)
    return readAll(message).also { sd_bus_message_exit_container(message) }
}

private fun write(message: Raw, signature: String, values: List<Any?>) {
    var at = 0
    for (value in values) {
        val end = endOfType(signature, at)
        writeValue(message, signature.substring(at, end), value)
        at = end
    }
}

/** Where the complete type that begins at [start] ends. */
private fun endOfType(signature: String, start: Int): Int {
    var at = start
    while (signature[at] == 'a') at++
    if (signature[at] != '(' && signature[at] != '{') return at + 1
    var depth = 0
    do { if (signature[at] in "({") depth++ else if (signature[at] in ")}") depth--; at++ } while (depth > 0)
    return at
}

private fun writeValue(message: Raw, type: String, value: Any?): Unit = memScoped {
    fun container(kind: Char, contents: String, block: () -> Unit) {
        sd_bus_message_open_container(message, code(kind), contents)
        block()
        sd_bus_message_close_container(message)
    }
    val kind = type[0]
    when (kind) {
        'a' -> container('a', type.drop(1)) {
            val item = type.drop(1)
            if (value is Map<*, *>) for ((key, content) in value) container('e', item.substring(1, item.length - 1)) { write(message, item.substring(1, item.length - 1), listOf(key, content)) }
            else for (each in value as List<*>) writeValue(message, item, each)
        }
        '(' -> container('r', type.substring(1, type.length - 1)) { write(message, type.substring(1, type.length - 1), value as List<*>) }
        'v' -> { value as Variant; container('v', value.signature) { writeValue(message, value.signature, value.value) } }
        's', 'o', 'g' -> sd_bus_message_append_basic(message, code(kind), (value as String).cstr.ptr)
        'd' -> sd_bus_message_append_basic(message, code(kind), alloc<DoubleVar> { this.value = value as Double }.ptr)
        'x', 't' -> sd_bus_message_append_basic(message, code(kind), alloc<LongVar> { this.value = (value as Number).toLong() }.ptr)
        else -> {
            val number = if (value is Boolean) (if (value) 1 else 0) else (value as Number).toInt()
            // Little-endian: the smaller types find their bytes at the same place.
            sd_bus_message_append_basic(message, code(kind), alloc<IntVar> { this.value = number }.ptr)
        }
    }
}
