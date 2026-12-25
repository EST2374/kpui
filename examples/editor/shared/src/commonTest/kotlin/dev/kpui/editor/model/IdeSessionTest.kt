package dev.kpui.editor.model

import dev.kpui.editor.model.debug.Breakpoint
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class IdeSessionTest {
    @Test
    fun aSessionReadsBackWhatItWrote() {
        val root = "content://com.android.externalstorage.documents/tree/primary%3AWork%2Fkpui"
        val app = "$root/document/primary%3AWork%2Fkpui%2FApp.kt"
        val readme = "$root/document/primary%3AWork%2Fkpui%2FREADME.md"
        val session = IdeSession(root, listOf(app, readme), front = app, carets = mapOf(app to IdeSession.Caret(12, 4)))
        assertEquals(session, IdeSession.decode(session.encode()))
        assertEquals(IdeSession("/p", emptyList(), null), IdeSession.decode(IdeSession("/p", emptyList(), null).encode()))
    }

    @Test
    fun whatRanIsKept() {
        val runs = listOf(
            RunTarget("CartTest", "./gradlew :test --tests a.B --info", "/p", "/p/src/B.kt", TestTask(TestTool.Gradle, "./gradlew :test", "/p/build/x"), "./gradlew :test --tests a.B"),
            RunTarget("a.sh", "sh a.sh one 'two three'", "/p", "/p/a.sh", made = "sh a.sh"),
        )
        val session = IdeSession("/p", emptyList(), null, runs = runs)
        assertEquals(session, IdeSession.decode(session.encode()))
        // A name that would break the lines is left out, and so is a line that is no run.
        val odd = RunTarget("a\tb.sh", "sh 'a\tb.sh'", "/p")
        assertEquals(session, IdeSession.decode(session.copy(runs = listOf(odd) + runs).encode() + "run\tx\n"))
    }

    @Test
    fun bookmarksAreKeptAlsoOfClosedFiles() {
        val marks = mapOf("/p/a.kt" to listOf(Bookmark(0, "package a"), Bookmark(12, "")), "/p/closed.kt" to listOf(Bookmark(3, "fun x() { }")))
        val session = IdeSession("/p", listOf("/p/a.kt"), "/p/a.kt", bookmarks = marks)
        assertEquals(session, IdeSession.decode(session.encode()))
        assertEquals(session, IdeSession.decode(session.encode() + "mark\nmark\t/p/a.kt\tx\ty\nmark\t/p/a.kt\t-1\ty\n"))
        assertEquals(mapOf("/q/a.kt" to marks.getValue("/p/a.kt")), session.relocated("/q") { if ("closed" in it) null else it.replace("/p", "/q") }.bookmarks)
    }

    @Test
    fun breakpointsAreKeptBesideTheBookmarks() {
        val stops = mapOf("/p/a.kt" to listOf(Breakpoint(Bookmark(7, "sum += price"), "price > 10 && name == \"Tea\""), Breakpoint(Bookmark(9, "}"))), "/p/closed.kt" to listOf(Breakpoint(Bookmark(3, "println()"))))
        val session = IdeSession("/p", listOf("/p/a.kt"), "/p/a.kt", bookmarks = mapOf("/p/a.kt" to listOf(Bookmark(0, "package a"))), breakpoints = stops)
        assertEquals(session, IdeSession.decode(session.encode()))
        assertEquals(mapOf("/q/a.kt" to stops.getValue("/p/a.kt")), session.relocated("/q") { if ("closed" in it) null else it.replace("/p", "/q") }.breakpoints)
    }

    @Test
    fun brokenTextGivesNoSessionOrLeavesOutWhatIsBroken() {
        assertNull(IdeSession.decode(""))
        assertNull(IdeSession.decode("file\t/p/a.kt\n"))
        val session = IdeSession.decode("root\t/p\nfile\t/p/a.kt\tx\t1\nfront\t/p/gone.kt\nmore\tstuff\n")
        assertEquals(IdeSession("/p", listOf("/p/a.kt"), front = null), session)
    }
}
