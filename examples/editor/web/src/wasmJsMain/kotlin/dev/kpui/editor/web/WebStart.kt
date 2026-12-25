package dev.kpui.editor.web

import dev.kpui.*
import dev.kpui.editor.model.PathText
import dev.kpui.editor.ui.Workbench
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.launch

/**
 * The ways into the editor that a page has, and what the start screen says about them: a folder
 * of the user's disk where the browser lets a page have one, else a copy of it in the browser;
 * the sample; a public repository by its address; and for each project the browser keeps, a way
 * out of it as an archive.
 */
internal class WebStart(private val fs: WebProjectFs, private val bench: Workbench) {
    private val scope: CoroutineScope = MainScope()

    // The project whose Delete was pressed once: only the second press deletes.
    private var deleting: String? = null

    // What is typed as a repository's address.
    private var address = ""

    init {
        bench.opensFiles = false
        bench.askForFolder = ::openFolder
        bench.takeDropped = ::openDropped
        fs.followDrops()
        show()
    }

    /** Asks for a folder and opens it, or its copy. Has to be called while the browser still counts it as the user's click. */
    private fun openFolder() = work {
        val root = if (fs.opensDisk) fs.pick() else fs.copyIn { bench.notice = "Copying the folder into the browser…" }
        bench.notice = null
        if (root != null) bench.openFolder(root)
    }

    /**
     * Opens the files that the installed page is opened with in the system ("Open with"). To be
     * called once the project of last time is open, whose tabs they join.
     */
    fun followLaunches() = fs.followLaunches(::openDropped)

    /** Opens what was let go over the page, or its copy. */
    private fun openDropped() = work {
        val paths = fs.takeDropped { bench.notice = "Copying into the browser…" }
        bench.notice = null
        if (paths.isNotEmpty()) bench.openDropped(paths)
    }

    /** Makes the sample project; its path. */
    suspend fun makeSample(): String = fs.create(SampleProject.NAME, SampleProject.files).also { show() }

    private fun openSample() = work {
        val there = fs.projects.firstOrNull { it.inBrowser && it.root == "/${SampleProject.NAME}" }
        bench.openFolder(there?.root ?: makeSample())
    }

    /** Fetches the public repository at [address] and opens it, or the file in it that the address is of. */
    fun openRepository(address: String) {
        if (address.isNotBlank()) fetch(address.trim()) { fs.openRepository(address) }
    }

    private fun fetch(what: String, open: suspend () -> OpenedRepository) = work {
        bench.notice = "Fetching $what…"
        val opened = open()
        bench.notice = opened.note
        address = ""
        bench.openPath(opened.path)
    }

    private fun work(work: suspend () -> Unit) {
        scope.launch {
            try {
                work()
            } catch (failure: BrowserFilesException) {
                bench.notice = failure.message
            }
            show()
        }
    }

    // Set anew after each change: the start screen is the bench's, and is drawn again for it.
    private fun show() {
        val kept = fs.projects.filter { it.inBrowser || it.repository != null }
        val typed = address
        val asked = deleting
        bench.startExtra = {
            val muted = theme.palette.textMuted
            fun note(text: String) = add(text(text) { textColor(muted); textSize(12.px); shrink0() })
            if (fs.opensDisk) {
                note("The editor writes to the files in that folder. They stay on your computer, nothing is sent anywhere.")
            } else {
                note("This browser gives a page no folder of your computer, so the editor works on a copy in the browser, without $NOT_COPIED. Download the project to have your changes as files.")
            }
            val problem = fs.noStorage
            if (problem != null) {
                note("The sample and copies of folders cannot be kept here: $problem. A private window is one reason.")
            } else {
                add(div { row(); shrink0(); button("Open the sample project") { id("openSample"); onClick { openSample() } } })
            }
            add(
                div {
                    row(); itemsCenter(); gap(8.px); shrink0(); pt(8.px)
                    textField(typed, "github.com/owner/name", style = { id("repository"); label("Address of a repository"); flex1(); minW(0.px); onSubmit { openRepository(address) } }) {
                        address = it
                        show()
                    }
                    button("Open repository", enabled = typed.isNotBlank()) { id("openRepository"); onClick { openRepository(address) } }
                },
            )
            note("Public repositories on GitHub, GitLab and Codeberg, only to read.")
            if (kept.isNotEmpty()) {
                text("Kept in this browser") { medium(); textSize(12.px); textColor(muted); pt(8.px); shrink0() }
                for (project in kept) add(keptRow(project, project.root == asked))
            }
        }
    }

    private fun drop(project: WebProject) = work {
        fs.drop(project.root)
        bench.forget(project.root)
    }

    private fun keptRow(project: WebProject, asked: Boolean): Div {
        val name = PathText.name(project.root)
        return div {
            id("kept:${project.root}")
            row(); itemsCenter(); gap(8.px); shrink0(); pl(10.px)
            val repository = project.repository
            div {
                col(); flex1(); minW(0.px)
                text(if (asked) "Delete $name for good?" else name) { maxLines(1); ellipsis() }
                if (repository != null) text("${repository.title}, ${repository.commit.take(7)}") { textColor(theme.palette.textMuted); textSize(12.px); maxLines(1); ellipsis() }
            }
            if (asked) {
                button("Keep") { onClick { deleting = null; show() } }
                button("Delete", ButtonVariant.Danger) {
                    id("deleteNow")
                    onClick {
                        deleting = null
                        drop(project)
                    }
                }
            } else if (repository != null) {
                button("Update") { label("Fetch the newest state of $name"); onClick { fetch(name) { fs.openRepository(repository.address) } } }
                button("Delete", ButtonVariant.Ghost) { label("Delete $name"); onClick { drop(project) } }
            } else {
                button("Download") { label("Download $name as a ZIP archive"); onClick { work { fs.download(project.root) } } }
                button("Delete", ButtonVariant.Ghost) { label("Delete $name"); onClick { deleting = project.root; show() } }
            }
        }
    }
}
