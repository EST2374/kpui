package dev.kpui.examples.apps

import dev.kpui.*
import dev.kpui.desktop.HeadlessWindow
import dev.kpui.examples.apps.clock.SetClockTime
import dev.kpui.examples.apps.steps.RecordedStepsPlatform
import dev.kpui.examples.apps.steps.SampleSteps
import dev.kpui.examples.apps.steps.StepReading
import dev.kpui.examples.apps.steps.StepsModel
import dev.kpui.examples.apps.steps.StepsView
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** W13 of APPS-ROADMAP.md: the step counter, driven through what it shows. */
class StepsViewTest {
    private val staleReads = ArrayList<StaleRead>()
    private var host: HeadlessWindow? = null

    // Wednesday, 23 December 2026, 14:00 UTC.
    private val today = CalendarDate(2026, 12, 23).epochDay
    private val time = SetClockTime(today * DAY + 14 * HOUR)
    private val platform = RecordedStepsPlatform()
    private val settings = SettingsStore.inMemory()
    private val model = StepsModel(settings, time, platform)

    /** Android's answers: whether the app may read the sensor, and what the user says when asked. */
    private class Permission(var granted: Boolean, val answer: PermissionState = PermissionState.Granted) : PlatformAsker {
        var asked = 0

        @Suppress("UNCHECKED_CAST")
        override suspend fun <A> ask(request: PlatformRequest<A>): A {
            val permissions = request as PermissionRequest
            if (permissions.ask) {
                asked++
                granted = answer == PermissionState.Granted
            }
            val state = if (granted) PermissionState.Granted else if (permissions.ask) answer else PermissionState.Denied
            return PermissionAnswer(permissions.permissions.associateWith { state }) as A
        }

        override suspend fun openSettings() { granted = true }
    }

    @BeforeTest
    fun checkStaleReads() {
        Kpui.staleReadCheck = { staleReads.add(it) }
    }

    @AfterTest
    fun reset() {
        host?.dispose()
        model.release()
        Kpui.staleReadCheck = null
        assertEquals(emptyList<String>(), staleReads.map { it.message })
    }

    private fun window(model: StepsModel = this.model, access: AccessModel? = null): HeadlessWindow =
        HeadlessWindow(390, 1400, clock = VirtualClock()) { StepsView(model, access) }.also { host = it; it.advance(0) }

    private fun HeadlessWindow.slide() = advance(Nav.SLIDE_MILLIS.toLong())

    private fun walk(count: Long, minutes: Long = 10) {
        time.millis += minutes * 60_000L
        model.read(StepReading(count, time.millis, 1))
    }

    @Test
    fun itAsksWhyFirstAndCountsOnceAllowed() {
        val permission = Permission(granted = false)
        val access = AccessModel(Need(listOf("steps")), permission)
        val window = window(access = access)
        access.check()
        window.advance(0)
        assertTrue(window.shows("Count your steps"))
        assertEquals(0, permission.asked, "nothing is asked before the user wants it")
        assertFalse(platform.on)

        window.click("access-allow")
        window.advance(0)
        assertEquals(1, permission.asked)
        assertTrue(platform.on)
        assertTrue(platform.allDay)
        assertTrue(window.shows("Today"))
        assertTrue(window.shows("of 8,000"))
    }

    @Test
    fun whatWasCountedStaysToBeSeenWithoutThePermission() {
        val access = AccessModel(Need(listOf("steps")), Permission(granted = false))
        val sample = SampleSteps.model(time)
        val window = window(sample, access)
        access.check()
        window.advance(0)
        assertTrue(window.says("Android no longer allows kpui to count your steps."))
        assertTrue(window.shows("This week"))
        window.click("not-allowed-action")
        window.advance(0)
        assertFalse(window.says("Android no longer allows kpui to count your steps."))
        sample.release()
    }

    @Test
    fun stepsShowAsTheyAreTaken() {
        model.allowed(true)
        val window = window()
        model.resume()
        assertTrue(platform.live)
        walk(5000)
        walk(6234)
        window.advance(0)
        assertTrue(window.says("1,234"), "the ring's number")
        assertTrue(window.shows("860 m"))
        assertTrue(window.shows("6,766"))
        assertTrue(window.shows("Counted since 14:10"))
        walk(13_100)
        window.advance(0)
        assertTrue(window.shows("Reached"))
        assertTrue(window.shows("5.7 km"))
        model.pause()
        assertFalse(platform.live)
        assertTrue(platform.on, "it goes on while the app is closed")
        assertEquals("8,100 steps", platform.shown?.title)
        assertEquals("Goal reached · 5.7 km", platform.shown?.text)
    }

    @Test
    fun readingsAreWrittenTogetherAndTheNotificationFollows() {
        val window = window()
        model.allowed(true)
        walk(100)
        assertNull(settings["recent"], "not one by one")
        walk(150, minutes = 0)
        window.advance(StepsModel.SAVE_MILLIS)
        assertTrue(settings["recent"]!!.contains("last 150 "))
        assertEquals("50 steps", platform.shown?.title)
    }

    @Test
    fun midnightBeginsANewDay() {
        model.allowed(true)
        walk(0)
        walk(4000)
        val window = window()
        assertTrue(window.shows("Today"))
        time.millis = (today + 1) * DAY + 60_000L
        model.tick()
        window.advance(0)
        assertEquals("0 steps", platform.shown?.title)
        assertTrue(window.says("0"))
        window.click("day-before")
        window.advance(0)
        assertTrue(window.shows("Yesterday"))
        assertTrue(window.says("4,000"))
        assertTrue(window.shows("Short of the goal"))
    }

    /** Clicks the bar of the week that a screen reader hears [day] of. */
    private fun HeadlessWindow.clickBar(day: String) {
        val bar = semantics().nodes.single { it.role == Role.RadioButton && it.label.orEmpty().startsWith("$day, ") }
        click(bar.bounds.center.x, bar.bounds.center.y)
    }

    @Test
    fun aDayIsPickedFromTheWeekAndTheWeeksGoBack() {
        val sample = SampleSteps.model(time)
        val window = window(sample)
        assertTrue(window.shows("This week"))
        window.clickBar("Mon, 21 Dec")
        window.advance(0)
        assertEquals(today - 2, sample.day)
        assertTrue(window.shows("Mon, 21 Dec"))
        window.clickBar("Thu, 24 Dec")
        window.advance(0)
        assertEquals(today - 2, sample.day, "tomorrow has no steps yet")
        window.click("week-before")
        window.advance(0)
        assertTrue(window.shows("Last week"))
        assertTrue(window.shows("Mon, 14 Dec"))
        window.click("week-before")
        window.advance(0)
        assertTrue(window.shows("7 Dec to 13 Dec"))
        window.click("best")
        window.advance(0)
        assertEquals(sample.best()!!.day, sample.day)
        sample.release()
    }

    @Test
    fun averageAndStreakLeaveOutTheDayThatIsNotOver() {
        model.allowed(true)
        time.millis = (today - 3) * DAY + 20 * HOUR
        model.read(StepReading(0, time.millis, 1))
        var count = 500L
        model.read(StepReading(count, time.millis + HOUR, 1))
        for ((i, steps) in listOf(9000, 8000, 100).withIndex()) {
            time.millis = (today - 2 + i) * DAY + 10 * HOUR
            model.read(StepReading(count, time.millis, 1))
            count += steps
            time.millis += 3 * HOUR
            model.read(StepReading(count, time.millis, 1))
        }
        assertEquals(today, model.today)
        assertEquals(8500, model.average(), "neither the evening it began on nor today")
        assertEquals(2, model.streak(), "today can still make it")
        assertEquals(today - 2, model.best()?.day)
        model.changeGoal(8500)
        assertEquals(0, model.streak())
    }

    @Test
    fun theSettingsChangeWhatIsCounted() {
        model.allowed(true)
        walk(1000)
        walk(3000)
        val window = window()
        window.click("settings")
        window.slide()
        assertTrue(window.shows("8,000 steps a day"))
        window.click("all-day")
        window.advance(200)
        assertTrue(platform.on)
        assertFalse(platform.allDay)
        window.click("count-row")
        window.advance(200)
        assertFalse(platform.on, "the whole row takes the tap")
        walk(9000)
        window.click("count")
        window.advance(200)
        walk(9100)
        walk(9150)
        assertEquals(2050, model.log.total(today), "what was walked while it was off is not made up for")

        window.click("delete")
        window.renderFrame()
        assertEquals(2050, model.log.total(today), "asked first")
        window.click("confirm-action")
        window.slide()
        assertEquals(0, model.log.total(today))
        assertTrue(platform.on, "and counting goes on")
        window.click("back")
        window.slide()
        assertTrue(window.shows("Today"))
    }

    @Test
    fun aPhoneWithoutTheSensorSaysSo() {
        val none = StepsModel(SettingsStore.inMemory(), time, RecordedStepsPlatform(hasSensor = false))
        val window = window(none)
        assertTrue(window.says("This phone has no step sensor, so there is nothing to count with."))
        none.release()
    }

    @Test
    fun aWeekBeginsWhereThePhoneSaysItDoes() {
        val monday = CalendarDate(2026, 12, 21).epochDay
        assertEquals(monday, model.weekStart(today))
        val american = StepsModel(SettingsStore.inMemory(), time, firstDayOfWeek = 7)
        assertEquals(monday - 1, american.weekStart(today))
        assertEquals(monday - 1, american.weekStart(monday - 1))
    }

    private companion object {
        const val DAY = 86_400_000L
        const val HOUR = 3_600_000L
    }
}

// What a screen reader says: a rolling number is whole only there, and a sentence is not cut into lines.
// The tree is of the frame painted last, so the frame that is due comes first (`shows` paints it).
private fun HeadlessWindow.says(label: String): Boolean {
    shows(label)
    return window.semantics().find(label) != null
}
