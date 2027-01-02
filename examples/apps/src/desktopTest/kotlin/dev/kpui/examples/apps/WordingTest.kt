package dev.kpui.examples.apps

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * How the apps write what they show, read from their sources: what a look at one page does not
 * catch, since each page is right by itself and only differs from the others.
 */
class WordingTest {
    // The tests of a Gradle module run in its folder.
    private val sources = listOf("src/commonMain/kotlin", "src/jvmMain/kotlin", "../backend-client/src/commonMain/kotlin", "../android/src/main/kotlin")
        .flatMap { File(it).walkTopDown().filter { file -> file.extension == "kt" } }

    private class Line(val where: String, val code: String)

    /** The lines of code, without comments. */
    private fun lines(): List<Line> = sources.flatMap { file ->
        file.readLines().mapIndexedNotNull { index, line ->
            val start = line.trimStart()
            if (start.startsWith("//") || start.startsWith("*") || start.startsWith("/*")) null else Line("${file.name}:${index + 1}", line)
        }
    }

    private val texts = Regex("\"((?:[^\"\\\\]|\\\\.)*)\"")

    /** The texts in the code that [wrong] finds something in, with their places. */
    private fun texts(wrong: (String) -> Boolean): List<String> =
        lines().flatMap { line -> texts.findAll(line.code).map { it.groupValues[1] }.filter(wrong).map { "${line.where} \"$it\"" } }

    @Test
    fun theSourcesAreRead() {
        assertTrue(sources.size > 300, "${sources.size} files")
    }

    @Test
    fun whatGoesOnEndsWithOneSignAndNotThreeDots() {
        // "..." after a word or a space, as in "Searching..."; a log's own line is no text of an app.
        assertEquals(emptyList(), texts { Regex("[\\p{L} ]\\.\\.\\.$").containsMatchIn(it) })
    }

    @Test
    fun aPercentageHasNoSpaceBeforeItsSign() {
        // A remainder in a template has the space too, but a number or a bracket after it.
        assertEquals(emptyList(), texts { Regex("[\\d}][ \\u00a0\\u202f]%(?![ \\w(])").containsMatchIn(it) })
    }

    @Test
    fun signsAreDrawnAndNoCharacters() {
        // A font that has no such character shows a box in its place, as the calendar's done tasks did.
        assertEquals(emptyList(), texts { Regex("[▴▾‹›✓✗○●⚙↗]").containsMatchIn(it) })
    }

    @Test
    fun anAppsSharedSignsAreDrawnInOnePlace() {
        val shared = with(AppIcons) { listOf(Back, Plus, Minus, Close, Edit, Search, Check, Chevron, ChevronDown, ChevronUp, Trash, Share, Settings, Refresh, Sync, MoreVertical) }
        val elsewhere = lines().filter { !it.where.startsWith("Common.kt") }.filter { line -> shared.any { "\"$it\"" in line.code } }.map { it.where }
        // The account's pages are in a module below the apps and draw their own way back.
        assertEquals(emptyList(), elsewhere.filterNot { it.startsWith("AccountView.kt") })
    }
}
