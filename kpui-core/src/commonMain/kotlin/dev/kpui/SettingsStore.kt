package dev.kpui

import kotlin.concurrent.Volatile

/**
 * A few named values an app keeps between runs: a choice in its settings, the columns of a
 * grid, the page it was on, a short history. Values are strings, read and written by key, with
 * typed calls for numbers, switches and lists on top ([int], [boolean], [lines], ...). Get one
 * from [Kpui.settings]:
 *
 * ```
 * val columns = Kpui.settings.int("columns") ?: 3
 * Kpui.settings["columns"] = 4
 * ```
 *
 * In an entity, [Entity.saved] keeps a `state` property in the settings without any of this,
 * and follows what another screen writes there. Anything else that shows a value can follow it
 * with [observe].
 *
 * The values are read once, on first use, and every change is written at once (in the
 * background where the platform can): settings change by a tap or a key, not in every frame.
 * Where they are kept is the [SettingsHost]'s business ([Kpui.settingsHost]): Android's
 * `SharedPreferences`, a properties file on the desktop (`FileSettingsHost` in `dev.kpui.desktop`
 * and, for native programs, in `dev.kpui.native`), or memory. Secrets such as an access token belong in [Kpui.secrets] instead, which encrypts them.
 *
 * Safe from any thread. A key or value may hold any character, line breaks included.
 *
 * @property name which of the app's stores this is: Android's preferences file, the desktop's
 *   `name.properties`. [DEFAULT] for [Kpui.settings].
 */
class SettingsStore(val name: String, private val host: SettingsHost) {
    private val lock = ThreadLock()
    private var values: HashMap<String, String>? = null

    // Who follows which key. Replaced under the lock, never changed in place, so that a change
    // runs the list it found while another thread adds to it.
    @Volatile private var observers: Map<String, List<(String?) -> Unit>> = emptyMap()

    private inline fun <T> withValues(block: (HashMap<String, String>) -> T): T = lock.locked {
        @OptIn(ExperimentalKpuiApi::class)
        val loaded = values ?: HashMap(host.read(name)).also { values = it }
        block(loaded)
    }

    /** The value saved under [key], or `null` if there is none. */
    operator fun get(key: String): String? = withValues { it[key] }

    /** Saves [value] under [key]; `null` removes the key. */
    operator fun set(key: String, value: String?) {
        if (put(key, value)) tell(key)
    }

    /**
     * Saves [value] without telling the observers; whether that changed anything. Written while
     * the lock is held, so two threads' writes reach the host in the order the values were set.
     * Hosts write fast (Android's apply goes on in the background).
     */
    internal fun put(key: String, value: String?): Boolean = withValues {
        val old = if (value == null) it.remove(key) else it.put(key, value)
        @OptIn(ExperimentalKpuiApi::class)
        if (old != value) host.write(name, key, value)
        old != value
    }

    /** Runs [key]'s observers with its value of now. Outside the lock: one may read the store, or write it. */
    internal fun tell(key: String) {
        val followers = observers[key] ?: return
        val value = get(key)
        followers.forEach { it(value) }
    }

    /**
     * Takes over what the host has now, where somebody else wrote there (another process of the
     * app), and tells the observers of each key that changed. A store nobody read yet has nothing
     * to correct and stays unread.
     */
    internal fun refresh() {
        val changed = lock.locked {
            val known = values ?: return@locked emptyList()
            @OptIn(ExperimentalKpuiApi::class)
            val now = host.read(name)
            val keys = (known.keys + now.keys).filter { known[it] != now[it] }
            known.clear()
            known.putAll(now)
            keys
        }
        for (key in changed) tell(key)
    }

    /**
     * Runs [onChange] with the new value (`null` once it is removed) whenever the value under
     * [key] changes through this store, so that a screen keeps up with a setting another one
     * changed. It runs on the thread that made the change, once the value is written; writing
     * the value that is already there runs nothing. [Kpui.settings], and `Kpui.settings(name)` for
     * each name, are one store for the whole app, so every screen that uses them hears the others.
     *
     * Cancel the [Subscription] to stop; [Entity.own] ends it with the entity. An entity's
     * [Entity.saved] properties follow their key this way by themselves.
     *
     * ```
     * Kpui.settings.observe("units") { units -> model.units = units ?: "metric" }
     * ```
     */
    fun observe(key: String, onChange: (String?) -> Unit): Subscription {
        lock.locked { observers = observers + (key to (observers[key].orEmpty() + onChange)) }
        return Subscription {
            lock.locked {
                val rest = withoutFirst(observers[key].orEmpty(), onChange)
                observers = if (rest.isEmpty()) observers - key else observers + (key to rest)
            }
        }
    }

    /** Saves the number [value] under [key]. */
    operator fun set(key: String, value: Int) = set(key, value.toString())

    /** Saves the number [value] under [key]. */
    operator fun set(key: String, value: Long) = set(key, value.toString())

    /** Saves the number [value] under [key]. */
    operator fun set(key: String, value: Float) = set(key, value.toString())

    /** Saves the number [value] under [key]. */
    operator fun set(key: String, value: Double) = set(key, value.toString())

    /** Saves the switch [value] under [key]. */
    operator fun set(key: String, value: Boolean) = set(key, value.toString())

    /** Removes [key] and its value. */
    fun remove(key: String) = set(key, null as String?)

    /** Whether a value is saved under [key]. */
    operator fun contains(key: String): Boolean = withValues { key in it }

    /** The keys that have a value, in no particular order. */
    val keys: Set<String> get() = withValues { it.keys.toSet() }

    /** The whole number under [key], or `null` if there is none or it is not one. */
    fun int(key: String): Int? = get(key)?.toIntOrNull()

    /** The whole number under [key], or `null` if there is none or it is not one. */
    fun long(key: String): Long? = get(key)?.toLongOrNull()

    /** The number under [key], or `null` if there is none or it is not one. */
    fun float(key: String): Float? = get(key)?.toFloatOrNull()

    /** The number under [key], or `null` if there is none or it is not one. */
    fun double(key: String): Double? = get(key)?.toDoubleOrNull()

    /** The switch under [key] (`true` or `false`), or `null` if there is none or it is neither. */
    fun boolean(key: String): Boolean? = when (get(key)) {
        "true" -> true
        "false" -> false
        else -> null
    }

    /**
     * The list saved under [key] by [setLines], in its order; empty when nothing is saved. Empty
     * entries are kept.
     */
    fun lines(key: String): List<String> = get(key)?.let(::decodeLines) ?: emptyList()

    /** Saves [lines] under [key] in their order; an empty list removes the key. Any text may be an entry. */
    fun setLines(key: String, lines: Collection<String>) {
        set(key, if (lines.isEmpty()) null else encodeLines(lines))
    }

    override fun toString(): String = "SettingsStore($name)"

    companion object {
        /** The name of [Kpui.settings], the store an app uses when it needs only one. */
        const val DEFAULT = "settings"

        /**
         * A store kept in memory with [values] at the start, for tests and previews: hand it to
         * a model that takes its settings as an argument.
         */
        @OptIn(ExperimentalKpuiApi::class)
        fun inMemory(values: Map<String, String> = emptyMap(), name: String = DEFAULT): SettingsStore =
            SettingsStore(name, MemorySettingsHost().apply { for ((key, value) in values) write(name, key, value) })
    }
}

/**
 * Where [SettingsStore] are kept: Android's `SharedPreferences` (`dev.kpui.android.AndroidSettingsHost`),
 * the desktop's properties files (`dev.kpui.desktop.FileSettingsHost`), or memory
 * ([MemorySettingsHost]). Hosts are called on any thread.
 */
@ExperimentalKpuiApi
interface SettingsHost {
    /** Every value of the store [name]; empty if it has none yet or cannot be read. */
    fun read(name: String): Map<String, String>

    /** Saves [value] under [key] in the store [name]; `null` removes the key. */
    fun write(name: String, key: String, value: String?)
}

/**
 * A [SettingsHost] that keeps the values in memory, so they last until the process ends: for
 * tests, and for a program that installed no host (the desktops, native or on the JVM, and the browser).
 */
@ExperimentalKpuiApi
class MemorySettingsHost : SettingsHost {
    private val lock = ThreadLock()
    private val stores = HashMap<String, HashMap<String, String>>()

    override fun read(name: String): Map<String, String> = lock.locked { stores[name]?.toMap() ?: emptyMap() }

    override fun write(name: String, key: String, value: String?) = lock.locked {
        val store = stores.getOrPut(name) { HashMap() }
        if (value == null) store.remove(key) else store[key] = value
        Unit
    }
}

/** The host of a platform that knows one without being told: Android's preferences. */
@ExperimentalKpuiApi
internal expect fun platformSettingsHost(): SettingsHost?

// Lists are written with a backslash escape so an entry may hold a line break, and an empty
// list differs from a list of one empty entry only by having no key at all.
internal fun encodeLines(lines: Collection<String>): String = buildString {
    lines.forEachIndexed { index, line ->
        if (index > 0) append('\n')
        for (char in line) when (char) {
            '\\' -> append("\\\\")
            '\n' -> append("\\n")
            else -> append(char)
        }
    }
}

internal fun decodeLines(text: String): List<String> {
    val lines = ArrayList<String>()
    val line = StringBuilder()
    var escaped = false
    for (char in text) {
        when {
            escaped -> {
                line.append(if (char == 'n') '\n' else char)
                escaped = false
            }
            char == '\\' -> escaped = true
            char == '\n' -> {
                lines.add(line.toString())
                line.clear()
            }
            else -> line.append(char)
        }
    }
    lines.add(line.toString())
    return lines
}
