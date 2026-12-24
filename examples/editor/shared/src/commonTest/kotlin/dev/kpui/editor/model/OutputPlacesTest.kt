package dev.kpui.editor.model

import kotlin.test.Test
import kotlin.test.assertEquals

class OutputPlacesTest {
    // What is underlined, the path, and where in it.
    private fun found(line: String): List<String> =
        OutputPlaces.find(line).map { "${line.substring(it.start, it.end)} = ${it.path} ${it.line}:${it.column}" }

    @Test
    fun compilersNameAFileWithItsLineAndColumn() {
        assertEquals(
            listOf("file:///work/my%20app/M%C3%A4in.kt:12:5 = /work/my app/Mäin.kt 12:5"),
            found("e: file:///work/my%20app/M%C3%A4in.kt:12:5 Unresolved reference 'x'."),
        )
        assertEquals(listOf("/work/App.kt: (12, 5) = /work/App.kt 12:5"), found("e: /work/App.kt: (12, 5): Expecting ')'"))
        assertEquals(listOf("src/a.c:3:1 = src/a.c 3:1"), found("src/a.c:3:1: error: expected ';'"))
        assertEquals(listOf("/w/Cart.cs(12,5) = /w/Cart.cs 12:5", "/w/shop.csproj = /w/shop.csproj 0:0"), found("/w/Cart.cs(12,5): error CS1002: ; expected [/w/shop.csproj]"))
        assertEquals(listOf("build.gradle.kts:7 = build.gradle.kts 7:0"), found("build.gradle.kts:7: warning"))
    }

    @Test
    fun stackTracesNameAFileWithItsLine() {
        assertEquals("Main.kt:42 = Main.kt 42:0", found("\tat dev.kpui.MainKt.main(Main.kt:42)").last())
        assertEquals("/w/Cart.cs:line 12 = /w/Cart.cs 12:0", found("   at Shop.Cart.Add(Item i) in /w/Cart.cs:line 12").last())
        assertEquals(listOf("\"/w/my tool.py\", line 12 = /w/my tool.py 12:0"), found("  File \"/w/my tool.py\", line 12, in <module>"))
    }

    @Test
    fun otherOutputNamesFilesToo() {
        assertEquals(listOf("src/Main.kt = src/Main.kt 0:0"), found("\tmodified:   src/Main.kt"))
        assertEquals(listOf("App.kt = App.kt 0:0"), found("I changed App.kt."))
        assertEquals(listOf("./src/Main.kt:3 = ./src/Main.kt 3:0"), found("./src/Main.kt:3:fun main() {").take(1))
        assertEquals(listOf("my notes.txt = my notes.txt 0:0"), found("cat: \"my notes.txt\" is empty"))
        assertEquals(listOf("bin/run = bin/run 0:0"), found("bin/run"))
    }

    @Test
    fun numbersAndWebAddressesAreNoFiles() {
        assertEquals(emptyList(), found("BUILD SUCCESSFUL in 1.8s, 12/40 tasks, see https://kpui.dev/docs/a.html").filter { "kpui.dev" in it || "12/40" in it })
        assertEquals(emptyList(), found("Kotlin 2.4 ... done. / .. ."))
        assertEquals(emptyList(), found(""))
    }

    @Test
    fun aLongLineIsLookedThroughInTime() {
        assertEquals(emptyList(), OutputPlaces.find("x".repeat(20_000)))
        assertEquals(40, OutputPlaces.find("a/b.c ".repeat(5_000)).size)
    }

    @Test
    fun aRelativePathIsLookedForWhereTheProgramRuns() {
        assertEquals(listOf("/w/app/src/A.kt", "/w/src/A.kt"), OutputPlaces.candidates("src/A.kt", listOf("/w/app", "/w")))
        assertEquals(listOf("/w/B.kt"), OutputPlaces.candidates("../B.kt", listOf("/w/app")))
        assertEquals(listOf("/etc/hosts"), OutputPlaces.candidates("/etc/./hosts", listOf("/w")))
        assertEquals(listOf("/w/b/src/A.kt", "/w/src/A.kt"), OutputPlaces.candidates("b/src/A.kt", listOf("/w")))
    }

    @Test
    fun aNameAloneIsFoundInTheProject() {
        val files = listOf("Main.kt", "app/src/Main.kt", "app/src/OtherMain.kt").map { FileIndex.File("/w/$it", it) }
        assertEquals(listOf("Main.kt", "app/src/Main.kt"), OutputPlaces.ending("Main.kt", files).map { it.relative })
        assertEquals(listOf("app/src/Main.kt"), OutputPlaces.ending("./src/Main.kt", files).map { it.relative })
        assertEquals(emptyList(), OutputPlaces.ending("../Main.kt", files))
    }
}
