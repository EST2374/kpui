package dev.kpui.examples.apps.steps

import dev.kpui.*
import dev.kpui.examples.apps.drop

/** One day of the step counter's widget: the first letter of its name, and its steps. */
data class StepsWidgetDay(val letter: String, val steps: Int)

/**
 * What the step counter's home-screen widget says (APPS-ROADMAP.md, W13), in words and numbers:
 * two that are equal make the same picture, which then need not be drawn again.
 *
 * @property steps today's steps as they are written.
 * @property share how much of the goal is reached, 1 for all of it.
 * @property goal "of 8,000".
 * @property left "3,366 to your goal", or that it is reached.
 * @property distance how far the steps are.
 * @property days the last seven days, today last.
 * @property top the steps the highest bar stands for, never less than the goal.
 * @property goalSteps the goal, for the line across the bars.
 * @property hint what to say instead of numbers while nothing is counted, `null` while it is.
 */
data class StepsWidgetContent(
    val steps: String,
    val share: Float,
    val goal: String,
    val left: String,
    val distance: String,
    val days: List<StepsWidgetDay>,
    val top: Int,
    val goalSteps: Int,
    val hint: String? = null,
) {
    /** The whole of it for a screen reader, which hears nothing of a picture. */
    val spoken: String get() = hint ?: "$steps steps today, $left, $distance"

    companion object {
        /** What [model] has to say, which the phone [allowed] to count or not. */
        fun of(model: StepsModel, allowed: Boolean = true): StepsWidgetContent {
            val today = model.today
            val steps = model.log.total(today)
            val days = (today - 6..today).map {
                StepsWidgetDay(DateNames.English.weekdays[CalendarDate.ofEpochDay(it).dayOfWeek - 1].take(1), model.log.total(it))
            }
            return StepsWidgetContent(
                steps = model.number(steps),
                share = (steps / model.goal.toFloat()).coerceAtMost(1f),
                goal = "of ${model.number(model.goal)}",
                left = if (steps < model.goal) "${model.number(model.goal - steps)} to your goal" else "Goal reached",
                distance = model.distance(steps),
                days = days,
                top = maxOf(days.maxOf { it.steps }, model.goal),
                goalSteps = model.goal,
                hint = when {
                    !model.hasSensor -> "This phone has no step sensor"
                    !allowed || !model.counting -> "Open Steps to count your steps"
                    else -> null
                },
            )
        }
    }
}

/**
 * The picture of the step counter's home-screen widget, [width] × [height] in size, in the light
 * or the [dark] theme: the ring of the app with today's steps in it. A wide one has the last
 * seven days beside it, a low one a small ring with the number at its side.
 */
class StepsWidget(private val says: StepsWidgetContent, private val width: Float, private val height: Float, dark: Boolean) : View() {
    private val look = stepsThemes().let { if (dark) it.dark else it.light }

    override fun render(): Element = themed(look) {
        val palette = theme.palette
        sizeFull(); drop(palette.surface, 24f); overflowHidden(); textColor(palette.text)
        when {
            says.hint != null -> {
                row(); center(); gap(10.px); px(14.px)
                icon(StepsIcons.Steps) { size(26.px); stroke(1.8f); color(palette.accent); flexNone() }
                text(says.hint) { size(13.px); minW(0.px); shrink() }
            }
            height < LOW -> low()
            width >= WIDE -> {
                row(); itemsCenter(); gap(16.px); p(PADDING.px); pr(18.px)
                ring(minOf(height - 2 * PADDING, width * 0.42f))
                days()
            }
            else -> {
                row(); center()
                ring(minOf(width, height) - 2 * PADDING)
            }
        }
    }

    private fun Div.low() {
        row(); itemsCenter(); gap(10.px); px(12.px)
        // In two narrow cells the number needs the whole width.
        if (width >= SMALL) div {
            val side = minOf(height - 16f, 48f)
            relative(); size(side.px); flexNone(); row(); center()
            progressCircle(says.share, side.px, (side / 9f).px) { absolute(); left(0.px); top(0.px) }
            icon(StepsIcons.Steps) { size((side * 0.42f).px); stroke(1.8f); color(theme.palette.accent) }
        }
        div {
            col(); flex1(); minW(0.px); if (width < SMALL) itemsCenter()
            text(says.steps) { size(20.px); weight(FontWeight.Medium); lineHeight(1.15f); ellipsis() }
            text(says.goal) { size(12.px); lineHeight(1.2f); color(theme.palette.textMuted); ellipsis() }
        }
        if (width >= WIDE) div {
            col(); itemsEnd(); flexNone(); pr(6.px)
            text(says.distance) { size(14.px); weight(FontWeight.Medium); lineHeight(1.6f) }
            text(says.left) { size(12.px); lineHeight(1.2f); color(theme.palette.textMuted) }
        }
    }

    // The sizes follow the ring's, so that "30,000" has room in the smallest one.
    private fun Div.ring(side: Float) = div {
        relative(); size(side.px); flexNone(); col(); center()
        progressCircle(says.share, side.px, (side * 0.075f).px) { absolute(); left(0.px); top(0.px) }
        text(says.steps) { size((side * 0.2f).px); weight(FontWeight.Light); lineHeight(1.15f) }
        text(says.goal) { size((side * 0.095f).coerceAtLeast(10f).px); lineHeight(1.25f); color(theme.palette.textMuted) }
    }

    private fun Div.days() = div {
        val palette = theme.palette
        col(); flex1(); minW(0.px); hFull(); py(4.px)
        if (this@StepsWidget.height < TALL) div {
            // One line of words, or the bars would lie flat; the ring says what is left as well.
            row(); itemsBaseline(); gap(8.px)
            text(says.distance) { size(16.px); weight(FontWeight.Medium); lineHeight(1.2f); flexNone() }
            if (this@StepsWidget.width >= ROOMY) text(says.left) { size(12.px); color(palette.textMuted); minW(0.px); shrink(); ellipsis() }
        } else {
            text(says.distance) { size(18.px); weight(FontWeight.Medium); lineHeight(1.2f); ellipsis() }
            text(says.left) { size(12.px); lineHeight(1.3f); color(palette.textMuted); ellipsis() }
        }
        val accent = palette.accent
        val quiet = palette.surface.mix(accent, 0.42f)
        val empty = palette.track
        val line = palette.borderStrong
        canvas({ flex1(); minH(0.px); wFull(); mt(10.px) }) {
            val goal = height * (1f - says.goalSteps / says.top.toFloat())
            quad(Rect(0f, goal, width, 1f), line)
            val slot = width / says.days.size
            val thick = minOf(slot * 0.6f, 18f)
            for ((i, day) in says.days.withIndex()) {
                val tall = if (day.steps == 0) 3f else (height * day.steps / says.top).coerceAtLeast(5f)
                val color = if (day.steps == 0) empty else if (i == says.days.lastIndex) accent else quiet
                quad(Rect(slot * i + (slot - thick) / 2f, height - tall, thick, tall), color, radius = minOf(thick / 3f, tall / 2f))
            }
        }
        div {
            row(); mt(3.px); flexNone()
            for ((i, day) in says.days.withIndex()) text(day.letter) {
                flex1(); size(10.px); lineHeight(1.2f); textCenter()
                val today = i == says.days.lastIndex
                if (today) weight(FontWeight.SemiBold)
                color(if (today) palette.text else palette.textMuted)
            }
        }
    }

    private companion object {
        const val PADDING = 12f

        /** Below this height there is only room for a row. */
        const val LOW = 100f

        /** Below this width a row has no room for the ring. */
        const val SMALL = 140f

        /** From this width on the days have room beside the ring. */
        const val WIDE = 240f

        /** From this height on the words beside the ring have two lines. */
        const val TALL = 140f

        /** From this width on one line holds both. */
        const val ROOMY = 300f
    }
}
