package dev.kpui

/**
 * A time of day set on two wheels, the hours and the minutes, as a phone's alarm clock has them:
 * the other way beside the dial of [timePicker]. A finger turns a wheel, a flick lets it spin on,
 * and a tap on a number above or below takes it; both go round, so 59 is followed by 00. See
 * [wheel] for how they move.
 *
 * Controlled like every input: [hour] (0 to 23) and [minute] (0 to 59) are the time shown and
 * [onChange] asks for another one. A wheel says what it will come to rest on when it is let go:
 *
 * ```
 * var hour by state(7)
 * var minute by state(30)
 * ...
 * timeWheels(hour, minute) { h, m -> hour = h; minute = m }
 * ```
 *
 * With the keyboard, each wheel takes the focus: Up and Down change it by one, and digits set it,
 * so "0", "7" is seven. A screen reader hears two values that it can raise and lower. The clock
 * counts 24 hours (there is no AM and PM).
 *
 * Style rules: `timewheels`, `timewheels.band` behind the time that is chosen and
 * `timewheels.wheel` on each of the two.
 */
fun timeWheels(
    hour: Int,
    minute: Int,
    enabled: Boolean = true,
    style: Div.() -> Unit = {},
    onChange: (hour: Int, minute: Int) -> Unit,
): Div = buildTimeWheels(hour, minute, enabled, style, onChange)

/** Adds [timeWheels] to this element. */
fun ParentElement.timeWheels(
    hour: Int,
    minute: Int,
    enabled: Boolean = true,
    style: Div.() -> Unit = {},
    onChange: (hour: Int, minute: Int) -> Unit,
): Div = add(buildTimeWheels(hour, minute, enabled, style, onChange))

private const val ROW_HEIGHT = 72f
private const val DIGITS = 52f
private const val WHEEL_WIDTH = 104f

private fun buildTimeWheels(
    hourGiven: Int,
    minuteGiven: Int,
    enabled: Boolean,
    style: Div.() -> Unit,
    onChange: (hour: Int, minute: Int) -> Unit,
): Div {
    val current = theme
    val palette = current.palette
    val hour = hourGiven.mod(24)
    val minute = minuteGiven.mod(60)

    fun part(key: String, spoken: String, value: Int, count: Int, set: (Int) -> Unit): Wheel {
        fun shown(number: Int) = if (number < 10) "0$number" else number.toString()
        val turn = { by: Int -> set((value + by).mod(count)) }
        return wheel(
            count, value, onIndexChange = set, rowHeight = ROW_HEIGHT.px,
            block = {
                id(key); w(WHEEL_WIDTH.px); cursorPointer()
                rounded((current.metrics.radius.value * 2f).px)
                textSize(DIGITS.px); fontWeight(FontWeight.Light); textColor(palette.text)
                focusable(); enabled(enabled)
                role(Role.Slider); label(spoken)
                valueText(shown(value))
                rangeValue(value.toFloat(), 0f..(count - 1).toFloat())
                onAccessibilityAction(AccessibilityAction.Increment) { turn(1) }
                onAccessibilityAction(AccessibilityAction.Decrement) { turn(-1) }
                onKeyDown { event ->
                    val digit = event.key.singleOrNull()?.takeIf { it in '0'..'9' }?.digitToInt()
                    when {
                        event.modifiers.primary || event.modifiers.alt -> event.propagate()
                        // The digit goes behind the one before, as long as that makes a value.
                        digit != null -> (value % 10 * 10 + digit).let { set(if (it < count) it else digit) }
                        // The number above is the smaller one, but Up raises a value everywhere else.
                        event.key == Keys.Up || event.key == Keys.Right -> turn(1)
                        event.key == Keys.Down || event.key == Keys.Left -> turn(-1)
                        else -> event.propagate()
                    }
                }
                focusVisible { shadow(palette.focusRing, blur = 0.px, spread = 2.px) }
                current.styles.apply(this, "timewheels.wheel")
            },
        ) { index -> text(shown(index)) }
    }

    val root = Div()
    root.apply {
        relative(); row(); center(); gap(4.px); flexNone()
        if (!enabled) opacity(0.5f)
        div {
            absolute(); left(0.px); right(0.px); top(ROW_HEIGHT.px); h(ROW_HEIGHT.px)
            rounded((current.metrics.radius.value * 2f).px); bg(palette.surface)
            current.styles.apply(this, "timewheels.band")
        }
        add(part("hour", "Hours", hour, 24) { onChange(it, minute) })
        text(":") { size(DIGITS.px); weight(FontWeight.Thin) }
        add(part("minute", "Minutes", minute, 60) { onChange(hour, it) })
        current.styles.apply(this, "timewheels")
        style()
    }
    return root
}
