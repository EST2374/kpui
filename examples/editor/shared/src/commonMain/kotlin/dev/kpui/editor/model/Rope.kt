package dev.kpui.editor.model

import kotlin.math.max

/**
 * The text of a file as an immutable rope: a balanced tree of short strings, each node knowing
 * how many characters and line breaks are below it. Finding a line, or the line of an offset,
 * walks one path down the tree, O(log n); an edit makes a new rope that shares everything but
 * that path with the old one, which is what undo (E1) keeps.
 *
 * Lines are separated by `'\n'`. A `"\r\n"` file keeps its `'\r'` at the end of each line in
 * the text; [line] leaves it out, as an editor shows it.
 */
class Rope private constructor(private val root: Node) {
    /** Number of characters. */
    val length: Int get() = root.length

    /** Number of lines: one more than there are line breaks, so an empty rope has one. */
    val lineCount: Int get() = root.breaks + 1

    /** The character at [index]. */
    operator fun get(index: Int): Char {
        require(index in 0 until length) { "Index $index outside 0..<$length" }
        var node = root
        var at = index
        while (node is Branch) {
            if (at < node.left.length) {
                node = node.left
            } else {
                at -= node.left.length
                node = node.right
            }
        }
        return (node as Leaf).text[at]
    }

    /** The characters from [start] up to, not including, [end]. */
    fun substring(start: Int, end: Int = length): String {
        require(start in 0..end && end <= length) { "Range $start..<$end outside 0..$length" }
        if (start == end) return ""
        val out = StringBuilder(end - start)
        appendRange(root, start, end, out)
        return out.toString()
    }

    /** The offset at which line [line] (from 0) starts. */
    fun lineStart(line: Int): Int {
        require(line in 0 until lineCount) { "Line $line outside 0..<$lineCount" }
        if (line == 0) return 0
        // The offset just after the line-th break.
        var node = root
        var breaks = line
        var offset = 0
        while (node is Branch) {
            if (breaks <= node.left.breaks) {
                node = node.left
            } else {
                breaks -= node.left.breaks
                offset += node.left.length
                node = node.right
            }
        }
        val text = (node as Leaf).text
        var i = 0
        while (true) {
            if (text[i] == '\n' && --breaks == 0) return offset + i + 1
            i++
        }
    }

    /** The offset at which line [line] ends, before its line break (and a `'\r'` before that). */
    fun lineEnd(line: Int): Int {
        var end = if (line + 1 < lineCount) lineStart(line + 1) - 1 else length
        if (end > lineStart(line) && get(end - 1) == '\r') end--
        return end
    }

    /** The text of line [line], without its line break. */
    fun line(line: Int): String = substring(lineStart(line), lineEnd(line))

    /** The line that the character at [offset] is on; [length] is on the last line. */
    fun lineOf(offset: Int): Int {
        require(offset in 0..length) { "Offset $offset outside 0..$length" }
        var node = root
        var at = offset
        var line = 0
        while (node is Branch) {
            if (at < node.left.length) {
                node = node.left
            } else {
                line += node.left.breaks
                at -= node.left.length
                node = node.right
            }
        }
        val text = (node as Leaf).text
        for (i in 0 until at) if (text[i] == '\n') line++
        return line
    }

    /** A rope with [text] inserted at [offset]. */
    fun insert(offset: Int, text: String): Rope {
        require(offset in 0..length) { "Offset $offset outside 0..$length" }
        if (text.isEmpty()) return this
        val (before, after) = split(root, offset)
        return Rope(join(join(before, build(text)), after))
    }

    /** A rope without the characters from [start] up to, not including, [end]. */
    fun delete(start: Int, end: Int): Rope {
        require(start in 0..end && end <= length) { "Range $start..<$end outside 0..$length" }
        if (start == end) return this
        val (before, rest) = split(root, start)
        val (_, after) = split(rest, end - start)
        return Rope(join(before, after))
    }

    /** A rope with the characters from [start] up to [end] replaced by [text]. */
    fun replace(start: Int, end: Int, text: String): Rope = delete(start, end).insert(start, text)

    /**
     * How many characters this rope and [other] share at their start, and how many after that
     * at their end, as two halves of a [Long]. Leaves the two ropes share are skipped without
     * reading them, so for two versions of one text (as undo keeps them) it costs the number of
     * leaves and the few characters around the change.
     */
    internal fun sharedEnds(other: Rope): Long {
        val mine = leaves()
        val theirs = other.leaves()
        val most = minOf(length, other.length)
        var prefix = 0
        var i = 0
        while (i < mine.size && i < theirs.size && mine[i] === theirs[i]) prefix += mine[i++].length
        prefix = minOf(prefix, most)
        while (prefix < most && this[prefix] == other[prefix]) prefix++
        var suffix = 0
        var a = mine.size - 1
        var b = theirs.size - 1
        while (a >= i && b >= i && mine[a] === theirs[b]) {
            suffix += mine[a].length
            a--
            b--
        }
        suffix = minOf(suffix, most - prefix)
        while (suffix < most - prefix && this[length - 1 - suffix] == other[other.length - 1 - suffix]) suffix++
        return (prefix.toLong() shl 32) or suffix.toLong()
    }

    private fun leaves(): List<Leaf> {
        val out = ArrayList<Leaf>()
        fun walk(node: Node) {
            when (node) {
                is Leaf -> if (node.length > 0) out.add(node)
                is Branch -> {
                    walk(node.left)
                    walk(node.right)
                }
            }
        }
        walk(root)
        return out
    }

    /** Height of the tree; a test checks that edits keep it logarithmic. */
    internal val depth: Int get() = root.depth

    override fun toString(): String = substring(0, length)

    /** Hands the text to [take], piece by piece. */
    internal fun forEachPiece(take: (String) -> Unit) = root.forEachPiece(take)

    override fun equals(other: Any?): Boolean =
        other is Rope && other.length == length && other.toString() == toString()

    override fun hashCode(): Int = toString().hashCode()

    companion object {
        /** How long a leaf's string is at most when a rope is built from text. */
        internal const val CHUNK = 1024

        /** A rope of no characters. */
        val Empty = Rope(Leaf(""))

        /** A rope of [text], balanced. */
        fun of(text: CharSequence): Rope = Rope(build(text))

        /** A rope of [pieces], each of at most [CHUNK] characters and with no half of one at its ends. */
        internal fun ofPieces(pieces: List<String>): Rope =
            if (pieces.isEmpty()) Empty else Rope(balanced(pieces.map { Leaf(it) }, 0, pieces.size))

        /** The texts of [ropes], one after the other. */
        internal fun joined(ropes: List<Rope>): Rope = Rope(ropes.fold(Empty.root) { all, next -> join(all, next.root) })
    }
}

private sealed class Node {
    abstract val length: Int
    abstract val breaks: Int
    abstract val depth: Int
}

private class Leaf(val text: String) : Node() {
    override val length: Int get() = text.length
    override val breaks: Int = text.count { it == '\n' }
    override val depth: Int get() = 0
}

private class Branch(val left: Node, val right: Node) : Node() {
    override val length: Int = left.length + right.length
    override val breaks: Int = left.breaks + right.breaks
    override val depth: Int = max(left.depth, right.depth) + 1
}

/** A balanced tree of [text] in leaves of at most [Rope.CHUNK] characters. */
private fun build(text: CharSequence): Node {
    if (text.length <= Rope.CHUNK) return Leaf(text.toString())
    val leaves = ArrayList<Node>(text.length / Rope.CHUNK + 1)
    var start = 0
    while (start < text.length) {
        var end = minOf(start + Rope.CHUNK, text.length)
        // Keep a surrogate pair in one leaf, so no leaf starts with half a character.
        if (end < text.length && text[end - 1].isHighSurrogate()) end--
        leaves.add(Leaf(text.substring(start, end)))
        start = end
    }
    return balanced(leaves, 0, leaves.size)
}

private fun balanced(nodes: List<Node>, from: Int, to: Int): Node {
    if (to - from == 1) return nodes[from]
    val middle = (from + to) ushr 1
    return Branch(balanced(nodes, from, middle), balanced(nodes, middle, to))
}

private fun Node.forEachPiece(take: (String) -> Unit) {
    when (this) {
        is Leaf -> take(text)
        is Branch -> {
            left.forEachPiece(take)
            right.forEachPiece(take)
        }
    }
}

private fun appendRange(node: Node, start: Int, end: Int, out: StringBuilder) {
    when (node) {
        is Leaf -> out.append(node.text, start, end)
        is Branch -> {
            val split = node.left.length
            if (start < split) appendRange(node.left, start, minOf(end, split), out)
            if (end > split) appendRange(node.right, max(0, start - split), end - split, out)
        }
    }
}

private fun split(node: Node, at: Int): Pair<Node, Node> = when (node) {
    is Leaf -> Leaf(node.text.substring(0, at)) to Leaf(node.text.substring(at))
    is Branch -> if (at <= node.left.length) {
        val (a, b) = split(node.left, at)
        a to join(b, node.right)
    } else {
        val (a, b) = split(node.right, at - node.left.length)
        join(node.left, a) to b
    }
}

/** [a] followed by [b], as an AVL tree joins two: the result is at most one level deeper. */
private fun join(a: Node, b: Node): Node {
    if (a.length == 0) return b
    if (b.length == 0) return a
    if (a is Leaf && b is Leaf && a.length + b.length <= Rope.CHUNK) return Leaf(a.text + b.text)
    if (a.depth > b.depth + 1) {
        a as Branch
        return balance(a.left, join(a.right, b))
    }
    if (b.depth > a.depth + 1) {
        b as Branch
        return balance(join(a, b.left), b.right)
    }
    return Branch(a, b)
}

/** A branch of [l] and [r], rotated once or twice if one side is two levels deeper. */
private fun balance(l: Node, r: Node): Node {
    if (l.depth > r.depth + 1) {
        l as Branch
        if (l.left.depth >= l.right.depth) return Branch(l.left, Branch(l.right, r))
        val lr = l.right as Branch
        return Branch(Branch(l.left, lr.left), Branch(lr.right, r))
    }
    if (r.depth > l.depth + 1) {
        r as Branch
        if (r.right.depth >= r.left.depth) return Branch(Branch(l, r.left), r.right)
        val rl = r.left as Branch
        return Branch(Branch(l, rl.left), Branch(rl.right, r.right))
    }
    return Branch(l, r)
}
