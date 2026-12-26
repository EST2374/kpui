package dev.kpui.editor.model

import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.launch
import platform.windows.SW_SHOWNORMAL
import platform.windows.ShellExecuteW

/** The user's web browser for the native editor on Windows, as `Browser` is on the JVM. */
@OptIn(ExperimentalForeignApi::class)
object WindowsBrowser {
    // Tests put their own here, so that no browser opens.
    internal var opener: (String) -> Unit = { url -> ShellExecuteW(null, "open", url, null, null, SW_SHOWNORMAL) }

    /**
     * Opens [url] in it, without waiting for it. Only web addresses: the shell opens whatever a
     * path names, a program too.
     */
    fun open(url: String) {
        if (!url.startsWith("https://") && !url.startsWith("http://")) return
        CoroutineScope(Dispatchers.IO).launch { opener(url) }
    }
}
