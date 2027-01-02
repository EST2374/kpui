package dev.kpui.examples.apps.native

import dev.kpui.examples.platform.PosixFolder
import kotlin.concurrent.AtomicReference
import kotlin.random.Random
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** One program for a folder: a second start tells the first. */
class OneProgramTest {
    private val path = "/tmp/kpui-one-${Random.nextLong().toULong()}.sock"
    private val asked = AtomicReference<List<String>>(emptyList())

    @AfterTest
    fun clean() {
        PosixFolder(path).delete("")
    }

    @Test
    fun aSecondStartTellsTheFirst() {
        assertFalse(OneProgram.runs(path))
        val first = assertNotNull(OneProgram.claim(path, "show"))
        // It answers once the other has been called, so nothing is waited for here.
        first.onStartedAgain = { asked.value += it }
        assertTrue(OneProgram.runs(path))
        assertNull(OneProgram.claim(path, "--event=grüße/1"))
        val long = "webcal://example.org/" + "a".repeat(9_000)
        assertNull(OneProgram.claim(path, long))
        assertEquals(listOf("--event=grüße/1", long), asked.value)
        first.close()
        assertFalse(PosixFolder(path).exists(""))
        assertNotNull(OneProgram.claim(path, "show")).close()
    }

    @Test
    fun whatAKilledProgramLeftIsTakenOver() {
        PosixFolder("/tmp").write(path.removePrefix("/tmp/"), ByteArray(0))
        val first = assertNotNull(OneProgram.claim(path, "show"))
        assertTrue(OneProgram.runs(path))
        first.close()
    }

    @Test
    fun withoutASocketItRunsAllTheSame() {
        assertNotNull(OneProgram.claim("/tmp/kpui-there-is-no-such-folder/a.sock", "show")).close()
        assertNotNull(OneProgram.claim("/tmp/" + "a".repeat(200), "show")).close()
    }

    @Test
    fun aFileIsNamedFromWhereverTheProgramStarts() {
        assertEquals("/a/b", wholePath("/a/b/"))
        assertEquals("/", wholePath("/"))
        assertEquals(PosixFolder(".").real("") + "/a b.ics", wholePath("./a b.ics"))
        assertEquals("/tmp/a b/ä%zz.ics", decoded("/tmp/a%20b/%C3%A4%zz.ics"))
    }
}
