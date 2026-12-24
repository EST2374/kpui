package dev.kpui.editor.model

import dev.kpui.editor.model.lsp.PosixLspTransport
import kotlinx.cinterop.ByteVar
import kotlinx.cinterop.CPointer
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.IntVar
import kotlinx.cinterop.alloc
import kotlinx.cinterop.allocArrayOf
import kotlinx.cinterop.cstr
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import kotlinx.cinterop.value
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.launch
import platform.linux.posix_spawn
import platform.linux.posix_spawn_file_actions_addopen
import platform.linux.posix_spawn_file_actions_destroy
import platform.linux.posix_spawn_file_actions_init
import platform.linux.posix_spawn_file_actions_t
import platform.posix.O_WRONLY
import platform.posix.__environ
import platform.posix.waitpid

/** The user's web browser for the native editor, as `Browser` is on the JVM. */
@OptIn(ExperimentalForeignApi::class)
object PosixBrowser {
    // Tests put a program of their own here.
    internal var opener: String? = PosixLspTransport.find("xdg-open")

    /** Opens [url] in it, without waiting for it; does nothing where `xdg-open` is not installed. */
    fun open(url: String) {
        val program = opener ?: return
        CoroutineScope(Dispatchers.IO).launch {
            val pid = memScoped {
                val actions = alloc<posix_spawn_file_actions_t>()
                posix_spawn_file_actions_init(actions.ptr)
                for (fd in 1..2) posix_spawn_file_actions_addopen(actions.ptr, fd, "/dev/null", O_WRONLY, 0u)
                val argv = allocArrayOf(listOf(program, url).map { it.cstr.getPointer(this) } + listOf<CPointer<ByteVar>?>(null))
                val child = alloc<IntVar>()
                val started = posix_spawn(child.ptr, program, actions.ptr, null, argv, __environ)
                posix_spawn_file_actions_destroy(actions.ptr)
                if (started == 0) child.value else return@launch
            }
            // Until the browser closes, where it was not running before; nobody waits for that.
            waitpid(pid, null, 0)
        }
    }
}
