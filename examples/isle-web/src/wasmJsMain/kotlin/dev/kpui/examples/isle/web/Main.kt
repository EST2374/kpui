package dev.kpui.examples.isle.web

import dev.kpui.Kpui
import dev.kpui.ToggleInspector
import dev.kpui.examples.apps.AppLook
import dev.kpui.rgb
import dev.kpui.web.BrowserStorage
import dev.kpui.web.BrowserWindow
import dev.kpui.web.WebFonts
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.await
import kotlinx.coroutines.launch
import kotlin.js.Promise

/**
 * Isle in the page's `<canvas id="kpui-isle">`, with the example apps that run in a browser
 * ([IslePage]). The page keeps its settings in the browser ([BrowserStorage]), and the browser's
 * back button goes back in it ([BrowserWindow.backButton]). Ctrl+Shift+I shows the inspector, as
 * in the other examples.
 *
 * Fonts are listed in `fonts/fonts.json` next to this script. The page draws with WebGPU, in a
 * browser without it with WebGL 2; `?webgl` in the address draws with WebGL anyway and `?cpu`
 * on the CPU. `?sample` makes up the weather instead of asking Open-Meteo.
 */
fun main() {
    val base = scriptBase()
    MainScope().launch {
        try {
            val fonts = WebFonts()
            val list = fetchJson(base + "fonts/fonts.json").await<JsAny>()
            for (i in 0 until length(list)) fonts.load(base + fontUrl(list, i), fontIndex(list, i))
            Kpui.keymap.bind("ctrl-shift-i", ToggleInspector)
            BrowserStorage.install("kpui-isle")
            AppLook.keepIn(Kpui.settings(AppLook.STORE))
            lateinit var window: BrowserWindow
            val page = IslePage({ window.window }, sampleWeather = hasQuery("sample"))
            // Behind the launcher's sky and sea while a frame is late, not a white flash.
            window = BrowserWindow.open("kpui-isle", fonts, background = rgb(0x0B1220)) { page }
            window.backButton = true
            showMessage(null)
            exposeForTests(window.renderer.name.lowercase())
        } catch (e: Throwable) {
            showMessage("Isle could not start: ${e.message}")
            throw e
        }
    }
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

private fun fetchJson(url: String): Promise<JsAny> = js("fetch(url).then(r => r.json())")

private fun length(list: JsAny): Int = js("list.length")

private fun fontUrl(list: JsAny, index: Int): String = js("list[index].url")

private fun fontIndex(list: JsAny, index: Int): Int = js("list[index].index || 0")

/** Shows [text] over the canvas, or hides the message when null or empty. */
private fun showMessage(text: String?) {
    js("{ const m = document.getElementById('message'); if (m) { if (!text) m.remove(); else m.textContent = text; } }")
}

/** Tells a page driving Isle (a test) that it runs, and how it draws. */
private fun exposeForTests(renderer: String) {
    js("window.kpuiReady = renderer")
}
