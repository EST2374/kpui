package dev.kpui.examples.desktop

import dev.kpui.*
import dev.kpui.examples.apps.PlatformAsker
import dev.kpui.examples.apps.SampleDates
import dev.kpui.examples.apps.calculator.CalculatorModel
import dev.kpui.examples.apps.calculator.CalculatorView
import dev.kpui.examples.apps.calculator.NumberSymbols
import dev.kpui.examples.apps.calculator.calculatorSkins
import dev.kpui.examples.apps.calculator.calculatorThemes
import dev.kpui.examples.apps.calendar.CalendarModel
import dev.kpui.examples.apps.calendar.CalendarView
import dev.kpui.examples.apps.calendar.MemoryCalendars
import dev.kpui.examples.apps.calendar.calendarThemes
import dev.kpui.examples.apps.chat.ChatModel
import dev.kpui.examples.apps.chat.ChatView
import dev.kpui.examples.apps.chat.chatThemes
import dev.kpui.examples.apps.clock.SetClockTime
import dev.kpui.examples.apps.launcher.AppCatalog
import dev.kpui.examples.apps.launcher.LauncherApp
import dev.kpui.examples.apps.launcher.LauncherClock
import dev.kpui.examples.apps.launcher.LauncherModel
import dev.kpui.examples.apps.launcher.LauncherView
import dev.kpui.examples.apps.launcher.MemoryStore
import dev.kpui.examples.apps.launcher.SampleCatalog
import dev.kpui.examples.apps.notes.NotesModel
import dev.kpui.examples.apps.notes.NotesView
import dev.kpui.examples.apps.notes.notesThemes
import dev.kpui.examples.apps.weather.SampleWeather
import dev.kpui.examples.apps.weather.WeatherModel
import dev.kpui.examples.apps.weather.WeatherView
import dev.kpui.examples.apps.weather.weatherThemes
import kotlinx.coroutines.Dispatchers

/**
 * A phone that is only a view: the launcher with its made-up apps, of which [apps] can be opened,
 * by their label. On a real phone the system brings an app in front; here it grows out of its icon.
 */
private class Handset(private val apps: Map<String, View>) : View() {
    private var open: View? by state(null)
    private var from = Rect(0f, 0f, 0f, 0f)
    private var closing by state(false)

    val model = LauncherModel(
        object : AppCatalog by SampleCatalog() {
            override fun launch(app: LauncherApp, from: Rect?) {
                closing = false
                this@Handset.from = from ?: Rect(160f, 400f, 64f, 64f)
                open = apps[app.label] ?: error("${app.label} is not among the apps of the film")
            }
        },
        LauncherClock { "09:41" to "Wednesday, 2 December" },
        store = MemoryStore(HOME),
    )
    private val launcher = LauncherView(model)

    /** Back to the home screen, as the system's gesture does it. */
    fun home() {
        closing = true
        model.leave()
        model.closeDrawer()
        model.closeFolder()
        launch {
            kotlinx.coroutines.delay(LEAVE.toLong())
            open = null
            closing = false
        }
    }

    override fun render(): Element = div {
        sizeFull(); overflowHidden()
        child(launcher)
        val app = open ?: return@div
        val size = windowSize()
        val to = if (closing) 0f else 1f
        val millis = if (closing) LEAVE else OPEN
        fun left(t: Float) = from.x * (1f - t)
        fun top(t: Float) = from.y * (1f - t)
        div {
            id("app"); absolute(); overflowHidden()
            animate(to, millis, Easing.EaseOut, from = 0f) { t ->
                left(left(t).px); top(top(t).px)
                w((from.width + (size.width - from.width) * t).px); h((from.height + (size.height - from.height) * t).px)
                rounded((20f * (1f - t)).px); opacity((t * 4f).coerceAtMost(1f))
            }
            div {
                absolute(); w(size.width.px); h(size.height.px)
                animate(to, millis, Easing.EaseOut, from = 0f) { t -> left((-left(t) * 0.6f).px); top((-top(t) * 0.6f).px) }
                child(app)
            }
        }
    }

    private companion object {
        const val OPEN = 340
        const val LEAVE = 260

        /** The home screen: a page of the sample apps with a folder among them. */
        const val HOME = "kpui-launcher 2\ndock sample.phone sample.messages sample.browser sample.camera sample.music\n" +
            "page - - - - - - - - sample.mail folder:1 sample.maps sample.calculator sample.weather sample.gallery sample.clock sample.settings\n" +
            "folder folder:1 n:Day%20to%20day sample.calendar sample.notes sample.files sample.wallet sample.recorder\n"
    }
}

/** What the phone's apps need, all of it made up. */
private fun handset(): Handset {
    // 9:41 in Vienna on that Wednesday, as the launcher's clock and the calendar say.
    val now = SampleDates.DEC_6_2026_NOON - 4 * 86_400_000L - (3 * 60 + 19) * 60_000L
    val today = CalendarDate(2026, 12, 2).epochDay
    val calendar = CalendarModel(
        MemoryCalendars.sample(today),
        object : PlatformAsker {
            override suspend fun <A> ask(request: PlatformRequest<A>): A = request.fallback
            override suspend fun openSettings() {}
        },
        SetClockTime((today * 1440 + 9 * 60 + 41) * 60_000L),
    )
    calendar.resume()
    val notes = NotesModel(io = Dispatchers.Unconfined).also { it.start() }
    val weather = WeatherModel(SampleWeather { now }, clock = { now })
    weather.resume()
    weather.add(SampleWeather.PLACES[0])
    return Handset(
        mapOf(
            "Calendar" to CalendarView(calendar, calendarThemes(ThemeMode.Light)),
            "Notes" to NotesView(notes, notesThemes(ThemeMode.Light)),
            "Weather" to WeatherView(weather, weatherThemes(ThemeMode.Light)),
            "Calculator" to CalculatorView(CalculatorModel(), calculatorThemes(ThemeMode.Dark), NumberSymbols.English, calculatorSkins()),
        ),
    )
}

/** The launcher and four apps: drawer, search, calendar, folder, notes, weather and a calculator that changes its skin. */
internal fun phoneFilm(): SiteFilm {
    lateinit var phone: Handset
    return SiteFilm(
        "phone", 480, 1000, scale = 1.25f, rate = 60, seconds = 20, poster = 0f, crf = 25 to 42, touch = true,
        view = { handset().also { phone = it } },
    ) {
        val middle = window.width / 2f
        fun home() {
            drag(Point(middle, window.height - 8f), Point(middle, window.height - 190f), 0.16f, felt = false)
            phone.home()
            wait(0.5f)
        }
        wait(0.5f)
        drag(Point(middle, 640f), Point(middle, 300f), 0.18f)
        wait(0.6f)
        tapText("Search apps")
        wait(0.15f)
        type("cal", perSecond = 7f)
        wait(0.4f)
        tapText("Calendar")
        wait(0.9f)
        tapText("List")
        wait(1f)
        home()
        tapText("Day to day")
        wait(0.6f)
        tapText("Notes")
        wait(0.8f)
        tapText("Weekend in Salzburg")
        wait(0.5f)
        // The box before the last of its three points.
        tap(textAt("Rain jacket").let { Point(38f, it.y) })
        wait(0.6f)
        home()
        tapText("Weather")
        wait(0.9f)
        drag(Point(middle, 620f), Point(middle, 330f), 0.2f)
        wait(1f)
        home()
        tapText("Calculator")
        wait(0.6f)
        for (key in listOf("1", "2", "×", "3", "7")) tapText(key)
        wait(0.3f)
        tapId("tools.look")
        wait(0.5f)
        tapText("Pocket")
        wait(0.5f)
        // Beside the sheet, which closes it.
        tap(Point(middle, 110f))
    }
}

/** The messenger with its made-up people: a vote, an answer, a voice message, and seven pictures that two people compare. */
internal fun messengerFilm() = SiteFilm(
    "messenger", 480, 1000, scale = 1.25f, rate = 60, seconds = 15, poster = 11.9f, crf = 25 to 42, touch = true,
    view = { ChatView(ChatModel(), chatThemes(ThemeMode.Dark)) },
) {
    wait(0.5f)
    tapText("Weekend Crew")
    wait(0.8f)
    tapId("option-1")
    wait(0.6f)
    // A message pulled aside is answered.
    val asked = textAt("Perfect, then Friday at mine")
    drag(asked, Point(asked.x + 80f, asked.y), 0.3f, rest = 0.1f)
    wait(0.3f)
    type("Could we make it Saturday?", perSecond = 20f)
    wait(0.2f)
    tapId("send")
    wait(1.1f)
    tapId("back")
    wait(0.4f)
    tapText("Maya Lindqvist")
    wait(0.5f)
    tapId("play")
    wait(1.1f)
    tapId("back")
    wait(0.4f)
    tapText("Jonas Weber")
    wait(0.5f)
    tapId("about-chat")
    wait(0.5f)
    tapText("Private")
    wait(2f)
    tapText("They match")
}

/** One day of the weather's scene, from before sunrise to the night, in a place of the samples. */
internal fun weatherFilm(): SiteFilm {
    // Midnight in Vienna, as the samples' noon is that of Greenwich.
    val midnight = SampleDates.DEC_6_2026_NOON - 4 * 86_400_000L - 13 * 3_600_000L
    var minute = 6.2f * 60
    val clock = { midnight + (minute * 60_000L).toLong() }
    lateinit var weather: WeatherView
    return SiteFilm(
        "weather", 480, 1000, scale = 1.25f, rate = 30, seconds = 12, poster = 7f, crf = 26 to 42, touch = true,
        view = {
            val model = WeatherModel(SampleWeather { clock() }, clock = clock)
            model.resume()
            model.add(SampleWeather.PLACES[0])
            WeatherView(model, weatherThemes(ThemeMode.Light)).also { weather = it }
        },
    ) {
        // The hours at work go by faster than those on the way there and back.
        val day = listOf(0f to minute, 2f to 7.9f * 60, 4.5f to 9f * 60, 6f to 15.5f * 60, 8.5f to 18.2f * 60, 12f to 23.7f * 60)
        during(12f) { t ->
            val hour = (minute / 60).toInt()
            val (from, to) = day.zipWithNext().first { (_, next) -> t * 12f <= next.first + 0.001f }
            minute = from.second + (to.second - from.second) * (t * 12f - from.first) / (to.first - from.first)
            // The temperature of the hour, and the light of the minute.
            if ((minute / 60).toInt() != hour) weather.model.refresh()
            weather.notify()
        }
    }
}
