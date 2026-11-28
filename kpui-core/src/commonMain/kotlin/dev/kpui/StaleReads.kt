package dev.kpui

import kotlin.math.min

/**
 * What [Kpui.staleReadCheck] reports: [view] was reused, but its `render` returns different
 * elements now although no `state` it read has changed. The window goes on showing the old
 * ones until something else makes the view render. The cause is a read of something that is
 * not `state`: a plain field, a constructor argument, a global, a list changed in place.
 */
class StaleRead internal constructor(
    /** The view whose `render` read something other than `state`. */
    val view: View,
    /** Where the first difference is, from the view's own element: `div > div[1] > text[0]`. */
    val path: String,
    /** What differs there: what the kept elements say, then what `render` says now. */
    val difference: String,
) {
    /** One paragraph for a log or a failing test: the view, the place and what to do about it. */
    val message: String
        get() = "${nameOf(view)} shows out-of-date elements: its render() returns different ones " +
            "now, although no state it read has changed. At $path: $difference. Make what " +
            "render() reads a `state` property, or call notify() on the view after changing it; " +
            "a parent passes data to a child view with child(key, create) { it.property = value }."

    override fun toString(): String = message
}

private fun nameOf(view: View): String = view::class.simpleName ?: "A view"

/**
 * Follows one second render of [view] for [Kpui.staleReadCheck]: what it noticed while
 * `render` ran, and the comparison of the elements afterwards.
 */
internal class StaleReadProbe(private val view: View) {
    /** The first difference noticed while `render` ran, if any. */
    var found: StaleRead? = null
        private set

    /** The update block of `child(key, ...)` gave [child] a different value than before. */
    fun changed(child: View, key: Any) {
        if (found != null) return
        found = StaleRead(
            view, "child($key) ${nameOf(child)}",
            "its update block assigned a value the child did not have",
        )
    }

    /** `render` threw where it did not before. */
    fun threw(error: Exception) {
        if (found == null) found = StaleRead(view, "render()", "it threw $error")
    }

    /** The first difference between the elements the window kept and [fresh] ones, if any. */
    fun compare(kept: Element, fresh: Element): StaleRead? = difference(kept, fresh, kept.kind)

    private fun difference(kept: Element, fresh: Element, path: String): StaleRead? {
        if (kept.kind != fresh.kind) return StaleRead(view, path, "${kept.kind} became ${fresh.kind}")
        if (kept is ViewElement && fresh is ViewElement) return viewDifference(kept, fresh, path)
        val before = ArrayList<String>().also { kept.describe(it) }
        val after = ArrayList<String>().also { fresh.describe(it) }
        if (before != after) return StaleRead(view, path, change(before, after))
        val keptChildren = kept.renderedChildren
        val freshChildren = fresh.renderedChildren
        for (i in 0 until min(keptChildren.size, freshChildren.size)) {
            val child = freshChildren[i]
            difference(keptChildren[i], child, "$path > ${step(child, i)}")?.let { return it }
        }
        if (keptChildren.size != freshChildren.size) {
            return StaleRead(view, path, "${keptChildren.size} children became ${freshChildren.size}")
        }
        return null
    }

    private fun viewDifference(kept: ViewElement, fresh: ViewElement, path: String): StaleRead? {
        if (kept.key != fresh.key) return StaleRead(view, path, "key ${kept.key} became ${fresh.key}")
        if (kept.view === fresh.view) return null
        // A view made in `render` itself is a new object every time: that is no difference, as
        // long as it is the same kind of view. One that a window shows already is another view.
        if (!fresh.view.shown && kept.view::class == fresh.view::class) return null
        return StaleRead(view, path, "it shows another ${nameOf(fresh.view)} than before")
    }

    private fun step(element: Element, index: Int): String {
        val id = (element as? Div)?.idKey
        return if (id != null) "${element.kind}#$id" else "${element.kind}[$index]"
    }

    /** The first entry that differs; of a long one such as a whole style, only the parts that do. */
    private fun change(before: List<String>, after: List<String>): String {
        var i = 0
        while (i < before.size && i < after.size && before[i] == after[i]) i++
        val was = before.getOrNull(i)
        val now = after.getOrNull(i)
        if (was == null) return "$now was added"
        if (now == null) return "$was is gone"
        val name = was.substringBefore('=')
        if (name != now.substringBefore('=')) return "$was became $now"
        val wasParts = parts(was.substringAfter('='))
        val nowParts = parts(now.substringAfter('='))
        if (wasParts.size == 1 && nowParts.size == 1) return "$was became $now"
        val removed = wasParts.filter { it !in nowParts }
        val added = nowParts.filter { it !in wasParts }
        return "$name: ${removed.joinToString()} became ${added.joinToString()}"
    }

    /** `Style(a=1, b=Px(2), c=[x, y])` as its top-level parts `a=1`, `b=Px(2)`, `c=[x, y]`. */
    private fun parts(value: String): List<String> {
        val open = value.indexOf('(')
        if (open < 0 || !value.endsWith(")")) return listOf(value)
        val inner = value.substring(open + 1, value.length - 1)
        val result = ArrayList<String>()
        var depth = 0
        var start = 0
        for (i in inner.indices) {
            when (inner[i]) {
                '(', '[', '{' -> depth++
                ')', ']', '}' -> depth--
                ',' -> if (depth == 0) {
                    result.add(inner.substring(start, i).trim())
                    start = i + 1
                }
            }
        }
        result.add(inner.substring(start).trim())
        return result
    }
}
