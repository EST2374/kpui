package dev.kpui.examples.apps.db

import dev.kpui.*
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
)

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

    /** Runs [sql]; a query gives at most [limit] rows. Throws [DatabaseError] with the database's message. */
    fun run(sql: String, limit: Int): QueryResult

    /** Gives back what the database holds; the client calls it when it is done. */
    fun close() {}
}

/**
 * A database client: the tables on the side, a statement to run and what it gave, as a grid that
 * builds only the rows in view. One statement runs at a time.
 */
class DbModel(
    val database: Database,
    /** Where the database is asked; the tests pass `Dispatchers.Unconfined`, which asks at once. */
    private val io: CoroutineDispatcher = Dispatchers.IO,
    /** The most rows a query shows. */
    val limit: Int = 10_000,
    /** The clock that times a statement. */
    private val now: () -> Long = { 0L },
) : Entity() {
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

    /** The cell looked at below the grid, as row and column, or null. */
    var cell by state<Pair<Int, Int>?>(null)

    /** The statements run so far, the newest first, without repeats. */
    var history by state(emptyList<String>())
        private set

    /** Reads the list of tables; call once the client is shown. */
    fun start() {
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

    /** Runs the statement in the editor. */
    fun run() = run(table = null)

    private fun run(table: String?) {
        val statement = sql.trim()
        if (statement.isEmpty() || running) return
        running = true
        error = null
        cell = null
        this.table = table
        history = (listOf(statement) + history.filter { it != statement }).take(HISTORY)
        launch {
            val start = now()
            try {
                val done = withContext(io) { database.run(statement, limit) }
                result = done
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

    companion object {
        private const val HISTORY = 30

        /** [name] as an SQL identifier, in double quotes where it needs them. */
        fun quote(name: String): String =
            if (name.all { it.isLetterOrDigit() || it == '_' } && name.firstOrNull()?.isDigit() == false) name
            else "\"" + name.replace("\"", "\"\"") + "\""
    }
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
