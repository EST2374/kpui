package dev.kpui.examples.apps

import dev.kpui.Image
import dev.kpui.ImageRequest
import dev.kpui.examples.apps.files.DiskFiles
import dev.kpui.examples.apps.files.TRASH_FOLDER
import dev.kpui.examples.apps.files.Zips
import dev.kpui.examples.platform.Disk
import dev.kpui.examples.platform.IOException
import dev.kpui.examples.platform.NewFile
import dev.kpui.examples.platform.OpenFile
import dev.kpui.examples.platform.readText
import kotlin.random.Random
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFails
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.runTest

/**
 * What the files app's storage holds to on every system, tried on a real disk: nothing leads out of
 * its folder, nothing that is there is written over, and what fails leaves no half behind. Each
 * system names a folder that is not there yet and how it makes links.
 */
abstract class DiskFilesTest(
    /** The [Disk] of a folder below the test's own, by its path there. */
    private val diskAt: (folder: String) -> Disk,
    private val zips: (folder: String, disk: Disk) -> Zips,
    /** Makes a link at the second path to the first, both from the test's own folder. */
    private val link: (to: String, at: String) -> Unit,
) {
    private val now = SampleDates.DEC_6_2026_NOON
    private val all = diskAt("")

    // The storage, and beside it what is none of its business, under a name that begins like its own.
    private val disk = diskAt("in")
    private val outside = diskAt("inside-out")

    private fun storage(disk: Disk = this.disk, room: ((String) -> Long)? = null, mostEntries: Int = 1000) = zips("in", this.disk).let {
        if (room == null) DiskFiles(disk, it, io = Dispatchers.Unconfined, mostEntries = mostEntries)
        else DiskFiles(disk, it, io = Dispatchers.Unconfined, room = room, mostEntries = mostEntries)
    }

    private val files = storage()

    private class Picture(override val key: Any) : ImageRequest() {
        override suspend fun load(width: Int, height: Int): Image = Image(1, 1, IntArray(1))
    }

    @AfterTest
    fun clean() {
        fun clear(path: String) {
            if (all.delete(path)) return
            if (!all.isLink(path)) for (name in all.names(path).orEmpty()) clear(if (path.isEmpty()) name else "$path/$name")
            all.delete(path)
        }
        clear("")
    }

    private fun write(path: String, text: String) = disk.write(path, text.encodeToByteArray())

    // All there is in the folder [path], with what the files hold; of a link only that it is one.
    private fun held(path: String = "", disk: Disk = this.disk): Map<String, String?> {
        val out = LinkedHashMap<String, String?>()
        fun look(folder: String, from: String) {
            for (name in disk.names(folder).orEmpty().sorted()) {
                val place = if (folder.isEmpty()) name else "$folder/$name"
                when {
                    disk.isLink(place) -> out[from + name] = "->"
                    disk.entry(place)?.isFolder == true -> { out[from + name] = null; look(place, "$from$name/") }
                    else -> out[from + name] = disk.readText(place)
                }
            }
        }
        look(path, "")
        return out
    }

    private suspend fun said(work: suspend () -> Unit): String = assertNotNull(assertFailsWith<SaidException> { work() }.message)

    @Test
    fun whatIsDeletedTakesNoLinkedFileWithIt() = runTest {
        write("keep/letter.txt", "Dear Anna")
        write("old/note.txt", "old")
        outside.write("theirs.txt", "theirs".encodeToByteArray())
        link("in/keep", "in/old/to-keep")
        link("in/keep/letter.txt", "in/old/to-letter")
        link("inside-out", "in/old/out")
        files.deleteForever(files.trash("old", now))
        assertEquals(mapOf("keep" to null, "keep/letter.txt" to "Dear Anna", TRASH_FOLDER to null), held())
        assertEquals(mapOf<String, String?>("theirs.txt" to "theirs"), held(disk = outside))
        // A link itself goes too, and comes back.
        link("in/keep", "in/other")
        val trashed = files.trash("other", now)
        assertEquals("other", files.restore(trashed))
        assertEquals("->", held()["other"])
        files.deleteForever(files.trash("other", now))
        assertEquals("Dear Anna", disk.readText("keep/letter.txt"))
    }

    @Test
    fun nothingIsWrittenOver() = runTest {
        write("a.txt", "small")
        assertEquals("b.txt", files.rename("a.txt", "b.txt"))
        assertEquals("B.txt", files.rename("b.txt", "B.txt"), "only the capitals")
        write("b.txt", "another")
        // A disk that takes the two for one has one file now, and there is nothing to lose.
        if (disk.readText("B.txt") == "small") {
            assertEquals("“b.txt” is there already", said { files.rename("B.txt", "b.txt") })
            assertEquals(mapOf<String, String?>("B.txt" to "small", "b.txt" to "another"), held())
        }
        write("c.txt", "c")
        assertEquals("“c.txt” is there already", said { files.rename("b.txt", "c.txt") })
        assertEquals("“c.txt” is there already", said { files.makeFolder("", "c.txt") })
        assertEquals("c (2).txt", files.transfer("c.txt", "", move = false))
        // Put back where another is by now.
        val trashed = files.trash("c.txt", now)
        write("c.txt", "new")
        assertEquals("c (3).txt", files.restore(trashed))
        assertEquals("new", disk.readText("c.txt"))
    }

    @Test
    fun aLinkThatLeadsNowhereIsNotWrittenThrough() = runTest {
        write("a.txt", "a")
        write("sub/a.zip", "a zip by name")
        outside.write("theirs.txt", "theirs".encodeToByteArray())
        link("inside-out/new", "in/made")
        link("inside-out/new.zip", "in/a.zip")
        assertEquals("“made” is there already", said { files.makeFolder("", "made") })
        assertEquals("“made” is there already", said { files.rename("a.txt", "made") })
        assertEquals("a (2).zip", files.compress(listOf("a.txt"), "", "a.zip"))
        assertEquals("a (3).zip", files.transfer("sub/a.zip", "", move = false))
        assertEquals(mapOf<String, String?>("theirs.txt" to "theirs"), held(disk = outside))
        // It is in the list, so that it can be deleted.
        assertTrue(files.list("").any { it.path == "made" && !it.folder })
        files.deleteForever(files.trash("made", now))
        assertFalse(files.list("").any { it.path == "made" })
    }

    @Test
    fun noPathLeadsOutOfTheStorage() = runTest {
        outside.write("secret.txt", "theirs".encodeToByteArray())
        write("mine/note.md", "mine")
        link("inside-out", "in/out")
        link("in/mine", "in/also-mine")
        val no = "This place is outside the storage the app shows"
        assertEquals(no, said { files.list("out") })
        assertEquals(no, said { files.list("../..") })
        assertEquals(no, said { files.list("../inside-out") })
        assertEquals(no, said { files.trash("out/secret.txt", now) })
        assertEquals(no, said { files.makeFolder("out", "new") })
        assertEquals(no, said { files.transfer("mine/note.md", "out", move = false) })
        assertEquals(no, said { files.transfer("mine/note.md", "..", move = true) })
        assertEquals(no, said { files.compress(listOf("mine"), "out", "mine.zip") })
        assertEquals(no, said { files.compress(listOf("out"), "", "out.zip") })
        for (name in listOf("../new", "a/b", "..", ".", " ", "a\\b")) assertFailsWith<SaidException>(name) { files.makeFolder("", name) }
        // Nor is a file put back through a link, into a folder that would first be made there.
        val trashed = files.trash("mine/note.md", now)
        assertEquals(no, said { files.restore(trashed.copy(from = "out/deep/note.md")) })
        assertEquals(no, said { files.restore(trashed.copy(from = "../note.md")) })
        assertEquals("mine/note.md", files.restore(trashed))
        assertEquals(mapOf<String, String?>("secret.txt" to "theirs"), held(disk = outside))
        // A link that stays inside is the folder it leads to.
        assertEquals(listOf("also-mine/note.md"), files.list("also-mine").map { it.path })
    }

    @Test
    fun noPictureIsShownFromOutsideTheStorage() = runTest {
        outside.write("theirs.jpg", ByteArray(1))
        write("mine.jpg", "x")
        write("letter.txt", "Dear Anna")
        link("inside-out/theirs.jpg", "in/theirs.jpg")
        val files = DiskFiles(disk, zips("in", disk), io = Dispatchers.Unconfined, pictures = { Picture(it.path) })
        val shown = files.list("").filter { files.preview(it)?.load(1, 1) != null }
        assertEquals(listOf("mine.jpg"), shown.map { it.path })
    }

    @Test
    fun noWalkGoesRound() = runTest {
        write("mine/note.md", "mine")
        link("in", "in/mine/all")
        link("in/mine", "in/mine/itself")
        assertEquals(listOf("mine/note.md"), files.all().map { it.path })
        assertEquals(1 to 4L, files.measure("").let { it.files to it.bytes })
        assertEquals("A folder cannot go into itself", said { files.transfer("mine", "mine/itself", move = false) })
    }

    // What is packed and what is copied are the same walk.
    @Test
    fun aCopyAndAZipHoldWhatTheStorageHolds() = runTest {
        outside.write("secret.txt", "theirs".encodeToByteArray())
        write("mine/note.md", "mine")
        write("other/plan.md", "a plan")
        link("inside-out", "in/mine/out")
        link("inside-out/secret.txt", "in/mine/secret.txt")
        link("in/nowhere", "in/mine/nowhere")
        link("in/other", "in/mine/other")
        link("in/other/plan.md", "in/mine/plan.md")
        link("in/mine", "in/mine/round")
        link("in/mine", "in/other/back")
        val whole = mapOf("note.md" to "mine", "other" to null, "other/plan.md" to "a plan", "plan.md" to "a plan")
        disk.makeFolder("to")
        assertEquals("to/mine", files.transfer("mine", "to", move = false))
        assertEquals(whole, held("to/mine"))
        assertEquals("mine.zip", files.compress(listOf("mine"), "", "mine.zip"))
        assertEquals("mine (2)", files.extract("mine.zip"))
        assertEquals(whole, held("mine (2)/mine"))
        // All there is, without what was deleted and without the zip itself.
        write("old.md", "deleted")
        files.trash("old.md", now)
        link("in", "in/to/all")
        files.compress(listOf("to/all"), "", "all.zip")
        files.extract("all.zip")
        val packed = held("all").keys
        assertTrue("all/mine/note.md" in packed, "$packed")
        assertTrue(packed.none { TRASH_FOLDER in it || "all.zip" in it }, "$packed")
        for (gone in listOf("mine/nowhere", "lost.txt")) {
            assertTrue("no longer there" in said { files.compress(listOf(gone), "", "gone.zip") }, gone)
            assertTrue("no longer there" in said { files.transfer(gone, "to", move = false) }, gone)
        }
    }

    @Test
    fun aSelectionIsPackedAndUnpacksAsItWas() = runTest {
        write("Trips/Wien/greetings.md", "Grüße aus Wien\n".repeat(200))
        write("Trips/Wien/empty.txt", "")
        write("Trips/packing list.txt", "socks")
        disk.makeFolder("Trips/Rom")
        write("letter.txt", "Dear Anna")
        disk.mark("letter.txt", now)
        // Into a folder that is packed itself: all of it is in the zip but the zip.
        assertEquals("Trips/all.zip", files.compress(listOf("Trips", "letter.txt"), "Trips", "all.zip"))
        assertTrue(disk.entry("Trips/all.zip")!!.size < 1100, "the text was made smaller")
        assertEquals("Trips/all", files.extract("Trips/all.zip"))
        assertEquals(
            mapOf(
                "Trips" to null, "Trips/Rom" to null, "Trips/Wien" to null, "Trips/Wien/greetings.md" to "Grüße aus Wien\n".repeat(200),
                "Trips/Wien/empty.txt" to "", "Trips/packing list.txt" to "socks", "letter.txt" to "Dear Anna",
            ),
            held("Trips/all"),
        )
        assertEquals(now, disk.entry("Trips/all/letter.txt")?.modified)
        // A name that is taken gets a number, and the first zip is packed like any other file.
        assertEquals("Trips/all (2).zip", files.compress(listOf("Trips/all.zip"), "Trips", "all.zip"))
        assertEquals("Trips/all (2)", files.extract("Trips/all (2).zip"))
        assertEquals(listOf("all.zip"), disk.names("Trips/all (2)"))
    }

    @Test
    fun aZipThatCannotBeUnpackedSaysWhatIsWrongWithIt() = runTest {
        val noise = Random(7)
        for (n in 0 until 3) disk.write("$n.bin", noise.nextBytes(20_000))
        files.compress(listOf("0.bin", "1.bin", "2.bin"), "", "good.zip")
        val good = disk.read("good.zip")
        suspend fun saidOf(name: String, bytes: ByteArray): String {
            disk.write("$name.zip", bytes)
            return said { files.extract("$name.zip") }.also { assertFalse(disk.exists(name), "$name leaves nothing behind") }
        }
        fun damaged(name: String) = "“$name.zip” is damaged and cannot be unpacked. If you can, download or copy it again"
        fun cut(name: String) = "“$name.zip” ends too early, a part of it is missing. If you can, download or copy it again"
        fun names(name: String) = good.indices.filter { at -> name.indices.all { at + it < good.size && good[at + it] == name[it].code.toByte() } }

        assertEquals(damaged("hole"), saidOf("hole", good.copyOfRange(0, 30_000) + good.copyOfRange(33_000, good.size)))
        assertEquals(damaged("changed"), saidOf("changed", good.copyOf().also { for (i in 30_000 until 30_100) it[i] = 0 }))
        assertEquals(cut("half"), saidOf("half", good.copyOf(good.size / 2)))
        val third = names("2.bin").first() - 30
        assertEquals(cut("two"), saidOf("two", good.copyOf(third)))
        val list = names("0.bin").last() - 46
        assertEquals(damaged("less"), saidOf("less", good.copyOf(third) + good.copyOfRange(list, good.size)))
        // A password and bzip2, which a zip says of a file before it and in its list.
        assertEquals("“secret.zip” is locked with a password, and this app cannot unlock it", saidOf("secret", good.copyOf().also { it[6] = 1; it[list + 8] = 1 }))
        assertEquals("“other.zip” is packed in a way this app does not know", saidOf("other", good.copyOf().also { it[8] = 12; it[list + 10] = 12 }))
        assertEquals("“letter.zip” is no zip file this app can open", saidOf("letter", "Dear Anna, this is no zip at all".encodeToByteArray()))
        // "Zip slip": names of the same length that lead elsewhere, with either stroke.
        for (way in listOf("../in", "..\\in")) {
            val evil = good.copyOf().also { for (at in names("2.bin")) way.encodeToByteArray().copyInto(it, at) }
            assertEquals("“evil.zip” holds a file outside its folder, so it was not unpacked", saidOf("evil", evil))
        }

        assertEquals("good", files.extract("good.zip"))
        for (n in 0 until 3) assertContentEquals(disk.read("$n.bin"), disk.read("good/$n.bin"))
        // One of too many files, and one for which the room runs out on the way.
        assertEquals("“good.zip” holds more than 2 files, too many to unpack", said { storage(mostEntries = 2).extract("good.zip") })
        var asked = 0
        val full = storage(room = { if (asked++ < 2) 10_000_000L else 0L })
        assertEquals("“good.zip” is too large: unpacked, it would leave too little free space", said { full.extract("good.zip") })
        assertFalse(disk.exists("good (2)"))
    }

    @Test
    fun aNameThatReadsAsAPathElsewhereIsAName() = runTest {
        // On Windows this would be a drive, and some libraries take it for one.
        if (!disk.makeFolder("B: bills")) return@runTest
        write("letter.txt", "Dear Anna")
        assertEquals("a:b.txt", files.rename("letter.txt", "a:b.txt"))
        assertEquals("B: bills/a:b.txt", files.transfer("a:b.txt", "B: bills", move = false))
        files.compress(listOf("B: bills", "a:b.txt"), "", "C: all.zip")
        assertEquals("C: all", files.extract("C: all.zip"))
        assertEquals(mapOf("B: bills" to null, "B: bills/a:b.txt" to "Dear Anna", "a:b.txt" to "Dear Anna"), held("C: all"))
        files.deleteForever(files.trash("C: all", now))
        assertEquals(setOf("B: bills", "C: all.zip", "a:b.txt"), files.list("").map { it.path }.toSet())
    }

    @Test
    fun aStrokeTheOtherWayRoundIsALetter() = runTest {
        write("sub/not/a/folder.txt", "another")
        write("sub/not\\a\\folder.txt", "odd")
        if (disk.readText("sub/not/a/folder.txt") == "odd") return@runTest // Windows, where it is none.
        disk.makeFolder("copy")
        files.transfer("sub", "copy", move = false)
        assertEquals(held("sub"), held("copy/sub"))
        val trashed = files.trash("sub/not\\a\\folder.txt", now)
        assertEquals("sub/not\\a\\folder.txt", files.trashed().single().from)
        assertEquals("another", disk.readText("sub/not/a/folder.txt"))
        assertEquals("sub/not\\a\\folder.txt", files.restore(trashed))
        // Programs that unpack a zip take it for a folder's, so there it is another letter.
        files.compress(listOf("sub"), "", "sub.zip")
        files.extract("sub.zip")
        assertEquals(mapOf("sub" to null, "sub/not" to null, "sub/not/a" to null, "sub/not/a/folder.txt" to "another", "sub/not_a_folder.txt" to "odd"), held("sub (2)"))
    }

    @Test
    fun aNameWithALineBreakComesBackFromTheTrash() = runTest {
        runCatching { write("two\nlines.txt", "x") }.onFailure { return@runTest } // Windows has no such names.
        files.trash("two\nlines.txt", now)
        assertEquals("two\nlines.txt", files.restore(files.trashed().single()))
        assertEquals("x", disk.readText("two\nlines.txt"))
    }

    // -----------------------------------------------------------------------------------------
    // What fails on the way
    // -----------------------------------------------------------------------------------------

    // The disk, but one that fails where [refuse] says so by what is done and the path it is done
    // to: a full storage, a file that may not be read, a trash on another storage.
    private class Refusing(private val disk: Disk, private val refuse: (done: String, path: String) -> Boolean) : Disk by disk {
        private fun tried(done: String, path: String) {
            if (refuse(done, path)) throw IOException("$done is refused for $path")
        }

        override fun names(path: String): List<String>? = if (refuse("names", path)) null else disk.names(path)
        override fun open(path: String): OpenFile = tried("open", path).let { disk.open(path) }
        override fun create(path: String): NewFile = tried("create", path).let { disk.create(path) }
        override fun write(path: String, bytes: ByteArray, modified: Long?) = tried("write", path).let { disk.write(path, bytes, modified) }
        override fun copy(from: String, to: String, step: () -> Unit) = tried("copy", from).let { disk.copy(from, to, step) }
        override fun rename(from: String, to: String): Boolean = !refuse("rename", from) && disk.rename(from, to)
        override fun delete(path: String): Boolean = !refuse("delete", path) && disk.delete(path)
    }

    private fun refusing(refuse: (done: String, path: String) -> Boolean) = storage(Refusing(disk, refuse))

    private fun trip(): Map<String, String?> {
        write("Trip/Photos/beach.jpg", "beach")
        write("Trip/plan.txt", "plan")
        return held()
    }

    @Test
    fun halfACopyAndHalfAZipAreNotLeft() = runTest {
        val before = trip()
        disk.makeFolder("into")
        // A file and a folder that may not be read: without them the copy would look as if it held all.
        for (refused in listOf("copy" to "Trip/plan.txt", "open" to "Trip/plan.txt", "names" to "Trip/Photos")) {
            val files = refusing { done, path -> done to path == refused || done == "rename" }
            if (refused.first != "open") for (move in listOf(false, true)) assertFails { files.transfer("Trip", "into", move) }
            if (refused.first != "copy") assertFails { files.compress(listOf("Trip"), "into", "trip.zip") }
            assertEquals(before + ("into" to null), held(), "$refused")
        }
    }

    @Test
    fun whatIsOnAnotherStorageIsMovedByACopy() = runTest {
        trip()
        disk.makeFolder("into")
        val files = refusing { done, _ -> done == "rename" }
        assertEquals("into/Trip", files.transfer("Trip", "into", move = true))
        assertEquals("beach", disk.readText("into/Trip/Photos/beach.jpg"))
        assertFalse(disk.exists("Trip"))
        // Into the trash, and out of it.
        val trashed = files.trash("into/Trip", now)
        assertEquals(9, trashed.size)
        assertFalse(disk.exists("into/Trip"))
        assertEquals("into/Trip", files.restore(trashed))
        assertEquals("plan", disk.readText("into/Trip/plan.txt"))
        assertEquals(emptyList(), disk.names(TRASH_FOLDER))
    }

    @Test
    fun aFileTheTrashCannotRecordStaysWhereItIs() = runTest {
        write("letter.txt", "Dear Anna")
        // The record is refused, as on a full storage, where a rename still works.
        val files = refusing { done, path -> done == "write" && path.endsWith(".info") }
        assertTrue("was not deleted" in said { files.trash("letter.txt", now) })
        assertEquals("Dear Anna", disk.readText("letter.txt"))
        assertEquals(emptyList(), files.trashed())
        assertEquals(emptyList(), disk.names(TRASH_FOLDER).orEmpty())
    }

    @Test
    fun aFolderDeletedOnlyInPartIsWholeInTheTrash() = runTest {
        trip()
        val files = refusing { done, path -> done == "rename" || done == "delete" && path in listOf("Trip", "Trip/plan.txt") }
        assertTrue("is in the trash" in said { files.trash("Trip", now) })
        assertEquals(mapOf<String, String?>("plan.txt" to "plan"), held("Trip"), "this one could not be deleted")
        val trashed = files.trashed().single()
        assertEquals("Trip", trashed.from)
        assertEquals(mapOf("Photos" to null, "Photos/beach.jpg" to "beach", "plan.txt" to "plan"), held("$TRASH_FOLDER/${trashed.id}"))
    }

    @Test
    fun whatCannotBeDeletedIsNotInTheTrashToo() = runTest {
        val before = trip()
        val files = refusing { done, path -> done == "rename" || done == "delete" && !path.startsWith(TRASH_FOLDER) }
        assertEquals("Could not delete “Trip”", said { files.trash("Trip", now) })
        // Nor is half of it there where it could not be copied.
        assertFails { refusing { done, path -> done == "rename" || done == "copy" && path.endsWith("beach.jpg") }.trash("Trip", now) }
        assertEquals(before + (TRASH_FOLDER to null), held())
        // And what the trash cannot let go of is still said to be in it.
        val trashed = this@DiskFilesTest.files.trash("Trip", now)
        val stuck = refusing { done, path -> done == "delete" && path.endsWith("plan.txt") || done == "delete" && path == "$TRASH_FOLDER/${trashed.id}" }
        assertEquals("Could not delete “Trip”", said { stuck.deleteForever(trashed) })
        assertEquals(trashed.id, files.trashed().single().id)
    }
}
