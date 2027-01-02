package dev.kpui.examples.android

import android.content.ContentProvider
import android.content.ContentUris
import android.content.ContentValues
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import org.robolectric.Robolectric

/**
 * A provider of the phone made up for a test: rows by the path they are asked under, each a map
 * from a column's name to its value. It answers a query with the rows of the longest path that
 * starts the asked one, in the order given, with the columns asked for; it does not filter or
 * sort, so a test gives it the rows as the real provider would return them. Rows put at an address
 * with a query (`?simple=true`) are for that address alone. What the app writes
 * it only writes down ([inserted], [deleted]): a query afterwards still gets the rows of the test.
 */
class Tables : ContentProvider() {
    private val tables = LinkedHashMap<String, List<Map<String, Any?>>>()

    /** What every query is refused with, as a provider does without its permission. */
    var refusal: SecurityException? = null

    /** Whether an insert is answered with nothing, as the phone's messages answer an app that is not the default one. */
    var takesNothing = false

    /** Runs after each insert: the place to change the rows as the phone would. */
    var whenInserted: () -> Unit = {}

    /** The paths asked, oldest first. */
    val asked = ArrayList<String>()

    /** What was inserted, oldest first: the path and the values. Each got the next number as its id. */
    val inserted = ArrayList<Pair<String, ContentValues>>()

    /** The paths of what was deleted, oldest first. */
    val deleted = ArrayList<String>()

    /** Puts [rows] at the path of [uri]. */
    fun put(uri: Uri, vararg rows: Map<String, Any?>) {
        tables[addressOf(uri)] = rows.toList()
    }

    private fun addressOf(uri: Uri): String = uri.path.orEmpty() + uri.query?.let { "?$it" }.orEmpty()

    override fun onCreate(): Boolean = true

    override fun query(uri: Uri, projection: Array<String>?, selection: String?, selectionArgs: Array<String>?, sortOrder: String?): Cursor {
        refusal?.let { throw it }
        val path = uri.path.orEmpty()
        asked += path
        val rows = tables[addressOf(uri)] ?: tables.entries.filter { path == it.key || path.startsWith(it.key + "/") }.maxByOrNull { it.key.length }?.value.orEmpty()
        val columns = projection ?: rows.flatMap { it.keys }.distinct().toTypedArray()
        return MatrixCursor(columns).also { cursor -> for (row in rows) cursor.addRow(columns.map { row[it] }) }
    }

    override fun getType(uri: Uri): String? = null
    override fun insert(uri: Uri, values: ContentValues?): Uri? {
        refusal?.let { throw it }
        if (takesNothing) return null
        inserted += uri.path.orEmpty() to ContentValues(values)
        whenInserted()
        return ContentUris.withAppendedId(uri, inserted.size.toLong())
    }

    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<String>?): Int {
        refusal?.let { throw it }
        deleted += uri.path.orEmpty()
        return 1
    }

    override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<String>?): Int = 0

    companion object {
        /** Makes the phone's provider for [authority]. */
        fun at(authority: String): Tables = Robolectric.buildContentProvider(Tables::class.java).create(authority).get()
    }
}
