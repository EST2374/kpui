package dev.kpui.examples.messenger

import de.connect2x.trixnity.utils.toByteArray
import de.connect2x.trixnity.utils.toByteArrayFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.runBlocking
import okio.FileSystem
import okio.Path.Companion.toOkioPath
import java.io.File
import java.io.IOException
import java.nio.file.Files
import kotlin.random.Random
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class KeptMediaTest {
    private val folder: File = Files.createTempDirectory("media").toFile()
    private val key = Random(1).nextBytes(32)

    @AfterTest
    fun remove() {
        folder.deleteRecursively()
    }

    private suspend fun open(with: ByteArray = key, room: Long = KeptMedia.ROOM) =
        KeptMedia(FileSystem.SYSTEM, folder.toOkioPath() / "files", with, room).also { it.init(kotlinx.coroutines.GlobalScope) }

    private val files get() = File(folder, "files").listFiles()!!.toList()

    private suspend fun KeptMedia.read(url: String) = getMedia(url)?.toByteArray(null, null, null)

    @Test
    fun aFileIsThereAfterAStartAndNobodyElseReadsIt() = runBlocking {
        val words = "a letter to somebody ".repeat(20_000).encodeToByteArray()
        open().addMedia("mxc://server/one", words.toByteArrayFlow())
        val kept = open()
        assertContentEquals(words, kept.read("mxc://server/one"))
        assertContentEquals(words, kept.read("mxc://server/one"), "a second time")
        assertNull(kept.getMedia("mxc://server/two"))
        val file = files.single()
        assertFalse("letter" in file.readText(Charsets.ISO_8859_1))
        assertFalse("server" in file.name || "one" in file.name)
        assertNull(open(with = ByteArray(32)).getMedia("mxc://server/one"), "another key doesn't even find it")
    }

    @Test
    fun whatWasSentGetsItsNewNameAndWhatFailsLeavesNothing() = runBlocking {
        val kept = open()
        kept.addMedia("upload://a", byteArrayOf(1, 2, 3).toByteArrayFlow())
        kept.changeMediaUrl("upload://a", "mxc://server/a")
        assertNull(kept.getMedia("upload://a"))
        assertContentEquals(byteArrayOf(1, 2, 3), kept.read("mxc://server/a"))
        assertFailsWith<IOException> { kept.addMedia("mxc://server/b", flow { emit(ByteArray(10)); throw IOException("gone") }) }
        assertEquals(1, files.size)
        kept.addMedia("mxc://server/empty", ByteArray(0).toByteArrayFlow())
        assertContentEquals(ByteArray(0), kept.read("mxc://server/empty"))
        kept.deleteMedia("mxc://server/a")
        kept.deleteMedia("mxc://server/never")
        kept.deleteAll()
        assertTrue(files.isEmpty())
    }

    @Test
    fun theOldestGoButNotWhatWaitsToBeSent() = runBlocking {
        val kept = open()
        for (name in listOf("upload://waits", "mxc://s/old", "mxc://s/new")) kept.addMedia(name, ByteArray(1_000).toByteArrayFlow())
        val old = files.first { !it.name.startsWith("waits-") }
        for (file in files) file.setLastModified(if (file == old || file.name.startsWith("waits-")) 1_000_000 else 2_000_000)
        val again = open(room = 1_500)
        assertFalse(old.exists())
        assertEquals(2, files.size)
        assertEquals(1_000, again.read("upload://waits")?.size)
    }
}
