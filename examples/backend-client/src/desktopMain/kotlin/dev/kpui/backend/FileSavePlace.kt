package dev.kpui.backend

import dev.kpui.Window
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import java.io.File
import java.io.OutputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/**
 * Keeps a download in the file that [choose] answers with, for a suggested name, or `null` for none:
 * a computer's save dialog. The download grows beside that place under another name and readable by
 * this user only, so that a file already there is only replaced by a whole one.
 */
class FileSavePlace(private val choose: (name: String) -> File?) : SavePlace {
    override suspend fun save(window: Window, name: String, write: suspend (OutputStream) -> Unit): Boolean {
        val to = choose(name)?.absoluteFile?.toPath() ?: return false
        val part = withContext(Dispatchers.IO) { Files.createTempFile(to.parent, ".kpui-", ".part") }
        try {
            val out = withContext(Dispatchers.IO) { Files.newOutputStream(part) }
            try {
                write(out)
            } finally {
                withContext(NonCancellable + Dispatchers.IO) { out.close() }
            }
            withContext(Dispatchers.IO) { Files.move(part, to, StandardCopyOption.REPLACE_EXISTING) }
        } finally {
            withContext(NonCancellable + Dispatchers.IO) { Files.deleteIfExists(part) }
        }
        return true
    }
}
