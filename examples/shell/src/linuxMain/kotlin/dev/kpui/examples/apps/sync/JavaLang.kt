package dev.kpui.examples.apps.sync

/** Of the calendars' store, which reads and writes with the JVM's files, how it writes colours. */
internal object FolderStore {
    /** `#RRGGBB`, or `null`. */
    fun color(text: String?): Int? = text?.trim()?.takeIf { it.length >= 7 && it[0] == '#' }?.substring(1, 7)?.toIntOrNull(16)
}
