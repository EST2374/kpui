package dev.kpui.editor.model.lsp

/**
 * The calls around the function [root]: with [callers] who calls it, who calls those and so on,
 * else what it calls and what that calls. Each step is asked for with [ask] once it is unfolded,
 * since in a large project the whole tree has no end.
 */
class CallTree(val root: CallItem, val callers: Boolean, private val ask: suspend (CallItem, Boolean) -> List<Call>) {
    /** A function in the tree, [depth] steps from the root. */
    inner class Node internal constructor(val item: CallItem, val call: Call?, private val above: Node?) {
        val depth: Int = if (above == null) 0 else above.depth + 1

        /** What is under it; `null` until it was asked for. */
        var calls: List<Node>? = null
            internal set

        var isOpen: Boolean = false
            internal set

        /** Whether it stands above itself already: unfolded it would only show the same again. */
        val isRecursive: Boolean = generateSequence(above) { it.above }.any { it.item.isSame(item) }

        /** Whether there is, or may be, something under it. */
        val canOpen: Boolean get() = !isRecursive && calls?.isEmpty() != true

        /** Where to go for it: a caller's first call, and of what is called where it is declared. */
        val target: LspLocation
            get() = call?.places?.firstOrNull()?.takeIf { callers }?.let { LspLocation(item.location.uri, it) } ?: item.location
    }

    /** The root's node. */
    val top: Node = Node(root, null, null)

    /** The nodes to show, each before what is under it. */
    fun rows(): List<Node> {
        val rows = ArrayList<Node>()
        fun add(node: Node) {
            rows += node
            if (node.isOpen) node.calls?.forEach { add(it) }
        }
        add(top)
        return rows
    }

    /** Unfolds [node], asking for what is under it the first time. */
    suspend fun open(node: Node) {
        if (!node.canOpen) return
        if (node.calls == null) {
            val found = ask(node.item, callers)
            // Asked for twice, the first answer stays: what is unfolded under it would be gone.
            if (node.calls == null) node.calls = found.sortedBy { it.item.name.lowercase() }.map { Node(it.item, it, node) }
        }
        node.isOpen = true
    }

    /** Folds [node] again. */
    fun close(node: Node) {
        node.isOpen = false
    }
}
