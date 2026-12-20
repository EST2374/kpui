package dev.kpui.examples.apps.weather

import dev.kpui.*
import dev.kpui.examples.apps.counted
import dev.kpui.examples.apps.phone.drop

/** A triangle with an exclamation mark: a warning. */
internal const val WARNING_ICON = "M12 3.5 2.5 20h19zM12 9.5v5M12 17.2v.6"

/**
 * The colour of a warning of [level]: yellow is the sun's amber, red the theme's danger and
 * orange between the two, so the three read in order on the sky's dark tone.
 */
internal fun warningColor(level: WarningLevel, palette: Palette): Color = when (level) {
    WarningLevel.Yellow -> sunColor
    WarningLevel.Orange -> sunColor.mix(palette.danger, 0.5f)
    WarningLevel.Red -> palette.danger
}

/**
 * When [warning] holds, on the place's clock of [forecast], as seen at [now]: "Until 06:00
 * tomorrow" once it is in force, "From 22:00 today until 06:00 tomorrow" before.
 */
fun warningTime(warning: WeatherWarning, forecast: Forecast, now: Long): String {
    fun day(millis: Long): Long = Math.floorDiv(millis / 1000 + forecast.offset, 86_400L)
    fun word(millis: Long): String = when (day(millis) - day(now)) {
        0L -> "today"
        1L -> "tomorrow"
        else -> WEEKDAYS[Math.floorMod(day(millis) + 3, 7L).toInt()]
    }
    val until = "${forecast.clock(warning.end)} ${word(warning.end)}"
    return if (warning.start <= now) "Until $until" else "From ${forecast.clock(warning.start)} ${word(warning.start)} until $until"
}

private val WEEKDAYS = listOf("Monday", "Tuesday", "Wednesday", "Thursday", "Friday", "Saturday", "Sunday")

/**
 * The warnings for a place, as a card under the weather now: each with its level's colour,
 * what it is about, when it holds and the service's text; a tap shows what to expect and what
 * to do. [open] holds the warnings shown in full, by [warningKey]; [toggle] opens or closes one.
 * Nothing is added without warnings.
 */
internal fun Div.warningsCard(
    warnings: List<WeatherWarning>,
    forecast: Forecast,
    now: Long,
    credit: String,
    open: Set<String>,
    toggle: (String) -> Unit,
) {
    if (warnings.isEmpty()) return
    val palette = theme.palette
    div {
        id("warnings"); col(); mx(12.px); mb(12.px); py(12.px); flexNone(); drop(palette.surface, 18f)
        text(counted(warnings.size, "warning")) { size(13.px); color(palette.textMuted); px(16.px); pb(4.px) }
        warnings.forEachIndexed { index, warning ->
            val color = warningColor(warning.level, palette)
            val key = warningKey(warning)
            val full = key in open
            div {
                id("warning-$index"); row(); gap(12.px); px(16.px); py(8.px); cursorPointer()
                role(Role.Button); label("${warning.level.label} warning: ${warning.kind.label}")
                active { bg(palette.surfacePressed) }
                onClick { toggle(key) }
                // The level's colour as a band beside the warning, as the services draw them.
                div { w(4.px); flexNone(); roundedFull(); bg(color); selfStretch() }
                div {
                    col(); flex1(); minW(0.px); gap(2.px)
                    div {
                        row(); itemsCenter(); gap(6.px)
                        icon(WARNING_ICON) { size(18.px); flexNone(); stroke(1.8f); color(color) }
                        text("${warning.kind.label} · ${warning.level.label}") { weight(FontWeight.Medium); color(color) }
                    }
                    text(warningTime(warning, forecast, now)) { size(13.px); color(palette.textMuted) }
                    if (warning.text.isNotEmpty()) text(warning.text) { size(14.px); pt(2.px); if (!full) maxLines(2) }
                    if (full) {
                        if (warning.impacts.isNotEmpty()) part("What to expect", warning.impacts)
                        if (warning.advice.isNotEmpty()) part("What to do", warning.advice)
                    }
                }
            }
        }
        if (credit.isNotEmpty()) text(credit) { size(11.px); color(palette.textMuted); px(16.px); pt(6.px) }
    }
}

/**
 * The most severe of [warnings] in a line under the weather now, in its level's colour:
 * "Orange wind warning", and how many more there are. Nothing without warnings.
 */
internal fun Div.warningLine(warnings: List<WeatherWarning>) {
    val first = warnings.firstOrNull() ?: return
    val color = warningColor(first.level, theme.palette)
    div {
        id("warning-line"); row(); itemsCenter(); gap(6.px); mt(10.px); px(10.px); py(5.px); selfStart()
        rounded(12.px); bg(Color.Black.withAlpha(0.28f))
        icon(WARNING_ICON) { size(16.px); flexNone(); stroke(2f); color(color) }
        val more = if (warnings.size > 1) " · ${warnings.size - 1} more" else ""
        text("${first.level.label} ${first.kind.label.lowercase()} warning$more") { size(14.px); weight(FontWeight.Medium); color(color) }
    }
}

/** What tells [warning] apart from the others of its place, also when the list changes. */
internal fun warningKey(warning: WeatherWarning): String = "${warning.kind}-${warning.start}"

private fun Div.part(title: String, body: String) {
    val palette = theme.palette
    text(title) { size(12.px); weight(FontWeight.Medium); color(palette.textMuted); pt(8.px) }
    text(body) { size(14.px) }
}
