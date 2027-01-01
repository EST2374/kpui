package dev.kpui

import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/** The part of the time that a [timePicker]'s dial sets. */
enum class TimePart {
    Hours,
    Minutes,
}

/**
 * A time of day chosen on a dial, as a phone's alarm clock has it: the time in large type
 * ("07:30") over a round dial. The dial shows the hours on two rings (1 to 12 outside, 13 to 00
 * inside) or the minutes, with a hand to what is chosen. A tap or a drag on it chooses; letting
 * go of an hour turns it to the minutes. A tap on the hours or the minutes in the time above
 * turns the dial back to them.
 *
 * Controlled like every input: [hour] (0 to 23) and [minute] (0 to 59) are the time shown and
 * [onChange] asks for another one; [part] is what the dial shows and [onPartChange] asks to turn
 * it. Keep both in state, and set [part] back to [TimePart.Hours] when the picker opens for
 * another time:
 *
 * ```
 * var hour by state(7)
 * var minute by state(30)
 * var part by state(TimePart.Hours)
 * ...
 * timePicker(hour, minute, part, onPartChange = { part = it }) { h, m -> hour = h; minute = m }
 * ```
 *
 * With the keyboard, the hours and the minutes above the dial take the focus: Up and Down
 * change them by one. A screen reader hears two values that it can raise and lower. The dial
 * is [dialSize] wide; the clock counts 24 hours (there is no AM and PM).
 *
 * Style rules: `timepicker`, `timepicker.part` for the hours and the minutes in the time, then
 * `timepicker.part.selected` on the one the dial shows, and `timepicker.dial`.
 */
fun timePicker(
    hour: Int,
    minute: Int,
    part: TimePart,
    onPartChange: (TimePart) -> Unit,
    enabled: Boolean = true,
    dialSize: Px = 280.px,
    style: Div.() -> Unit = {},
    onChange: (hour: Int, minute: Int) -> Unit,
): Div = buildTimePicker(hour, minute, part, onPartChange, enabled, dialSize, style, onChange)

/** Adds a [timePicker] to this element. */
fun ParentElement.timePicker(
    hour: Int,
    minute: Int,
    part: TimePart,
    onPartChange: (TimePart) -> Unit,
    enabled: Boolean = true,
    dialSize: Px = 280.px,
    style: Div.() -> Unit = {},
    onChange: (hour: Int, minute: Int) -> Unit,
): Div = add(buildTimePicker(hour, minute, part, onPartChange, enabled, dialSize, style, onChange))

/** The circle around a number of the dial, and around the end of its hand. */
private const val NUMBER = 40f

private fun twoDigits(value: Int): String = if (value < 10) "0$value" else value.toString()

private fun buildTimePicker(
    hourGiven: Int,
    minuteGiven: Int,
    part: TimePart,
    onPartChange: (TimePart) -> Unit,
    enabled: Boolean,
    dialSize: Px,
    style: Div.() -> Unit,
    onChange: (hour: Int, minute: Int) -> Unit,
): Div {
    val current = theme
    val palette = current.palette
    val hour = hourGiven.mod(24)
    val minute = minuteGiven.mod(60)
    val minutes = part == TimePart.Minutes

    // One of the two numbers of the time: it turns the dial to itself, and the keyboard and a
    // screen reader change it by one.
    fun timePart(key: String, spoken: String, value: Int, count: Int, chosen: Boolean, own: TimePart, set: (Int) -> Unit): Div {
        val box = Div()
        box.apply {
            id(key); px(12.px)
            corners((current.metrics.radius.value * 2f).px)
            textSize(56.px); fontWeight(FontWeight.Light)
            textColor(if (chosen) palette.accent else palette.text)
            if (chosen) bg(palette.accent.withAlpha(0.14f))
            cursorPointer()
            focusable()
            enabled(enabled)
            role(Role.Slider); label(spoken); selected(chosen)
            valueText(twoDigits(value))
            rangeValue(value.toFloat(), 0f..(count - 1).toFloat())
            val step = { by: Int ->
                if (!chosen) onPartChange(own)
                set((value + by).mod(count))
            }
            onAccessibilityAction(AccessibilityAction.Increment) { step(1) }
            onAccessibilityAction(AccessibilityAction.Decrement) { step(-1) }
            onKeyDown { event ->
                when (event.key) {
                    Keys.Up, Keys.Right -> step(1)
                    Keys.Down, Keys.Left -> step(-1)
                    else -> event.propagate()
                }
            }
            onClick { onPartChange(own) }
            focusVisible { shadow(palette.focusRing, blur = 0.px, spread = 2.px) }
            text(twoDigits(value))
            current.styles.apply(this, "timepicker.part")
            if (chosen) current.styles.apply(this, "timepicker.part.selected")
        }
        return box
    }

    val time = Div()
    time.apply {
        row(); center(); gap(4.px)
        add(timePart("hour", "Hours", hour, 24, !minutes, TimePart.Hours) { onChange(it, minute) })
        text(":") { size(56.px); weight(FontWeight.Thin) }
        add(timePart("minute", "Minutes", minute, 60, minutes, TimePart.Minutes) { onChange(hour, it) })
    }

    val side = dialSize.value
    val middle = side / 2f
    val outer = middle - 28f
    val inner = outer - 38f

    // A number on a ring: [step] twelfths of the way round, at [radius] from the middle.
    fun number(step: Int, radius: Float, shown: String, chosen: Boolean, small: Boolean): Div {
        val angle = step / 12.0 * 2 * PI
        val x = middle + radius * sin(angle).toFloat()
        val y = middle - radius * cos(angle).toFloat()
        val box = Div()
        box.apply {
            absolute(); left((x - NUMBER / 2f).px); top((y - NUMBER / 2f).px); size(NUMBER.px); row(); center()
            textSize(if (small) 13.px else 16.px)
            textColor(if (chosen) palette.onAccent else if (small) palette.textMuted else palette.text)
            text(shown)
        }
        return box
    }

    val dial = Div()
    dial.apply {
        id("dial"); relative(); size(dialSize); selfCenter(); flexNone()
        roundedFull(); bg(palette.surface)
        enabled(enabled)
        val choose = { at: Point, done: Boolean ->
            val x = at.x - middle
            val y = at.y - middle
            val angle = (atan2(x, -y) + 2 * PI) % (2 * PI)
            if (minutes) {
                val picked = (angle / (2 * PI) * 60).roundToInt() % 60
                if (picked != minute) onChange(hour, picked)
            } else {
                val step = (angle / (2 * PI) * 12).roundToInt() % 12
                val onInner = sqrt(x * x + y * y) < (outer + inner) / 2f
                val picked = if (onInner) (if (step == 0) 0 else step + 12) else (if (step == 0) 12 else step)
                if (picked != hour) onChange(picked, minute)
                if (done) onPartChange(TimePart.Minutes)
            }
        }
        onMouseDown { if (it.button == MouseButton.Left) choose(it.localPosition, false) else it.propagate() }
        onMouseMove { if (it.isDragging) choose(it.localPosition, false) else it.propagate() }
        // The hand goes every way, so the dial keeps a finger that a page around it would take to
        // scroll. The end of the drag is the `onMouseUp` below.
        onDrag { if (it.phase == GesturePhase.Move) choose(it.localPosition, false) }
        onMouseUp { if (it.button == MouseButton.Left) choose(it.localPosition, true) else it.propagate() }
        // The hand, from the middle to what is chosen.
        val handAngle = if (minutes) minute / 60.0 * 2 * PI else (hour % 12) / 12.0 * 2 * PI
        val handRadius = if (minutes || hour in 1..12) outer else inner
        val accent = palette.accent
        canvas({ absolute(); left(0.px); top(0.px); size(dialSize) }) {
            val endX = middle + handRadius * sin(handAngle).toFloat()
            val endY = middle - handRadius * cos(handAngle).toFloat()
            // The line ends at the circle around the chosen number.
            val reach = (handRadius - NUMBER / 2f) / handRadius
            line(Point(middle, middle), Point(middle + (endX - middle) * reach, middle + (endY - middle) * reach), accent, 2f)
            quad(Rect(middle - 4f, middle - 4f, 8f, 8f), accent, radius = 4f)
            quad(Rect(endX - NUMBER / 2f, endY - NUMBER / 2f, NUMBER, NUMBER), accent, radius = NUMBER / 2f)
        }
        if (minutes) {
            for (i in 0 until 12) add(number(i, outer, twoDigits(i * 5), minute == i * 5, small = false))
        } else {
            for (i in 0 until 12) {
                val shown = if (i == 0) 12 else i
                add(number(i, outer, shown.toString(), hour == shown, small = false))
            }
            for (i in 0 until 12) {
                val shown = if (i == 0) 0 else i + 12
                add(number(i, inner, if (i == 0) "00" else shown.toString(), hour == shown, small = true))
            }
        }
        current.styles.apply(this, "timepicker.dial")
    }

    val picker = Div()
    picker.apply {
        col(); gap(20.px)
        if (!enabled) opacity(0.5f)
        add(time)
        add(dial)
        current.styles.apply(this, "timepicker")
        style()
    }
    return picker
}
