package dev.kpui.examples.messenger

import androidx.sqlite.SQLITE_DATA_BLOB
import androidx.sqlite.SQLITE_DATA_FLOAT
import androidx.sqlite.SQLITE_DATA_INTEGER
import androidx.sqlite.SQLITE_DATA_NULL
import androidx.sqlite.SQLITE_DATA_TEXT
import androidx.sqlite.SQLiteConnection
import androidx.sqlite.SQLiteDriver
import androidx.sqlite.SQLiteException
import androidx.sqlite.SQLiteStatement
import org.sqlite.mc.SQLiteMCChacha20Config
import java.sql.Connection
import java.sql.PreparedStatement
import java.sql.ResultSet
import java.sql.SQLException

/**
 * SQLite with files that only [key], 32 bytes, opens: every page is encrypted with ChaCha20 and
 * carries a Poly1305 tag. Room's own driver for the JVM has no encryption, and SQLCipher, which
 * the phone uses, comes ready to use for Android only.
 */
internal class EncryptedSqlite(private val key: ByteArray) : SQLiteDriver {
    override fun open(fileName: String): SQLiteConnection = Open(connect(fileName))

    /** Whether the file at [path] is a database that [key] opens. */
    fun opens(path: String): Boolean = try {
        // The key is only used once something is read.
        connect(path).use { it.createStatement().use { statement -> statement.executeQuery("SELECT count(*) FROM sqlite_master").use(ResultSet::next) } }
    } catch (e: SQLException) {
        // Everything else, such as a full disk, says nothing about the file.
        if (e.errorCode and 0xFF == NOT_A_DATABASE || e.errorCode and 0xFF == CORRUPT) false else throw e
    }

    private fun connect(path: String): Connection =
        SQLiteMCChacha20Config.getDefault().withRawUnsaltedKey(key).build().createConnection("jdbc:sqlite:$path")

    private class Open(private val connection: Connection) : SQLiteConnection {
        private var inTransaction = false

        override fun inTransaction(): Boolean = inTransaction

        override fun prepare(sql: String): SQLiteStatement = told {
            val word = sql.trimStart().takeWhile(Char::isLetter).uppercase()
            val ends = word == "COMMIT" || word == "END" || word == "ROLLBACK" && !BACK_TO.containsMatchIn(sql)
            Prepared(connection.prepareStatement(sql)) { if (word == "BEGIN") inTransaction = true else if (ends) inTransaction = false }
        }

        override fun close() = told { connection.close() }
    }

    private class Prepared(private val statement: PreparedStatement, private val ran: () -> Unit) : SQLiteStatement {
        // Asked now, since JDBC no longer tells once the last row was read. Of a statement without
        // any columns their count is an error instead of 0.
        private val columns = try {
            statement.metaData.let { about -> List(about.columnCount) { about.getColumnLabel(it + 1) } }
        } catch (_: SQLException) {
            emptyList()
        }
        private var rows: ResultSet? = null
        private var done = false

        override fun step(): Boolean = told {
            if (done) return@told false
            if (columns.isEmpty()) {
                statement.execute()
                done = true
                ran()
                return@told false
            }
            val rows = rows ?: statement.executeQuery().also { rows = it }
            rows.next().also { if (!it) done = true }
        }

        override fun reset() = told {
            rows?.close()
            rows = null
            done = false
        }

        override fun bindBlob(index: Int, value: ByteArray) = told { statement.setBytes(index, value) }
        override fun bindDouble(index: Int, value: Double) = told { statement.setDouble(index, value) }
        override fun bindLong(index: Int, value: Long) = told { statement.setLong(index, value) }
        override fun bindText(index: Int, value: String) = told { statement.setString(index, value) }
        override fun bindNull(index: Int) = told { statement.setNull(index, java.sql.Types.NULL) }
        override fun clearBindings() = told { statement.clearParameters() }

        private fun row(): ResultSet = rows ?: throw SQLiteException("no row")

        override fun getBlob(index: Int): ByteArray = told { row().getBytes(index + 1) ?: ByteArray(0) }
        override fun getDouble(index: Int): Double = told { row().getDouble(index + 1) }
        override fun getLong(index: Int): Long = told { row().getLong(index + 1) }
        override fun getText(index: Int): String = told { row().getString(index + 1).orEmpty() }
        override fun isNull(index: Int): Boolean = getColumnType(index) == SQLITE_DATA_NULL
        override fun getColumnCount(): Int = columns.size
        override fun getColumnName(index: Int): String = columns[index]

        override fun getColumnType(index: Int): Int = told {
            when (row().getObject(index + 1)) {
                null -> SQLITE_DATA_NULL
                is Double -> SQLITE_DATA_FLOAT
                is Number -> SQLITE_DATA_INTEGER
                is ByteArray -> SQLITE_DATA_BLOB
                else -> SQLITE_DATA_TEXT
            }
        }

        override fun close() = told {
            rows?.close()
            statement.close()
        }
    }

    private companion object {
        const val CORRUPT = 11
        const val NOT_A_DATABASE = 26
        val BACK_TO = Regex("\\bTO\\b", RegexOption.IGNORE_CASE)

        // Room knows SQLite's exceptions, not JDBC's.
        inline fun <T> told(block: () -> T): T = try {
            block()
        } catch (e: SQLException) {
            throw SQLiteException("Error code: ${e.errorCode}, message: ${e.message}")
        }
    }
}
