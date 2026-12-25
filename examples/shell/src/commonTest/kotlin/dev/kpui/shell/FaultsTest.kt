package dev.kpui.shell

import kotlin.coroutines.cancellation.CancellationException
import kotlin.test.*
import kotlinx.coroutines.*

class FaultsTest {
    private val written = ArrayList<String>()
    private val givenUp = ArrayList<Throwable>()
    private val faults = Faults(most = 3, giveUp = { givenUp.add(it) }) { written.add(it) }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined + faults.handler)

    @Test
    fun whatFailsIsWrittenDownAndTheRestGoesOn() {
        // Without the handler this ends the program, and so the test.
        scope.launch { (Any() as String).length }
        var ran = false
        scope.launch { ran = true }
        assertTrue(ran, "what comes after still runs")
        assertEquals(1, faults.count)
        assertContains(written.single(), "ClassCastException")
        assertEquals(emptyList(), givenUp)
    }

    @Test
    fun aLoopGoesOnAfterARoundThatFailed() {
        var rounds = 0
        scope.launch { repeat(3) { round -> faults.tried { rounds++; if (round == 0) error("the first round") } } }
        assertEquals(3, rounds)
        assertEquals(1, faults.count)
        assertContains(written.single(), "the first round")
    }

    @Test
    fun aLoopThatIsStoppedEnds() {
        var after = false
        scope.launch { faults.tried { throw CancellationException("stopped") }; after = true }
        assertFalse(after)
        assertEquals(0, faults.count, "stopping is no failure")
    }

    @Test
    fun onlyTheFirstFailuresAreWrittenDown() {
        repeat(10) { faults.report(IllegalStateException("number $it")) }
        assertEquals(10, faults.count)
        assertEquals(4, written.size, "three, and a line that says there were more")
        assertContains(written[2], "number 2")
        assertFalse(written.last().contains("number"))
    }

    @Test
    fun whatIsNoExceptionEndsTheProgram() {
        val error = AssertionError("not well")
        scope.launch { throw error }
        assertEquals(listOf<Throwable>(error), givenUp)
        assertContains(written.single(), "not well")
    }
}
