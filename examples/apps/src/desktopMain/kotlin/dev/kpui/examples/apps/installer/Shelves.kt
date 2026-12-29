package dev.kpui.examples.apps.installer

import dev.kpui.examples.apps.SaidException
import dev.kpui.examples.apps.weather.Json
import java.io.File
import java.io.InputStream
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.security.MessageDigest
import java.time.Duration
import java.util.Properties
import java.util.jar.JarFile

/** The released apps in the order they go out (docs/UPDATES-ROADMAP.md, "Which apps go first"). */
private val RELEASE_ORDER = listOf("launcher", "calculator", "clock", "photos", "calendar", "maps", "notes")

/**
 * The APKs of the last debug build in a checkout (`./gradlew :examples:released-apps:assembleDebug`),
 * to try the installer before anything is released. They are the `dev.kpui.<app>.dev` builds,
 * which sit beside a release and never take its place; names, texts and icons are the store
 * texts in `examples/released-apps/src/<app>/fastlane`, as the repository has them.
 */
class BuildShelf(private val checkout: File) : AppShelf {
    private val released = File(checkout, "examples/released-apps")

    override val title: String = "this checkout's debug build"

    override fun apps(): List<OfferedApp> {
        val folders = File(released, "src").listFiles { file -> File(file, "version.properties").isFile }.orEmpty()
            .sortedWith(compareBy({ RELEASE_ORDER.indexOf(it.name).let { at -> if (at < 0) Int.MAX_VALUE else at } }, { it.name }))
        return folders.mapNotNull { folder ->
            val apk = apkOf(folder.name).takeIf { it.isFile } ?: return@mapNotNull null
            val version = Properties().apply { File(folder, "version.properties").inputStream().use(::load) }
            val texts = File(folder, "fastlane/metadata/android/en-US")
            OfferedApp(
                id = "dev.kpui.${folder.name}.dev",
                name = File(texts, "title.txt").readTextOrNull() ?: folder.name,
                summary = File(texts, "short_description.txt").readTextOrNull() ?: "",
                versionName = version.getProperty("versionName") ?: "",
                versionCode = version.getProperty("versionCode")?.toLongOrNull() ?: 0L,
                icon = File(texts, "images/icon.png").takeIf { it.isFile }?.readBytes(),
                size = apk.length(),
            )
        }
    }

    override fun apk(app: OfferedApp, progress: (Float) -> Unit): File {
        val name = app.id.removePrefix("dev.kpui.").removeSuffix(".dev")
        return apkOf(name).takeIf { it.isFile }?.also { progress(1f) }
            ?: throw SaidException("The build of ${app.name} is gone; build it again")
    }

    private fun apkOf(app: String) = File(released, "build/outputs/apk/$app/debug/released-apps-$app-debug.apk")

    private fun File.readTextOrNull(): String? = takeIf { it.isFile }?.readText()?.trim()?.ifEmpty { null }

    companion object {
        /** The checkout above [start] that has the released apps, or `null` outside one. */
        fun checkoutAbove(start: File): File? =
            generateSequence(start.absoluteFile) { it.parentFile }.firstOrNull { File(it, "examples/released-apps/src").isDirectory }
    }
}

/**
 * An F-Droid repository, read as F-Droid's own client reads it: its `entry.jar` must be signed by
 * the key whose certificate has the SHA-256 [fingerprint], the index must have the hash that
 * `entry.json` names, and every icon and APK the hash in the index. Nothing is trusted only
 * because it came over HTTPS. APKs are kept in [cache], so that a second phone takes no second
 * download.
 */
class FdroidShelf(
    /** The repository's address, ending in `/repo`. */
    private val address: String,
    /** The SHA-256 of the repository's signing certificate, in hex, with or without colons. */
    private val fingerprint: String,
    private val cache: File = File(System.getProperty("user.home"), ".cache/kpui-installer"),
    private val fetch: (String) -> InputStreamWithLength = ::httpGet,
) : AppShelf {
    override val title: String = address.removePrefix("https://").removeSuffix("/")

    // What the index says of each APK, kept for apk().
    private val files = HashMap<String, IndexFile>()

    override fun apps(): List<OfferedApp> {
        val entry = readEntry(fetchBytes("/entry.jar"))
        val index = fetchBytes(entry.name)
        if (sha256(index) != entry.sha256) throw SaidException("The repository's index does not match its signed entry; try again later")
        val apps = parseIndexV2(String(index, Charsets.UTF_8))
        files.clear()
        return apps.map { found ->
            files[found.app.id] = found.apk
            val icon = found.icon?.let { icon -> runCatching { fetchBytes(icon.name) }.getOrNull()?.takeIf { sha256(it) == icon.sha256 } }
            OfferedApp(found.app.id, found.app.name, found.app.summary, found.app.versionName, found.app.versionCode, icon, found.apk.size)
        }
    }

    override fun apk(app: OfferedApp, progress: (Float) -> Unit): File {
        val file = files[app.id] ?: throw SaidException("${app.name} is no longer in the repository")
        cache.mkdirs()
        val kept = File(cache, file.name.substringAfterLast('/'))
        if (kept.isFile && sha256(kept.readBytes()) == file.sha256) return kept.also { progress(1f) }
        val part = File(cache, kept.name + ".part")
        val digest = MessageDigest.getInstance("SHA-256")
        fetch(address.trimEnd('/') + file.name).use { download ->
            val total = download.length ?: file.size
            part.outputStream().use { out ->
                val buffer = ByteArray(64 * 1024)
                var done = 0L
                while (true) {
                    val read = download.stream.read(buffer)
                    if (read < 0) break
                    out.write(buffer, 0, read)
                    digest.update(buffer, 0, read)
                    done += read
                    if (total != null && total > 0) progress((done.toFloat() / total).coerceAtMost(1f))
                }
            }
        }
        if (hex(digest.digest()) != file.sha256) {
            part.delete()
            throw SaidException("The download of ${app.name} was not the file the repository names; nothing was installed")
        }
        if (!part.renameTo(kept)) throw SaidException("The download could not be kept in ${cache.path}")
        return kept
    }

    private fun fetchBytes(path: String): ByteArray = fetch(address.trimEnd('/') + path).use { it.stream.readBytes() }

    /** The index that a signed `entry.jar` names. */
    internal data class Entry(val name: String, val sha256: String)

    internal fun readEntry(jar: ByteArray): Entry {
        val wanted = fingerprint.replace(":", "").lowercase()
        if (wanted.length != 64) throw SaidException("The repository's key is not known to this program yet")
        val file = File.createTempFile("entry", ".jar")
        try {
            file.writeBytes(jar)
            JarFile(file, true).use { opened ->
                val entry = opened.getJarEntry("entry.json") ?: throw SaidException("The repository has no signed entry")
                // The signers are known only once the entry was read to its end.
                val text = opened.getInputStream(entry).use { String(it.readBytes(), Charsets.UTF_8) }
                val signers = entry.codeSigners.orEmpty().map { signer -> sha256(signer.signerCertPath.certificates.first().encoded) }
                if (wanted !in signers) throw SaidException("The repository is not signed with the key it should have; nothing is installed from it")
                val index = (Json.parse(text) as? Map<*, *>)?.get("index") as? Map<*, *>
                val name = index?.get("name") as? String
                val sha = index?.get("sha256") as? String
                if (name == null || sha == null) throw SaidException("The repository's entry names no index")
                return Entry(name, sha.lowercase())
            }
        } catch (e: SecurityException) {
            throw SaidException("The repository's signature is broken; nothing is installed from it", e)
        } finally {
            file.delete()
        }
    }
}

/** A download, with its length where the server says it. */
class InputStreamWithLength(val stream: InputStream, val length: Long?) : AutoCloseable {
    override fun close() = stream.close()
}

private val http: HttpClient by lazy {
    HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(15)).followRedirects(HttpClient.Redirect.NORMAL).build()
}

private fun httpGet(url: String): InputStreamWithLength {
    val request = HttpRequest.newBuilder(URI(url)).timeout(Duration.ofMinutes(5)).header("User-Agent", "kpui-installer").GET().build()
    val response = http.send(request, HttpResponse.BodyHandlers.ofInputStream())
    if (response.statusCode() == 404) {
        response.body().close()
        throw SaidException("The repository has nothing at ${url.substringAfterLast('/')} yet")
    }
    if (response.statusCode() !in 200..299) {
        response.body().close()
        throw SaidException("The repository answered ${response.statusCode()}")
    }
    val length = response.headers().firstValueAsLong("Content-Length").let { if (it.isPresent) it.asLong else null }
    return InputStreamWithLength(response.body(), length)
}

/** A file the index names, by its path below the repository, its hash and its size. */
internal data class IndexFile(val name: String, val sha256: String, val size: Long?)

internal data class IndexedApp(val app: OfferedApp, val apk: IndexFile, val icon: IndexFile?)

/**
 * The apps of an F-Droid `index-v2.json`, each in its newest version, with the English texts
 * (or the first language there is). Their icons are not read here; [IndexedApp.icon] says where.
 */
internal fun parseIndexV2(text: String): List<IndexedApp> {
    val root = Json.parse(text) as? Map<*, *> ?: throw SaidException("The repository's index cannot be read")
    val packages = root["packages"] as? Map<*, *> ?: return emptyList()
    return packages.mapNotNull { (id, value) ->
        val pkg = value as? Map<*, *> ?: return@mapNotNull null
        val metadata = pkg["metadata"] as? Map<*, *> ?: emptyMap<String, Any?>()
        val newest = (pkg["versions"] as? Map<*, *>)?.values?.mapNotNull { it as? Map<*, *> }
            ?.maxByOrNull { ((it["manifest"] as? Map<*, *>)?.get("versionCode") as? Double) ?: -1.0 }
            ?: return@mapNotNull null
        val manifest = newest["manifest"] as? Map<*, *> ?: return@mapNotNull null
        val apk = fileOf(newest["file"]) ?: return@mapNotNull null
        val icon = fileOf(localized(metadata["icon"]))
        IndexedApp(
            OfferedApp(
                id = id as String,
                name = localized(metadata["name"]) as? String ?: id,
                summary = localized(metadata["summary"]) as? String ?: "",
                versionName = manifest["versionName"] as? String ?: "",
                versionCode = (manifest["versionCode"] as? Double)?.toLong() ?: 0L,
                icon = null,
                size = apk.size,
            ),
            apk,
            icon,
        )
    }.sortedBy { RELEASE_ORDER.indexOf(it.app.id.removePrefix("dev.kpui.")).let { at -> if (at < 0) Int.MAX_VALUE else at } }
}

private fun localized(value: Any?): Any? {
    val map = value as? Map<*, *> ?: return null
    return map["en-US"] ?: map["en"] ?: map.values.firstOrNull()
}

private fun fileOf(value: Any?): IndexFile? {
    val map = value as? Map<*, *> ?: return null
    val name = map["name"] as? String ?: return null
    val sha = map["sha256"] as? String ?: return null
    return IndexFile(name, sha.lowercase(), (map["size"] as? Double)?.toLong())
}

private fun sha256(bytes: ByteArray): String = hex(MessageDigest.getInstance("SHA-256").digest(bytes))

private fun hex(bytes: ByteArray): String = bytes.joinToString("") { "%02x".format(it) }
