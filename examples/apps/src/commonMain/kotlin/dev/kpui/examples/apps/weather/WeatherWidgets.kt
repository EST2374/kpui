package dev.kpui.examples.apps.weather

import dev.kpui.*

/**
 * The weather's home-screen widgets (the maintainer's wish of 2026-12-18), each in the sky of
 * the place's hour as the app's page is.
 */
enum class WeatherWidgetKind(val label: String, val description: String) {
    /** Now and the next days beside it, as Samsung's "current weather and forecast". */
    Forecast("Weather and forecast", "Now, and the next four days"),

    /** Small: the temperature, the sky and the place. */
    Small("Weather", "The temperature and the sky now"),

    /** The time and the date beside the weather now. */
    Clock("Weather and clock", "The time, the date and the weather now"),
}

/**
 * One widget's picture: [kind] for [place] with its [forecast] at [at]. [drawClock] leaves the
 * time and the date out where the home screen draws them itself (Android's `TextClock`, which
 * moves on every minute without a new picture); [WeatherWidgetClock] says where they go.
 */
class WeatherWidget(
    private val place: Place?,
    private val forecast: Forecast?,
    private val kind: WeatherWidgetKind,
    private val at: Long,
    private val drawClock: Boolean = true,
) : View() {
    override fun render(): Element = div {
        sizeFull(); relative(); overflowHidden(); rounded(WIDGET_RADIUS.px); textColor(Color.White)
        val sky = forecast?.skyAt(at) ?: skyAt(12 * 60, 6 * 60, 18 * 60, WeatherKind.PartlyCloudy)
        bg(sky.base)
        val f = forecast
        canvas({ absolute(); left(0.px); top(0.px); right(0.px); bottom(0.px) }) {
            drawWidgetSky(sky, f, at)
        }
        if (place == null || f == null) {
            div {
                row(); sizeFull(); itemsCenter(); justifyCenter(); gap(10.px); px(14.px)
                weatherIcon(WeatherKind.PartlyCloudy, true, 28.px, Color.White, 1.6f)
                text(if (place == null) "Open Weather to pick a place" else "No weather yet") { size(13.px); minW(0.px); shrink() }
            }
            return@div
        }
        when (kind) {
            WeatherWidgetKind.Forecast -> forecastWidget(place, f)
            WeatherWidgetKind.Small -> smallWidget(place, f)
            WeatherWidgetKind.Clock -> clockWidget(place, f)
        }
    }

    private fun Div.placeLine(place: Place, size: Float) {
        div {
            row(); itemsCenter(); gap(3.px); minW(0.px)
            if (place.here) icon(WeatherIcons.Pin) { size((size + 1).px); stroke(2f); color(Soft); flexNone() }
            text(place.name) { size(size.px); color(Soft); ellipsis() }
        }
    }

    private fun Div.forecastWidget(place: Place, forecast: Forecast) {
        val today = forecast.today
        div {
            row(); sizeFull(); px(16.px); py(12.px); gap(12.px)
            div {
                col(); grow(1f); basis(0.px); minW(0.px); justifyBetween()
                div {
                    row(); itemsCenter(); gap(6.px)
                    weatherIcon(forecast.now.kind, forecast.now.day, 34.px, Color.White, 1.6f)
                    text(degrees(forecast.now.temperature)) { size(38.px); weight(FontWeight.Light) }
                }
                div {
                    col(); gap(2.px)
                    text(forecast.now.kind.label) { size(13.px); weight(FontWeight.Medium); ellipsis() }
                    if (today != null) text("↑ ${degrees(today.high)}  ↓ ${degrees(today.low)}") { size(12.px); color(Soft) }
                    placeLine(place, 12f)
                }
            }
            val next = forecast.days.dropWhile { it != today }.drop(1).take(4).ifEmpty { forecast.days.take(4) }
            div {
                col(); grow(1.25f); basis(0.px); minW(0.px); justifyAround()
                next.forEachIndexed { index, day ->
                    div {
                        row(); itemsCenter(); gap(6.px); flex1()
                        if (index > 0) { borderT(1.px); borderColor(Color.White.withAlpha(0.18f)) }
                        text(forecast.weekday(day)) { size(12.px); w(30.px); flexNone() }
                        div { flex1() }
                        weatherIcon(day.kind, true, 18.px, Color.White, 1.6f)
                        text("${degrees(day.high)} ${degrees(day.low)}") { size(12.px); w(58.px); flexNone(); textEnd() }
                    }
                }
            }
        }
    }

    private fun Div.smallWidget(place: Place, forecast: Forecast) {
        div {
            col(); sizeFull(); px(14.px); py(10.px); justifyCenter(); gap(2.px)
            div {
                row(); itemsCenter(); gap(8.px)
                weatherIcon(forecast.now.kind, forecast.now.day, 30.px, Color.White, 1.6f)
                text(degrees(forecast.now.temperature)) { size(30.px); weight(FontWeight.Light) }
            }
            placeLine(place, 12f)
        }
    }

    private fun Div.clockWidget(place: Place, forecast: Forecast) {
        val today = forecast.today
        div {
            row(); sizeFull(); px(WeatherWidgetClock.PAD_X.px); py(WeatherWidgetClock.PAD_TOP.px); gap(12.px)
            div {
                col(); flex1(); minW(0.px)
                if (drawClock) {
                    text(forecast.clock(at)) { size(WeatherWidgetClock.TIME_SIZE.px); weight(FontWeight.Light); lineHeight(1.1f) }
                    text(dateLine(forecast, at)) { size(WeatherWidgetClock.DATE_SIZE.px); color(Soft) }
                }
            }
            div {
                col(); itemsEnd(); justifyCenter(); gap(2.px); flexNone(); maxW(55.percent)
                div {
                    row(); itemsCenter(); gap(6.px)
                    weatherIcon(forecast.now.kind, forecast.now.day, 30.px, Color.White, 1.6f)
                    text(degrees(forecast.now.temperature)) { size(32.px); weight(FontWeight.Light) }
                }
                text(forecast.now.kind.label) { size(12.px); weight(FontWeight.Medium); ellipsis() }
                if (today != null) text("↑ ${degrees(today.high)}  ↓ ${degrees(today.low)}") { size(12.px); color(Soft) }
                placeLine(place, 12f)
            }
        }
    }

    companion object {
        /** The corners of the widgets, as the launchers round theirs. */
        const val WIDGET_RADIUS = 24f
    }
}

/**
 * Where the clock widget's time and date lie, for a home screen that draws them itself: from
 * the widget's left and top, in the sizes the picture would draw them in.
 */
object WeatherWidgetClock {
    const val PAD_X = 18f
    const val PAD_TOP = 14f
    const val TIME_SIZE = 50f
    const val DATE_SIZE = 14f
}

private val Soft = Color.White.withAlpha(0.8f)

private val Months = listOf("Jan", "Feb", "Mar", "Apr", "May", "Jun", "Jul", "Aug", "Sep", "Oct", "Nov", "Dec")
private val Weekdays = listOf("Mon", "Tue", "Wed", "Thu", "Fri", "Sat", "Sun")

/** "Fri, 18 Dec" for [at] on the place's clock. */
internal fun dateLine(forecast: Forecast, at: Long): String {
    val days = Math.floorDiv(at / 1000 + forecast.offset, 86_400L)
    // Days since 1970-01-01 to a civil date (Howard Hinnant's algorithm).
    val z = days + 719_468
    val era = Math.floorDiv(z, 146_097L)
    val doe = z - era * 146_097
    val yoe = (doe - doe / 1460 + doe / 36_524 - doe / 146_096) / 365
    val doy = doe - (365 * yoe + yoe / 4 - yoe / 100)
    val mp = (5 * doy + 2) / 153
    val day = doy - (153 * mp + 2) / 5 + 1
    val month = if (mp < 10) mp + 3 else mp - 9
    val weekday = Weekdays[Math.floorMod(days + 3, 7L).toInt()]
    return "$weekday, $day ${Months[(month - 1).toInt()]}"
}

/** The widget's sky: the hour's gradient, its sun or moon with a halo, stars, soft clouds. */
private fun PaintScope.drawWidgetSky(sky: Sky, forecast: Forecast?, at: Long) {
    val w = width
    val h = height
    quad(Rect(0f, 0f, w, h), linearGradient(90f, sky.top, sky.horizon.mix(sky.top, 0.35f)))
    val kind = forecast?.now?.kind ?: WeatherKind.PartlyCloudy
    val clear = kind == WeatherKind.Clear || kind == WeatherKind.MostlyClear || kind == WeatherKind.PartlyCloudy
    if (sky.night > 0.5f && clear) {
        for (i in 0 until 18) {
            val x = ((i * 0.618f) % 1f) * w
            val y = ((i * 0.377f + 0.11f) % 1f) * h * 0.8f
            quad(Rect(x, y, 1.6f, 1.6f), Color.White.withAlpha(0.5f), radius = 0.8f)
        }
    }
    // The sun's or the moon's light from the top right corner, as if just out of the picture;
    // a disc would sit on the type.
    val day = forecast?.today
    val minute = forecast?.minuteOf(at) ?: 720
    val up = day != null && minute in forecast.minuteOf(day.sunrise)..forecast.minuteOf(day.sunset)
    val light = if (up) rgb(0xFFE6A8) else rgb(0xEDEBFF)
    val veil = if (clear) 1f else 0.4f
    soft(Rect(w * 0.7f, -h * 0.5f, w * 0.5f, h), light.withAlpha((if (up) 0.35f else 0.18f) * veil), h * 0.5f)
    if (!clear || kind == WeatherKind.PartlyCloudy) {
        val cloud = Color.White.mix(sky.horizon, 0.3f).withAlpha(if (clear) 0.22f else 0.3f)
        soft(Rect(w * 0.35f, h * 0.15f, w * 0.6f, h * 0.3f), cloud, 30f)
        soft(Rect(-w * 0.1f, h * 0.55f, w * 0.6f, h * 0.3f), cloud, 30f)
    }
    // A shade where the type is, so it reads on a bright sky.
    quad(Rect(0f, 0f, w, h), linearGradient(0f, Color.Black.withAlpha(0.18f), Color.Black.withAlpha(0f)))
}
