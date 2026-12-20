package dev.kpui

/**
 * A small store of plain values by key: what a window or a model keeps while the platform
 * drops it and makes it again. On Android that is an activity's recreation (a configuration
 * change it does not handle itself) and the process ending in the background, after which the
 * system starts the app where the user left it; [Window.saveState] fills one, and the host keeps
 * it as text ([encode]) until [Window.restoreState] gets it back.
 *
 * It holds only what survives as text: strings, numbers, booleans, lists of strings and nested
 * stores. What lives in a database or a file is not kept here; a screen is kept as the key it
 * is found by (a conversation's id, a folder's path), and the model loads it again.
 */
class SavedState {
    // Kept in the order of insertion, so that the same state always encodes the same.
    private val values = LinkedHashMap<String, Any>()

    /** The keys that hold a value. */
    val keys: Set<String> get() = values.keys

    /** Whether no key holds a value. */
    val isEmpty: Boolean get() = values.isEmpty()

    /** Stores [value] under [key], in place of what was there. */
    fun putString(key: String, value: String) { values[key] = value }

    /** Stores [value] under [key], in place of what was there. */
    fun putInt(key: String, value: Int) { values[key] = value }

    /** Stores [value] under [key], in place of what was there. */
    fun putLong(key: String, value: Long) { values[key] = value }

    /** Stores [value] under [key], in place of what was there. */
    fun putFloat(key: String, value: Float) { values[key] = value }

    /** Stores [value] under [key], in place of what was there. */
    fun putBoolean(key: String, value: Boolean) { values[key] = value }

    /** Stores [value], a copy of it, under [key], in place of what was there. */
    fun putStrings(key: String, value: List<String>) { values[key] = value.toList() }

    /** Stores [value] under [key], in place of what was there. */
    fun putState(key: String, value: SavedState) { values[key] = value }

    /** The string under [key]; `null` when there is none, or something else. */
    fun getString(key: String): String? = values[key] as? String

    /** The number under [key]; `null` when there is none, or something else. */
    fun getInt(key: String): Int? = values[key] as? Int

    /** The number under [key]; `null` when there is none, or something else. */
    fun getLong(key: String): Long? = values[key] as? Long

    /** The number under [key]; `null` when there is none, or something else. */
    fun getFloat(key: String): Float? = values[key] as? Float

    /** The value under [key]; `null` when there is none, or something else. */
    fun getBoolean(key: String): Boolean? = values[key] as? Boolean

    /** The strings under [key]; `null` when there are none, or something else. */
    @Suppress("UNCHECKED_CAST")
    fun getStrings(key: String): List<String>? = values[key] as? List<String>

    /** The store under [key]; `null` when there is none, or something else. */
    fun getState(key: String): SavedState? = values[key] as? SavedState

    /** Removes what is stored under [key]. */
    fun remove(key: String) { values.remove(key) }

    /**
     * This store as text, which [decode] turns back into an equal store. The text has no
     * line breaks of its own; strings in it are kept as they are, so it is as private as they.
     */
    fun encode(): String = StringBuilder(VERSION).also { write(it) }.toString()

    private fun write(out: StringBuilder) {
        out.append(values.size).append(';')
        for ((key, value) in values) {
            writeString(out, key)
            when (value) {
                is String -> { out.append('s'); writeString(out, value) }
                is Int -> out.append('i').append(value).append(';')
                is Long -> out.append('l').append(value).append(';')
                is Float -> out.append('f').append(value.toRawBits()).append(';')
                is Boolean -> out.append(if (value) "b1" else "b0")
                is List<*> -> {
                    out.append('a').append(value.size).append(';')
                    for (item in value) writeString(out, item as String)
                }
                is SavedState -> { out.append('m'); value.write(out) }
            }
        }
    }

    override fun equals(other: Any?): Boolean = other is SavedState && other.values == values

    override fun hashCode(): Int = values.hashCode()

    override fun toString(): String = "SavedState$values"

    /** Reading [encode]'s text. */
    companion object {
        // Written before the encoding, so that a later one can tell an older text and read it,
        // or ignore it.
        private const val VERSION = "1:"

        /**
         * The store that [encode] wrote as [text]; `null` when the text is not one, such as one
         * cut short, so that a host starts afresh instead of failing.
         */
        fun decode(text: String): SavedState? {
            if (!text.startsWith(VERSION)) return null
            val reader = Reader(text, VERSION.length)
            return try {
                val state = reader.state()
                if (reader.at == text.length) state else null
            } catch (_: IllegalArgumentException) {
                null
            } catch (_: IndexOutOfBoundsException) {
                null
            }
        }

        private fun writeString(out: StringBuilder, value: String) {
            out.append(value.length).append(':').append(value)
        }
    }

    // A cursor over encoded text; each read moves it past what it read. Throws on anything
    // that is not as encode writes it.
    private class Reader(val text: String, var at: Int) {
        fun state(): SavedState {
            val state = SavedState()
            val count = number(';').toInt()
            require(count >= 0)
            repeat(count) {
                val key = string()
                val type = text[at++]
                state.values[key] = when (type) {
                    's' -> string()
                    'i' -> number(';').toInt()
                    'l' -> number(';')
                    'f' -> Float.fromBits(number(';').toInt())
                    'b' -> when (text[at++]) {
                        '1' -> true
                        '0' -> false
                        else -> throw IllegalArgumentException("Not a boolean")
                    }
                    'a' -> {
                        val size = number(';').toInt()
                        require(size >= 0)
                        List(size) { string() }
                    }
                    'm' -> state()
                    else -> throw IllegalArgumentException("Unknown type $type")
                }
            }
            return state
        }

        fun string(): String {
            val length = number(':').toInt()
            require(length >= 0 && at + length <= text.length)
            return text.substring(at, at + length).also { at += length }
        }

        fun number(end: Char): Long {
            val stop = text.indexOf(end, at)
            require(stop > at)
            val value = text.substring(at, stop).toLongOrNull() ?: throw IllegalArgumentException("Not a number")
            at = stop + 1
            return value
        }
    }
}

/**
 * Something that keeps part of itself across the platform dropping its window: [save] writes
 * into the store what [restore] needs to put it back. Registered with [Window.keepState] under
 * a key of its own; `Nav.saver` in kpui-components is one for a stack of screens.
 */
interface StateSaver {
    /** Writes what [restore] needs into [into], which is empty. */
    fun save(into: SavedState)

    /**
     * Puts back what [save] wrote into [from]. Called on the UI thread, before the window
     * draws its first frame where the host can arrange that (on Android, before the first
     * frame after the activity was made again), or when the saver is registered after that.
     */
    fun restore(from: SavedState)
}
