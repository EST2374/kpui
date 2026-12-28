package dev.kpui.editor.model.lsp

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest

class HierarchyTreeTest {
    private fun range(line: Int) = LspRange(LspPosition(line, 4), LspPosition(line, 8))

    private fun item(name: String, line: Int) = HierarchyItem(name, null, LspLocation("file:///$name.kt", range(line)), null)

    // load is called by start and by reload, start by main; load also calls itself.
    private val main = item("main", 1)
    private val start = item("start", 2)
    private val load = item("load", 3)
    private val reload = item("Reload", 4)
    private var asked = 0
    private val callers = mapOf(
        "load" to listOf(Call(start, listOf(range(20), range(21))), Call(reload, listOf(range(40))), Call(load, listOf(range(30)))),
        "start" to listOf(Call(main, listOf(range(10)))),
    )

    private fun tree(side: HierarchySide = HierarchySide.Callers) = HierarchyTree(load, side) { item, _ ->
        asked++
        callers[item.name] ?: emptyList()
    }

    private fun HierarchyTree.shown() = rows().map { "  ".repeat(it.depth) + it.item.name }

    @Test
    fun eachStepIsAskedForOnceItIsUnfolded() = runTest {
        val tree = tree()
        assertEquals(listOf("load"), tree.shown())
        assertEquals(0, asked)
        tree.open(tree.top)
        assertEquals(listOf("load", "  load", "  Reload", "  start"), tree.shown())
        tree.open(tree.rows()[3])
        assertEquals(listOf("load", "  load", "  Reload", "  start", "    main"), tree.shown())
        assertEquals(2, asked)
        // Folded and unfolded again nothing is asked for, and what was open under it still is.
        tree.close(tree.top)
        assertEquals(listOf("load"), tree.shown())
        tree.open(tree.top)
        assertEquals(5, tree.rows().size)
        assertEquals(2, asked)
    }

    @Test
    fun whatStandsAboveItselfDoesNotUnfold() = runTest {
        val tree = tree()
        tree.open(tree.top)
        val again = tree.rows()[1]
        assertTrue(again.isRecursive)
        assertFalse(again.canOpen)
        tree.open(again)
        assertEquals(1, asked)
        // Nothing calls reload: known only once it was asked for.
        val reload = tree.rows()[2]
        assertTrue(reload.canOpen)
        tree.open(reload)
        assertFalse(reload.canOpen)
    }

    @Test
    fun aCallerIsGoneToWhereItCalls() = runTest {
        val tree = tree()
        tree.open(tree.top)
        assertEquals(LspLocation("file:///start.kt", range(20)), tree.rows()[3].target)
        assertEquals(load.location, tree.top.target)
        // The calls of a callee are in the file above, so it is gone to itself.
        val callees = tree(HierarchySide.Callees)
        callees.open(callees.top)
        assertEquals(start.location, callees.rows()[3].target)
    }
}
