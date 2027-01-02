package dev.kpui.examples.apps

import dev.kpui.*
import dev.kpui.desktop.HeadlessWindow
import dev.kpui.examples.apps.db.Database
import dev.kpui.examples.apps.db.DatabaseError
import dev.kpui.examples.apps.db.DbModel
import dev.kpui.examples.apps.db.DbView
import dev.kpui.examples.apps.db.QueryResult
import dev.kpui.examples.apps.db.SampleDatabase
import dev.kpui.examples.apps.db.SqliteEdits
import dev.kpui.examples.apps.db.TableInfo
import dev.kpui.examples.apps.db.dbThemes
import dev.kpui.examples.apps.logs.LogLevel
import dev.kpui.examples.apps.logs.LogLine
import dev.kpui.examples.apps.logs.LogModel
import dev.kpui.examples.apps.logs.LogParser
import dev.kpui.examples.apps.logs.LogsView
import dev.kpui.examples.apps.logs.SampleLogs
import dev.kpui.examples.apps.logs.logFile
import dev.kpui.examples.apps.logs.logsThemes
import dev.kpui.examples.apps.logs.open
import kotlinx.coroutines.Dispatchers
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration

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
    fun aLogcatLineIsTakenApartInOnePass() {
        val head = "12-18 21:26:01.123  1234  1250 I"
        fun parts(rest: String) = LogParser.parse(head + rest, 1, null).let { it.source to it.message }
        // The tag ends at the first ": "; blanks before that are no part of it, and it may be empty.
        assertEquals("Tag" to "a: b", parts(" Tag  : a: b"))
        assertEquals("a:b c" to "d", parts("\ta:b c: d"))
        assertEquals("" to "nothing", parts(" : nothing"))
        // Without ": ", or with a line break of another kind in it, it is a line like any other.
        assertEquals("" to "$head Tag:message", parts(" Tag:message"))
        assertEquals("" to "$head Ta\u2028g: message", parts(" Ta\u2028g: message"))
        // As one pattern a run of blanks was tried in every way: 4,000 took half a minute.
        val began = System.nanoTime()
        assertEquals("", LogParser.parse(head + " ".repeat(250_000), 1, null).source)
        assertEquals("Tag" to "late", parts(" Tag" + " ".repeat(250_000) + ": late"))
        assertEquals("" to "x", parts(" ".repeat(250_000) + ": x"))
        assertTrue(System.nanoTime() - began < 2_000_000_000L, "${(System.nanoTime() - began) / 1_000_000} ms")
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
        assertTrue(window.window.shows("No line matches."))
    }

    /** A row that is cut at the window's edge goes pale there, which says that it is swiped. */
    @Test
    fun theLevelsGoPaleWhereAPhoneCutsThem() {
        val model = LogModel("service.log").apply { append(SampleLogs.text(20_000)) }
        val window = HeadlessWindow(390, 700, clock = VirtualClock()) { LogsView(model, logsThemes(ThemeMode.Light)) }
        host = window
        window.renderFrame()
        val first = window.window.boundsOf("level-trace")
        val veils = window.window.scene.ops.filterIsInstance<DrawOp.Quad>().filter {
            it.fill != null && it.fill !is Color && it.bounds.width == 32f && it.bounds.y <= first.y && it.bounds.bottom >= first.bottom
        }
        assertEquals(1, veils.size, "one veil over the row's right end")
        assertTrue(veils.single().bounds.right <= 390f - 11f, "inside the window: ${veils.single().bounds}")
    }

    @Test
    fun theLevelsStayInsideAWindowOfAnyWidth() {
        // As many lines as the desktop's made-up log has: the counts in the levels have five digits.
        val model = LogModel("service.log").apply { append(SampleLogs.text(20_000)) }
        // A wide window, the half of a tiled screen (where the levels ran over the right edge),
        // a narrow window, a tablet and a phone.
        for (width in listOf(1200, 736, 640, 500, 390)) {
            val window = HeadlessWindow(width, 700, clock = VirtualClock()) { LogsView(model, logsThemes(ThemeMode.Light)) }
            window.renderFrame()
            val field = window.window.boundsOf("filter-field")
            val first = window.window.boundsOf("level-trace")
            // Swiped out of sight on a phone, the last level is not there to be found.
            val last = runCatching { window.window.boundsOf("level-error") }.getOrNull()
            assertTrue(field.x >= 11f && field.right <= width - 11f, "the field is inside $width: $field")
            val beside = first.y < field.bottom
            if (beside) {
                assertTrue(first.x >= field.right, "at $width the levels begin after the field: $first, $field")
                assertTrue(last != null && last.right <= width - 11f, "at $width the last level is inside: $last")
            } else {
                assertTrue(field.width > width - 30f, "at $width the field has its row to itself: $field")
                assertEquals(12f, first.x, 1f, "at $width the levels begin at the left")
                // Narrower than the levels, they are swiped through; else all of them are in sight.
                if (width >= 600) assertTrue(last != null && last.right <= width - 11f, "at $width the last level is inside: $last")
                else assertTrue(window.window.boundsOf("levels").right <= width - 11f, "at $width the row they are swiped in ends inside")
            }
            assertEquals(width >= 1000, beside, "at $width")
            window.dispose()
        }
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

    // -----------------------------------------------------------------------------------------
    // W11, the next steps: sorting, copying, editing in place, files, long logs
    // -----------------------------------------------------------------------------------------

    private fun client(width: Int = 1100, height: Int = 720, database: Database = SampleDatabase()): Pair<DbModel, HeadlessWindow> {
        val model = DbModel(database, io = Dispatchers.Unconfined, opener = { name, bytes -> PickedDatabase(name, bytes) })
        val window = HeadlessWindow(width, height, clock = VirtualClock()) { DbView(model, dbThemes(ThemeMode.Light)) }
        host = window
        model.start()
        window.advance(0)
        window.renderFrame()
        return model to window
    }

    private fun HeadlessWindow.open(table: String) {
        window.click("table-$table")
        advance(0)
        renderFrame()
    }

    private fun DbModel.shownColumn(column: Int, rows: Int = 3): List<String?> =
        List(rows) { result!!.rows[rowAt(it)][column] }

    // A double click on a text of the grid's rows; the same text may stand elsewhere too.
    private fun HeadlessWindow.doubleClickText(text: String) {
        val rows = window.boundsOf("rows")
        val found = window.find { it.text == text && it.bounds.y >= rows.y && it.bounds.x >= rows.x + 30f }.first()
        val x = found.bounds.x + found.bounds.width / 2
        val y = found.bounds.y + found.bounds.height / 2
        for (count in 1..2) {
            window.mouseDown(x, y, clickCount = count)
            window.mouseUp(x, y, clickCount = count)
        }
        renderFrame()
    }

    @Test
    fun aColumnSortsUpwardsDownwardsAndBack() {
        val (model, window) = client()
        window.open("contacts")
        window.window.click("column-1")
        window.renderFrame()
        assertEquals(listOf("Anna Berger", "Ben Fischer", "Clara Huber"), model.shownColumn(1))
        window.window.click("column-1")
        window.renderFrame()
        assertEquals(listOf("Hannah Bauer", "Greta Hofer", "Felix Steiner"), model.shownColumn(1))
        assertTrue(model.sort!!.descending)
        // The grid shows the sorted rows, numbered by where they stand now.
        val first = window.window.find { it.text == "Hannah Bauer" }.first().bounds.y
        assertTrue(first < window.window.find { it.text == "Greta Hofer" }.first().bounds.y)
        window.window.clickText("Hannah Bauer")
        window.renderFrame()
        assertTrue(window.window.shows("name, row 1"), "the row's place in the grid, not in the result")
        window.window.click("column-1")
        window.renderFrame()
        assertNull(model.sort)
        assertEquals(listOf("Anna Berger", "Ben Fischer", "Clara Huber"), model.shownColumn(1))
        assertTrue(window.window.shows("name, row 8"), "the cell looked at stays the same cell")
    }

    @Test
    fun sortingKnowsNumbersAndNull() {
        val (model, window) = client()
        window.open("notes")
        // Text would put "100" before "99"; and downwards the largest number comes first.
        val id = model.result!!.columns.indexOf("id")
        model.sortBy(id)
        model.sortBy(id)
        assertEquals(listOf("240", "239", "238"), model.shownColumn(id))
        // NULL sorts before every value, as in SQLite, and rows that compare equal keep their order.
        val folder = model.result!!.columns.indexOf("folder")
        model.sortBy(folder)
        assertEquals(listOf(null, null, null), model.shownColumn(folder))
        assertEquals(listOf("3", "6", "9"), model.shownColumn(id), "the NULL folders in the order they came")
        model.sortBy(folder)
        assertEquals(listOf("Work", "Work", "Work"), model.shownColumn(folder))
        assertEquals(listOf("1", "4", "7"), model.shownColumn(id))

        // A statement's result sorts too, and a new result starts unsorted.
        model.sql = "SELECT * FROM alarms"
        window.window.click("run")
        window.advance(0)
        window.renderFrame()
        assertNull(model.sort)
        window.window.click("column-1")
        window.window.click("column-1")
        window.renderFrame()
        assertEquals(listOf("13:15", "08:00", "06:30"), model.shownColumn(1))
    }

    @Test
    fun aCellIsCopiedWithItsButtonAndWithTheKeys() {
        val (model, window) = client()
        window.open("contacts")
        window.window.clickText("Clara Huber")
        window.renderFrame()
        window.window.click("cell-copy")
        window.renderFrame()
        assertEquals("Clara Huber", window.clipboardText)
        assertTrue(window.window.shows("Copied"), "the button says that it worked")
        window.advance(2000)
        window.renderFrame()
        assertFalse(window.window.shows("Copied"))

        // The press in the grid gave it the focus, so Ctrl+C is the cell's.
        window.window.clickText("+43 660 1234567")
        window.renderFrame()
        window.window.keyDown("c", Modifiers(control = true))
        assertEquals("+43 660 1234567", window.clipboardText)

        // NULL is copied as nothing.
        val email = model.result!!.columns.indexOf("email")
        model.select(1 to email)
        window.renderFrame()
        window.window.click("cell-copy")
        assertEquals("", window.clipboardText)
    }

    @Test
    fun aCellIsEditedWhereItStands() {
        val database = SampleDatabase()
        val (model, window) = client(database = database)
        window.open("contacts")
        assertTrue(model.editable)
        window.doubleClickText("Clara Huber")
        assertEquals(2 to 1, model.editing)
        assertEquals("Clara Huber", model.draft)
        // The field in the cell has the focus: typing goes there, Enter writes.
        window.renderFrame()
        window.window.textInput(" MSc")
        window.renderFrame()
        assertEquals("Clara Huber MSc", model.draft)
        window.window.keyDown(Keys.Enter)
        window.advance(0)
        window.renderFrame()
        assertNull(model.editing)
        assertTrue(window.window.shows("Clara Huber MSc"))
        assertEquals("Clara Huber MSc", database.run("SELECT * FROM contacts", 10).rows[2][1], "written to the database")

        // Escape gives the edit up, wherever the focus is.
        window.window.click("cell-edit")
        window.renderFrame()
        window.renderFrame()
        window.window.textInput("x")
        window.window.keyDown(Keys.Escape)
        window.renderFrame()
        assertNull(model.editing)
        assertEquals("Clara Huber MSc", model.cellValue())

        // Text that was not changed is not written.
        var written = 0
        val counting = object : Database by database {
            override fun set(table: String, key: String, column: String, value: String?) =
                database.set(table, key, column, value).also { written++ }
        }
        host?.dispose()
        val (second, other) = client(database = counting)
        other.open("contacts")
        second.edit(0, 1)
        second.commitEdit()
        other.advance(0)
        assertEquals(0, written)
        assertNull(second.editing)

        // NULL has a button of its own: an empty field writes an empty text.
        second.select(0 to 2)
        other.renderFrame()
        other.window.click("cell-null")
        other.advance(0)
        other.renderFrame()
        assertNull(second.cellValue())
        assertEquals(1, written)
        second.edit(0, 2)
        second.draft = ""
        second.commitEdit()
        other.advance(0)
        assertEquals("", second.cellValue())
    }

    @Test
    fun theCellLookedAtMovesWithTheKeys() {
        // A phone's width, so that the grid scrolls sideways too.
        val (model, window) = client(width = 390, height = 800)
        window.open("notes")
        val rows = model.result!!.rows.size
        val columns = model.result!!.columns.size
        // A press in the grid gives it the focus; without a cell looked at, a key takes the first.
        window.window.click("rows")
        model.select(null)
        window.renderFrame()
        fun key(key: String, modifiers: Modifiers = Modifiers.None) {
            assertTrue(window.window.keyDown(key, modifiers), "$key is the grid's")
            window.renderFrame()
            window.renderFrame()
        }
        // The cell looked at is in view, its row number and its value inside the grid.
        fun assertInView() {
            val (row, column) = model.cell!!
            val grid = window.window.boundsOf("grid")
            val list = window.window.boundsOf("rows")
            val number = (model.positionOf(row) + 1).toString()
            val shown = window.window.find { it.text == number && it.bounds.y >= list.y - 1f && it.bounds.y + it.bounds.height <= list.y + list.height + 1f }
            assertTrue(shown.isNotEmpty(), "row $number in view")
            val value = model.result!!.rows[row][column] ?: "NULL"
            val cell = window.window.find { it.text == value && kotlin.math.abs(it.bounds.y - shown.first().bounds.y) < 2f }
            assertTrue(cell.any { it.bounds.x >= grid.x - 1f && it.bounds.x + it.bounds.width <= grid.x + grid.width + 1f }, "$value in view")
        }
        key(Keys.Down)
        assertEquals(0 to 0, model.cell)
        key(Keys.Down)
        key(Keys.Right)
        key(Keys.Right)
        key(Keys.Left)
        assertEquals(1 to 1, model.cell)
        key(Keys.End)
        assertEquals(1 to columns - 1, model.cell, "End goes along the row")
        assertInView()
        key(Keys.Home)
        assertEquals(1 to 0, model.cell)
        assertInView()

        // A page is the rows in view, less one.
        key(Keys.PageDown)
        val page = model.cell!!.first - 1
        assertTrue(page in 5..40, "a page of $page rows")
        assertInView()
        key(Keys.PageDown)
        key(Keys.PageUp)
        assertEquals(1 + page to 0, model.cell)
        assertInView()

        // With Ctrl, Home and End are the first and last cell; the edges hold.
        key(Keys.End, Modifiers(control = true))
        assertEquals(rows - 1 to columns - 1, model.cell)
        assertInView()
        key(Keys.Down)
        key(Keys.Right)
        assertEquals(rows - 1 to columns - 1, model.cell)
        key(Keys.Home, Modifiers(control = true))
        assertEquals(0 to 0, model.cell)
        assertInView()
        key(Keys.Up)
        assertEquals(0 to 0, model.cell)

        // Two keys before a frame: the second starts from where the first asked the list to go.
        window.window.keyDown(Keys.End, Modifiers(control = true))
        window.window.keyDown(Keys.Up)
        window.renderFrame()
        window.renderFrame()
        assertEquals(rows - 2 to columns - 1, model.cell)
        assertInView()
        val list = window.window.boundsOf("rows")
        assertTrue(window.window.find { it.text == "$rows" && it.bounds.y + it.bounds.height <= list.y + list.height + 1f }.isNotEmpty(), "the last row stays in view")
        key(Keys.Home, Modifiers(control = true))

        // In a sorted grid the keys go by the rows as shown.
        model.sortBy(1)
        model.select(model.rowAt(0) to 1)
        window.renderFrame()
        key(Keys.Down)
        assertEquals(model.rowAt(1) to 1, model.cell)

        // Enter edits the cell, Enter saves, and the keys move on from there.
        key(Keys.Enter)
        assertEquals(model.cell, model.editing)
        window.window.textInput("!")
        window.renderFrame()
        val edited = model.cell!!
        key(Keys.Enter)
        window.advance(0)
        window.renderFrame()
        assertNull(model.editing)
        assertTrue(model.result!!.rows[edited.first][edited.second]!!.endsWith("!"))
        key(Keys.Down)
        assertEquals(model.rowAt(2) to 1, model.cell, "the grid has the keys again")
        key(Keys.Escape)
        assertNull(model.cell)
    }

    @Test
    fun whatTheDatabaseRefusesStaysInTheField() {
        val (model, window) = client()
        window.open("contacts")
        window.doubleClickText("3")
        assertEquals(2 to 0, model.editing)
        model.draft = "three"
        window.renderFrame()
        window.window.click("edit-save")
        window.advance(0)
        window.renderFrame()
        assertEquals("datatype mismatch", model.editError)
        assertTrue(window.window.shows("datatype mismatch"))
        assertEquals(2 to 0, model.editing, "the edit is still open, to be put right")
        assertEquals("3", model.cellValue())
        // A key that changes is followed: the row is found under its new key afterwards.
        model.draft = "30"
        window.window.click("edit-save")
        window.advance(0)
        assertEquals("30", model.cellValue())
        model.edit(2, 1)
        model.draft = "Clara"
        model.commitEdit()
        window.advance(0)
        assertNull(model.editError)
        assertEquals("Clara", model.cellValue())
    }

    @Test
    fun onlyATablesOwnRowsAreEdited() {
        val (model, window) = client()
        model.sql = "SELECT * FROM contacts LIMIT 3"
        window.window.click("run")
        window.advance(0)
        window.renderFrame()
        assertFalse(model.editable, "a statement's rows have no keys")
        window.doubleClickText("Clara Huber")
        assertNull(model.editing)
        assertEquals("Clara Huber", model.cellValue(), "a double click still looks at the cell")
        assertTrue(window.window.find { it.key == "cell-edit" }.isEmpty())
        assertTrue(window.window.find { it.key == "cell-copy" }.isNotEmpty())

        // The statement a table was opened with is that table again.
        window.open("contacts")
        window.window.click("run")
        window.advance(0)
        window.renderFrame()
        assertTrue(model.editable)
    }

    @Test
    fun aValueOfSeveralLinesIsEditedBelowTheGrid() {
        val written = ArrayList<String?>()
        val database = object : Database {
            override val name = "notes.db"
            private val row = arrayOf<String?>("1", "first line\nsecond line")
            override fun tables() = listOf(TableInfo("t", rows = 1))
            override fun run(sql: String, limit: Int) = QueryResult(listOf("id", "body"), listOf(row))
            override fun open(table: String, limit: Int) = QueryResult(listOf("id", "body"), listOf(row), keys = listOf("1"))
            override fun set(table: String, key: String, column: String, value: String?): dev.kpui.examples.apps.db.CellWritten {
                written.add(value)
                return dev.kpui.examples.apps.db.CellWritten(value, key)
            }
        }
        val (model, window) = client(database = database)
        window.open("t")
        model.edit(0, 1)
        window.renderFrame()
        window.renderFrame()
        val editor = window.window.boundsOf("cell-editor")
        assertTrue(editor.y > window.window.boundsOf("grid").bottom, "the editor is below the grid, where lines have room")
        assertTrue(editor.height > 50f)
        // It has the focus; Enter breaks the line, Ctrl+Enter saves.
        window.window.textInput("!")
        window.window.keyDown(Keys.Enter)
        window.window.textInput("third line")
        window.window.keyDown(Keys.Enter, Modifiers(control = true))
        window.advance(0)
        window.renderFrame()
        assertEquals(listOf<String?>("first line\nsecond line!\nthird line"), written)
        assertNull(model.editing)
        // Escape gives up there too.
        model.edit(0, 1)
        window.renderFrame()
        window.renderFrame()
        window.window.textInput("?")
        window.window.keyDown(Keys.Escape)
        assertNull(model.editing)
        assertEquals(1, written.size)
    }

    /** What SQLite is asked, in order, by a host that only runs statements. */
    private class Statements(val rowidOf: (String) -> List<String>?) {
        val asked = ArrayList<Pair<String, List<String>>>()
        var count = "1"
        var moved = false

        fun run(sql: String, args: List<String>, limit: Int): QueryResult {
            asked.add(sql to args)
            return when {
                sql.startsWith("SELECT rowid, *") -> {
                    val ids = rowidOf(sql) ?: throw DatabaseError("no such column: rowid")
                    QueryResult(listOf("rowid", "id", "name"), ids.map { arrayOf<String?>(it, it, "n$it") })
                }
                sql.startsWith("SELECT * FROM") -> QueryResult(listOf("id", "name"), listOf(arrayOf("1", "n1")))
                sql.startsWith("SELECT COUNT") -> QueryResult(listOf("COUNT(*)"), listOf(arrayOf<String?>(count)))
                sql.startsWith("UPDATE") -> QueryResult(emptyList(), emptyList(), changed = 1)
                // The row is under its old key unless the write moved it.
                else -> QueryResult(listOf("c"), if (moved && args == listOf("7")) emptyList() else listOf(arrayOf<String?>("42")))
            }
        }
    }

    @Test
    fun sqliteRowsAreNamedByTheirRowid() {
        val statements = Statements { listOf("7", "9") }
        val edits = SqliteEdits(statements::run)
        val opened = edits.open("my \"table\"", 100)
        assertEquals("SELECT rowid, * FROM \"my \"\"table\"\"\"", statements.asked.single().first)
        assertEquals(listOf("id", "name"), opened.columns, "the rowid is not shown")
        assertEquals(listOf("7", "9"), opened.keys)
        assertEquals(listOf("9", "n9"), opened.rows[1].toList())

        statements.asked.clear()
        val written = edits.set("order", "7", "name", "0042")
        assertEquals(
            listOf(
                "SELECT COUNT(*) FROM \"order\" WHERE rowid = ?" to listOf("7"),
                "UPDATE \"order\" SET \"name\" = ? WHERE rowid = ?" to listOf("0042", "7"),
                "SELECT \"name\" FROM \"order\" WHERE rowid = ?" to listOf("7"),
            ),
            statements.asked,
        )
        assertEquals("42", written.value, "what the column made of the text")
        assertEquals("7", written.key)

        statements.asked.clear()
        edits.set("t", "7", "name", null)
        assertEquals("UPDATE \"t\" SET \"name\" = NULL WHERE rowid = ?" to listOf("7"), statements.asked[1])

        // Writing to the column that is the rowid moves the row to the new number.
        statements.moved = true
        assertEquals("8", edits.set("t", "7", "id", "8").key)

        // Not exactly one row: nothing is written.
        statements.asked.clear()
        statements.count = "2"
        assertFailsWith<DatabaseError> { edits.set("t", "7", "name", "x") }
        assertTrue(statements.asked.none { it.first.startsWith("UPDATE") })
    }

    @Test
    fun aViewsRowsComeWithoutKeys() {
        val statements = Statements { null }
        val opened = SqliteEdits(statements::run).open("v", 100)
        assertNull(opened.keys)
        assertEquals(listOf("SELECT rowid, * FROM \"v\"", "SELECT * FROM \"v\""), statements.asked.map { it.first })
    }

    /** A database that is only its file's name and size, for the picker. */
    private class PickedDatabase(override val name: String, bytes: ByteArray) : Database {
        override val note = "A copy: what is changed here does not reach the file"
        private val size = bytes.size
        var closed = false

        override fun tables(): List<TableInfo> {
            if (size == 0) throw DatabaseError("file is not a database")
            return listOf(TableInfo("picked", rows = size.toLong()))
        }

        override fun run(sql: String, limit: Int) = QueryResult(emptyList(), emptyList(), changed = 0)
        override fun close() { closed = true }
    }

    @Test
    fun aDatabaseFileIsPicked() {
        val first = PickedDatabase("first.db", ByteArray(1))
        val (model, window) = client(database = first)
        window.answerRequests = { request ->
            if (request is PickFilesRequest) PickFilesAnswer(listOf(PickedFile("trips.db", 3, null) { ByteArray(3) })) else request.fallback
        }
        window.window.click("open")
        window.advance(0)
        window.renderFrame()
        assertEquals("trips.db", model.database.name)
        assertTrue(first.closed, "the database before is closed")
        assertTrue(window.window.shows("trips.db"))
        assertTrue(window.window.shows("A copy: what is changed here does not reach the file"))
        assertEquals(listOf("picked"), model.tables.map { it.name })

        // Nothing picked: nothing changes.
        window.answerRequests = { it.fallback }
        window.window.click("open")
        window.advance(0)
        assertEquals("trips.db", model.database.name)

        // A file that cannot be opened leaves the database shown, and says why.
        model.replace("broken.db") { throw DatabaseError("file is not a database") }
        window.advance(0)
        window.renderFrame()
        assertEquals("trips.db", model.database.name)
        assertEquals("broken.db could not be opened. It is not a database, or it is locked with a password.", model.error)
        assertFalse(model.opening)

        // Dropped onto the window it opens as well.
        window.dropFiles("tables", files = listOf(PickedFile("dropped.db", 3) { ByteArray(3) }))
        window.advance(0)
        window.renderFrame()
        assertEquals("dropped.db", model.database.name)
    }

    @Test
    fun theFilterFollowsAWordAPhonesKeyboardStillComposes() {
        val model = LogModel("server.log")
        model.append("2026-12-18 10:00:00 INFO a - one\n2026-12-18 10:00:01 ERROR b - two\n")
        val window = HeadlessWindow(1000, 700, clock = VirtualClock()) { LogsView(model, logsThemes(ThemeMode.Light)) }
        host = window
        window.renderFrame()
        window.window.click("filter-field")
        window.renderFrame()
        // A phone's keyboard composes a word until a space or its tick ends it, and none has.
        assertTrue(window.window.setComposition("two"))
        window.renderFrame()
        assertEquals("two", model.query, "the filter has the word while it is written")
    }

    @Test
    fun aLineIsCopied() {
        val model = LogModel("server.log")
        model.append("2026-12-18 10:00:00 INFO a - one\n2026-12-18 10:00:01 ERROR b - two\twith a tab\n")
        val window = HeadlessWindow(1000, 700, clock = VirtualClock()) { LogsView(model, logsThemes(ThemeMode.Light)) }
        host = window
        window.renderFrame()
        window.renderFrame()
        window.window.clickText("one")
        window.renderFrame()
        window.window.click("line-copy")
        window.renderFrame()
        assertEquals("2026-12-18 10:00:00 INFO a - one", window.clipboardText, "the line as it was written")
        assertTrue(window.window.shows("Copied"))
        window.advance(2000)
        window.renderFrame()
        assertFalse(window.window.shows("Copied"))
        // A press in the list gives it the focus, so Ctrl+C is the line's.
        window.window.clickText("two with a tab")
        window.renderFrame()
        assertEquals(1, model.selected)
        window.window.keyDown("c", Modifiers(control = true))
        assertTrue(window.clipboardText!!.endsWith("two    with a tab"))
    }

    @Test
    fun theFilterFindsWordsWhateverTheirCase() {
        val model = LogModel("server.log")
        model.addLines(listOf("Connection closed", "no CONNECTION", "ärger mit Ärger", "the end is connect", "con", "ICONNECT ion"))
        fun found(query: String): List<Int> {
            model.filter(query)
            return model.shown.toList()
        }
        assertEquals(listOf(0, 1), found("connection"))
        assertEquals(listOf(0, 1), found("CONNECTION"))
        assertEquals(listOf(0, 1, 3, 5), found("connect"), "at the end of a line and after another c")
        assertEquals(listOf(2), found("ÄRGER"))
        assertEquals(listOf(0), found("closed connection"), "every word must be there, in any order")
        assertEquals(listOf(5), found("ion  iconnect"))
        assertEquals(emptyList(), found("connections"))
    }

    @Test
    fun aLongLogIsFilteredInSlicesBetweenFrames() {
        val model = LogModel("server.log")
        // A window first: its clock is where the slices wait.
        val window = HeadlessWindow(1000, 700, clock = VirtualClock()) { LogsView(model, logsThemes(ThemeMode.Light)) }
        host = window
        model.append(SampleLogs.text(30_000))
        val total = model.total
        window.renderFrame()
        model.sliceTime = Duration.ZERO
        model.filter("failed")
        assertTrue(model.filtering, "the first slice is not the whole log")
        assertEquals(total, model.shown.size, "the lines of the filter before, until the new one is through")
        // Lines that arrive meanwhile are reached by the same pass.
        model.addLines(listOf("2026-12-19 10:00:00 ERROR late - this one failed too", "2026-12-19 10:00:01 INFO late - fine"))
        window.renderFrame()
        assertFalse(model.filtering)
        assertTrue(model.shown.all { "failed" in model.line(it).raw })
        assertEquals(total, model.shown.last(), "the line that arrived on the way")
        assertEquals(model.shown.size, (0 until model.total).count { "failed" in model.line(it).raw })
        assertTrue(window.window.shows("${model.shown.size} of ${model.total}"))

        // A filter changed again before the pass is through starts over; only the last one counts.
        model.filter("fail")
        model.filter("slow")
        model.showFrom(LogLevel.Warn)
        assertTrue(model.filtering)
        window.renderFrame()
        assertFalse(model.filtering)
        assertTrue(model.shown.size > 0 && model.shown.all { "slow" in model.line(it).raw.lowercase() })

        // Clearing the log on the way ends the pass.
        model.filter("")
        assertTrue(model.filtering)
        model.clear()
        window.renderFrame()
        assertFalse(model.filtering)
        assertEquals(0, model.shown.size)
    }

    @Test
    fun aClearedLogComesBackWithUndo() {
        val model = LogModel("server.log")
        val window = HeadlessWindow(390, 700, clock = VirtualClock()) { LogsView(model, logsThemes(ThemeMode.Light)) }
        host = window
        model.addLines(listOf("2026-12-18 10:00:00 ERROR a - one", "    at Main.kt:3", "2026-12-18 10:00:01 INFO a - two"))
        model.showFrom(LogLevel.Warn)
        window.renderFrame()
        window.click("clear")
        window.renderFrame()
        assertEquals(0, model.total)
        model.addLines(listOf("2026-12-18 10:00:02 WARN a - three"))
        window.renderFrame()
        window.clickText("Undo")
        window.renderFrame()
        assertEquals(listOf("one", "    at Main.kt:3", "two", "three"), (0 until model.total).map { model.line(it).message })
        assertEquals(listOf(0, 1, 3), model.shown.toList(), "through the filter that is set")
        assertEquals(listOf(1, 1, 1), listOf(LogLevel.Error, LogLevel.Info, LogLevel.Warn).map { model.counts[it.ordinal] })
        model.addLines(listOf("2026-12-18 10:00:03 WARN a - four"))
        assertEquals("four", model.line(4).message)
        // Nothing to clear, nothing to put back.
        val empty = LogModel("empty.log")
        empty.clear()
        assertNull(empty.said.text)
    }

    @Test
    fun linesThatArriveGoBehindTheRowsShown() {
        val model = LogModel("server.log")
        model.showFrom(LogLevel.Warn)
        model.addLines(listOf("2026-12-18 10:00:00 ERROR a - one", "2026-12-18 10:00:01 INFO a - two"))
        val before = model.shown
        repeat(3000) { model.addLines(listOf("2026-12-18 10:00:02 WARN a - more $it", "2026-12-18 10:00:02 DEBUG a - less $it")) }
        assertEquals(1, before.size, "a list read earlier stays what it was")
        assertEquals(3001, model.shown.size)
        assertEquals(listOf(0, 2, 4), model.shown.take(3))
        assertEquals(model.total - 2, model.shown[3000])
    }

    @Test
    fun aLogFileIsReadPieceByPiece() {
        var stopped = 0
        val model = LogModel("logcat", io = Dispatchers.Unconfined)
        model.onOpen = { stopped++ }
        val window = HeadlessWindow(1000, 700, clock = VirtualClock()) { LogsView(model, logsThemes(ThemeMode.Light)) }
        host = window
        model.addLines(listOf("a line of the log before"))
        // Longer than two pieces, with letters of two bytes, so that a piece ends inside one
        // unless it is cut at a line break; and without a line break at its end.
        val text = buildString {
            for (i in 0 until 9000) append("2026-12-18 10:00:00 INFO übung - Größe $i äöü äöü äöü äöü äöü äöü äöü äöü äöü äöü\n")
            append("the last line")
        }
        val bytes = text.toByteArray()
        assertTrue(bytes.size > 600_000)
        var closed = false
        model.open("übung.log") {
            object : java.io.ByteArrayInputStream(bytes) {
                override fun close() { closed = true }
            }
        }
        window.advance(0)
        window.renderFrame()
        assertEquals(1, stopped, "the host is told to stop feeding")
        assertTrue(model.fromFile)
        assertFalse(model.reading)
        assertTrue(closed)
        assertEquals(9001, model.total)
        assertEquals("Größe 0 äöü äöü äöü äöü äöü äöü äöü äöü äöü äöü", model.line(0).message)
        assertTrue((0 until 9000).all { '\uFFFD' !in model.line(it).raw }, "no letter cut in two")
        assertEquals("the last line", model.line(9000).raw)
        assertTrue(window.window.shows("übung.log"))
        assertNull(model.notice)

        // A file that cannot be read says so.
        model.open("gone.log") { throw java.io.FileNotFoundException("no such file") }
        window.advance(0)
        window.renderFrame()
        assertEquals(0, model.total)
        assertEquals("gone.log could not be read. It is no longer there. It may have been moved or deleted.", model.notice)
        assertTrue(window.window.shows("gone.log could not be read. It is no longer there. It may have been moved or deleted."))
    }

    @Test
    fun readingStopsWhereMemoryRunsOut() {
        var pieces = 0
        val model = LogModel("logcat", io = Dispatchers.Unconfined, room = { ++pieces < 2 })
        val window = HeadlessWindow(1000, 700, clock = VirtualClock()) { LogsView(model, logsThemes(ThemeMode.Light)) }
        host = window
        val bytes = SampleLogs.text(20_000).toByteArray()
        model.open("huge.log") { bytes.inputStream() }
        window.advance(0)
        window.renderFrame()
        assertFalse(model.reading)
        assertTrue(model.total in 1 until 20_000, "two pieces of it: ${model.total}")
        assertEquals("Only the first ${model.total} lines fit in memory", model.notice)
        assertTrue(window.window.shows("Only the first ${model.total} lines fit in memory"))
    }

    @Test
    fun aLogFileIsReadWhereItLies() {
        val file = kotlin.io.path.createTempFile("kpui-log", ".log").toFile()
        file.deleteOnExit()
        // Longer than a piece, with stack traces and letters of two bytes, and a last line without a break.
        file.writeText(SampleLogs.text(4000) + "2026-12-18 12:00:00 WARN übung - Größe äöü\n\tat a.B(C.kt:1)\nthe last line")
        val model = LogModel("logcat", io = Dispatchers.Unconfined)
        val window = HeadlessWindow(1000, 700, clock = VirtualClock()) { LogsView(model, logsThemes(ThemeMode.Light)) }
        host = window
        var closed = false
        model.openFile(file.name) {
            val channel = java.nio.channels.FileChannel.open(file.toPath())
            logFile(object : java.nio.channels.SeekableByteChannel by channel {
                override fun close() {
                    closed = true
                    channel.close()
                }
            })
        }
        window.advance(0)
        window.renderFrame()
        assertFalse(model.reading)
        assertNull(model.notice)
        val expected = file.readLines()
        assertEquals(expected.size, model.total)
        // Each line as the parser makes it with the line before, also read backwards, past what was read lately.
        val parsed = ArrayList<LogLine>()
        for ((i, text) in expected.withIndex()) parsed.add(LogParser.parse(text, i + 1, parsed.lastOrNull()))
        for (i in expected.indices.reversed()) {
            val want = parsed[i]
            val got = model.line(i)
            assertEquals(listOf(want.number, want.raw, want.time, want.level, want.source, want.message, want.continued),
                listOf(got.number, got.raw, got.time, got.level, got.source, got.message, got.continued), "line $i")
        }
        assertTrue(model.line(model.total - 2).continued && model.line(model.total - 2).level == LogLevel.Warn)
        assertEquals(parsed.filter { !it.continued }.count { it.level == LogLevel.Error }, model.counts[LogLevel.Error.ordinal])

        // A filter reads the file in blocks: in ASCII on its bytes, other letters as text.
        model.filter("CONNECTION closed")
        assertEquals(parsed.indices.filter { "connection closed" in parsed[it].raw.lowercase() }, model.shown.toList())
        model.filter("GRÖSSE")
        assertEquals(emptyList(), model.shown.toList(), "ß is not SS here, as String.contains has it")
        model.filter("größe")
        assertEquals(listOf(expected.size - 3), model.shown.toList())
        model.filter("")
        model.showFrom(LogLevel.Warn)
        assertEquals(parsed.indices.filter { parsed[it].level >= LogLevel.Warn }, model.shown.toList())

        // The file stays open while its lines are shown, and is closed when another replaces it.
        assertFalse(closed)
        model.open("other.log") { "one line\n".byteInputStream() }
        window.advance(0)
        assertTrue(closed)
        assertEquals("one line", model.line(0).raw)
    }

    @Test
    fun aJumpReadsTheLinesItShowsInOneGo() {
        val file = kotlin.io.path.createTempFile("kpui-jump", ".log").toFile()
        file.deleteOnExit()
        file.writeText(SampleLogs.text(20_000))
        val model = LogModel("big.log", io = Dispatchers.Unconfined)
        val window = HeadlessWindow(1000, 700, clock = VirtualClock()) { LogsView(model, logsThemes(ThemeMode.Light)) }
        host = window
        var reads = 0
        model.openFile(file.name) {
            val channel = java.nio.channels.FileChannel.open(file.toPath())
            logFile(object : java.nio.channels.SeekableByteChannel by channel {
                override fun read(dst: java.nio.ByteBuffer): Int {
                    reads++
                    return channel.read(dst)
                }
            })
        }
        window.advance(0)
        assertFalse(model.reading)
        val expected = file.readLines()
        assertEquals(expected.size, model.total)

        // Far from the lines read last: a screen of rows downwards, then a few upwards.
        val at = expected.size / 2
        reads = 0
        for (i in at until at + 40) assertEquals(expected[i].replace("\t", "    "), model.line(i).raw, "line $i")
        for (i in at - 1 downTo at - 8) assertEquals(expected[i].replace("\t", "    "), model.line(i).raw, "line $i")
        assertEquals(1, reads, "one read for the screen and the lines just above it")
    }

    @Test
    fun aFollowedFileIsReadAsItGrows() {
        val file = kotlin.io.path.createTempFile("kpui-follow", ".log").toFile()
        file.deleteOnExit()
        file.writeText("2026-12-18 10:00:00 INFO a - one\n")
        val model = LogModel("server.log", io = Dispatchers.Unconfined)
        val window = HeadlessWindow(1000, 700, clock = VirtualClock()) { LogsView(model, logsThemes(ThemeMode.Light)) }
        host = window
        model.openFile(file.name, follow = true) { logFile(java.nio.channels.FileChannel.open(file.toPath())) }
        window.advance(0)
        window.renderFrame()
        assertTrue(model.reading, "a followed file is never through")
        assertEquals(listOf("one"), (0 until model.total).map { model.line(it).message })
        file.appendText("2026-12-18 10:00:01 ERROR b - two\n2026-12-18 10:00:02 INFO c - par")
        window.advance(600)
        assertEquals(listOf("one", "two"), (0 until model.total).map { model.line(it).message }, "half a line waits for its break")
        file.appendText("t three\n")
        window.advance(600)
        assertEquals(listOf("one", "two", "part three"), (0 until model.total).map { model.line(it).message })
        assertEquals(1, model.counts[LogLevel.Error.ordinal])

        // Cleared, the log goes on with what is written next.
        model.clear()
        file.appendText("2026-12-18 10:00:03 INFO d - four\n")
        window.advance(600)
        assertEquals(listOf("four"), (0 until model.total).map { model.line(it).message })

        // Put back, the lines from before stand before those that came since.
        assertTrue(window.shows("Log cleared"))
        window.clickText("Undo")
        window.renderFrame()
        assertEquals(listOf("one", "two", "part three", "four"), (0 until model.total).map { model.line(it).message })
        assertEquals(4, model.shown.size)
        assertEquals(1, model.counts[LogLevel.Error.ordinal])
        file.appendText("2026-12-18 10:00:04 INFO d - five\n")
        window.advance(600)
        assertEquals("five", model.line(4).message)
        assertEquals(5, model.line(4).number)
        model.clear()

        // A file that became shorter was rotated, and is read again from its start.
        file.writeText("2026-12-18 11:00:00 WARN e - new\n")
        window.advance(600)
        window.renderFrame()
        assertEquals(listOf("new"), (0 until model.total).map { model.line(it).message })
        assertNull(model.said.text, "what was cleared before is no part of it")
        assertTrue(window.window.shows("new"))
        model.open("done.log") { "".byteInputStream() }
        window.advance(0)
        assertFalse(model.reading)
    }

    @Test
    fun aLogFileIsPicked() {
        val model = LogModel("logcat", io = Dispatchers.Unconfined)
        val window = HeadlessWindow(1000, 700, clock = VirtualClock()) { LogsView(model, logsThemes(ThemeMode.Light)) }
        host = window
        window.renderFrame()
        val text = "2026-12-18 10:00:00 WARN a - picked\n"
        window.answerRequests = { request ->
            if (request is PickFilesRequest) PickFilesAnswer(listOf(PickedFile("picked.log", text.length.toLong(), "text/plain") { text.toByteArray() }))
            else request.fallback
        }
        window.window.click("open")
        window.advance(0)
        window.renderFrame()
        window.renderFrame()
        assertEquals("picked.log", model.title)
        assertEquals(1, model.total)
        assertTrue(window.window.shows("picked"))

        // Dropped onto the window it opens too, whichever part of it is under the pointer.
        val other = "2026-12-18 10:00:00 WARN a - one\n2026-12-18 10:00:01 INFO a - two\n"
        window.dropFiles("open", files = listOf(PickedFile("dropped.log", null) { other.toByteArray() }))
        window.advance(0)
        window.renderFrame()
        window.renderFrame()
        assertEquals("dropped.log", model.title)
        assertEquals(2, model.total)
    }
}
