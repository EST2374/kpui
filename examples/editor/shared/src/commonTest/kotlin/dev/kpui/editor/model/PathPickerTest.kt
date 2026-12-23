package dev.kpui.editor.model

import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The prompt of Open Folder and Open File: a typed path, and the entries it narrows. */
class PathPickerTest {
    private fun disk() = TestDisk(
        "/home/me/.bashrc" to "",
        "/home/me/.config/kpui-editor/token" to "",
        "/home/me/notes.txt" to "notes",
        "/home/me/Work/Repos/kpui/build.gradle.kts" to "",
        "/home/me/Work/Repos/kpui/src/App.kt" to "fun main() {}",
        "/home/me/Work/Repos/kpui-site/index.html" to "",
        "/home/me/Work/Repos/Other/README.md" to "",
        "/home/me/Über uns/日本 語/Straße.kt" to "val ß = 1",
        "/srv/data/a.txt" to "",
    )

    private fun folders(fs: TestDisk, start: String = "/home/me") = PathPicker(fs, PathPicker.Mode.Folder, "/home/me", start)

    private val PathPicker.names get() = matches.map { it.name }

    @Test
    fun itListsTheFolderItStartsInAndNarrowsByWhatIsTyped() = runTest {
        val picker = folders(disk())
        picker.open()
        assertEquals("~/", picker.text)
        assertEquals(listOf("Work", "Über uns"), picker.names, "folders only, none of the hidden ones")
        assertEquals(-1, picker.selected)
        assertEquals(PathPicker.Choice.OpenFolder("/home/me"), picker.target(), "Enter means the folder shown")
        picker.type("~/wo")
        assertEquals(listOf("Work"), picker.names, "case does not matter")
        assertEquals(0, picker.selected)
        assertEquals(PathPicker.Choice.OpenFolder("/home/me/Work"), picker.target())
        // Tab writes the folder into the field and lists it.
        assertTrue(picker.complete())
        assertEquals("~/Work/", picker.text)
        assertEquals(listOf("Repos"), picker.names)
        picker.type("~/Work/Repos/kp")
        picker.settle()
        assertEquals(listOf("kpui", "kpui-site"), picker.names)
        picker.move(1)
        assertEquals(PathPicker.Choice.OpenFolder("/home/me/Work/Repos/kpui-site"), picker.confirm())
    }

    @Test
    fun aPastedPathOpensWithEnterWithoutWaitingForTheList() = runTest {
        for (pasted in listOf("/home/me/Work/Repos/kpui", "~/Work/Repos/kpui", "~/Work/Repos/kpui/", "/home/me/Work/../Work//Repos/./kpui")) {
            val picker = folders(disk())
            picker.open()
            picker.type(pasted)
            assertEquals(PathPicker.Choice.OpenFolder("/home/me/Work/Repos/kpui"), picker.confirm(), pasted)
        }
    }

    @Test
    fun theExactNameComesBeforeTheOnesThatStartWithIt() = runTest {
        val fs = disk()
        fs.folders += "/home/me/Work/Repos/akpui"
        val picker = folders(fs)
        picker.open()
        picker.type("~/Work/Repos/kpui")
        picker.settle()
        assertEquals(listOf("kpui", "kpui-site", "akpui"), picker.names)
    }

    @Test
    fun spacesAndLettersOfOtherScriptsAreJustCharacters() = runTest {
        val picker = folders(disk())
        picker.open()
        picker.type("~/über")
        assertEquals(listOf("Über uns"), picker.names)
        picker.complete()
        assertEquals("~/Über uns/", picker.text)
        picker.type("~/Über uns/日")
        picker.settle()
        assertEquals(PathPicker.Choice.OpenFolder("/home/me/Über uns/日本 語"), picker.confirm())
        val files = PathPicker(disk(), PathPicker.Mode.File, "/home/me", "/home/me/Über uns/日本 語")
        files.open()
        files.type("~/Über uns/日本 語/straße")
        assertEquals(PathPicker.Choice.OpenFile("/home/me/Über uns/日本 語/Straße.kt"), files.confirm())
    }

    @Test
    fun deletingTheSlashGoesUpAndMarksTheFolderThatWasLeft() = runTest {
        val picker = folders(disk(), "/home/me/Work/Repos")
        picker.open()
        assertEquals("~/Work/Repos/", picker.text)
        picker.type("~/Work/Repos")
        assertEquals("~/Work/", picker.text)
        picker.settle()
        assertEquals("Repos", picker.matches[picker.selected].name)
        // Alt+Up does the same, up to the top, where it stops.
        picker.up()
        assertEquals("~/", picker.text)
        assertEquals("Work", picker.matches[picker.selected].name)
        picker.up()
        assertEquals("/home/", picker.text)
        picker.up()
        assertEquals("/", picker.text)
        assertEquals(listOf("home", "srv"), picker.names)
        picker.up()
        assertEquals("/", picker.text)
    }

    @Test
    fun hiddenEntriesShowOnRequestOrWhenTheirDotIsTyped() = runTest {
        val picker = folders(disk())
        picker.open()
        assertTrue(".config" !in picker.names)
        picker.showHidden(true)
        assertTrue(".config" in picker.names)
        picker.showHidden(false)
        picker.type("~/.c")
        assertEquals(listOf(".config"), picker.names)
    }

    @Test
    fun aFileIsAskedForAmongFilesAndFolders() = runTest {
        val picker = PathPicker(disk(), PathPicker.Mode.File, "/home/me", "/home/me")
        picker.open()
        assertEquals(listOf("Work", "Über uns", "notes.txt"), picker.names)
        assertNull(picker.target(), "a folder is no file: Enter has nothing to open yet")
        picker.type("~/W")
        assertEquals(PathPicker.Choice.GoInto("/home/me/Work"), picker.target())
        assertNull(picker.confirm(), "Enter goes into the folder")
        assertEquals("~/Work/", picker.text)
        picker.type("~/no")
        picker.settle()
        assertEquals(PathPicker.Choice.OpenFile("/home/me/notes.txt"), picker.confirm())
        // A click goes into a folder and opens a file.
        picker.type("~/")
        assertNull(picker.click(picker.names.indexOf("Work")))
        assertEquals("~/Work/", picker.text)
        picker.type("~/")
        picker.settle()
        assertEquals(PathPicker.Choice.OpenFile("/home/me/notes.txt"), picker.click(picker.names.indexOf("notes.txt")))
    }

    @Test
    fun aFolderThatMayNotBeReadSaysSo() = runTest {
        val fs = disk()
        fs.folders += "/home/me/secret"
        fs.denied += "/home/me/secret"
        val picker = folders(fs)
        picker.open()
        picker.type("~/secret/")
        picker.settle()
        assertEquals("Cannot list /home/me/secret: permission denied", picker.problem)
        assertEquals(emptyList(), picker.names)
        assertNull(picker.target())
        assertNull(picker.confirm())
        // Typing on leaves the folder and the message behind.
        picker.type("~/W")
        picker.settle()
        assertNull(picker.problem)
        assertEquals(listOf("Work"), picker.names)
    }

    @Test
    fun aNameThatIsNotThereIsSaidAndNothingOpens() = runTest {
        val picker = folders(disk())
        picker.open()
        picker.type("~/Nowhere")
        assertNull(picker.confirm())
        assertEquals("No folder named \"Nowhere\" in ~", picker.problem)
        // A file is no folder to open as a project.
        picker.type("~/notes.txt")
        assertNull(picker.confirm())
    }

    @Test
    fun aStartFolderThatIsGoneGivesWayToTheNearestOneAbove() = runTest {
        val picker = folders(disk(), "/home/me/Work/Moved/project")
        picker.open()
        assertEquals("~/Work/", picker.text)
        assertEquals("~/Work/Moved/project is not there any more", picker.problem)
        assertEquals(listOf("Repos"), picker.names)
    }

    @Test
    fun aLargeFolderIsListedOnceAndNothingBelowItIsWalked() = runTest {
        val fs = disk()
        for (i in 0 until 5000) fs.contents["/home/me/big/folder$i/deep/file.txt"] = ""
        val picker = folders(fs, "/home/me/big")
        picker.open()
        assertEquals(5000, picker.matches.size)
        for (typed in listOf("~/big/f", "~/big/fo", "~/big/folder4", "~/big/folder49", "~/big/folder499")) {
            picker.type(typed)
            picker.settle()
        }
        assertEquals(11, picker.matches.size)
        assertEquals("folder499", picker.matches[0].name)
        picker.move(100)
        assertEquals(10, picker.selected)
        assertEquals(listOf("/home/me/big"), fs.listed, "one listing, of the folder shown")
    }

    @Test
    fun aPathThatDoesNotStartAtTheTopCountsFromWhereThePromptStarted() = runTest {
        val picker = folders(disk(), "/home/me/Work")
        picker.open()
        picker.type("Repos/kpui")
        assertEquals(PathPicker.Choice.OpenFolder("/home/me/Work/Repos/kpui"), picker.confirm())
    }
}
