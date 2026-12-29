package dev.kpui.examples.isle.web

import dev.kpui.examples.apps.installer.InstallerModel
import dev.kpui.examples.apps.installer.InstallerView
import dev.kpui.examples.apps.installer.PROJECT_REPOSITORY_KEY
import dev.kpui.examples.apps.installer.RepositoryShelf
import dev.kpui.examples.apps.installer.adb.DirectBridge
import java.io.File
import kotlinx.coroutines.MainScope

/**
 * The installer of roadmap R12 as a page: it speaks to the phone by itself ([DirectBridge] on
 * [WebUsbPhones]) and takes the apps from the F-Droid repository that is published beside it,
 * `/fdroid/repo` next to `/try/`.
 */
internal fun installerPage(): RunningApp {
    val (address, fingerprint) = installerRepository(pageAddress())
    val shelf = RepositoryShelf(address, fingerprint, WebSeals, WebShelfStore(), File("/tmp/installer"), ::fetchFile)
    var key: WebAdbKey? = null
    val bridge = DirectBridge(WebUsbPhones, { key ?: WebAdbKey.load().also { key = it } }, MainScope())
    val model = InstallerModel(shelf, bridge)
    return RunningApp(InstallerView(model), resume = model::start)
}

/**
 * The repository that the page at [page] installs from, and its key's fingerprint. Another one can be
 * named (`?repo=...&fingerprint=...`) only while developing, on a page from this computer: on the
 * site, a link would otherwise choose what is put on somebody's phone.
 */
internal fun installerRepository(page: String): Pair<String, String> {
    val named = if (isLocal(page)) queryOf(page, "repo") else ""
    return if (named.isNotEmpty()) named to queryOf(page, "fingerprint") else beside(page) to PROJECT_REPOSITORY_KEY
}

private fun pageAddress(): String = js("location.href")

private fun isLocal(page: String): Boolean = js("['localhost', '127.0.0.1', '[::1]'].includes(new URL(page).hostname)")

private fun queryOf(page: String, name: String): String = js("new URL(page).searchParams.get(name) || ''")

private fun beside(page: String): String = js("new URL('../fdroid/repo', page.replace(/[?#].*$/, '')).href")
