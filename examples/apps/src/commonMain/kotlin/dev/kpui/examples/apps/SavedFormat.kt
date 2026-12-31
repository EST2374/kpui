package dev.kpui.examples.apps

import dev.kpui.SettingsStore

/**
 * Which version of an app's settings a [SettingsStore] holds, so that a later version of the app
 * can tell what it finds there (UPDATES-ROADMAP.md, R5). The version is a value of its own in the
 * store, beside the others; one without it was written before there was any, which is version 1.
 *
 * Raise the number of an app when what one of its keys holds changes its meaning, tell [open] how
 * to get there, and give `FormatsTest` a fixture. A new key needs none of that: who does not know
 * it leaves it alone.
 */
object SavedFormat {
    /** What the notes keep in the store `notes`: which are pinned, the colours, how a note opens. */
    const val NOTES = 1

    /** What the calendar keeps in the store `calendar`: its page, the calendars shown, rings, birthdays, holidays. */
    const val CALENDAR = 1

    /** What the maps keep in the store `maps`: saved places, routes and the journey, the servers, where the map was. */
    const val MAPS = 1

    /** The key the version is under. */
    const val KEY = "format"

    private const val KEPT = "kept."

    /**
     * Has to run before anything reads or writes [settings]; when they are of [version], it does
     * nothing more than say so in them. Older ones are changed by [migrate], a version at a time
     * from the one it is given. They, and those of a later version of the app or without a readable
     * version, are kept as they are first, once each, as a text under `kept.v7` or
     * `kept.unreadable`: this version of the app then writes over what it may not understand.
     */
    fun open(settings: SettingsStore, version: Int, migrate: (from: Int) -> Unit = {}) {
        val said = settings[KEY]
        val saved = if (said == null) 1 else said.toIntOrNull()?.takeIf { it > 0 }
        if (saved != version && settings.keys.isNotEmpty()) {
            keep(settings, if (saved == null) "unreadable" else "v$saved")
            if (saved != null) for (from in saved until version) migrate(from)
        }
        if (said != version.toString()) settings[KEY] = version
    }

    // The whole store as the text the move from the test build uses, which [MoveFile] reads again.
    private fun keep(settings: SettingsStore, name: String) {
        if (KEPT + name in settings) return
        val values = settings.keys.filter { !it.startsWith(KEPT) }.mapNotNull { key -> settings[key]?.let { key to it } }.toMap()
        settings[KEPT + name] = MoveFile.write(mapOf(settings.name to values))
    }
}
