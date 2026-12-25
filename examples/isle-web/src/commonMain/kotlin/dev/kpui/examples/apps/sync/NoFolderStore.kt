package dev.kpui.examples.apps.sync

/** What calendar files need of the store in folders, which is the JVM's: a colour as it stands in a file. */
internal object FolderStore {
    fun hex(color: Int): String = "#" + (color and 0xFFFFFF).toString(16).padStart(6, '0').uppercase()
    fun color(text: String?): Int? = text?.trim()?.takeIf { it.length >= 7 && it[0] == '#' }?.substring(1, 7)?.toIntOrNull(16)
}
