package dev.kpui.editor.model

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlinx.coroutines.test.runTest

class RunPlacesTest {
    private fun places(name: String, text: String): List<String> {
        val rope = Rope.of(text)
        val lines = Highlighter(rope, Tokenizer.forFile(name))
        return (0 until rope.lineCount).mapNotNull { RunPlaces.at(name, rope, lines, it) }
            .map { "${it.line + 1} ${it.kind} ${(listOf(it.inPackage).filter(String::isNotEmpty) + it.classes + it.name).joinToString("/")}" }
    }

    private fun around(name: String, text: String): RunPlace? {
        val at = text.indexOf('|')
        val rope = Rope.of(text.removeRange(at, at + 1))
        return RunPlaces.around(name, rope, Highlighter(rope, Tokenizer.forFile(name)), rope.lineOf(at))
    }

    @Test
    fun aProgramOfEachLanguage() {
        assertEquals(listOf("3 Program demo.app/App.kt"), places("App.kt", "package demo.app\n\nfun main() {\n    println(\"fun main()\")\n}\n"))
        assertEquals(listOf("1 Program App.kt"), places("App.kt", "suspend fun main(args: Array<String>) = run()\n"))
        assertEquals(listOf("2 Program App/App.java"), places("App.java", "public class App {\n    public static void main(String[] args) {\n    }\n}\n"))
        assertEquals(listOf("5 Program Shop/Program/Main.cs"), places("Main.cs", "namespace Shop;\n\nclass Program\n{\n    static async Task Main(string[] args)\n    {\n    }\n}\n"))
        assertEquals(listOf("3 Program a.cpp"), places("a.cpp", "#include <cstdio>\n\nint main(int argc, char** argv)\n{\n}\n"))
        assertEquals(listOf("4 Program a.py"), places("a.py", "def main():\n    pass\n\nif __name__ == \"__main__\":\n    main()\n"))
        assertEquals(listOf("1 Program build.sh"), places("build.sh", "#!/bin/bash\nmain() {\n"))
    }

    @Test
    fun whatOnlyLooksLikeOne() {
        assertEquals(emptyList(), places("App.kt", "// fun main() {\n/*\nfun main() {\n*/\nval s = \"\"\"\nfun main() {\n\"\"\"\nclass A {\n    fun main() {}\n}\nfun mainly() {}\n"))
        assertEquals(emptyList(), places("notes.md", "fun main() {\n"))
        assertEquals(emptyList(), places("build.sh", ""))
        assertEquals(emptyList(), places("a.c", "int main_loop(void) {}\n  main(1);\n"))
    }

    @Test
    fun theProgramOfStatementsAtTheTop() {
        assertEquals(
            listOf("5 Program Program.cs"),
            places("Program.cs", "using System;\n// Says hello.\nusing Shop.Model;\n\nConsole.WriteLine(\"Hello\");\nvar x = 1;\n"),
        )
        assertEquals(listOf("2 Program Program.cs"), places("Program.cs", "using System;\nusing var db = new ShopContext();\n"))
        assertEquals(emptyList(), places("Program.cs", "using System;\nnamespace Shop;\npublic class A { }\n"))
        assertEquals(emptyList(), places("Other.cs", "Console.WriteLine(\"Hello\");\n"))
    }

    @Test
    fun testsOfKotlinAndJava() {
        val text = """
            package demo

            class CartTest(
                private val x: Int,
            ) : Base() {
                @Test
                fun adds() {
                    val fun1 = 1
                }

                /** Of names. */
                @Test
                @Ignore("later")
                fun `takes a long name`() = runTest {
                }

                private fun helper() {}

                @Nested
                inner class Empty {
                    @Test fun hasNoTotal() {}
                }
            }

            class Fake {
                fun nothing() {}
            }
        """.trimIndent()
        assertEquals(
            listOf(
                "3 TestClass demo/CartTest", "7 Test demo/CartTest/adds", "14 Test demo/CartTest/takes a long name",
                "20 TestClass demo/CartTest/Empty", "21 Test demo/CartTest/Empty/hasNoTotal",
            ),
            places("CartTest.kt", text),
        )
        assertEquals(
            listOf("1 TestClass CartTest", "3 Test CartTest/adds"),
            places("CartTest.java", "class CartTest {\n    @org.junit.jupiter.api.Test\n    void adds() {\n    }\n    void helper() {}\n}\n"),
        )
    }

    @Test
    fun testsOfCSharp() {
        val text = """
            namespace Shop.Tests
            {
                public class CartTests : IDisposable
                {
                    private int[] numbers = [1, 2];

                    [Fact]
                    public void AddsUp()
                    {
                    }

                    [Theory]
                    [InlineData(1, 2)]
                    public async Task Counts(int a, int b)
                    {
                    }

                    [Obsolete]
                    public void Dispose()
                    {
                    }
                }
            }
        """.trimIndent()
        assertEquals(
            listOf("3 TestClass Shop.Tests/CartTests", "8 Test Shop.Tests/CartTests/AddsUp", "14 Test Shop.Tests/CartTests/Counts"),
            places("CartTests.cs", text),
        )
    }

    @Test
    fun whatTheCaretIsIn() {
        val head = "class ATest {\n    val x = 1\n\n    @Test\n    fun one() {\n        if (x > 0) {\n            check(x)\n        }\n"
        assertEquals("one", around("A.kt", "$head        |done()\n    }\n}\n")?.name)
        assertEquals("one", around("A.kt", head.replace("@Test", "@Te|st") + "    }\n}\n")?.name, "on its annotation")
        assertEquals("one", around("A.kt", "$head    }|\n}\n")?.name, "on its last line")
        assertEquals("ATest", around("A.kt", "$head    }\n\n    fun helper() {\n        he|lp()\n    }\n}\n")?.name, "beside the tests")
        assertEquals("ATest", around("A.kt", head.replace("x = 1", "x = |1") + "    }\n}\n")?.name)
        // Outside of them it is the file's program, from anywhere in it.
        assertEquals(RunKind.Program, around("A.kt", "$head    }\n}\n\nfun main() {}\n\nfun other() {\n    |\n}\n")?.kind)
        assertNull(around("A.kt", "val x = |1\n"))
        // A script runs without a `main` too.
        assertEquals(RunPlace(0, RunKind.Program, "a.py"), around("a.py", "x = 1\ny = |2\n"))
        assertEquals(RunPlace(0, RunKind.Program, "a.ts"), around("a.ts", "|"))
    }

    private suspend fun command(disk: TestDisk, path: String, kind: RunKind = RunKind.Program): String? {
        val rope = Rope.of(disk.read(path))
        val lines = Highlighter(rope, Tokenizer.forFile(PathText.name(path)))
        val place = (0 until rope.lineCount).firstNotNullOf { line -> RunPlaces.at(PathText.name(path), rope, lines, line)?.takeIf { it.kind == kind } }
        return RunCommands(disk).of(path, place)?.let { "${it.folder}> ${it.command}" }
    }

    @Test
    fun gradleRunsTheTaskOfTheFilesModule() = runTest {
        val main = "package demo\nfun main() {}\n"
        val test = "package demo\nclass ATest {\n    @Test\n    fun `one two`() {}\n}\n"
        val disk = TestDisk(
            "/p/settings.gradle.kts" to "", "/p/gradlew" to "", "/p/build.gradle.kts" to "",
            "/p/app/build.gradle.kts" to "plugins { kotlin(\"jvm\"); application }",
            "/p/app/src/main/kotlin/demo/App.kt" to main,
            "/p/app/src/test/kotlin/demo/ATest.kt" to test,
            "/p/libs/core/build.gradle.kts" to "plugins { kotlin(\"multiplatform\") }\nkotlin { jvm(\"desktop\"); linuxX64() }",
            "/p/libs/core/src/desktopMain/kotlin/demo/my-tool.kt" to main,
            "/p/libs/core/src/commonTest/kotlin/demo/ATest.kt" to test,
            "/p/libs/core/src/linuxX64Test/kotlin/demo/ATest.kt" to test,
            "/p/libs/native/build.gradle.kts" to "plugins { kotlin(\"multiplatform\") }\nkotlin { linuxX64(); wasmJs { browser() } }",
            "/p/libs/native/src/commonTest/kotlin/demo/ATest.kt" to test,
            "/p/libs/web/build.gradle.kts" to "plugins { kotlin(\"multiplatform\") }\nkotlin { wasmJs { browser() } }",
            "/p/libs/web/src/commonTest/kotlin/demo/ATest.kt" to test,
            "/q/build.gradle" to "", "/q/src/main/java/A.java" to "class A {\n    static void main(String[] a) {}\n}\n",
        )
        assertEquals("/p> ./gradlew :app:run", command(disk, "/p/app/src/main/kotlin/demo/App.kt"))
        assertEquals("/p> ./gradlew :app:cleanTest :app:test --tests 'demo.ATest.one two'", command(disk, "/p/app/src/test/kotlin/demo/ATest.kt", RunKind.Test))
        assertEquals("/p> ./gradlew :libs:core:desktopRun -DmainClass=demo.My_toolKt", command(disk, "/p/libs/core/src/desktopMain/kotlin/demo/my-tool.kt"))
        assertEquals("/p> ./gradlew :libs:core:cleanDesktopTest :libs:core:desktopTest --tests demo.ATest", command(disk, "/p/libs/core/src/commonTest/kotlin/demo/ATest.kt", RunKind.TestClass))
        assertEquals("/p> ./gradlew :libs:core:cleanLinuxX64Test :libs:core:linuxX64Test --tests demo.ATest", command(disk, "/p/libs/core/src/linuxX64Test/kotlin/demo/ATest.kt", RunKind.TestClass))
        // Without a JVM target the machine's own, and else all, which take no single test.
        assertEquals("/p> ./gradlew :libs:native:cleanLinuxX64Test :libs:native:linuxX64Test --tests demo.ATest", command(disk, "/p/libs/native/src/commonTest/kotlin/demo/ATest.kt", RunKind.TestClass))
        assertEquals("/p> ./gradlew :libs:web:allTests", command(disk, "/p/libs/web/src/commonTest/kotlin/demo/ATest.kt", RunKind.TestClass))
        assertEquals("/q> gradle :run", command(disk, "/q/src/main/java/A.java"))
    }

    @Test
    fun theOtherBuildTools() = runTest {
        val disk = TestDisk(
            "/m/pom.xml" to "", "/m/src/main/java/demo/A.java" to "package demo;\nclass A {\n    static void main(String[] a) {}\n}\n",
            "/m/src/test/java/demo/ATest.java" to "package demo;\nclass ATest {\n    @Test\n    void one() {}\n}\n",
            "/s/Shop.sln" to "", "/s/App/My App.csproj" to "", "/s/App/Program.cs" to "Console.WriteLine();\n",
            "/s/Tests/Tests.csproj" to "", "/s/Tests/Unit/ATest.cs" to "namespace Shop.Tests;\npublic class ATest\n{\n    [Fact]\n    public void One()\n    {\n    }\n}\n",
            "/c/CMakeLists.txt" to "project(demo)\nadd_subdirectory(tools)\n",
            "/c/tools/CMakeLists.txt" to "add_executable(tool\n    src/main.cpp src/other.cpp)\n",
            "/c/tools/src/main.cpp" to "int main() {}\n",
        )
        val trx = "--logger 'trx;LogFileName=tests.trx' --logger 'console;verbosity=normal' --results-directory obj/kpui-editor"
        assertEquals("/m> mvn -q compile exec:java -Dexec.mainClass=demo.A", command(disk, "/m/src/main/java/demo/A.java"))
        assertEquals("/m> mvn test -Dtest='ATest#one'", command(disk, "/m/src/test/java/demo/ATest.java", RunKind.Test))
        assertEquals("/s/App> dotnet run --project 'My App.csproj'", command(disk, "/s/App/Program.cs"))
        assertEquals("/s/Tests> dotnet test Tests.csproj $trx --filter 'FullyQualifiedName~Shop.Tests.ATest.One'", command(disk, "/s/Tests/Unit/ATest.cs", RunKind.Test))
        assertEquals("/s/Tests> dotnet test Tests.csproj $trx --filter 'FullyQualifiedName~Shop.Tests.ATest.|FullyQualifiedName~Shop.Tests.ATest+'", command(disk, "/s/Tests/Unit/ATest.cs", RunKind.TestClass))
        assertEquals("/c> cmake -S . -B build && cmake --build build --target tool && ./build/tools/tool", command(disk, "/c/tools/src/main.cpp"))
    }

    @Test
    fun aFileOnItsOwn() = runTest {
        val disk = TestDisk(
            "/x/it's.c" to "int main() {}\n", "/x/A.java" to "class A {\n    static void main(String[] a) {}\n}\n",
            "/x/a.py" to "if __name__ == '__main__':\n    pass\n", "/x/a.sh" to "#!/usr/bin/env bash\n", "/x/b.fish" to "echo hi\n",
            "/x/ATest.kt" to "class ATest {\n    @Test\n    fun one() {}\n}\n",
            "/v/.venv/bin/python" to "", "/v/src/a.py" to "if __name__ == '__main__':\n    pass\n",
        )
        assertEquals(
            "/x> out=\$(mktemp -d); trap 'rm -rf \"\$out\"' EXIT; cc -Wall -g 'it'\\''s.c' -o \"\$out/run\" -lm && \"\$out/run\"",
            command(disk, "/x/it's.c"),
        )
        assertEquals("/x> java A.java", command(disk, "/x/A.java"))
        assertEquals("/x> python3 a.py", command(disk, "/x/a.py"))
        assertEquals("/v/src> /v/.venv/bin/python a.py", command(disk, "/v/src/a.py"))
        assertEquals("/x> /usr/bin/env bash a.sh", command(disk, "/x/a.sh"))
        assertEquals("/x> fish b.fish", command(disk, "/x/b.fish"))
        assertNull(command(disk, "/x/ATest.kt", RunKind.Test), "a test needs a build that knows its library")
    }
}
