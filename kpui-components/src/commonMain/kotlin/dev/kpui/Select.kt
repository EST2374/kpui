package dev.kpui

/**
 * One choice out of a list, in a field that opens a menu of the options: a country, a
 * language, a sort order, where a [segmentedButton] would have too many segments. The field
 * shows the chosen option's [label] (or [placeholder] while [selected] is none of [options]) and
 * a chevron; the menu marks the chosen option with a check. `null` can be an option like any
 * other: "Never" beside the days, "Off" beside the times.
 *
 * Controlled like every input, and twice as [datePicker] is: [selected] is the chosen option and
 * [onChange] asks for another; [open] says whether the menu shows and [onOpenChange] asks to
 * open or close it. Choosing closes it.
 *
 * ```
 * var language by state("English")
 * var open by state(false)
 * ...
 * select(languages, language, open, onOpenChange = { open = it }) { language = it }
 * ```
 *
 * With the keyboard the field takes the focus: Enter, Space or Alt+Down open the menu, whose
 * keys are those of [menu], with the focus on the chosen option; Up and Down change the choice
 * without opening it. A screen reader hears a button that says the field's name ([name]) and
 * the choice, and whether the menu is open.
 *
 * Style rules: `select` on the field, then the menu's own (`menu`, `menu.item`) and
 * `select.option.selected` on the chosen option in it.
 */
fun <T> select(
    options: List<T>,
    selected: T?,
    open: Boolean,
    onOpenChange: (Boolean) -> Unit,
    label: (T) -> String = { it.toString() },
    placeholder: String = "",
    name: String? = null,
    enabled: Boolean = true,
    style: Div.() -> Unit = {},
    onChange: (T) -> Unit,
): Div = buildSelect(options, selected, open, onOpenChange, label, placeholder, name, enabled, style, onChange)

/** Adds a [select] to this element. */
fun <T> ParentElement.select(
    options: List<T>,
    selected: T?,
    open: Boolean,
    onOpenChange: (Boolean) -> Unit,
    label: (T) -> String = { it.toString() },
    placeholder: String = "",
    name: String? = null,
    enabled: Boolean = true,
    style: Div.() -> Unit = {},
    onChange: (T) -> Unit,
): Div = add(buildSelect(options, selected, open, onOpenChange, label, placeholder, name, enabled, style, onChange))

private fun <T> buildSelect(
    options: List<T>,
    selected: T?,
    open: Boolean,
    onOpenChange: (Boolean) -> Unit,
    label: (T) -> String,
    placeholder: String,
    name: String?,
    enabled: Boolean,
    style: Div.() -> Unit,
    onChange: (T) -> Unit,
): Div {
    val current = theme
    val palette = current.palette
    val metrics = current.metrics
    val chosen = options.indexOf(selected)
    val shown = if (chosen >= 0) label(options[chosen]) else null

    fun step(by: Int) {
        if (options.isEmpty()) return
        val target = if (chosen < 0) 0 else (chosen + by).coerceIn(0, options.size - 1)
        if (target != chosen) onChange(options[target])
    }

    val field = Div()
    field.apply {
        row(); itemsCenter(); gap(8.px); flexNone()
        h(metrics.controlHeight); minW(160.px); pl(12.px); pr(8.px)
        corners(metrics.radius)
        bg(palette.surface)
        border(metrics.borderWidth, if (open) palette.accent else palette.border)
        textColor(palette.text)
        cursorPointer()
        focusable()
        enabled(enabled)
        role(Role.Button)
        label(listOfNotNull(name, shown ?: placeholder.ifEmpty { null }).joinToString(", "))
        expanded(open)
        hover { borderColor(if (open) palette.accent else palette.borderStrong) }
        focusVisible { shadow(palette.focusRing, blur = 0.px, spread = 2.px) }
        whenDisabled { opacity(0.5f) }
        onClick { onOpenChange(!open) }
        onKeyDown { event ->
            when {
                event.key == Keys.Down && event.modifiers.alt -> onOpenChange(true)
                event.key == Keys.Down -> step(1)
                event.key == Keys.Up -> step(-1)
                else -> event.propagate()
            }
        }
        text(shown ?: placeholder) {
            grow(); minW(0.px); ellipsis()
            if (shown == null) textColor(palette.textMuted)
        }
        icon(Icons.ChevronDown) { size(16.px); stroke(2f); flexNone(); color(palette.textMuted) }
        menu(open, onClose = { onOpenChange(false) }) {
            for ((index, option) in options.withIndex()) {
                val on = index == chosen
                val entry = item(label(option)) { if (!on) onChange(option) }
                entry.apply {
                    id(index)
                    selected(on)
                    if (on) {
                        textColor(palette.accent)
                        icon(Icons.Check) { size(16.px); stroke(2f); flexNone() }
                        // The menu opens with the focus on the chosen option, not the first.
                        autoFocus()
                        current.styles.apply(this, "select.option.selected")
                    }
                }
            }
        }
        current.styles.apply(this, "select")
        style()
    }
    return field
}
