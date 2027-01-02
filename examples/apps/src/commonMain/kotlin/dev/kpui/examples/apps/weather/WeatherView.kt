package dev.kpui.examples.apps.weather

import dev.kpui.*
import dev.kpui.examples.apps.Access
import dev.kpui.examples.apps.AccessModel
import dev.kpui.examples.apps.emptyPage
import dev.kpui.examples.apps.Follows
import dev.kpui.examples.apps.AppLook
import dev.kpui.examples.apps.FeedbackButton
import dev.kpui.examples.apps.awayWhileTyping
import dev.kpui.examples.apps.counted
import dev.kpui.examples.apps.AppIcons
import dev.kpui.examples.apps.CARD_EDGE
import dev.kpui.examples.apps.CARD_GAP
import dev.kpui.examples.apps.HEADER
import dev.kpui.examples.apps.KpuiGreen
import dev.kpui.examples.apps.drop
import dev.kpui.examples.apps.forWindow
import dev.kpui.examples.apps.loadingRows
import dev.kpui.examples.apps.kpuiThemes
import dev.kpui.examples.apps.pageColumn
import dev.kpui.examples.apps.saidBar
import dev.kpui.examples.apps.titleHeight
import dev.kpui.examples.apps.noMatch
import dev.kpui.examples.apps.searchPill
import kotlinx.coroutines.delay
import kotlin.math.abs
import kotlin.math.roundToInt
import dev.kpui.examples.apps.hourText

/** The sun, and the bolt of a thunderstorm; also a yellow warning (WarningsView.kt). */
internal val sunColor = rgb(0xE9A23B)

/** The moon at night. */
private val moonColor = rgb(0x9AA8C4)

/** Rain and snow, and the chance of them. */
private val rainColor = rgb(0x3E8ED0)

/** What the app says when the location is allowed and the phone still does not know where it is. */
private const val LOCATION_NOT_FOUND =
    "Your place could not be found. Check that the location is on in the phone's settings, or find a place by its name."

/** How much room the day's scene keeps below the weather's type, for its house, train or park. */
private const val SCENE_STAGE = 228

// The card of the next hours, which lies over the scene's lower part.
private const val HOURS_AREA = 180

// The search field over the places: 44 px, and 8 px under it.
private const val SEARCH_ROW = 52f

// One hour's column on the card.
/** How high the bar of the heaviest rain is. */
private const val RAIN_BAR = 44

private const val HOUR_W = 60

// How far the deeper air behind the type over the sky reaches past it, and over how much it thins out.
private const val TYPE_SHADE = 56f

/**
 * The home page's look over [sky]: white type, cards of frosted glass over the sky's deep tone,
 * whatever the window's light or dark theme, with the user's colour and shape ([AppLook]).
 */
internal fun sceneTheme(sky: Sky): Theme = AppLook.on(Theme.dark().forWindow().withAccent(KpuiGreen.Dark, onAccent = KpuiGreen.OnDark).let {
    it.copy(
        palette = it.palette.copy(
            window = sky.base,
            surface = Color.White.withAlpha(0.09f),
            surfaceHover = Color.White.withAlpha(0.14f),
            surfacePressed = Color.White.withAlpha(0.18f),
            text = Color.White,
            // Strong enough for 13 px on a card of glass (4.5:1, [glass]).
            textMuted = Color.White.withAlpha(GLASS_MUTED),
            border = Color.White.withAlpha(0.14f),
            borderStrong = Color.White.withAlpha(0.3f),
            track = Color.White.withAlpha(0.18f),
        ),
    )
}, Follows.ShapeAndColour)

/** How strong the quieter white type is on a card of glass and on the page: its titles, the hours, the chance of rain. */
internal const val GLASS_MUTED = 0.86f

/**
 * A card of the page over the sky: the apps' drop shape as a pane of smoked glass. kpui has no
 * backdrop blur (FEEDBACK.md), so the pane is tinted with the sky's own deep tone, a little
 * brighter at the top, with a fine bright edge. What is behind it still shows through, and the
 * white type on it keeps 4.5:1 even where the pane lies on the scene's light meadow: a faint
 * white alone left the labels there at 1.5:1 to 3:1. Every card of the page is one, over the
 * scene and under it, so that they read as a set.
 */
internal fun Div.glass(radius: Float = 20f) {
    drop(radius)
    // The page's own colour is the sky's deep tone ([sceneTheme]).
    val tint = theme.palette.window.mix(Deep, 0.4f)
    bg(linearGradient(90f, tint.mix(Color.White, 0.08f).withAlpha(0.82f), tint.mix(Color.White, 0.03f).withAlpha(0.72f)))
    border(1.px, Color.White.withAlpha(0.22f))
}

/** The weather's light and dark theme, starting in [mode]: the default apps' look and green. */
fun weatherThemes(mode: ThemeMode = ThemeMode.System): Themes = kpuiThemes(mode)

/**
 * The paths of the weather's glyphs, outlines on the 24-unit grid of [AppIcons]. The parts of
 * one picture (a sun behind a cloud, the rain below it) lie on the same grid, so they are drawn
 * over each other in their own colours ([weatherIcon]).
 */
object WeatherIcons {
    const val Sun = "M12 7.5a4.5 4.5 0 1 1 0 9 4.5 4.5 0 0 1 0-9zM12 2v2.2M12 19.8V22M2 12h2.2M19.8 12H22M4.9 4.9l1.6 1.6M17.5 17.5l1.6 1.6M4.9 19.1l1.6-1.6M17.5 6.5l1.6-1.6"
    const val Moon = "M19.5 14.5A8 8 0 1 1 9.5 4.5a6.5 6.5 0 0 0 10 10z"
    const val SmallSun = "M8.5 5.5a3 3 0 1 1 0 6 3 3 0 0 1 0-6zM8.5 1.8v1.4M1.8 8.5h1.4M3.8 3.8l1 1M13.2 3.8l-1 1M3.8 13.2l1-1"
    const val SmallMoon = "M12.5 9.5A4.8 4.8 0 1 1 7.5 3.5a3.8 3.8 0 0 0 5 6z"
    const val Cloud = "M7 19h10.5a3.6 3.6 0 0 0 .4-7.2A5.2 5.2 0 0 0 8 12.3 3.4 3.4 0 0 0 7 19z"
    const val HighCloud = "M7 14.5h10.5a3.6 3.6 0 0 0 .4-7.2A5.2 5.2 0 0 0 8 7.8 3.4 3.4 0 0 0 7 14.5z"
    const val Rain = "M8.5 17l-1 3.5M12.5 17l-1 3.5M16.5 17l-1 3.5"
    const val Droplet = "M12 3.5c3 3.8 5.5 7.1 5.5 10.2a5.5 5.5 0 0 1-11 0c0-3.1 2.5-6.4 5.5-10.2z"
    const val Drizzle = "M9 17.5v1.5M13 17.5v1.5M17 17.5v1.5M11 21v.8M15 21v.8"
    const val Snow = "M8.5 16.5v3M7 18h3M15.5 16.5v3M14 18h3M12 19.5v3M10.5 21h3"
    const val Bolt = "M13 15l-2.5 3.5h3.5L11.5 22"
    /** Lines of mist under a [HighCloud]: fog. Three bare lines alone read as a menu. */
    const val Mist = "M5 17.5h14M8 20.5h8"
    const val Pin = "M12 21s-6.5-6-6.5-11a6.5 6.5 0 0 1 13 0c0 5-6.5 11-6.5 11zM12 7.5a2.5 2.5 0 1 1 0 5 2.5 2.5 0 0 1 0-5z"
    const val Refresh = AppIcons.Refresh
}

/** Adds a picture of [kind], by day or by night, [side] wide, its parts in their own colours. */
fun ParentElement.weatherIcon(kind: WeatherKind, day: Boolean, side: Px, cloud: Color, width: Float = 1.6f): Div = div {
    size(side); flexNone(); relative()
    fun part(path: String, color: Color) {
        icon(path) { absolute(); left(0.px); top(0.px); size(side); stroke(width); color(color) }
    }
    val small = if (day) WeatherIcons.SmallSun else WeatherIcons.SmallMoon
    val light = if (day) sunColor else moonColor
    when (kind) {
        WeatherKind.Clear -> part(if (day) WeatherIcons.Sun else WeatherIcons.Moon, light)
        WeatherKind.MostlyClear, WeatherKind.PartlyCloudy -> {
            part(small, light)
            part(WeatherIcons.Cloud, cloud)
        }
        WeatherKind.Overcast -> part(WeatherIcons.Cloud, cloud)
        WeatherKind.Fog -> {
            part(WeatherIcons.HighCloud, cloud)
            part(WeatherIcons.Mist, cloud)
        }
        WeatherKind.Drizzle -> {
            part(WeatherIcons.HighCloud, cloud)
            part(WeatherIcons.Drizzle, rainColor)
        }
        WeatherKind.Rain, WeatherKind.HeavyRain, WeatherKind.FreezingRain, WeatherKind.Showers -> {
            part(WeatherIcons.HighCloud, cloud)
            part(WeatherIcons.Rain, rainColor)
        }
        WeatherKind.Snow, WeatherKind.SnowShowers -> {
            part(WeatherIcons.HighCloud, cloud)
            part(WeatherIcons.Snow, rainColor)
        }
        WeatherKind.Thunder -> {
            part(WeatherIcons.HighCloud, cloud)
            part(WeatherIcons.Bolt, sunColor)
        }
    }
}

/** A temperature given in °C as the app writes it in [units]: whole degrees, "−3°" with a real minus. */
fun degrees(value: Double, units: WeatherUnits = WeatherUnits()): String = units.degrees(value)

/**
 * The weather app's screen (APPS-ROADMAP.md, W5): a place's weather now, the next hours, ten
 * days and the details; and the places with their search. A swipe over the temperature goes to
 * the next place.
 */
class WeatherView(
    val model: WeatherModel,
    val themes: Themes = weatherThemes(),
    /** Whether the day's scene behind the weather moves; screenshots keep it still. */
    val animate: Boolean = true,
    /**
     * Whether the app may show notifications, where that is asked for (Android 13 on): the app
     * asks when the user turns one of the weather's on, and not before.
     */
    private val notifications: AccessModel? = null,
) : View() {
    // Wishes and bugs, as an issue of the project (Feedback.kt).
    private val feedback = FeedbackButton("Weather")

    // The units the user picked; render reads them, so a change draws the page again.
    private val units: WeatherUnits get() = model.units

    // The warnings shown in full, by warningKey; a tap opens and closes one.
    private var openWarnings: Set<String> by state(emptySet())

    // The page of a place, which the line about a warning scrolls to the warnings.
    private val page = ScrollHandle()

    // The minute the day's scene shows, moved on by a ticker while the view is shown, as the age
    // of the forecast is.
    private var minute by state(0L)

    // How high the hours' card came out: the scene keeps its ground above it, however much a
    // long title or larger text adds to the card.
    private var hoursHeight by state(HOURS_AREA.toFloat())

    // The time the day's weather comes from while its dial is open, in minutes of the day; `null` when it is not.
    private var pickingAt: Int? by state(null)
    private var pickingPart by state(TimePart.Hours)

    init {
        if (animate) {
            launch {
                while (true) {
                    minute = model.clockNow() / 60_000
                    model.minutePassed()
                    delay(60_000 - model.clockNow() % 60_000)
                }
            }
        }
    }

    private val radar = model.radar?.view { model.place?.let { place -> model.forecasts[place.id] } }

    private var downX = 0f
    private var downY = 0f

    override fun render(): Element = surface(themes) {
        col(); bg(theme.palette.window)
        navHost(model.nav, back = model::back) { screen ->
            when (screen) {
                WeatherScreen.Home -> home()
                WeatherScreen.Places -> placesScreen()
                WeatherScreen.Radar -> radarScreen()
            }
        }
        summaryTimeDialog()
        saidBar(model.said)
    }

    private fun Div.home() {
        val palette = theme.palette
        val place = model.place
        if (place == null) {
            firstStart()
            return
        }
        val forecast = model.forecasts[place.id]
        if (forecast != null) {
            // The page takes the colours of the place's sky, as Samsung's weather does: white
            // type, cards of frosted glass over the sky's deep tone.
            minute
            val statusBar = SystemAppearance.safeArea.top
            val at = model.clockNow()
            val sky = forecast.skyAt(at, model.sceneEffect.kind ?: forecast.now.kind)
            // The sky is behind the phone's bars too: white signs, as the type on it.
            // The colour the scene has at its top edge (DayScene shades the sky's top by 0.16),
            // so that the status bar's strip and the sky below it are one.
            reportContentBehindBars(dark = true, color = sky.top.mix(Color.Black, 0.16f))
            themed(sceneTheme(sky)) {
                col(); flex1(); minH(0.px); bg(sky.base); relative()
                // Up behind the phone's status bar: the scene is the sky there too, and goes
                // with the page, instead of a strip of one colour that ends in an edge.
                mt((-statusBar).px)
                div {
                    id("weather-page"); col(); flex1(); minH(0.px); overflowYScroll(); trackScroll(page); pb(24.px)
                    now(place, forecast, at)
                    warningsCard(model.warningsFor(place), forecast, model.now, model.warningService.credit, openWarnings) { key ->
                        openWarnings = if (key in openWarnings) openWarnings - key else openWarnings + key
                    }
                    rain(forecast, at)
                    if (model.hasRadar) radarRow { model.openRadar() }
                    days(forecast)
                    details(forecast)
                    text(model.service.credit) { size(12.px); color(theme.palette.textMuted); textCenter(); mt(8.px); px(16.px) }
                }
                // Behind the status bar the sky's own top colour, fading out below it: at the
                // page's top it is the sky that is there anyway, and what is scrolled up under
                // the clock and the signs does not run through them.
                topShade(sky.top.mix(Color.Black, 0.16f))
                // The buttons float over the sky and the scene: a bar of its own colour cut the
                // scene off under the phone's status bar and covered what was scrolled below it.
                div {
                    id("weather-bar"); absolute(); left(0.px); right(0.px); top(statusBar.px)
                    row(); itemsCenter(); h(HEADER.px); px(12.px)
                    // A round ground of the sky's deep tone under each: what scrolls below
                    // them stays apart from the signs.
                    val ground = sky.base.withAlpha(0.6f)
                    topActions { bg(ground); button("refresh", WeatherIcons.Refresh, "Refresh") { model.refresh() } }
                    div { flex1() }
                    topActions {
                        bg(ground)
                        child(feedback)
                        button("open-places", WeatherIcons.Pin, "Places") { model.openPlaces() }
                    }
                }
            }
            return
        }
        div {
            row(); itemsCenter(); h(56.px); px(8.px); flexNone()
            button("refresh", WeatherIcons.Refresh, "Refresh") { model.refresh() }
            div { flex1() }
            button("open-places", WeatherIcons.Pin, "Places") { model.openPlaces() }
        }
        div {
            col(); flex1(); center(); gap(8.px); px(32.px)
            text(place.name) { size(24.px); weight(FontWeight.Light) }
            val what = when {
                place.id in model.loading -> "Fetching the weather…"
                model.offline -> "No connection. The weather comes once the phone is online."
                else -> "No weather yet."
            }
            text(what) { color(palette.textMuted); textCenter() }
            if (place.id !in model.loading) {
                div { mt(8.px); pill("try-again", "Try again", filled = true) { model.refresh() } }
            }
        }
    }

    private fun Div.firstStart() {
        val palette = theme.palette
        div {
            col(); flex1(); center(); gap(16.px); px(32.px)
            weatherIcon(WeatherKind.PartlyCloudy, true, 72.px, palette.textMuted, 1.4f)
            text("Weather") { size(28.px); weight(FontWeight.Light) }
            text("Where would you like the weather for?") { color(palette.textMuted); textCenter() }
            if (model.canLocate) {
                pill("use-location", if (model.locating) "Finding you…" else "Use my location", filled = true) { model.useLocation() }
                whyNotHere()?.let { why -> text(why) { size(14.px); color(palette.textMuted); textCenter() } }
            }
            pill("find-place", "Find a place", filled = !model.canLocate) { model.openPlaces() }
        }
    }

    /** Why the page still asks for a place although "Use my location" was tapped; `null` before that. */
    private fun whyNotHere(): String? = when {
        model.locating -> null
        model.location == PermissionState.DeniedForGood -> "The app may not use your location. The button opens the settings, where you can allow it."
        model.locateFailed -> LOCATION_NOT_FOUND
        else -> null
    }

    private fun Div.now(place: Place, forecast: Forecast, at: Long) {
        val today = forecast.today
        val shown = model.shown
        val soft = Color.White.withAlpha(GLASS_MUTED)
        // White type over a sky that can be bright: a soft dark shadow behind every line.
        val shade = TextShadow(Color.Black.withAlpha(0.28f), 0f, 1f, 10f)
        div {
            id("now"); col(); px(24.px); pt((SystemAppearance.safeArea.top + HEADER + 4).px); pb(CARD_GAP.px); flexNone(); relative(); overflowHidden()
            // The day of a person under the place's sky, behind the weather (the maintainer's
            // idea, in the manner of Samsung's weather); it reaches down behind the hours.
            child("scene-${place.id}", { DayScene(model, place.id, still = !animate, under = hoursHeight + CARD_GAP) }) {
                it.at = at
                it.under = hoursHeight + CARD_GAP
            }
            textColor(Color.White)
            onMouseDown {
                downX = it.position.x
                downY = it.position.y
                it.propagate()
            }
            onMouseUp {
                val dx = it.position.x - downX
                val dy = it.position.y - downY
                if (abs(dx) > SWIPE && abs(dx) > abs(dy) * 1.5f) model.step(if (dx < 0) 1 else -1)
                it.propagate()
            }
            div {
                id("now-type"); col(); selfStart(); relative()
                // The sky by day is too light for white type: small type on it stays near 3:1
                // whatever its white. So the air behind the type is a little deeper, most
                // behind the small lines at its foot, and thins out to all sides; the sky is still seen through it.
                canvas({ absolute(); inset(0.px) }) {
                    soft(Rect(-TYPE_SHADE, height - 150f, width + 2f * TYPE_SHADE, 210f), Deep.withAlpha(0.42f), TYPE_SHADE)
                    soft(Rect(-TYPE_SHADE, -40f, width + 1.5f * TYPE_SHADE, height), Deep.withAlpha(0.14f), TYPE_SHADE)
                }
                div {
                    row(); itemsCenter(); gap(6.px)
                    if (place.here) icon(WeatherIcons.Pin) { size(20.px); stroke(2f); color(Color.White) }
                    text(place.name) { size(24.px); weight(FontWeight.Normal); textShadow(shade) }
                }
                text(units.degrees(forecast.now.temperature)) { size(112.px); weight(FontWeight.Thin); mt(-4.px); textShadow(shade) }
                text(forecast.now.kind.label) { size(24.px); weight(FontWeight.Light); mt(-6.px); textShadow(shade) }
                if (today != null) {
                    text("↑ ${units.degrees(today.high)} / ↓ ${units.degrees(today.low)}") { size(16.px); color(soft); mt(12.px); textShadow(shade) }
                }
                text("Feels like ${units.degrees(forecast.now.feelsLike)}") { size(16.px); color(soft); mt(2.px); textShadow(shade) }
                val day = today?.let { forecast.weekday(it) }
                text(listOfNotNull(day, forecast.clock(at)).joinToString(", ")) { size(16.px); color(soft); mt(2.px); textShadow(shade) }
                val age = model.age(forecast)
                val status = when {
                    place.id in model.loading -> "Updating…"
                    model.offline -> "Offline · $age".replace("Updated ", "updated ")
                    else -> age
                }
                text(status) { size(12.px); color(soft); mt(6.px); textShadow(shade) }
            }
            // The most severe warning up here, where it is seen; the card below has them all.
            warningLine(model.warningsFor(place)) {
                openWarnings = openWarnings + warningKey(it)
                page.reveal("warnings")
            }
            if (shown.size > 1) {
                div {
                    row(); gap(6.px); mt(12.px); selfCenter()
                    for (other in shown) {
                        div {
                            size(6.px); roundedFull()
                            bg(if (other.id == place.id) Color.White else Color.White.withAlpha(0.4f))
                        }
                    }
                }
            }
            // The stage of the scene, then the hours over its lower part.
            div { h(SCENE_STAGE.px); flexNone() }
            div {
                // At least so high, and as high as it takes: its title is two lines on a narrow
                // phone or in a large type, and the chance of rain under the hours was cut off.
                col(); minH(HOURS_AREA.px); flexNone(); mx((CARD_EDGE - 24f).px)
                hours(forecast)
            }
        }
    }

    /**
     * What the next hours bring in a line: the weather most of them, their low, and rain if
     * likely. They reach into tomorrow, and a low that comes then says so: over them stands
     * today's, which is another number.
     */
    private fun summary(forecast: Forecast): String {
        val next = forecast.nextHours()
        if (next.isEmpty()) return forecast.now.kind.label + "."
        val most = next.groupingBy { it.kind }.eachCount().maxByOrNull { it.value }!!.key
        val coldest = next.minBy { it.temperature }
        val lead = when (most) {
            WeatherKind.Overcast -> "Mostly cloudy"
            WeatherKind.PartlyCloudy -> "Partly cloudy"
            WeatherKind.Clear, WeatherKind.MostlyClear -> "Mostly clear"
            else -> most.label
        }
        val rain = forecast.likelyRain(next, model.clockNow())?.let { " $it." } ?: ""
        val day = forecast.dayWord(coldest.time, model.clockNow())
        return "$lead. Low ${units.degrees(coldest.temperature)}${if (day == "today") "" else " $day"}.$rain"
    }

    // How much larger than designed the phone's user wants text of [size]: columns that hold a
    // word or a number are as much wider, or "Today" breaks in two and the hours run into each
    // other. Asked at the size the column's text has, since from Android 14 on small text grows
    // more than large text: at 1.3 a 12 px chance of rain is 30 % wider, a 100 px word not at all.
    private fun larger(size: Float): Float = (SystemAppearance.fontScale.scale(size) / size).coerceAtLeast(1f)

    /**
     * The next hours on a card of glass over the scene: a line of what is coming as its title, then
     * per hour its time, icon and temperature, a soft line through the temperatures with a dot
     * at each, and the chance of rain with a drop.
     */
    private fun Div.hours(forecast: Forecast) {
        val next = forecast.nextHours()
        val column = HOUR_W * larger(13f)
        div {
            id("hours"); col(); grow(); shrink0(); py(12.px); glass()
            onSizeChange { hoursHeight = it.height }
            // Its title, where the cards under it have theirs.
            text(summary(forecast)) { size(13.px); color(theme.palette.textMuted); px(16.px); pb(8.px) }
            div {
                id("hours-row"); row(); overflowXScroll(); px(4.px); grow(); shrink0()
                div {
                    col(); flexNone()
                    div {
                        row(); flexNone()
                        next.forEachIndexed { index, hour ->
                            div {
                                col(); itemsCenter(); gap(6.px); w(column.px); flexNone()
                                val label = if (index == 0) "Now" else hourText(forecast.hourOf(hour.time))
                                text(label) { size(13.px); color(Color.White.withAlpha(if (index == 0) 1f else GLASS_MUTED)) }
                                weatherIcon(hour.kind, hour.day, 26.px, Color.White, 1.5f)
                                text(units.degrees(hour.temperature)) { size(16.px); color(Color.White) }
                            }
                        }
                    }
                    // The temperatures as a soft curve, each hour a dot under its own column.
                    val temps = FloatArray(next.size) { next[it].temperature.toFloat() }
                    canvas({ w((column * next.size).px); h(34.px); flexNone() }) { sparkline(temps, column) }
                    div {
                        row(); flexNone()
                        for (hour in next) {
                            div {
                                row(); center(); gap(2.px); w(column.px); flexNone()
                                icon(WeatherIcons.Droplet) { size(11.px); stroke(1.8f); color(Color.White.withAlpha(GLASS_MUTED)) }
                                text("${hour.rain ?: 0}%") { size(12.px); color(Color.White.withAlpha(GLASS_MUTED)) }
                            }
                        }
                    }
                }
            }
        }
    }

    private fun Div.card(key: String, title: String, block: Div.() -> Unit) {
        val palette = theme.palette
        div {
            id(key); col(); mx(CARD_EDGE.px); mb(CARD_GAP.px); py(12.px); flexNone(); glass()
            text(title) { size(13.px); color(palette.textMuted); px(16.px); pb(8.px) }
            block()
        }
    }

    /** Rain or snow in the next two hours, a bar for each quarter; no card while it stays dry. */
    private fun Div.rain(forecast: Forecast, at: Long) {
        val steps = forecast.rainSoon(at)
        if (steps.isEmpty()) return
        card("rain", "Next two hours") {
            val line = forecast.rainLine(steps)
            text(line) { size(18.px); weight(FontWeight.Light); px(16.px); pb(10.px) }
            // A drizzle stays low: the bars reach the top at a millimetre in a quarter of an
            // hour, which is heavy, or at the most there is.
            val most = maxOf(1.0, steps.maxOf { it.amount })
            div {
                row(); itemsEnd(); gap(6.px); px(16.px); h(RAIN_BAR.px); flexNone()
                for (step in steps) {
                    div {
                        flex1(); rounded(4.px)
                        h((if (step.wet) maxOf(6.0, step.amount / most * RAIN_BAR) else 3.0).toFloat().px)
                        bg(Color.White.withAlpha(if (step.wet) 0.85f else 0.3f))
                    }
                }
            }
            div {
                row(); gap(6.px); px(16.px); pt(6.px)
                steps.forEachIndexed { index, step ->
                    div {
                        flex1(); minW(0.px)
                        // Every other one: a time is wider than its bar.
                        if (index % 2 == 0) text(if (index == 0) "Now" else forecast.clock(step.time)) { size(12.px); color(theme.palette.textMuted) }
                    }
                }
            }
        }
    }

    private fun Div.days(forecast: Forecast) {
        val palette = theme.palette
        val days = forecast.days
        if (days.isEmpty()) return
        val lowest = days.minOf { it.low }
        val highest = days.maxOf { it.high }
        val span = (highest - lowest).coerceAtLeast(1.0)
        val today = forecast.today
        // Wider columns for larger text, as far as a phone's width has room for them beside the
        // bar: the day's name and its chance of rain more than the two temperatures.
        val named = larger(16f).coerceAtMost(1.7f)
        val chance = larger(12f).coerceAtMost(1.7f)
        val wider = larger(16f).coerceAtMost(1.4f)
        card("days", "${days.size} days") {
            for (day in days) {
                div {
                    row(); itemsCenter(); gap(10.px); h(44.px); px(16.px)
                    text(if (day == today) "Today" else forecast.weekday(day)) { w((52 * named).px); flexNone() }
                    val rain = day.rain
                    text(if (rain != null && rain >= 20) "$rain%" else "") { w((34 * chance).px); flexNone(); size(12.px); color(rainColor) }
                    weatherIcon(day.kind, true, 24.px, palette.textMuted)
                    text(units.degrees(day.low)) { w((38 * wider).px); flexNone(); textEnd(); color(palette.textMuted) }
                    // The day's span on the scale of all ten days, as a bar in a track.
                    div {
                        row(); flex1(); h(6.px); roundedFull(); bg(palette.textMuted.withAlpha(0.15f)); overflowHidden()
                        div { flexWeight(((day.low - lowest) / span).toFloat()) }
                        div {
                            flexWeight(((day.high - day.low) / span).toFloat().coerceAtLeast(0.04f)); hFull(); roundedFull()
                            bg(linearGradient(0f, rgb(0x5BA4D9), sunColor))
                        }
                        div { flexWeight(((highest - day.high) / span).toFloat()) }
                    }
                    text(units.degrees(day.high)) { w((38 * wider).px); flexNone() }
                }
            }
        }
    }

    private fun Div.details(forecast: Forecast) {
        val today = forecast.today
        val now = forecast.now
        val cells = buildList {
            add("Humidity" to "${now.humidity}%")
            add("Wind" to units.wind(now.wind))
            add("Precipitation" to units.precipitation(now.precipitation))
            if (today != null) {
                add("UV index" to (today.uv?.roundToInt()?.toString() ?: "–"))
                add("Sunrise" to forecast.clock(today.sunrise))
                add("Sunset" to forecast.clock(today.sunset))
            }
        }
        val palette = theme.palette
        div {
            id("details"); grid(); gridCols(2); gap(CARD_GAP.px); mx(CARD_EDGE.px); mb(CARD_GAP.px); flexNone()
            for ((name, value) in cells) {
                div {
                    col(); gap(4.px); p(16.px); glass()
                    text(name) { size(13.px); color(palette.textMuted) }
                    text(value) { size(22.px); weight(FontWeight.Light) }
                }
            }
        }
    }

    private fun Div.radarScreen() {
        val radar = radar ?: return
        // The map runs on under the title and the status bar (docs/LOOK.md, "The top is the page's").
        underTop(height = HEADER.px, bar = {
            div {
                row(); itemsCenter(); h(HEADER.px); px(12.px); gap(6.px); flexNone()
                topHeading(back = { button("radar-back", AppIcons.Back, "Back") { model.back() } }) {
                    div {
                        col(); minW(0.px)
                        text(RADAR_TITLE)
                        model.radar?.place?.let { place -> text(place.name) { size(13.px); weight(FontWeight.Normal); color(theme.palette.textMuted); singleLine() } }
                    }
                }
            }
        }) { child(radar) }
    }

    private fun Div.placesScreen() {
        pageColumn()
        // The places run on under the title and the search (docs/LOOK.md, "The top is the page's").
        underTop(height = (titleHeight() + SEARCH_ROW).px, bar = { placesBar() }) { room -> placesPage(room) }
    }

    private fun Div.placesBar() {
        val palette = theme.palette
        div {
            row(); itemsCenter(); h(HEADER.px); px(12.px); gap(6.px); flexNone(); awayWhileTyping()
            // The page holds the units and the scene's choices too.
            topHeading(back = { button("places-back", AppIcons.Back, "Back") { model.back() } }) { text("Places and settings") { ellipsis() } }
        }
        div {
            px(12.px); pb(8.px); flexNone()
            // Without a place yet, looking for one is all there is to do here.
            searchPill(model.query, "Search places", "place-search", field = { if (model.places.isEmpty()) autoFocus() }) { model.search(it) }
        }
    }

    private fun Div.placesPage(room: Px) {
        val palette = theme.palette
        val results = model.results
        div {
            id("places-page"); col(); flex1(); minH(0.px); overflowYScroll(); pt(room); pb(24.px); scrollPadding(top = room)
            when {
                // The rows' own height and sides, so that the list is where the places will be.
                model.query.isNotBlank() && results == null -> loadingRows("Searching") { mx(8.px); px(16.px); h(60.px) }
                model.searchFailed -> text("No connection. Searching needs the internet.") { color(palette.textMuted); px(24.px); py(12.px) }
                results != null && results.isEmpty() -> div { pt(48.px); noMatch("place") }
                results != null -> for (found in results) {
                    div {
                        id("result-${found.id}"); col(); justifyCenter(); mx(8.px); px(16.px); h(60.px); cursorPointer(); drop(Color.Transparent, 14f)
                        label("${found.name}, ${found.region}")
                        active { bg(palette.surfacePressed) }
                        onClick { model.add(found) }
                        text(found.name) { size(16.px) }
                        if (found.region.isNotEmpty()) text(found.region) { size(13.px); color(palette.textMuted) }
                    }
                }
                else -> savedPlaces()
            }
        }
    }

    private fun Div.savedPlaces() {
        val palette = theme.palette
        if (model.canLocate && model.here == null) {
            div {
                id("use-location-row"); row(); itemsCenter(); gap(12.px); mx(CARD_EDGE.px); mb(CARD_GAP.px); px(16.px); py(8.px); minH(64.px); cursorPointer(); drop(palette.surface, 18f)
                active { bg(palette.surfacePressed) }
                onClick { model.useLocation() }
                icon(WeatherIcons.Pin) { size(22.px); stroke(1.8f); color(palette.accent) }
                div {
                    col(); flex1()
                    text(if (model.locating) "Finding you…" else "Use my location") { size(16.px) }
                    val why = when {
                        model.location == PermissionState.DeniedForGood -> "Allow the location in the settings"
                        model.locateFailed && !model.locating -> LOCATION_NOT_FOUND
                        else -> "The weather where you are"
                    }
                    text(why) { size(13.px); color(palette.textMuted) }
                }
            }
        }
        for (place in model.shown) placeRow(place)
        if (model.shown.isEmpty()) {
            div { emptyPage("No places yet.", "Find a town by its name to add it.", fills = false) }
        }
        unitsSection()
    }

    /** The units the weather is written in: one row of choices each for temperature, wind and rain. */
    private fun Div.unitsSection() {
        val palette = theme.palette
        val now = units
        div {
            id("units"); col(); gap(14.px); mx(CARD_EDGE.px); mt(16.px); p(16.px); drop(palette.surface, 18f)
            text("Units") { size(13.px); weight(FontWeight.Medium); color(palette.textMuted) }
            unitRow("Temperature", TemperatureUnit.entries, now.temperature, { it.label }) { model.useUnits(now.copy(temperature = it)) }
            unitRow("Wind", WindUnit.entries, now.wind, { it.label }) { model.useUnits(now.copy(wind = it)) }
            unitRow("Rain and snow", PrecipitationUnit.entries, now.precipitation, { it.label }) { model.useUnits(now.copy(precipitation = it)) }
        }
        div {
            id("scene-effect"); col(); gap(14.px); mx(CARD_EDGE.px); mt(CARD_GAP.px); p(16.px); drop(palette.surface, 18f)
            text("Scene") { size(13.px); weight(FontWeight.Medium); color(palette.textMuted) }
            choices("Weather", SceneEffect.entries, model.sceneEffect, "effect", { it.label }) { model.sceneEffect = it }
            choices("Person", listOf(null) + ScenePerson.entries, model.scenePerson, "person", { it?.label ?: "By place" }) { model.usePerson(it) }
        }
        noticesSection()
    }

    /**
     * The weather's notifications, each turned on by itself and all off until then: the day's
     * weather with its hour, a word before rain, and the warnings. Only where something looks at
     * the weather while the app is closed ([WeatherModel.canNotify]).
     */
    private fun Div.noticesSection() {
        if (!model.canNotify) return
        val palette = theme.palette
        val now = model.notices
        val place = model.place
        div {
            id("notices"); col(); mx(12.px); mt(12.px); py(16.px); drop(palette.surface, 18f)
            text("Notifications") { size(13.px); weight(FontWeight.Medium); color(palette.textMuted); px(16.px); pb(6.px) }
            switchItem("The day's weather", now.summary, detail = "Once a day: now, the low and the high, and when rain is likely", style = { id("notice-summary") }) {
                turn(now.copy(summary = it))
            }
            // Always there, pale while the day's weather is off: a row that came and went moved the
            // switches away under the finger that had just turned one.
            div {
                id("notice-summary-time"); row(); itemsCenter(); gap(8.px); px(16.px); minH(48.px)
                role(Role.Button); label("The day's weather comes from ${now.summaryClock}. Change the time")
                enabled(now.summary); whenDisabled { opacity(0.45f) }
                cursorPointer()
                active { bg(palette.surfacePressed) }
                onClick {
                    pickingPart = TimePart.Hours
                    pickingAt = now.summaryAt
                }
                text("From") { flex1(); size(15.px) }
                text(now.summaryClock) { size(15.px); color(if (now.summary) palette.accent else palette.textMuted); weight(FontWeight.Medium) }
            }
            switchItem("Rain soon", now.rain, detail = "A word before rain or snow begins, by day", style = { id("notice-rain") }) {
                turn(now.copy(rain = it))
            }
            // Said before somebody waits for warnings that no service sends for the place.
            val covered = place == null || model.warningService.covers(place)
            val warned = if (covered) "A weather service's warning when it is new; a yellow one waits for the morning"
            else "None for ${place?.name}: the warnings are GeoSphere Austria's, for places in Austria"
            switchItem("Warnings", now.warnings, detail = warned, style = { id("notice-warnings") }) {
                turn(now.copy(warnings = it))
            }
            val access = notifications
            if (access != null && now.any && (access.access == Access.Denied || access.access == Access.DeniedForGood)) {
                div {
                    id("notices-allow"); row(); itemsCenter(); gap(8.px); pl(16.px); pr(8.px); pt(8.px)
                    text("The phone does not let the weather show notifications yet.") { flex1(); minW(0.px); size(14.px); color(palette.danger) }
                    button(if (access.access == Access.DeniedForGood) "Settings" else "Allow", ButtonVariant.Ghost) { id("notices-allow-button"); onClick { access.request() } }
                }
            }
            if (place != null) {
                // What they cost is said of those that are on; nothing is looked up for none.
                val looks = when {
                    !now.any -> ""
                    now.watches -> " For them the weather is looked up about once an hour while the app is closed."
                    else -> " For it the weather is looked up once a day while the app is closed."
                }
                text("About ${place.name}, the place the app shows.$looks") {
                    size(13.px); color(palette.textMuted); px(16.px); pt(10.px)
                }
            }
        }
    }

    // Turning one on is the moment to ask the phone for notifications: the user just said what
    // for. Turning one off, or on where the phone lets the app already, needs no question.
    private fun turn(choices: NoticeChoices) {
        val now = model.notices
        val more = choices.summary && !now.summary || choices.rain && !now.rain || choices.warnings && !now.warnings
        val access = notifications
        if (access == null || access.allowed || !more) {
            model.useNotices(choices)
            return
        }
        // Refused: the choice is kept, and the line under the switches says what is missing.
        access.request { model.useNotices(choices) }
    }

    /** The hour the day's weather comes from, on a dial. */
    private fun Div.summaryTimeDialog() {
        val at = pickingAt
        dialog(at != null, onClose = { pickingAt = null }, title = "The day's weather from") {
            id("notice-time-dialog")
            val shown = at ?: model.notices.summaryAt
            timePicker(shown / 60, shown % 60, pickingPart, onPartChange = { pickingPart = it }, dialSize = 240.px, style = { selfCenter() }) { h, m ->
                pickingAt = h * 60 + m
            }
            div {
                row(); justifyEnd(); gap(8.px)
                button("Cancel", ButtonVariant.Ghost) { id("notice-time-cancel"); onClick { pickingAt = null } }
                button("Done", ButtonVariant.Primary) {
                    id("notice-time-done")
                    onClick {
                        pickingAt?.let { model.useNotices(model.notices.copy(summaryAt = it)) }
                        pickingAt = null
                    }
                }
            }
        }
    }

    /** What is chosen of [options] in the scene, as buttons under a [title] that go on in the next line where there is no more room. */
    private fun <T> Div.choices(title: String, options: List<T>, chosen: T, key: String, label: (T) -> String, pick: (T) -> Unit) {
        val palette = theme.palette
        div {
            col(); gap(8.px)
            text(title) { size(15.px) }
            div {
                // Three to a line, all of one width: five or six choices fill their lines
                // instead of leaving one alone on the last.
                gridCols(3); gap(8.px)
                for (option in options) {
                    val on = option == chosen
                    div {
                        id("$key-${option ?: "none"}"); h(36.px); px(8.px); minW(0.px); row(); center(); roundedFull(); cursorPointer()
                        role(Role.Button); label("$title in the scene: ${label(option)}")
                        bg(if (on) palette.accent else palette.surfacePressed)
                        active { opacity(0.85f) }
                        onClick { pick(option) }
                        text(label(option)) { size(14.px); color(if (on) palette.onAccent else palette.text); ellipsis() }
                    }
                }
            }
        }
    }

    private fun <U : Enum<U>> Div.unitRow(title: String, options: List<U>, chosen: U, label: (U) -> String, pick: (U) -> Unit) {
        val palette = theme.palette
        div {
            row(); itemsCenter(); gap(8.px)
            text(title) { flex1(); size(15.px) }
            // One control with a part for each unit, not single pills side by side: one of
            // them is chosen, and the trough they share says so.
            div {
                row(); p(3.px); roundedFull(); bg(palette.surfacePressed); flexNone()
                for (option in options) {
                    val on = option == chosen
                    div {
                        id("unit-${option.name}"); h(32.px); minW(44.px); px(10.px); row(); center(); roundedFull(); cursorPointer(); flexNone()
                        role(Role.RadioButton); checked(on); label("$title in ${label(option)}")
                        if (on) bg(palette.accent)
                        active { opacity(0.85f) }
                        onClick { pick(option) }
                        text(label(option)) { size(14.px); color(if (on) palette.onAccent else palette.text) }
                    }
                }
            }
        }
    }

    private fun Div.placeRow(place: Place) {
        val palette = theme.palette
        val forecast = model.forecasts[place.id]
        val picked = place.id == model.place?.id
        div {
            id("place-${place.id}"); row(); itemsCenter(); gap(12.px); mx(CARD_EDGE.px); mb(CARD_GAP.px); pl(16.px); pr(4.px); h(76.px); cursorPointer()
            drop(if (picked) palette.accent.withAlpha(0.12f) else palette.surface, 18f)
            active { bg(palette.surfacePressed) }
            label(place.name)
            onClick { model.select(place) }
            div {
                col(); flex1(); minW(0.px); gap(2.px)
                div {
                    row(); itemsCenter(); gap(4.px)
                    if (place.here) icon(WeatherIcons.Pin) { size(16.px); stroke(1.8f); color(palette.textMuted) }
                    text(place.name) { size(17.px) }
                }
                val under = forecast?.now?.kind?.label ?: place.region
                text(under) { size(13.px); color(palette.textMuted) }
            }
            if (forecast != null) {
                weatherIcon(forecast.now.kind, forecast.now.day, 28.px, palette.textMuted)
                text(units.degrees(forecast.now.temperature)) { size(26.px); weight(FontWeight.Light); w(56.px); textEnd(); flexNone() }
            }
            if (!place.here) {
                button("remove-${place.id}", AppIcons.Close, "Remove ${place.name}") { model.remove(place) }
            } else {
                div { w(44.px); flexNone() }
            }
        }
    }

    private fun Div.button(key: String, path: String, name: String, onTap: () -> Unit) {
        val palette = theme.palette
        div {
            id(key); size(44.px); row(); center(); roundedFull(); cursorPointer(); flexNone()
            label(name)
            active { bg(palette.surfacePressed) }
            onClick { onTap() }
            icon(path) { size(22.px); stroke(1.8f); color(palette.text) }
        }
    }

    private fun Div.pill(key: String, title: String, filled: Boolean, onTap: () -> Unit) {
        val palette = theme.palette
        div {
            id(key); row(); center(); h(48.px); px(24.px); cursorPointer(); minW(220.px)
            drop(if (filled) palette.accent else palette.surface, 16f)
            active { opacity(0.85f) }
            onClick { onTap() }
            text(title) { color(if (filled) palette.onAccent else palette.text); weight(FontWeight.Medium) }
        }
    }

    private companion object {
        /** How far a finger moves sideways before it is a swipe to the next place. */
        const val SWIPE = 60f
    }
}

/**
 * A soft line through [values], one at the middle of each column, [column] wide, with a dot on
 * each: the temperatures of the hours, highest at the top.
 */
private fun PaintScope.sparkline(values: FloatArray, column: Float) {
    if (values.isEmpty()) return
    val lo = values.min()
    val hi = values.max()
    val span = (hi - lo).coerceAtLeast(1f)
    val top = 6f
    val bottom = height - 6f
    fun x(i: Int) = column * (i + 0.5f)
    fun y(i: Int) = bottom - (values[i] - lo) / span * (bottom - top)
    val line = Path().moveTo(x(0), y(0))
    // A curve through every point (Catmull-Rom as cubic Béziers), so it bends without corners.
    for (i in 0 until values.size - 1) {
        val p0 = (i - 1).coerceAtLeast(0)
        val p3 = (i + 2).coerceAtMost(values.size - 1)
        line.cubicTo(
            x(i) + (x(i + 1) - x(p0)) / 6f, y(i) + (y(i + 1) - y(p0)) / 6f,
            x(i + 1) - (x(p3) - x(i)) / 6f, y(i + 1) - (y(p3) - y(i)) / 6f,
            x(i + 1), y(i + 1),
        )
    }
    path(line, stroke = Color.White.withAlpha(0.7f), strokeWidth = 1.5f)
    for (i in values.indices) {
        quad(Rect(x(i) - 3f, y(i) - 3f, 6f, 6f), Color.White, radius = 3f)
    }
}
