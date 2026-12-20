package dev.kpui.examples.web

import dev.kpui.Kpui
import dev.kpui.ToggleInspector
import dev.kpui.examples.gallery.GalleryView
import dev.kpui.examples.gallery.SiteDemos
import dev.kpui.web.BrowserWindow
import dev.kpui.web.WebFonts
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.await
import kotlinx.coroutines.launch
import kotlin.js.Promise

/**
 * Two kinds of page share this program, so that a visitor of the site downloads it once:
 *
 * - The gallery, in the page's `<canvas id="kpui">`; Ctrl+Shift+I shows the inspector, as in the
 *   other examples.
 * - The site's pages, where every `<canvas data-kpui-demo="name">` shows one of [SiteDemos].
 *   The page shows its own picture of the demo until the canvas draws, and a browser that
 *   cannot run it keeps that picture.
 *
 * Fonts are listed in `fonts/fonts.json` next to this script, whichever page loads it. A page
 * draws with WebGPU, in a browser without it with WebGL 2; `?webgl` in the address draws with
 * WebGL anyway and `?cpu` on the CPU.
 */
fun main() {
    val base = scriptBase()
    val gallery = hasGalleryCanvas()
    MainScope().launch {
        try {
            val fonts = WebFonts()
            val list = fetchJson(base + "fonts/fonts.json").await<JsAny>()
            for (i in 0 until length(list)) fonts.load(base + fontUrl(list, i), fontIndex(list, i))
            if (gallery) {
                Kpui.keymap.bind("ctrl-shift-i", ToggleInspector)
                val window = BrowserWindow.open("kpui", fonts) { GalleryView() }
                showMessage(null)
                exposeForTests(window.renderer.name.lowercase())
            } else {
                for (i in 0 until demoCount()) {
                    val view = SiteDemos.create(demoName(i)) ?: continue
                    BrowserWindow.open(demoId(i), fonts) { view }
                    markLive(i)
                }
                exposeForTests("demos")
            }
        } catch (e: Throwable) {
            if (gallery) showMessage("The gallery could not start: ${e.message}")
            throw e
        }
    }
}

/**
 * The folder this script was loaded from, ending in a slash. `main` runs after the WebAssembly
 * has loaded, when `document.currentScript` is gone, so the script is found by its name.
 */
private fun scriptBase(): String = js(
    "(document.querySelector('script[src*=\"kpui-gallery.js\"]')?.src || location.href).replace(/[^/]*([?#].*)?$/, '')",
)

private fun hasGalleryCanvas(): Boolean = js("!!document.getElementById('kpui')")

private fun demoCount(): Int = js("document.querySelectorAll('canvas[data-kpui-demo]').length")

private fun demoName(index: Int): String =
    js("document.querySelectorAll('canvas[data-kpui-demo]')[index].dataset.kpuiDemo")

/** The id of the demo canvas at [index], given one if it has none: BrowserWindow finds canvases by id. */
private fun demoId(index: Int): String = js(
    "(() => { const c = document.querySelectorAll('canvas[data-kpui-demo]')[index]; if (!c.id) c.id = 'kpui-demo-' + index; return c.id; })()",
)

/** Shows the demo canvas at [index] in place of the page's picture of it. */
private fun markLive(index: Int) {
    js("document.querySelectorAll('canvas[data-kpui-demo]')[index].closest('.demo')?.classList.add('live')")
}

private fun fetchJson(url: String): Promise<JsAny> = js("fetch(url).then(r => r.json())")

private fun length(list: JsAny): Int = js("list.length")

private fun fontUrl(list: JsAny, index: Int): String = js("list[index].url")

private fun fontIndex(list: JsAny, index: Int): Int = js("list[index].index || 0")

/** Shows [text] over the canvas, or hides the message when null or empty. */
private fun showMessage(text: String?) {
    js("{ const m = document.getElementById('message'); if (m) { if (!text) m.remove(); else m.textContent = text; } }")
}

/** Tells a page driving the gallery (a test, a benchmark) that it runs, and how it draws. */
private fun exposeForTests(renderer: String) {
    js("window.kpuiReady = renderer")
}
