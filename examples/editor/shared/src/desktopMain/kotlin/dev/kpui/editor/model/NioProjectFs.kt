package dev.kpui.editor.model

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.Paths
import kotlin.io.path.isDirectory
import kotlin.io.path.name
import kotlin.io.path.readText
import kotlin.io.path.writeText

/** [ProjectFs] on the desktop's file system, through `java.nio`; paths are the system's own. */
object NioProjectFs : ProjectFs {
    override suspend fun list(path: String): List<FsEntry> = withContext(Dispatchers.IO) {
        Files.list(Paths.get(path)).use { entries ->
            entries.map { FsEntry(it.name, it.toString(), it.isDirectory()) }.toList()
        }.sortedForListing()
    }

    override suspend fun read(path: String): String = withContext(Dispatchers.IO) { Path.of(path).readText() }

    override suspend fun write(path: String, text: String) {
        withContext(Dispatchers.IO) { Path.of(path).writeText(text) }
    }
}
