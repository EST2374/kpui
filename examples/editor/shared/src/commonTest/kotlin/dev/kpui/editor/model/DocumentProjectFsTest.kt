package dev.kpui.editor.model

import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The phone's own storage as Android's provider shows it: ids are paths, so a new name gives a
 * document and everything in it new ones; a name that is taken gets a number, also when it is
 * taken in other letters, and characters that the storage does not allow become `_`.
 */
internal class StorageTree(vararg files: Pair<String, String>) : DocumentTree {
    override val rootId: String = "primary:Work/kpui"

    // By id; a folder holds null.
    val documents = LinkedHashMap<String, String?>()
    val deleted = ArrayList<String>()
    var listings = 0

    init {
        documents[rootId] = null
        for ((path, text) in files) {
            path.split('/').dropLast(1).runningReduce { a, b -> "$a/$b" }.forEach { documents.getOrPut("$rootId/$it") { null } }
            documents["$rootId/$path"] = text
        }
    }

    private fun there(id: String) = if (id in documents) id else error("No document $id")

    private fun entry(id: String) = DocumentEntry(there(id), id.substringAfterLast('/'), documents[id] == null)

    private fun free(folder: String, name: String): String {
        val valid = name.replace(Regex("[:*?\"<>|]"), "_")
        fun taken(id: String) = documents.keys.any { it.equals(id, ignoreCase = true) }
        val dot = valid.lastIndexOf('.').takeIf { it > 0 } ?: valid.length
        return generateSequence(0) { it + 1 }
            .map { if (it == 0) "$folder/$valid" else "$folder/${valid.substring(0, dot)} ($it)${valid.substring(dot)}" }
            .first { !taken(it) }
    }

    override suspend fun name(id: String): String = entry(id).name

    override suspend fun children(id: String): List<DocumentEntry> {
        listings++
        there(id)
        return documents.keys.filter { it.startsWith("$id/") && '/' !in it.substring(id.length + 1) }.map(::entry)
    }

    override suspend fun read(id: String): String = documents[there(id)] ?: error("A folder")

    override suspend fun readBytes(id: String, atMost: Int): ByteArray = read(id).encodeToByteArray().also { if (it.size > atMost) error(largerThan(atMost)) }

    override suspend fun write(id: String, text: String) {
        documents[there(id)] = text
    }

    override suspend fun create(parent: String, name: String, isFolder: Boolean): DocumentEntry {
        val id = free(there(parent), name)
        documents[id] = if (isFolder) null else ""
        return entry(id)
    }

    override suspend fun rename(id: String, name: String): DocumentEntry {
        val to = free(there(id).substringBeforeLast('/'), name)
        move(id, to)
        return entry(to)
    }

    override suspend fun move(id: String, parent: String, to: String): DocumentEntry {
        check(there(id).substringBeforeLast('/') == parent) { "$id is not in $parent" }
        val now = "${there(to)}/${id.substringAfterLast('/')}"
        check(documents.keys.none { it.equals(now, ignoreCase = true) }) { "Already exists $now" }
        move(id, now)
        return entry(now)
    }

    override suspend fun delete(id: String) {
        deleted += there(id)
        documents.keys.removeAll { it == id || it.startsWith("$id/") }
    }

    /** Moves a document as another app does. */
    fun move(from: String, to: String) {
        for (id in documents.keys.filter { it == from || it.startsWith("$from/") }) documents[to + id.substring(from.length)] = documents.remove(id)
    }
}

class DocumentProjectFsTest {
    private val tree = StorageTree("README.md" to "# kpui", "src/ui/Main.kt" to "fun main() {}", "src/Util.kt" to "val x = 1")
    private val fs = DocumentProjectFs(tree)

    private suspend fun names(path: String) = fs.list(path).map { it.name }

    @Test
    fun aFoldersDocumentsHavePathsThatNest() = runTest {
        assertEquals("/kpui", fs.root)
        assertEquals("kpui", fs.displayName(fs.root))
        assertEquals(listOf(FsEntry("src", "/kpui/src", true), FsEntry("README.md", "/kpui/README.md", false)), fs.list("/kpui"))
        assertEquals("fun main() {}", fs.read("/kpui/src/ui/Main.kt"))
        fs.write("/kpui/src/ui/Main.kt", "fun main() = run()")
        assertEquals("fun main() = run()", tree.documents["primary:Work/kpui/src/ui/Main.kt"])
        assertEquals(true, fs.isFolder("/kpui/src/ui"))
        assertEquals(false, fs.isFolder("/kpui/README.md"))
        assertNull(fs.isFolder("/kpui/gone"))
        assertNull(fs.isFolder("/elsewhere"))
        // Each folder on the way was asked for what is in it once, not for each file.
        val before = tree.listings
        repeat(5) { fs.read("/kpui/src/ui/Main.kt") }
        assertEquals(before, tree.listings)
    }

    @Test
    fun filesAndFoldersAreMadeAlsoThroughFolders() = runTest {
        fs.createFile("/kpui/docs/guide/Start.md")
        fs.write("/kpui/docs/guide/Start.md", "hello")
        assertEquals("hello", tree.documents["primary:Work/kpui/docs/guide/Start.md"])
        fs.createFolder("/kpui/src/model")
        assertEquals(listOf("model", "ui", "Util.kt"), names("/kpui/src"))
        assertFailsWith<IllegalStateException> { fs.createFile("/kpui/README.md") }
        assertFailsWith<IllegalStateException> { fs.createFolder("/kpui/src") }
        assertFailsWith<IllegalStateException> { fs.createFile("/kpui/README.md/More.md") }
        assertEquals("# kpui", fs.read("/kpui/README.md"))
    }

    @Test
    fun aNameTheStorageWouldChangeIsRefusedAndNothingStays() = runTest {
        val before = tree.documents.toMap()
        // Taken in other letters, and a character that it does not allow.
        for (name in listOf("readme.md", "what?.md")) {
            val refused = assertFailsWith<IllegalStateException> { fs.createFile("/kpui/$name") }
            assertTrue(name in refused.message.orEmpty(), refused.message)
            assertFailsWith<IllegalStateException> { fs.rename("/kpui/src/Util.kt", "/kpui/src/ui?.kt") }
            assertEquals(before, tree.documents.toMap())
        }
        // It is still found under the name it kept.
        assertEquals("val x = 1", fs.read("/kpui/src/Util.kt"))
    }

    @Test
    fun aRenamedFolderTakesItsFilesAlong() = runTest {
        assertEquals("fun main() {}", fs.read("/kpui/src/ui/Main.kt"))
        fs.rename("/kpui/src", "/kpui/source")
        assertEquals("fun main() {}", fs.read("/kpui/source/ui/Main.kt"))
        assertFailsWith<IllegalStateException> { fs.read("/kpui/src/ui/Main.kt") }
        assertFailsWith<IllegalStateException> { fs.rename("/kpui/source/Util.kt", "/kpui/source/ui") }
        assertFailsWith<IllegalStateException> { fs.rename("/kpui", "/other") }
    }

    @Test
    fun aFileOrFolderMovesToAnotherFolder() = runTest {
        fs.read("/kpui/src/ui/Main.kt")
        fs.rename("/kpui/src/Util.kt", "/kpui/src/ui/Util.kt")
        assertEquals("val x = 1", fs.read("/kpui/src/ui/Util.kt"))
        assertEquals(listOf("ui"), names("/kpui/src"))
        fs.rename("/kpui/src/ui", "/kpui/ui")
        assertEquals("fun main() {}", fs.read("/kpui/ui/Main.kt"))
        assertFailsWith<IllegalStateException> { fs.read("/kpui/src/ui/Main.kt") }
        // What stands in the way stays as it is, in other letters too; and nothing goes into itself.
        fs.createFile("/kpui/ui/readme.md")
        val before = tree.documents.toMap()
        assertFailsWith<IllegalStateException> { fs.rename("/kpui/README.md", "/kpui/ui/README.md") }
        assertFailsWith<IllegalStateException> { fs.rename("/kpui/README.md", "/kpui/ui/Other.md") }
        assertFailsWith<IllegalStateException> { fs.rename("/kpui/README.md", "/kpui/gone/README.md") }
        assertFailsWith<IllegalStateException> { fs.rename("/kpui/README.md", "/kpui/ui/Main.kt/README.md") }
        assertFailsWith<IllegalStateException> { fs.rename("/kpui/ui", "/kpui/ui/ui") }
        assertEquals(before, tree.documents.toMap())
    }

    @Test
    fun aFileIsReadAsItIs() = runTest {
        assertContentEquals("# kpui".encodeToByteArray(), fs.readBytes("/kpui/README.md", 6))
        assertFailsWith<IllegalStateException> { fs.readBytes("/kpui/README.md", 5) }
    }

    @Test
    fun onlyTheCaseOfANameCanChange() = runTest {
        fs.rename("/kpui/README.md", "/kpui/Readme.md")
        assertEquals("# kpui", fs.read("/kpui/Readme.md"))
        assertEquals(listOf("src", "Readme.md"), names("/kpui"))
    }

    @Test
    fun deletingTakesWhatHasTheNameNow() = runTest {
        names("/kpui/src")
        fs.delete("/kpui/src/ui")
        assertEquals(listOf("primary:Work/kpui/src/ui"), tree.deleted)
        assertEquals(listOf("Util.kt"), names("/kpui/src"))
        assertFailsWith<IllegalStateException> { fs.delete("/kpui/src/ui") }
        assertFailsWith<IllegalStateException> { fs.delete("/kpui") }
        assertFalse(fs.deletesToTrash)
    }

    @Test
    fun whatAnotherAppMovedIsFoundAgain() = runTest {
        fs.read("/kpui/src/ui/Main.kt")
        // Moved away, and another folder has the name now.
        tree.move("primary:Work/kpui/src", "primary:Work/kpui/old")
        assertFailsWith<IllegalStateException> { fs.read("/kpui/src/ui/Main.kt") }
        assertEquals("fun main() {}", fs.read("/kpui/old/ui/Main.kt"))
        tree.documents["primary:Work/kpui/new.kt"] = "new"
        assertEquals("new", fs.read("/kpui/new.kt"))
    }

    // A provider in the cloud: ids say nothing, two files may have one name, and names hold slashes.
    @Test
    fun namesThatAreNoPathsGetOne() = runTest {
        val entries = listOf(DocumentEntry("b", "Notes", false), DocumentEntry("a", "Notes", false), DocumentEntry("c", "1/2", false), DocumentEntry("d", "..", false))
        val cloud = DocumentProjectFs(object : DocumentTree {
            override val rootId = "encoded=x1"
            override suspend fun name(id: String) = "Kpui notes"
            override suspend fun children(id: String) = entries.shuffled()
            override suspend fun read(id: String) = "text of $id"
            override suspend fun write(id: String, text: String) = Unit
            override suspend fun create(parent: String, name: String, isFolder: Boolean) = error("Read only")
            override suspend fun rename(id: String, name: String) = error("Read only")
            override suspend fun delete(id: String) = Unit
        })
        assertEquals("Kpui notes", cloud.displayName(cloud.root))
        repeat(5) {
            val listed = cloud.list(cloud.root)
            assertEquals(listOf("..", "1/2", "Notes", "Notes"), listed.map { it.name })
            assertEquals(4, listed.map { it.path }.toSet().size)
            assertEquals("text of a", cloud.read("${cloud.root}/Notes"))
            assertEquals("text of c", cloud.read(listed[1].path))
            assertEquals(listed.map { cloud.root }, listed.map { PathText.parent(it.path) })
        }
        assertNull(cloud.pathOfNested("b"))
    }

    @Test
    fun aSessionWithTheDocumentsIdsIsReadWithPaths() {
        val session = IdeSession(
            "content://tree", listOf("primary:Work/kpui/src/Util.kt", "other:x"), "primary:Work/kpui/src/Util.kt",
            mapOf("primary:Work/kpui/src/Util.kt" to IdeSession.Caret(3, 4)),
        )
        val now = session.relocated(fs.root, fs::pathOfNested)
        val path = "/kpui/src/Util.kt"
        assertEquals(IdeSession("/kpui", listOf(path), path, mapOf(path to IdeSession.Caret(3, 4))), now)
        assertNull(fs.pathOfNested("primary:Work/kpui"))
        assertNull(fs.pathOfNested("primary:Work/kpui2/x"))
    }
}
