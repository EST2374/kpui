package dev.kpui.examples.apps

import dev.kpui.examples.apps.installer.FdroidShelf
import dev.kpui.examples.apps.installer.InputStreamWithLength
import dev.kpui.examples.apps.installer.PROJECT_REPOSITORY_KEY
import dev.kpui.examples.apps.installer.RepositoryShelf
import dev.kpui.examples.apps.installer.Seals
import dev.kpui.examples.apps.installer.ShelfStore
import dev.kpui.examples.apps.installer.checkRecordedRepository
import java.io.ByteArrayInputStream
import java.io.File
import java.security.GeneralSecurityException
import java.security.KeyFactory
import java.security.KeyStore
import java.security.MessageDigest
import java.security.Signature
import java.security.spec.X509EncodedKeySpec
import java.util.jar.JarEntry
import java.util.jar.JarOutputStream
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking

/**
 * The installer reads an F-Droid repository as F-Droid's client does: a signed `entry.jar`, the
 * index it names by hash, and APKs by their hash. The repository here is made with the JDK's own
 * `keytool` and `jarsigner`, as `fdroid update` signs its entry.
 */
class InstallerRepositoryTest {
    private val dir = File("build/installer-repo").apply { deleteRecursively(); mkdirs() }

    private fun sha256(bytes: ByteArray) = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

    private fun tool(name: String, vararg arguments: String) {
        val program = File(System.getProperty("java.home"), "bin/$name")
        val process = ProcessBuilder(listOf(program.path) + arguments).redirectErrorStream(true).start()
        val output = process.inputStream.bufferedReader().readText()
        assertEquals(0, process.waitFor(), output)
    }

    /** A key in a keystore of its own, and the SHA-256 of its certificate, as F-Droid shows a repository's fingerprint. */
    private fun key(alias: String): Pair<File, String> {
        val store = File(dir, "$alias.p12")
        tool("keytool", "-genkeypair", "-storetype", "PKCS12", "-keystore", store.path, "-storepass", "secret1", "-alias", alias,
            "-keyalg", "RSA", "-keysize", "2048", "-validity", "30", "-dname", "CN=$alias")
        val loaded = KeyStore.getInstance("PKCS12").apply { store.inputStream().use { load(it, "secret1".toCharArray()) } }
        return store to sha256(loaded.getCertificate(alias).encoded)
    }

    private fun signedEntry(json: String, store: File, alias: String): ByteArray {
        val jar = File(dir, "entry-$alias.jar")
        JarOutputStream(jar.outputStream()).use { out ->
            out.putNextEntry(JarEntry("entry.json"))
            out.write(json.toByteArray())
            out.closeEntry()
        }
        tool("jarsigner", "-keystore", store.path, "-storepass", "secret1", jar.path, alias)
        return jar.readBytes()
    }

    private val apk = ByteArray(5000) { (it % 251).toByte() }

    private fun index(apkHash: String = sha256(apk)) = """
        {"repo": {"name": {"en-US": "kpui"}},
         "packages": {
          "dev.kpui.clock": {
            "metadata": {"name": {"en-US": "kpui Clock", "de-DE": "kpui Uhr"}, "summary": {"en-US": "Alarms and timers"}},
            "versions": {
              "aaa": {"file": {"name": "/dev.kpui.clock_1000.apk", "sha256": "0000", "size": 10}, "manifest": {"versionName": "0.1.0", "versionCode": 1000}},
              "bbb": {"file": {"name": "/dev.kpui.clock_1010.apk", "sha256": "$apkHash", "size": ${apk.size}}, "manifest": {"versionName": "0.1.1", "versionCode": 1010}}
            }
          },
          "dev.kpui.launcher": {
            "metadata": {"name": {"en-US": "kpui Launcher"}},
            "versions": {"ccc": {"file": {"name": "/dev.kpui.launcher_1000.apk", "sha256": "1111", "size": 20}, "manifest": {"versionName": "0.1.0", "versionCode": 1000}}}
          }
         }}
    """.trimIndent()

    private fun repository(entry: ByteArray, index: String): (String) -> InputStreamWithLength {
        val files = mapOf("/entry.jar" to entry, "/index-v2.json" to index.toByteArray(), "/dev.kpui.clock_1010.apk" to apk)
        return { url ->
            val bytes = files[url.removePrefix(ADDRESS)] ?: throw SaidException("The repository has nothing at $url yet")
            InputStreamWithLength(ByteArrayInputStream(bytes), bytes.size.toLong())
        }
    }

    private fun entryJson(index: String) = """{"timestamp": 1, "version": 20002, "index": {"name": "/index-v2.json", "sha256": "${sha256(index.toByteArray())}", "size": ${index.length}}}"""

    @Test
    fun theProjectRepositorysKeyIsBuiltIn() {
        // What readEntry compares against: 64 hex digits, as F-Droid's fingerprint is once its
        // spaces are gone. Empty or shorter, every installer would refuse the project's repository.
        assertTrue(Regex("[0-9a-f]{64}").matches(PROJECT_REPOSITORY_KEY), PROJECT_REPOSITORY_KEY)
    }

    @Test
    fun aSignedRepositoryOffersTheNewestVersionAndItsApk() {
        val (store, fingerprint) = key("repo")
        val index = index()
        val shelf = FdroidShelf(ADDRESS, fingerprint, File(dir, "cache"), repository(signedEntry(entryJson(index), store, "repo"), index))
        val apps = runBlocking { shelf.apps() }
        assertEquals(listOf("dev.kpui.launcher", "dev.kpui.clock"), apps.map { it.id })
        val clock = apps.last()
        assertEquals("kpui Clock", clock.name)
        assertEquals("0.1.1", clock.versionName)
        assertEquals(1010L, clock.versionCode)
        val shares = ArrayList<Float>()
        val file = runBlocking { shelf.apk(clock) { shares += it } }
        assertTrue(file.readBytes().contentEquals(apk))
        assertEquals(1f, shares.last())
        // A second phone takes the kept file.
        assertEquals(file, runBlocking { shelf.apk(clock) })
    }

    @Test
    fun anotherKeyIsRefused() {
        val (store, _) = key("stranger")
        val (_, fingerprint) = key("repo")
        val index = index()
        val shelf = FdroidShelf(ADDRESS, fingerprint, File(dir, "cache"), repository(signedEntry(entryJson(index), store, "stranger"), index))
        val failure = assertFailsWith<SaidException> { runBlocking { shelf.apps() } }
        assertTrue("not signed with the key" in reasonOf(failure), reasonOf(failure))
    }

    @Test
    fun anIndexThatWasChangedIsRefused() {
        val (store, fingerprint) = key("repo")
        val signed = entryJson(index())
        val changed = index().replace("0.1.1", "9.9.9")
        val shelf = FdroidShelf(ADDRESS, fingerprint, File(dir, "cache"), repository(signedEntry(signed, store, "repo"), changed))
        assertFailsWith<SaidException> { runBlocking { shelf.apps() } }
    }

    @Test
    fun anApkThatIsNotTheOneNamedIsNotKept() {
        val (store, fingerprint) = key("repo")
        val index = index(apkHash = "ff".repeat(32))
        val cache = File(dir, "cache-wrong")
        val shelf = FdroidShelf(ADDRESS, fingerprint, cache, repository(signedEntry(entryJson(index), store, "repo"), index))
        val clock = runBlocking { shelf.apps() }.first { it.id == "dev.kpui.clock" }
        val failure = assertFailsWith<SaidException> { runBlocking { shelf.apk(clock) } }
        assertTrue("nothing was installed" in reasonOf(failure))
        assertEquals(emptyList(), cache.listFiles().orEmpty().map { it.name })
    }

    @Test
    fun withoutAKnownKeyNothingIsRead() {
        val index = index()
        val shelf = FdroidShelf(ADDRESS, "", File(dir, "cache"), repository(ByteArray(0), index))
        assertFailsWith<SaidException> { runBlocking { shelf.apps() } }
    }

    /** The browser's way to read a repository, without `JarFile`; `jarsigner` and `RepositoryShelf` agree on every key and hash. */
    @Test
    fun aRepositoryIsReadWithoutJavasJarFileToo() = runBlocking {
        checkRecordedRepository(JavaSeals, MemoryStore(), File(dir, "browser"))

        val (store, fingerprint) = key("repo")
        val index = index()
        val fetch = repository(signedEntry(entryJson(index), store, "repo"), index)
        val shelf = RepositoryShelf(ADDRESS, fingerprint, JavaSeals, MemoryStore(), File(dir, "browser")) { address, _ -> fetch(address).stream.readBytes() }
        val apps = shelf.apps()
        assertEquals(listOf("dev.kpui.launcher", "dev.kpui.clock"), apps.map { it.id })
        assertTrue(shelf.apk(apps.last()).readBytes().contentEquals(apk))
    }

    private object JavaSeals : Seals {
        override suspend fun digest(algorithm: String, bytes: ByteArray): ByteArray = MessageDigest.getInstance(algorithm).digest(bytes)

        override suspend fun signedBy(publicKey: ByteArray, algorithm: String, signature: ByteArray, data: ByteArray): Boolean = try {
            Signature.getInstance(algorithm.replace("-", "") + "withRSA").run {
                initVerify(KeyFactory.getInstance("RSA").generatePublic(X509EncodedKeySpec(publicKey)))
                update(data)
                verify(signature)
            }
        } catch (e: GeneralSecurityException) {
            false
        }
    }

    private class MemoryStore : ShelfStore {
        private val files = HashMap<String, ByteArray>()
        override suspend fun get(path: String) = files[path]
        override suspend fun put(path: String, bytes: ByteArray) { files[path] = bytes }
        override suspend fun paths() = files.keys.toSet()
        override suspend fun remove(path: String) { files.remove(path) }
    }

    private companion object {
        const val ADDRESS = "https://example.org/fdroid/repo"
    }
}
