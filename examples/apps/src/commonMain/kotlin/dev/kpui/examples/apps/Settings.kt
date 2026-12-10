package dev.kpui.examples.apps

/**
 * A few named values an app keeps between runs (APPS-ROADMAP.md, U2): the notes' pinned notes,
 * later the photo grid's columns or the phone's default SIM. Values are short strings; an app
 * writes its own lists into them. This is the plain half of K7 built in the examples, until
 * kpui has a store of its own (FEEDBACK.md, apps 50). On Android it is a `SharedPreferences`
 * file per app; the desktop and the tests keep the values in memory.
 */
interface SettingsStore {
    /** The value saved under [key], or `null` if there is none. */
    operator fun get(key: String): String?

    /** Saves [value] under [key]; `null` removes it. */
    operator fun set(key: String, value: String?)
}

/** A [SettingsStore] in memory, for the desktop and the tests. */
class MemorySettings(values: Map<String, String> = emptyMap()) : SettingsStore {
    private val values = values.toMutableMap()

    override fun get(key: String): String? = values[key]

    override fun set(key: String, value: String?) {
        if (value == null) values.remove(key) else values[key] = value
    }
}
