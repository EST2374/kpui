package dev.kpui.examples.android

import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import dev.kpui.Kpui
import dev.kpui.examples.apps.AppLook

/**
 * Tells kpui's apps in packages of their own, the keyboard first, which shape and colour the user
 * picked in kpui Settings ([AppLook]): `content://<package>.look` has one row with `shape` (a name
 * of `AppShape`) and `color` (RRGGBB), each `null` for the look as designed. Any app may read it,
 * since it says nothing about the user but a favourite colour, and none can write it.
 */
class LookProvider : ContentProvider() {
    override fun onCreate(): Boolean = true

    override fun query(uri: Uri, projection: Array<out String>?, selection: String?, selectionArgs: Array<out String>?, sortOrder: String?): Cursor {
        val kept = Kpui.settings(AppLook.STORE)
        val columns = arrayOf(AppLook.SHAPE, AppLook.COLOR)
        return MatrixCursor(columns, 1).apply { addRow(columns.map { kept[it] }) }
    }

    override fun getType(uri: Uri): String = "vnd.android.cursor.item/vnd.kpui.look"

    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0
    override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?): Int = 0

    companion object {
        /**
         * Tells those who watch the look whenever the user picks another, for as long as the process
         * runs. Not in a released app without the provider, where Android refuses it with an exception.
         */
        fun announceChanges(context: Context) {
            val authority = "${context.packageName}.look"
            if (context.packageManager.resolveContentProvider(authority, 0) == null) return
            val uri = Uri.parse("content://$authority")
            val kept = Kpui.settings(AppLook.STORE)
            for (key in listOf(AppLook.SHAPE, AppLook.COLOR)) kept.observe(key) { context.contentResolver.notifyChange(uri, null) }
        }
    }
}
