package dev.kpui.shell

import platform.posix.getpid
import platform.posix.remove
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class FoldersTest {
    private val home = "/tmp/kpui-shell-folders-${getpid()}"
    private val files = listOf("Pictures/Sea.PNG", "Pictures/beach.jpg", "Pictures/notes.txt", "Pictures/.hidden.png", "Pictures/png", "Pictures/Trips/a.webp", "Pictures/.secret/b.png")

    init {
        for (file in files) { makeDirectories("$home/$file".substringBeforeLast('/')); writeText("$home/$file", "") }
    }

    @AfterTest
    fun cleanUp() {
        for (path in files + listOf("Pictures/Trips", "Pictures/.secret", "Pictures")) remove("$home/$path")
        remove(home)
    }

    @Test
    fun aFolderTellsWhatIsInIt() {
        val pictures = Folder("$home/Pictures", listOf("Trips"), 2)
        for (typed in listOf("~/Pictures", "$home/Pictures/", " ~/Pictures// ")) assertEquals(pictures, folderAt(typed, home))
        assertEquals(listOf("beach.jpg", "Sea.PNG"), picturesIn("$home/Pictures"))
        assertEquals(1, folderAt("~/Pictures/.secret", home)?.pictures)
        assertEquals(home, folderAt("~", home)?.path)
        assertEquals(home, pictures.above)
        assertEquals("/", folderAt("/", home)?.path)
        assertNull(folderAt("/", home)?.above)
        assertEquals("/tmp", folderAt("/", home)?.inside("tmp"))
        for (none in listOf("", "Pictures", "~/nowhere", "~/Pictures/beach.jpg", "~est")) assertNull(folderAt(none, home), none)
    }
}
