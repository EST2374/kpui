package dev.kpui.examples.android

import android.content.ContentValues
import android.content.Context
import android.provider.BlockedNumberContract
import android.util.Log
import dev.kpui.examples.apps.messages.BlockedNumbers
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * The phone's own list of blocked numbers (S6), `BlockedNumberContract`. The system checks it
 * before any app sees an SMS, an MMS or a call, so blocking here is blocking everywhere, and
 * the phone's own apps show the same list. Only the default SMS or phone app may read and
 * change it: for any other app the calls throw, which reads here as an empty list and refused
 * changes.
 */
class AndroidBlockedNumbers(context: Context) : BlockedNumbers {
    private val app = context.applicationContext

    override suspend fun numbers(): List<String> = withContext(Dispatchers.IO) {
        try {
            val columns = arrayOf(BlockedNumberContract.BlockedNumbers.COLUMN_ORIGINAL_NUMBER)
            app.contentResolver.query(BlockedNumberContract.BlockedNumbers.CONTENT_URI, columns, null, null, null)?.use { c ->
                val out = ArrayList<String>()
                while (c.moveToNext()) c.getString(0)?.takeIf { it.isNotBlank() }?.let { out += it }
                out
            }.orEmpty()
        } catch (e: SecurityException) {
            emptyList()
        }
    }

    override suspend fun block(number: String): Boolean = withContext(Dispatchers.IO) {
        try {
            val values = ContentValues().apply { put(BlockedNumberContract.BlockedNumbers.COLUMN_ORIGINAL_NUMBER, number) }
            app.contentResolver.insert(BlockedNumberContract.BlockedNumbers.CONTENT_URI, values) != null
        } catch (e: SecurityException) {
            Log.w(TAG, "Not allowed to block a number", e)
            false
        } catch (e: IllegalArgumentException) {
            // A sender the list does not take (an empty one).
            false
        }
    }

    override suspend fun unblock(number: String): Boolean = withContext(Dispatchers.IO) {
        try {
            BlockedNumberContract.unblock(app, number) > 0
        } catch (e: SecurityException) {
            Log.w(TAG, "Not allowed to unblock a number", e)
            false
        }
    }

    private companion object {
        const val TAG = "kpui-blocked"
    }
}
