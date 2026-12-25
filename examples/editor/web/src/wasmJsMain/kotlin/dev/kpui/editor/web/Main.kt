package dev.kpui.editor.web

import dev.kpui.Kpui
import dev.kpui.SettingsStore
import dev.kpui.ToggleInspector
import dev.kpui.editor.model.DoublePress
import dev.kpui.editor.model.EditorStore
import dev.kpui.editor.model.PathText
import dev.kpui.editor.model.StartPlan
import dev.kpui.editor.ui.CloseTab
import dev.kpui.editor.ui.EditAction
import dev.kpui.editor.ui.EditCommand
import dev.kpui.editor.ui.GoToClass
import dev.kpui.editor.ui.GoToFile
import dev.kpui.editor.ui.GoToSymbol
import dev.kpui.editor.ui.IdeKeys
import dev.kpui.editor.ui.NextTab
import dev.kpui.editor.ui.PreviousTab
import dev.kpui.editor.ui.Workbench
import dev.kpui.examples.offline.keepForOffline
import dev.kpui.web.BrowserStorage
import dev.kpui.web.BrowserWindow
import dev.kpui.web.WebFonts
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.await
import kotlinx.coroutines.launch
import kotlin.js.Promise

/**
 * The editor of roadmap track E as a web page, in the page's `<canvas id="kpui-editor">`: the
 * same IDE as the desktop's, on the folders a page can have ([WebProjectFs]). The first visit
 * opens a sample project ([SampleProject]), a later one what was open last, where the browser
 * lets the page have it without asking.
 *
 * What needs a program beside it is not here: a terminal, Git, language servers. The page opens
 * without a network once it was open with one ([keepForOffline]), and it can be installed
 * (`manifest.webmanifest`): then the system offers it for the files named there ([WebStart.followLaunches]).
 *
 * `?repo=github.com/owner/name` in the address opens that public repository, only to be read, so
 * that a page can link to it or to a file in it ([WebStart.openRepository]).
 *
 * Fonts are listed in `fonts/fonts.json` next to this script. The page draws with WebGPU, in a
 * browser without it with WebGL 2; `?webgl` in the address draws with WebGL anyway and `?cpu`
 * on the CPU.
 */
fun main() {
    MainScope().launch {
        try {
            val base = scriptBase()
            val fonts = WebFonts()
            val list = fetchJson(base + "fonts/fonts.json").await<JsAny>()
            for (i in 0 until length(list)) fonts.load(base + fontUrl(list, i), fontIndex(list, i))
            BrowserStorage.install("kpui-editor")
            Kpui.keymap.bind("ctrl-shift-i", ToggleInspector)
            bindBrowserKeys()
            val fs = WebProjectFs()
            fs.load()
            val store = PageStore(Kpui.settings("editor"))
            // A file's project is the folder the page was given, the first part of its path: as if each had a `.git`.
            val bench = Workbench(fs, store = store, exists = { path -> path.count { it == '/' } == 2 && path.endsWith("/.git") })
            val start = WebStart(fs, bench)
            BrowserWindow.open("kpui-editor", fonts) { bench }
            bench.onProjectChange = { root -> setTitle(if (root == null) "kpui Editor" else "${PathText.name(root)} — kpui Editor") }
            bench.doubleShift = true
            bench.onOpenUrl = ::openAddress
            val repository = askedRepository()
            bench.start(if (repository == null) firstPlan(fs, bench, start) else StartPlan(null, emptyList(), emptyList(), emptyList()))
            if (repository != null) start.openRepository(repository)
            start.followLaunches()
            followPage(bench)
            takeKeyboard()
            showMessage(null)
            exposeForTests()
            keepForOffline(base)
        } catch (e: Throwable) {
            showMessage("The editor could not start: ${e.message}")
            throw e
        }
    }
}

// The project of last time where it opens without a question; the sample for who is here for the first time.
private suspend fun firstPlan(fs: WebProjectFs, bench: Workbench, start: WebStart): StartPlan {
    // Files of the disk that were dropped one by one are the page's for one visit.
    for (path in bench.recent.paths.toList()) if (fs.isFolder(path) == null) bench.forget(path)
    val last = bench.recent.paths.firstOrNull()
    if (last != null) return StartPlan(last.takeIf { fs.isReady(it) }, emptyList(), emptyList(), emptyList())
    if (fs.projects.isNotEmpty() || fs.noStorage != null) return StartPlan(null, emptyList(), emptyList(), emptyList())
    return StartPlan(start.makeSample(), listOf("/${SampleProject.NAME}/README.md", "/${SampleProject.NAME}/${SampleProject.FRONT}"), emptyList(), emptyList())
}

/**
 * The keys that a browser keeps for itself, whatever the page says: Ctrl+N, Ctrl+Shift+N, Ctrl+T,
 * Ctrl+W, and Ctrl+Tab. The editor's commands on them get others here, bound after the editor's
 * own, so that the menus name these.
 */
private fun bindBrowserKeys() {
    IdeKeys.install()
    Kpui.keymap.context(IdeKeys.CONTEXT) {
        bind("alt-shift-n", GoToFile)
        bind("alt-shift-c", GoToClass)
        bind("alt-shift-s", GoToSymbol)
        bind("alt-w", EditAction(EditCommand.ExtendSelection))
        bind("alt-shift-w", EditAction(EditCommand.ShrinkSelection))
        bind("alt-q", CloseTab)
        // IntelliJ's own second pair for the tabs.
        bind("alt-right", NextTab)
        bind("alt-left", PreviousTab)
    }
}

/** What the editor keeps between visits, in the browser's storage for the site. */
private class PageStore(private val settings: SettingsStore) : EditorStore {
    override fun read(name: String): String? = settings[name]

    override fun write(name: String, text: String) {
        settings[name] = text
    }
}

/**
 * Follows what happens to the page. A browser may end a page in the background without a word,
 * so what is open is written down as soon as the page is hidden; back in front, the editor looks
 * whether another program wrote to its files. And two taps of Shift search everywhere: kpui's
 * window reports a key with its modifiers, never a modifier alone.
 */
private fun followPage(bench: Workbench) {
    val taps = DoublePress()
    listen(
        onHide = {
            if (bench.settings.autoSave) bench.ide?.saveAllUnasked()
            bench.keep()
        },
        onShow = { bench.ide?.followDisk() },
        holds = { bench.ide?.let { ide -> ide.groups.any { group -> group.paths.any { ide.editorOf(it)?.isModified == true } } } == true },
        onShift = { down, time -> if (!down) taps.up(time.toLong()) else if (taps.down(time.toLong())) bench.searchEverywhere() },
        onOther = taps::other,
    )
}

private fun listen(onHide: () -> Unit, onShow: () -> Unit, holds: () -> Boolean, onShift: (down: Boolean, time: Double) -> Unit, onOther: () -> Unit) {
    js(
        """{
            document.addEventListener('visibilitychange', () => document.hidden ? onHide() : onShow());
            window.addEventListener('pagehide', () => onHide());
            window.addEventListener('focus', () => onShow());
            // The browser asks in its own words whether to leave.
            window.addEventListener('beforeunload', e => { if (holds()) e.preventDefault(); });
            window.addEventListener('keydown', e => {
                if (e.key === 'Shift' && !e.ctrlKey && !e.altKey && !e.metaKey) { if (!e.repeat) onShift(true, e.timeStamp); }
                else onOther();
            }, true);
            window.addEventListener('keyup', e => { if (e.key === 'Shift') onShift(false, e.timeStamp); }, true);
            window.addEventListener('pointerdown', () => onOther(), true);
        }""",
    )
}

/**
 * The folder this script was loaded from, ending in a slash. `main` runs after the WebAssembly
 * has loaded, when `document.currentScript` is gone, so the script is found by its name.
 */
private fun scriptBase(): String = js(
    "(document.querySelector('script[src*=\"kpui-editor.js\"]')?.src || location.href).replace(/[^/]*([?#].*)?$/, '')",
)

/** The repository that the page's address asks for, or null. */
private fun askedRepository(): String? = js("new URLSearchParams(location.search).get('repo') || null")

private fun fetchJson(url: String): Promise<JsAny> = js("fetch(url).then(r => r.json())")

private fun length(list: JsAny): Int = js("list.length")

private fun fontUrl(list: JsAny, index: Int): String = js("list[index].url")

private fun fontIndex(list: JsAny, index: Int): Int = js("list[index].index || 0")

private fun setTitle(title: String) { js("document.title = title") }

private fun openAddress(url: String) { js("window.open(url, '_blank', 'noopener')") }

/** Shows [text] over the canvas, or hides the message when null or empty. */
private fun showMessage(text: String?) {
    js("{ const m = document.getElementById('message'); if (m) { if (!text) m.remove(); else m.textContent = text; } }")
}

/** The editor is all of the page, so keys go to it without a click first. */
private fun takeKeyboard() {
    js("if (document.activeElement === document.body) document.getElementById('kpui-editor').focus({ preventScroll: true })")
}

/** Tells a page driving this one (a test) that it runs. */
private fun exposeForTests() {
    js("window.kpuiReady = true")
}
