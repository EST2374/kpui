package dev.kpui.examples.messenger

import androidx.sqlite.SQLITE_DATA_FLOAT
import androidx.sqlite.SQLITE_DATA_INTEGER
import androidx.sqlite.SQLITE_DATA_NULL
import androidx.sqlite.SQLITE_DATA_TEXT
import androidx.sqlite.SQLiteConnection
import androidx.sqlite.SQLiteException
import androidx.sqlite.execSQL
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import java.io.File
import java.io.RandomAccessFile
import kotlin.io.path.createTempDirectory
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** The desktop's encrypted database file, and the store around it; [ServerStoreTest] puts chats into it. */
class EncryptedSqliteTest {
    private val folder = createTempDirectory("chats").toFile()
    private val file = File(folder, "chats.db")
    private val key = ByteArray(32) { it.toByte() }

    @AfterTest
    fun clean() {
        folder.deleteRecursively()
    }

    private fun <T> SQLiteConnection.one(sql: String, read: (androidx.sqlite.SQLiteStatement) -> T): T {
        val statement = prepare(sql)
        try {
            assertTrue(statement.step())
            return read(statement)
        } finally {
            statement.close()
        }
    }

    private fun written() = EncryptedSqlite(key).open(file.path).also { open ->
        open.execSQL("CREATE TABLE notes (id INTEGER PRIMARY KEY, words TEXT, part REAL, raw BLOB)")
        val insert = open.prepare("INSERT INTO notes (words, part, raw) VALUES (?, ?, ?)")
        for (words in listOf("a secret word", "another ✓")) {
            insert.bindText(1, words)
            insert.bindDouble(2, 0.5)
            insert.bindBlob(3, byteArrayOf(1, 0, -1))
            assertFalse(insert.step())
            insert.reset()
        }
        insert.close()
    }

    @Test
    fun whatIsWrittenIsThereWithTheKeyAndOnlyWithIt() {
        written().close()
        val open = EncryptedSqlite(key).open(file.path)
        open.one("SELECT id, words, part, raw, NULL FROM notes ORDER BY id DESC LIMIT 1") {
            assertEquals(2L, it.getLong(0))
            assertEquals("another ✓", it.getText(1))
            assertEquals(0.5, it.getDouble(2))
            assertContentEquals(byteArrayOf(1, 0, -1), it.getBlob(3))
            assertEquals(listOf(SQLITE_DATA_INTEGER, SQLITE_DATA_TEXT, SQLITE_DATA_FLOAT, SQLITE_DATA_NULL), listOf(0, 1, 2, 4).map(it::getColumnType))
            assertTrue(it.isNull(4))
            assertEquals("words", it.getColumnName(1))
            assertFalse(it.step())
        }
        open.close()
        assertTrue(EncryptedSqlite(key).opens(file.path))
        assertFalse(EncryptedSqlite(ByteArray(32)).opens(file.path))
        val bytes = file.readBytes().toString(Charsets.ISO_8859_1)
        for (word in listOf("a secret word", "notes", "SQLite format")) assertFalse(word in bytes, "“$word” can be read in the file")
    }

    @Test
    fun aTransactionIsTakenBackOrKept() {
        val open = written()
        assertFalse(open.inTransaction())
        open.execSQL("BEGIN IMMEDIATE TRANSACTION")
        assertTrue(open.inTransaction())
        open.execSQL("DELETE FROM notes")
        open.execSQL("SAVEPOINT 'one'")
        open.execSQL("ROLLBACK TRANSACTION TO SAVEPOINT 'one'")
        assertTrue(open.inTransaction())
        open.execSQL("ROLLBACK TRANSACTION")
        assertFalse(open.inTransaction())
        assertEquals(2L, open.one("SELECT count(*) FROM notes") { it.getLong(0) })
        assertFailsWith<SQLiteException> { open.execSQL("INSERT INTO nowhere VALUES (1)") }
        open.close()
    }

    @Test
    fun aDamagedFileOrAnotherKeyBeginsAnew() = runBlocking {
        val store = FileChatStore(folder)
        written().close()
        store.use(key) { _, _ -> assertTrue(file.exists()) }
        store.use(ByteArray(32)) { _, _ -> assertFalse(file.exists(), "another key") }
        file.writeText("not a database at all, but long enough to look like the head of one".repeat(100))
        store.use(key) { _, _ -> assertFalse(file.exists(), "damaged") }
        written().close()
        store.forget()
        assertEquals(listOf("chats.lock"), folder.list()?.toList())
    }

    @Test
    fun onlyOneHasTheStoreAtATime() = runBlocking {
        val first = CompletableDeferred<Unit>()
        val order = ArrayList<String>()
        val holding = launch { FileChatStore(folder).use(key) { _, _ -> order += "first"; first.await(); order += "done" } }
        val waiting = launch { FileChatStore(folder).use(key) { _, _ -> order += "second" } }
        while (order.isEmpty()) kotlinx.coroutines.yield()
        first.complete(Unit)
        holding.join()
        waiting.join()
        assertEquals(listOf("first", "done", "second"), order)
        // What another program does; the system knows no difference.
        RandomAccessFile(File(folder, "chats.lock"), "rw").use { other ->
            other.channel.lock()
            assertFailsWith<ChatStoreTaken> { FileChatStore(folder).use(key) { _, _ -> } }
        }
        FileChatStore(folder).use(key) { _, _ -> }
    }
}
