package dev.kpui.examples.android

import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import org.robolectric.Robolectric

/**
 * A provider of the phone made up for a test: rows by the path they are asked under, each a map
 * from a column's name to its value. It answers a query with the rows of the longest path that
 * starts the asked one, in the order given, with the columns asked for; it does not filter or
 * sort, so a test gives it the rows as the real provider would return them.
 */
class Tables : ContentProvider() {
    private val tables = LinkedHashMap<String, List<Map<String, Any?>>>()

    /** What every query is refused with, as a provider does without its permission. */
    var refusal: SecurityException? = null

    /** The paths asked, oldest first. */
    val asked = ArrayList<String>()

    /** Puts [rows] at the path of [uri]. */
    fun put(uri: Uri, vararg rows: Map<String, Any?>) {
        tables[uri.path.orEmpty()] = rows.toList()
    }

    override fun onCreate(): Boolean = true

    override fun query(uri: Uri, projection: Array<String>?, selection: String?, selectionArgs: Array<String>?, sortOrder: String?): Cursor {
        refusal?.let { throw it }
        val path = uri.path.orEmpty()
        asked += path
        val rows = tables.entries.filter { path == it.key || path.startsWith(it.key + "/") }.maxByOrNull { it.key.length }?.value.orEmpty()
        val columns = projection ?: rows.flatMap { it.keys }.distinct().toTypedArray()
        return MatrixCursor(columns).also { cursor -> for (row in rows) cursor.addRow(columns.map { row[it] }) }
    }

    override fun getType(uri: Uri): String? = null
    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<String>?): Int = 0
    override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<String>?): Int = 0

    companion object {
        /** Makes the phone's provider for [authority]. */
        fun at(authority: String): Tables = Robolectric.buildContentProvider(Tables::class.java).create(authority).get()
    }
}
