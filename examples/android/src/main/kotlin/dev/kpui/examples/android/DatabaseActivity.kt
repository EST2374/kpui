package dev.kpui.examples.android

import android.app.Activity
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteException
import android.os.Bundle
import dev.kpui.android.setKpuiContent
import dev.kpui.examples.apps.db.Database
import dev.kpui.examples.apps.db.DatabaseError
import dev.kpui.examples.apps.db.DbModel
import dev.kpui.examples.apps.db.DbView
import dev.kpui.examples.apps.db.QueryResult
import dev.kpui.examples.apps.db.SampleDatabase
import dev.kpui.examples.apps.db.TableInfo

/**
 * The database client on the phone, on Android's own SQLite: a database of the app's (`apps.db`,
 * made with the sample tables the first time), to try statements on.
 */
class DatabaseActivity : Activity() {
    private val model by lazy { DbModel(AndroidDatabase(openOrMake()), now = System::currentTimeMillis) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setKpuiContent { DbView(model) }
        model.start()
    }

    override fun onDestroy() {
        model.database.close()
        super.onDestroy()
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

/** Android's SQLite behind the client's [Database]. */
private class AndroidDatabase(private val db: SQLiteDatabase) : Database {
    override val name: String = db.path.substringAfterLast('/')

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

    override fun run(sql: String, limit: Int): QueryResult {
        try {
            val verb = sql.trimStart().substringBefore(' ').uppercase()
            if (verb in QUERIES) {
                db.rawQuery(sql, null).use { c -> return read(c, limit) }
            }
            db.execSQL(sql)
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
