package dev.kpui.examples.apps

import dev.kpui.*
import dev.kpui.desktop.HeadlessWindow
import dev.kpui.examples.apps.calculator.CalculatorModel
import dev.kpui.examples.apps.calculator.CalculatorView
import dev.kpui.examples.apps.calculator.NumberSymbols
import dev.kpui.examples.apps.clock.ClockModel
import dev.kpui.examples.apps.clock.ClockTab
import dev.kpui.examples.apps.clock.ClockView
import dev.kpui.examples.apps.clock.RecordedClockPlatform
import dev.kpui.examples.apps.clock.SetClockTime
import dev.kpui.examples.apps.phone.CallModel
import dev.kpui.examples.apps.phone.CallPhase
import dev.kpui.examples.apps.phone.CallView
import dev.kpui.examples.apps.phone.SampleCallControl
import dev.kpui.examples.apps.settings.LookView
import javax.imageio.ImageIO
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** The apps on a tablet, 1280 by 800 logical pixels lying and 800 by 1280 upright, with a bar above and below. */
class TabletTest {
    private var host: HeadlessWindow? = null

    private fun open(width: Int, height: Int, view: () -> View): HeadlessWindow {
        SystemAppearance.safeArea = Edges(24f, 0f, 48f, 0f)
        return HeadlessWindow(width, height, clock = VirtualClock(), root = view).also {
            host = it
            it.settle()
        }
    }

    private fun HeadlessWindow.settle() {
        advance(400)
        renderPng()
    }

    private fun HeadlessWindow.press(key: String) {
        click(key)
        settle()
    }

    @AfterTest
    fun reset() {
        host?.dispose()
        SystemAppearance.safeArea = Edges.Zero
    }

    @Test
    fun theConverterAndTheBasesAreBelowTheStatusBar() {
        val window = open(1280, 800) { CalculatorView(CalculatorModel(), symbols = NumberSymbols.English) }
        window.press("tools.converter")
        for (key in listOf("cat-Length", "cat-Data", "convert.from", "convert.to", "keypad.digit.7", "keypad.equals")) {
            assertTrue(window.boundsOf(key).let { it.top >= 24f && it.bottom <= 752f }, "$key at ${window.boundsOf(key)}")
        }
        window.press("tools.programmer")
        for (key in listOf("programmer.hex", "programmer.bin", "keypad.digit.7", "keypad.equals")) {
            assertTrue(window.boundsOf(key).let { it.top >= 24f && it.bottom <= 752f }, "$key at ${window.boundsOf(key)}")
        }
    }

    @Test
    fun shapeAndColourStayInTheMiddle() {
        val window = open(1280, 800) { LookView() }
        val shapes = window.find { it.key.toString().startsWith("shape-") }.map { it.bounds }
        assertTrue(shapes.size > 2 && shapes.all { it.left >= 280f && it.right <= 1000f }, "$shapes")
    }

    @Test
    fun aPageOfRowsStaysInTheMiddle() {
        val time = SetClockTime(SampleDates.DEC_6_2026_NOON)
        val model = ClockModel(SettingsStore.inMemory(), time, RecordedClockPlatform(), RecordedNotifications())
        model.requestAlarm(7, 0, label = "School", skipUi = true)
        val window = open(1280, 800) { ClockView(model) }
        val on = window.find { it.key.toString().endsWith("-on") }.single().bounds
        // Of what the rail of 80 pixels leaves.
        assertTrue(on.right < 680f + 360f && on.left > 680f, "$on")
        // The background fills the window on both sides of it.
        val picture = ImageIO.read(window.renderPng().inputStream())
        assertEquals(picture.getRGB(640, 400), picture.getRGB(4, 400))
        assertEquals(picture.getRGB(640, 400), picture.getRGB(1276, 400))
        window.press("tab-timer")
        assertEquals(ClockTab.Timer, model.tab)
        val keys = listOf("timer-key-1", "timer-key-3").map { window.boundsOf(it) }
        assertTrue(keys[1].right - keys[0].left <= 720f, "$keys")
        model.release()
    }

    @Test
    fun theButtonsOfACallAreTogether() {
        for ((width, height) in listOf(1280 to 800, 800 to 1280)) {
            val model = CallModel(SampleDates())
            val window = open(width, height) { CallView(model) }
            model.show(SampleCallControl(), "0650 1234567", "Anna Berg", CallPhase.Ringing)
            window.settle()
            val decline = window.boundsOf("call.decline")
            val answer = window.boundsOf("call.accept")
            assertTrue(answer.right - decline.left <= 480f, "$decline $answer")
            assertEquals(width / 2f, (decline.left + answer.right) / 2f, 2f)
            window.dispose()
        }
    }
}
