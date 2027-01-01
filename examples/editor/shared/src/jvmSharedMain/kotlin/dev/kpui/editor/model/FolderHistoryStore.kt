package dev.kpui.editor.model

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException

/** [HistoryStore] as files in [folder], which is made when the first one is written and is only the user's to read. */
class FolderHistoryStore(private val folder: File) : HistoryStore {
    override suspend fun read(name: String): String? = withContext(Dispatchers.IO) {
        File(folder, name).takeIf { it.isFile }?.readText()
    }

    override suspend fun write(name: String, text: String): Unit = withContext(Dispatchers.IO) {
        if (folder.mkdirs()) {
            // What a project keeps to itself must not be read here instead.
            folder.setReadable(false, false)
            folder.setExecutable(false, false)
            folder.setReadable(true, true)
            folder.setExecutable(true, true)
        }
        // Beside it first: a program that is ended while it writes leaves the old one.
        val beside = File(folder, "$name.new")
        beside.writeText(text)
        val file = File(folder, name)
        // Windows renames onto no file that is there.
        if (!beside.renameTo(file) && !(file.delete() && beside.renameTo(file))) throw IOException("Cannot write $file")
    }

    override suspend fun delete(name: String) {
        withContext(Dispatchers.IO) { File(folder, name).delete() }
    }

    override suspend fun entries(): List<HistoryStore.Entry> = withContext(Dispatchers.IO) {
        folder.listFiles().orEmpty().filter { it.isFile }.map { HistoryStore.Entry(it.name, it.length(), it.lastModified()) }
    }
}
