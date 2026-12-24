package dev.kpui.editor.model

import dev.kpui.editor.model.lsp.ProcessLspTransport
import java.awt.Desktop
import java.net.URI

/** The user's web browser, on a computer. */
object Browser {
    /**
     * Opens [url] in it. Does not wait for it, and says nothing where there is none: the address
     * stands where it was clicked.
     */
    fun open(url: String) {
        Thread({
            runCatching {
                // AWT knows the browser only where GNOME's libraries are installed.
                val opener = ProcessLspTransport.find("xdg-open")
                if (opener != null) {
                    ProcessBuilder(opener.path, url).redirectErrorStream(true).redirectOutput(ProcessBuilder.Redirect.DISCARD).start()
                } else {
                    Desktop.getDesktop().browse(URI(url))
                }
            }
        }, "browser").apply { isDaemon = true }.start()
    }
}
