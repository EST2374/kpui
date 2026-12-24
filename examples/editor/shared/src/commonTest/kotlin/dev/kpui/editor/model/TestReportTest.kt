package dev.kpui.editor.model

import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** What the build tools write about tests, read back. */
class TestReportTest {
    private fun List<TestResult>.lines() = map { "${it.state} ${it.className} | ${it.name} | ${it.method}" }

    @Test
    fun whatGradleWrites() {
        val text = """
            <?xml version="1.0" encoding="UTF-8"?>
            <testsuite name="CartTest" tests="4" skipped="1" failures="1" errors="0" timestamp="2026-12-24T12:51:30.011Z" hostname="vm" time="1.204">
              <properties/>
              <testcase name="adds()" classname="shop.CartTest" time="0.012"/>
              <testcase name="counts(int, String)[2]" classname="shop.CartTest" time="0.0"/>
              <testcase name="costs &lt;nothing&gt; &amp; more()" classname="shop.CartTest${'$'}Empty" time="1.1">
                <failure message="expected:&lt;6&gt; but was:&lt;5&gt;&#10;twice" type="java.lang.AssertionError">java.lang.AssertionError: expected:&lt;6&gt; but was:&lt;5&gt;&#10;twice
            	at org.junit.Assert.fail(Assert.java:89)
            	at kotlin.test.AssertionsKt.assertEquals(Unknown Source)
            	at shop.CartTest.adds(CartTest.kt:12)
            	at java.base/java.lang.reflect.Method.invoke(Method.java:580)
            	... 42 more
            </failure>
              </testcase>
              <testcase name="later()" classname="shop.CartTest" time="0.0">
                <skipped/>
              </testcase>
              <system-out><![CDATA[<testcase name="printed" classname="x"/> & ]]></system-out>
            </testsuite>
        """.trimIndent()
        val results = TestReports.parse("/p/build/test-results/test/TEST-shop.CartTest.xml", text)
        assertEquals(
            listOf(
                "Passed shop.CartTest | adds | adds",
                "Passed shop.CartTest | counts[2] | counts",
                "Failed shop.CartTest${'$'}Empty | costs <nothing> & more | costs <nothing> & more",
                "Skipped shop.CartTest | later | later",
            ),
            results.lines(),
        )
        assertEquals(0.012, results[0].seconds)
        assertEquals("expected:<6> but was:<5>\ntwice", results[2].message)
        // What is not of the project is left out of the calls.
        assertEquals(
            listOf("java.lang.AssertionError: expected:<6> but was:<5>", "twice", "    at shop.CartTest.adds(CartTest.kt:12)"),
            results[2].report(),
        )
    }

    @Test
    fun aMultiplatformTestIsNamedWithoutItsTarget() {
        fun parse(task: String, vararg cases: Pair<String, String>) = TestReports.parse(
            "/p/build/test-results/$task/TEST-x.xml",
            "<testsuite>" + cases.joinToString("") { (name, type) -> "<testcase name=\"$name\" classname=\"$type\" time=\"0.0\"/>" } + "</testsuite>",
        ).lines()
        assertEquals(
            listOf("Passed demo.ATest | adds | adds", "Passed demo.ATest | a name (twice) | a name (twice)"),
            parse("linuxX64Test", "adds[linuxX64]" to "linuxX64Test.demo.ATest", "a name (twice)[linuxX64]" to "linuxX64Test.demo.ATest"),
        )
        assertEquals(
            listOf("Passed demo.ATest | adds | adds"),
            parse("wasmJsBrowserTest", "adds[wasmJs, browser, ChromeHeadless159.0.0.0, Linux0.0.0]" to "wasmJsBrowserTest.demo.ATest"),
        )
        // Brackets that only some have are of the test's own name.
        assertEquals(
            listOf("Passed demo.ATest | one[a] | one[a]", "Passed demo.ATest | two | two"),
            parse("test", "one[a]" to "demo.ATest", "two" to "demo.ATest"),
        )
    }

    @Test
    fun aTestThatShowsAnotherNameIsFoundInItsTrace() {
        fun case(name: String, trace: String?) = "<testcase name='$name' classname='shop.CartTest' time='0'>" + (if (trace == null) "" else "<failure>x\n$trace</failure>") + "</testcase>"
        val text = "<testsuite>" +
            case("[1] Tea, 3", null) +
            case("[2] Tea, 4", "\tat shop.CartTest.check(CartTest.java:30)\n\tat shop.CartTest.counts(CartTest.java:18)\n\tat java.base/x.Y.z(Y.java:1)") +
            case("[3] Tea, 5", "\tat shop.Cart.add(Cart.java:3)") +
            case("costs nothing when empty", "\tat shop.CartTest.empty(CartTest.java:9)") +
            case("a name of its own", "\tat shop.CartTest.check(CartTest.kt:30)\n\tat shop.CartTest.a name of its own(CartTest.kt:9)") +
            // Its body is a coroutine: only a helper's call is in the class itself.
            case("waits", "\tat shop.CartTest.check(CartTest.kt:30)\n\tat shop.CartTest${'$'}waits${'$'}1.invokeSuspend(CartTest.kt:9)") +
            "</testsuite>"
        val results = TestReports.parse("/p/build/test-results/test/TEST-shop.CartTest.xml", text)
        assertEquals(listOf("", "counts", "", "empty", "a name of its own", "waits"), results.map { it.method })
        // One that cannot be named has its class run.
        val task = TestTask(TestTool.Gradle, "run", "/p/out")
        assertEquals("run --tests shop.CartTest", RunTarget("a", "", "/p", "", task).only(listOf(results[2])).command)
    }

    @Test
    fun whatDotnetWrites() {
        val text = """
            <?xml version="1.0" encoding="utf-8"?>
            <TestRun id="1" name="me@box" xmlns="http://microsoft.com/schemas/VisualStudio/TeamTest/2010">
              <Times creation="2026-12-24T14:00:00.0000000+01:00" />
              <Results>
                <UnitTestResult executionId="e1" testId="t1" testName="Shop.Tests.CartTests.AddsUp" duration="00:00:01.5000000" outcome="Failed">
                  <Output>
                    <StdOut>noise</StdOut>
                    <ErrorInfo>
                      <Message>Assert.Equal() Failure: Values differ
            Expected: 6
            Actual:   5</Message>
                      <StackTrace>   at Shop.Tests.CartTests.AddsUp() in /s/Tests/CartTests.cs:line 12
               at System.RuntimeMethodHandle.InvokeMethod(Object target)</StackTrace>
                    </ErrorInfo>
                  </Output>
                </UnitTestResult>
                <UnitTestResult testId="t2" testName="Shop.Tests.CartTests+Empty.Counts(a: 1, b: 2.5)" duration="00:00:00.0010000" outcome="Passed" />
                <UnitTestResult testId="t3" testName="Shop.Tests.CartTests.Later" outcome="NotExecuted" />
              </Results>
              <TestDefinitions>
                <UnitTest name="Shop.Tests.CartTests.AddsUp" id="t1"><TestMethod codeBase="x.dll" className="Shop.Tests.CartTests" name="AddsUp" /></UnitTest>
                <UnitTest name="Shop.Tests.CartTests+Empty.Counts(a: 1, b: 2.5)" id="t2"><TestMethod className="Shop.Tests.CartTests+Empty" name="Counts" /></UnitTest>
              </TestDefinitions>
            </TestRun>
        """.trimIndent()
        val results = TestReports.parse("/s/Tests/obj/kpui-editor/tests.trx", text)
        assertEquals(
            listOf(
                "Passed Shop.Tests.CartTests${'$'}Empty | Counts(a: 1, b: 2.5) | Counts",
                "Failed Shop.Tests.CartTests | AddsUp | AddsUp",
                "Skipped Shop.Tests.CartTests | Later | Later",
            ),
            results.lines(),
        )
        assertEquals(1.5, results[1].seconds)
        assertEquals(
            listOf("Assert.Equal() Failure: Values differ", "Expected: 6", "Actual:   5", "   at Shop.Tests.CartTests.AddsUp() in /s/Tests/CartTests.cs:line 12"),
            results[1].report(),
        )
    }

    @Test
    fun whatIsBrokenOffIsReadAsFarAsItGoes() {
        val whole = "<testsuite><testcase name='a' classname='A' time='1'/><testcase name='b' classname='A'><failure message='x'>why</failure></testcase></testsuite>"
        for (length in whole.indices) TestReports.parse("/t/a.xml", whole.take(length))
        assertEquals(listOf("Passed A | a | a"), TestReports.parse("/t/a.xml", whole.take(whole.length - 30)).lines())
        assertTrue(TestReports.parse("/t/a.trx", "not xml & <").isEmpty())
    }

    private fun suite(type: String, name: String, time: Int = 1) = "<testsuite time='$time'><testcase name='$name' classname='$type' time='0'/></testsuite>"

    @Test
    fun onlyWhatThisRunWroteCounts() = runTest {
        val disk = TestDisk("/p/out/TEST-A.xml" to suite("A", "old"), "/p/out/TEST-B.xml" to suite("B", "b"), "/p/out/binary/output.bin" to "x")
        val maven = TestReports(disk, TestTask(TestTool.Maven, "mvn test", "/p/out"))
        maven.remember()
        // Nothing was written, as when the code does not compile.
        assertEquals(emptyList(), maven.read(success = false))
        disk.contents["/p/out/TEST-A.xml"] = suite("A", "old", time = 2)
        disk.contents["/p/out/TEST-C.xml"] = suite("C", "new")
        assertEquals(listOf("Passed A | old | old", "Passed C | new | new"), maven.read(success = true).lines())

        // Gradle puts the very same files back from its build cache.
        val gradle = TestReports(disk, TestTask(TestTool.Gradle, "./gradlew :test", "/p/out"))
        gradle.remember()
        assertEquals(emptyList(), gradle.read(success = false))
        assertEquals(3, gradle.read(success = true).size)
        // Of all targets at once, each in a folder of its own.
        val all = TestReports(disk, TestTask(TestTool.Gradle, "./gradlew :allTests", "/p"))
        assertEquals(3, all.read(success = true).size)
        val none = TestReports(disk, TestTask(TestTool.Gradle, "./gradlew :test", "/nowhere"))
        none.remember()
        assertEquals(emptyList(), none.read(success = true))
    }

    @Test
    fun theFailedOnesRunOnceMore() {
        val failed = listOf(
            TestResult("shop.CartTest", "adds", "adds", TestState.Failed),
            TestResult("shop.CartTest${'$'}Empty", "counts[1]", "counts", TestState.Failed),
            TestResult("shop.CartTest${'$'}Empty", "counts[2]", "counts", TestState.Failed),
        )
        fun again(tool: TestTool) = RunTarget("CartTest", "", "/p", "/p/CartTest.kt", TestTask(tool, "run", "/p/out")).only(failed)
        assertEquals("run --tests shop.CartTest.adds --tests 'shop.CartTest${'$'}Empty.counts'", again(TestTool.Gradle).command)
        assertEquals("run -Dtest='CartTest#adds,CartTest${'$'}Empty#counts'", again(TestTool.Maven).command)
        assertEquals("run --filter 'FullyQualifiedName~shop.CartTest.adds|FullyQualifiedName~shop.CartTest+Empty.counts'", again(TestTool.DotNet).command)
        // Again and again it is the same tab.
        assertEquals("CartTest (failed)", again(TestTool.Gradle).name)
        assertEquals("CartTest (failed)", again(TestTool.Gradle).only(failed).name)
    }
}
