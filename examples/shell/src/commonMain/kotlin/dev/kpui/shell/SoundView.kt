package dev.kpui.shell

import dev.kpui.*

/**
 * What the speakers play as a row of bars, the low sounds on the left. Nothing else is drawn in
 * this view: [ShellModel.heard] changes some thirty times a second, and each time only this is
 * rendered again. It asks for no frames itself; while nothing is heard the bars lie flat and cost nothing.
 */
internal class SoundView(private val model: ShellModel) : View() {
    override fun render(): Element = div {
        val heights = model.heard
        // Without a ground only the strongest colour is sure to be seen.
        val color = if (model.widgetGround == WidgetGround.None) theme.palette.text else theme.palette.accent
        flex1(); minW(0.px); hFull(); py(14.px)
        canvas({ sizeFull() }) {
            val count = heights?.size ?: Spectrum.BARS
            val step = width / count
            val bar = (step - GAP).coerceAtLeast(1f)
            for (index in 0 until count) {
                // One that is down still shows as a dot: a row of them says what this is while a quiet part plays.
                val high = (height * (heights?.get(index) ?: 0f)).coerceAtLeast(bar.coerceAtMost(LOWEST))
                quad(Rect(index * step + GAP / 2, height - high, bar, high), color, radius = bar / 2)
            }
        }
    }

    private companion object {
        const val GAP = 4f
        const val LOWEST = 4f
    }
}
