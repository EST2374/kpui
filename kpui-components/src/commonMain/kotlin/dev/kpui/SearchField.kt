package dev.kpui

/**
 * A text field to search with: a rounded field with a magnifying glass at its start and, while
 * something is typed, a button at its end that clears it. Escape clears it too; Enter calls
 * [onSubmit] when there is one. Controlled like [textField]:
 *
 * ```
 * searchField(query, placeholder = "Search apps", onSubmit = { model.openFirst() }) { query = it }
 * ```
 *
 * The field fills the width it is given ([style] sets it on the whole, as `w(240.px)` or
 * `flex1()`); [field] styles the text field inside, as an app's `includeComposition()` or `id`.
 * A screen reader hears a text field named by [placeholder] and a "Clear" button.
 *
 * Style rules: `searchfield` on the whole, then those of [textField] (`textfield`, ...) and
 * `searchfield.input` on the field inside.
 */
fun searchField(
    value: String,
    placeholder: String = "Search",
    onSubmit: (() -> Unit)? = null,
    enabled: Boolean = true,
    field: TextInput.() -> Unit = {},
    style: Div.() -> Unit = {},
    onChange: (String) -> Unit,
): Div = buildSearchField(value, placeholder, onSubmit, enabled, field, style, onChange)

/** Adds a [searchField] to this element. */
fun ParentElement.searchField(
    value: String,
    placeholder: String = "Search",
    onSubmit: (() -> Unit)? = null,
    enabled: Boolean = true,
    field: TextInput.() -> Unit = {},
    style: Div.() -> Unit = {},
    onChange: (String) -> Unit,
): Div = add(buildSearchField(value, placeholder, onSubmit, enabled, field, style, onChange))

private fun buildSearchField(
    value: String,
    placeholder: String,
    onSubmit: (() -> Unit)?,
    enabled: Boolean,
    field: TextInput.() -> Unit,
    style: Div.() -> Unit,
    onChange: (String) -> Unit,
): Div {
    val current = theme
    val palette = current.palette
    val metrics = current.metrics
    val height = metrics.controlHeight.value
    val clearable = value.isNotEmpty() && enabled
    val root = Div()
    root.apply {
        relative(); row(); itemsCenter(); minW(160.px)
        // Escape empties the field; with nothing in it Escape is for what is around it (a
        // dialog, a search page that closes).
        onKeyDown { event ->
            if (event.key == Keys.Escape && clearable) onChange("") else event.propagate()
        }
        textField(value, placeholder, enabled, style = {
            flex1(); minW(0.px)
            pillCorners(metrics)
            // Room for the glass before the text and the clear button after it.
            pl((height * 0.5f + 20f).px)
            pr(if (clearable) height.px else (height * 0.5f).px)
            if (onSubmit != null) onSubmit(onSubmit)
            current.styles.apply(this, "searchfield.input")
            field()
        }, onChange = onChange)
        // In the middle of the field, however high a style rule or the caller makes it.
        div {
            absolute(); left((height * 0.5f - 6f).px); top(0.px); bottom(0.px); row(); itemsCenter()
            icon(Icons.Search) { size(18.px); stroke(1.8f); color(palette.textMuted) }
        }
        if (clearable) div {
            absolute(); right(((height - 32f) / 2f).px); top(0.px); bottom(0.px); row(); itemsCenter()
            iconButton(Icons.Close, "Clear") {
                id("clear")
                size(32.px); p(8.px)
                // A press leaves the focus in the field, which goes on taking the typing.
                keepFocus()
                onClick { onChange("") }
            }
        }
        current.styles.apply(this, "searchfield")
        style()
    }
    return root
}
