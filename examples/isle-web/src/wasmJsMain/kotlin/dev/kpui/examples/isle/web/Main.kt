package dev.kpui.examples.isle.web

import dev.kpui.Kpui
import dev.kpui.ToggleInspector
import dev.kpui.View
import dev.kpui.examples.apps.AppLook
import dev.kpui.examples.apps.Feedback
import dev.kpui.examples.apps.TimeStyle
import dev.kpui.examples.apps.toolbox.ToolboxApp
import dev.kpui.examples.apps.toolbox.ToolboxGroup
import dev.kpui.examples.apps.toolbox.ToolboxIcons
import dev.kpui.examples.apps.toolbox.ToolboxModel
import dev.kpui.examples.apps.toolbox.ToolboxView
import dev.kpui.examples.offline.keepForOffline
import dev.kpui.examples.platform.systemClock
import dev.kpui.rgb
import dev.kpui.web.BrowserStorage
import dev.kpui.web.BrowserWindow
import dev.kpui.web.WebFonts
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.await
import kotlinx.coroutines.launch
import kotlin.js.Promise

/**
 * The example apps that run in a browser, in the page's `<canvas id="kpui-isle">`. The address
 * says what the page shows: `?app=calculator` one app on its own (the names are in [webApps]),
 * `?app=isle` Isle and `?app=launcher` the kpui launcher, each with all the apps, and without
 * `?app` the list of them all. The list opens an app by its address, so each can be linked to. The
 * code editor in it is the page `editor/` beside this one, as the site has them; a server of this
 * page alone does not have it.
 *
 * The page keeps its settings and what is written in some apps in the browser ([BrowserStorage],
 * [KeptFiles]); `?app=backup` saves that as a file and brings it back ([Backup]). The browser's
 * back button goes back in the page ([BrowserWindow.backButton]). It can be installed
 * (`manifest.webmanifest`) and opens without a network ([keepForOffline]).
 * Ctrl+Shift+I shows the inspector, as in the other examples.
 *
 * Fonts are listed in `fonts/fonts.json` next to this script. The page draws with WebGPU, in a
 * browser without it with WebGL 2; `?webgl` in the address draws with WebGL anyway and `?cpu`
 * on the CPU. `?sample` makes up the weather and the map instead of asking their servers.
 */
fun main() {
    val base = scriptBase()
    lateinit var window: BrowserWindow
    val shown = shownPage(queryValue("app"), WebHost(base, hasQuery("sample")) { window })
    describePage(shown.name, shown.shape)
    // A report from an app's feedback button goes to the visitor's mail program, or to GitHub.
    Feedback.open = ::openBeside
    Feedback.platform = browserName()
    MainScope().launch {
        try {
            val fonts = loadFonts(base)
            Kpui.keymap.bind("ctrl-shift-i", ToggleInspector)
            BrowserStorage.install(APP)
            AppLook.keepIn(Kpui.settings(AppLook.STORE))
            TimeStyle.twelveHours = { systemClock.twelveHours }
            KeptFiles.onProblem = { reason -> showNotice("What you write here is gone when the page is closed. $reason") }
            KeptFiles.load()
            lateinit var page: RunningApp
            // Behind the launcher's sky and sea while a frame is late, not a white flash.
            window = BrowserWindow.open("kpui-isle", fonts, background = rgb(0x0B1220)) { shown.start().also { page = it }.view }
            window.backButton = true
            page.resume()
            takeKeyboard()
            showMessage(null)
            exposeForTests(window.renderer.name.lowercase())
            keepForOffline(base, viewerSamples + WebPdfs.needed)
            if (shown.name != backupApp.entry.name) startAgainAfterBackups()
        } catch (e: Throwable) {
            showMessage("${shown.name} could not start: ${e.message}")
            throw e
        }
    }
}

/** The fonts that `fonts/fonts.json` lists, both below [base]. */
internal suspend fun loadFonts(base: String): WebFonts {
    val fonts = WebFonts()
    val list = fetchJson(base + "fonts/fonts.json").await<JsAny>()
    for (i in 0 until length(list)) fonts.load(base + fontUrl(list, i), fontIndex(list, i))
    return fonts
}

/** What an address shows: its [name] for the page's title, and whether it takes a phone's shape, a window's or all of the page. */
private class Shown(val name: String, val shape: String, val start: () -> RunningApp)

private fun shownPage(app: String, host: WebHost): Shown {
    val one = (webApps + pagesAlone).firstOrNull { it.entry.id == app }
    return when {
        one != null -> Shown(one.entry.name, if (one.wide) "wide" else "phone") { one.start(host) }
        app == "isle" -> Shown("Isle", "phone") { RunningApp(LauncherPage.isle(host)) }
        app == "launcher" -> Shown("Launcher", "phone") { RunningApp(LauncherPage.launcher(host)) }
        // Also for a name that no app has, or no longer.
        else -> Shown("All apps", "list") { RunningApp(allApps()) }
    }
}

private fun allApps(): View {
    val launchers = listOf(
        ToolboxApp("isle", "Isle", "A launcher on an island in 3D, with all the apps in its sky", ToolboxGroup.Apps, ToolboxIcons.Launcher, listOf("home screen", "launcher", "3d")),
        ToolboxApp("launcher", "Launcher", "A phone's home screen, with all the apps", ToolboxGroup.Apps, ToolboxIcons.Launcher, listOf("home screen")),
    )
    return ToolboxView(ToolboxModel({ app -> if (app == editorEntry) goToEditor() else goTo(app.id) }, launchers + (webApps + pagesAlone).map { it.entry } + editorEntry))
}

/**
 * The folder this script was loaded from, ending in a slash. `main` runs after the WebAssembly
 * has loaded, when `document.currentScript` is gone, so the script is found by its name.
 */
private fun scriptBase(): String = js(
    "(document.querySelector('script[src*=\"kpui-isle.js\"]')?.src || location.href).replace(/[^/]*([?#].*)?$/, '')",
)

/** Whether the page's address has [name] in its query, as in `?sample`. */
private fun hasQuery(name: String): Boolean = js("new URLSearchParams(location.search).has(name)")

/** Loads the editor's page, which draws as this one does. */
private fun goToEditor() { location(editorAddress(address())) }

/** The address of the editor's page beside the page at [address]: with what that says about drawing (`?webgl`, `?cpu`), without what only this one knows. */
internal fun editorAddress(address: String): String = js(
    """(() => {
        const next = new URL('../editor/' + new URL(address).search, address);
        for (const own of ['app', 'sample']) next.searchParams.delete(own);
        return next.href;
    })()""",
)

private fun address(): String = js("location.href")

private fun location(address: String) { js("location.href = address") }

private fun queryValue(name: String): String = js("new URLSearchParams(location.search).get(name) || ''")

/** Loads the page of the app [id]; what else the address says (`?webgl`, `?sample`) stays. */
private fun goTo(id: String) { js("{ const next = new URL(location.href); next.searchParams.set('app', id); location.href = next.href; }") }

/** Opens [address], a page or a `mailto:`, beside this page: a mail program can be a web page too, and must not replace the app. */
private fun openBeside(address: String) {
    js("{ const a = document.createElement('a'); a.href = address; a.target = '_blank'; a.rel = 'noopener'; document.body.append(a); a.click(); a.remove(); }")
}

/** The browser as a report names it: "Firefox 146". */
private fun browserName(): String = js("(navigator.userAgent.match(/(Firefox|Edg|Chrome)[/][0-9]+/) || ['Browser'])[0].replace('/', ' ').replace('Edg ', 'Edge ')")

private fun fetchJson(url: String): Promise<JsAny> = js("fetch(url).then(r => r.json())")

private fun length(list: JsAny): Int = js("list.length")

private fun fontUrl(list: JsAny, index: Int): String = js("list[index].url")

private fun fontIndex(list: JsAny, index: Int): Int = js("list[index].index || 0")

/** Tells the page around the canvas what is shown: the title, the name in its bar and the canvas's [shape]. */
private fun describePage(name: String, shape: String) {
    js(
        """{
            document.title = name + ' · kpui';
            document.body.dataset.shape = shape;
            const title = document.getElementById('app-name');
            if (title) title.textContent = name;
        }""",
    )
}

/** Shows [text] over the canvas, or hides the message when null or empty. */
private fun showMessage(text: String?) {
    js("{ const m = document.getElementById('message'); if (m) { if (!text) m.remove(); else m.textContent = text; } }")
}

/** Says [text] in a line above the canvas until it is closed. */
private fun showNotice(text: String) {
    js("{ const n = document.getElementById('notice'); if (n) { n.querySelector('span').textContent = text; n.hidden = false; } }")
}

/** The app is all of the page, so keys go to it without a click first, unless a field of it has the keyboard already. */
private fun takeKeyboard() {
    js("if (document.activeElement === document.body) document.getElementById('kpui-isle').focus({ preventScroll: true })")
}

/** Tells a page driving this one (a test) that it runs, and how it draws. */
private fun exposeForTests(renderer: String) {
    js("window.kpuiReady = renderer")
}
