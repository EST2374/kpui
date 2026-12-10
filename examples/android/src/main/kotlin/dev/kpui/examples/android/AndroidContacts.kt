package dev.kpui.examples.android

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.ContentUris
import android.content.Context
import android.content.Intent
import android.database.ContentObserver
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.provider.ContactsContract
import android.provider.ContactsContract.CommonDataKinds.Phone
import android.telephony.PhoneNumberUtils
import android.telephony.TelephonyManager
import dev.kpui.Image
import dev.kpui.Subscription
import dev.kpui.examples.apps.contacts.Contact
import dev.kpui.examples.apps.contacts.ContactSource
import dev.kpui.examples.apps.contacts.PhoneNumber
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * The phone's contacts from `ContactsContract` (needs `READ_CONTACTS`): every contact with a
 * number, its numbers with their labels, whether it is a favourite, and its thumbnail.
 */
class AndroidContacts(private val starter: Context) : ContactSource {
    private val context = starter.applicationContext
    private val resolver = this.context.contentResolver

    // Thumbnails by their URI, which changes when the photo does: a reload after a change decodes
    // only new photos. Loading pictures as they scroll into view is K8's.
    private val photos = ConcurrentHashMap<String, Image>()

    /** The phone's country for formatting: the network's, the SIM's, or the language's. */
    private val country: String by lazy {
        val telephony = this.context.getSystemService(TelephonyManager::class.java)
        listOf(telephony?.networkCountryIso, telephony?.simCountryIso, Locale.getDefault().country)
            .firstOrNull { !it.isNullOrEmpty() }!!.uppercase()
    }

    override suspend fun contacts(): List<Contact> = withContext(Dispatchers.IO) {
        val projection = arrayOf(
            Phone.CONTACT_ID, Phone.DISPLAY_NAME_PRIMARY, Phone.NUMBER, Phone.NORMALIZED_NUMBER,
            Phone.TYPE, Phone.LABEL, Phone.STARRED, Phone.PHOTO_THUMBNAIL_URI,
        )
        class Building(val id: Long, val name: String, val starred: Boolean, val photo: String?) {
            val numbers = ArrayList<PhoneNumber>()
            val seen = HashSet<String>()
        }
        val byId = LinkedHashMap<Long, Building>()
        resolver.query(Phone.CONTENT_URI, projection, null, null, "${Phone.DISPLAY_NAME_PRIMARY} COLLATE LOCALIZED ASC")?.use { c ->
            while (c.moveToNext()) {
                val id = c.getLong(0)
                val name = c.getString(1) ?: continue
                val number = c.getString(2) ?: continue
                val contact = byId.getOrPut(id) { Building(id, name, c.getInt(6) != 0, c.getString(7)) }
                // The same number saved twice (from two accounts) shows once.
                if (!contact.seen.add(c.getString(3) ?: number.filter { it.isDigit() || it == '+' })) continue
                val label = readable(Phone.getTypeLabel(context.resources, c.getInt(4), c.getString(5)).toString())
                contact.numbers += PhoneNumber(number, label)
            }
        }
        byId.values.map { Contact(it.id, it.name, it.numbers, it.starred, it.photo?.let(::photo)) }
    }

    override suspend fun lookup(number: String): Contact? = withContext(Dispatchers.IO) {
        val uri = Uri.withAppendedPath(ContactsContract.PhoneLookup.CONTENT_FILTER_URI, Uri.encode(number))
        val projection = arrayOf(
            ContactsContract.PhoneLookup._ID, ContactsContract.PhoneLookup.DISPLAY_NAME,
            ContactsContract.PhoneLookup.STARRED, ContactsContract.PhoneLookup.PHOTO_THUMBNAIL_URI,
        )
        resolver.query(uri, projection, null, null, null)?.use { c ->
            if (!c.moveToFirst()) return@use null
            Contact(c.getLong(0), c.getString(1) ?: number, listOf(PhoneNumber(number)), c.getInt(2) != 0, c.getString(3)?.let(::photo))
        }
    }

    /**
     * [number] as the phone's own apps show it: a number of this country in national form
     * (`0660 1072131`), any other in international form (`+49 151 23456789`).
     */
    override fun format(number: String): String =
        PhoneNumberUtils.formatNumber(national(number) ?: number, country) ?: number

    // Android has no public map from a country to its calling code (FEEDBACK.md, "Everyday
    // apps" 5): a "+" number is this country's when dropping one to three digits of code and
    // putting the trunk "0" in front gives the same number here.
    private fun national(number: String): String? {
        val digits = number.filter { it.isDigit() || it == '+' }
        if (!digits.startsWith("+")) return null
        for (code in 1..3) {
            if (digits.length <= code + 4) break
            val candidate = "0" + digits.substring(code + 1)
            if (PhoneNumberUtils.formatNumberToE164(candidate, country) == digits) return candidate
        }
        return null
    }

    // The system's editor, which knows every account's fields; kpui's own waits (T7).
    override fun edit(id: Long?, number: String) {
        val intent = if (id != null) {
            Intent(Intent.ACTION_EDIT, ContentUris.withAppendedId(ContactsContract.Contacts.CONTENT_URI, id))
                // Without it, some editors stay in their own app after saving instead of coming back.
                .putExtra("finishActivityOnSaveCompleted", true)
        } else {
            Intent(Intent.ACTION_INSERT, ContactsContract.Contacts.CONTENT_URI)
                .apply { if (number.isNotEmpty()) putExtra(ContactsContract.Intents.Insert.PHONE, number) }
                .putExtra("finishActivityOnSaveCompleted", true)
        }
        if (starter !is Activity) intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        try {
            starter.startActivity(intent)
        } catch (e: ActivityNotFoundException) {
            // No contacts app to edit in.
        }
    }

    override fun observe(onChange: () -> Unit): Subscription {
        val observer = object : ContentObserver(Handler(Looper.getMainLooper())) {
            override fun onChange(selfChange: Boolean) = onChange()
        }
        resolver.registerContentObserver(ContactsContract.Contacts.CONTENT_URI, true, observer)
        return Subscription { resolver.unregisterContentObserver(observer) }
    }

    // Some accounts save the type as a custom label in capitals ("MOBILE"); the system's own
    // labels are written as words.
    private fun readable(label: String): String =
        if (label.length > 1 && label == label.uppercase()) label.lowercase().replaceFirstChar { it.titlecase() } else label

    private fun photo(uri: String): Image? = photos[uri] ?: try {
        resolver.openInputStream(Uri.parse(uri))?.use { BitmapFactory.decodeStream(it) }
            ?.let { Image(it.width, it.height, it) }
            ?.also { photos[uri] = it }
    } catch (e: Exception) {
        // A photo that went away between the query and here: the contact shows its initials.
        null
    }
}
