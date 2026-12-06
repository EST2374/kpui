package dev.kpui.examples.web

import dev.kpui.Kpui
import dev.kpui.ToggleInspector
import dev.kpui.examples.gallery.GalleryView
import dev.kpui.web.BrowserWindow
import dev.kpui.web.WebFonts
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.await
import kotlinx.coroutines.launch
import kotlin.js.Promise

/**
 * The gallery in the page's `<canvas id="kpui">`. It loads the fonts listed in
 * `fonts/fonts.json` first, then opens the window; Ctrl+Shift+I shows the inspector, as in the
 * other examples. `?cpu` in the address draws on the CPU instead of with WebGPU.
 */
fun main() {
    MainScope().launch {
        try {
            val fonts = WebFonts()
            val list = fetchJson("fonts/fonts.json").await<JsAny>()
            for (i in 0 until length(list)) fonts.load(fontUrl(list, i), fontIndex(list, i))
            Kpui.keymap.bind("ctrl-shift-i", ToggleInspector)
            val window = BrowserWindow.open("kpui", fonts) { GalleryView() }
            showMessage(null)
            exposeForTests(if (window.drawsWithGpu) "webgpu" else "cpu")
        } catch (e: Throwable) {
            showMessage("The gallery could not start: ${e.message}")
            throw e
        }
    }
}

private fun fetchJson(url: String): Promise<JsAny> = js("fetch(url).then(r => r.json())")

private fun length(list: JsAny): Int = js("list.length")

private fun fontUrl(list: JsAny, index: Int): String = js("list[index].url")

private fun fontIndex(list: JsAny, index: Int): Int = js("list[index].index || 0")

/** Shows [text] over the canvas, or hides the message when null or empty. */
private fun showMessage(text: String?) {
    js("{ const m = document.getElementById('message'); if (!text) m.remove(); else m.textContent = text; }")
}

/** Tells a page driving the gallery (a test, a benchmark) that it runs, and how it draws. */
private fun exposeForTests(renderer: String) {
    js("window.kpuiReady = renderer")
}
