package dev.kpui.editor.model

import kotlin.math.roundToInt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Tests followed by what the tools print, in the bytes they really write to a terminal. */
class TestOutputTest {
    private val esc = "\u001b"

    private fun TestsSoFar.lines() = results.map { "${it.state} ${it.className} | ${it.name} | ${it.method}" }
    private fun TestOutput.take(text: String) = take(text.encodeToByteArray())
    private fun counts(output: TestOutput) = output.soFar.let { "${it.done} ${it.failed} ${it.skipped}" }

    @Test
    fun gradleSaysHowManyAndWhichFailed() {
        val output = TestOutput(TestTool.Gradle)
        assertFalse(output.take("$esc[1m> Task :compileTestJava$esc[m$esc[0K\r\n$esc[36D$esc[1B$esc[1m> :test > 0 tests completed$esc[m$esc[27D$esc[1B> IDLE$esc[6D"))
        assertFalse(output.take("$esc[1B$esc[1m> :test > Executing test demo.ATest$esc[m$esc[35D$esc[2B$esc[3A$esc[0K\r\n"))
        assertTrue(output.take("ATest > breaks() $esc[31mFAILED$esc[39m$esc[0K\r\n    org.opentest4j.AssertionFailedError at ATest.java:7\r\n$esc[0K\r\n    not of it\r\n"))
        assertEquals("1 1 0", counts(output))
        assertEquals(listOf("Failed demo.ATest | breaks | breaks"), output.soFar.lines())
        assertEquals(listOf("org.opentest4j.AssertionFailedError at ATest.java:7"), output.soFar.results.single().report())
        assertTrue(output.take("$esc[1m│ 87% EXECUTING [6s]$esc[m$esc[36D$esc[1B$esc[1m> :test > 4 tests completed, 1 failed$esc[m$esc[37D"))
        // The same once more is nothing new.
        assertFalse(output.take("$esc[1m> :test > 4 tests completed, 1 failed$esc[m$esc[37D"))
        output.take("ATest > each(int) > [2] 2 $esc[31mFAILED$esc[39m\r\n    java.lang.IllegalStateException at ATest.java:9\r\n")
        output.take("$esc[1m> :test > 5 tests completed, 2 failed, 1 skipped$esc[m$esc[48D")
        assertEquals("5 2 1", counts(output))
        // This class is named only afterwards, and one in it by both.
        output.take("BTest > Inner > deep() $esc[31mFAILED$esc[39m\r\n")
        assertEquals("Failed BTest\$Inner | deep | deep", output.soFar.lines().last())
        output.take("$esc[1m> :test > Executing test demo.BTest\$Inner$esc[m$esc[48D")
        assertEquals(listOf("Failed demo.ATest | [2] 2 | each", "Failed demo.BTest\$Inner | deep | deep"), output.soFar.lines().drop(1))
        // The end is no test.
        assertFalse(output.take("$esc[1m> Task :test$esc[m $esc[31mFAILED$esc[39m\r\n$esc[31mBUILD FAILED$esc[m in 13s\r\n"))
    }

    @Test
    fun gradlesKotlinTasksNameTheirTarget() {
        val output = TestOutput(TestTool.Gradle)
        output.take("ZzTest\$Inner[desktop] > dev.kpui.ZzTest.Inner.a name of words[desktop] $esc[31mFAILED$esc[39m\r\n    java.lang.AssertionError at Assert.java:89\r\n\r\n")
        output.take("ZzTest[desktop] > breaks[desktop] $esc[31mFAILED$esc[39m\r\n")
        output.take("dev.kpui.ZzTest.Inner.a name of words[linuxX64] $esc[31mFAILED$esc[39m\r\ndev.kpui.ZzTest.breaks[linuxX64] $esc[31mFAILED$esc[39m\r\n")
        assertEquals(
            listOf(
                "Failed ZzTest\$Inner | a name of words | a name of words", "Failed ZzTest | breaks | breaks",
                "Failed dev.kpui.ZzTest.Inner | a name of words | a name of words", "Failed dev.kpui.ZzTest | breaks | breaks",
            ),
            output.soFar.lines(),
        )
        // Two tasks at the same time, in a terminal too narrow for all of it.
        output.take("> :core:desktopTest > 996 tests completed, 3 fai$esc[60D$esc[1B> :core:linuxX64Test > 12 tests comp$esc[60D> :core:jsTest > 77")
        assertEquals("1008 4 0", counts(output))
    }

    @Test
    fun aBuildThatLogsEveryTestFillsTheList() {
        val output = TestOutput(TestTool.Gradle)
        output.take("ATest > adds() $esc[32mPASSED$esc[39m\r\n\r\nATest > later() $esc[33mSKIPPED$esc[39m\r\n")
        assertEquals(listOf("Passed ATest | adds | adds", "Skipped ATest | later | later"), output.soFar.lines())
        assertEquals("2 0 1", counts(output))
    }

    @Test
    fun mavenTellsEachClassThatHasEnded() {
        val output = TestOutput(TestTool.Maven)
        assertFalse(output.take("[$esc[1;34mINFO$esc[m] Running demo.$esc[1mBTest$esc[m\r\n"))
        assertTrue(output.take("[$esc[1;31mERROR$esc[m] $esc[1;31mTests $esc[0;1mrun: $esc[0;1m5$esc[m, $esc[1;31mFailures: 1$esc[m, $esc[1;31mErrors: 1$esc[m, $esc[1;33mSkipped: 1$esc[m, Time elapsed: 4.153 s $esc[1;31m<<< FAILURE!$esc[m -- in demo.$esc[1mBTest$esc[m\r\n"))
        assertEquals("5 2 1", counts(output))
        assertEquals(1, output.reported)
        output.take("[INFO] Tests run: 3, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 0.01 s - in demo.ATest\r\n")
        assertEquals("8 2 1", counts(output))
        // The sum at the end is no class.
        assertFalse(output.take("[ERROR] Tests run: 8, Failures: 1, Errors: 1, Skipped: 1\r\n"))
        assertEquals(2, output.reported)
    }

    @Test
    fun dotnetTellsEveryTest() {
        val output = TestOutput(TestTool.DotNet)
        val text = """
              Determining projects to restore...
            A total of 1 test files matched the specified pattern.
            $esc[39;49m$esc[91m[xUnit.net 00:00:02.76]     Demo.ATest.Breaks [FAIL]
            $esc[39;49m$esc[39;49m$esc[92m  Passed $esc[39;49mDemo.ATest.Adds [1 s]
            $esc[39;49m$esc[91m  Failed $esc[39;49mDemo.ATest.Breaks [1 m 2 s]
            $esc[39;49m$esc[91m  Error Message:
            $esc[39;49m$esc[39;49m$esc[91m   Assert.Equal() Failure: Values differ
            Expected: 1
            Actual:   2
            $esc[39;49m$esc[39;49m$esc[91m  Stack Trace:
            $esc[39;49m$esc[39;49m$esc[91m     at Demo.ATest.Breaks() in /tmp/d/T.cs:line 5
               at System.RuntimeMethodHandle.InvokeMethod(Object target)
            $esc[39;49m$esc[39;49m$esc[93m  Skipped $esc[39;49mDemo.ATest+In.Later [< 1 ms]
            $esc[39;49m$esc[?1h$esc=$esc[39;49m$esc[91m  Failed $esc[39;49mDemo.ATest.Each(i: 2, s: "a.b") [701 ms]
            $esc[92m  Passed $esc[39;49mAlone [2 ms]
            $esc[39;49m$esc[39;49mResults File: /tmp/d/obj/kpui-editor/tests.trx
            Total tests: 5
        """.trimIndent().replace("\n", "\r\n") + "\r\n"
        // Byte by byte, as it might come.
        for (byte in text.encodeToByteArray()) output.take(byteArrayOf(byte))
        assertEquals(
            listOf(
                "Passed Demo.ATest | Adds | Adds", "Failed Demo.ATest | Breaks | Breaks", "Skipped Demo.ATest\$In | Later | Later",
                "Failed Demo.ATest | Each(i: 2, s: \"a.b\") | Each", "Passed  | Alone | Alone",
            ),
            output.soFar.lines(),
        )
        assertEquals(listOf(1000, 62000, 0, 701, 2), output.soFar.results.map { (it.seconds * 1000).roundToInt() })
        val failed = output.soFar.results[1]
        assertEquals("Assert.Equal() Failure: Values differ\nExpected: 1\nActual:   2", failed.message)
        assertEquals("     at Demo.ATest.Breaks() in /tmp/d/T.cs:line 5", failed.report().last())
        assertEquals("5 2 1", counts(output))
    }

    @Test
    fun aLineWithoutAnEndDoesNotGrowForever() {
        val output = TestOutput(TestTool.Gradle)
        repeat(100) { output.take("x".repeat(1000)) }
        assertFalse(output.take(" > y FAILED\r\n"))
        // Titles that a program gives its window are no text.
        assertTrue(output.take("$esc]0;building\u0007ATest > adds FAILED\r\n"))
    }
}
