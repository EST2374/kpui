package dev.kpui.examples.apps

import dev.kpui.*
import dev.kpui.desktop.HeadlessWindow
import dev.kpui.examples.apps.clock.SetClockTime
import dev.kpui.examples.apps.health.HealthCard
import dev.kpui.examples.apps.health.HealthModel
import dev.kpui.examples.apps.health.HealthPlatform
import dev.kpui.examples.apps.health.HealthScreen
import dev.kpui.examples.apps.health.HealthView
import dev.kpui.examples.apps.health.UseEvent
import dev.kpui.examples.apps.health.UseKind
import dev.kpui.examples.apps.health.UsedApp
import dev.kpui.examples.apps.steps.RecordedStepsPlatform
import dev.kpui.examples.apps.steps.StepReading
import dev.kpui.examples.apps.steps.StepsModel
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** kpui Health (W13 of APPS-ROADMAP.md), driven through what it shows. */
class HealthViewTest {
    private val staleReads = ArrayList<StaleRead>()
    private var host: HeadlessWindow? = null

    // Wednesday, 23 December 2026, 14:00 UTC.
    private val today = CalendarDate(2026, 12, 23).epochDay
    private val time = SetClockTime(today * DAY + 14 * HOUR)
    private val settings = SettingsStore.inMemory()

    /** A phone with a record of its own. */
    private class Phone(var allowed: Boolean = true) : HealthPlatform {
        val events = ArrayList<UseEvent>()
        var asked = 0
        val reads = ArrayList<LongRange>()
        override val knowsUse get() = true
        override fun useAllowed() = allowed
        override fun askForUse() { asked++ }
        override suspend fun uses(from: Long, to: Long): List<UseEvent> {
            reads += from..to
            return events.filter { it.at in from until to }
        }
        override suspend fun apps(ids: Set<String>) = mapOf("fox" to UsedApp("Firefox"), "notes" to UsedApp("Notes")).filterKeys { it in ids }

        fun use(from: Long, minutes: Long, app: String) {
            events += UseEvent(from, UseKind.Unlocked)
            events += UseEvent(from, UseKind.Front, app)
            events += UseEvent(from + minutes * 60_000L, UseKind.Dark)
        }
    }

    private val phone = Phone()

    @BeforeTest
    fun checkStaleReads() {
        Kpui.staleReadCheck = { staleReads.add(it) }
    }

    @AfterTest
    fun reset() {
        host?.dispose()
        Kpui.staleReadCheck = null
        assertEquals(emptyList<String>(), staleReads.map { it.message })
    }

    private fun window(model: HealthModel): HeadlessWindow =
        HeadlessWindow(390, 1400, clock = VirtualClock()) { HealthView(model) }.also {
            host = it
            model.resume()
            it.advance(0)
        }

    private fun model(platform: HealthPlatform = phone, steps: StepsModel = StepsModel(settings, time)) = HealthModel(steps, settings, platform)

    private fun HeadlessWindow.slide() = advance(Nav.SLIDE_MILLIS.toLong())

    @Test
    fun theOverviewSaysHowTheDayIs() {
        phone.use(today * DAY - 2 * HOUR, 60, "notes")
        phone.use(today * DAY + 7 * HOUR, 20, "notes")
        phone.use(today * DAY + 9 * HOUR, 65, "fox")
        val model = model()
        model.steps.count(true)
        model.steps.read(StepReading(0, time.millis - HOUR, 1))
        model.steps.read(StepReading(4634, time.millis, 1))
        val window = window(model)
        for (text in listOf("4,634", "of 8,000, 3.2 km", "1 h 25 min", "Unlocked twice, most in Firefox", "8 h 00 min", "Without the phone, 23:00 to 7:00", "0 ml", "of 2 l")) {
            assertTrue(window.shows(text), "'$text'")
        }
        window.click("card-ScreenTime")
        window.slide()
        assertEquals(HealthScreen.ScreenTime, model.nav.top)
        assertTrue(window.shows("1 h 05 min"), "Firefox's")
        window.click("day-before")
        assertTrue(window.shows("Yesterday"))
        assertFalse(window.shows("Firefox"))
        assertTrue(window.shows("Notes"))
        window.click("back")
        window.slide()
        assertTrue(window.shows("Health"))
    }

    @Test
    fun stepsShowWhileWalking() {
        val model = model()
        model.steps.count(true)
        model.steps.read(StepReading(1000, time.millis, 1))
        val window = window(model)
        window.click("card-Steps")
        window.slide()
        for (walked in listOf(1L, 12L, 40L)) {
            time.millis += 5_000
            model.steps.read(StepReading(1000 + walked, time.millis, 1))
            window.advance(0)
            assertTrue(window.shows("$walked"), "$walked on the steps' page")
        }
        window.click("steps-back")
        window.slide()
        time.millis += 5_000
        model.steps.read(StepReading(1057, time.millis, 1))
        window.advance(0)
        assertTrue(window.shows("57"), "on the overview")
    }

    @Test
    fun theScreenTimeWaitsForTheUsersLeave() {
        phone.allowed = false
        phone.use(today * DAY + 9 * HOUR, 65, "fox")
        val model = model()
        val window = window(model)
        assertFalse(window.shows("Night"))
        assertEquals(0, phone.reads.size, "nothing is read without it")
        window.click("card-ScreenTime")
        window.slide()
        window.click("use-allow")
        assertEquals(1, phone.asked)
        // Back from Android's page.
        model.pause()
        phone.allowed = true
        model.resume()
        window.advance(0)
        assertTrue(window.shows("Firefox"))
        window.click("back")
        window.slide()
        assertTrue(window.shows("The first night shows tomorrow."))
        window.click("card-ScreenTime")
        window.slide()
        // And taken away again: what was read before is not shown without it.
        phone.allowed = false
        model.resume()
        window.advance(0)
        assertTrue(window.shows("Open Android's page"))
    }

    /** Shortly after midnight nothing is known of the night yet; by the morning it is. */
    @Test
    fun aNightThatGoesOnIsNotCalledShort() {
        phone.use(today * DAY - 3 * HOUR, 60, "notes")
        val short = "No three hours in a row without the phone last night."
        time.millis = today * DAY + HOUR
        val model = model()
        val window = window(model)
        assertTrue(window.shows("This night shows here in the morning."))
        assertFalse(window.shows(short))
        for (hour in 0..8 step 2) phone.use(today * DAY + hour * HOUR, 30, "fox")
        time.millis = today * DAY + 9 * HOUR
        model.resume()
        window.advance(0)
        assertTrue(window.shows(short))
    }

    @Test
    fun theAppsAddUpToTheDay() {
        phone.use(today * DAY + 9 * HOUR, 30, "fox")
        // Not on the phone any more, and one that was open for a moment.
        phone.use(today * DAY + 10 * HOUR, 12, "gone")
        phone.events += listOf(UseEvent(today * DAY + 11 * HOUR, UseKind.Front, "notes"), UseEvent(today * DAY + 11 * HOUR + 30_000, UseKind.Dark))
        val model = model()
        val window = window(model)
        window.click("card-ScreenTime")
        window.slide()
        assertTrue(window.shows("42 min"))
        assertTrue(window.shows("30 min"))
        assertTrue(window.shows("Everything else"))
        assertTrue(window.shows("12 min"))
        assertFalse(window.shows("Notes"))
    }

    @Test
    fun onlyWhatIsNewIsAskedForAgain() {
        phone.use(today * DAY + 9 * HOUR, 65, "fox")
        val model = model()
        val window = window(model)
        assertEquals((today - 8) * DAY, phone.reads.single().first, "a week, and the evening before it")
        time.millis += DAY
        phone.use(today * DAY + DAY, 10, "notes")
        window.advance(60_000)
        assertEquals((today - 1) * DAY, phone.reads.last().first)
        assertEquals(today + 1, model.today)
        assertEquals(600, model.screen.seconds(today + 1))
        assertEquals(65 * 60, model.screen.seconds(today))
        assertNull(model.averageScreenTime(), "the first day is known only in part")
    }

    @Test
    fun whatWasDeletedDoesNotComeBack() {
        phone.use(today * DAY + 9 * HOUR, 65, "fox")
        val model = model()
        val window = window(model)
        window.click("settings")
        window.slide()
        window.click("delete-use")
        window.advance(500)
        window.clickText("Delete")
        window.advance(500)
        assertEquals(0, model.screen.seconds(today))
        time.millis += HOUR
        phone.use(time.millis - 10 * 60_000L, 5, "notes")
        window.advance(60_000)
        assertEquals(300, model.screen.seconds(today))
    }

    @Test
    fun waterIsCountedByTheGlass() {
        val model = model()
        val window = window(model)
        window.click("water-less")
        repeat(5) { window.click("water-more") }
        assertTrue(window.shows("1.25 l"))
        window.click("water-less")
        assertTrue(window.shows("1 l"))
        assertEquals(1000, model(steps = model.steps).water(), "it is there after a restart")
        // A new day begins with nothing drunk.
        time.millis += DAY
        window.advance(60_000)
        assertTrue(window.shows("0 ml"))
        assertEquals(1000, model.water(today))
    }

    @Test
    fun cardsCanBeTurnedOff() {
        val model = model()
        val window = window(model)
        window.click("settings")
        window.slide()
        // A tap anywhere on the row turns it, and one on its switch turns it back.
        window.click("show-Water-row")
        assertFalse(HealthCard.Water in model.cards)
        window.click("show-Water")
        assertTrue(HealthCard.Water in model.cards)
        window.click("show-Water-row")
        window.click("back")
        window.slide()
        assertFalse(window.shows("of 2 l"))
        assertEquals(setOf(HealthCard.Steps, HealthCard.ScreenTime, HealthCard.Night), model(steps = model.steps).cards)
    }

    @Test
    fun backLeadsOutOfTheStepsSettingsFirst() {
        val model = model()
        val window = window(model)
        window.click("card-Steps")
        window.slide()
        assertTrue(window.shows("Counting is turned off."))
        window.click("settings")
        window.slide()
        assertTrue(window.shows("Steps settings"))
        window.window.back()
        window.slide()
        assertTrue(window.shows("Counting is turned off."))
        assertEquals(HealthScreen.Steps, model.nav.top)
        window.window.back()
        window.slide()
        assertEquals(HealthScreen.Today, model.nav.top)
    }

    @Test
    fun aPhoneWithoutSensorOrRecordHasTheRest() {
        val window = window(model(object : HealthPlatform {}, StepsModel(settings, time, RecordedStepsPlatform(hasSensor = false))))
        assertTrue(window.shows("This phone has no step sensor."))
        assertFalse(window.shows("Screen time"))
        assertTrue(window.shows("Water"))
    }

    private companion object {
        const val HOUR = 3_600_000L
        const val DAY = 86_400_000L
    }
}
