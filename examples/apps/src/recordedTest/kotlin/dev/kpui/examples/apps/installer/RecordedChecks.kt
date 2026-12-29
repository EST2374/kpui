package dev.kpui.examples.apps.installer

import dev.kpui.examples.apps.SaidException
import dev.kpui.examples.apps.installer.adb.AdbConnection
import dev.kpui.examples.apps.installer.adb.AdbKey
import dev.kpui.examples.apps.installer.adb.AdbPipe
import java.io.File
import kotlin.io.encoding.Base64
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

// The same checks for the JVM (AdbProtocolTest, InstallerRepositoryTest) and the browser
// (WebInstallerTest), whose keys, hashes and signatures come from different libraries.

/** Connects with [key], which is [RecordedAdb]'s, and asks what `adb` asked: every byte is as `adb` sent it. */
internal suspend fun checkAgainstRecordedAdb(key: AdbKey) {
    val phone = ArrayDeque(
        listOf(
            RecordedAdb.TOKEN, RecordedAdb.SECOND_TOKEN, RecordedAdb.PHONES_HELLO,
            // The stream's number at this end is 1 here, where the recorded `adb` had come to 5.
            renumbered(RecordedAdb.OPENED), renumbered(RecordedAdb.PRINTED), renumbered(RecordedAdb.CLOSED),
        ).map { it.hexToByteArray() },
    )
    val sent = ArrayList<String>()
    val pipe = object : AdbPipe {
        private var rest = ""
        override suspend fun send(bytes: ByteArray) {
            // Header and payload go in a transfer each; written down they are one packet.
            if (rest.isEmpty() && bytes.size == 24 && bytes.copyOfRange(12, 16).any { it != 0.toByte() }) { rest = bytes.toHexString(); return }
            sent += rest + bytes.toHexString()
            rest = ""
        }

        override suspend fun receive(size: Int): ByteArray = phone.removeFirst()
        override fun close() {}
    }
    var asked = 0
    val connection = AdbConnection.open(pipe, key) { asked++ }
    assertEquals("device", connection.state)
    assertEquals("SM-S928B", connection.properties["ro.product.model"])
    assertEquals(1, asked)
    assertEquals(listOf(RecordedAdb.SIGNATURE, RecordedAdb.PUBLIC_KEY), sent.drop(1))

    sent.clear()
    assertEquals(PhoneInfo("Samsung", "17"), parseAbout(connection.shell(ABOUT_COMMAND)))
    // Once connected, `adb` leaves the checksum (the header's fifth number) at zero.
    assertEquals(listOf(renumbered(RecordedAdb.OPEN), renumbered(RecordedAdb.TAKEN), renumbered(RecordedAdb.CLOSED_TOO)), sent.map { it.replaceRange(32, 40, "00000000") })
}

/** [packet] with the stream 1 instead of 5 at the computer's end: the second number where the computer sent it, the third else. */
private fun renumbered(packet: String): String = if (packet.startsWith("05000000", 8)) packet.replaceRange(8, 16, "01000000") else packet.replaceRange(16, 24, "01000000")

/** Reads [RecordedRepository] with [seals], from the network and then from [store] alone, and refuses what was changed in it. */
internal suspend fun checkRecordedRepository(seals: Seals, store: ShelfStore, folder: File) {
    val entry = Base64.decode(RecordedRepository.ENTRY)
    val apk = RecordedRepository.APK.repeat(20).encodeToByteArray()
    val site = HashMap<String, ByteArray>()
    var online = true
    fun shelf(fingerprint: String = RecordedRepository.FINGERPRINT, kept: ShelfStore = store) = RepositoryShelf("https://example.org/fdroid/repo", fingerprint, seals, kept, folder) { address, progress ->
        if (!online) throw SaidException("No network")
        progress(0.5f)
        site[address.removePrefix("https://example.org/fdroid/repo")]
    }

    assertEquals(emptyList(), shelf().apps(), "before the first release")
    site["/entry.jar"] = entry
    site["/index-v2.json"] = RecordedRepository.INDEX.encodeToByteArray()
    site["/dev.kpui.clock_1000.apk"] = apk
    store.put("/dev.kpui.clock_900.apk", apk)

    val first = shelf()
    val clock = first.apps().single()
    assertEquals("dev.kpui.clock kpui Clock 0.1.0 1000", "${clock.id} ${clock.name} ${clock.versionName} ${clock.versionCode}")
    val shares = ArrayList<Float>()
    assertTrue(first.apk(clock) { shares += it }.readBytes().contentEquals(apk))
    assertEquals(listOf(0.5f, 1f), shares)
    assertEquals(setOf("/entry.jar", "/index-v2.json", "/dev.kpui.clock_1000.apk"), store.paths(), "without the version that is gone")

    // Without a network all is there still, checked as before.
    online = false
    assertTrue(shelf().run { apk(apps().single()) }.readBytes().contentEquals(apk))
    store.put("/dev.kpui.clock_1000.apk", ByteArray(3))
    assertFailsWith<SaidException> { shelf().run { apk(apps().single()) } }
    online = true

    val empty = object : ShelfStore {
        override suspend fun get(path: String) = null
        override suspend fun put(path: String, bytes: ByteArray) {}
        override suspend fun paths() = emptySet<String>()
        override suspend fun remove(path: String) {}
    }
    suspend fun refused(says: String, fingerprint: String = RecordedRepository.FINGERPRINT) {
        val failure = assertFailsWith<SaidException> { shelf(fingerprint, empty).run { apk(apps().single()) } }
        assertTrue(says in failure.message!!, failure.message)
    }
    refused("not known", fingerprint = "")
    refused("not signed with the key", fingerprint = RecordedRepository.FINGERPRINT.reversed())
    site["/dev.kpui.clock_1000.apk"] = apk + 0
    refused("nothing was installed")
    site["/index-v2.json"] = RecordedRepository.INDEX.replace("0.1.0", "9.9.9").encodeToByteArray()
    refused("does not match its signed entry")
    site["/entry.jar"] = entry.copyOf(entry.size / 2)
    refused("signature is broken")
    site["/index-v2.json"] = RecordedRepository.INDEX.encodeToByteArray()

    // Every file of the jar is under the signature: one byte of any changed, and it is refused.
    var changed = 0
    for (at in entry.indices step 97) {
        site["/entry.jar"] = entry.copyOf().also { it[at] = (it[at] + 1).toByte() }
        val apps = try { shelf(kept = empty).apps() } catch (e: SaidException) { changed++; continue }
        // What the archive says beside its files (times, attributes) is not.
        assertEquals("0.1.0", apps.single().versionName)
    }
    assertTrue(changed > entry.size / 97 / 2, "$changed of ${entry.size / 97} refused")
}
