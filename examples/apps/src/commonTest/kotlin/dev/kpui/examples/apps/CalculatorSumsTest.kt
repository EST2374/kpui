package dev.kpui.examples.apps

import dev.kpui.examples.apps.calculator.Arithmetic
import dev.kpui.examples.apps.calculator.NumberBase
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The calculator has to show the same on every system: on the JVM's desktop and on Android it
 * counts with Java's decimals, on Linux and in a browser with those written in Kotlin
 * (examples/platform), and the sines and logarithms come from each system's own library.
 * [JVM_SUMS] is what the JVM showed. examples/isle-web runs this in a browser too.
 */
class CalculatorSumsTest {
    private fun calc(text: String, degrees: Boolean = false) = Arithmetic.evaluate(text, degrees)?.let { Arithmetic.format(it) }

    @Test
    fun theCalculatorCountsAsOnTheJvm() {
        val wrong = ArrayList<String>()
        var checked = 0
        for (line in JVM_SUMS) {
            val (_, expression, degrees, expected) = line.split('|')
            val actual = calc(expression, degrees.toBoolean()) ?: "null"
            if (actual != expected) wrong += "$expression is $expected on the JVM and $actual here"
            checked++
        }
        assertTrue(checked > 80, "only $checked lines read")
        assertEquals(emptyList(), wrong, "${wrong.size} of $checked differ")
    }

    /** Whole numbers far past what 64 bits hold: every digit counts, and none is made up. */
    @Test
    fun factorialsAndChoicesAreExact() {
        assertEquals("2,432,902,008,176,640,000", Arithmetic.format(Arithmetic.evaluate("20!")!!, digits = 30))
        assertEquals("15,511,210,043,330,985,984,000,000", Arithmetic.format(Arithmetic.evaluate("25!")!!, digits = 30))
        assertEquals("100,891,344,545,564,193,334,812,497,256", Arithmetic.format(Arithmetic.evaluate("100C50")!!, digits = 30))
        assertEquals("2,432,902,008,176,640,000", Arithmetic.format(Arithmetic.evaluate("20P20")!!, digits = 30))
        assertEquals("2,598,960", calc("52C5"))
        assertEquals("720", calc("10P3"))
        assertEquals("1", calc("0!"))
        assertEquals("0", calc("3C5"))
        // 1000! has 2568 digits, the largest the calculator takes.
        assertEquals("4.02387260077E2567", calc("1000!"))
        assertEquals(2568, Arithmetic.evaluate("1000!")!!.toPlainString().length)
        assertNull(calc("1001!"))
        assertNull(calc("2.5!"))
        assertEquals("1", calc("1000!/999!/1000"))
    }

    @Test
    fun theBasesWriteAllSixtyFourBits() {
        assertEquals("FFFFFFFFFFFFFFFF", NumberBase.Hex.write(-1))
        assertEquals("1777777777777777777777", NumberBase.Oct.write(-1))
        assertEquals("1".repeat(64), NumberBase.Bin.write(-1))
        assertEquals("8000000000000000", NumberBase.Hex.write(Long.MIN_VALUE))
        assertEquals("−9223372036854775808", NumberBase.Dec.write(Long.MIN_VALUE))
        assertEquals("FF", NumberBase.Hex.write(255))
        assertEquals("377", NumberBase.Oct.write(255))
        assertEquals("11111111", NumberBase.Bin.write(255))
        assertEquals("0", NumberBase.Hex.write(0))
    }
}

// What the JVM gives: `calc|expression|whether angles are degrees|what the calculator shows`.
// Printed once by a test on the desktop; not written by hand.
private val JVM_SUMS: List<String> = """
calc|1+2|true|3
calc|1+2|false|3
calc|0.1+0.2|true|0.3
calc|0.1+0.2|false|0.3
calc|1/3|true|0.333333333333
calc|1/3|false|0.333333333333
calc|2/3|true|0.666666666667
calc|2/3|false|0.666666666667
calc|10/4|true|2.5
calc|10/4|false|2.5
calc|1/7*7|true|1
calc|1/7*7|false|1
calc|2^10|true|1,024
calc|2^10|false|1,024
calc|2^0.5|true|1.41421356237
calc|2^0.5|false|1.41421356237
calc|2^-2|true|0.25
calc|2^-2|false|0.25
calc|9^0.5|true|3
calc|9^0.5|false|3
calc|1.1^100|true|13,780.6123398
calc|1.1^100|false|13,780.6123398
calc|2^200|true|1.60693804426E60
calc|2^200|false|1.60693804426E60
calc|√2|true|1.41421356237
calc|√2|false|1.41421356237
calc|√16|true|4
calc|√16|false|4
calc|∛27|true|3
calc|∛27|false|3
calc|∛-8|true|-2
calc|∛-8|false|-2
calc|5!|true|120
calc|5!|false|120
calc|20!|true|2.43290200818E18
calc|20!|false|2.43290200818E18
calc|30!|true|2.65252859812E32
calc|30!|false|2.65252859812E32
calc|10%|true|0.1
calc|10%|false|0.1
calc|200*15%|true|30
calc|200*15%|false|30
calc|7 mod 3|true|1
calc|7 mod 3|false|1
calc|-7 mod 3|true|-1
calc|-7 mod 3|false|-1
calc|10C3|true|120
calc|10C3|false|120
calc|10P3|true|720
calc|10P3|false|720
calc|sin(30)|true|0.5
calc|sin(30)|false|-0.988031624093
calc|cos(60)|true|0.5
calc|cos(60)|false|-0.952412980415
calc|tan(45)|true|1
calc|tan(45)|false|1.61977519054
calc|ln(e)|true|1
calc|ln(e)|false|1
calc|log(1000)|true|3
calc|log(1000)|false|3
calc|log₂(8)|true|3
calc|log₂(8)|false|3
calc|π*2|true|6.28318530718
calc|π*2|false|6.28318530718
calc|e^2|true|7.38905609893
calc|e^2|false|7.38905609893
calc|(1+2)*(3+4)|true|21
calc|(1+2)*(3+4)|false|21
calc|1/0|true|null
calc|1/0|false|null
calc|0/0|true|null
calc|0/0|false|null
calc|123456789*987654321|true|1.21932631113E17
calc|123456789*987654321|false|1.21932631113E17
calc|1E20+1|true|1E20
calc|1E20+1|false|1E20
calc|0.000001*0.000001|true|1E-12
calc|0.000001*0.000001|false|1E-12
calc|1/3+1/3+1/3|true|1
calc|1/3+1/3+1/3|false|1
calc|100/3*3|true|100
calc|100/3*3|false|100
calc|2-3*4|true|-10
calc|2-3*4|false|-10
calc|-(2+3)|true|-5
calc|-(2+3)|false|-5
calc|abs(-4.5)|true|4.5
calc|abs(-4.5)|false|4.5
calc|sin⁻¹(0.5)|true|30
calc|sin⁻¹(0.5)|false|0.523598775598
calc|3.14159*2^2|true|12.56636
calc|3.14159*2^2|false|12.56636
calc|99999999999999*99999999999999|true|1E28
calc|99999999999999*99999999999999|false|1E28
calc|1.5E3/4|true|375
calc|1.5E3/4|false|375
calc|50/7|true|7.14285714286
calc|50/7|false|7.14285714286
""".trim().lines()
