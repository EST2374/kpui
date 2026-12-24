package dev.kpui.examples.apps.toolbox

import dev.kpui.*
import dev.kpui.examples.apps.reasonOf

/** The sections of the toolbox: the apps of a phone, and the tools of someone who writes them. */
enum class ToolboxGroup(val title: String) {
    Apps("Apps"),
    Tools("Tools"),
}

/**
 * One program the toolbox starts: [id] is what its host knows it by (`--app=` on the desktop),
 * [name] and [about] what its tile says. A search finds it by those and by [keywords], the
 * words someone may think of instead.
 */
class ToolboxApp(
    val id: String,
    val name: String,
    val about: String,
    val group: ToolboxGroup,
    val icon: AppIcon,
    val keywords: List<String> = emptyList(),
)

/** The example apps and tools, in the order the toolbox shows them. */
object ToolboxApps {
    val all: List<ToolboxApp> = listOf(
        ToolboxApp("chat", "Chat", "A messenger, with made-up conversations", ToolboxGroup.Apps, ToolboxIcons.Chat, listOf("messenger")),
        ToolboxApp("messages", "Messages", "SMS and chats, made up here", ToolboxGroup.Apps, ToolboxIcons.Messages, listOf("sms", "texts")),
        ToolboxApp("phone", "Phone", "Dial pad, calls and contacts, made up here", ToolboxGroup.Apps, ToolboxIcons.Phone, listOf("contacts", "calls", "dialer")),
        ToolboxApp("music", "Music", "A player with a made-up library", ToolboxGroup.Apps, ToolboxIcons.Music, listOf("player", "songs")),
        ToolboxApp("photos", "Photos", "The pictures of your Pictures folder", ToolboxGroup.Apps, ToolboxIcons.Photos, listOf("pictures", "images", "album")),
        ToolboxApp("camera", "Camera", "Photo and video, with a made-up camera", ToolboxGroup.Apps, ToolboxIcons.Camera, listOf("video")),
        ToolboxApp("notes", "Notes", "Notes in Markdown, with made-up ones", ToolboxGroup.Apps, ToolboxIcons.Notes, listOf("markdown", "tasks")),
        ToolboxApp("files", "Files", "A file manager on a made-up storage", ToolboxGroup.Apps, ToolboxIcons.Files, listOf("folders", "explorer")),
        ToolboxApp("calculator", "Calculator", "Basic, scientific and programmer keys, units", ToolboxGroup.Apps, ToolboxIcons.Calculator, listOf("converter", "math")),
        ToolboxApp("clock", "Clock", "Alarms, world clock, stopwatch and timer", ToolboxGroup.Apps, ToolboxIcons.Clock, listOf("alarm", "time")),
        ToolboxApp("calendar", "Calendar", "Month, week, day and list, with made-up events", ToolboxGroup.Apps, ToolboxIcons.Calendar, listOf("events", "reminders", "dates")),
        ToolboxApp("health", "Health", "Steps, screen time and water, with a made-up day", ToolboxGroup.Apps, ToolboxIcons.Health, listOf("steps", "pedometer", "walk", "fitness", "screen time", "sleep")),
        ToolboxApp("weather", "Weather", "The forecast of Open-Meteo, with warnings", ToolboxGroup.Apps, ToolboxIcons.Weather, listOf("forecast", "rain")),
        ToolboxApp("maps", "Maps", "OpenStreetMap with search and routes", ToolboxGroup.Apps, ToolboxIcons.Maps, listOf("osm", "route", "navigation")),
        ToolboxApp("pdf", "PDF reader", "Pages, zoom and search in a made-up document", ToolboxGroup.Apps, ToolboxIcons.Pdf, listOf("document", "reader")),
        ToolboxApp("settings", "Settings", "The settings of a made-up phone", ToolboxGroup.Apps, ToolboxIcons.Settings, listOf("preferences")),
        ToolboxApp("launcher", "Launcher", "A phone's home screen with made-up apps", ToolboxGroup.Apps, ToolboxIcons.Launcher, listOf("home screen")),
        ToolboxApp("editor", "Editor", "The code editor, on a folder you pick", ToolboxGroup.Tools, ToolboxIcons.Editor, listOf("ide", "code")),
        ToolboxApp("logs", "Logs", "A log viewer, on a made-up service log", ToolboxGroup.Tools, ToolboxIcons.Logs, listOf("logcat", "viewer")),
        ToolboxApp("database", "Database", "An SQLite client, on made-up tables", ToolboxGroup.Tools, ToolboxIcons.Database, listOf("sqlite", "sql", "tables")),
        ToolboxApp("viewer", "Animation viewer", "Models from Blender, Lottie, GIF and WebP", ToolboxGroup.Tools, ToolboxIcons.Viewer, listOf("gltf", "glb", "3d", "lottie", "blender")),
        ToolboxApp("gallery", "Gallery", "Every component of kpui on one page", ToolboxGroup.Tools, ToolboxIcons.Gallery, listOf("components", "demo", "widgets")),
    )
}

/**
 * What starts the programs: the desktop opens a window for each. It tells the model what is
 * open with [ToolboxModel.opened] and [ToolboxModel.closed]; a start that fails throws, and the
 * toolbox says so.
 */
fun interface ToolboxHost {
    fun open(app: ToolboxApp)
}

/**
 * The toolbox: every example app and tool on one page, found by typing and started with a
 * click. It keeps no settings; what is [running] is what its [host] reported. The model
 * outlives its page: a host that closes the page's window while apps run and opens it again
 * later shows the same model ([reset]), and the apps' dots are there.
 */
class ToolboxModel(
    private val host: ToolboxHost,
    val apps: List<ToolboxApp> = ToolboxApps.all,
) : Entity() {
    /** What the search field holds. */
    var query: String by state("")

    /** How many windows of each app are open, by [ToolboxApp.id]; an app without one is missing. */
    var running: Map<String, Int> by state(emptyMap())
        private set

    /** Why the last start failed, in a sentence; `null` once another start worked or it was read. */
    var failure: String? by state(null)

    /**
     * The apps the search leaves: those in which every word typed starts a word of the name,
     * of the line about it or of its keywords. Those whose name starts with the first word
     * come first.
     */
    val shown: List<ToolboxApp>
        get() {
            val typed = words(query)
            if (typed.isEmpty()) return apps
            val hits = apps.filter { app ->
                val known = words(app.name) + words(app.about) + app.keywords.flatMap(::words)
                typed.all { word -> known.any { it.startsWith(word) } }
            }
            return hits.sortedBy { if (it.name.lowercase().startsWith(typed[0])) 0 else 1 }
        }

    /** The apps of [group] the search leaves. */
    fun shown(group: ToolboxGroup): List<ToolboxApp> = shown.filter { it.group == group }

    /** Whether a window of [app] is open. */
    fun isRunning(app: ToolboxApp): Boolean = (running[app.id] ?: 0) > 0

    /** Starts [app], or brings its window to the front: which of the two is the host's to say. */
    fun open(app: ToolboxApp) {
        failure = try {
            host.open(app)
            null
        } catch (e: Exception) {
            "${app.name} did not start. ${reasonOf(e)}"
        }
    }

    /** Starts the first app the search leaves: what Enter does in the search field. */
    fun openFirst() {
        shown.firstOrNull()?.let(::open)
    }

    /**
     * The page is shown anew, in a window opened after the last one was closed: the search is
     * empty and a failure that nobody read is forgotten. What is [running] stays, since the
     * apps went on without the page.
     */
    fun reset() {
        query = ""
        failure = null
    }

    /** The host opened a window of the app [id]. */
    fun opened(id: String) {
        running = running + (id to (running[id] ?: 0) + 1)
    }

    /** A window of the app [id] was closed. */
    fun closed(id: String) {
        val left = (running[id] ?: 0) - 1
        running = if (left > 0) running + (id to left) else running - id
    }

    /** [text] in lower case, cut at everything that is neither a letter nor a digit. */
    private fun words(text: String): List<String> =
        text.lowercase().split(Regex("[^\\p{L}\\p{N}]+")).filter { it.isNotEmpty() }
}
