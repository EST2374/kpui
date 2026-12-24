package dev.kpui

/**
 * One choice out of a few, as segments of one rounded bar: the units of a weather app, a view
 * as a list or a grid, day, week and month. The chosen segment is filled with the accent
 * colour; the segments are all as wide as the widest, or share the width the bar is given
 * equally. [label] writes an option; an option with an [icon] shows it before
 * the label.
 *
 * Controlled like every input: [selected] is the chosen option and [onChange] asks for another.
 *
 * ```
 * var view by state(Layout.List)
 * ...
 * segmentedButton(Layout.entries, view, label = { it.title }) { view = it }
 * ```
 *
 * With the keyboard, the bar takes the focus once and Left and Right (Home, End) choose the
 * option before or after (the first, the last), as in a group of radio buttons. A screen reader
 * hears each segment as a radio button, checked or not.
 *
 * Style rules: `segmented` on the bar, `segmented.segment` on every segment and
 * `segmented.segment.selected` on the chosen one.
 */
fun <T> segmentedButton(
    options: List<T>,
    selected: T,
    label: (T) -> String = { it.toString() },
    icon: (T) -> String? = { null },
    enabled: Boolean = true,
    style: Div.() -> Unit = {},
    onChange: (T) -> Unit,
): Div = buildSegmentedButton(options, selected, label, icon, enabled, style, onChange)

/** Adds a [segmentedButton] to this element. */
fun <T> ParentElement.segmentedButton(
    options: List<T>,
    selected: T,
    label: (T) -> String = { it.toString() },
    icon: (T) -> String? = { null },
    enabled: Boolean = true,
    style: Div.() -> Unit = {},
    onChange: (T) -> Unit,
): Div = add(buildSegmentedButton(options, selected, label, icon, enabled, style, onChange))

private fun <T> buildSegmentedButton(
    options: List<T>,
    selected: T,
    label: (T) -> String,
    icon: (T) -> String?,
    enabled: Boolean,
    style: Div.() -> Unit,
    onChange: (T) -> Unit,
): Div {
    require(options.isNotEmpty()) { "A segmented button needs at least one option" }
    val current = theme
    val palette = current.palette
    val metrics = current.metrics
    val chosen = options.indexOf(selected)

    fun choose(index: Int) {
        val target = index.coerceIn(0, options.size - 1)
        if (target != chosen) onChange(options[target])
    }

    val bar = Div()
    bar.apply {
        // Columns of one width: the widest label's, or equal shares of a width the bar is given.
        // One row that takes the bar's height, whatever the caller makes of it.
        gridCols(options.size); gridRows(1); flexNone()
        h(metrics.controlHeight)
        pillCorners(metrics)
        border(metrics.borderWidth, palette.border)
        bg(palette.surface)
        // The segments' fills are clipped to the bar's round ends.
        overflowHidden()
        focusable()
        enabled(enabled)
        whenDisabled { opacity(0.5f) }
        focusVisible { shadow(palette.focusRing, blur = 0.px, spread = 2.px) }
        onKeyDown { event ->
            when (event.key) {
                // Without a choice yet, the first arrow chooses the first option.
                Keys.Left, Keys.Up -> choose(if (chosen < 0) 0 else chosen - 1)
                Keys.Right, Keys.Down -> choose(if (chosen < 0) 0 else chosen + 1)
                Keys.Home -> choose(0)
                Keys.End -> choose(options.size - 1)
                else -> event.propagate()
            }
        }
        for ((index, option) in options.withIndex()) {
            val on = index == chosen
            val words = label(option)
            val svgPath = icon(option)
            div {
                id(index)
                minW(0.px)
                row(); center(); gap(6.px)
                px(14.px)
                if (index > 0) borderL(metrics.borderWidth)
                borderColor(palette.border)
                textSize((metrics.fontSize.value - 1f).px); medium()
                role(Role.RadioButton); label(words); checked(on)
                if (on) {
                    bg(palette.accent); textColor(palette.onAccent)
                } else {
                    textColor(palette.text)
                    if (enabled) {
                        cursorPointer()
                        hover { bg(palette.surfaceHover) }
                        active { bg(palette.surfacePressed) }
                    }
                }
                if (enabled) onClick { if (!on) onChange(option) }
                if (svgPath != null) icon(svgPath) { size(16.px); stroke(1.8f); flexNone() }
                text(words) { ellipsis() }
                current.styles.apply(this, "segmented.segment")
                if (on) current.styles.apply(this, "segmented.segment.selected")
            }
        }
        current.styles.apply(this, "segmented")
        style()
    }
    return bar
}
