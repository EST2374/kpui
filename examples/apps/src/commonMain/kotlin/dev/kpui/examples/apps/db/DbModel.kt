package dev.kpui.examples.apps.db

import dev.kpui.*
import dev.kpui.examples.apps.reasonOf
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.withContext

/** A table or a view of a database, with its number of rows where it was cheap to count. */
class TableInfo(val name: String, val kind: String = "table", val rows: Long? = null)

/**
 * What a statement gave: the [columns] and [rows] of a query (cells as text, null for SQL's
 * NULL), or for a statement that changes data the number of [changed] rows.
 */
class QueryResult(
    val columns: List<String>,
    val rows: List<Array<String?>>,
    /** Rows a statement changed, or -1 for a query. */
    val changed: Int = -1,
    /** Whether there were more rows than the limit let through. */
    val truncated: Boolean = false,
    /**
     * What tells each row from every other row of its table (SQLite's rowid), in the order of
     * [rows], when the rows are a table's own and can be written to with [Database.set]; null for
     * what a statement gave, a view, and a table whose rows the database cannot tell apart.
     */
    val keys: List<String>? = null,
)

/** What [Database.set] left behind: what the cell holds now, and the key that names its row from now on. */
class CellWritten(val value: String?, val key: String)

/** The column the grid is sorted by, and which way. */
class DbSort(val column: Int, val descending: Boolean)

/** What a database said went wrong, in its own words. */
class DatabaseError(message: String) : Exception(message)

/**
 * A database the client talks to: SQLite through JDBC on the desktop, Android's own SQLite on a
 * phone, made-up tables in the tests. Every call may block; the model makes them away from the
 * UI thread.
 */
interface Database {
    /** What the database is, for the title: a file's name. */
    val name: String

    /** The tables and views, in the order to list them. */
    fun tables(): List<TableInfo>

    /**
     * What the user of this database should know about how it was opened, such as that it is a
     * copy whose changes do not reach the file; null when there is nothing to say.
     */
    val note: String? get() = null

    /** Runs [sql]; a query gives at most [limit] rows. Throws [DatabaseError] with the database's message. */
    fun run(sql: String, limit: Int): QueryResult

    /**
     * The first [limit] rows of [table] with all its columns, and [QueryResult.keys] where its
     * rows can be written to. A database that cannot tell rows apart gives them without keys.
     */
    fun open(table: String, limit: Int): QueryResult = run("SELECT * FROM " + DbModel.quote(table), limit)

    /**
     * Writes [value] (null for SQL's NULL) into [column] of the one row of [table] that [key]
     * names, a key of [QueryResult.keys]. Gives what the cell holds afterwards, which is the
     * database's reading of the text: a number in a column of numbers. Throws [DatabaseError]
     * when the database refuses, or when the row is not there any more.
     */
    fun set(table: String, key: String, column: String, value: String?): CellWritten =
        throw DatabaseError("This database cannot be changed from the grid")

    /** Gives back what the database holds; the client calls it when it is done. */
    fun close() {}
}

/**
 * A database client: the tables on the side, a statement to run and what it gave, as a grid that
 * builds only the rows in view. One statement runs at a time.
 */
class DbModel(
    database: Database,
    /** Where the database is asked; the tests pass `Dispatchers.Unconfined`, which asks at once. */
    private val io: CoroutineDispatcher = Dispatchers.IO,
    /** The most rows a query shows. */
    val limit: Int = 10_000,
    /** The clock that times a statement. */
    private val now: () -> Long = { 0L },
    /**
     * Makes a database of a file the user picked, from its name and its bytes; called away from
     * the UI thread. Without it the client has no button to open a file.
     */
    private val opener: ((name: String, bytes: ByteArray) -> Database)? = null,
) : Entity() {
    /** The database looked at; [pick] puts another in its place. */
    var database by state(database)
        private set

    var tables by state(emptyList<TableInfo>())
        private set

    /** The statement in the editor. */
    var sql by state("")

    /** What the last statement gave, or null before the first. */
    var result by state<QueryResult?>(null)
        private set

    /** What went wrong with the last statement, or null. */
    var error by state<String?>(null)
        private set

    /** Whether a statement is running. */
    var running by state(false)
        private set

    /** How long the last statement took, in milliseconds. */
    var millis by state(0L)
        private set

    /** The table whose rows the grid shows, when it was opened from the list. */
    var table by state<String?>(null)
        private set

    /** The cell looked at below the grid, as its row in [result] and its column, or null. */
    var cell by state<Pair<Int, Int>?>(null)
        private set

    /** The column the grid is sorted by, or null while the rows are in the order they came. */
    var sort by state<DbSort?>(null)
        private set

    // The rows of the result in the order shown, or null for the order they came in.
    private var order by state<IntArray?>(null)

    /** The cell being edited, as [cell] is given, or null. */
    var editing by state<Pair<Int, Int>?>(null)
        private set

    /** How many edits were started, which tells one edit of a cell from the next one of the same cell. */
    var edits by state(0)
        private set

    /** The text of the cell being edited, as far as it was typed. */
    var draft by state("")

    /** Whether a cell is being written. */
    var saving by state(false)
        private set

    /** Why the last cell could not be written, in the database's words, or null. */
    var editError by state<String?>(null)
        private set

    /** Whether a file is being opened. */
    var opening by state(false)
        private set

    /** Whether the client can open another file. */
    val canPick: Boolean get() = opener != null

    /** Whether the cells of the grid can be written to: the rows are a table's own, and the database can tell them apart. */
    val editable: Boolean get() = table != null && result?.keys != null

    /** The statements run so far, the newest first, without repeats. */
    var history by state(emptyList<String>())
        private set

    /** Reads the list of tables; call once the client is shown. */
    fun start() {
        val database = database
        launch {
            tables = try {
                withContext(io) { database.tables() }
            } catch (e: Exception) {
                error = e.message ?: "The tables could not be read"
                emptyList()
            }
        }
    }

    /** Shows the rows of [name]. */
    fun open(name: String) {
        sql = "SELECT * FROM ${quote(name)}"
        run(table = name)
    }

    /**
     * Runs the statement in the editor. The statement that [open] wrote for the table shown is
     * that table again, so its cells stay editable.
     */
    fun run() {
        val shown = table
        run(table = shown?.takeIf { sql.trim() == "SELECT * FROM ${quote(it)}" })
    }

    private fun run(table: String?) {
        val statement = sql.trim()
        if (statement.isEmpty() || running) return
        running = true
        error = null
        select(null)
        this.table = table
        history = (listOf(statement) + history.filter { it != statement }).take(HISTORY)
        val database = database
        launch {
            val start = now()
            try {
                val done = withContext(io) { if (table != null) database.open(table, limit) else database.run(statement, limit) }
                result = done
                sort = null
                order = null
                // A statement that changed something may have made or dropped a table.
                if (done.changed >= 0) tables = withContext(io) { database.tables() }
            } catch (e: Exception) {
                error = e.message ?: e.toString()
            } finally {
                millis = now() - start
                running = false
            }
        }
    }

    /** The value of the cell looked at, or null when none is or the cell is NULL. */
    fun cellValue(): String? {
        val (row, column) = cell ?: return null
        return result?.rows?.getOrNull(row)?.getOrNull(column)
    }

    /** Looks at the cell in [row] of the result and [column], or at none with null; an edit under way is given up. */
    fun select(at: Pair<Int, Int>?) {
        cell = at
        editing = null
        editError = null
    }

    /**
     * Moves the cell looked at by [rows] rows as the grid shows them, and by [columns] columns,
     * kept within the result; with none looked at, the first cell is. An edit under way is given
     * up. Gives the cell's place in the grid (its position, then its column), or null where the
     * result has no cells.
     */
    fun moveCell(rows: Int, columns: Int): Pair<Int, Int>? {
        val result = result ?: return null
        if (result.rows.isEmpty() || result.columns.isEmpty()) return null
        val now = cell
        val position = if (now == null) 0 else (positionOf(now.first).toLong() + rows).coerceIn(0L, result.rows.size - 1L).toInt()
        val column = if (now == null) 0 else (now.second.toLong() + columns).coerceIn(0L, result.columns.size - 1L).toInt()
        select(rowAt(position) to column)
        return position to column
    }

    /** The row of [result] shown at [position] of the grid, which a sort moves. */
    fun rowAt(position: Int): Int = order?.get(position) ?: position

    /** Where the grid shows [row] of [result]. */
    fun positionOf(row: Int): Int = order?.indexOf(row) ?: row

    /**
     * Sorts the grid by [column]: upwards first, downwards the second time, and back to the
     * order the rows came in the third. It sorts the rows the client holds, as the database
     * would: NULL first, then numbers by their value, then text, which ignores case here. A
     * result that was cut at [limit] is sorted within its first rows only.
     */
    fun sortBy(column: Int) {
        val result = result ?: return
        if (column !in result.columns.indices) return
        val now = sort
        val next = when {
            now == null || now.column != column -> DbSort(column, descending = false)
            !now.descending -> DbSort(column, descending = true)
            else -> null
        }
        sort = next
        order = next?.let { ordered(result, it) }
    }

    private fun ordered(result: QueryResult, by: DbSort): IntArray {
        val rows = result.rows
        // What kind each value is, once, and a number's value: the comparison runs n log n times.
        val kinds = ByteArray(rows.size)
        val numbers = DoubleArray(rows.size)
        for (i in rows.indices) {
            val value = rows[i].getOrNull(by.column)
            val number = if (value != null && NUMBER.matches(value)) value.toDoubleOrNull() else null
            kinds[i] = if (value == null) 0 else if (number != null) 1 else 2
            if (number != null) numbers[i] = number
        }
        val upwards = Comparator<Int> { a, b ->
            if (kinds[a] != kinds[b]) kinds[a] - kinds[b]
            else when (kinds[a].toInt()) {
                1 -> numbers[a].compareTo(numbers[b])
                2 -> {
                    val left = rows[a][by.column]!!
                    val right = rows[b][by.column]!!
                    val folded = left.compareTo(right, ignoreCase = true)
                    if (folded != 0) folded else left.compareTo(right)
                }
                else -> 0
            }
        }
        // The sort keeps rows that compare equal in the order they came, both ways.
        return rows.indices.sortedWith(if (by.descending) upwards.reversed() else upwards).toIntArray()
    }

    /** Starts editing the cell in [row] of the result and [column], where the grid is [editable]. */
    fun edit(row: Int, column: Int) {
        val result = result ?: return
        if (!editable || saving || row !in result.rows.indices || column !in result.columns.indices) return
        cell = row to column
        editing = row to column
        edits++
        draft = result.rows[row][column].orEmpty()
        editError = null
    }

    /** Gives up the edit under way; the cell keeps what it held. */
    fun cancelEdit() {
        editing = null
        editError = null
    }

    /** Writes the [draft] into the cell being edited. Text that was not changed is not written. */
    fun commitEdit() {
        val (row, column) = editing ?: return
        if (result?.rows?.getOrNull(row)?.getOrNull(column) == draft) {
            cancelEdit()
            return
        }
        write(row, column, draft)
    }

    /** Writes SQL's NULL into the cell looked at. */
    fun setNull() {
        val (row, column) = cell ?: return
        if (!editable || cellValue() == null) return
        write(row, column, null)
    }

    private fun write(row: Int, column: Int, value: String?) {
        val table = table ?: return
        val result = result ?: return
        val keys = result.keys ?: return
        if (saving || row !in keys.indices) return
        saving = true
        editError = null
        val database = database
        launch {
            try {
                val written = withContext(io) { database.set(table, keys[row], result.columns[column], value) }
                // Another statement may have run meanwhile: its rows are not these.
                if (this@DbModel.result === result) {
                    result.rows[row][column] = written.value
                    val named = if (written.key == keys[row]) keys else keys.toMutableList().also { it[row] = written.key }
                    // The same rows as a new result, so that the views that read it render again.
                    // A sorted grid keeps its order: a row that jumped away while it was looked
                    // at would be hard to find again.
                    this@DbModel.result = QueryResult(result.columns, result.rows, result.changed, result.truncated, named)
                    editing = null
                }
            } catch (e: Exception) {
                editError = e.message ?: e.toString()
            } finally {
                saving = false
            }
        }
    }

    /**
     * Asks for a file with [window]'s picker and opens it in place of the database shown, which
     * is closed. Nothing changes when the user picks none or the file cannot be opened.
     */
    fun pick(window: Window) {
        if (opener == null || opening) return
        launch { window.pickFiles().firstOrNull()?.let { show(it) } }
    }

    /** Opens [file], one that was picked or dropped onto the window, as [pick] does. */
    fun openPicked(file: PickedFile) {
        launch { show(file) }
    }

    private suspend fun show(file: PickedFile) {
        val opener = opener ?: return
        if (opening) return
        opening = true
        val bytes = try {
            file.read()
        } catch (e: Exception) {
            error = "${file.name} could not be read. ${reasonOf(e)}"
            opening = false
            return
        }
        opening = false
        replace(file.name) { opener(file.name, bytes) }
    }

    /**
     * Puts the database that [make] opens in place of the one shown, which is closed, and reads
     * its tables. [make] is called away from the UI thread: it may copy a file first. When it
     * fails the database shown stays, and [error] says why [name] could not be opened.
     */
    fun replace(name: String, make: () -> Database) {
        if (opening) return
        opening = true
        launch {
            try {
                val opened = withContext(io) { make() }
                val old = database
                database = opened
                tables = emptyList()
                sql = ""
                result = null
                error = null
                table = null
                sort = null
                order = null
                history = emptyList()
                select(null)
                withContext(io) { runCatching { old.close() } }
                start()
            } catch (e: Exception) {
                error = "$name could not be opened. ${reasonOf(e)}"
            } finally {
                opening = false
            }
        }
    }

    companion object {
        private const val HISTORY = 30

        // What counts as a number when sorting: SQL's literals, not everything Kotlin can parse ("1f", "NaN").
        private val NUMBER = Regex("""[+-]?(\d+(\.\d*)?|\.\d+)([eE][+-]?\d+)?""")

        /** [name] as an SQL identifier, in double quotes where it needs them. */
        fun quote(name: String): String =
            if (name.all { it.isLetterOrDigit() || it == '_' } && name.firstOrNull()?.isDigit() == false) name
            else "\"" + name.replace("\"", "\"\"") + "\""
    }
}

/** No database yet: what the client shows while a file is being opened, under the file's [name]. */
class NoDatabase(override val name: String) : Database {
    override fun tables(): List<TableInfo> = emptyList()

    override fun run(sql: String, limit: Int): QueryResult = throw DatabaseError("No database is open")
}

/**
 * How a table's rows are read and written in SQLite, for the hosts, which only run statements:
 * JDBC on the desktop and Android's own SQLite hand in [run], which binds [args] to the question
 * marks of a statement as text and gives at most `limit` rows.
 *
 * A row is named by its rowid, which every table has but those made `WITHOUT ROWID`; their rows
 * and a view's come without keys and are not written to.
 */
class SqliteEdits(private val run: (sql: String, args: List<String>, limit: Int) -> QueryResult) {
    /** [Database.open] for an SQLite database. */
    fun open(table: String, limit: Int): QueryResult {
        val name = name(table)
        val numbered = try {
            run("SELECT rowid, * FROM $name", emptyList(), limit)
        } catch (e: DatabaseError) {
            null
        }
        // No rowid to ask for (a view, a table without one), or a rowid that names nothing, as
        // older SQLite gives for a view: the rows as they are, which also brings the real error
        // when the table is not there.
        if (numbered == null || numbered.columns.isEmpty() || numbered.rows.any { it[0] == null }) {
            return run("SELECT * FROM $name", emptyList(), limit)
        }
        return QueryResult(
            numbered.columns.drop(1), numbered.rows.map { it.copyOfRange(1, it.size) },
            truncated = numbered.truncated, keys = numbered.rows.map { it[0]!! },
        )
    }

    /** [Database.set] for an SQLite database. */
    fun set(table: String, key: String, column: String, value: String?): CellWritten {
        val t = name(table)
        val c = name(column)
        // Exactly one row, or nothing is written: a column that is itself called "rowid" hides
        // the real one, and then a key may name several rows.
        val matching = run("SELECT COUNT(*) FROM $t WHERE rowid = ?", listOf(key), 1).rows.firstOrNull()?.firstOrNull()
        if (matching != "1") throw DatabaseError("The row is not there any more; run the statement again")
        if (value == null) run("UPDATE $t SET $c = NULL WHERE rowid = ?", listOf(key), 1)
        else run("UPDATE $t SET $c = ? WHERE rowid = ?", listOf(value, key), 1)
        // What the column made of the text, and where the row is now: writing to an INTEGER
        // PRIMARY KEY, which is the rowid by another name, moves the row to the new number.
        read(t, c, key)?.let { return CellWritten(it[0], key) }
        if (value != null) read(t, c, value)?.let { return CellWritten(it[0], value) }
        throw DatabaseError("Written, but the row was not found again; run the statement again")
    }

    private fun read(table: String, column: String, key: String): Array<String?>? =
        run("SELECT $column FROM $table WHERE rowid = ?", listOf(key), 1).rows.firstOrNull()

    // Always in quotes: a table may be called "order".
    private fun name(name: String): String = "\"" + name.replace("\"", "\"\"") + "\""
}

/**
 * Made-up tables of the example apps (notes, contacts, alarms) for the tests and the pictures.
 * It understands `SELECT * FROM table` with an optional `LIMIT`, and `SELECT COUNT(*) FROM
 * table`; anything else is an error, as a real database's would be.
 */
class SampleDatabase(override val name: String = "apps.db") : Database {
    private val data: Map<String, Pair<List<String>, List<Array<String?>>>> = mapOf(
        "notes" to (listOf("id", "title", "folder", "pinned", "changed") to List(240) { i ->
            arrayOf("${i + 1}", titles[i % titles.size] + if (i >= titles.size) " ${i / titles.size + 1}" else "",
                if (i % 3 == 0) "Work" else if (i % 3 == 1) "Home" else null, if (i % 7 == 0) "1" else "0",
                "2026-12-%02d 1%d:%02d".format3(1 + i % 18, i % 10, (i * 13) % 60))
        }),
        "contacts" to (listOf("id", "name", "phone", "email", "starred") to people.mapIndexed { i, (name, phone) ->
            arrayOf("${i + 1}", name, phone, if (i % 2 == 0) name.lowercase().replace(' ', '.') + "@example.org" else null, if (i < 3) "1" else "0")
        }),
        "alarms" to (listOf("id", "time", "days", "label", "on") to listOf(
            arrayOf<String?>("1", "06:30", "Mon–Fri", "Work", "1"),
            arrayOf<String?>("2", "08:00", "Sat, Sun", null, "0"),
            arrayOf<String?>("3", "13:15", "", "Pick up the parcel", "1"),
        )),
    )

    override fun tables(): List<TableInfo> = data.map { (name, table) -> TableInfo(name, rows = table.second.size.toLong()) }

    // A row is named by its id, as SQLite names one by its rowid.
    override fun open(table: String, limit: Int): QueryResult {
        val rows = run("SELECT * FROM $table", limit)
        return QueryResult(rows.columns, rows.rows, truncated = rows.truncated, keys = rows.rows.map { it[0]!! })
    }

    override fun set(table: String, key: String, column: String, value: String?): CellWritten {
        val (columns, rows) = data[table] ?: throw DatabaseError("no such table: $table")
        val at = columns.indexOf(column)
        if (at < 0) throw DatabaseError("no such column: $column")
        val row = rows.firstOrNull { it[0] == key } ?: throw DatabaseError("The row is not there any more; run the statement again")
        if (at == 0) {
            if (value?.toLongOrNull() == null) throw DatabaseError("datatype mismatch")
            if (rows.any { it !== row && it[0] == value }) throw DatabaseError("UNIQUE constraint failed: $table.id")
        }
        row[at] = value
        return CellWritten(value, row[0]!!)
    }

    override fun run(sql: String, limit: Int): QueryResult {
        val words = sql.trim().trimEnd(';').split(Regex("\\s+"))
        val upper = words.map { it.uppercase() }
        if (upper.size >= 4 && upper[0] == "SELECT" && upper[2] == "FROM") {
            val name = words[3].trim('"')
            val table = data[name] ?: throw DatabaseError("no such table: $name")
            if (upper[1] == "COUNT(*)") return QueryResult(listOf("COUNT(*)"), listOf(arrayOf<String?>(table.second.size.toString())))
            if (upper[1] == "*") {
                val asked = if (upper.size >= 6 && upper[4] == "LIMIT") words[5].toIntOrNull() ?: limit else limit
                val take = minOf(asked, limit)
                return QueryResult(table.first, table.second.take(take), truncated = table.second.size > take && take == limit)
            }
        }
        throw DatabaseError("near \"${words.firstOrNull().orEmpty()}\": the sample database knows only SELECT * FROM a table")
    }

    private companion object {
        val titles = listOf("Shopping", "Trip to Vienna", "Soup", "Ideas for the garden", "Talk", "Books", "Bike repair", "Gifts")
        val people = listOf(
            "Anna Berger" to "+43 660 1234567", "Ben Fischer" to "+43 676 2345678", "Clara Huber" to "+43 650 3456789",
            "David Wagner" to "+49 151 4567890", "Eva Moser" to "+43 664 5678901", "Felix Steiner" to "+43 699 6789012",
            "Greta Hofer" to "+41 79 7890123", "Hannah Bauer" to "+43 660 8901234",
        )

        fun String.format3(a: Int, b: Int, c: Int): String {
            val values = intArrayOf(a, b, c)
            var i = 0
            return Regex("%0?(\\d?)d").replace(this) { m ->
                val width = m.groupValues[1].toIntOrNull() ?: 0
                values[i++].toString().padStart(width, '0')
            }
        }
    }
}
