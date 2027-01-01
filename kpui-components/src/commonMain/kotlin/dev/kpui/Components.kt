package dev.kpui

import kotlin.math.round
import kotlin.math.roundToInt

/** SVG path data for the few glyphs the components need, drawn as 24×24 outlines. */
object Icons {
    const val Check = "M20 6 9 17l-5-5"
    const val Close = "M18 6 6 18M6 6l12 12"
    const val Plus = "M5 12h14M12 5v14"
    const val Minus = "M5 12h14"
    const val ChevronLeft = "m15 18-6-6 6-6"
    const val ChevronRight = "m9 18 6-6-6-6"
    const val ChevronDown = "m6 9 6 6 6-6"
    const val Menu = "M4 6h16M4 12h16M4 18h16"
    const val Search = "M10.5 4a6.5 6.5 0 1 1 0 13 6.5 6.5 0 0 1 0-13zM20 20l-4.8-4.8"

    /** Two sheets, one over the other. */
    const val Copy = "M9 9h11v11H9zM15 5V4H4v11h1"
}

/** A stronger shade of a colour for hover and pressed states: darker on light themes, lighter on dark ones. */
internal fun Color.emphasize(amount: Float): Color = if (theme.isDark) lighten(amount) else darken(amount)

/** The halo focusable components show while their focus should be seen (see `focusVisible`). */
private fun StyleScope.focusRing(palette: Palette) {
    shadow(palette.focusRing, blur = 0.px, spread = 2.px)
}

// ---------------------------------------------------------------------------------------------
// Root and containers
// ---------------------------------------------------------------------------------------------
//
// Every component comes twice, like the builders of kpui-core: without a receiver it makes the
// element, on `ParentElement` it also adds it to the element whose block it is called in. The
// second calls the first by its qualified name. Unqualified, the name would mean the function
// itself there, since an extension of a receiver in scope comes before a plain function; and
// an extension cannot be called by a qualified name, so that one is the plain function.

private fun Div.applySurface() {
    val current = theme
    sizeFull()
    style.padding = SystemAppearance.safeArea
    reportPageBehindBars(current.isDark, current.palette.window)
    bg(current.palette.window)
    textColor(current.palette.text)
    textSize(current.metrics.fontSize)
    current.metrics.fontFamily?.let { fontFamily(it) }
}

/**
 * The themed root of a window: fills it with the window colour and sets the default text
 * colour, size and font for everything inside. Use it as the outermost element of `render()`.
 * Its padding is the system's safe area, so content stays clear of status bars and the keyboard
 * on Android; add your own padding on an inner element. The background of an element that ends at
 * one of the bars, a header or a [navigationBar], goes on behind it. An `absolute()` child is
 * placed from the surface's edge, padding or not, as in CSS, and so lies under the bars: what
 * floats goes into [floating] instead, which keeps it clear of them, of the keyboard and of the
 * bars that say [Div.keepClear].
 */
fun surface(block: Div.() -> Unit = {}): Div {
    val root = Div()
    root.applySurface()
    root.block()
    return root
}

/**
 * A [surface] with [Themes] of its own, for an app that brings its look along: inside it
 * [theme] comes from [themes], whatever the window's are, and their [Themes.mode] switches the
 * app between light and dark. Two apps in one process (two activities, two windows) then keep
 * their looks apart without touching [ThemeManager]:
 *
 * ```
 * class ChatView(val themes: Themes = Themes(Theme.light().withAccent(green), Theme.dark().withAccent(green))) : View() {
 *     override fun render() = surface(themes) { /* reads the chat's theme */ }
 * }
 * ```
 */
fun surface(themes: Themes, block: Div.() -> Unit = {}): Div = themed(themes) {
    applySurface()
    block()
}

/** A raised box with border and padding. Restyle all cards with the `card` rule. */
fun card(block: Div.() -> Unit = {}): Div {
    val current = theme
    val card = Div()
    card.bg(current.palette.surface)
    card.border(current.metrics.borderWidth, current.palette.border)
    card.corners(current.metrics.radius + 2.px)
    card.p(16.px)
    current.styles.apply(card, "card")
    card.block()
    return card
}

/** Adds a [card] to this element. */
fun ParentElement.card(block: Div.() -> Unit = {}): Div = add(dev.kpui.card(block))

/** A hairline between sections; [vertical] for use inside a row. */
fun divider(vertical: Boolean = false, block: Div.() -> Unit = {}): Div {
    val current = theme
    val line = Div()
    if (vertical) line.w(1.px) else line.h(1.px)
    line.flexNone()
    line.bg(current.palette.border)
    current.styles.apply(line, "divider")
    line.block()
    return line
}

/** Adds a [divider] to this element. */
fun ParentElement.divider(vertical: Boolean = false, block: Div.() -> Unit = {}): Div =
    add(dev.kpui.divider(vertical, block))

// ---------------------------------------------------------------------------------------------
// Typography
// ---------------------------------------------------------------------------------------------

/** A title. [level] 1 is the largest, 3 the smallest. */
fun heading(content: String, level: Int = 1, block: Text.() -> Unit = {}): Text = text(content) {
    size(
        when (level) {
            1 -> 24.px
            2 -> 18.px
            else -> 15.px
        },
    )
    weight(FontWeight.SemiBold)
    role(Role.Heading)
    block()
}

/** Adds a [heading] to this element. */
fun ParentElement.heading(content: String, level: Int = 1, block: Text.() -> Unit = {}): Text =
    add(dev.kpui.heading(content, level, block))

/** Small, muted text for hints and secondary information. */
fun caption(content: String, block: Text.() -> Unit = {}): Text {
    val muted = theme.palette.textMuted
    return text(content) {
        size(12.px)
        color(muted)
        block()
    }
}

/** Adds a [caption] to this element. */
fun ParentElement.caption(content: String, block: Text.() -> Unit = {}): Text =
    add(dev.kpui.caption(content, block))

// ---------------------------------------------------------------------------------------------
// Button
// ---------------------------------------------------------------------------------------------

enum class ButtonVariant { Default, Primary, Ghost, Danger }

/**
 * A push button. Add the click handler, and anything else a [Div] accepts, in the block:
 *
 * ```
 * button("Save", ButtonVariant.Primary) { onClick { save() } }
 * ```
 *
 * Leave [label] out to build the content yourself, e.g. with an `icon(...)`.
 */
fun button(
    label: String? = null,
    variant: ButtonVariant = ButtonVariant.Default,
    enabled: Boolean = true,
    block: Div.() -> Unit = {},
): Div {
    val current = theme
    val palette = current.palette
    val metrics = current.metrics
    val button = Div()
    button.apply {
        row(); center(); gap(6.px); flexNone()
        h(metrics.controlHeight); px(12.px)
        buttonCorners(metrics)
        medium()
        cursorPointer()
        focusable()
        enabled(enabled)
        // A button also before the caller gives it a click handler, or while it has none.
        role(Role.Button)
        when (variant) {
            ButtonVariant.Default -> {
                bg(palette.surface)
                border(metrics.borderWidth, palette.border)
                textColor(palette.text)
                hover { bg(palette.surfaceHover); borderColor(palette.borderStrong) }
                active { bg(palette.surfacePressed) }
                whenDisabled { opacity(0.5f) }
            }
            ButtonVariant.Ghost -> {
                border(metrics.borderWidth, Color.Transparent)
                textColor(palette.text)
                hover { bg(palette.surfaceHover) }
                active { bg(palette.surfacePressed) }
                whenDisabled { opacity(0.5f) }
            }
            ButtonVariant.Primary, ButtonVariant.Danger -> {
                val fill = if (variant == ButtonVariant.Primary) palette.accent else palette.danger
                val hovered = fill.emphasize(0.10f)
                val pressed = fill.emphasize(0.20f)
                bg(fill)
                border(metrics.borderWidth, fill)
                textColor(if (variant == ButtonVariant.Primary) palette.onAccent else palette.onDanger)
                hover { bg(hovered); borderColor(hovered) }
                active { bg(pressed); borderColor(pressed) }
                // Not half transparent like the others: that leaves a pale fill under text made
                // for the full one, which nobody can read. Neutral colours say "off" and stay
                // readable. A disabled element takes neither `hover` nor `active`.
                whenDisabled { bg(palette.track); borderColor(palette.track); textColor(palette.textMuted) }
            }
        }
        focusVisible { focusRing(palette) }
        current.styles.apply(this, "button")
        if (variant != ButtonVariant.Default) current.styles.apply(this, "button.${variant.name.lowercase()}")
        if (label != null) text(label)
        block()
    }
    return button
}

/** Adds a [button] to this element. */
fun ParentElement.button(
    label: String? = null,
    variant: ButtonVariant = ButtonVariant.Default,
    enabled: Boolean = true,
    block: Div.() -> Unit = {},
): Div = add(dev.kpui.button(label, variant, enabled, block))

/**
 * A [button] that puts [text] on the clipboard and says "Copied" for a moment, to the eye and to a
 * screen reader ([Window.copy], [justCopied]):
 *
 * ```
 * copyButton(invite.link, "Copy link")
 * ```
 *
 * Where several buttons can hold the same text, give each a [key] of its own, or all of them say so.
 */
fun copyButton(
    text: String,
    label: String = "Copy",
    variant: ButtonVariant = ButtonVariant.Default,
    key: Any = text,
    block: Div.() -> Unit = {},
): Div {
    val copied = justCopied(key)
    return button(if (copied) "Copied" else label, variant) {
        // A live region only while it has news: its label coming back is none.
        if (copied) liveRegion()
        onClick { it.window.copy(text, key) }
        block()
    }
}

/** Adds a [copyButton] to this element. */
fun ParentElement.copyButton(
    text: String,
    label: String = "Copy",
    variant: ButtonVariant = ButtonVariant.Default,
    key: Any = text,
    block: Div.() -> Unit = {},
): Div = add(dev.kpui.copyButton(text, label, variant, key, block))

/**
 * A round button that shows only an icon: back, more, search, a toggle in a toolbar. [icon] is
 * SVG path data on a 24-unit grid, drawn as an outline unless [filled]; [label] is what a screen
 * reader says for it, since there is no text to read. A [selected] button (a toggle that is on)
 * draws its icon in the accent colour. Add the click handler in the block:
 *
 * ```
 * iconButton(Icons.Back, "Back") { onClick { nav.pop() } }
 * ```
 *
 * It is as tall as a button ([Metrics.controlHeight]) and square; the icon fills it inside its
 * padding, so a larger target is `size(48.px); p(12.px)` (a 24 pixel icon), in the block or in
 * the style rule `iconbutton`; a selected one also takes `iconbutton.selected`.
 */
fun iconButton(
    icon: String,
    label: String,
    selected: Boolean = false,
    enabled: Boolean = true,
    filled: Boolean = false,
    block: Div.() -> Unit = {},
): Div = buildIconButton(icon, label, selected, enabled, filled, block)

/** Adds an [iconButton] to this element. */
fun ParentElement.iconButton(
    icon: String,
    label: String,
    selected: Boolean = false,
    enabled: Boolean = true,
    filled: Boolean = false,
    block: Div.() -> Unit = {},
): Div = add(buildIconButton(icon, label, selected, enabled, filled, block))

private fun buildIconButton(
    icon: String,
    label: String,
    selected: Boolean,
    enabled: Boolean,
    filled: Boolean,
    block: Div.() -> Unit,
): Div {
    val current = theme
    val palette = current.palette
    val side = current.metrics.controlHeight
    val button = Div()
    button.apply {
        // The icon stretches over the box inside its padding, so that a rule or the block sizes
        // both with `size` and `p` alone.
        row(); flexNone(); size(side); p((side.value * 0.2f).px)
        roundedFull()
        cursorPointer()
        focusable()
        enabled(enabled)
        role(Role.Button)
        label(label)
        textColor(if (selected) palette.accent else palette.text)
        hover { bg(palette.surfaceHover) }
        active { bg(palette.surfacePressed) }
        focusVisible { focusRing(palette) }
        whenDisabled { opacity(0.5f) }
        icon(icon) {
            flex1()
            if (!filled) stroke(1.8f)
        }
        current.styles.apply(this, "iconbutton")
        if (selected) current.styles.apply(this, "iconbutton.selected")
        block()
    }
    return button
}

/**
 * A small rounded button with a short label that can be selected: one of a few choices shown
 * side by side (a converter's categories, a set of filters, the tables of a database). A
 * [selected] chip is filled with the accent colour. [icon], SVG path data on a 24-unit grid,
 * goes before the label as an outline. Add the click handler in the block:
 *
 * ```
 * for (unit in Units.entries) {
 *     chip(unit.label, selected = unit == chosen) { onClick { chosen = unit } }
 * }
 * ```
 *
 * The chip only shows whether it is selected; which chips may be selected together is the
 * caller's. A screen reader hears it as a button that is selected or not. Style rules: `chip`,
 * then `chip.selected` while it is selected.
 */
fun chip(
    label: String,
    selected: Boolean = false,
    enabled: Boolean = true,
    icon: String? = null,
    block: Div.() -> Unit = {},
): Div = buildChip(label, selected, enabled, icon, block)

/** Adds a [chip] to this element. */
fun ParentElement.chip(
    label: String,
    selected: Boolean = false,
    enabled: Boolean = true,
    icon: String? = null,
    block: Div.() -> Unit = {},
): Div = add(buildChip(label, selected, enabled, icon, block))

private fun buildChip(
    label: String,
    on: Boolean,
    enabled: Boolean,
    svgPath: String?,
    block: Div.() -> Unit,
): Div {
    val current = theme
    val palette = current.palette
    val metrics = current.metrics
    val chip = Div()
    chip.apply {
        row(); center(); gap(6.px); flexNone()
        h(metrics.controlHeight); px(12.px)
        pillCorners(metrics)
        textSize((metrics.fontSize.value - 1f).px); medium()
        cursorPointer()
        focusable()
        enabled(enabled)
        role(Role.Button)
        selected(on)
        if (on) {
            val hovered = palette.accent.emphasize(0.10f)
            bg(palette.accent); border(metrics.borderWidth, palette.accent)
            textColor(palette.onAccent)
            hover { bg(hovered); borderColor(hovered) }
            active { bg(palette.accent.emphasize(0.20f)) }
        } else {
            bg(palette.surface); border(metrics.borderWidth, palette.border)
            textColor(palette.text)
            hover { bg(palette.surfaceHover); borderColor(palette.borderStrong) }
            active { bg(palette.surfacePressed) }
        }
        focusVisible { focusRing(palette) }
        whenDisabled { opacity(0.5f) }
        if (svgPath != null) icon(svgPath) { size(16.px); stroke(1.8f); flexNone() }
        text(label) { ellipsis() }
        current.styles.apply(this, "chip")
        if (on) current.styles.apply(this, "chip.selected")
        block()
    }
    return chip
}

// ---------------------------------------------------------------------------------------------
// Checkbox and radio button
// ---------------------------------------------------------------------------------------------

private fun toggleRow(
    selector: String,
    marked: Boolean,
    markedSelector: String,
    round: Boolean,
    label: String?,
    enabled: Boolean,
    style: Div.() -> Unit,
    onToggle: () -> Unit,
): Div {
    val current = theme
    val palette = current.palette
    val rowElement = Div()
    rowElement.apply {
        row(); itemsCenter(); gap(8.px)
        cursorPointer()
        enabled(enabled)
        onClick { onToggle() }
        // The row is what a screen reader announces, with its label; the box is part of it.
        role(if (round) Role.RadioButton else Role.Checkbox)
        checked(marked)
        whenDisabled { opacity(0.5f) }
        current.styles.apply(this, selector)
        div {
            row(); center(); flexNone()
            size(16.px)
            if (round) roundedFull() else rounded(4.px)
            bg(if (marked && !round) palette.accent else palette.surface)
            border(current.metrics.borderWidth, if (marked) palette.accent else palette.borderStrong)
            focusable()
            enabled(enabled)
            // Not a repeat of the row's handler: the box is what takes the focus, and Enter and
            // Space click the focused element only. A click with the pointer ends here, since a
            // handler consumes its event, so the row's does not run a second time.
            onClick { onToggle() }
            hover { borderColor(palette.accent) }
            focusVisible { focusRing(palette) }
            current.styles.apply(this, "$selector.indicator")
            if (marked) {
                current.styles.apply(this, "$selector.indicator.$markedSelector")
                if (round) {
                    div { size(8.px); roundedFull(); bg(palette.accent) }
                } else {
                    icon(Icons.Check) { size(12.px); stroke(3f); color(palette.onAccent) }
                }
            }
        }
        if (label != null) text(label)
        style()
    }
    return rowElement
}

/**
 * A check box. It is controlled: show your state in [checked] and update it in [onChange].
 *
 * ```
 * checkbox(done, "Done") { done = it }
 * ```
 */
fun checkbox(
    checked: Boolean,
    label: String? = null,
    enabled: Boolean = true,
    style: Div.() -> Unit = {},
    onChange: (Boolean) -> Unit,
): Div = toggleRow("checkbox", checked, "checked", false, label, enabled, style) { onChange(!checked) }

/** Adds a [checkbox] to this element. */
fun ParentElement.checkbox(
    checked: Boolean,
    label: String? = null,
    enabled: Boolean = true,
    style: Div.() -> Unit = {},
    onChange: (Boolean) -> Unit,
): Div = add(dev.kpui.checkbox(checked, label, enabled, style, onChange))

/** One option of an exclusive choice; [onSelect] runs when it is picked. */
fun radio(
    selected: Boolean,
    label: String? = null,
    enabled: Boolean = true,
    style: Div.() -> Unit = {},
    onSelect: () -> Unit,
): Div = toggleRow("radio", selected, "selected", true, label, enabled, style) { if (!selected) onSelect() }

/** Adds a [radio] button to this element. */
fun ParentElement.radio(
    selected: Boolean,
    label: String? = null,
    enabled: Boolean = true,
    style: Div.() -> Unit = {},
    onSelect: () -> Unit,
): Div = add(dev.kpui.radio(selected, label, enabled, style, onSelect))

// ---------------------------------------------------------------------------------------------
// Switch
// ---------------------------------------------------------------------------------------------

/** How far a switch's thumb keeps from the end of its track. */
private const val SWITCH_INSET = 2f

/**
 * An on/off switch whose thumb slides when [checked] changes. The style rules `switch` and
 * `switch.thumb` may give the track and the thumb other sizes: the thumb goes from end to end.
 */
fun switch(
    checked: Boolean,
    enabled: Boolean = true,
    style: Div.() -> Unit = {},
    onChange: (Boolean) -> Unit,
): Div {
    val current = theme
    val palette = current.palette
    val target = if (checked) 1f else 0f
    val track = Div()
    track.apply {
        w(36.px); h(20.px); flexNone()
        roundedFull()
        cursorPointer()
        focusable()
        enabled(enabled)
        animate(target, 140) { progress -> bg(palette.track.mix(palette.accent, progress)) }
        focusVisible { focusRing(palette) }
        whenDisabled { opacity(0.5f) }
        onClick { onChange(!checked) }
        role(Role.Switch)
        checked(checked)
        current.styles.apply(this, "switch")
        if (checked) current.styles.apply(this, "switch.on")
        div {
            size(16.px)
            roundedFull()
            bg(Color.White)
            shadowSm()
            current.styles.apply(this, "switch.thumb")
            if (checked) current.styles.apply(this, "switch.thumb.on")
            // The rules may have made the thumb larger, and the track too (a rule or [style]). The
            // thumb stands in the middle of its height and as far from either end when it gets there.
            val across = (this.style.width as? Px)?.value ?: 16f
            val high = (this.style.height as? Px)?.value ?: 16f
            absolute(); top(Fraction(0.5f)); mt(Px(-high / 2f))
            animate(target, 140) { progress ->
                left(Fraction(progress)); ml(Px(SWITCH_INSET - progress * (across + 2f * SWITCH_INSET)))
            }
        }
        style()
    }
    return track
}

/** Adds a [switch] to this element. */
fun ParentElement.switch(
    checked: Boolean,
    enabled: Boolean = true,
    style: Div.() -> Unit = {},
    onChange: (Boolean) -> Unit,
): Div = add(dev.kpui.switch(checked, enabled, style, onChange))

// ---------------------------------------------------------------------------------------------
// Slider
// ---------------------------------------------------------------------------------------------

/**
 * A horizontal slider over [range]. Drag it, click the track, or use the arrow keys while it is
 * focused. With a [step] the value snaps to multiples of it.
 *
 * A finger sets the value by a tap or by moving to the side. One that starts up or down on the
 * slider scrolls the page around it, if that can scroll, and leaves the value as it is.
 *
 * The thumb is a disc [thumbSize] across. Without one ([showThumb] is `false`) the slider is
 * its bar alone, as the position of a song or a video often is; it works the same.
 *
 * The bar's colours are the theme's, which the rules `slider.track` and `slider.fill` change for
 * every slider; [track] and [fill] are those of this one alone, on a coloured card for instance,
 * where the accent colour would not show.
 *
 * [onChange] hears every value on the way. [onChangeEnd] is called once the one meant is there:
 * when the pointer lets go, and after each step of a key or a screen reader. Work that is too
 * slow for every value, such as finding the exact frame of a video, belongs there.
 */
fun slider(
    value: Float,
    range: ClosedFloatingPointRange<Float> = 0f..1f,
    step: Float = 0f,
    enabled: Boolean = true,
    thumbSize: Px = 16.px,
    showThumb: Boolean = true,
    track: Color? = null,
    fill: Color? = null,
    style: Div.() -> Unit = {},
    onChangeEnd: () -> Unit = {},
    onChange: (Float) -> Unit,
): Div {
    val current = theme
    val palette = current.palette
    val span = range.endInclusive - range.start
    // A value that is no number (0f / 0f, a share of nothing) shows as the start of the range:
    // NaN passes through coerceIn, and rounding it for a screen reader throws.
    @Suppress("NAME_SHADOWING")
    val value = if (value.isNaN()) range.start else value
    val fraction = if (span > 0f) ((value - range.start) / span).coerceIn(0f, 1f) else 0f
    // The thumb stays on the bar, so its middle covers all but half of it at either end. Without
    // a thumb the value follows the pointer over the whole width.
    val thumb = if (showThumb) thumbSize.value.coerceAtLeast(0f) else 0f
    val height = maxOf(20f, thumb + 4f)

    fun snap(raw: Float): Float {
        var result = raw
        if (step > 0f) result = range.start + round((raw - range.start) / step) * step
        return result.coerceIn(range.start, range.endInclusive)
    }

    fun pick(event: InputEvent, x: Float) {
        val usable = event.bounds.width - thumb
        val position = if (usable > 0f) (x - thumb / 2f) / usable else 0f
        val picked = snap(range.start + position.coerceIn(0f, 1f) * span)
        if (picked != value) onChange(picked)
    }

    val slider = Div()
    slider.apply {
        row(); itemsCenter()
        h(height.px); minW(80.px)
        roundedFull()
        cursorPointer()
        focusable()
        enabled(enabled)
        // The mouse picks where it is pressed. A finger that comes down may be about to scroll the
        // page, so it picks once it has moved to the side or lifts without having moved. The other
        // buttons are not the slider's: the right one opens a menu of what is around it.
        onMouseDown {
            if (it.pointer == PointerKind.Touch || it.button != MouseButton.Left) it.propagate() else pick(it, it.localPosition.x)
        }
        onMouseMove { if (it.isDragging && it.pointer != PointerKind.Touch) pick(it, it.localPosition.x) else it.propagate() }
        onMouseUp {
            // A finger that moved is the drag below, or went up or down on a page that has nothing
            // to scroll that way: it meant the page then.
            if (it.pointer != PointerKind.Touch) {
                if (it.button == MouseButton.Left) onChangeEnd()
            } else if (!it.isDragging) {
                pick(it, it.localPosition.x)
                onChangeEnd()
            }
            it.propagate()
        }
        onDrag(DragAxis.Horizontal) {
            when {
                it.pointer != PointerKind.Touch -> it.propagate()
                it.phase == GesturePhase.Start -> {}
                else -> {
                    // One that the system or a second finger broke off ends where it was.
                    if (!it.cancelled) pick(it, it.localPosition.x)
                    if (it.phase == GesturePhase.End) onChangeEnd()
                }
            }
        }
        val delta = if (step > 0f) step else span / 20f
        role(Role.Slider)
        valueText(sliderValueText(value, range, step))
        rangeValue(value, range)
        fun stepTo(next: Float) {
            onChange(next)
            onChangeEnd()
        }
        onAccessibilityAction(AccessibilityAction.Increment) { stepTo(snap(value + delta)) }
        onAccessibilityAction(AccessibilityAction.Decrement) { stepTo(snap(value - delta)) }
        onKeyDown { event ->
            when (event.key) {
                Keys.Left, Keys.Down -> stepTo(snap(value - delta))
                Keys.Right, Keys.Up -> stepTo(snap(value + delta))
                Keys.Home -> stepTo(range.start)
                Keys.End -> stepTo(range.endInclusive)
                else -> event.propagate()
            }
        }
        focusVisible { focusRing(palette) }
        whenDisabled { opacity(0.5f) }
        current.styles.apply(this, "slider")
        div {
            grow(); h(4.px)
            roundedFull()
            overflowHidden()
            bg(palette.track)
            current.styles.apply(this, "slider.track")
            if (track != null) bg(track)
            div {
                hFull(); w(Fraction(fraction))
                bg(palette.accent)
                current.styles.apply(this, "slider.fill")
                if (fill != null) bg(fill)
            }
        }
        if (showThumb) div {
            // `left` positions the thumb's edge along the full width; the negative margin
            // shifts it back so it stays inside the track at both ends. It does the same from the
            // middle of the height, which a style may have made larger for a finger.
            absolute(); top(Fraction(0.5f)); mt(Px(-thumb / 2f)); left(Fraction(fraction)); ml(Px(-fraction * thumb))
            size(thumb.px)
            roundedFull()
            bg(Color.White)
            // The ring sets the white disc off from a light page. On a dark one the disc stands
            // out by itself, and a lighter ring around it only makes it look bigger.
            if (!current.isDark) border(current.metrics.borderWidth, palette.borderStrong)
            shadowSm()
            current.styles.apply(this, "slider.thumb")
        }
        style()
    }
    return slider
}

/**
 * What a screen reader reads as a slider's value: a percentage over 0 to 1, a whole number
 * with a whole step, or the value with up to two decimals.
 */
internal fun sliderValueText(value: Float, range: ClosedFloatingPointRange<Float>, step: Float): String = when {
    range.start == 0f && range.endInclusive == 1f -> "${(value * 100f).roundToInt()} %"
    step >= 1f && step == round(step) -> value.roundToInt().toString()
    else -> ((value * 100f).roundToInt() / 100f).toString().removeSuffix(".0")
}

/** Adds a [slider] to this element. */
fun ParentElement.slider(
    value: Float,
    range: ClosedFloatingPointRange<Float> = 0f..1f,
    step: Float = 0f,
    enabled: Boolean = true,
    thumbSize: Px = 16.px,
    showThumb: Boolean = true,
    track: Color? = null,
    fill: Color? = null,
    style: Div.() -> Unit = {},
    onChangeEnd: () -> Unit = {},
    onChange: (Float) -> Unit,
): Div = add(dev.kpui.slider(value, range, step, enabled, thumbSize, showThumb, track, fill, style, onChangeEnd, onChange))

// ---------------------------------------------------------------------------------------------
// Text field
// ---------------------------------------------------------------------------------------------

/**
 * A single-line text field. Controlled like the other inputs:
 *
 * ```
 * textField(name, placeholder = "Name") { name = it }
 * ```
 */
fun textField(
    value: String,
    placeholder: String = "",
    enabled: Boolean = true,
    style: TextInput.() -> Unit = {},
    onChange: (String) -> Unit,
): TextInput {
    val current = theme
    val field = TextInput(value, onChange)
    field.apply {
        h(current.metrics.controlHeight); px(10.px); minW(160.px)
        fieldLook(current, placeholder, enabled)
        current.styles.apply(this, "textfield")
        style()
    }
    return field
}

/**
 * A text field of several lines, for notes, messages and the like: Enter breaks the line. It is
 * [minLines] tall and grows with its text; give it a height or a maximum height in [style] and it
 * scrolls. Its style rules are those of [textField] (`textfield`, `textfield.handle`, ...), then
 * `textarea`.
 *
 * ```
 * textArea(notes, placeholder = "Notes", minLines = 3, style = { maxH(200.px) }) { notes = it }
 * ```
 */
fun textArea(
    value: String,
    placeholder: String = "",
    minLines: Int = 3,
    enabled: Boolean = true,
    style: TextInput.() -> Unit = {},
    onChange: (String) -> Unit,
): TextInput {
    val current = theme
    // The padding above and below the text that puts a field's line in the middle of its height.
    val line = current.metrics.controlHeight.value
    val area = dev.kpui.textArea(value, onChange)
    area.apply {
        px(10.px); py(((line - 20f) / 2f).coerceAtLeast(4f).px); minW(160.px)
        minLines(minLines)
        fieldLook(current, placeholder, enabled)
        current.styles.apply(this, "textfield")
        current.styles.apply(this, "textarea")
        style()
    }
    return area
}

/**
 * Takes a text field's own look away, for one that sits in a frame of the app's: no fill, no border
 * and no ring when it has focus. Size, padding and the colours of the text stay. Call it in the
 * field's `style`, and show the focus on the frame ([Div.focusWithin]) where it should be seen:
 *
 * ```
 * div {
 *     row(); itemsCenter(); rounded(24.px); bg(theme.palette.surface); border(1.px, theme.palette.border)
 *     focusWithin { borderColor(theme.palette.accent) }
 *     textField(draft, placeholder = "Message", style = { bare(); flex1() }) { draft = it }
 *     iconButton(Icons.Plus, "Attach a file") { onClick { attach() } }
 * }
 * ```
 */
fun TextInput.bare(): TextInput {
    bg(Color.Transparent)
    border(0.px, Color.Transparent)
    minW(0.px)
    hover { borderColor(Color.Transparent) }
    focus { borderColor(Color.Transparent); shadowNone() }
    return this
}

/** What a text field and a text area share: the box, its states and what a finger's selection shows. */
private fun TextInput.fieldLook(current: Theme, placeholder: String, enabled: Boolean) {
    val palette = current.palette
    val metrics = current.metrics
    corners(metrics.radius)
    bg(palette.surface)
    border(metrics.borderWidth, palette.border)
    textColor(palette.text)
    placeholder(placeholder)
    placeholderColor(palette.textMuted)
    selectionColor(palette.selection)
    enabled(enabled)
    hover { borderColor(palette.borderStrong) }
    focus { borderColor(palette.accent); focusRing(palette) }
    whenDisabled { opacity(0.5f) }
    touchSelectionLook(current, "textfield")
}

/**
 * What a finger's selection shows (roadmap I5), with the style rules `[selector].handle`,
 * `[selector].magnifier`, `textfield.toolbar` and `textfield.toolbar.item`. These are built when
 * a finger first selects, after the caller's block, so they use what the block saw of the theme.
 */
private fun TextInput.touchSelectionLook(current: Theme, selector: String) {
    val palette = current.palette
    val metrics = current.metrics
    selectionHandle {
        bg(palette.accent)
        current.styles.apply(this, "$selector.handle")
    }
    magnifier {
        bg(palette.surface)
        border(metrics.borderWidth, palette.border)
        textColor(palette.text)
        shadow(Color.Black.withAlpha(if (current.isDark) 0.45f else 0.16f), offsetY = 4.px, blur = 12.px)
        current.styles.apply(this, "$selector.magnifier")
    }
    selectionToolbar { actions -> textToolbar(current, actions) }
}

/**
 * Text that can be selected and copied but not edited: an address, an order number, a message.
 * It wraps like a text and takes the colour around it; a mouse selects by dragging or a double
 * click, and on a phone a long press selects a word, with the theme's handles, magnifier and a
 * toolbar to copy or select all. Style rules: `selectabletext`, `selectabletext.handle`,
 * `selectabletext.magnifier`, and the toolbar's of [textField].
 *
 * ```
 * selectableText("Order 4711 ships today") { semibold() }
 * ```
 */
fun selectableText(text: String, style: TextInput.() -> Unit = {}): TextInput = themedSelectableText(text, style)

private fun themedSelectableText(text: String, style: TextInput.() -> Unit): TextInput {
    val current = theme
    val shown = readOnlyText(text)
    shown.apply {
        selectionColor(current.palette.selection)
        touchSelectionLook(current, "selectabletext")
        current.styles.apply(this, "selectabletext")
        style()
    }
    return shown
}

/** Adds [selectableText]. */
fun ParentElement.selectableText(text: String, style: TextInput.() -> Unit = {}): TextInput =
    add(themedSelectableText(text, style))

/**
 * The toolbar a text field shows over a finger's selection, for an editor of its own that
 * selects by touch as well (the code view of kpui's editor): the raised look of a menu, each
 * of [actions] an entry in a row that keeps the focus where it is. Put it in a popover above
 * the selection. Style rules: `textfield.toolbar`, `textfield.toolbar.item`.
 *
 * ```
 * popover(open, onClose = { open = false }, placement = Placement.AboveCenter, takesFocus = false) {
 *     textToolbar(listOf(TextAction("copy", "Copy") { copy() }))
 * }
 * ```
 */
fun textToolbar(actions: List<TextAction>, block: Div.() -> Unit = {}): Div {
    val current = theme
    val bar = Div()
    bar.apply {
        id("toolbar")
        keepFocus()
        textToolbar(current, actions)
        block()
    }
    return bar
}

/** Adds a [textToolbar]. */
fun ParentElement.textToolbar(actions: List<TextAction>, block: Div.() -> Unit = {}): Div =
    add(dev.kpui.textToolbar(actions, block))

/** The toolbar over a finger's selection: the raised look of a menu, its entries in a row. */
private fun Div.textToolbar(current: Theme, actions: List<TextAction>) {
    val palette = current.palette
    val metrics = current.metrics
    row(); p(4.px)
    bg(palette.surface)
    border(metrics.borderWidth, palette.border)
    corners((metrics.radius.value + 2f).px)
    textColor(palette.text)
    shadow(Color.Black.withAlpha(if (current.isDark) 0.45f else 0.16f), offsetY = 8.px, blur = 24.px)
    current.styles.apply(this, "textfield.toolbar")
    for (action in actions) {
        val item = Div()
        item.apply {
            id(action.name)
            // The field keeps focus, and with it the keyboard.
            keepFocus()
            row(); itemsCenter()
            h((metrics.controlHeight.value + 8f).px); px(12.px)
            corners((metrics.radius.value - 2f).coerceAtLeast(0f).px)
            cursorPointer()
            hover { bg(palette.surfaceHover) }
            active { bg(palette.surfacePressed) }
            text(action.label)
            current.styles.apply(this, "textfield.toolbar.item")
            onClick { action.run() }
        }
        add(item)
    }
}

/** Adds a [textField] to this element. */
fun ParentElement.textField(
    value: String,
    placeholder: String = "",
    enabled: Boolean = true,
    style: TextInput.() -> Unit = {},
    onChange: (String) -> Unit,
): TextInput = add(dev.kpui.textField(value, placeholder, enabled, style, onChange))

/** Adds a [textArea] to this element. */
fun ParentElement.textArea(
    value: String,
    placeholder: String = "",
    minLines: Int = 3,
    enabled: Boolean = true,
    style: TextInput.() -> Unit = {},
    onChange: (String) -> Unit,
): TextInput = add(dev.kpui.textArea(value, placeholder, minLines, enabled, style, onChange))

// ---------------------------------------------------------------------------------------------
// Progress bar
// ---------------------------------------------------------------------------------------------

/** A bar filled to [progress] (0..1); changes animate. */
fun progressBar(progress: Float, style: Div.() -> Unit = {}): Div {
    val current = theme
    val palette = current.palette
    // Progress that is no number, as `done / total` is while the total is still 0, is none yet:
    // NaN passes through coerceIn, and rounding it for a screen reader throws.
    val shownProgress = if (progress.isNaN()) 0f else progress.coerceIn(0f, 1f)
    val bar = Div()
    bar.apply {
        h(6.px); flexNone()
        roundedFull()
        overflowHidden()
        bg(palette.track)
        role(Role.ProgressBar)
        valueText("${(shownProgress * 100f).roundToInt()} %")
        rangeValue(shownProgress, 0f..1f)
        current.styles.apply(this, "progress")
        div {
            hFull()
            bg(palette.accent)
            animate(shownProgress, 200) { shown -> w(Fraction(shown)) }
            current.styles.apply(this, "progress.fill")
        }
        style()
    }
    return bar
}

/** Adds a [progressBar] to this element. */
fun ParentElement.progressBar(progress: Float, style: Div.() -> Unit = {}): Div =
    add(dev.kpui.progressBar(progress, style))
