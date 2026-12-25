package dev.kpui.examples.apps.weather

import dev.kpui.*

/**
 * The weather's home-screen widgets (the maintainer's wish of 2026-12-18), each in the sky of
 * the place's hour as the app's page is.
 */
enum class WeatherWidgetKind(val label: String, val description: String) {
    /** Now and the next days beside it, as Samsung's "current weather and forecast". */
    Forecast("Weather and forecast", "Now, and the next four days"),

    /** Small (2×2): the temperature, the sky, the day's range and the place. */
    Small("Weather", "The temperature and the sky now"),

    /** The time and the date beside the weather now. */
    Clock("Weather and clock", "The time, the date and the weather now"),

    /** One row, two cells wide (2×1): the sky, the temperature and the place, side by side. */
    Strip("Weather, one row", "The temperature and the place, in one row"),
}

/**
 * How a widget looks: on the place's sky ([sky]), or transparent on the home screen, as
 * Samsung's widgets can be; with light type or, for a bright wallpaper, [dark] type.
 */
data class WeatherWidgetLook(val sky: Boolean = true, val dark: Boolean = false) {
    /** The type's colour. */
    val ink: Color get() = if (dark) Color.Black else Color.White

    /** The quieter type: the place, the day's range. */
    val soft: Color get() = ink.withAlpha(if (dark) 0.7f else 0.8f)

    /** The look as a line of settings: "sky,light". */
    fun line(): String = (if (sky) "sky" else "clear") + "," + (if (dark) "dark" else "light")

    companion object {
        /** Reads [line]; the default look for `null` or a line it does not know. */
        fun read(line: String?): WeatherWidgetLook {
            val parts = line?.split(",") ?: return WeatherWidgetLook()
            return WeatherWidgetLook(sky = parts.getOrNull(0) != "clear", dark = parts.getOrNull(1) == "dark")
        }
    }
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
    private val look: WeatherWidgetLook = WeatherWidgetLook(),
    /** The units the user reads the weather in (W5). */
    private val units: WeatherUnits = WeatherUnits(),
) : View() {
    private val ink = look.ink
    private val soft = look.soft

    override fun render(): Element = div {
        sizeFull(); relative(); overflowHidden(); rounded(WIDGET_RADIUS.px); textColor(ink)
        val f = forecast
        if (look.sky) {
            val sky = f?.skyAt(at) ?: skyAt(12 * 60, 6 * 60, 18 * 60, WeatherKind.PartlyCloudy)
            bg(sky.base)
            canvas({ absolute(); left(0.px); top(0.px); right(0.px); bottom(0.px) }) {
                drawWidgetSky(sky, f, at)
            }
        }
        if (place == null || f == null) {
            div {
                row(); sizeFull(); itemsCenter(); justifyCenter(); gap(10.px); px(14.px)
                weatherIcon(WeatherKind.PartlyCloudy, true, 28.px, ink, 1.6f)
                text(if (place == null) "Open Weather to pick a place" else "No weather yet") { size(13.px); minW(0.px); shrink() }
            }
            return@div
        }
        role(Role.Image); label(spoken(place, f))
        when (kind) {
            WeatherWidgetKind.Forecast -> forecastWidget(place, f)
            WeatherWidgetKind.Small -> smallWidget(place, f)
            WeatherWidgetKind.Clock -> clockWidget(place, f)
            WeatherWidgetKind.Strip -> stripWidget(place, f)
        }
    }

    /** The widget in words, for a screen reader: it hears neither the pictures nor what the arrows mean. */
    private fun spoken(place: Place, forecast: Forecast): String = buildString {
        append(place.name).append(", ").append(units.degrees(forecast.now.temperature)).append(", ").append(forecast.now.kind.label)
        if (kind == WeatherWidgetKind.Strip) return@buildString
        forecast.today?.let { append(", ").append(range(it)) }
        if (kind == WeatherWidgetKind.Forecast) for (day in nextDays(forecast)) {
            append(". ").append(forecast.weekday(day)).append(", ").append(day.kind.label).append(", ").append(range(day))
        }
    }

    private fun range(day: Day) = "${units.degrees(day.low)} to ${units.degrees(day.high)}"

    private fun nextDays(forecast: Forecast): List<Day> =
        forecast.days.dropWhile { it != forecast.today }.drop(1).take(4).ifEmpty { forecast.days.take(4) }

    private fun Div.placeLine(place: Place, size: Float) {
        div {
            row(); itemsCenter(); gap(3.px); minW(0.px)
            if (place.here) icon(WeatherIcons.Pin) { size((size + 1).px); stroke(2f); color(soft); flexNone() }
            text(place.name) { size(size.px); color(soft); ellipsis() }
        }
    }

    private fun Div.forecastWidget(place: Place, forecast: Forecast) {
        val today = forecast.today
        div {
            row(); sizeFull(); px(16.px); py(12.px); gap(12.px)
            div {
                col(); flex1(); minW(0.px); justifyBetween()
                div {
                    row(); itemsCenter(); gap(6.px)
                    weatherIcon(forecast.now.kind, forecast.now.day, 34.px, ink, 1.6f)
                    text(units.degrees(forecast.now.temperature)) { size(38.px); weight(FontWeight.Light) }
                }
                div {
                    col(); gap(2.px)
                    text(forecast.now.kind.label) { size(13.px); weight(FontWeight.Medium); ellipsis() }
                    if (today != null) text("↑ ${units.degrees(today.high)}  ↓ ${units.degrees(today.low)}") { size(12.px); color(soft) }
                    placeLine(place, 12f)
                }
            }
            div {
                col(); flexWeight(1.25f); minW(0.px); justifyAround()
                nextDays(forecast).forEachIndexed { index, day ->
                    div {
                        row(); itemsCenter(); gap(6.px); flex1()
                        if (index > 0) { borderT(1.px); borderColor(ink.withAlpha(0.18f)) }
                        text(forecast.weekday(day)) { size(12.px); w(30.px); flexNone() }
                        div { flex1() }
                        weatherIcon(day.kind, true, 18.px, ink, 1.6f)
                        text("${units.degrees(day.high)} ${units.degrees(day.low)}") { size(12.px); w(58.px); flexNone(); textEnd() }
                    }
                }
            }
        }
    }

    private fun Div.smallWidget(place: Place, forecast: Forecast) {
        // Square, two cells by two: the weather above, what it means below.
        val today = forecast.today
        div {
            col(); sizeFull(); px(14.px); py(12.px); justifyBetween()
            div {
                row(); itemsCenter(); gap(6.px)
                weatherIcon(forecast.now.kind, forecast.now.day, 30.px, ink, 1.6f)
                text(units.degrees(forecast.now.temperature)) { size(38.px); weight(FontWeight.Light) }
            }
            div {
                col(); gap(1.px); minW(0.px)
                text(forecast.now.kind.label) { size(13.px); weight(FontWeight.Medium); ellipsis() }
                if (today != null) text("↑ ${units.degrees(today.high)}  ↓ ${units.degrees(today.low)}") { size(12.px); color(soft) }
                placeLine(place, 12f)
            }
        }
    }

    private fun Div.stripWidget(place: Place, forecast: Forecast) {
        // Two cells by one: on a phone's home screen about 125 by 60 dp once the launcher's
        // padding is off, so the temperature with the sky above the place, nothing beside.
        div {
            col(); sizeFull(); justifyCenter(); px(14.px); gap(0.px)
            div {
                row(); itemsCenter(); gap(6.px)
                weatherIcon(forecast.now.kind, forecast.now.day, 20.px, ink, 1.6f)
                text(units.degrees(forecast.now.temperature)) { size(24.px); weight(FontWeight.Light); lineHeight(1.1f) }
            }
            placeLine(place, 11f)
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
                    text(dateLine(forecast, at)) { size(WeatherWidgetClock.DATE_SIZE.px); color(soft) }
                }
            }
            div {
                col(); itemsEnd(); justifyCenter(); gap(2.px); flexNone(); maxW(55.percent)
                div {
                    row(); itemsCenter(); gap(6.px)
                    weatherIcon(forecast.now.kind, forecast.now.day, 30.px, ink, 1.6f)
                    text(units.degrees(forecast.now.temperature)) { size(32.px); weight(FontWeight.Light) }
                }
                text(forecast.now.kind.label) { size(12.px); weight(FontWeight.Medium); ellipsis() }
                if (today != null) text("↑ ${units.degrees(today.high)}  ↓ ${units.degrees(today.low)}") { size(12.px); color(soft) }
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

/**
 * The settings of one widget, opened when it is put on the home screen and again from the
 * home screen's edit mode: its background (the sky, or transparent) and its type (light or
 * dark), over a preview on a light and a dark stripe, as wallpapers are. [done] takes the look
 * chosen.
 */
class WeatherWidgetSettings(
    private val kind: WeatherWidgetKind,
    private val place: Place?,
    private val forecast: Forecast?,
    private val at: Long,
    initial: WeatherWidgetLook,
    /** The units the preview writes the weather in. */
    private val units: WeatherUnits = WeatherUnits(),
    private val themes: Themes = weatherThemes(),
    private val done: (WeatherWidgetLook) -> Unit,
) : View() {
    /** The look as chosen so far. */
    var look: WeatherWidgetLook by state(initial)
        private set

    override fun render(): Element = surface(themes) {
        // `surface` keeps the system's bars free with its padding; the page's own goes inside.
        col(); bg(theme.palette.window)
        div {
            col(); flex1(); p(20.px); gap(18.px)
            text(kind.label) { size(22.px); weight(FontWeight.Medium) }
            // The preview, on a light and a dark half, since a transparent widget lies on the
            // wallpaper, whichever it is.
            div {
                relative(); wFull(); h(210.px); rounded(16.px); overflowHidden()
                div {
                    absolute(); left(0.px); top(0.px); bottom(0.px); w(50.percent)
                    bg(linearGradient(90f, rgb(0xF6C9CF), rgb(0xFBE7D6)))
                }
                div {
                    absolute(); right(0.px); top(0.px); bottom(0.px); w(50.percent)
                    bg(linearGradient(90f, rgb(0x2B3A55), rgb(0x10151F)))
                }
                div {
                    absolute(); left(0.px); top(0.px); right(0.px); bottom(0.px); row(); center(); p(16.px)
                    div {
                        if (kind == WeatherWidgetKind.Small) { w(170.px); h(170.px) } else { wFull(); h(170.px) }
                        child(kind.name + look.line(), { WeatherWidget(place, forecast, kind, at, look = look, units = units) })
                    }
                }
            }
            group("Background") {
                radio(look.sky, "The sky at the place's hour") { look = look.copy(sky = true) }
                radio(!look.sky, "Transparent") { look = look.copy(sky = false) }
            }
            group("Text") {
                radio(!look.dark, "Light") { look = look.copy(dark = false) }
                radio(look.dark, "Dark, for a bright wallpaper") { look = look.copy(dark = true) }
            }
            div { flex1() }
            button("Done", ButtonVariant.Primary) { wFull(); onClick { done(look) } }
        }
    }

    private fun Div.group(title: String, block: Div.() -> Unit) {
        div {
            col(); gap(6.px)
            text(title) { size(13.px); weight(FontWeight.Medium); color(theme.palette.textMuted) }
            block()
        }
    }
}
