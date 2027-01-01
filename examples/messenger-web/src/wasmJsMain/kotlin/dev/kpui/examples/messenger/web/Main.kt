package dev.kpui.examples.messenger.web

import dev.kpui.Kpui
import dev.kpui.ToggleInspector
import dev.kpui.backend.Backend
import dev.kpui.backend.DeviceInfo
import dev.kpui.examples.apps.AppLook
import dev.kpui.examples.apps.Feedback
import dev.kpui.examples.apps.chat.ChatBackend
import dev.kpui.examples.apps.chat.ChatModel
import dev.kpui.examples.apps.chat.ChatServer
import dev.kpui.examples.apps.chat.ChatView
import dev.kpui.examples.messenger.MatrixChats
import dev.kpui.rgb
import dev.kpui.web.BrowserStorage
import dev.kpui.web.BrowserWindow
import dev.kpui.web.WebFonts
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.await
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlin.js.Promise

/**
 * The messenger as a web page (MESSENGER-ROADMAP C14), in the page's `<canvas id="kpui-chat">`: the
 * chat of the example apps on a Matrix server of the user's, as the desktop's `--matrix` and the
 * phone's `ServerChatActivity` show it.
 *
 * People sign in with the name of their server: with a name and a password where it takes them,
 * or on the server's own page, which leads back here ([WebSignInBrowser]). The session, the key of
 * the chats and the recovery key are among the page's secrets (`BrowserSecrets`), the chats in the
 * browser's IndexedDB ([WebChatStore]), so a visit later finds them, also without a network. Only
 * one tab has the chats at a time.
 *
 * Fonts are listed in `fonts/fonts.json` next to this script. `?webgl` and `?cpu` in the address
 * say how the page draws, as for the other pages. Ctrl+Shift+I shows the inspector.
 */
fun main() {
    val base = scriptBase()
    val address = jsAddress()
    val browser = WebSignInBrowser(address, jsOwnAddress())
    // A server's word for a sign-in is good once and belongs in no history, nor in what "back" leads to.
    if (browser.isWayBack(address)) jsShowOwnAddress()
    Feedback.open = ::openBeside
    Feedback.platform = browserName()
    MainScope().launch {
        try {
            val fonts = loadFonts(base)
            Kpui.keymap.bind("ctrl-shift-i", ToggleInspector)
            BrowserStorage.install(APP)
            BrowserStorage.keepSecrets(APP)
            AppLook.keepIn(Kpui.settings(AppLook.STORE))
            val account = Backend(DeviceInfo(deviceName(), "web"), PageDownloads)
            val matrix = MatrixChats(BrowserDates, account, browser, store = WebChatStore(), inPage = true)
            val chats = object : ChatBackend by matrix {
                override suspend fun signInWithBrowser(server: ChatServer) {
                    browser.leavingFor(server)
                    matrix.signInWithBrowser(server)
                }
            }
            val model = ChatModel(chats, Kpui.settings("chat"), place = PageDownloads)
            val window = BrowserWindow.open("kpui-chat", fonts, background = rgb(0xFFFFFF)) { ChatView(model) }
            window.backButton = true
            model.watched = jsWatched()
            jsOnWatched { model.watched = jsWatched() }
            takeKeyboard()
            showMessage(null)
            exposeForTests(window.renderer.name.lowercase())
            // The server's page led back here: the sign-in goes on where it left.
            browser.begun?.let { server ->
                matrix.state.first { it.ready }
                if (!matrix.state.value.signedIn) model.signInWithBrowser(server)
            }
        } catch (e: Throwable) {
            showMessage("The chats could not start: ${e.message}")
            throw e
        }
    }
}

/** What the page's settings and secrets are kept under. */
private const val APP = "kpui-chat"

/** The fonts that `fonts/fonts.json` lists, both below [base]. */
private suspend fun loadFonts(base: String): WebFonts {
    val fonts = WebFonts()
    val list = fetchJson(base + "fonts/fonts.json").await<JsAny>()
    for (i in 0 until length(list)) fonts.load(base + fontUrl(list, i), fontIndex(list, i))
    return fonts
}

/**
 * The folder this script was loaded from, ending in a slash. `main` runs after the WebAssembly
 * has loaded, when `document.currentScript` is gone, so the script is found by its name.
 */
private fun scriptBase(): String = js(
    "(document.querySelector('script[src*=\"kpui-chat.js\"]')?.src || location.href).replace(/[^/]*([?#].*)?$/, '')",
)

private fun jsAddress(): String = js("location.href")

/** The page's address without what follows its path: where a server's page leads back to. */
private fun jsOwnAddress(): String = js("location.origin + location.pathname")

private fun jsShowOwnAddress() { js("history.replaceState(history.state, '', location.pathname)") }

/** Whether the user has the page before them: its tab is the one shown, in a window that has the keyboard. */
private fun jsWatched(): Boolean = js("document.visibilityState === 'visible' && document.hasFocus()")

private fun jsOnWatched(changed: () -> Unit) {
    js("{ document.addEventListener('visibilitychange', () => changed()); addEventListener('focus', () => changed()); addEventListener('blur', () => changed()); }")
}

/** What the user's other devices call this one: the browser and the system it runs on, as far as it says. */
private fun deviceName(): String = js(
    """(() => {
        const browser = (navigator.userAgent.match(/(Firefox|Edg|Chrome|Safari)[/]/) || ['', 'a browser'])[1].replace('Edg', 'Edge');
        const system = (navigator.userAgentData && navigator.userAgentData.platform) || (navigator.userAgent.match(/Android|iPhone|iPad|Windows|Mac OS X|Linux/) || [''])[0];
        return system ? browser + ' (' + system + ')' : browser;
    })()""",
)

/** Opens [address], a page or a `mailto:`, beside this page. */
private fun openBeside(address: String) {
    js("{ const a = document.createElement('a'); a.href = address; a.target = '_blank'; a.rel = 'noopener'; document.body.append(a); a.click(); a.remove(); }")
}

/** The browser as a report names it: "Firefox 146". */
private fun browserName(): String = js("(navigator.userAgent.match(/(Firefox|Edg|Chrome)[/][0-9]+/) || ['Browser'])[0].replace('/', ' ').replace('Edg ', 'Edge ')")

private fun fetchJson(url: String): Promise<JsAny> = js("fetch(url).then(r => r.json())")

private fun length(list: JsAny): Int = js("list.length")

private fun fontUrl(list: JsAny, index: Int): String = js("list[index].url")

private fun fontIndex(list: JsAny, index: Int): Int = js("list[index].index || 0")

/** Shows [text] over the canvas, or hides the message when null or empty. */
private fun showMessage(text: String?) {
    js("{ const m = document.getElementById('message'); if (m) { if (!text) m.remove(); else m.textContent = text; } }")
}

/** The app is all of the page, so keys go to it without a click first. */
private fun takeKeyboard() {
    js("if (document.activeElement === document.body) document.getElementById('kpui-chat').focus({ preventScroll: true })")
}

/** Tells a page driving this one (a test) that it runs, and how it draws. */
private fun exposeForTests(renderer: String) {
    js("window.kpuiReady = renderer")
}
