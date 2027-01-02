package dev.kpui.examples.apps

import dev.kpui.examples.apps.files.startsWhenOpened
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** What a files app must not hand to a desktop, on every system it runs on: a tap would start it. */
class FilesOpenedTest {
    @Test
    fun whatADesktopWouldStartIsKnownByItsName() {
        for (name in listOf("kpui-gallery.apk", "tool.jar", "install.sh", "Setup.EXE", "app.AppImage", "launcher.desktop", "setup.deb", "run.command")) {
            assertTrue(startsWhenOpened(name, marked = false), name)
        }
        for (name in listOf("photo.jpg", "report.pdf", "notes.md", "archive.zip", "song.mp3", "README")) {
            assertFalse(startsWhenOpened(name, marked = false), name)
        }
    }

    @Test
    fun aFileOfNoKnownKindIsOneWhenTheDiskMarksItAsAProgram() {
        assertTrue(startsWhenOpened("backup", marked = true))
        assertTrue(startsWhenOpened("tool.xyz", marked = true))
        // A photo on a disk that marks every file as a program is still a photo.
        assertFalse(startsWhenOpened("marked.jpg", marked = true))
        assertFalse(startsWhenOpened("report.pdf", marked = true))
    }
}
