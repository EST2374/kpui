package dev.kpui.examples.android

import android.content.ContentProvider
import android.content.ContentValues
import android.content.pm.PackageManager
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.Binder
import android.os.Process
import dev.kpui.Kpui
import dev.kpui.examples.apps.launcher.AppJob

/**
 * Tells kpui's apps in packages of their own which apps the user chose on the launcher's page
 * "Your apps" ([ChosenApps]): `content://<package>.apps` has one row with a column for each
 * `AppJob`, the chosen activity or `null`. Which apps somebody uses is nobody else's business, so
 * only an app with the same signature gets an answer. None can write it.
 */
class ChoicesProvider : ContentProvider() {
    override fun onCreate(): Boolean = true

    override fun query(uri: Uri, projection: Array<out String>?, selection: String?, selectionArgs: Array<out String>?, sortOrder: String?): Cursor? {
        val packages = context?.packageManager ?: return null
        // Not a permission: Android would grant that only to apps installed after the launcher.
        if (packages.checkSignatures(Binder.getCallingUid(), Process.myUid()) != PackageManager.SIGNATURE_MATCH) return null
        val kept = Kpui.settings(ChosenApps.STORE)
        val jobs = AppJob.entries.map { it.name }
        return MatrixCursor(jobs.toTypedArray(), 1).apply { addRow(jobs.map { kept[it] }) }
    }

    override fun getType(uri: Uri): String = "vnd.android.cursor.item/vnd.kpui.apps"

    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0
    override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?): Int = 0
}
