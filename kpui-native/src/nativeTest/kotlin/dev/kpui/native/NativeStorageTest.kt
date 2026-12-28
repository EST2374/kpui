package dev.kpui.native

import dev.kpui.ExperimentalKpuiApi
import dev.kpui.SettingsStore
import kotlin.random.Random
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.convert
import kotlinx.cinterop.toKString
import kotlinx.cinterop.usePinned
import platform.posix.fclose
import platform.posix.fopen
import platform.posix.fread
import platform.posix.fwrite
import platform.posix.getenv
import platform.posix.remove
import platform.posix.rmdir

/** A folder of its own for a test, under the system's for such, and what the test left in it gone at the end. */
internal class TestFolder {
    val path: String = run {
        val base = sequenceOf("TMPDIR", "TEMP", "TMP").firstNotNullOfOrNull { getenv(it)?.toKString()?.takeIf(String::isNotEmpty) } ?: "/tmp"
        "$base/kpui-storage-${Random.nextLong().toULong().toString(16)}".also(::makeFolder)
    }
    private val made = ArrayList<String>()

    /** Names a file or folder below, which [clear] removes if the test made it. */
    fun at(name: String): String = "$path/$name".also(made::add)

    fun clear() {
        // Deepest first; remove takes files and rmdir empty folders, and each ignores the other's.
        for (entry in made.sortedByDescending { it.length }) { remove(entry); rmdir(entry) }
        rmdir(path)
    }
}

internal fun bytesOf(path: String): ByteArray? {
    val file = fopen(path, "rb") ?: return null
    val buffer = ByteArray(64 * 1024)
    val count = buffer.usePinned { fread(it.addressOf(0), 1.convert(), buffer.size.convert(), file) }.toInt()
    fclose(file)
    return buffer.copyOf(count)
}

internal fun put(path: String, bytes: ByteArray) {
    val file = assertNotNull(fopen(path, "wb"), path)
    bytes.usePinned { fwrite(it.addressOf(0), 1.convert(), bytes.size.convert(), file) }
    fclose(file)
}

@OptIn(ExperimentalKpuiApi::class)
class NativeStorageTest {
    private val folder = TestFolder()

    @AfterTest
    fun tearDown() = folder.clear()

    @Test
    fun fileSettingsSurviveTheProgram() {
        val app = folder.at("app")
        val file = folder.at("app/notes.properties")
        val first = SettingsStore("notes", FileSettingsHost(app))
        first["pinned"] = "a\nb"
        first.setLines("history", listOf("1+1 = 2", "x = y\\z"))
        first["gone"] = "soon"
        first.remove("gone")

        assertNotNull(bytesOf(file))
        assertNull(bytesOf("$file.new"), "written beside the file and moved into place")

        val next = SettingsStore("notes", FileSettingsHost(app))
        assertEquals("a\nb", next["pinned"])
        assertEquals(listOf("1+1 = 2", "x = y\\z"), next.lines("history"))
        assertNull(next["gone"])
    }

    @Test
    fun theFileIsTheOneTheJvmsProgramKeeps() {
        val file = folder.at("settings.properties")
        // As Java's Properties.store writes it: the date first, one byte per character, the rest escaped.
        put(file, "#Sun Dec 27 16:24:40 UTC 2026\ncolumns=4\ncity=K\\u00F6ln\nnote=a\\:b\\=c\n".encodeToByteArray() + "raw=Gr\u00f6\u00dfe\n".map { it.code.toByte() })
        val host = FileSettingsHost(folder.path)
        assertEquals(mapOf("columns" to "4", "city" to "Köln", "note" to "a:b=c", "raw" to "Größe"), host.read("settings"))

        host.write("settings", "city", "東京")
        host.write("settings", "raw", null)
        assertContentEquals("city=\\u6771\\u4EAC\ncolumns=4\nnote=a\\:b\\=c\n".encodeToByteArray(), bytesOf(file))
    }

    @Test
    fun theFolderIsMadeWithThoseAboveIt() {
        folder.at("a")
        folder.at("a/b")
        val app = folder.at("a/b/app")
        val file = folder.at("a/b/app/settings.properties")
        FileSettingsHost(app).write("settings", "key", "value")
        assertContentEquals("key=value\n".encodeToByteArray(), bytesOf(file))
    }

    @Test
    fun aStoreNameIsAFileName() {
        val host = FileSettingsHost(folder.path)
        assertFailsWith<IllegalArgumentException> { host.write("../escape", "a", "b") }
        assertFailsWith<IllegalArgumentException> { host.read("") }
    }

    @Test
    fun anUnreadableFileCountsAsEmpty() {
        put(folder.at("broken.properties"), "key=\\u12".encodeToByteArray())
        assertEquals(emptyMap(), FileSettingsHost(folder.path).read("broken"))
    }

    @Test
    fun whereNothingCanBeWrittenTheValuesLastForTheRun() {
        // A file where the folder should be.
        put(folder.at("taken"), byteArrayOf(1))
        val host = FileSettingsHost("${folder.path}/taken/app")
        val store = SettingsStore("settings", host)
        store["key"] = "value"
        assertEquals("value", store["key"])
        assertEquals(mapOf("key" to "value"), host.read("settings"))
        assertEquals(emptyMap(), FileSettingsHost("${folder.path}/taken/app").read("settings"))
    }
}
