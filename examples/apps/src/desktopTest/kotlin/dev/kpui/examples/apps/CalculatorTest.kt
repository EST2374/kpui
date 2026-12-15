package dev.kpui.examples.apps

import dev.kpui.*
import dev.kpui.desktop.HeadlessWindow
import dev.kpui.examples.apps.calculator.Arithmetic
import dev.kpui.examples.apps.calculator.Calculation
import dev.kpui.examples.apps.calculator.CalculatorModel
import dev.kpui.examples.apps.calculator.CalculatorView
import dev.kpui.examples.apps.calculator.NumberSymbols
import dev.kpui.examples.apps.calculator.grouped
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** W2 of APPS-ROADMAP.md: the calculator. */
class CalculatorTest {
    private val staleReads = ArrayList<StaleRead>()
    private var host: HeadlessWindow? = null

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

    private fun calc(text: String, degrees: Boolean = false) = Arithmetic.evaluate(text, degrees)?.let { Arithmetic.format(it) }

    @Test
    fun decimalsStayExact() {
        assertEquals("0.3", calc("0.1+0.2"))
        assertEquals("0.1", calc("0.3−0.2"))
        assertEquals("1.21", calc("1.1×1.1"))
        assertEquals("0.333333333333", calc("1÷3"))
        assertEquals("1", calc("1÷3×3"))
    }

    @Test
    fun precedenceBracketsAndSigns() {
        assertEquals("7", calc("1+2×3"))
        assertEquals("9", calc("(1+2)×3"))
        assertEquals("-4", calc("−2×2"))
        assertEquals("-6", calc("3×−2"))
        assertEquals("512", calc("2^3^2"))
        assertEquals("0.25", calc("2^−2"))
        // Brackets left open close at the end.
        assertEquals("9", calc("(1+2)×(1+2"))
        // A value right before a bracket or a constant multiplies.
        assertEquals("6", calc("2(1+2)"))
        assertEquals("6.28318530718", calc("2π"))
    }

    @Test
    fun percentagesAsOnAPocketCalculator() {
        assertEquals("220", calc("200+10%"))
        assertEquals("180", calc("200−10%"))
        assertEquals("12", calc("80×15%"))
        assertEquals("0.5", calc("50%"))
        assertEquals("0.25", calc("50%×50%"))
    }

    @Test
    fun functionsConstantsAndFactorials() {
        assertEquals("1.41421356237", calc("√2"))
        assertEquals("0.1", calc("√0.01"))
        assertEquals("0", calc("sin(π)"))
        assertEquals("0.5", calc("sin(30)", degrees = true))
        assertEquals("1", calc("tan(45)", degrees = true))
        assertEquals("2", calc("log(100)"))
        assertEquals("1", calc("ln(e)"))
        assertEquals("120", calc("5!"))
        assertEquals("3.04140932017E64", calc("50!"))
        // No value: these show an error, not a number.
        assertNull(calc("1÷0"))
        assertNull(calc("√−4"))
        assertNull(calc("ln(0)"))
        assertNull(calc("tan(90)", degrees = true))
        assertNull(calc("2.5!"))
        assertNull(calc("3+"))
        assertNull(calc("1.2.3"))
    }

    @Test
    fun formatting() {
        assertEquals("1,234,567.5", Arithmetic.format(java.math.BigDecimal("1234567.5")))
        assertEquals("1E20", calc("10^20"))
        assertEquals("1.5E-7", calc("0.00000015×1"))
        assertEquals("1,234.5+0.12345", grouped("1234.5+0.12345"))
        // On an Austrian phone: a decimal comma, and points between the groups.
        assertEquals("1.234,5+0,12345", grouped("1234.5+0.12345", NumberSymbols(',', '.')))
        // An answer in scientific notation can be typed on.
        assertEquals("2E20", calc("1E20×2"))
    }

    private fun CalculatorModel.type(vararg keys: String) = apply { for (key in keys) press(key) }

    @Test
    fun historyAndDegreesAreKeptInTheSettings() {
        val settings = SettingsStore.inMemory()
        val model = CalculatorModel(settings)
        model.type("1", "+", "2", "=", "C", "4", "×", "5", "=")
        model.degrees = true
        // The next start has the same history, newest first, and still reads degrees.
        val again = CalculatorModel(settings)
        assertEquals(listOf(Calculation("4×5", "20"), Calculation("1+2", "3")), again.history)
        assertTrue(again.degrees)
        again.type("sin", "9", "0", "=")
        assertEquals("1", again.expression)
        again.clearHistory()
        again.degrees = false
        assertEquals(emptyList(), CalculatorModel(settings).history)
        assertFalse(CalculatorModel(settings).degrees)
        // A line that is not "expression, tab, result" is skipped, not an error.
        val damaged = CalculatorModel(SettingsStore.inMemory(mapOf("history" to "2+2\t4\nbroken\n\t5")))
        assertEquals(listOf(Calculation("2+2", "4")), damaged.history)
        listOf(model, again, damaged).forEach { it.release() }
    }

    @Test
    fun keysKeepTheExpressionWellFormed() {
        val model = CalculatorModel()
        // A second operator replaces the first; a minus after × is a sign.
        model.type("5", "+", "×")
        assertEquals("5×", model.expression)
        model.type("−")
        assertEquals("5×−", model.expression)
        model.type("+")
        assertEquals("5+", model.expression)
        // One point per number, and a point first is "0.".
        model.type("C", ".", "5", ".", "2")
        assertEquals("0.52", model.expression)
        // "0" then "7" is "7".
        model.type("C", "0", "7")
        assertEquals("7", model.expression)
        // The bracket key opens or closes as fits, with × after a number.
        model.type("C", "2", "()", "3", "+", "1", "()")
        assertEquals("2×(3+1)", model.expression)
        assertEquals("8", model.preview)
        // Only a minus starts an expression.
        model.type("C", "×", "−", "4")
        assertEquals("−4", model.expression)
        assertNull(model.preview)
        // ± puts the last number's minus on and off.
        model.type("C", "5", "×", "3", "±")
        assertEquals("5×(−3", model.expression)
        assertEquals("−15", model.preview)
        model.type("±")
        assertEquals("5×3", model.expression)
        // Backspace takes a function back as a whole: "2×sin(" becomes "2×".
        model.type("C", "2", "sin", "⌫")
        assertEquals("2×", model.expression)
    }

    @Test
    fun equalsKeepsTheAnswerAndTheHistory() {
        val model = CalculatorModel()
        model.type("0", ".", "1", "+", "0", ".", "2", "=")
        assertEquals("0.3", model.expression)
        assertNull(model.preview)
        // An operator goes on with the answer, a digit starts anew.
        model.type("×", "2", "=")
        assertEquals("0.6", model.expression)
        model.type("7")
        assertEquals("7", model.expression)
        assertEquals(listOf("0.3×2" to "0.6", "0.1+0.2" to "0.3"), model.history.map { it.expression to it.result })
        // A history line's result goes where the next number goes.
        model.type("+")
        model.reuse(model.history.last())
        assertEquals("7+0.3", model.expression)
        // Something unfinished waits; a division by zero says so.
        model.type("C", "3", "+", "=")
        assertEquals("3+", model.expression)
        assertNull(model.error)
        model.type("C", "1", "÷", "0", "=")
        assertEquals("Can't divide by zero", model.error)
        model.type("⌫")
        assertNull(model.error)
        // A negative answer shows the calculator's minus and can be negated again.
        model.type("C", "2", "−", "5", "=")
        assertEquals("−3", model.expression)
        model.type("±")
        assertEquals("3", model.expression)
    }

    private fun open(width: Int = 390, height: Int = 800): Pair<HeadlessWindow, CalculatorModel> {
        val model = CalculatorModel()
        val window = HeadlessWindow(width, height, clock = VirtualClock()) { CalculatorView(model, symbols = NumberSymbols.English) }
        host = window
        window.renderFrame()
        return window to model
    }

    @Test
    fun theKeysCalculateWithAPreview() {
        val (window, model) = open()
        for (key in listOf("key-1", "key-2", "key-times", "key-3")) window.click(key)
        window.renderFrame()
        assertTrue(window.shows("12×3"))
        assertTrue(window.shows("36"))
        window.click("key-equals")
        window.renderFrame()
        assertEquals("36", model.expression)
        // Portrait has no scientific keys; on its side the phone shows them.
        assertTrue(window.find { it.key == "key-sin" }.isEmpty())
        val (wide, _) = open(800, 390)
        assertTrue(wide.find { it.key == "key-sin" }.isNotEmpty())
    }

    @Test
    fun theHistoryOpensInPlaceOfTheKeysAndBackClosesIt() {
        val (window, model) = open()
        for (key in listOf("key-2", "key-plus", "key-2", "key-equals")) window.click(key)
        window.click("history")
        window.renderFrame()
        assertTrue(model.historyOpen)
        assertTrue(window.shows("= 4"))
        assertTrue(window.find { it.key == "key-7" }.isEmpty())
        window.window.back()
        window.renderFrame()
        assertFalse(model.historyOpen)
        window.click("history")
        window.click("clear-history")
        window.renderFrame()
        assertTrue(window.shows("No history yet."))
    }

    @Test
    fun aKeyboardTypesDigitsWithoutBringingUpTheSoftKeyboard() {
        val (window, model) = open()
        window.window.keyDown("1")
        window.window.keyDown("2")
        window.click("key-times")
        window.window.keyDown("3")
        window.window.keyDown(Keys.Enter)
        assertEquals("36", model.expression)
        window.window.keyDown(Keys.Backspace)
        assertEquals("3", model.expression)
        // Nothing on the screen takes text: Android keeps its keyboard down.
        assertFalse(window.window.acceptsTextInput)
    }

    @Test
    fun aGermanPhoneShowsADecimalComma() {
        val model = CalculatorModel()
        val window = HeadlessWindow(390, 800, clock = VirtualClock()) { CalculatorView(model, symbols = NumberSymbols(',', '.')) }
        host = window
        window.renderFrame()
        window.clickText(",")
        for (key in listOf("key-5", "key-times", "key-3", "key-0", "key-0", "key-0")) window.click(key)
        window.renderFrame()
        // Typed with the comma key, kept with a point, shown with a comma.
        assertEquals("0.5×3000", model.expression)
        assertTrue(window.shows("0,5×3.000"))
        assertTrue(window.shows("1.500"))
    }

    @Test
    fun keysInsertAndDeleteAtTheCaret() {
        val model = CalculatorModel()
        model.type("1", "2", "+", "3", "4")
        // Between "1" and "2": a digit goes in there, the rest stays behind it.
        model.placeCaret(1)
        model.type("5")
        assertEquals("152+34", model.expression)
        assertEquals(2, model.caret)
        assertEquals("186", model.preview)
        // Backspace takes the character before the caret.
        model.type("⌫", "⌫")
        assertEquals("2+34", model.expression)
        assertEquals(0, model.caret)
        model.type("⌫")
        assertEquals("2+34", model.expression)
        // The rules of the keys hold before the caret: an operator after "+" replaces it.
        model.placeCaret(2)
        model.type("×")
        assertEquals("2×34", model.expression)
        // At the end, the caret goes back to following the typing.
        model.placeCaret(99)
        assertNull(model.caret)
        model.type("5")
        assertEquals("2×345", model.expression)
        // An answer tapped into is edited, not replaced by the next digit.
        model.type("=")
        assertEquals("690", model.expression)
        model.placeCaret(0)
        model.type("1")
        assertEquals("1690", model.expression)
        // "=" works on the whole expression and puts the caret back at the end.
        model.type("=")
        assertNull(model.caret)
        assertEquals("1690", model.expression)
    }

    @Test
    fun aTapIntoTheNumberPlacesTheCaret() {
        val (window, model) = open()
        for (key in listOf("key-1", "key-2", "key-3", "key-4", "key-plus", "key-5")) window.click(key)
        window.renderFrame()
        // Shown "1,234+5": glyph 0 is "1", glyph 1 the group sign, glyph 2 the "2".
        assertTrue(window.shows("1"))
        val two = window.boundsOf("glyph-2")
        // Its right half puts the caret after the 2.
        window.click(two.x + two.width * 0.8f, two.y + two.height / 2)
        window.renderFrame()
        assertEquals(2, model.caret)
        window.click("key-9")
        window.renderFrame()
        assertEquals("12934+5", model.expression)
        // Now "12,934+5": the group sign is glyph 2, and both its halves go before the 9.
        window.renderFrame()
        val comma = window.boundsOf("glyph-2")
        window.click(comma.x + comma.width * 0.9f, comma.y + comma.height / 2)
        assertEquals(2, model.caret)
        // Beside the expression, the caret goes back to the end.
        val display = window.boundsOf("display")
        window.click(display.x + 10f, display.y + 10f)
        window.renderFrame()
        assertNull(model.caret)
    }
}
