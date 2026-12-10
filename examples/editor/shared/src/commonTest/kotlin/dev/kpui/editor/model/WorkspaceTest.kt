package dev.kpui.editor.model

import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** A project's files in memory: folders are the paths that others start with. */
internal class MemoryFs(vararg files: Pair<String, String>) : ProjectFs {
    val contents = linkedMapOf(*files)
    var listings = 0

    override suspend fun list(path: String): List<FsEntry> {
        listings++
        val prefix = "$path/"
        val names = LinkedHashMap<String, Boolean>()
        for (file in contents.keys) {
            if (!file.startsWith(prefix)) continue
            val rest = file.removePrefix(prefix)
            val name = rest.substringBefore('/')
            names[name] = (names[name] ?: false) || '/' in rest
        }
        return names.map { (name, folder) -> FsEntry(name, prefix + name, folder) }.sortedForListing()
    }

    override suspend fun read(path: String): String = contents[path] ?: error("No file $path")

    override suspend fun write(path: String, text: String) {
        contents[path] = text
    }
}

class WorkspaceTest {
    private val fs = MemoryFs(
        "/p/build.gradle.kts" to "",
        "/p/src/main/App.kt" to "fun main() {}",
        "/p/src/main/Util.kt" to "",
        "/p/src/test/AppTest.kt" to "",
        "/p/README.md" to "",
    )

    private fun ProjectTree.shown() = rows.joinToString(" ") { "  ".repeat(it.depth) + it.entry.name + if (it.expanded) "/" else "" }

    @Test
    fun theTreeShowsFoldersFirstAndUnfoldsThemOneByOne() = runTest {
        val tree = ProjectTree(fs, "/p")
        tree.load()
        assertEquals("src build.gradle.kts README.md", tree.shown())
        tree.toggle("/p/src")
        assertEquals("src/   main   test build.gradle.kts README.md", tree.shown())
        tree.toggle("/p/src/main")
        assertEquals(listOf(0, 1, 2, 2, 1, 0, 0), tree.rows.map { it.depth })
        assertEquals(3, tree.indexOf("/p/src/main/Util.kt"))
    }

    @Test
    fun aFolderIsListedOnceAndKeepsWhatIsUnfoldedInsideIt() = runTest {
        val tree = ProjectTree(fs, "/p")
        tree.load()
        tree.toggle("/p/src")
        tree.toggle("/p/src/main")
        val listed = fs.listings
        tree.toggle("/p/src")
        assertEquals("src build.gradle.kts README.md", tree.shown())
        tree.toggle("/p/src")
        assertEquals(listed, fs.listings, "folded and unfolded again without asking the disk")
        assertEquals(7, tree.rows.size, "main is still unfolded inside src")
    }

    @Test
    fun reloadingShowsWhatChangedOnDisk() = runTest {
        val tree = ProjectTree(fs, "/p")
        tree.load()
        fs.contents["/p/LICENSE"] = ""
        tree.reload()
        assertEquals("src build.gradle.kts LICENSE README.md", tree.shown())
    }

    @Test
    fun aFileOpensOnceAndNewTabsGoRightOfTheOneInFront() {
        val files = OpenFiles()
        files.open("a")
        files.open("b")
        files.open("c")
        files.activate(0)
        files.open("d")
        assertEquals(listOf("a", "d", "b", "c"), files.paths)
        assertEquals(1, files.active)
        assertEquals(3, files.open("c"))
        assertEquals(listOf("a", "d", "b", "c"), files.paths, "c was open already")
    }

    @Test
    fun closingTheTabInFrontBringsItsRightNeighbour() {
        val files = OpenFiles()
        for (p in listOf("a", "b", "c")) files.open(p)
        files.activate(1)
        assertEquals("b", files.close(1))
        assertEquals("c", files.activePath)
        files.close(1)
        assertEquals("a", files.activePath, "the last one closed: its left neighbour")
        files.open("x")
        files.close(0)
        assertEquals("x", files.activePath, "a tab left of the front one closed: the front one stays")
        files.close(0)
        assertNull(files.activePath)
        assertNull(files.close(0))
    }

    @Test
    fun cyclingGoesRoundTheEnds() {
        val files = OpenFiles()
        for (p in listOf("a", "b", "c")) files.open(p)
        files.cycle()
        assertEquals("a", files.activePath)
        files.cycle(forward = false)
        assertEquals("c", files.activePath)
    }
}
