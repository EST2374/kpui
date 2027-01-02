package dev.kpui.examples.apps.skins

import dev.kpui.examples.platform.Folder
import dev.kpui.examples.platform.IOException
import dev.kpui.examples.platform.waitingDispatcher
import dev.kpui.skin.SkinFiles
import dev.kpui.skin.SkinPackage
import kotlinx.coroutines.withContext

/** Keeps the files of an app's skins that have pictures in [folder], which is theirs alone. */
class SkinFolder(private val folder: Folder) : SkinFiles {
    override suspend fun list(): List<String> = withContext(waitingDispatcher) { folder.list().orEmpty().filter { !it.isFolder }.map { it.name } }

    override suspend fun read(name: String): ByteArray? = withContext(waitingDispatcher) { if (folder.exists(name)) folder.read(name) else null }

    override suspend fun write(name: String, bytes: ByteArray) = withContext(waitingDispatcher) { folder.write(name, bytes) }

    override suspend fun delete(name: String) {
        withContext(waitingDispatcher) { folder.delete(name) }
    }
}

/**
 * The skin that a designer is working on, for [SkinHost.follow][dev.kpui.skin.SkinHost.follow]: the
 * file [name] in [folder], a manifest with its pictures in the folder `assets` beside it, or a ZIP
 * file of both. It is asked several times a second, and reads the files only when one has changed.
 */
class DesignedSkin(private val folder: Folder, private val name: String) {
    private var stamp: List<Any>? = null
    private var last: SkinPackage? = null

    /** The skin as it is now, or `null` while it cannot be read: an editor may be halfway through saving it. */
    suspend fun read(): SkinPackage? = withContext(waitingDispatcher) {
        try {
            val file = folder.entry(name) ?: return@withContext null
            val isZip = name.endsWith(".zip", ignoreCase = true)
            val pictures = if (isZip) emptyList() else folder.list(ASSETS).orEmpty().filter { !it.isFolder && SkinPackage.isPicture(it.name) }.sortedBy { it.name }
            val now = (pictures + file).flatMap { listOf(it.name, it.modified, it.size) }
            if (now != stamp) {
                last = when {
                    file.size > SkinPackage.MAX_BYTES -> null
                    isZip -> SkinPackage.read(folder.read(name))
                    // One that is too large is left out as in a ZIP file, and the check says that it is missing.
                    else -> SkinPackage(
                        folder.read(name).decodeToString(),
                        pictures.filter { it.size <= SkinPackage.MAX_BYTES }.associate { it.name to folder.read("$ASSETS/${it.name}") },
                    )
                }
                stamp = now
            }
            last
        } catch (e: IOException) {
            null
        }
    }

    private companion object {
        const val ASSETS = "assets"
    }
}
