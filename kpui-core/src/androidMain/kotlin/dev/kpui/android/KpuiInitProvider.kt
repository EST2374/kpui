package dev.kpui.android

import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.net.Uri
import android.os.Bundle
import kotlin.concurrent.Volatile

/**
 * Hands kpui the application's context when the process starts, before `Application.onCreate`,
 * as AndroidX's start-up library does: [dev.kpui.Kpui.settings] and [dev.kpui.Kpui.secrets]
 * then work anywhere, also in a receiver that runs without a window. Declared in kpui-core's
 * manifest. Other apps cannot reach it. The app's own further processes keep their settings
 * through it ([AndroidSettingsHost]).
 */
class KpuiInitProvider : ContentProvider() {
    override fun onCreate(): Boolean {
        remember(context ?: return false)
        return true
    }

    override fun call(method: String, arg: String?, extras: Bundle?): Bundle? =
        SettingsProcesses.answer(method, extras) ?: super.call(method, arg, extras)

    override fun query(uri: Uri, projection: Array<out String>?, selection: String?, selectionArgs: Array<out String>?, sortOrder: String?): Cursor? = null
    override fun getType(uri: Uri): String? = null
    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0
    override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?): Int = 0

    internal companion object {
        /** The application's context, once the process has started (or a `KpuiView` was made). */
        @Volatile
        var context: Context? = null
            private set

        /** Keeps [context]'s application context, unless one is kept already. */
        fun remember(context: Context) {
            if (this.context == null) this.context = context.applicationContext ?: context
        }
    }
}
