package dev.kpui.editor.svg

import dev.kpui.editor.model.Xml

/** An element of an SVG file, with the elements and the text in it. */
internal class SvgNode(val name: String, val attributes: Map<String, String>, val parent: SvgNode?) {
    /** [SvgNode]s, and strings for the text between them. */
    val inside = ArrayList<Any>()
    val nodes: List<SvgNode> get() = inside.filterIsInstance<SvgNode>()
    val classes: List<String> by lazy(LazyThreadSafetyMode.NONE) { attributes["class"]?.split(' ', '\t', '\n')?.filter { it.isNotEmpty() }.orEmpty() }

    // What rules and the element's own `style` say, before the attributes.
    var styles: Map<String, String>? = null

    /** What the element itself says about [property], not what it takes from those around it. */
    operator fun get(property: String): String? = styles?.get(property) ?: attributes[property]

    /** The name in a link like `href="#name"`. */
    val target: String? get() = (attributes["href"] ?: attributes["xlink:href"])?.trim()?.takeIf { it.startsWith("#") }?.substring(1)

    /** How many characters say what it is, which is how long it takes to read them again. */
    val weight: Int by lazy(LazyThreadSafetyMode.NONE) { attributes.values.sumOf { it.length } + inside.sumOf { (it as? String)?.length ?: 0 } }

    /** All text in it. */
    fun text(): String = buildString { for (part in inside) append(if (part is SvgNode) part.text() else part as String) }

    companion object {
        /** The outermost element of [xml], one of [roots], with all in it, or `null`; what comes behind a mistake is not there. */
        fun read(xml: String, roots: Set<String> = setOf("svg")): SvgNode? {
            var root: SvgNode? = null
            val open = ArrayList<SvgNode>()
            var texts = 0
            var skipped = 0
            Xml.scan(xml, object : Xml.Handler {
                override val takesText: Boolean get() = texts > 0
                override fun start(name: String, attributes: Map<String, String>) {
                    if (root != null && open.isEmpty()) return
                    // Deeper than anybody draws; the elements are gone through one in the other.
                    if (skipped > 0 || open.size >= DEEPEST) { skipped++; return }
                    val plain = name.substringAfter(':')
                    val parent = open.lastOrNull()
                    if (parent == null && plain !in roots) { skipped++; return }
                    val node = SvgNode(plain, attributes, parent)
                    if (parent == null) root = node else parent.inside.add(node)
                    open.add(node)
                    if (plain == "text" || plain == "style") texts++
                }
                override fun text(text: String) {
                    open.lastOrNull()?.inside?.add(text)
                }
                override fun end(name: String) {
                    if (skipped > 0) { skipped--; return }
                    val plain = name.substringAfter(':')
                    val at = open.indexOfLast { it.name == plain }
                    if (at < 0) return
                    while (open.size > at) {
                        val gone = open.removeAt(open.size - 1)
                        if (gone.name == "text" || gone.name == "style") texts--
                    }
                }
            })
            return root
        }

        private const val DEEPEST = 200
    }
}

/**
 * The rules of a file's `<style>` elements: names of elements, classes and ids, one in the other
 * or a child of the other. Rules for anything else (states, attributes, screens) are left out.
 */
internal class SvgStyles(sheets: List<String>) {
    private class Part(val tag: String?, val id: String?, val classes: List<String>, val isChild: Boolean) {
        fun fits(node: SvgNode) = (tag == null || tag == node.name) && (id == null || id == node.attributes["id"]) && node.classes.containsAll(classes)
    }

    // What is said with `!important` counts more than all the rest, wherever that stands.
    private class Said(val plain: Map<String, String>, val important: Map<String, String>)

    private class Rule(val parts: List<Part>, val weight: Int, val order: Int, val says: Said)

    // By what the last part asks for, since a file may have thousands of rules and elements.
    private val rules = HashMap<String, ArrayList<Rule>>()
    private var count = 0

    // Names in names in names can be tried in more ways than there is time for.
    private var tries = 0

    init {
        for (sheet in sheets) readSheet(sheet)
    }

    val isEmpty: Boolean get() = count == 0

    /** Gives [node] and all in it what the rules and their own `style` say. */
    fun apply(node: SvgNode) {
        val own = node.attributes["style"]
        if (own != null || count > 0) {
            val found = ArrayList<Rule>()
            fun look(key: String) = rules[key]?.filterTo(found) { fits(it.parts, it.parts.size - 1, node) }
            if (count > 0) {
                node.attributes["id"]?.let { look("#$it") }
                for (each in node.classes.distinct()) look(".$each")
                look(node.name)
                look("*")
            }
            if (found.isNotEmpty() || own != null) {
                found.sortWith(compareBy({ it.weight }, { it.order }))
                val all = HashMap<String, String>()
                val inline = own?.let(::declarations)
                for (rule in found) all.putAll(rule.says.plain)
                inline?.let { all.putAll(it.plain) }
                for (rule in found) all.putAll(rule.says.important)
                inline?.let { all.putAll(it.important) }
                node.styles = all
            }
        }
        for (child in node.inside) if (child is SvgNode) apply(child)
    }

    private fun fits(parts: List<Part>, at: Int, node: SvgNode): Boolean {
        if (++tries > MOST_TRIES || !parts[at].fits(node)) return false
        if (at == 0) return true
        var above = node.parent
        while (above != null) {
            if (fits(parts, at - 1, above)) return true
            if (parts[at].isChild) return false
            above = above.parent
        }
        return false
    }

    private fun readSheet(sheet: String) {
        val css = COMMENT.replace(sheet, " ").replace("<!--", " ").replace("-->", " ")
        var at = 0
        while (at < css.length) {
            val open = css.indexOf('{', at)
            if (open < 0) return
            val before = css.substring(at, open)
            // Like `@import "x";`, which has no braces.
            val selectors = before.substringAfterLast(';').trim()
            var close = open + 1
            var depth = 1
            while (close < css.length && depth > 0) {
                if (css[close] == '{') depth++ else if (css[close] == '}') depth--
                close++
            }
            at = close
            if (selectors.startsWith("@")) continue
            val says = declarations(css.substring(open + 1, if (depth == 0) close - 1 else close))
            if (says.plain.isEmpty() && says.important.isEmpty()) continue
            for (selector in selectors.split(',', limit = MOST_RULES)) {
                if (count >= MOST_RULES) return
                val parts = selector(selector.trim()) ?: continue
                val last = parts.last()
                val key = last.id?.let { "#$it" } ?: last.classes.firstOrNull()?.let { ".$it" } ?: last.tag ?: "*"
                val weight = parts.sumOf { (if (it.id != null) 10_000 else 0) + 100 * it.classes.size + if (it.tag != null) 1 else 0 }
                rules.getOrPut(key) { ArrayList() }.add(Rule(parts, weight, count++, says))
            }
        }
    }

    private fun selector(text: String): List<Part>? {
        val parts = ArrayList<Part>()
        var child = false
        for (word in text.replace(">", " > ").split(' ', '\n', '\t', '\r').filter { it.isNotEmpty() }) {
            if (word == ">") { child = true; continue }
            if (!COMPOUND.matches(word)) return null
            var tag: String? = null
            var id: String? = null
            val classes = ArrayList<String>()
            for (piece in PIECE.findAll(word)) when (piece.value[0]) {
                '#' -> id = piece.value.substring(1)
                '.' -> classes.add(piece.value.substring(1))
                '*' -> Unit
                else -> tag = piece.value
            }
            if (parts.size >= 8) return null
            parts.add(Part(tag, id, classes, child))
            child = false
        }
        return parts.takeIf { it.isNotEmpty() }
    }

    companion object {
        /** What `name: value; name: value` says. */
        private fun declarations(text: String): Said {
            val plain = HashMap<String, String>()
            val important = HashMap<String, String>()
            for (each in text.split(';')) {
                val colon = each.indexOf(':')
                if (colon < 0) continue
                val value = each.substring(colon + 1).substringBefore('!').trim()
                if (value.isNotEmpty()) (if ('!' in each) important else plain)[each.substring(0, colon).trim().lowercase()] = value
            }
            return Said(plain, important)
        }

        private const val MOST_RULES = 5000
        private const val MOST_TRIES = 10_000_000
        private val COMMENT = Regex("/\\*[\\s\\S]*?(\\*/|$)")
        private val COMPOUND = Regex("(\\*|[A-Za-z][\\w-]*)?([.#][\\w-]+)*")
        private val PIECE = Regex("[.#]?[\\w-]+|\\*")
    }
}
