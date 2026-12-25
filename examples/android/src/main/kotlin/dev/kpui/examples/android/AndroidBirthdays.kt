package dev.kpui.examples.android

import android.content.Context
import android.content.pm.PackageManager
import android.database.ContentObserver
import android.os.Handler
import android.os.Looper
import android.provider.ContactsContract
import android.provider.ContactsContract.CommonDataKinds.Event
import android.provider.ContactsContract.Data
import android.util.Log
import dev.kpui.Subscription
import dev.kpui.examples.apps.calendar.Birthday
import dev.kpui.examples.apps.calendar.BirthdayCalendar
import dev.kpui.examples.apps.calendar.BirthdaySource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * The birthdays in the phone's contacts, whichever account they are in; a person is known by the
 * number of their contact. Everything here runs on the main thread but the reading itself.
 */
class AndroidBirthdays(private val context: Context) : BirthdaySource {
    private val scope = MainScope()
    private var kept: List<Birthday>? = null
    private var watching = false
    private var reading: Job? = null
    private var listeners = emptyList<() -> Unit>()

    override val permissions: List<String> get() = listOf(BirthdayCalendar.PERMISSION)

    private val allowed: Boolean get() = context.checkSelfPermission(BirthdayCalendar.PERMISSION) == PackageManager.PERMISSION_GRANTED

    override suspend fun all(): List<Birthday>? {
        if (!allowed) return null
        watch()
        return kept ?: read().also { kept = it }
    }

    // Not before they may be read: Android refuses this, too.
    private fun watch() {
        if (watching) return
        watching = true
        context.contentResolver.registerContentObserver(
            ContactsContract.AUTHORITY_URI, true,
            object : ContentObserver(Handler(Looper.getMainLooper())) {
                override fun onChange(selfChange: Boolean) = changed()
            },
        )
    }

    // The contacts change often, and hardly ever a birthday; a sync writes many, one after the other.
    private fun changed() {
        reading?.cancel()
        reading = scope.launch {
            delay(1_000L)
            val now = if (allowed) read() else null
            if (now == kept) return@launch
            kept = now
            for (listener in listeners) listener()
        }
    }

    private suspend fun read(): List<Birthday>? = withContext(Dispatchers.IO) {
        try {
            val found = LinkedHashMap<String, Birthday>()
            context.contentResolver.query(
                Data.CONTENT_URI, arrayOf(Data.CONTACT_ID, Data.DISPLAY_NAME_PRIMARY, Event.START_DATE),
                "${Data.MIMETYPE}=? AND ${Event.TYPE}=${Event.TYPE_BIRTHDAY}", arrayOf(Event.CONTENT_ITEM_TYPE), Data._ID,
            )?.use { c ->
                while (c.moveToNext()) {
                    val birthday = Birthday.of(c.getLong(0).toString(), c.getString(1).orEmpty(), c.getString(2).orEmpty()) ?: continue
                    // Somebody who is in two accounts is one contact: the date that says more counts.
                    val other = found[birthday.person]
                    if (other == null || other.year == null && birthday.year != null) found[birthday.person] = birthday
                }
            }
            found.values.toList()
        } catch (e: RuntimeException) {
            Log.w("kpui-calendar", "Could not read the birthdays", e)
            null
        }
    }

    override fun observe(onChange: () -> Unit): Subscription {
        listeners = listeners + onChange
        return Subscription { listeners = listeners - onChange }
    }
}
