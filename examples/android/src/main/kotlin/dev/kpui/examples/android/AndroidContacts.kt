package dev.kpui.examples.android

import android.content.Context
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
class AndroidContacts(context: Context) : ContactSource {
    private val context = context.applicationContext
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

    override fun format(number: String): String = PhoneNumberUtils.formatNumber(number, country) ?: number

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
