package dev.kpui.editor.model.lsp

/** Which way a hierarchy goes from a function or a type. */
enum class HierarchySide {
    /** Who calls a function. */
    Callers,

    /** What a function calls. */
    Callees,

    /** What extends or implements a type. */
    Subtypes,

    /** What a type extends and implements. */
    Supertypes;

    /** Whether it is of types, not of functions. */
    val isOfTypes: Boolean get() = this == Subtypes || this == Supertypes
}

/**
 * What is around the function or type [root] on one [side]: who calls it, who calls those and so
 * on, or what extends it and what extends that. Each step is asked for with [ask] once it is
 * unfolded, since in a large project the whole tree has no end.
 */
class HierarchyTree(val root: HierarchyItem, val side: HierarchySide, private val ask: suspend (HierarchyItem, HierarchySide) -> List<Call>) {
    /** A function or type in the tree, [depth] steps from the root. */
    inner class Node internal constructor(val item: HierarchyItem, val call: Call?, private val above: Node?) {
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

        /** Where to go for it: a caller's first call, and of all else where it is declared. */
        val target: LspLocation
            get() = call?.places?.firstOrNull()?.takeIf { side == HierarchySide.Callers }?.let { LspLocation(item.location.uri, it) } ?: item.location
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
            val found = ask(node.item, side)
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
