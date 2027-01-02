package dev.kpui.examples.platform

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** [Programs] and [HeldFile], on each system that has other programs. */
abstract class ProgramsTest(private val programs: Programs, private val hold: (path: String) -> HeldFile) {
    @Test
    fun whatAProgramPrintsComesBack() {
        assertEquals("two words\n", programs.run("echo", "two words"))
        // No shell reads what is given.
        assertEquals("\$HOME `id` \"; *\n", programs.run("echo", "\$HOME `id` \"; *"))
        assertEquals("", programs.run("true"))
        // More than a pipe holds.
        assertEquals(588_895, programs.run("seq", "100000")?.length)
        // It waits for nobody to type.
        assertEquals("", programs.run("cat"))
    }

    @Test
    fun aProgramThatFailsOrIsNotThereGivesNothing() {
        assertNull(programs.run("sh", "-c", "echo half; exit 3"))
        assertNull(programs.run("kpui-there-is-no-such-program"))
        assertFalse(programs.has("kpui-there-is-no-such-program"))
        assertTrue(programs.has("sh"))
    }

    @Test
    fun theVariablesAreThoseOfThisProgram() {
        assertNotNull(programs.variable("PATH"))
        assertNull(programs.variable("KPUI_THERE_IS_NO_SUCH_VARIABLE"))
    }

    @Test
    fun aStartedProgramIsNotWaitedFor() {
        val place = programs.run("mktemp", "-d")!!.trim()
        try {
            // It goes on only once the line behind its start has run.
            programs.start(listOf("sh", "-c", "until [ -e \"\$0/go\" ]; do sleep 0.05; done; echo \"\$KPUI_SAID\" > \"\$0/said.tmp\"; mv \"\$0/said.tmp\" \"\$0/said\"", place), mapOf("KPUI_SAID" to "a b"))
            programs.run("touch", "$place/go")
            assertEquals("a b\n", programs.run("sh", "-c", "until [ -e \"\$0/said\" ]; do sleep 0.05; done; cat \"\$0/said\"", place))
        } finally {
            programs.run("rm", "-r", place)
        }
    }

    @Test
    fun aHeldFileKeepsItsTextAndOthersOut() {
        val place = programs.run("mktemp", "-d")!!.trim()
        try {
            val file = hold("$place/turn")
            assertEquals("", file.read())
            file.write("a longer text\n")
            file.write("grüße\n")
            assertEquals("grüße\n", file.read())
            // util-linux' flock takes another kind of lock; this one shows in the kernel's list, by the file's number.
            val number = programs.run("stat", "-c", "%i", "$place/turn")!!.trim()
            fun isHeld() = programs.run("cat", "/proc/locks")!!.lines().any { "POSIX" in it && "WRITE" in it && ":$number " in it }
            assertTrue(isHeld())
            file.close()
            assertFalse(isHeld())
            hold("$place/turn").run {
                assertEquals("grüße\n", read())
                close()
            }
        } finally {
            programs.run("rm", "-r", place)
        }
    }

    @Test
    fun aFileInAFolderThatIsNotThereCannotBeHeld() {
        assertNotNull(runCatching { hold("/tmp/kpui-there-is-no-such-folder/turn") }.exceptionOrNull() as? IOException)
    }
}
