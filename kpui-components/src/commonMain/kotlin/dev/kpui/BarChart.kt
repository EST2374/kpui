package dev.kpui

/**
 * Values as a row of bars from one ground line: the steps of a week, the hours of a day, what an
 * app used in the last months. One series in one colour; the height is what is compared, so the
 * bars always start at 0.
 *
 * ```
 * barChart(steps, listOf("Mon", "Tue", "Wed", "Thu", "Fri", "Sat", "Sun"), selected = day, goal = 8000f) { day = it }
 * ```
 *
 * [labels] stand below: one for each bar, or fewer that share the width evenly and stand where
 * their part begins (four labels under the 24 hours of a day); a list that is empty leaves the
 * line out. [goal] draws a line across the bars at its height. The highest value, or the goal
 * with some room above it, fills the bars' [height], unless [max] says what does: give it where
 * several charts are compared. A value of 0 is a dot on the ground, so that the row still reads
 * as one; values below 0 and NaN are drawn as 0. A chart that is given a height of its own in
 * [style] (`flex1()`, `h(...)`) hands what is left to the bars.
 *
 * With [onSelect] a bar can be chosen, by a tap anywhere in its column, and with Left, Right,
 * Home and End once the chart has the focus; [selectable] leaves some out (days to come). It is
 * controlled: [selected] is the bar in the accent colour, the others are a quieter shade of it.
 * Without a selection all have the accent colour.
 *
 * [describe] says a bar in words, `"Tuesday, 6,204 steps"`: in a bubble where the pointer rests
 * and to a screen reader, which finds each bar by it. Unless given, it is the label and the value.
 *
 * Style rules: `barchart`, `barchart.bar`, `barchart.bar.selected`, `barchart.goal`, whose upper
 * border is the line, and `barchart.label` for the line of labels.
 */
fun barChart(
    values: List<Float>,
    labels: List<String> = emptyList(),
    selected: Int? = null,
    goal: Float? = null,
    max: Float? = null,
    height: Px = 96.px,
    describe: ((Int) -> String)? = null,
    selectable: (Int) -> Boolean = { true },
    style: Div.() -> Unit = {},
    onSelect: ((Int) -> Unit)? = null,
): Div = buildBarChart(values, labels, selected, goal, max, height, describe, selectable, style, onSelect)

/** Adds a [barChart] to this element. */
fun ParentElement.barChart(
    values: List<Float>,
    labels: List<String> = emptyList(),
    selected: Int? = null,
    goal: Float? = null,
    max: Float? = null,
    height: Px = 96.px,
    describe: ((Int) -> String)? = null,
    selectable: (Int) -> Boolean = { true },
    style: Div.() -> Unit = {},
    onSelect: ((Int) -> Unit)? = null,
): Div = add(buildBarChart(values, labels, selected, goal, max, height, describe, selectable, style, onSelect))

/** How much of its column a bar takes, and how wide it gets at most. */
private const val BAR_SHARE = 0.6f
private const val WIDEST_BAR = 24f

/** The side of the dot for nothing, and the height of the least that is something. */
private const val DOT = 4f
private const val LOWEST_BAR = 6f

/** The radius at the foot of a bar. */
private const val FOOT = 3f

/** How far the goal stays below the top, so that a better day still shows as one. */
private const val ABOVE_GOAL = 1.15f

private fun Float.orNone(): Float = if (this > 0f && this < Float.POSITIVE_INFINITY) this else 0f

/** 3 for 3.0 and 3.5 for 3.5. */
private fun plain(value: Float): String =
    if (value == value.toLong().toFloat()) value.toLong().toString() else value.toString()

private fun buildBarChart(
    values: List<Float>,
    labels: List<String>,
    selected: Int?,
    goal: Float?,
    max: Float?,
    height: Px,
    describe: ((Int) -> String)?,
    selectable: (Int) -> Boolean,
    style: Div.() -> Unit,
    onSelect: ((Int) -> Unit)?,
): Div {
    val current = theme
    val palette = current.palette
    // The upper end is cut as the theme cuts corners, the foot stands nearly square on the ground.
    val ends = current.metrics.radii(8f)
    val quiet = palette.surface.mix(palette.accent, 0.42f)
    val line = goal?.orNone()
    val top = max?.orNone()?.takeIf { it > 0f }
        ?: maxOf(values.maxOfOrNull { it.orNone() } ?: 0f, (line ?: 0f) * ABOVE_GOAL).takeIf { it > 0f } ?: 1f
    val oneEach = labels.size == values.size

    fun words(index: Int): String = when {
        describe != null -> describe(index)
        oneEach -> "${labels[index]}, ${plain(values[index])}"
        else -> plain(values[index])
    }

    // The next bar that can be chosen, from [from] on in steps of [step].
    fun choose(from: Int, step: Int) {
        var index = from
        while (index in values.indices && !selectable(index)) index += step
        if (index in values.indices && index != selected) onSelect?.invoke(index)
    }

    val root = Div()
    root.apply {
        col()
        if (onSelect != null) {
            focusable(); rounded(4.px)
            focusVisible { shadow(palette.focusRing, blur = 0.px, spread = 2.px) }
            onKeyDown { event ->
                when (event.key) {
                    // Without a choice yet, the first arrow chooses the first bar.
                    Keys.Left -> choose(if (selected == null) 0 else selected - 1, if (selected == null) 1 else -1)
                    Keys.Right -> choose(if (selected == null) 0 else selected + 1, 1)
                    Keys.Home -> choose(0, 1)
                    Keys.End -> choose(values.lastIndex, -1)
                    else -> event.propagate()
                }
            }
        }
        div {
            relative(); row(); h(height); grow(); shrink(); minH(0.px)
            if (line != null) div {
                // The upper edge of a box as high as the goal: level with the top of a bar that reaches it.
                absolute(); left(0.px); right(0.px); bottom(0.px); h(Fraction((line / top).coerceAtMost(1f)))
                borderT(1.px); borderColor(palette.borderStrong)
                current.styles.apply(this, "barchart.goal")
            }
            for ((index, value) in values.withIndex()) div {
                val on = index == selected
                val share = (value.orNone() / top).coerceAtMost(1f)
                val open = onSelect != null && selectable(index)
                id(index); flex1(); minW(0.px); hFull(); col(); justifyEnd(); itemsCenter()
                label(words(index)); tooltip(words(index))
                if (onSelect == null) {
                    role(Role.Image)
                } else {
                    if (selected == null) role(Role.Button) else { role(Role.RadioButton); checked(on) }
                    enabled(open)
                    if (open) { cursorPointer(); onClick { if (!on) onSelect(index) } }
                }
                div {
                    w(Fraction(BAR_SHARE)); maxW(WIDEST_BAR.px); flexNone()
                    if (share == 0f) roundedFull()
                    else rounded(ends.topLeft.px, ends.topRight.px, minOf(ends.bottomRight, FOOT).px, minOf(ends.bottomLeft, FOOT).px)
                    bg(if (share == 0f) palette.track else if (on || selected == null) palette.accent else quiet)
                    animate(share) {
                        if (it == 0f) { h(DOT.px); maxW(DOT.px) } else { h(Fraction(it)); minH(LOWEST_BAR.px) }
                    }
                    current.styles.apply(this, "barchart.bar")
                    if (on) current.styles.apply(this, "barchart.bar.selected")
                }
            }
        }
        if (labels.isNotEmpty()) div {
            row(); mt(6.px); flexNone(); textSize(12.px); textColor(palette.textMuted)
            for ((index, words) in labels.withIndex()) text(words) {
                flex1(); minW(0.px); ellipsis()
                if (oneEach) textCenter()
                if (oneEach && index == selected) { weight(FontWeight.SemiBold); color(palette.text) }
            }
            current.styles.apply(this, "barchart.label")
        }
        current.styles.apply(this, "barchart")
        style()
    }
    return root
}
