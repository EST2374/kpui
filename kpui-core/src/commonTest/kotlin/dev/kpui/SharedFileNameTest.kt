package dev.kpui

import kotlin.test.Test
import kotlin.test.assertEquals

class SharedFileNameTest {
    @Test
    fun aNameFromAnotherAppStaysInsideTheFolder() {
        assertEquals("x.xml", safeName("../../../shared_prefs/x.xml"))
        assertEquals("evil.txt", safeName("..\\..\\evil.txt"))
        assertEquals("file", safeName(".."))
        assertEquals("file", safeName("  "))
        assertEquals("photo.jpg", safeName("photo.jpg"))
    }

    @Test
    fun twoFilesOfOneNameKeepBoth() {
        val taken = HashSet<String>()
        assertEquals("a.txt", uniqueName("a.txt", taken))
        assertEquals("a (2).txt", uniqueName("a.txt", taken))
        assertEquals("a (3).txt", uniqueName("a.txt", taken))
        assertEquals("README", uniqueName("README", taken))
        assertEquals("README (2)", uniqueName("README", taken))
    }
}
