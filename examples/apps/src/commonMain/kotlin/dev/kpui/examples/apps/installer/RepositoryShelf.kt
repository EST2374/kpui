package dev.kpui.examples.apps.installer

import dev.kpui.examples.apps.SaidException
import kotlinx.coroutines.CancellationException
import java.io.File

/** Where [RepositoryShelf] keeps what it read, by its path in the repository. */
interface ShelfStore {
    suspend fun get(path: String): ByteArray?

    /** Keeps [bytes]; where there is no room for them, nothing happens. */
    suspend fun put(path: String, bytes: ByteArray)

    suspend fun paths(): Set<String>
    suspend fun remove(path: String)
}

/**
 * An F-Droid repository read without Java's library, for the browser: the same checks as the
 * desktop's `FdroidShelf` ([readSignedEntry], the index and every file by its hash). What was read
 * last is kept in [store], so that the apps are there without a network too; a kept file is
 * checked like one that was just fetched.
 */
class RepositoryShelf(
    /** The repository's address, ending in `/repo`. */
    address: String,
    /** The SHA-256 of the repository's signing certificate, in hex, with or without colons. */
    private val fingerprint: String,
    private val seals: Seals,
    private val store: ShelfStore,
    /** The folder for the APK that is about to be installed. */
    private val folder: File,
    /** Reads an address, or answers `null` where there is nothing; throws without a network. */
    private val fetch: suspend (address: String, progress: (Float) -> Unit) -> ByteArray?,
) : AppShelf {
    private val address = address.trimEnd('/')

    override val title: String = this.address.substringAfter("://")

    // What the index says of each APK, kept for apk().
    private var files: Map<String, IndexFile> = emptyMap()

    override suspend fun apps(): List<OfferedApp> {
        val entry = try {
            // No repository yet: it comes with the first release.
            fetch(address + ENTRY) {} ?: return emptyList()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            store.get(ENTRY) ?: throw e
        }
        val index = readSignedEntry(entry, fingerprint, seals)
        val apps = parseIndexV2(checked(index, "The repository's index does not match its signed entry; try again later").decodeToString())
        val offered = apps.map { found ->
            val icon = found.icon?.let { icon -> optional { checked(icon, "") } }
            OfferedApp(found.app.id, found.app.name, found.app.summary, found.app.versionName, found.app.versionCode, icon, found.apk.size)
        }
        files = apps.associate { it.app.id to it.apk }
        // The entry last: kept, it stands for files that are kept too.
        store.put(ENTRY, entry)
        val named = apps.flatMap { listOfNotNull(it.apk.name, it.icon?.name) } + index.name + ENTRY
        for (path in store.paths() - named.toSet()) store.remove(path)
        return offered
    }

    override suspend fun apk(app: OfferedApp, progress: (Float) -> Unit): File {
        val file = files[app.id] ?: throw SaidException("${app.name} is no longer in the repository")
        val bytes = checked(file, "The download of ${app.name} was not the file the repository names; nothing was installed", progress)
        progress(1f)
        folder.mkdirs()
        return File(folder, "${app.id}.apk").also { it.writeBytes(bytes) }
    }

    /** The bytes of [file], kept or fetched, whose hash is the one it should have; else [wrong] is said. */
    private suspend fun checked(file: IndexFile, wrong: String, progress: (Float) -> Unit = {}): ByteArray {
        store.get(file.name)?.takeIf { sha256(it) == file.sha256 }?.let { return it }
        val bytes = fetch(address + file.name, progress) ?: throw SaidException("The repository has nothing at ${file.name.substringAfterLast('/')} yet")
        if (sha256(bytes) != file.sha256) throw SaidException(wrong.ifEmpty { "Not the file the repository names" })
        store.put(file.name, bytes)
        return bytes
    }

    private suspend fun sha256(bytes: ByteArray) = hex(seals.digest("SHA-256", bytes))

    private suspend fun <T> optional(read: suspend () -> T): T? = try {
        read()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        null
    }

    private companion object {
        const val ENTRY = "/entry.jar"
    }
}
