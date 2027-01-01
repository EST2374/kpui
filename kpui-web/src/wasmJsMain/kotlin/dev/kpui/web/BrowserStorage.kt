package dev.kpui.web

import dev.kpui.ExperimentalKpuiApi
import dev.kpui.Kpui
import dev.kpui.SettingsHost

/**
 * Where a page keeps [Kpui.settings]. Every page of a site shares one `localStorage`, so a page
 * names its program once at the start, as a desktop program does:
 *
 * ```
 * fun main() {
 *     BrowserStorage.install("my-app")
 *     ...
 * }
 * ```
 *
 * A page has no place for secrets by itself: what a script can read, any script of the site can.
 * One that serves no scripts but its own can choose [keepSecrets].
 */
object BrowserStorage {
    /**
     * Keeps the settings of the program [app] in the browser's `localStorage`
     * ([LocalStorageSettingsHost]). Call it before the first use of [Kpui.settings].
     */
    @OptIn(ExperimentalKpuiApi::class)
    fun install(app: String) {
        Kpui.settingsHost = LocalStorageSettingsHost(app)
    }

    /**
     * Keeps [Kpui.secrets] of the program [app] in the browser too ([BrowserSecrets], which says
     * what that guards against and what not). Call it before the first use of [Kpui.secrets].
     */
    @OptIn(ExperimentalKpuiApi::class)
    fun keepSecrets(app: String) {
        Kpui.secrets.host = BrowserSecrets(app)
    }
}

/**
 * Keeps [dev.kpui.SettingsStore] in the browser's `localStorage`, a value under
 * `app/store/key`. What is there stays until the user clears the site's data. A browser that
 * gives a page no storage (some do in private windows, and all do when it is full) keeps
 * nothing: the settings then last as long as the page.
 */
@ExperimentalKpuiApi
class LocalStorageSettingsHost(private val app: String) : SettingsHost {
    override fun read(name: String): Map<String, String> {
        val prefix = "$app/$name/"
        val values = HashMap<String, String>()
        for (i in 0 until jsStoredCount()) {
            val key = jsStoredKey(i) ?: continue
            if (key.startsWith(prefix)) values[key.substring(prefix.length)] = jsStored(key) ?: continue
        }
        return values
    }

    override fun write(name: String, key: String, value: String?) {
        if (value == null) jsForget("$app/$name/$key") else jsStore("$app/$name/$key", value)
    }
}

// Asking for localStorage itself throws where the browser refuses it, so every one of these tries.
private fun jsStoredCount(): Int = js("(() => { try { return localStorage.length; } catch (e) { return 0; } })()")

private fun jsStoredKey(index: Int): String? = js("(() => { try { return localStorage.key(index); } catch (e) { return null; } })()")

private fun jsStored(key: String): String? = js("(() => { try { return localStorage.getItem(key); } catch (e) { return null; } })()")

private fun jsStore(key: String, value: String) { js("{ try { localStorage.setItem(key, value); } catch (e) {} }") }

private fun jsForget(key: String) { js("{ try { localStorage.removeItem(key); } catch (e) {} }") }
