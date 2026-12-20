package dev.kpui.examples.android

import android.app.Activity
import android.content.Intent
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteException
import android.net.Uri
import android.os.Bundle
import android.os.Environment
import android.provider.OpenableColumns
import dev.kpui.android.setKpuiContent
import dev.kpui.examples.apps.db.CellWritten
import dev.kpui.examples.apps.db.Database
import dev.kpui.examples.apps.db.DatabaseError
import dev.kpui.examples.apps.db.DbModel
import dev.kpui.examples.apps.db.DbView
import dev.kpui.examples.apps.db.NoDatabase
import dev.kpui.examples.apps.db.QueryResult
import dev.kpui.examples.apps.db.SampleDatabase
import dev.kpui.examples.apps.db.SqliteEdits
import dev.kpui.examples.apps.db.TableInfo
import java.io.File

/**
 * The database client on the phone, on Android's own SQLite: a database of the app's (`apps.db`,
 * made with the sample tables the first time), to try statements on.
 *
 * An SQLite file another app hands over ("open with") or one picked with the client's Open
 * button is shown instead. SQLite opens files, not what a content provider streams, so such a
 * file is copied into the cache first, and what is changed stays in the copy; the client says
 * so under the file's name. Only a file that this app's own Files hands over is opened where
 * it lies, since both are one app with one access to the storage.
 */
class DatabaseActivity : Activity() {
    // The file of an "open with", or null when the client was started from its icon.
    private val handed: Uri? by lazy { intent?.takeIf { it.action == Intent.ACTION_VIEW }?.data }

    private val model by lazy {
        val uri = handed
        val first = if (uri != null) NoDatabase(nameOf(uri)) else AndroidDatabase(openOrMake())
        DbModel(first, now = System::currentTimeMillis, opener = ::copyOf)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setKpuiContent { DbView(model) }
        // A handed file may have to be copied first, which the client does away from the UI thread.
        val uri = handed
        if (uri != null) model.replace(nameOf(uri)) { openHanded(uri) } else model.start()
    }

    override fun onDestroy() {
        model.database.close()
        super.onDestroy()
    }

    // A file of the shared storage that this app's Files handed over is opened itself when the
    // app may write there; anything else as a copy.
    private fun openHanded(uri: Uri): Database {
        if (uri.authority == "$packageName.files") {
            val root = Environment.getExternalStorageDirectory().canonicalFile
            val file = File(root, uri.path.orEmpty().removePrefix("/")).canonicalFile
            if (file.path.startsWith(root.path + File.separator) && file.isFile && file.canWrite()) {
                return AndroidDatabase(SQLiteDatabase.openDatabase(file.path, null, SQLiteDatabase.OPEN_READWRITE))
            }
        }
        val copy = File(cacheDir, "opened.db")
        contentResolver.openInputStream(uri).use { input ->
            requireNotNull(input) { "the file cannot be read" }
            copy.outputStream().use { input.copyTo(it) }
        }
        return AndroidDatabase(SQLiteDatabase.openDatabase(copy.path, null, SQLiteDatabase.OPEN_READWRITE), copyOf = nameOf(uri))
    }

    private fun nameOf(uri: Uri): String = runCatching {
        contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) c.getString(0) else null
        }
    }.getOrNull() ?: uri.lastPathSegment?.substringAfterLast('/') ?: "database"

    // What the picker handed over, as a file SQLite can open. One copy at a time: the one before
    // is closed by the client once this one is shown, and Android keeps a deleted file readable
    // while it is open.
    private fun copyOf(name: String, bytes: ByteArray): Database {
        val copy = File(cacheDir, "picked-${System.nanoTime()}.db")
        cacheDir.listFiles { file -> file.name.startsWith("picked-") }?.forEach { it.delete() }
        copy.writeBytes(bytes)
        return AndroidDatabase(SQLiteDatabase.openDatabase(copy.path, null, SQLiteDatabase.OPEN_READWRITE), copyOf = name)
    }

    private fun openOrMake(): SQLiteDatabase {
        val file = getDatabasePath("apps.db")
        val fresh = !file.exists()
        file.parentFile?.mkdirs()
        val db = SQLiteDatabase.openOrCreateDatabase(file, null)
        if (fresh) seed(db)
        return db
    }

    // The sample's tables, as real ones.
    private fun seed(db: SQLiteDatabase) {
        val sample = SampleDatabase()
        db.beginTransaction()
        try {
            for (table in sample.tables()) {
                val rows = sample.run("SELECT * FROM ${table.name}", Int.MAX_VALUE)
                db.execSQL("CREATE TABLE ${table.name} (" + rows.columns.joinToString { if (it == "id") "id INTEGER PRIMARY KEY" else "\"$it\"" } + ")")
                val marks = rows.columns.joinToString { "?" }
                for (row in rows.rows) db.execSQL("INSERT INTO ${table.name} VALUES ($marks)", row)
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }
}

/** Android's SQLite behind the client's [Database]; [copyOf] names the file it is a copy of, when it is one. */
private class AndroidDatabase(private val db: SQLiteDatabase, copyOf: String? = null) : Database {
    private val edits = SqliteEdits(::run)

    override val name: String = copyOf ?: db.path.substringAfterLast('/')

    override val note: String? = if (copyOf != null) "A copy: what is changed here does not reach the file" else null

    override fun open(table: String, limit: Int): QueryResult = edits.open(table, limit)

    override fun set(table: String, key: String, column: String, value: String?): CellWritten = edits.set(table, key, column, value)

    override fun tables(): List<TableInfo> {
        val found = ArrayList<TableInfo>()
        db.rawQuery("SELECT name, type FROM sqlite_master WHERE type IN ('table', 'view') AND name NOT LIKE 'sqlite_%' AND name != 'android_metadata' ORDER BY name", null).use { c ->
            while (c.moveToNext()) {
                val name = c.getString(0)
                val rows = runCatching { android.database.DatabaseUtils.queryNumEntries(db, "\"" + name.replace("\"", "\"\"") + "\"") }.getOrNull()
                found.add(TableInfo(name, c.getString(1), rows))
            }
        }
        return found
    }

    override fun run(sql: String, limit: Int): QueryResult = run(sql, emptyList(), limit)

    private fun run(sql: String, args: List<String>, limit: Int): QueryResult {
        try {
            val verb = sql.trimStart().substringBefore(' ').uppercase()
            if (verb in QUERIES) {
                db.rawQuery(sql, args.toTypedArray()).use { c -> return read(c, limit) }
            }
            val bound: Array<Any?> = args.toTypedArray()
            db.execSQL(sql, bound)
            val changed = db.rawQuery("SELECT changes()", null).use { c -> if (c.moveToFirst()) c.getInt(0) else 0 }
            return QueryResult(emptyList(), emptyList(), changed = changed)
        } catch (e: SQLiteException) {
            throw DatabaseError(e.message ?: e.toString())
        }
    }

    private fun read(c: Cursor, limit: Int): QueryResult {
        val rows = ArrayList<Array<String?>>()
        var more = false
        while (c.moveToNext()) {
            if (rows.size == limit) {
                more = true
                break
            }
            rows.add(Array(c.columnCount) { i ->
                when (c.getType(i)) {
                    Cursor.FIELD_TYPE_NULL -> null
                    Cursor.FIELD_TYPE_BLOB -> "<${c.getBlob(i).size} bytes>"
                    else -> c.getString(i)
                }
            })
        }
        return QueryResult(c.columnNames.toList(), rows, truncated = more)
    }

    override fun close() = db.close()

    private companion object {
        val QUERIES = setOf("SELECT", "PRAGMA", "WITH", "EXPLAIN", "VALUES")
    }
}
