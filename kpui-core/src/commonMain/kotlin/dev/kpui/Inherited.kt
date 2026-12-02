package dev.kpui

/**
 * A value that elements inherit from the elements around them, the way they inherit a text
 * style, and that `render` reads: what a theme, a locale or a density is for one part of a
 * window. Compose calls this a composition local, Flutter an inherited widget.
 *
 * ```
 * val Density = Inherited("density") { 1f }
 *
 * override fun render() = div {
 *     text("Scale ${Density.current}")              // 1, or what the window or a parent provides
 *     provide(Density, 2f) { child(preview) }       // the preview, and every view in it, reads 2
 * }
 * ```
 *
 * The value comes from the nearest [provide] around the place that asks, then from the window
 * (`window[Density] = 1.5f`), and else from [default]. It is looked up where the elements are
 * built: in `render`, in the block of [provide] itself, and in what elements build while they
 * are laid out (the rows of a `uniformList`). A view embedded with `child` gets the value of the
 * place it is shown at. Handlers run later, outside the tree: read the value in `render` and
 * keep it in a local for them.
 *
 * A view renders again when a value around it changes, whether its `render` reads it or not:
 * values are for things that change rarely and apply to whole subtrees. A value that changes
 * often (a selection, a model) belongs in `state`. Values are compared with `equals`; a parent
 * that provides an equal value again leaves the views below it as they are.
 *
 * Outside a window's frame (a test calling `render()` itself) [provide] still applies to its
 * block, and everything else sees [default].
 */
class Inherited<T>(private val name: String, private val default: () -> T) {
    /** The value in effect where this runs; see the class description for where that comes from. */
    val current: T get() = valueIn(currentInherited())

    internal fun valueIn(values: InheritedValues?): T {
        var link = values
        while (link != null) {
            @Suppress("UNCHECKED_CAST")
            if (link.key === this) return link.value as T
            link = link.outer
        }
        return default()
    }

    override fun toString(): String = name
}

/**
 * Adds a [Div] whose [block], and everything inside it, sees [value] for [key]. The block styles
 * the div as usual: `provide(Density, 2f) { p(8.px); child(preview) }`.
 */
fun <T> ParentElement.provide(key: Inherited<T>, value: T, block: Div.() -> Unit = {}): Div =
    add(providing(key, value, block))

/** Creates a [Div] whose [block], and everything inside it, sees [value] for [key]. */
fun <T> provide(key: Inherited<T>, value: T, block: Div.() -> Unit = {}): Div = providing(key, value, block)

// Called by both builders: inside the one on ParentElement, `provide(...)` would be itself.
private fun <T> providing(key: Inherited<T>, value: T, block: Div.() -> Unit): Div {
    val div = Div()
    val window = Kpui.windowDrawingHere()
    val outer = if (window != null) window.inherited else OutsideFrames.values
    val values = InheritedValues(key, value, outer)
    div.provided = values
    if (window != null) window.inherited = values else OutsideFrames.values = values
    try {
        div.block()
    } finally {
        if (window != null) window.inherited = outer else OutsideFrames.values = outer
    }
    return div
}

/**
 * The values in effect at one place of the tree: the one provided nearest to it, linked to
 * those further out. A chain is made once per [provide] in a render and shared by everything
 * below it, so that passing it on costs a reference.
 */
internal class InheritedValues(val key: Inherited<*>, val value: Any?, val outer: InheritedValues?) {
    /** This chain without the entries for [removed]. */
    fun without(removed: Inherited<*>): InheritedValues? {
        val rest = outer?.without(removed)
        return when {
            key === removed -> rest
            rest === outer -> this
            else -> InheritedValues(key, value, rest)
        }
    }
}

/**
 * Whether the same values are in effect under two chains: each key has an equal value in both.
 * An outer value that a nearer one hides does not count, so a window's value changing under a
 * subtree that provides its own leaves that subtree alone.
 */
internal fun sameInherited(a: InheritedValues?, b: InheritedValues?): Boolean =
    a === b || (covers(a, b) && covers(b, a))

/** Whether every key that has a value under [a] has an equal one under [b]. */
private fun covers(a: InheritedValues?, b: InheritedValues?): Boolean {
    var link = a
    while (link != null) {
        // Chains are a handful of links long: looking up is cheaper than remembering.
        if (find(a, link.key) === link) {
            val other = find(b, link.key) ?: return false
            if (other.value != link.value) return false
        }
        link = link.outer
    }
    return true
}

private fun find(values: InheritedValues?, key: Inherited<*>): InheritedValues? {
    var link = values
    while (link != null && link.key !== key) link = link.outer
    return link
}

/** The values for the code running now: those of the window this thread draws, else [OutsideFrames]. */
internal fun currentInherited(): InheritedValues? {
    val window = Kpui.windowDrawingHere() ?: return OutsideFrames.values
    return window.inherited
}

/** What [provide] provides while no window draws on this thread, for `render` called by hand. */
private object OutsideFrames {
    var values: InheritedValues? = null
}
