package dev.kpui.examples.isle.web

import dev.kpui.*
import dev.kpui.examples.apps.drop
import dev.kpui.examples.apps.kpuiThemes
import java.io.File
import java.io.IOException
import kotlinx.coroutines.CancellationException

/**
 * Saves what the page keeps as a file ([Backup]) and brings it back from one, on this browser or
 * another. [save] hands a file out, and [settings] remember when that was.
 */
internal class BackupModel(private val settings: SettingsStore, private val save: (String, ByteArray) -> Unit = ::download) : Entity() {
    /** What is in the browser now. */
    var here: Backup by state(Backup.ofPage(now()))
        private set

    /** When a backup was last saved from here. */
    var saved: Long? by state(settings.long(SAVED))
        private set

    /** The backup that was picked and waits for a yes to [replace] what is here. */
    var picked: Backup? by state(null)
        private set

    /** Why a file could not be brought back. */
    var problem: String? by state(null)

    /** What was here before a backup took its place, for as long as that can be undone. */
    var before: Backup? by state(null)

    /** Whether a file is being read or put in place. */
    var busy by state(false)
        private set

    init {
        own(
            KeptFiles.onOthers(File(KeptFiles.FOLDER)) {
                refresh()
                // Written since: an "Undo" would lose it.
                before = null
            },
        )
    }

    /** Looks again at what is here. */
    fun refresh() {
        here = Backup.ofPage(now())
    }

    /** Saves what is here now. */
    fun save() {
        refresh()
        save(Backup.fileName(here.made), here.zip())
        saved = here.made
        settings[SAVED] = here.made
    }

    /** Asks for a file with [window]'s picker and reads it; it waits in [picked] then. */
    fun pick(window: Window) {
        if (busy) return
        launch { window.pickFiles(listOf("application/zip")).firstOrNull()?.let { read(it) } }
    }

    /** Reads [file], which was dropped onto the page. */
    fun open(file: PickedFile) {
        if (!busy) launch { read(file) }
    }

    /** Reads [file]; it waits in [picked] then, or [problem] says what is wrong with it. */
    suspend fun read(file: PickedFile) {
        problem = null
        busy = true
        try {
            if ((file.size ?: 0) > MAX_BACKUP) throw IOException("It is too large.")
            val backup = Backup.read(file.read())
            refresh()
            picked = backup
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            problem = "${file.name} cannot be brought back. ${e.message ?: e}"
        } finally {
            busy = false
        }
    }

    /** Leaves everything as it is. */
    fun leave() {
        picked = null
    }

    /** Puts [backup] in the place of what is here. */
    suspend fun replace(backup: Backup) {
        picked = null
        val was = Backup.ofPage(now())
        if (put(backup)) before = was
    }

    /** Brings back what was here before [replace]. */
    suspend fun undo() {
        val was = before ?: return
        before = null
        put(was)
    }

    private suspend fun put(backup: Backup): Boolean {
        problem = null
        busy = true
        val reason = backup.putBack()
        busy = false
        refresh()
        if (reason != null) problem = "The browser could not keep it, so nothing changed. $reason"
        return reason == null
    }

    /** [replace] and [undo] for a button. */
    fun start(step: suspend BackupModel.() -> Unit) {
        launch { step() }
    }

    private companion object {
        const val SAVED = "saved"
    }
}

/** The page that saves a backup and brings one back. */
internal class BackupView(val model: BackupModel) : View() {
    private val themes = kpuiThemes(snackbars = true)

    override fun render(): Element = surface(themes) {
        val palette = theme.palette
        col(); relative(); bg(palette.window)
        onFileDrop { event -> event.files.firstOrNull()?.let(model::open) }
        filesOver { bg(palette.accent.mix(palette.window, 0.85f)) }
        confirmDialog(
            model.picked?.let { backup ->
                Confirmation(
                    "Replace what is here?",
                    "The backup of ${time(backup.made)} holds: ${backup.content}. It replaces what is in this browser: ${model.here.content}. The apps' settings are replaced too.",
                    "Replace",
                ) { model.start { replace(backup) } }
            },
            onClose = model::leave,
        )
        div {
            // The default apps' header (docs/LOOK.md).
            row(); itemsCenter(); h(60.px); px(20.px); flexNone()
            text("Backup") { size(24.px); weight(FontWeight.Medium); role(Role.Heading) }
        }
        div {
            id("page"); col(); flex1(); minH(0.px); overflowYScroll(); gap(12.px); px(12.px); pb(80.px)
            box {
                heading("In this browser")
                line(if (model.here.files.isEmpty()) "Nothing is kept here yet" else model.here.content.replaceFirstChar(Char::uppercase))
                caption("Notes, Calendar and Contacts keep what you write in this browser only. It is gone when the browser's data is cleared.")
                button("Save a backup", ButtonVariant.Primary, enabled = !model.busy && model.here.files.isNotEmpty()) {
                    id("save"); mt(4.px); onClick { model.save() }
                }
                caption(model.saved?.let { "Last saved ${time(it)}, among your downloads" } ?: "The file goes to your downloads. No backup was saved from here yet.")
            }
            box {
                heading("Bring a backup back")
                caption("One you saved here or in another browser. It replaces what is here now, and you are asked first.")
                button(if (model.busy) "One moment…" else "Choose a file", enabled = !model.busy) {
                    id("choose"); mt(4.px); onClick { model.pick(it.window) }
                }
                model.problem?.let { text(it) { size(14.px); color(theme.palette.danger) } }
            }
            caption("The file is a ZIP that other programs can open: notes as Markdown, events as .ics, contacts as .vcf. It is not encrypted, so keep it where only you can read it.") { px(8.px) }
        }
        if (model.before != null) {
            div {
                absolute(); left(0.px); right(0.px); bottom(16.px); row(); justifyCenter()
                snackbar("The backup is in place", action = "Undo", onAction = { model.start { undo() } }, style = { id("undo") })
            }
        }
    }

    private fun ParentElement.box(content: Div.() -> Unit) = div {
        col(); itemsStart(); gap(8.px); p(16.px); flexNone(); drop(theme.palette.surface)
        content()
    }

    private fun ParentElement.heading(words: String) = text(words) { size(16.px); weight(FontWeight.Medium); role(Role.Heading) }

    private fun ParentElement.line(words: String) = text(words) { size(15.px) }

    private fun time(millis: Long) = "${BrowserDates.shortDate(BrowserDates.day(millis))}, ${BrowserDates.time(millis)}"
}
