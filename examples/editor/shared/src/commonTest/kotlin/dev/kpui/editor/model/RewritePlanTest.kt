package dev.kpui.editor.model

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class RewritePlanTest {
    // The last one first: d is on c, c on b, b on a.
    private val plan = RewritePlan(listOf("d", "c", "b", "a").zipWithNext { id, parent -> GitCommit(id, listOf(parent), subject = "Say $id") } + GitCommit("a", subject = "Say a", body = "And why."))

    private fun RewritePlan.order() = commits.joinToString("") { it.id }

    private fun RewritePlan.said() = steps.joinToString(" ") { step ->
        when (step.fate) { CommitFate.Keep -> ""; CommitFate.Join -> "+"; CommitFate.LeaveOut -> "-" } + step.id + step.message?.let { "(" + it.replace("\n", "/") + ")" }.orEmpty()
    }

    @Test
    fun nothingIsDoneWhereNothingChanged() {
        assertEquals("", plan.said())
        assertEquals("", plan.move(1, 1).move(2, -1).said(), "there and back")
        assertEquals("", plan.say(3, "Something").say(3, "Say a\n\nAnd why.").said())
        assertEquals("", plan.say(3, "Say a\n\nAnd why.\n").said(), "a line break at the end says nothing")
        assertEquals("", plan.move(0, -1).move(3, 1).said(), "no place there")
    }

    // What is older than the first change stays the same commit.
    @Test
    fun beginsAtTheFirstCommitThatChanges() {
        val reworded = plan.say(1, "Better")
        assertEquals("c(Better) d" to "b", reworded.said() to reworded.onto)
        val moved = plan.move(0, 2)
        assertEquals("cbda", moved.order())
        assertEquals("d b c" to "a", moved.said() to moved.onto)
        val first = plan.say(3, "All")
        assertEquals("a(All) b c d" to null, first.said() to first.onto)
        val out = plan.decide(2, CommitFate.LeaveOut)
        assertEquals("-b c d" to "a", out.said() to out.onto)
    }

    @Test
    fun joinedCommitsHaveOneMessage() {
        val joined = plan.decide(1, CommitFate.Join)
        assertEquals("b(Say b//Say c) +c d" to "a", joined.said() to joined.onto)
        assertEquals("Say b\n\nSay c", joined.messageOf(1))
        assertEquals("b" to 2, joined.intoWhich(1).id to joined.joined(2))
        // Written at either of them it is the same message.
        assertEquals("b(One) +c d", joined.say(1, "One").said())
        assertEquals("b +c d", joined.say(2, "Say b").said(), "the one it has already")
        // A third one brings its own words along, also into a message that was written.
        assertEquals("b(Say b//Say c//Say d) +c +d", joined.decide(0, CommitFate.Join).said())
        assertEquals("b(One//New d) +c +d", joined.say(1, "One").say(0, "New d").decide(0, CommitFate.Join).said())
        assertEquals("", joined.decide(1, CommitFate.Keep).said())
    }

    // It goes into the next one that stays, and stays itself where there is none.
    @Test
    fun joinsPastWhatIsLeftOut() {
        val past = plan.decide(1, CommitFate.LeaveOut).decide(0, CommitFate.Join)
        assertEquals("b(Say b//Say d) -c +d", past.said())
        assertFalse(plan.canJoin(3))
        val lowest = plan.decide(2, CommitFate.Join).decide(3, CommitFate.LeaveOut)
        assertEquals(CommitFate.Keep, lowest.fateOf(2))
        assertEquals("-a b c d", lowest.said())
        assertEquals("b" to "Say b", lowest.intoWhich(2).id to lowest.messageOf(2))
        assertTrue(plan.canJoin(0))
    }

    @Test
    fun saysWhatCannotBe() {
        assertEquals(null, plan.problem)
        assertEquals("A commit needs a message", plan.say(0, "  \n").problem)
        val none = (0..3).fold(plan) { now, index -> now.decide(index, CommitFate.LeaveOut) }
        assertEquals("One commit has to stay", none.problem)
        // With one before them they can all go.
        assertEquals(null, (0..2).fold(plan) { now, index -> now.decide(index, CommitFate.LeaveOut) }.problem)
    }
}
