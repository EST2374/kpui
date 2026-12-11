package dev.kpui.examples.apps

import java.io.File
import java.util.Properties

/**
 * A few named values an app keeps between runs (APPS-ROADMAP.md, U2): the notes' pinned notes,
 * the photo grid's columns, the calculator's history, the phone's last page. Values are short
 * strings; an app writes its own lists into them ([lines]). This is the plain half of K7 built
 * in the examples, until kpui has a store of its own (FEEDBACK.md, apps 50). On Android it is a
 * `SharedPreferences` file per app, on the desktop a [FileSettings] per app; the tests keep the
 * values in memory ([MemorySettings]).
 */
interface SettingsStore {
    /** The value saved under [key], or `null` if there is none. */
    operator fun get(key: String): String?

    /** Saves [value] under [key]; `null` removes it. */
    operator fun set(key: String, value: String?)
}

/** The lines saved under [key] by [setLines], without empty ones; none when nothing is saved. */
fun SettingsStore.lines(key: String): List<String> =
    this[key]?.split('\n')?.filter { it.isNotEmpty() } ?: emptyList()

/** Saves [lines] under [key], one per line; no lines remove the key. A line must not hold `\n`. */
fun SettingsStore.setLines(key: String, lines: Collection<String>) {
    this[key] = lines.joinToString("\n").ifEmpty { null }
}

/** A [SettingsStore] in memory, for the tests and the desktop's previews. */
class MemorySettings(values: Map<String, String> = emptyMap()) : SettingsStore {
    private val values = values.toMutableMap()

    override fun get(key: String): String? = values[key]

    override fun set(key: String, value: String?) {
        if (value == null) values.remove(key) else values[key] = value
    }
}

/**
 * A [SettingsStore] in a properties file, for the desktop: read once, and written whole on
 * every change (a few values, changed by a tap or a key, not per frame). The file is written
 * beside itself and moved into place, so a program that ends while writing leaves the last
 * complete file. One that cannot be read counts as empty.
 */
class FileSettings(private val file: File) : SettingsStore {
    private val values = Properties().apply {
        if (file.isFile) runCatching { file.inputStream().use { load(it) } }
    }

    override fun get(key: String): String? = values.getProperty(key)

    override fun set(key: String, value: String?) {
        if (value == get(key)) return
        if (value == null) values.remove(key) else values.setProperty(key, value)
        file.parentFile?.mkdirs()
        val next = File(file.path + ".new")
        next.outputStream().use { values.store(it, null) }
        if (!next.renameTo(file)) {
            // Windows does not replace a file by renaming onto it.
            file.delete()
            next.renameTo(file)
        }
    }

    companion object {
        /**
         * The settings of the app [name] in the user's configuration folder:
         * `$XDG_CONFIG_HOME/kpui-examples/name.properties`, `~/.config` without it.
         */
        fun forApp(name: String): FileSettings {
            val config = System.getenv("XDG_CONFIG_HOME")?.takeIf { it.isNotEmpty() }
                ?: File(System.getProperty("user.home"), ".config").path
            return FileSettings(File(File(config, "kpui-examples"), "$name.properties"))
        }
    }
}
