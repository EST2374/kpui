package dev.kpui

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** What Android's answers to a permission's question mean, which it does not say itself. */
class RefusedForGoodTest {
    private val read = 3_000L
    private val unshown = 60L

    @Test
    fun aQuestionClosedWithoutAnAnswerMayBeAskedAgain() {
        assertFalse(refusedForGood(before = false, after = false, millis = read), "never refused before")
        assertFalse(refusedForGood(before = true, after = true, millis = read), "refused once before")
    }

    @Test
    fun theSecondNoIsForGood() {
        assertFalse(refusedForGood(before = false, after = true, millis = read), "the first")
        assertTrue(refusedForGood(before = true, after = false, millis = read), "the second")
        assertTrue(refusedForGood(before = false, after = false, millis = unshown), "Android no longer shows the question")
    }
}
