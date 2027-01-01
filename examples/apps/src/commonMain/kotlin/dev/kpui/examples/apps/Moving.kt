package dev.kpui.examples.apps

import dev.kpui.*
import dev.kpui.examples.apps.notes.NotesModel

/**
 * The way from the kpui test build, one APK with every app inside, to the apps of their own
 * (UPDATES-ROADMAP.md, R4). They have other ids, so they start empty and cannot read what the
 * test build saved. It writes the settings of all of them, the notes and the calendars from the web
 * into one file ([export]), and each released app takes its part out of that file on request ([take]).
 *
 * The host calls [start] once. An app shows the offer with [moving] at the top of its first
 * screen, the launcher in its settings; it is there only while the test build is installed, so
 * nobody else ever sees it. Photos, contacts, messages and the
 * phone's calendars are Android's and need no moving; what is on a kpui server comes back with the account.
 */
object Moving : Entity() {
    /** What the platform does for the move. */
    interface Host {
        /** Everything saved in the store [name], with the types it was saved with. */
        fun read(name: String): Map<String, Any>

        /** Puts [values] in place of what the store [name] holds; they are on the disk when it returns. */
        fun replace(name: String, values: Map<String, Any>)

        /** What the app of the store [name] keeps in files beside it, or `null` for one that has none. */
        fun files(name: String): MovedFiles? = null

        /** The test build's launcher layout [text] for the released launcher; only the launcher's host has to know. */
        fun layout(text: String?, installed: (id: String) -> Boolean): MovedLayout? = null

        /** The launcher's layout [text] without the kids mode's PIN, which the file does not get. */
        fun layoutWithoutPin(text: String): String

        /** Whether the app or the screen with the id [id] (`package` or `package/activity`) is installed. */
        fun installed(id: String): Boolean

        /** Asks the user where to put a file named [name] and writes [text] there; `false` if they cancelled. */
        suspend fun save(window: Window, name: String, text: String): Boolean

        /** Starts the app afresh, so that everything it read when it started is read again. */
        fun restart()
    }

    /** The test build's application id. */
    const val TEST_BUILD = "dev.kpui.examples.gallery"

    /** The stores that move: what the apps that are released so far keep. */
    val STORES = listOf("launcher", "calculator", "clock", "gallery", "calendar", "maps", "notes")

    // Where this app keeps how far it is with the move.
    private const val STATE = "moving"
    private const val DONE = "done"
    private const val NOTE = "note"

    // Where in the export the files of an app are, beside its store.
    private fun filesOf(store: String) = "$store-files"

    private var host: Host? = null
    private var store: String? = null

    /** Whether this is the test build, which [export]s. */
    var exports: Boolean by state(false)
        private set

    /** Whether to offer [take]: the test build is installed and the user has not answered yet. */
    var offered: Boolean by state(false)
        private set

    /** What is left to do by hand after a move, until it is closed. */
    var note: String? by state(null)
        private set

    /** Whether what the app has now stays beside what [take] brings, as the notes do. */
    val adds: Boolean get() = store == "notes"

    /** Why the last [take] or [export] did not work. */
    var problem: String? by state(null)
        private set

    /** Whether [export] wrote its file. */
    var exported: Boolean by state(false)
        private set

    /** For the app that keeps its settings in [store], one of the [STORES], or for the test build (`null`). */
    fun start(host: Host, store: String?) {
        this.host = host
        this.store = store
        exports = store == null
        val state = if (store == null) emptyMap() else host.read(STATE)
        offered = store != null && DONE !in state && host.installed(TEST_BUILD)
        note = state[NOTE] as? String
        problem = null
        exported = false
    }

    /** Forgets the host, for the tests: the object outlives each of them. */
    internal fun reset() {
        release()
        host = null
        store = null
        exports = false
        offered = false
        note = null
        problem = null
        exported = false
    }

    /** Writes the settings of every app into a file where the user says. */
    fun export(window: Window) {
        val host = host ?: return
        problem = null
        exported = false
        launch {
            try {
                val stores = STORES.associateWith { forFile(host, it, host.read(it)) } + STORES.associate { filesOf(it) to host.files(it)?.read().orEmpty() }
                val text = MoveFile.write(stores.filterValues { it.isNotEmpty() })
                exported = host.save(window, "kpui-test-build.txt", text)
            } catch (e: Exception) {
                problem = "The file could not be written. ${reasonOf(e)}"
            }
        }
    }

    /** What of the [values] in [store] goes into the file: all but what is secret, since the file is not protected. */
    private fun forFile(host: Host, store: String, values: Map<String, Any>): Map<String, Any> {
        val layout = values["layout"] as? String
        return if (store == "launcher" && layout != null) values + ("layout" to host.layoutWithoutPin(layout)) else values
    }

    /**
     * Asks for the test build's file and puts this app's part of it in place of its settings.
     * What they were is kept beside them once. The app starts afresh afterwards.
     */
    fun take(window: Window) {
        val host = host ?: return
        val store = store ?: return
        problem = null
        launch {
            val file = window.pickFiles().firstOrNull() ?: return@launch
            val stores = try {
                // What the picker offers can be anything, a film too; an export is small.
                if ((file.size ?: 0) > MoveFile.MAX_BYTES) null else MoveFile.parse(file.read().decodeToString())
            } catch (e: Exception) {
                problem = "${file.name} could not be read. ${reasonOf(e)}"
                return@launch
            }
            val saved = stores?.get(store)
            val files = stores?.get(filesOf(store))
            if (saved == null && files == null) {
                problem = if (stores == null) "${file.name} is not an export of the test build."
                else "The test build had nothing saved for this app."
                return@launch
            }
            try {
                if (files != null) host.files(store)?.add(files)
            } catch (e: Exception) {
                problem = "Not everything could be saved here. ${reasonOf(e)}"
                return@launch
            }
            val before = host.read(store)
            val (values, left) = adopted(store, saved ?: before, before, host)
            val copy = "$store-before-move"
            if (before.isNotEmpty() && host.read(copy).isEmpty()) host.replace(copy, before)
            host.replace(store, values)
            host.replace(STATE, if (left == null) mapOf(DONE to true) else mapOf(DONE to true, NOTE to left))
            host.restart()
        }
    }

    /** Closes the offer or the note for good. */
    fun close() {
        host?.replace(STATE, mapOf(DONE to true))
        offered = false
        note = null
        problem = null
    }

    /** What the app of [store] saves of [values] where [before] was, and what its user has to know. */
    private fun adopted(
        store: String, values: Map<String, Any>, before: Map<String, Any>, host: Host,
    ): Pair<Map<String, Any>, String?> =
        when (store) {
            "launcher" -> {
                val moved = host.layout(values["layout"] as? String, host::installed)
                if (moved == null) values to null else values + ("layout" to moved.text) to moved.left
            }
            "clock" -> values to "Your alarms are here now. Turn them off in the test build, or each of them rings twice."
            // Which are pinned, and the colours, a line for each: the notes that were here keep theirs.
            "notes" -> before + values.mapValues { (key, value) ->
                val here = before[key]
                if (key == SavedFormat.KEY && here != null) here
                else if (key in NotesModel.LINES && value is String && here is String) (value.lines() + here.lines()).distinct().joinToString("\n") else value
            } to null
            "calendar" -> values to "Is an event set to ring here? Turn that off in the test build, or it rings twice. " +
                "If you use a kpui server, sign in to it here again."
            else -> values to null
        }
}

/** A layout for the released launcher: its [text], and what of the old one is [left] to do by hand. */
class MovedLayout(val text: String, val left: String?)

/**
 * The text of the test build's export: a version line, a `store` line for each store and under it
 * a line for each value with the letter of its type, its key and its text.
 */
object MoveFile {
    private const val HEADER = "kpui-move"
    private const val VERSION = 1

    /** More than any export: the largest parts are the notes and the calendars from the web. */
    const val MAX_BYTES = 32_000_000L

    /** [stores] by name, each with its values, as the text [parse] reads. */
    fun write(stores: Map<String, Map<String, Any>>): String = buildString {
        append(HEADER).append(' ').append(VERSION).append('\n')
        for ((name, values) in stores) {
            append("store ").append(escape(name)).append('\n')
            for ((key, value) in values.entries.sortedBy { it.key }) {
                val type = when (value) {
                    is String -> 's'
                    is Boolean -> 'b'
                    is Int -> 'i'
                    is Long -> 'l'
                    is Float -> 'f'
                    // Android's sets of texts, which none of the stores has.
                    else -> continue
                }
                append(type).append(' ').append(escape(key)).append(' ').append(escape(value.toString())).append('\n')
            }
        }
    }

    /**
     * The stores in [text], or `null` if it is not an export, or one of a later version, which
     * may mean something else by the same line. Lines it cannot read are left out.
     */
    fun parse(text: String): Map<String, Map<String, Any>>? {
        val lines = text.lines()
        val header = lines.first().trim().split(' ')
        if (header.size != 2 || header[0] != HEADER || (header[1].toIntOrNull() ?: return null) > VERSION) return null
        val stores = LinkedHashMap<String, LinkedHashMap<String, Any>>()
        var store: LinkedHashMap<String, Any>? = null
        for (line in lines.drop(1)) {
            val parts = line.trimEnd('\r').split(' ')
            if (parts.size == 2 && parts[0] == "store") {
                store = stores.getOrPut(unescape(parts[1])) { LinkedHashMap() }
            } else if (parts.size == 3) {
                val value = unescape(parts[2])
                val typed: Any? = when (parts[0]) {
                    "s" -> value
                    "b" -> value.toBooleanStrictOrNull()
                    "i" -> value.toIntOrNull()
                    "l" -> value.toLongOrNull()
                    "f" -> value.toFloatOrNull()
                    else -> null
                }
                if (typed != null) store?.put(unescape(parts[1]), typed)
            }
        }
        return stores
    }

    private fun escape(text: String) =
        text.replace("%", "%25").replace(" ", "%20").replace("\n", "%0A").replace("\r", "%0D")

    private fun unescape(text: String) =
        text.replace("%0D", "\r").replace("%0A", "\n").replace("%20", " ").replace("%25", "%")
}

/**
 * The offer to take over what the test build saved, or what is left to do after it, or nothing.
 * [look] changes the box as in [whatsNew].
 */
fun ParentElement.moving(look: Div.() -> Unit = {}) {
    val note = Moving.note
    if (note != null) {
        notice("moved", "Taken over from the test build", note, look, onClose = { Moving.close() })
    } else if (Moving.offered) {
        val text = "It is still installed. Export there (kpui Launcher, Settings), then choose the file here. " +
            if (Moving.adds) "Your notes here stay." else "It replaces what you have set in this app."
        notice("move", "Take over from the kpui test build?", text, look, onClose = { Moving.close() }) {
            Moving.problem?.let { problem -> text(problem) { size(14.px); weight(FontWeight.Medium) } }
            div {
                id("move-choose"); selfStart(); mt(6.px); px(16.px); h(44.px); center(); roundedFull(); cursorPointer()
                bg(theme.palette.accent); role(Role.Button)
                active { opacity(0.6f) }
                onClick { event -> Moving.take(event.window) }
                text("Choose the file…") { size(14.px); weight(FontWeight.Medium); color(theme.palette.onAccent) }
            }
        }
    }
}
