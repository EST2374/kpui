package dev.kpui.shell

import kotlinx.cinterop.alloc
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import platform.posix.*

private val PICTURES = setOf("png", "jpg", "jpeg", "webp")

/** The pictures right in the folder [path], by their names. */
internal fun picturesIn(path: String): List<String> =
    listFiles(path).filter { !it.startsWith('.') && it.substringAfterLast('.', "").lowercase() in PICTURES }.sortedBy { it.lowercase() }

/** The folder [typed] names, a whole path or one from [home] with `~`; null for one that is not there or may not be read. */
internal fun folderAt(typed: String, home: String): Folder? {
    val whole = typed.trim().let { if (it == "~" || it.startsWith("~/")) home + it.drop(1) else it }
    if (!whole.startsWith("/")) return null
    val path = whole.trimEnd('/').ifEmpty { "/" }
    if (!isFolder(path) || access(path, R_OK or X_OK) != 0) return null
    val folder = Folder(path, emptyList(), picturesIn(path).size)
    // Hidden ones are found by typing their name.
    return folder.copy(folders = listFiles(path).filter { !it.startsWith('.') && isFolder(folder.inside(it)) }.sortedBy { it.lowercase() })
}

private fun isFolder(path: String): Boolean = memScoped {
    val about = alloc<stat>()
    stat(path, about.ptr) == 0 && about.st_mode.toInt() and S_IFMT == S_IFDIR
}
