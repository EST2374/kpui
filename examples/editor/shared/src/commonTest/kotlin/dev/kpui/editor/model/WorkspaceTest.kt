package dev.kpui.editor.model

import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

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
        changed(path)
    }

    override var watchesProjects = false
    val watchers = HashMap<String, MutableList<(String) -> Unit>>()

    override fun watch(folder: String, changed: (path: String) -> Unit): AutoCloseable {
        watchers.getOrPut(folder) { ArrayList() }.add(changed)
        return AutoCloseable { watchers[folder]?.remove(changed) }
    }

    /** Tells the watchers of [path]'s folder, as a disk does when it is written. */
    fun changed(path: String) {
        watchers[path.substringBeforeLast('/')]?.toList()?.forEach { it(path) }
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
    fun whatGitKeepsForItselfIsNoPartOfTheTree() = runTest {
        fs.contents["/p/.git/HEAD"] = "ref: refs/heads/main\n"
        fs.contents["/p/.gitignore"] = "build\n"
        // A submodule has a file of that name.
        fs.contents["/p/src/lib/.git"] = "gitdir: ../../.git/modules/lib\n"
        fs.contents["/p/src/lib/Lib.kt"] = ""
        val tree = ProjectTree(fs, "/p")
        tree.load()
        assertEquals("src .gitignore build.gradle.kts README.md", tree.shown())
        tree.reveal("/p/src/lib/Lib.kt")
        assertEquals("src/   lib/     Lib.kt   main   test .gitignore build.gradle.kts README.md", tree.shown())
        // One that is opened by its path is only not in the tree.
        tree.reveal("/p/.git/HEAD")
        assertEquals(-1, tree.indexOf("/p/.git/HEAD"))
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
    fun listedFoldersAreWatchedUntilTheTreeCloses() = runTest {
        val tree = ProjectTree(fs, "/p")
        val changed = ArrayList<String>()
        tree.onFolderChange = { changed.add(it) }
        tree.load()
        tree.toggle("/p/src")
        fs.contents["/p/src/Main.kt"] = ""
        fs.changed("/p/src/Main.kt")
        fs.changed("/p/src/test/AppTest.kt")
        assertEquals(listOf("/p/src"), changed, "test was never listed, so nobody watches it")
        tree.reload("/p/src")
        assertEquals(listOf("main", "test", "Main.kt"), tree.rows.filter { it.depth == 1 }.map { it.entry.name })
        tree.close()
        fs.changed("/p/src/Main.kt")
        assertEquals(1, changed.size)
    }

    @Test
    fun settingsZoomWithinLimits() {
        val settings = EditorSettings()
        assertEquals(14f, settings.zoom(1).fontSize)
        assertEquals(EditorSettings.MAX_FONT, settings.zoom(100).fontSize)
        assertEquals(EditorSettings.MIN_FONT, settings.zoom(-100).fontSize)
    }

    @Test
    fun settingsAreReadBackAndWhatIsNotUnderstoodIsLeftOut() {
        val settings = EditorSettings(fontSize = 17f, tabSize = 2, appearance = Appearance.Dark, autoSave = false, hints = false)
        assertEquals(settings, EditorSettings.decode(settings.encode()))
        assertEquals(EditorSettings(), EditorSettings.decode(""), "the first start")
        // Written by hand, or by an editor that knows more: each setting stands for itself.
        val strange = "fontSize = 500\r\ntabSize=two\nappearance=Sepia\nwrap=true\n\nautoSave = false\r\n"
        assertEquals(EditorSettings(autoSave = false), EditorSettings.decode(strange))
        assertEquals(EditorSettings(), EditorSettings.decode("fontSize=NaN"))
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

    @Test
    fun aRenamedFolderKeepsWhatIsUnfoldedAndItsFilesTabsAndPlaces() = runTest {
        val disk = TestDisk("/p/a/b/One.kt" to "1", "/p/a/b/c/Two.kt" to "2", "/p/ab/Three.kt" to "3")
        val tree = ProjectTree(disk, "/p")
        tree.load()
        tree.reveal("/p/a/b/One.kt")
        tree.toggle("/p/a/b/c")
        assertEquals(listOf("a", "b", "c", "Two.kt", "One.kt", "ab"), tree.rows.map { it.entry.name })
        disk.rename("/p/a", "/p/z")
        tree.moved("/p/a", "/p/z")
        assertEquals(listOf("ab", "z", "b", "c", "Two.kt", "One.kt"), tree.rows.map { it.entry.name })
        assertTrue(!tree.isListed("/p/a/b") && tree.isListed("/p/z/b"))
        tree.reveal("/elsewhere/x.kt")
        assertEquals(6, tree.rows.size, "nothing outside the project is shown")
        // To another folder: gone from the one, there in the other, which shows now.
        disk.rename("/p/z/b/c", "/p/ab/c")
        tree.moved("/p/z/b/c", "/p/ab/c")
        assertEquals(listOf("ab", "c", "Two.kt", "Three.kt", "z", "b", "One.kt"), tree.rows.map { it.entry.name })
        disk.rename("/p/ab/c", "/p/z/b/c")
        tree.moved("/p/ab/c", "/p/z/b/c")

        val files = OpenFiles()
        files.open("/p/a/b/One.kt")
        files.rename("/p/a/b/One.kt", "/p/z/b/One.kt")
        assertEquals("/p/z/b/One.kt", files.activePath)

        val history = NavigationHistory()
        history.jumped(Place("/p/a/b/One.kt", 3), Place("/p/ab/Three.kt"))
        history.moved("/p/a", "/p/z")
        assertEquals(Place("/p/z/b/One.kt", 3), history.back(Place("/p/ab/Three.kt")))
        val recent = RecentFiles()
        for (path in listOf("/p/a/b/One.kt", "/p/a/b/c/Two.kt", "/p/ab/Three.kt")) recent.touch(path)
        recent.moved("/p/a", "/p/z")
        recent.remove("/p/z/b/c")
        assertEquals(listOf("/p/ab/Three.kt", "/p/z/b/One.kt"), recent.paths)
    }
}
