package dev.kpui.editor.model

import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.alloc
import kotlinx.cinterop.convert
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.withContext
import platform.posix.F_OK
import platform.posix.S_IFMT
import platform.posix.S_IFREG
import platform.posix.access
import platform.posix.mkdir
import platform.posix.rename
import platform.posix.stat
import platform.posix.unlink

/** [HistoryStore] as files in [folder], which is made when the first one is written and is only the user's to read. */
class FolderHistoryStore(private val folder: String) : HistoryStore {
    override suspend fun read(name: String): String? = if (access("$folder/$name", F_OK) == 0) PosixProjectFs.read("$folder/$name") else null

    override suspend fun write(name: String, text: String) {
        if (access(folder, F_OK) != 0) {
            var made = ""
            for (part in folder.split('/').filter { it.isNotEmpty() }) {
                made += "/$part"
                // 0700: what a project keeps to itself must not be read here instead.
                mkdir(made, 448u)
            }
        }
        // Beside it first: a program that is ended while it writes leaves the old one.
        PosixProjectFs.write("$folder/$name.new", text)
        check(rename("$folder/$name.new", "$folder/$name") == 0) { "Cannot write $folder/$name" }
    }

    override suspend fun delete(name: String) {
        unlink("$folder/$name")
    }

    @OptIn(ExperimentalForeignApi::class)
    override suspend fun entries(): List<HistoryStore.Entry> = withContext(Dispatchers.IO) {
        if (access(folder, F_OK) != 0) return@withContext emptyList()
        PosixProjectFs.list(folder).mapNotNull { entry ->
            memScoped {
                val info = alloc<stat>()
                if (stat(entry.path, info.ptr) != 0 || info.st_mode.toInt() and S_IFMT != S_IFREG) null
                else HistoryStore.Entry(entry.name, info.st_size.convert(), info.st_mtim.tv_sec * 1000L)
            }
        }
    }
}
