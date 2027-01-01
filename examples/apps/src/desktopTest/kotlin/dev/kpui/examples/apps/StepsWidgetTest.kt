package dev.kpui.examples.apps

import dev.kpui.*
import dev.kpui.desktop.HeadlessWindow
import dev.kpui.examples.apps.clock.SetClockTime
import dev.kpui.examples.apps.steps.RecordedStepsPlatform
import dev.kpui.examples.apps.steps.StepReading
import dev.kpui.examples.apps.steps.StepsModel
import dev.kpui.examples.apps.steps.StepsWidget
import dev.kpui.examples.apps.steps.StepsWidgetContent
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

/** What the step counter's home-screen widget (W13) says, where it has room for it, and when it is drawn. */
class StepsWidgetTest {
    // Wednesday, 23 December 2026, 14:00 UTC.
    private val time = SetClockTime(CalendarDate(2026, 12, 23).epochDay * DAY + 14 * 3_600_000L)
    private val platform = RecordedStepsPlatform()
    private val model = StepsModel(time = time, platform = platform)

    private fun walk(count: Long, minutes: Long = 60) {
        time.millis += minutes * 60_000L
        model.read(StepReading(count, time.millis, 1))
    }

    @Test
    fun saysTodayAndTheLastSevenDays() {
        model.count(true)
        walk(0)
        walk(4634)
        val says = StepsWidgetContent.of(model)
        assertEquals("4,634", says.steps)
        assertEquals("of 8,000", says.goal)
        assertEquals("4,634 steps today, 3,366 to your goal, 3.2 km", says.spoken)
        val window = HeadlessWindow(350, 170, clock = VirtualClock()) { StepsWidget(says, 350f, 170f, dark = false) }
        assertEquals(listOf(says.spoken), window.semantics().roots.map { window.semantics().node(it)!!.label }, "one sentence, not every bar")
        window.dispose()
        assertEquals("TFSSMTW", says.days.joinToString("") { it.letter })
        assertEquals(listOf(0, 0, 0, 0, 0, 0, 4634), says.days.map { it.steps })
        assertEquals(8000, says.top)
        assertEquals(says, StepsWidgetContent.of(model), "nothing changed, so nothing is drawn")
        walk(12_000)
        val reached = StepsWidgetContent.of(model)
        assertNotEquals(says, reached)
        assertEquals(1f, reached.share)
        assertEquals("Goal reached", reached.left)
        assertEquals(12_000, reached.top)
    }

    @Test
    fun saysWhyThereIsNothing() {
        assertEquals("Open Steps to count your steps", StepsWidgetContent.of(model).spoken)
        model.count(true)
        assertEquals(null, StepsWidgetContent.of(model).hint)
        assertEquals("Open Steps to count your steps", StepsWidgetContent.of(model, allowed = false).hint)
        val none = StepsModel(time = time, platform = RecordedStepsPlatform(hasSensor = false))
        assertEquals("This phone has no step sensor", StepsWidgetContent.of(none).hint)
    }

    @Test
    fun theNumberHasRoomInEverySize() {
        model.count(true)
        walk(0)
        model.changeGoal(30_000)
        // More than anyone walks in a day; the counter of a phone in a washing machine.
        walk(98_888, minutes = 500)
        val says = StepsWidgetContent.of(model)
        for (width in listOf(110f, 165f, 239f, 250f, 350f)) for (height in listOf(50f, 72f, 99f, 110f, 170f, 300f)) {
            val window = HeadlessWindow(width.toInt(), height.toInt(), clock = VirtualClock()) { StepsWidget(says, width, height, dark = false) }
            val number = window.find { it.text == "98,888" }
            assertEquals(1, number.size, "$width x $height: the whole number")
            for (text in window.find { it.text != null }) assertTrue(
                text.bounds.height - text.visibleBounds.height < 0.5f && text.bounds.width - text.visibleBounds.width < 0.5f,
                "$width x $height cuts '${text.text}'",
            )
            assertEquals(width >= 240f, window.shows("69.2 km"), "$width x $height: the distance")
            assertEquals(width >= 240f && height >= 100f, window.shows("F"), "$width x $height: the days beside the ring")
            window.dispose()
        }
    }

    @Test
    fun isToldOfWhatNoScreenShows() {
        // The model writes on the user interface's clock.
        val window = HeadlessWindow(100, 100, clock = VirtualClock()) { object : View() { override fun render() = div() } }
        model.count(true)
        walk(0)
        walk(500)
        assertEquals(0, platform.changes)
        window.advance(StepsModel.SAVE_MILLIS)
        assertEquals(1, platform.changes, "a batch of readings is one change")
        model.resume()
        walk(600, minutes = 1)
        window.advance(StepsModel.SAVE_MILLIS)
        assertEquals(1, platform.changes, "the app is open: nobody sees the widget")
        model.pause()
        assertEquals(2, platform.changes)
        // Midnight.
        time.millis += DAY / 2
        model.tick()
        assertEquals(3, platform.changes)
        assertEquals("0", StepsWidgetContent.of(model).steps)
        assertFalse(platform.live)
        assertTrue(platform.on)
        window.dispose()
    }

    private companion object {
        const val DAY = 86_400_000L
    }
}
