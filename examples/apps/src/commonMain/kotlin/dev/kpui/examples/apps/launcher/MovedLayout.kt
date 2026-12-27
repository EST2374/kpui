package dev.kpui.examples.apps.launcher

import dev.kpui.examples.apps.Moving

/** The kpui apps that are released on their own, by the screen the test build has for each. */
private val RELEASED = mapOf(
    "dev.kpui.examples.android.CalculatorActivity" to "dev.kpui.calculator",
    "dev.kpui.examples.android.ClockActivity" to "dev.kpui.clock",
    "dev.kpui.examples.android.GalleryActivity" to "dev.kpui.photos",
    "dev.kpui.examples.android.CalendarActivity" to "dev.kpui.calendar",
    "dev.kpui.examples.android.MapsActivity" to "dev.kpui.maps",
    "dev.kpui.examples.android.NotesActivity" to "dev.kpui.notes",
)

/** A layout for the released launcher: its [text], and what of the old one is [left] to do by hand. */
class MovedLayout(val text: String, val left: String?)

/**
 * The test build's layout [text] for the released launcher (UPDATES-ROADMAP.md, R4), or `null`
 * if it cannot be read. The icons of the test build's apps become those of the released apps
 * that are [installed]; the others stay, the test build is still there. Widgets and pinned
 * shortcuts belong to the launcher Android gave them to, so they leave their places free.
 */
fun movedLayout(text: String?, installed: (String) -> Boolean): MovedLayout? {
    val layout = LauncherLayout.parse(text) ?: return null
    val names = RELEASED.mapNotNull { (screen, app) ->
        ("${Moving.TEST_BUILD}/$screen" to "$app/$screen").takeIf { installed(it.second) }
    }.toMap()
    fun name(id: String) = names[id] ?: id
    fun isPin(id: String) = id.startsWith(LauncherModel.PIN)
    val pages = layout.pages?.map { page -> page.map { id -> id?.takeUnless(::isPin)?.let(::name) } }
    val moved = layout.copy(
        dock = layout.dock.filterNot(::isPin).map(::name),
        pages = pages,
        widgets = layout.widgets?.filterKeys { it == LauncherModel.CLOCK },
        folders = layout.folders.map { folder -> folder.copy(apps = folder.apps.filterNot(::isPin).map(::name)) },
        launches = layout.launches.filterKeys { !isPin(it) }.mapKeys { name(it.key) },
        drawer = layout.drawer.map(::name),
        drawerFolders = layout.drawerFolders.map { folder -> folder.copy(apps = folder.apps.map(::name)) },
        settings = layout.settings.mapValues { (key, value) ->
            if (key == LauncherSettings.HIDDEN_APPS) value.split(',').joinToString(",", transform = ::name) else value
        },
        // A picture of the user's own stays with the launcher that kept it.
        looks = layout.looks.mapKeys { name(it.key) }
            .mapValues { (_, look) -> if (look.icon?.pack == null) look.copy(icon = null) else look }
            .filterValues { it != AppLook() },
        kids = layout.kids.copy(apps = layout.kids.apps.map(::name)),
        choices = layout.choices.mapValues { name(it.value) },
    )
    val widgets = layout.widgets.orEmpty().keys.count { it != LauncherModel.CLOCK }
    val places = layout.dock + layout.pages.orEmpty().flatten().filterNotNull() + layout.folders.flatMap { it.apps }
    val pins = places.filter(::isPin).distinct().size
    return MovedLayout(moved.write(), left(widgets, pins))
}

private fun left(widgets: Int, pins: Int): String? {
    val missing = listOfNotNull(
        "$widgets ${if (widgets == 1) "widget" else "widgets"}".takeIf { widgets > 0 },
        "$pins pinned ${if (pins == 1) "shortcut" else "shortcuts"}".takeIf { pins > 0 },
    )
    if (missing.isEmpty()) return null
    val one = widgets + pins == 1
    val again = if (one) "has to be added again; its place is free." else "have to be added again; their places are free."
    return "Your home screen is here now. Android ties widgets and shortcuts to one launcher: " +
        "${missing.joinToString(" and ")} $again"
}
