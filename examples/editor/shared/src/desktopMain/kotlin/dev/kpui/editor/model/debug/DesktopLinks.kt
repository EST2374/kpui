package dev.kpui.editor.model.debug

import dev.kpui.editor.model.lsp.LspTransport
import dev.kpui.editor.model.lsp.ProcessLspTransport
import java.io.File

/** [SocketLinks], and debug adapters as processes of this machine. */
object DesktopLinks : ByteLinks by SocketLinks {
    override suspend fun start(command: List<String>): LspTransport? {
        val program = ProcessLspTransport.find(command.first()) ?: return null
        return ProcessLspTransport(listOf(program.path) + command.drop(1), File(System.getProperty("user.home")))
    }
}
