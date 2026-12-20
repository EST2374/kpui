package dev.kpui.examples.desktop

import dev.kpui.examples.apps.db.CellWritten
import dev.kpui.examples.apps.db.Database
import dev.kpui.examples.apps.db.DatabaseError
import dev.kpui.examples.apps.db.QueryResult
import dev.kpui.examples.apps.db.SampleDatabase
import dev.kpui.examples.apps.db.SqliteEdits
import dev.kpui.examples.apps.db.TableInfo
import dev.kpui.examples.apps.logs.LogModel
import java.io.File
import java.io.RandomAccessFile
import java.sql.Connection
import java.sql.DriverManager
import java.sql.SQLException
import java.sql.Types

/**
 * An SQLite file behind the database client, through JDBC. Without a file it makes one in a
 * temporary folder with the sample tables, so that `runDatabase` has something to look at.
 * [copyOf] is the name of the file this one is a copy of, when it is one: the file picker hands
 * over a file's bytes, not the file.
 */
class JdbcDatabase(file: File?, copyOf: String? = null) : Database {
    private val path: File = file ?: File.createTempFile("kpui-apps", ".db").also {
        it.deleteOnExit()
        seed(it)
    }
    private val connection: Connection = DriverManager.getConnection("jdbc:sqlite:" + path.path)
    private val edits = SqliteEdits(::run)

    override val name: String = copyOf ?: if (file == null) "apps.db (made-up)" else path.name

    override val note: String? = if (copyOf != null) "A copy: what is changed here does not reach the file" else null

    override fun tables(): List<TableInfo> = guard {
        val names = ArrayList<Pair<String, String>>()
        connection.createStatement().use { s ->
            s.executeQuery("SELECT name, type FROM sqlite_master WHERE type IN ('table', 'view') AND name NOT LIKE 'sqlite_%' ORDER BY name").use { r ->
                while (r.next()) names.add(r.getString(1) to r.getString(2))
            }
        }
        names.map { (name, type) ->
            val rows = runCatching {
                connection.createStatement().use { s ->
                    s.executeQuery("SELECT COUNT(*) FROM \"" + name.replace("\"", "\"\"") + "\"").use { r -> if (r.next()) r.getLong(1) else null }
                }
            }.getOrNull()
            TableInfo(name, type, rows)
        }
    }

    override fun run(sql: String, limit: Int): QueryResult = run(sql, emptyList(), limit)

    override fun open(table: String, limit: Int): QueryResult = edits.open(table, limit)

    override fun set(table: String, key: String, column: String, value: String?): CellWritten = edits.set(table, key, column, value)

    private fun run(sql: String, args: List<String>, limit: Int): QueryResult = guard {
        connection.prepareStatement(sql).use { s ->
            // One more than asked for tells whether there were more; a limit near the largest number must not wrap.
            s.maxRows = if (limit < Int.MAX_VALUE) limit + 1 else 0
            for ((i, arg) in args.withIndex()) s.setString(i + 1, arg)
            if (!s.execute()) return@guard QueryResult(emptyList(), emptyList(), changed = s.updateCount.coerceAtLeast(0))
            s.resultSet.use { r ->
                val meta = r.metaData
                val columns = (1..meta.columnCount).map { meta.getColumnLabel(it) }
                val rows = ArrayList<Array<String?>>()
                var more = false
                while (r.next()) {
                    if (rows.size == limit) {
                        more = true
                        break
                    }
                    rows.add(Array(columns.size) { i ->
                        if (meta.getColumnType(i + 1) == Types.BLOB) r.getBytes(i + 1)?.let { "<${it.size} bytes>" }
                        else r.getString(i + 1)
                    })
                }
                QueryResult(columns, rows, truncated = more)
            }
        }
    }

    override fun close() = connection.close()

    private inline fun <T> guard(block: () -> T): T =
        try {
            block()
        } catch (e: SQLException) {
            throw DatabaseError(e.message?.substringAfter("] ")?.removePrefix("SQL error or missing database (")?.removeSuffix(")") ?: e.toString())
        }

    companion object {
        /** The database of a file the user picked: its bytes in a temporary file, which is what SQLite opens. */
        fun copyOf(name: String, bytes: ByteArray): JdbcDatabase {
            val copy = File.createTempFile("kpui-picked", ".db")
            copy.deleteOnExit()
            copy.writeBytes(bytes)
            return JdbcDatabase(copy, copyOf = name)
        }

        private fun seed(file: File) {
            val sample = SampleDatabase()
            DriverManager.getConnection("jdbc:sqlite:" + file.path).use { c ->
                c.autoCommit = false
                for (table in sample.tables()) {
                    val rows = sample.run("SELECT * FROM ${table.name}", Int.MAX_VALUE)
                    c.createStatement().use { it.execute("CREATE TABLE ${table.name} (" + rows.columns.joinToString { n -> if (n == "id") "id INTEGER PRIMARY KEY" else "\"$n\"" } + ")") }
                    c.prepareStatement("INSERT INTO ${table.name} VALUES (" + rows.columns.joinToString { "?" } + ")").use { insert ->
                        for (row in rows.rows) {
                            row.forEachIndexed { i, v -> insert.setString(i + 1, v) }
                            insert.addBatch()
                        }
                        insert.executeBatch()
                    }
                }
                c.commit()
            }
        }
    }
}

/**
 * Follows a log file as it grows, as `tail -f` does: what is there first, then what is added,
 * read every half second on a thread of its own and handed to [deliver]. A file that becomes
 * shorter was rotated or cleared, and is read again from its start.
 */
class FileTail(private val file: File, private val deliver: (String, Boolean) -> Unit) {
    @Volatile private var running = true

    fun start() {
        Thread({
            var offset = 0L
            val buffer = ByteArray(256 * 1024)
            while (running) {
                try {
                    val length = file.length()
                    if (length < offset) {
                        offset = 0
                        deliver("", true)
                    }
                    if (length > offset) {
                        RandomAccessFile(file, "r").use { raf ->
                            raf.seek(offset)
                            while (offset < length) {
                                val n = raf.read(buffer, 0, minOf(buffer.size.toLong(), length - offset).toInt())
                                if (n <= 0) break
                                offset += n
                                // A cut in the middle of a character is rare in logs and only marks it.
                                deliver(String(buffer, 0, n, Charsets.UTF_8), false)
                            }
                        }
                    }
                } catch (_: Exception) {
                    // Not there (yet), or not readable: try again.
                }
                Thread.sleep(500)
            }
        }, "kpui-tail").apply { isDaemon = true; start() }
    }

    fun stop() {
        running = false
    }
}

/** Hands text read off the UI thread to [model] on it, unless a file was opened in its place meanwhile. */
fun LogModel.feed(text: String, cleared: Boolean) {
    javax.swing.SwingUtilities.invokeLater {
        if (fromFile) return@invokeLater
        if (cleared) clear()
        append(text)
    }
}
