package dev.kpui.editor.model

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** What the desktop editor remembers and what it opens for the paths it is started with. */
class RecentProjectsTest {
    @Test
    fun theLatestIsFirstAndEachFolderIsThereOnce() {
        val recent = RecentProjects(limit = 3)
        recent.touch("/a")
        recent.touch("/b")
        recent.touch("/a")
        assertEquals(listOf("/a", "/b"), recent.paths)
        recent.touch("/c")
        recent.touch("/d")
        assertEquals(listOf("/d", "/c", "/a"), recent.paths, "the oldest goes when there are too many")
        recent.remove("/c")
        assertEquals(listOf("/d", "/a"), recent.paths)
    }

    @Test
    fun theListSurvivesBeingWrittenDown() {
        val recent = RecentProjects()
        recent.touch("/home/me/Work/kpui")
        recent.touch("/home/me/Über uns/日本 語")
        val read = RecentProjects.decode(recent.encode())
        assertEquals(recent.paths, read.paths)
        assertEquals(emptyList(), RecentProjects.decode("").paths)
        assertEquals(listOf("/a"), RecentProjects.decode("\n/a\r\n\n").paths)
    }

    @Test
    fun aProjectsSessionHasANameOfItsOwn() {
        val name = EditorStore.sessionOf("/home/me/Work/kpui")
        assertEquals(name, EditorStore.sessionOf("/home/me/Work/kpui"))
        assertNotEquals(name, EditorStore.sessionOf("/home/me/Work/kpui2"))
        assertTrue(Regex("session-[0-9a-f]{16}").matches(name), name)
    }

    @Test
    fun pathTextReadsWhatAUserTypes() {
        assertEquals("/home/me/Work", PathText.normalize("/home//me/./x/../Work/"))
        assertEquals("/", PathText.normalize("/.."))
        assertEquals("C:/Users/me", PathText.normalize("C:\\Users\\me\\"))
        assertEquals("/home", PathText.parent("/home/me"))
        assertEquals("/", PathText.parent("/home"))
        assertNull(PathText.parent("/"))
        assertEquals("C:/", PathText.parent("C:/Users"))
        assertNull(PathText.parent("C:/"))
        assertEquals("日本 語", PathText.name("/home/me/日本 語/"))
        assertEquals("/home/me/a b", PathText.expandHome("~/a b", "/home/me"))
        assertEquals("/home/me", PathText.expandHome("~", "/home/me"))
        assertEquals("~other/x", PathText.expandHome("~other/x", "/home/me"))
        assertEquals("~/Work", PathText.abbreviate("/home/me/Work", "/home/me"))
        assertEquals("~", PathText.abbreviate("/home/me", "/home/me"))
        assertEquals("/home/meier", PathText.abbreviate("/home/meier", "/home/me"))
        assertTrue(PathText.isAbsolute("/x") && PathText.isAbsolute("C:/x") && !PathText.isAbsolute("x/y") && !PathText.isAbsolute("~/x"))
    }

    @Test
    fun aWindowsPathIsWrittenWithSlashes() {
        assertEquals("C:/Users/me/A b.kt", PathText.slashed("C:\\Users\\me/A b.kt"))
        assertEquals("//server/share/x", PathText.slashed("\\\\server\\share\\x"))
        assertEquals("/home/me/a\\b", PathText.slashed("/home/me/a\\b"), "a name on Linux")
        assertEquals("~/Work", PathText.abbreviate("C:/Users/me/Work", "C:\\Users\\me"))
        assertEquals("~", PathText.abbreviate("C:/Users/me", "C:\\Users\\me\\"))
    }

    private val disk = TestDisk(
        "/work/kpui/settings.gradle.kts" to "",
        "/work/kpui/app/build.gradle.kts" to "",
        "/work/kpui/app/src/App.kt" to "",
        "/work/kpui/app/src/Util.kt" to "",
        "/work/other/README.md" to "",
        "/tmp/note with spaces.txt" to "",
    )

    private fun plan(vararg paths: String) = StartPlan.of(paths.toList(), disk::kind, disk::exists)

    @Test
    fun nothingGivenMeansTheStartScreen() {
        val plan = plan()
        assertNull(plan.root)
        assertEquals(emptyList(), plan.files)
        assertNull(plan.notice)
    }

    @Test
    fun aFolderIsTheProjectAndFilesOpenInIt() {
        val plan = plan("/work/kpui/app/src/App.kt", "/work/other", "/tmp/note with spaces.txt")
        assertEquals("/work/other", plan.root, "the folder, wherever it is among the paths")
        assertEquals(listOf("/work/kpui/app/src/App.kt", "/tmp/note with spaces.txt"), plan.files)
        assertNull(plan.notice)
    }

    @Test
    fun filesAloneOpenTheProjectOfTheFirst() {
        val plan = plan("/work/kpui/app/src/App.kt", "/work/kpui/app/src/Util.kt")
        assertEquals("/work/kpui", plan.root, "the folder of the build's settings, as for one file")
        assertEquals(2, plan.files.size)
        assertEquals("/tmp", plan("/tmp/note with spaces.txt").root, "a file without a project opens its folder")
    }

    @Test
    fun whatIsNotThereAndFoldersTooManyAreSaid() {
        val plan = plan("/work/kpui", "/work/other", "/work/gone", "/work/kpui")
        assertEquals("/work/kpui", plan.root)
        assertEquals(listOf("/work/gone"), plan.missing)
        assertEquals(listOf("/work/other"), plan.extraFolders)
        assertEquals("Not found: /work/gone\nNot opened, a window shows one project: /work/other", plan.notice)
        val nothing = plan("/work/gone")
        assertNull(nothing.root)
        assertEquals("Not found: /work/gone", nothing.notice)
    }
}
