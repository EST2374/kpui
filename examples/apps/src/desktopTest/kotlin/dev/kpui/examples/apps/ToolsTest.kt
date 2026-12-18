package dev.kpui.examples.apps

import dev.kpui.*
import dev.kpui.desktop.HeadlessWindow
import dev.kpui.examples.apps.db.Database
import dev.kpui.examples.apps.db.DbModel
import dev.kpui.examples.apps.db.DbView
import dev.kpui.examples.apps.db.QueryResult
import dev.kpui.examples.apps.db.SampleDatabase
import dev.kpui.examples.apps.db.TableInfo
import dev.kpui.examples.apps.db.dbThemes
import dev.kpui.examples.apps.logs.LogLevel
import dev.kpui.examples.apps.logs.LogModel
import dev.kpui.examples.apps.logs.LogParser
import dev.kpui.examples.apps.logs.LogsView
import dev.kpui.examples.apps.logs.SampleLogs
import dev.kpui.examples.apps.logs.logsThemes
import kotlinx.coroutines.Dispatchers
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The log viewer and the database client: the desktop tools the README names. */
class ToolsTest {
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

    @Test
    fun theCommonFormatsAreTakenApart() {
        val logback = LogParser.parse("2026-12-18 21:26:01.123 WARN  [main] db.Pool - Slow query: 340 ms", 1, null)
        assertEquals("2026-12-18 21:26:01.123", logback.time)
        assertEquals(LogLevel.Warn, logback.level)
        assertEquals("db.Pool", logback.source)
        assertEquals("Slow query: 340 ms", logback.message)

        val logcat = LogParser.parse("12-18 21:26:01.123  1234  1250 E ActivityManager: ANR in dev.kpui", 2, null)
        assertEquals(LogLevel.Error, logcat.level)
        assertEquals("ActivityManager", logcat.source)
        assertEquals("ANR in dev.kpui", logcat.message)

        val python = LogParser.parse("2026-12-18T21:26:01Z INFO server: listening on :8080", 3, null)
        assertEquals(LogLevel.Info, python.level)
        assertEquals("server", python.source)

        val trace = LogParser.parse("\tat db.Pool.take(Pool.kt:88)", 4, logback)
        assertTrue(trace.continued)
        assertEquals(LogLevel.Warn, trace.level, "a stack trace takes the level of its line")

        assertEquals(LogLevel.Error, LogParser.parse("Exception in thread \"main\" java.lang.Error", 5, null).level)
        assertEquals(LogLevel.Info, LogParser.parse("Starting up", 6, null).level)
    }

    @Test
    fun linesArriveInPiecesAndTheFilterKeepsUp() {
        val model = LogModel("server.log")
        model.append("2026-12-18 10:00:00 INFO a - one\n2026-12-18 10:00:01 ERR")
        assertEquals(1, model.total, "half a line waits for its line break")
        model.append("OR b - two\n")
        assertEquals(2, model.total)
        model.showFrom(LogLevel.Warn)
        assertEquals(listOf("two"), model.shown.map { model.line(it).message })
        model.append("2026-12-18 10:00:02 ERROR c - three\n2026-12-18 10:00:03 INFO d - four\n")
        assertEquals(listOf("two", "three"), model.shown.map { model.line(it).message }, "new lines go through the filter too")
        model.filter("THREE")
        assertEquals(listOf("three"), model.shown.map { model.line(it).message })
        assertEquals(1, model.counts[LogLevel.Info.ordinal] - 1)
    }

    @Test
    fun theViewerFiltersAndShowsALine() {
        val model = LogModel("server.log")
        model.append(SampleLogs.text(2000))
        val window = HeadlessWindow(1000, 700, clock = VirtualClock()) { LogsView(model, logsThemes(ThemeMode.Light)) }
        host = window
        window.renderFrame()
        assertTrue(window.window.shows("${model.total} lines"))
        val built = window.window.find { it.text == "GET /api/notes/1 200 4 ms" }
        assertTrue(built.size < 60, "only the rows in view are built, not ${model.total}")

        window.window.click("level-error")
        window.renderFrame()
        // A list kept at its end builds the rows down there in the frame after it got there.
        window.renderFrame()
        assertTrue(model.shown.all { model.line(it).level == LogLevel.Error })
        assertTrue(window.window.shows("of ${model.total}"))
        window.window.clickText("Request /api/notes/2 failed")
        window.renderFrame()
        assertTrue(model.selected >= 0, "selected")
        window.renderFrame()
        assertTrue(window.window.shows("Line ${model.line(model.selected).number}"), "the line below the list")
        assertFalse(model.follow, "looking at a line stops following")

        model.filter("no such words")
        window.renderFrame()
        assertTrue(window.window.shows("No line matches the filter"))
    }

    @Test
    fun theClientOpensATableAndShowsACell() {
        val model = DbModel(SampleDatabase(), io = Dispatchers.Unconfined)
        val window = HeadlessWindow(1100, 720, clock = VirtualClock()) { DbView(model, dbThemes(ThemeMode.Light)) }
        host = window
        model.start()
        window.advance(0)
        window.renderFrame()
        assertTrue(window.window.shows("contacts"))
        window.window.click("table-contacts")
        window.advance(0)
        window.renderFrame()
        assertEquals("SELECT * FROM contacts", model.sql)
        assertTrue(window.window.shows("8 rows"))
        window.window.clickText("Clara Huber")
        window.renderFrame()
        assertEquals("Clara Huber", model.cellValue())
        assertTrue(window.window.shows("name, row 3"))
    }

    @Test
    fun aFailingStatementSaysWhy() {
        val model = DbModel(SampleDatabase(), io = Dispatchers.Unconfined)
        val window = HeadlessWindow(1100, 720, clock = VirtualClock()) { DbView(model, dbThemes(ThemeMode.Light)) }
        host = window
        model.start()
        model.sql = "SELECT * FROM nothing"
        window.advance(0)
        window.renderFrame()
        window.window.click("run")
        window.advance(0)
        window.renderFrame()
        assertTrue(window.window.shows("no such table: nothing"))
        assertNull(model.result)
        assertEquals(listOf("SELECT * FROM nothing"), model.history)
    }

    @Test
    fun aChangeReadsTheTablesAgain() {
        var made = false
        val database = object : Database {
            override val name = "test.db"
            override fun tables() = if (made) listOf(TableInfo("t", rows = 0)) else emptyList()
            override fun run(sql: String, limit: Int): QueryResult {
                made = true
                return QueryResult(emptyList(), emptyList(), changed = 0)
            }
        }
        val model = DbModel(database, io = Dispatchers.Unconfined)
        val window = HeadlessWindow(390, 800, clock = VirtualClock()) { DbView(model, dbThemes(ThemeMode.Light)) }
        host = window
        model.start()
        model.sql = "CREATE TABLE t (x)"
        model.run()
        window.advance(0)
        window.renderFrame()
        assertEquals(listOf("t"), model.tables.map { it.name })
        assertTrue(window.window.shows("0 rows changed"))
    }

    @Test
    fun namesAreQuotedWhereTheyNeedIt() {
        assertEquals("notes", DbModel.quote("notes"))
        assertEquals("\"my table\"", DbModel.quote("my table"))
        assertEquals("\"a\"\"b\"", DbModel.quote("a\"b"))
    }
}
