package dev.kpui.examples.apps

import dev.kpui.*
import dev.kpui.desktop.HeadlessWindow
import dev.kpui.examples.apps.calculator.Arithmetic
import dev.kpui.examples.apps.calculator.Calculation
import dev.kpui.examples.apps.calculator.CalculatorModel
import dev.kpui.examples.apps.calculator.CalculatorView
import dev.kpui.examples.apps.calculator.ConverterCategory
import dev.kpui.examples.apps.calculator.ConverterModel
import dev.kpui.examples.apps.calculator.NumberBase
import dev.kpui.examples.apps.calculator.NumberSymbols
import dev.kpui.examples.apps.calculator.ProgrammerModel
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
    fun inversesLogarithmsChoicesAndRemainders() {
        assertEquals("30", calc("sin⁻¹(0.5)", degrees = true))
        assertEquals("60", calc("cos⁻¹(0.5)", degrees = true))
        assertEquals("45", calc("tan⁻¹(1)", degrees = true))
        assertEquals("1.57079632679", calc("sin⁻¹(1)"))
        assertNull(calc("sin⁻¹(2)"), "outside -1 to 1 it has no value")
        assertEquals("1", calc("sinh⁻¹(sinh(1))"))
        assertNull(calc("cosh⁻¹(0.5)"))
        assertNull(calc("tanh⁻¹(1)"))
        assertEquals("10", calc("log₂(1024)"))
        assertEquals("2", calc("log(100)"), "log₂ does not shadow log")
        assertNull(calc("log₂(0)"))
        assertEquals("10", calc("5C2"))
        assertEquals("20", calc("5P2"))
        assertEquals("0", calc("2C5"))
        assertEquals("0", calc("5C4294967298"), "a k of 2³² + 2 is not 2")
        assertEquals("0", calc("5P4294967298"))
        assertEquals("100891344545564193334812497256", Arithmetic.evaluate("100C50")!!.toBigInteger().toString(), "exact")
        assertNull(calc("5.5C2"), "whole numbers only")
        assertEquals("2", calc("17mod5"))
        assertEquals("-2", calc("-17mod5"), "the sign of what is divided, as Windows' calculator")
        assertEquals("1.5", calc("7.5mod3"))
        assertNull(calc("5mod0"))
        assertEquals("7", calc("1+17mod5×3"), "mod binds as × does: 1 + (17 mod 5) × 3")
    }

    @Test
    fun textNestedThousandsDeepHasNoValueAndDoesNotOverflowTheStack() {
        // What someone pastes into the launcher's search, which asks the calculator about it.
        assertNull(Arithmetic.evaluate("(".repeat(100_000) + "1"))
        assertNull(Arithmetic.evaluate("-".repeat(100_000) + "1"))
        assertNull(Arithmetic.evaluate("√".repeat(100_000) + "1"))
        assertNull(Arithmetic.evaluate("2" + "^2".repeat(100_000)))
        // What a person types is nowhere near the limit.
        assertEquals("7", calc("(".repeat(50) + "3+4" + ")".repeat(50)))
        assertEquals("-1", calc("-".repeat(51) + "1"))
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

    @Test
    fun theScientificKeysComeUprightOnRequestWithSecondAndHyp() {
        val (window, model) = open()
        assertFalse(window.shows("sin"), "upright, the basic keys only")
        window.click("tools.scientific")
        window.renderFrame()
        assertTrue(model.scientific)
        // One group at a time, the angles first.
        assertTrue(window.shows("sin") && window.shows("Trig"))
        assertFalse(window.shows("nCr") || window.shows("log₂"))
        window.click("group-Log")
        window.renderFrame()
        assertTrue(window.shows("log₂"))
        assertFalse(window.shows("sin"))
        window.click("group-Trig")
        window.renderFrame()
        // "2nd" turns sin into its inverse, "hyp" on top into the inverse hyperbolic.
        window.click("keypad.second")
        window.renderFrame()
        assertTrue(window.shows("sin⁻¹"))
        window.click("group-Powers")
        window.renderFrame()
        assertTrue(window.shows("x³"), "2nd holds in the other groups too")
        window.click("group-Trig")
        window.renderFrame()
        window.click("keypad.sin")
        window.click("keypad.digit.1")
        window.click("keypad.equals")
        window.renderFrame()
        assertEquals("1.57079632679", Arithmetic.format(Arithmetic.evaluate(model.expression)!!))
        window.click("keypad.hyp")
        window.renderFrame()
        assertTrue(window.shows("sinh⁻¹"))
        // nCr, mod and "C" clear do not mix up.
        window.click("group-More")
        window.renderFrame()
        window.click("keypad.clear")
        for (key in listOf("keypad.digit.5", "keypad.ncr", "keypad.digit.2", "keypad.equals")) window.click(key)
        assertEquals("10", model.expression)
        window.click("keypad.clear")
        for (key in listOf("keypad.digit.1", "keypad.digit.7", "keypad.mod", "keypad.digit.5", "keypad.equals")) window.click(key)
        assertEquals("2", model.expression)
        // A sign after mod replaces it whole; backspace takes it whole.
        window.click("keypad.clear")
        for (key in listOf("keypad.digit.9", "keypad.mod")) window.click(key)
        window.click("keypad.plus")
        assertEquals("9+", model.expression)
        window.click("keypad.mod")
        model.press("⌫")
        assertEquals("9", model.expression)
        // Rand writes a number between 0 and 1.
        model.random = kotlin.random.Random(7)
        window.click("keypad.clear")
        window.click("keypad.rand")
        val r = model.expression
        assertTrue(r.startsWith("0.") && r.length > 2, r)
        // The choices are kept.
        assertEquals("More", model.scienceGroup)
        window.click("tools.scientific")
        window.renderFrame()
        assertFalse(window.shows("nCr"))
    }

    @Test
    fun theProgrammersModeTypesInFourBasesWithBitwiseOperators() {
        val (window, model) = open()
        window.click("tools.programmer")
        window.renderFrame()
        val p = model.programmer
        assertTrue(p.open && window.shows("HEX") && window.shows("BIN"))
        // In decimal the letters do nothing.
        for (key in listOf("keypad.hex.a", "keypad.digit.1", "keypad.digit.2")) window.click(key)
        assertEquals("12", p.written())
        // 12 AND 10 = 8; × before AND, as in C: 12 AND 5 × 2 = 12 AND 10.
        for (key in listOf("keypad.and", "keypad.digit.5", "keypad.times", "keypad.digit.2", "keypad.equals")) window.click(key)
        assertEquals(8L, p.value)
        // In hexadecimal: FF << 4 = FF0, shown in every base.
        window.click("keypad.clear")
        window.click("programmer.hex")
        window.renderFrame()
        for (key in listOf("keypad.hex.f", "keypad.hex.f", "keypad.shl", "keypad.digit.4")) window.click(key)
        assertEquals("FF << 4", p.written())
        assertEquals(0xFF0L, p.value)
        window.renderFrame()
        assertTrue(window.shows("4,080".replace(",", "")) || window.shows("4 080"))
        assertTrue(window.shows("1111 1111 0000"))
        // NOT flips the 64 bits of the number typed last; binary digits only 0 and 1.
        window.click("keypad.clear")
        window.click("programmer.bin")
        window.renderFrame()
        for (key in listOf("keypad.digit.1", "keypad.digit.7", "keypad.digit.0", "keypad.digit.1")) window.click(key)
        assertEquals("101", p.written())
        window.click("keypad.not")
        assertEquals(-6L, p.value)
        // XOR, OR, mod, a division by zero.
        window.click("keypad.clear")
        window.click("programmer.dec")
        for (k in listOf("6", "XOR", "3", "OR", "8", "=")) p.press(k)
        assertEquals(13L, p.value, "(6 XOR 3) OR 8")
        p.press("C")
        for (k in listOf("1", "7", "mod", "5", "=")) p.press(k)
        assertEquals(2L, p.value)
        p.press("÷"); p.press("0"); p.press("=")
        assertEquals("Can't divide by zero", p.error)
        // Back to the expression: the converter and the mode take each other's place.
        window.click("tools.converter")
        window.renderFrame()
        assertFalse(p.open)
    }

    @Test
    fun theProgrammersModeDeletesFromANegativeNumberAndShiftsPastTheLastBit() {
        val p = ProgrammerModel()
        fun type(vararg keys: String) { for (key in keys) p.press(key) }
        // −15 loses its last digit, not the last of its 64 bits written in decimal.
        type("1", "5", "±", "⌫")
        assertEquals("−1", p.written())
        type("⌫")
        assertEquals("", p.written(), "a lone sign is no number")
        // In hexadecimal a negative number is its 64 bits, and they lose one digit.
        p.base = NumberBase.Hex
        type("1", "±", "⌫")
        assertEquals("FFFFFFFFFFFFFFF", p.written())
        // All 64 bits moved out leave none; a shift's count is not taken modulo 64.
        p.base = NumberBase.Dec
        type("C", "1", "<<", "6", "4", "=")
        assertEquals(0L, p.value, "1 << 64")
        type("C", "1", "<<", "6", "3", "=")
        assertEquals(Long.MIN_VALUE, p.value)
        type("C", "8", "±", ">>", "6", "4", "=")
        assertEquals(-1L, p.value, "a negative number keeps its sign in every bit")
        type("C", "8", ">>", "1", "0", "0", "=")
        assertEquals(0L, p.value)
        // A negative count moves the other way.
        type("C", "8", ">>", "1", "±", "=")
        assertEquals(16L, p.value)
        type("C", "8", "<<", "1", "±", "=")
        assertEquals(4L, p.value)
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
        for (key in listOf("keypad.digit.1", "keypad.digit.2", "keypad.times", "keypad.digit.3")) window.click(key)
        window.renderFrame()
        assertTrue(window.shows("12×3"))
        assertTrue(window.shows("36"))
        window.click("keypad.equals")
        window.renderFrame()
        assertEquals("36", model.expression)
        // Portrait has no scientific keys; on its side the phone shows them.
        assertTrue(window.find { it.key == "keypad.sin" }.isEmpty())
        val (wide, _) = open(800, 390)
        assertTrue(wide.find { it.key == "keypad.sin" }.isNotEmpty())
    }

    @Test
    fun theHistoryOpensInPlaceOfTheKeysAndBackClosesIt() {
        val (window, model) = open()
        for (key in listOf("keypad.digit.2", "keypad.plus", "keypad.digit.2", "keypad.equals")) window.click(key)
        window.click("tools.history")
        window.renderFrame()
        assertTrue(model.historyOpen)
        assertTrue(window.shows("= 4"))
        assertTrue(window.find { it.key == "keypad.digit.7" }.isEmpty())
        window.window.back()
        window.renderFrame()
        assertFalse(model.historyOpen)
        window.click("tools.history")
        window.click("clear-history")
        window.renderFrame()
        window.click("confirm-action")
        window.renderFrame()
        assertTrue(window.shows("No history yet."))
    }

    @Test
    fun aKeyboardTypesDigitsWithoutBringingUpTheSoftKeyboard() {
        val (window, model) = open()
        window.window.keyDown("1")
        window.window.keyDown("2")
        window.click("keypad.times")
        window.window.keyDown("3")
        window.window.keyDown(Keys.Enter)
        assertEquals("36", model.expression)
        window.window.keyDown(Keys.Backspace)
        assertEquals("3", model.expression)
        // Nothing on the screen takes text: Android keeps its keyboard down.
        assertFalse(window.window.acceptsTextInput)
    }

    /** The signs with keys of their own are typed, as a number block's are. */
    @Test
    fun aKeyboardThatNamesTheSignsTypesThem() {
        val (window, model) = open()
        for (key in listOf("1", ",", "5", "*", "4", "-", "1", "/", "2")) window.window.keyDown(key)
        assertEquals("1.5×4−1÷2", model.expression)
        window.window.keyDown(Keys.Enter)
        assertEquals("5.5", model.expression)
        window.window.keyDown("+")
        window.window.keyDown("2")
        window.window.keyDown("=")
        assertEquals("7.5", model.expression)
    }

    /** What Shift makes of a digit's key counts, and not the digit. */
    @Test
    fun aKeyTypesTheSignItHasWithShift() {
        val (window, model) = open()
        val shift = Modifiers(shift = true)
        fun type(key: String, text: String, modifiers: Modifiers = Modifiers.None) = window.window.keyDown(key, modifiers, text = text)
        // A German keyboard: brackets on 8 and 9, the slash on 7, = on 0, the star over the plus.
        type("8", "(", shift); type("1", "1"); type("+", "+"); type("2", "2"); type("9", ")", shift)
        type("+", "*", shift); type("8", "8"); type("7", "/", shift); type("4", "4")
        assertEquals("(1+2)×8÷4", model.expression)
        // One the calculator has no key for types nothing.
        type("3", "§", shift)
        assertEquals("(1+2)×8÷4", model.expression)
        type("0", "=", shift)
        assertEquals("6", model.expression)
        // A US keyboard's + is on the = key.
        type("=", "+", shift); type("5", "5"); type("5", "%", shift)
        assertEquals("6+5%", model.expression)
    }

    @Test
    fun aGermanPhoneShowsADecimalComma() {
        val model = CalculatorModel()
        val window = HeadlessWindow(390, 800, clock = VirtualClock()) { CalculatorView(model, symbols = NumberSymbols(',', '.')) }
        host = window
        window.renderFrame()
        window.clickText(",")
        for (key in listOf("keypad.digit.5", "keypad.times", "keypad.digit.3", "keypad.digit.0", "keypad.digit.0", "keypad.digit.0")) window.click(key)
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
        for (key in listOf("keypad.digit.1", "keypad.digit.2", "keypad.digit.3", "keypad.digit.4", "keypad.plus", "keypad.digit.5")) window.click(key)
        window.renderFrame()
        // Shown "1,234+5": glyph 0 is "1", glyph 1 the group sign, glyph 2 the "2".
        assertTrue(window.shows("1"))
        val two = window.boundsOf("glyph-2")
        // Its right half puts the caret after the 2.
        window.click(two.x + two.width * 0.8f, two.y + two.height / 2)
        window.renderFrame()
        assertEquals(2, model.caret)
        window.click("keypad.digit.9")
        window.renderFrame()
        assertEquals("12934+5", model.expression)
        // Now "12,934+5": the group sign is glyph 2, and both its halves go before the 9.
        window.renderFrame()
        val comma = window.boundsOf("glyph-2")
        window.click(comma.x + comma.width * 0.9f, comma.y + comma.height / 2)
        assertEquals(2, model.caret)
        // Beside the expression, the caret goes back to the end.
        val display = window.boundsOf("display.primary")
        window.click(display.x + 10f, display.y + 10f)
        window.renderFrame()
        assertNull(model.caret)
    }

    @Test
    fun theHighLevelFunctionsHaveValues() {
        assertEquals("1.17520119364", calc("sinh(1)"))
        assertEquals("1.54308063482", calc("cosh(1)"))
        assertEquals("0.761594155956", calc("tanh(1)"))
        // The cube root of a negative number is one too.
        assertEquals("2", calc("∛8"))
        assertEquals("-2", calc("∛−8"))
        assertEquals("5", calc("abs(−5)"))
        assertEquals("1.41421356237", calc("∛2.828427124746"))
        // Exact cubes stay exact, below one too, and a name the keys never write is no function.
        assertEquals("0.1", calc("∛0.001"))
        assertEquals("1.5", calc("∛3.375"))
        assertNull(calc("cbrt(8)"))
        // "sinh" is not read as "sin" and a stray "h".
        assertNull(calc("sinh"))
        assertEquals("0.841470984808", calc("sin(1)"))
    }

    @Test
    fun theLandscapeKeysBuildTheirExpressions() {
        val model = CalculatorModel()
        model.type("sinh", "1", ")", "=")
        assertEquals("1.17520119364", model.expression)
        // Backspace takes the new functions back whole, with their bracket.
        model.type("C", "2", "×", "tanh", "⌫")
        assertEquals("2×", model.expression)
        // The bases of "10ˣ" and "eˣ" multiply after a value, as a number would.
        model.type("C", "2", "×", "10^", "3", "=")
        assertEquals("2000", model.expression)
        model.type("C", "e^", "1", "=")
        assertEquals("2.71828182846", model.expression)
        // ∛ of a negative, typed with the sign key; shown with the calculator's minus.
        model.type("C", "∛", "±", "8", "=")
        assertEquals("−2", model.expression)
    }

    @Test
    fun theConverterConvertsSwapsAndKeepsTheInput() {
        val model = ConverterModel()
        model.press("1")
        model.press("0")
        model.press("0")
        assertEquals("100", model.input)
        // Length starts at km and m: a hundred kilometres are a hundred thousand metres.
        assertEquals(100_000.0, model.result!!, 1e-9)
        model.swap()
        assertEquals("100000", model.input)
        assertEquals(100.0, model.result!!, 1e-9)
        assertEquals("km", model.to.name)
        // A second point is ignored, ⌫ takes a character back, ± turns the minus on and off.
        model.press(".")
        assertEquals("100000.", model.input)
        model.press("C")
        model.press("5")
        model.press(".")
        model.press(".")
        assertEquals("5.", model.input)
        model.press("2")
        model.press("⌫")
        assertEquals("5.", model.input)
        model.press("±")
        assertEquals("-5.", model.input)
        // Degrees go through their offsets: −5 °C are 23 °F, 5 °C are 41 °F.
        model.choose(ConverterCategory.Temperature)
        assertEquals(23.0, model.result!!, 1e-9)
        model.press("±")
        assertEquals(41.0, model.result!!, 1e-9)
        // The keys that mean nothing here change nothing.
        model.press("sin")
        model.press("=")
        model.press("×")
        assertEquals("5.", model.input)
        // Choosing a category keeps what is typed and resets the units to its first two.
        model.choose(ConverterCategory.Mass)
        assertEquals("5.", model.input)
        assertEquals("kg" to "g", model.from.name to model.to.name)
        assertEquals(5000.0, model.result!!, 1e-9)
        model.release()
    }

    @Test
    fun theConverterShowsAResultForNothingTypedAndDimsTheKeysItIgnores() {
        val converter = ConverterModel()
        // The pale "0" in the input's place has a result beside it, not an empty row.
        assertEquals(0.0, converter.shownResult)
        converter.choose(ConverterCategory.Temperature)
        assertEquals(32.0, converter.shownResult!!, 1e-9)
        converter.press("±")
        assertNull(converter.shownResult, "a lone minus is no number yet")
        for (key in listOf("7", "0", ".", "±", "C", "⌫")) assertTrue(converter.accepts(key), key)
        for (key in listOf("()", "%", "÷", "×", "+", "=", "sin")) assertFalse(converter.accepts(key), key)

        val (window, model) = open()
        window.click("tools.converter")
        window.renderFrame()
        val keys = window.boundsOf("keypad.clear").top
        assertEquals(2, window.find { it.text == "0" && it.bounds.bottom <= keys }.size, "the input's and the result's")
        // Brackets and per cent do nothing here, and a tap leaves the input alone.
        window.click("keypad.brackets")
        window.click("keypad.percent")
        assertEquals("", model.converter.input)
    }

    @Test
    fun onlyTheModeThatShowsIsLit() {
        val (window, model) = open()
        window.click("tools.scientific")
        window.click("tools.history")
        window.renderFrame()
        assertTrue(model.historyOpen && model.scientific)
        // From the history a tap on the scientific keys goes to them instead of switching them off unseen.
        window.click("tools.scientific")
        window.renderFrame()
        assertFalse(model.historyOpen)
        assertTrue(model.scientific)
        window.click("tools.scientific")
        assertFalse(model.scientific)
    }

    @Test
    fun theConverterOpensFromTheToolsAndTheKeysTypeItsInput() {
        val (window, model) = open()
        window.click("tools.converter")
        window.renderFrame()
        assertTrue(model.converter.open)
        // The expression is out of the way, the keypad writes the converter instead.
        assertTrue(window.find { it.key == "display.primary" }.isEmpty())
        for (key in listOf("keypad.digit.1", "keypad.digit.2", "keypad.digit.0")) window.click(key)
        window.renderFrame()
        assertEquals("120", model.converter.input)
        assertTrue(window.shows("120"))
        window.window.keyDown("5")
        assertEquals("1205", model.converter.input)
        // The category chips switch; what is typed stays.
        window.click("cat-Temperature")
        window.renderFrame()
        assertEquals(ConverterCategory.Temperature, model.converter.category)
        assertEquals("1205", model.converter.input)
        assertEquals("°C" to "°F", model.converter.from.name to model.converter.to.name)
        // Swapping exchanges the units and keeps the pair of numbers on the screen: what was
        // typed becomes the old result, and the result what was typed.
        val typed = model.converter.input
        window.click("convert.swap")
        window.renderFrame()
        assertEquals("2201", model.converter.input)
        assertEquals(typed.toDouble(), model.converter.result!!, 1e-9)
        // The unit menu picks another unit.
        window.click("convert.to")
        window.renderFrame()
        window.clickText("K")
        window.renderFrame()
        assertEquals("K", model.converter.to.name)
        // Escape closes the converter; the expression is back.
        window.window.keyDown(Keys.Escape)
        window.renderFrame()
        assertFalse(model.converter.open)
        assertTrue(window.find { it.key == "display.primary" }.isNotEmpty())
    }

    @Test
    fun theConverterHidesTheScientificKeysOnItsSide() {
        val (wide, model) = open(800, 390)
        assertTrue(wide.find { it.key == "keypad.sin" }.isNotEmpty())
        wide.click("tools.converter")
        wide.renderFrame()
        assertTrue(model.converter.open)
        assertTrue(wide.find { it.key == "keypad.sin" }.isEmpty())
        // The digit keys still write the converter's input.
        wide.click("keypad.digit.7")
        assertEquals("7", model.converter.input)
    }
}
