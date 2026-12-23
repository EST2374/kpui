package dev.kpui.shell

/**
 * The application a .desktop file describes (freedesktop.org's Desktop Entry Specification), or
 * null for one that is no application or wants no place in a launcher.
 */
fun parseDesktopEntry(text: String): App? {
    val entry = HashMap<String, String>()
    var inside = false
    for (raw in text.lineSequence()) {
        val line = raw.trim()
        if (line.startsWith("[")) inside = line == "[Desktop Entry]"
        else if (inside && '=' in line && !line.startsWith("#")) entry[line.substringBefore('=').trim()] = line.substringAfter('=').trim()
    }
    if (entry["Type"] != "Application" || entry["NoDisplay"] == "true" || entry["Hidden"] == "true") return null
    // A program for a terminal needs one around it, which this prototype does not choose.
    if (entry["Terminal"] == "true") return null
    val name = entry["Name"]?.takeIf { it.isNotEmpty() } ?: return null
    // The field codes stand for files and names a launcher has none of; %% is a percent sign.
    val command = entry["Exec"]?.replace(Regex("%(.)")) { if (it.groupValues[1] == "%") "%" else "" }?.trim()
    if (command.isNullOrEmpty()) return null
    val category = entry["Categories"].orEmpty().split(';').firstNotNullOfOrNull { CATEGORIES[it] } ?: "Other"
    return App(name, entry["Comment"].orEmpty(), command, entry["Icon"].orEmpty(), category, windowClass = entry["StartupWMClass"].orEmpty())
}

/** The specification's main categories, under names for people. */
private val CATEGORIES = mapOf(
    "AudioVideo" to "Media", "Audio" to "Media", "Video" to "Media", "Development" to "Development", "Education" to "Learning",
    "Science" to "Learning", "Game" to "Games", "Graphics" to "Graphics", "Network" to "Internet", "Office" to "Office",
    "Settings" to "System", "System" to "System", "Utility" to "Tools",
)
