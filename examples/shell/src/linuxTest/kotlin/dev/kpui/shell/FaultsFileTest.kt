package dev.kpui.shell

import platform.posix.getpid
import platform.posix.remove
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class FaultsFileTest {
    private val folder = "/tmp/kpui-shell-faults-${getpid()}"
    private val file = "$folder/state/faults.log"

    @AfterTest
    fun cleanUp() {
        remove(file)
        remove("$folder/state")
        remove(folder)
    }

    @Test
    fun whatFailedIsKeptOneAfterTheOther() {
        keepFault(file, "the first\n  at a line")
        keepFault(file, "the second")
        val lines = readText(file).orEmpty().lines()
        assertEquals(4, lines.size, "three lines and the end of the last")
        assertTrue(lines[0].substringBefore(' ').toLong() > 1_700_000_000, "the time comes first")
        assertContains(lines[0], "the first")
        assertContains(lines[2], "the second")
    }

    @Test
    fun aFileThatGrewLosesItsOlderHalf() {
        repeat(30) { keepFault(file, "number $it " + "x".repeat(40), most = 1_000) }
        val text = readText(file).orEmpty()
        assertTrue(text.length < 1_100, "${text.length}")
        assertContains(text, "number 29")
        assertFalse("number 0 " in text)
        assertTrue(text.lines().first().substringBefore(' ').toLongOrNull() != null, "it begins with a whole report")
    }
}
