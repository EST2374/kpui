package dev.kpui.examples.apps

import dev.kpui.*
import dev.kpui.desktop.HeadlessWindow
import dev.kpui.examples.apps.weather.Conditions
import dev.kpui.examples.apps.weather.Day
import dev.kpui.examples.apps.weather.Forecast
import dev.kpui.examples.apps.weather.Hour
import dev.kpui.examples.apps.weather.NoticeChoices
import dev.kpui.examples.apps.weather.NoticePlanner
import dev.kpui.examples.apps.weather.Place
import dev.kpui.examples.apps.weather.RainStep
import dev.kpui.examples.apps.weather.SampleWarnings
import dev.kpui.examples.apps.weather.SampleWeather
import dev.kpui.examples.apps.weather.WarningKind
import dev.kpui.examples.apps.weather.WarningLevel
import dev.kpui.examples.apps.weather.WeatherKind
import dev.kpui.examples.apps.weather.WeatherModel
import dev.kpui.examples.apps.weather.WeatherNotices
import dev.kpui.examples.apps.weather.WeatherUnits
import dev.kpui.examples.apps.weather.WeatherView
import dev.kpui.examples.apps.weather.WeatherWarning
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * The weather's notifications (W5 of APPS-ROADMAP.md): what they say, when one is due and that
 * none comes twice, and the switches on the places' page.
 */
class WeatherNoticesTest {
    private var host: HeadlessWindow? = null

    // Vienna in winter, an hour ahead of UTC, as the phone is.
    private val zone = 3_600
    private val vienna = Place("Vienna", "Austria", 48.21, 16.37)

    // Midnight in Vienna on Monday, 7 December 2026.
    private val midnight = (SampleDates.DEC_6_2026_NOON + zone * 1000L).let { it - it.mod(24 * HOUR) } + 24 * HOUR - zone * 1000L

    private fun at(hour: Int, minute: Int = 0, day: Int = 0): Long = midnight + day * 24 * HOUR + hour * HOUR + minute * 60_000L

    @AfterTest
    fun close() {
        host?.dispose()
    }

    /** A day of 1° to 9°, partly cloudy, as fetched at [fetched]; [wet] are the quarters of an hour from then on in which it rains, in mm. */
    private fun forecast(fetched: Long, wet: Map<Int, Double> = emptyMap(), rainAt: Int? = null): Forecast {
        val day = midnight + (fetched - midnight).floorDiv(24 * HOUR) * 24 * HOUR
        val first = fetched - fetched.mod(QUARTER)
        return Forecast(
            fetched, zone,
            Conditions(fetched, 4.0, 2.0, 80, 10.0, 0.0, WeatherKind.PartlyCloudy, day = true),
            hours = (0 until 48).map { Hour(day + it * HOUR, 4.0, WeatherKind.PartlyCloudy, if (it == rainAt) 70 else 10, day = it % 24 in 8..16) },
            days = (0 until 3).map { Day(day + it * 24 * HOUR, WeatherKind.PartlyCloudy, 9.0, 1.0, if (rainAt != null) 70 else 10, day + 8 * HOUR, day + 16 * HOUR, 1.0) },
            quarters = (0 until 12).map { RainStep(first + it * QUARTER, wet[it] ?: 0.0, snow = false) },
        )
    }

    private fun due(
        choices: NoticeChoices,
        settings: SettingsStore,
        now: Long,
        forecast: Forecast? = forecast(now),
        warnings: List<WeatherWarning> = emptyList(),
    ) = WeatherNotices.due(choices, vienna, forecast, warnings, WeatherUnits(), settings, now, zone)

    @Test
    fun theChoicesAreKeptAndNothingIsOnUntilSomebodyTurnsItOn() {
        val settings = SettingsStore.inMemory()
        assertEquals(NoticeChoices(), WeatherNotices.choices(settings))
        assertFalse(NoticeChoices().any)
        val chosen = NoticeChoices(summary = true, summaryAt = 6 * 60 + 30, rain = true, warnings = false)
        WeatherNotices.keep(settings, chosen)
        assertEquals(chosen, WeatherNotices.choices(settings))
        assertEquals("6:30", chosen.summaryClock)
        // What nobody can read is what nobody chose.
        assertEquals(NoticeChoices(), NoticeChoices.read("true\t9999"))
        assertEquals(7 * 60, NoticeChoices.read("true\t9999\tfalse\tfalse").summaryAt)
    }

    @Test
    fun theDaysWeatherComesOnceADayFromItsHour() {
        val settings = SettingsStore.inMemory()
        val choices = NoticeChoices(summary = true)
        assertEquals(emptyList(), due(choices, settings, at(6, 59)).post, "before its hour")
        assertEquals(60_000L, WeatherNotices.untilSummary(choices, settings, at(6, 59), zone))

        val told = due(choices, settings, at(7, 10), forecast(at(7, 5), rainAt = 15)).post.single()
        assertEquals(WeatherNotices.SUMMARY, told.id)
        assertEquals(WeatherNotices.summaryChannel, told.channel)
        assertEquals("Vienna: 4°, partly cloudy", told.title)
        assertEquals("Today 1° to 9°. Rain likely around 15:00.", told.text)

        assertEquals(emptyList(), due(choices, settings, at(8)).post, "not twice a day")
        assertEquals(23 * HOUR, WeatherNotices.untilSummary(choices, settings, at(8), zone), "until tomorrow's hour")
        assertEquals("Today 1° to 9°. No rain in sight.", due(choices, settings, at(7, 30, day = 1)).post.single().text, "the next day")
    }

    @Test
    fun theDaysWeatherWaitsForAForecastAndIsNoNewsAfterFourHours() {
        val settings = SettingsStore.inMemory()
        val choices = NoticeChoices(summary = true)
        // No network in the morning: yesterday evening's forecast says nothing about now.
        assertEquals(emptyList(), due(choices, settings, at(7, 5), forecast(at(7, 5) - 10 * HOUR)).post)
        assertEquals(emptyList(), due(choices, settings, at(7, 5), forecast = null).post)
        assertEquals(0L, WeatherNotices.untilSummary(choices, settings, at(7, 5), zone), "still to tell")
        assertEquals(1, due(choices, settings, at(9, 40)).post.size, "told once the forecast is there")

        val late = SettingsStore.inMemory()
        assertEquals(emptyList(), due(choices, late, at(11)).post, "four hours on it is no news")
        assertEquals(20 * HOUR, WeatherNotices.untilSummary(choices, late, at(11), zone))
    }

    @Test
    fun anHourLateInTheEveningReachesOverMidnight() {
        val settings = SettingsStore.inMemory()
        val choices = NoticeChoices(summary = true, summaryAt = 22 * 60 + 30)
        assertEquals(emptyList(), due(choices, settings, at(22)).post)
        assertEquals(1, due(choices, settings, at(0, 20, day = 1)).post.size, "twenty past midnight is still that evening")
        assertEquals(emptyList(), due(choices, settings, at(1, 0, day = 1)).post)
        assertEquals(1, due(choices, settings, at(22, 45, day = 1)).post.size, "the next evening")
    }

    @Test
    fun rainIsToldBeforeItBeginsAndOncePerRain() {
        val settings = SettingsStore.inMemory()
        val choices = NoticeChoices(rain = true)
        assertEquals(emptyList(), due(choices, settings, at(15)).post, "a dry afternoon")

        // Rain from the fourth quarter of an hour on, for two of them.
        val wet = forecast(at(15), wet = mapOf(3 to 0.4, 4 to 0.6))
        val told = due(choices, settings, at(15), wet).post.single()
        assertEquals(WeatherNotices.RAIN, told.id)
        assertEquals(WeatherNotices.rainChannel, told.channel)
        assertEquals("Rain from around 15:45", told.title)
        assertEquals("Vienna: in about 45 minutes, until around 16:15.", told.text)

        assertEquals(emptyList(), due(choices, settings, at(15, 20), wet).post, "not again as it comes nearer")
        assertEquals(emptyList(), due(choices, settings, at(15, 50), wet).post, "nor while it rains")
        // The next two hours are dry: the notification is over, and the next rain is news again.
        val after = due(choices, settings, at(17), forecast(at(17)))
        assertEquals(listOf(WeatherNotices.RAIN), after.cancel)
        assertEquals(emptyList(), after.post)
        assertEquals("Rain from around 17:30", due(choices, settings, at(17, 10), forecast(at(17, 10), wet = mapOf(2 to 1.0))).post.single().title)
    }

    @Test
    fun anotherPlaceShownBeginsAnew() {
        val settings = SettingsStore.inMemory()
        val choices = NoticeChoices(rain = true)
        val wet = forecast(at(15), wet = mapOf(3 to 0.4, 4 to 0.6))
        assertEquals("Rain from around 15:45", due(choices, settings, at(15), wet).post.single().title)

        // The app shows Graz now, where the same rain comes: what was told was about Vienna.
        val graz = Place("Graz", "Austria", 47.07, 15.44)
        val there = WeatherNotices.due(choices, graz, wet, emptyList(), WeatherUnits(), settings, at(15, 5), zone)
        assertEquals(listOf(WeatherNotices.RAIN), there.cancel, "Vienna's leaves the screen")
        assertEquals("Graz: in about 45 minutes, until around 16:15.", there.post.single().text)
        assertEquals(emptyList(), WeatherNotices.due(choices, graz, wet, emptyList(), WeatherUnits(), settings, at(15, 10), zone).post)
    }

    @Test
    fun rainThatFallsAlreadyAFewDropsAndTheNightAreNotTold() {
        val choices = NoticeChoices(rain = true)
        // Whoever looks out of the window knows; and the shower after it is the same rain.
        val raining = SettingsStore.inMemory()
        assertEquals(emptyList(), due(choices, raining, at(15), forecast(at(15), wet = mapOf(0 to 0.5, 1 to 0.5))).post)
        assertEquals(emptyList(), due(choices, raining, at(15, 35), forecast(at(15, 35), wet = mapOf(3 to 0.5, 4 to 0.5))).post)

        assertEquals(emptyList(), due(choices, SettingsStore.inMemory(), at(15), forecast(at(15), wet = mapOf(3 to 0.1))).post, "a tenth of a millimetre in one quarter")

        val night = SettingsStore.inMemory()
        val wet = mapOf(2 to 0.5, 3 to 0.5)
        assertEquals(emptyList(), due(choices, night, at(2), forecast(at(2), wet = wet)).post, "nobody is on the way at two")
        assertFalse(WeatherNotices.worthALook(choices, night, at(2), zone), "so nothing is fetched for it either")
        assertTrue(WeatherNotices.worthALook(choices, night, at(9), zone))
        assertEquals(1, due(choices, night, at(9), forecast(at(9), wet = wet)).post.size)

        // An old forecast's quarters are no reason to send somebody for an umbrella.
        assertEquals(emptyList(), due(choices, SettingsStore.inMemory(), at(15), forecast(at(15) - 2 * HOUR, wet = (0 until 12).associateWith { 0.5 } - 8 - 9)).post)
        // Rain is nothing the day's weather would wake anybody for.
        assertEquals(emptyList(), due(NoticeChoices(summary = true), SettingsStore.inMemory(), at(15), forecast(at(15), wet = wet)).post)
    }

    @Test
    fun aWarningIsToldOnceAndAYellowOneWaitsForTheMorning() {
        val settings = SettingsStore.inMemory()
        val choices = NoticeChoices(warnings = true)
        val storm = WeatherWarning(WarningKind.Wind, WarningLevel.Orange, at(22), at(6, day = 1), "Storm from the west")
        val ice = WeatherWarning(WarningKind.BlackIce, WarningLevel.Yellow, at(4, day = 1), at(9, day = 1), "Black ice")

        // Half past ten at night: the danger is told, the nuisance waits.
        val night = due(choices, settings, at(22, 30), warnings = listOf(storm, ice)).post.single()
        assertEquals(WeatherNotices.warningChannel, night.channel)
        assertEquals("Orange warning: wind", night.title)
        assertEquals("Vienna. Until 6:00 tomorrow.", night.text)
        assertTrue(WeatherNotices.worthALook(choices, settings, at(3), zone), "a warning can come at any hour")
        assertEquals(emptyList(), due(choices, settings, at(23, 30), warnings = listOf(storm, ice)).post, "not twice")

        val morning = due(choices, settings, at(7, 5, day = 1), warnings = listOf(ice))
        assertEquals("Yellow warning: black ice", morning.post.single().title)
        assertEquals("Vienna. Until 9:00 today.", morning.post.single().text)
        assertEquals(listOf(night.id), morning.cancel, "the storm is over, and so is its notification")

        // The ice gets worse: that is a new warning.
        val worse = ice.copy(level = WarningLevel.Red)
        assertEquals("Red warning: black ice", due(choices, settings, at(8, day = 1), warnings = listOf(worse)).post.single().title)
        assertEquals(2, due(choices, settings, at(10, day = 1)).cancel.size, "both of the ice are over")
        assertEquals(emptyList(), due(NoticeChoices(rain = true), SettingsStore.inMemory(), at(12), warnings = listOf(storm)).post, "not unless warnings are wanted")
    }

    @Test
    fun whatIsTurnedOffLeavesTheScreenAndBeginsAnew() {
        val settings = SettingsStore.inMemory()
        val all = NoticeChoices(summary = true, rain = true, warnings = true)
        val storm = WeatherWarning(WarningKind.Wind, WarningLevel.Orange, at(6), at(20), "Storm")
        val first = due(all, settings, at(7, 5), forecast(at(7, 5), wet = mapOf(3 to 0.5, 4 to 0.5)), listOf(storm)).post
        assertEquals(3, first.size)
        assertEquals(emptyList(), due(all, settings, at(7, 6), forecast(at(7, 5), wet = mapOf(3 to 0.5, 4 to 0.5)), listOf(storm)).post)

        assertEquals(first.map { it.id }.toSet(), WeatherNotices.turnedOff(all, NoticeChoices(), settings).toSet())
        assertEquals(3, due(all, settings, at(7, 8), forecast(at(7, 5), wet = mapOf(3 to 0.5, 4 to 0.5)), listOf(storm)).post.size, "turned on again, all is news")
        assertEquals(listOf(WeatherNotices.RAIN), WeatherNotices.turnedOff(all, all.copy(rain = false), settings), "one kind alone")
    }

    // -----------------------------------------------------------------------------------------
    // The model and the page
    // -----------------------------------------------------------------------------------------

    private class Planned : NoticePlanner {
        val plans = ArrayList<NoticeChoices>()
        val gone = ArrayList<String>()
        override fun plan(choices: NoticeChoices, gone: List<String>) {
            plans += choices
            this.gone += gone
        }
    }

    /** The app on the places' page, in Vienna; [allowed] is what the phone says about notifications, `null` where nobody asks. */
    private fun open(planner: NoticePlanner?, settings: SettingsStore = SettingsStore.inMemory(), allowed: PermissionState? = null, onAsk: PermissionState = PermissionState.Granted): Triple<HeadlessWindow, WeatherModel, AccessModel?> {
        var now = at(7, 5)
        lateinit var window: HeadlessWindow
        var state = allowed
        val asker = object : PlatformAsker {
            override suspend fun <A> ask(request: PlatformRequest<A>): A = window.window.ask(request)
            override suspend fun openSettings() {}
        }
        val access = if (allowed == null) null else AccessModel(Need(listOf(POST)), asker)
        val model = WeatherModel(SampleWeather { now }, settings, clock = { now }, warningService = SampleWarnings { now }, planner = planner)
        window = HeadlessWindow(390, 1500, clock = VirtualClock()) { WeatherView(model, animate = false, notifications = access) }
        window.answerRequests = { request ->
            if (request is PermissionRequest) {
                if (request.ask) state = onAsk
                PermissionAnswer(request.permissions.associateWith { state ?: PermissionState.Granted })
            } else {
                request.fallback
            }
        }
        host = window
        model.add(SampleWeather.PLACES[0])
        model.openPlaces()
        access?.check()
        window.advance(Nav.SLIDE_MILLIS.toLong())
        window.settle()
        return Triple(window, model, access)
    }

    @Test
    fun thePlacesPageTurnsTheNotificationsOnOneByOne() {
        val planner = Planned()
        val settings = SettingsStore.inMemory()
        val (window, model) = open(planner, settings)
        assertTrue(window.shows("Notifications"))
        assertFalse(model.notices.any, "nothing is on before somebody asks for it")
        assertFalse(window.shows("while the app is closed"), "and nothing is looked up for none")
        // The hour's row is there, so that nothing moves when a switch is turned, but it is pale
        // and opens nothing while the day's weather is off.
        val before = window.boundsOf("notice-rain")
        window.click("notice-summary-time")
        assertFalse(window.shows("The day's weather from"))

        window.clickText("The day's weather")
        assertEquals(NoticeChoices(summary = true), model.notices)
        assertEquals(NoticeChoices(summary = true), planner.plans.last())
        assertTrue(window.shows("7:00"))
        assertTrue(window.shows("once a day while the app is closed"))
        assertEquals(before, window.boundsOf("notice-rain"), "the switches stay where they were")

        window.clickText("Rain soon")
        assertTrue(window.shows("about once an hour while the app is closed"), "what it costs is said")
        assertEquals(NoticeChoices(summary = true, rain = true), WeatherNotices.choices(settings), "and kept")

        // The model tells what is due once, from the forecast it holds.
        val due = model.noticesDue(zone)
        assertEquals(listOf(WeatherNotices.SUMMARY), due.post.map { it.id })
        assertTrue(due.post.single().title.startsWith("Vienna: "), due.post.single().title)
        assertEquals(emptyList(), model.noticesDue(zone).post)

        window.clickText("The day's weather")
        assertEquals(listOf(WeatherNotices.SUMMARY), planner.gone, "turned off, it leaves the screen")
        assertFalse(model.notices.summary)

        // A notification was tapped while the app stood on this page: it shows the weather.
        model.showWeather()
        window.settle()
        assertFalse(window.shows("Notifications"))
    }

    @Test
    fun theHourOfTheDaysWeatherIsChosenOnADial() {
        val planner = Planned()
        val (window, model) = open(planner)
        window.clickText("The day's weather")
        window.click("notice-summary-time")
        window.settle()
        assertTrue(window.shows("The day's weather from"))
        // Up on the hours: an hour later.
        raiseHours(window)
        window.clickText("Done")
        window.settle()
        assertEquals(8 * 60, model.notices.summaryAt)
        assertEquals(8 * 60, planner.plans.last().summaryAt, "the look is planned for the new hour")
        assertTrue(window.shows("8:00"))

        window.click("notice-summary-time")
        window.settle()
        raiseHours(window)
        window.clickText("Cancel")
        window.settle()
        assertEquals(8 * 60, model.notices.summaryAt, "a dial closed without Done changes nothing")
    }

    // The dial's hours, as a screen reader raises them: an hour later.
    private fun raiseHours(window: HeadlessWindow) {
        val hours = window.semantics().nodes.first { it.role == Role.Slider }
        assertTrue(window.window.performAccessibilityAction(hours.id, AccessibilityAction.Increment))
    }

    @Test
    fun withoutSomethingThatLooksInTheBackgroundThereAreNoNotificationsToOffer() {
        val (window, model) = open(planner = null)
        assertFalse(model.canNotify)
        assertTrue(window.shows("Units"))
        assertFalse(window.shows("Notifications"))
    }

    @Test
    fun thePhoneIsAskedWhenTheFirstOneIsTurnedOnAndARefusalIsSaid() {
        // Allowed when asked: the switch asks and turns.
        val planner = Planned()
        val (window, model, access) = open(planner, allowed = PermissionState.Denied)
        assertEquals(Access.Denied, access!!.access)
        assertFalse(window.shows("The phone does not let the weather show notifications yet."), "nothing to say while none is wanted")
        window.clickText("Rain soon")
        window.settle()
        assertEquals(Access.Granted, access.access)
        assertTrue(model.notices.rain)
        assertFalse(window.shows("The phone does not let the weather show notifications yet."))
        host?.dispose()

        // Refused: the choice is kept, and the page says what is missing, with a way to it.
        val (refused, second, denied) = open(Planned(), allowed = PermissionState.Denied, onAsk = PermissionState.DeniedForGood)
        refused.clickText("Rain soon")
        refused.settle()
        assertTrue(second.notices.rain)
        assertEquals(Access.DeniedForGood, denied!!.access)
        assertTrue(refused.shows("The phone does not let the weather show notifications yet."))
        assertTrue(refused.shows("Settings"))
    }

    private companion object {
        const val HOUR = 3_600_000L
        const val QUARTER = 900_000L
        const val POST = "android.permission.POST_NOTIFICATIONS"
    }
}
