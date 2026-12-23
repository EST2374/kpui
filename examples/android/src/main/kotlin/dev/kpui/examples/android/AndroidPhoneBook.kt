package dev.kpui.examples.android

import android.Manifest
import android.accounts.Account
import android.accounts.AccountManager
import android.content.ContentProviderOperation
import android.content.ContentResolver
import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.content.pm.PackageManager
import android.database.ContentObserver
import android.database.Cursor
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.ContactsContract
import android.provider.ContactsContract.CommonDataKinds.Email
import android.provider.ContactsContract.CommonDataKinds.Event
import android.provider.ContactsContract.CommonDataKinds.Nickname
import android.provider.ContactsContract.CommonDataKinds.Note
import android.provider.ContactsContract.CommonDataKinds.Organization
import android.provider.ContactsContract.CommonDataKinds.Phone
import android.provider.ContactsContract.CommonDataKinds.Photo
import android.provider.ContactsContract.CommonDataKinds.StructuredName
import android.provider.ContactsContract.CommonDataKinds.StructuredPostal
import android.provider.ContactsContract.CommonDataKinds.Website
import android.provider.ContactsContract.Data
import android.provider.ContactsContract.RawContacts
import dev.kpui.examples.apps.contacts.ContactLabels
import dev.kpui.examples.apps.contacts.stored.Person
import dev.kpui.examples.apps.contacts.stored.PersonName
import dev.kpui.examples.apps.contacts.stored.PhoneBook
import dev.kpui.examples.apps.contacts.PhoneNumber
import dev.kpui.examples.apps.contacts.stored.PictureChange
import dev.kpui.examples.apps.contacts.stored.PostalAddress
import java.io.ByteArrayOutputStream
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * The phone's contacts under an account of this app's ([TYPE]), as a sync adapter writes them:
 * every contacts app shows and edits them, and Android marks what was changed. The entry's
 * `SOURCE_ID` is the contact's key, `SYNC1` its stamp; `SYNC2` and `SYNC3` say which picture was
 * written, since Android makes a smaller one of its own of it.
 */
class AndroidPhoneBook(
    private val context: Context,
    /** What the account is called when it is made: the user's name on the server. */
    private val called: () -> String,
    /** Called on the main thread after any change to the phone's contacts, once they were read for the first time. */
    private val onChange: () -> Unit = {},
) : PhoneBook {
    private val resolver = context.contentResolver
    private val accounts = AccountManager.get(context)
    private var watching = false

    /** The app's account, whatever it was called when it was made. */
    private val account: Account? get() = accounts.getAccountsByType(TYPE).firstOrNull()

    override val on: Boolean get() = account != null && NEEDED.all { context.checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED }

    // What only a sync adapter may do: write without marking the change, delete for good, set the SYNC columns.
    private fun Uri.own(account: Account): Uri = buildUpon()
        .appendQueryParameter(ContactsContract.CALLER_IS_SYNCADAPTER, "true")
        .appendQueryParameter(RawContacts.ACCOUNT_NAME, account.name)
        .appendQueryParameter(RawContacts.ACCOUNT_TYPE, account.type)
        .build()

    override suspend fun turn(on: Boolean): Boolean = withContext(Dispatchers.IO) {
        val there = account
        if (!on) return@withContext there == null || accounts.removeAccountExplicitly(there)
        if (there != null) return@withContext true
        val new = Account(called(), TYPE)
        if (!accounts.addAccountExplicitly(new, null, null)) return@withContext false
        // Without a group a contact shows only where its account says so.
        resolver.insert(
            ContactsContract.Settings.CONTENT_URI.own(new),
            ContentValues().apply {
                put(ContactsContract.Settings.ACCOUNT_NAME, new.name)
                put(ContactsContract.Settings.ACCOUNT_TYPE, new.type)
                put(ContactsContract.Settings.UNGROUPED_VISIBLE, 1)
                put(ContactsContract.Settings.SHOULD_SYNC, 1)
            },
        )
        // Android runs ContactsSyncService after a change made in any app, and once in an hour.
        ContentResolver.setIsSyncable(new, ContactsContract.AUTHORITY, 1)
        ContentResolver.setSyncAutomatically(new, ContactsContract.AUTHORITY, true)
        ContentResolver.addPeriodicSync(new, ContactsContract.AUTHORITY, Bundle.EMPTY, HOUR)
        true
    }

    override suspend fun entries(): List<PhoneBook.Entry> = withContext(Dispatchers.IO) {
        val own = account ?: return@withContext emptyList()
        // Not before: Android refuses this, too, to an app that may not read the contacts.
        if (!watching) {
            watching = true
            resolver.registerContentObserver(
                ContactsContract.AUTHORITY_URI, true,
                object : ContentObserver(Handler(Looper.getMainLooper())) {
                    override fun onChange(selfChange: Boolean) = this@AndroidPhoneBook.onChange()
                },
            )
        }
        val projection = arrayOf(RawContacts._ID, RawContacts.SOURCE_ID, RawContacts.SYNC1, RawContacts.VERSION, RawContacts.DIRTY, RawContacts.DELETED)
        val out = ArrayList<PhoneBook.Entry>()
        query(RawContacts.CONTENT_URI.own(own), projection, null) { c ->
            out += PhoneBook.Entry(c.getLong(0), c.getString(1), c.getString(2), c.getLong(3), c.getInt(4) != 0, c.getInt(5) != 0)
        }
        out
    }

    // -----------------------------------------------------------------------------------------
    // The rows: every kind the app has a place for, as the part of a Person it is
    // -----------------------------------------------------------------------------------------

    private data class Work(val company: String, val department: String, val title: String)

    /** One row: [part] is a piece of a [Person], by the row's kind. */
    private class Row(val id: Long, val kind: String, val part: Any, val raw: Long)

    private fun rows(where: String): List<Row> {
        val out = ArrayList<Row>()
        query(Data.CONTENT_URI, COLUMNS, where) { c ->
            val kind = c.getString(1)
            part(kind, c)?.let { out += Row(c.getLong(0), kind, it, c.getLong(2)) }
        }
        return out
    }

    private fun part(kind: String, c: Cursor): Any? {
        fun data(n: Int): String = c.getString(FIRST_DATA + n - 1).orEmpty()
        fun type() = c.getInt(FIRST_DATA + 1)
        fun labelled(name: (Int, String?) -> String) = data(1).trim().ifEmpty { null }?.let { PhoneNumber(it, name(type(), data(3))) }
        return when (kind) {
            // Whole, given, family, before, further, after.
            StructuredName.CONTENT_ITEM_TYPE -> data(1).trim().ifEmpty { null }?.let { PersonName(it, data(4), data(2), data(5), data(3), data(6)) }
            Phone.CONTENT_ITEM_TYPE -> labelled(ContactLabels::number)
            Email.CONTENT_ITEM_TYPE -> labelled(ContactLabels::email)
            Website.CONTENT_ITEM_TYPE -> labelled(ContactLabels::site)
            StructuredPostal.CONTENT_ITEM_TYPE -> {
                val label = ContactLabels.place(type(), data(3))
                PostalAddress(data(4), data(7), data(8), data(9), data(10), data(5), data(6), label).takeIf { it != PostalAddress(label = label) }
            }
            Event.CONTENT_ITEM_TYPE -> if (type() == Event.TYPE_BIRTHDAY) DAY.find(data(1))?.value else null
            Organization.CONTENT_ITEM_TYPE -> Work(data(1), data(5), data(4)).takeIf { it != Work("", "", "") }
            Nickname.CONTENT_ITEM_TYPE, Note.CONTENT_ITEM_TYPE -> data(1).trim().ifEmpty { null }
            else -> null
        }
    }

    private fun person(rows: List<Row>, starred: Boolean): Person {
        fun first(kind: String) = rows.firstOrNull { it.kind == kind }?.part
        fun list(kind: String) = rows.filter { it.kind == kind }.map { it.part as PhoneNumber }
        val work = first(Organization.CONTENT_ITEM_TYPE) as Work?
        return Person(
            first(StructuredName.CONTENT_ITEM_TYPE) as PersonName?, starred, list(Phone.CONTENT_ITEM_TYPE), list(Email.CONTENT_ITEM_TYPE),
            rows.mapNotNull { it.part as? PostalAddress }, list(Website.CONTENT_ITEM_TYPE), first(Event.CONTENT_ITEM_TYPE) as String? ?: "",
            work?.company.orEmpty(), work?.department.orEmpty(), work?.title.orEmpty(),
            first(Nickname.CONTENT_ITEM_TYPE) as String? ?: "", first(Note.CONTENT_ITEM_TYPE) as String? ?: "",
        )
    }

    private fun parts(person: Person): List<Pair<String, Any>> = buildList {
        person.name?.let { add(StructuredName.CONTENT_ITEM_TYPE to it) }
        person.numbers.mapTo(this) { Phone.CONTENT_ITEM_TYPE to it }
        person.emails.mapTo(this) { Email.CONTENT_ITEM_TYPE to it }
        person.addresses.mapTo(this) { StructuredPostal.CONTENT_ITEM_TYPE to it }
        person.sites.mapTo(this) { Website.CONTENT_ITEM_TYPE to it }
        if (person.birthday.isNotEmpty()) add(Event.CONTENT_ITEM_TYPE to person.birthday)
        Work(person.company, person.department, person.title).let { if (it != Work("", "", "")) add(Organization.CONTENT_ITEM_TYPE to it) }
        if (person.nickname.isNotEmpty()) add(Nickname.CONTENT_ITEM_TYPE to person.nickname)
        if (person.note.isNotEmpty()) add(Note.CONTENT_ITEM_TYPE to person.note)
    }

    private fun values(kind: String, part: Any): ContentValues = ContentValues().apply {
        put(Data.MIMETYPE, kind)
        fun put(n: Int, value: String) = put("data$n", value.ifEmpty { null })
        fun labelled(it: PhoneNumber, type: Int) {
            put(1, it.number)
            put("data2", type)
            if (type == ContactLabels.CUSTOM) put(3, it.label)
        }
        when (part) {
            is PersonName -> {
                put(1, part.whole); put(4, part.before); put(2, part.given); put(5, part.further); put(3, part.family); put(6, part.after)
            }
            is PhoneNumber -> labelled(
                part,
                when (kind) {
                    Phone.CONTENT_ITEM_TYPE -> ContactLabels.numberType(part.label)
                    Email.CONTENT_ITEM_TYPE -> ContactLabels.emailType(part.label)
                    else -> ContactLabels.siteType(part.label)
                },
            )
            is PostalAddress -> {
                val type = ContactLabels.placeType(part.label)
                put("data2", type)
                if (type == ContactLabels.CUSTOM) put(3, part.label)
                put(4, part.street); put(5, part.box); put(6, part.quarter); put(7, part.city); put(8, part.region); put(9, part.code); put(10, part.country)
            }
            is Work -> {
                put(1, part.company); put(5, part.department); put(4, part.title)
                put("data2", Organization.TYPE_WORK)
            }
            is String -> {
                put(1, part)
                if (kind == Event.CONTENT_ITEM_TYPE) put("data2", Event.TYPE_BIRTHDAY)
                if (kind == Nickname.CONTENT_ITEM_TYPE) put("data2", Nickname.TYPE_DEFAULT)
            }
        }
    }

    // -----------------------------------------------------------------------------------------
    // Reading and writing one entry
    // -----------------------------------------------------------------------------------------

    /** What an entry says of its picture: the picture's row as it was after [write], and which picture that was. */
    private class Mark(val row: String, val picture: String)

    // Of what read() gave out, for taken() to write down.
    private val given = HashMap<Long, Mark>()

    private fun mark(id: Long): Mark {
        var mark = Mark("", "")
        query(RawContacts.CONTENT_URI, arrayOf(RawContacts.SYNC2, RawContacts.SYNC3), "${RawContacts._ID}=$id") { c -> mark = Mark(c.getString(0).orEmpty(), c.getString(1).orEmpty()) }
        return mark
    }

    /** Names the picture's row and its version, or is empty for an entry without a picture. */
    private fun pictureRow(id: Long): String {
        var row = ""
        query(Data.CONTENT_URI, arrayOf(Data._ID, Data.DATA_VERSION, "data14", "data15"), "${Data.RAW_CONTACT_ID}=$id AND ${Data.MIMETYPE}='${Photo.CONTENT_ITEM_TYPE}'") { c ->
            if (!c.isNull(2) || !c.isNull(3)) row = "${c.getLong(0)}:${c.getLong(1)}"
        }
        return row
    }

    private fun picture(id: Long): ByteArray? {
        var file = 0L
        var small: ByteArray? = null
        query(Data.CONTENT_URI, arrayOf("data14", "data15"), "${Data.RAW_CONTACT_ID}=$id AND ${Data.MIMETYPE}='${Photo.CONTENT_ITEM_TYPE}'") { c ->
            file = c.getLong(0)
            small = c.getBlob(1)
        }
        if (file != 0L) {
            try {
                resolver.openInputStream(ContentUris.withAppendedId(ContactsContract.DisplayPhoto.CONTENT_URI, file))?.use { return it.readBytes() }
            } catch (e: IOException) {
                // The small one is in the row.
            }
        }
        return small
    }

    override suspend fun read(id: Long): PhoneBook.Reading? = withContext(Dispatchers.IO) {
        var starred: Boolean? = null
        query(RawContacts.CONTENT_URI, arrayOf(RawContacts.STARRED), "${RawContacts._ID}=$id") { c -> starred = c.getInt(0) != 0 }
        val person = person(rows("${Data.RAW_CONTACT_ID}=$id"), starred ?: return@withContext null)
        val row = pictureRow(id)
        val before = mark(id)
        if (row == before.row) {
            given[id] = before
            return@withContext PhoneBook.Reading(person, null)
        }
        val bytes = if (row.isEmpty()) null else picture(id)
        given[id] = Mark(row, nameOf(bytes))
        PhoneBook.Reading(person, PictureChange(bytes))
    }

    override suspend fun write(id: Long?, key: String, stamp: String, person: Person, picture: ByteArray?) = withContext(Dispatchers.IO) {
        val own = account ?: return@withContext
        val data = Data.CONTENT_URI.own(own)
        val raws = RawContacts.CONTENT_URI.own(own)
        val ops = ArrayList<ContentProviderOperation>()
        ops += (if (id == null) ContentProviderOperation.newInsert(raws).withValue(RawContacts.ACCOUNT_NAME, own.name).withValue(RawContacts.ACCOUNT_TYPE, own.type)
        else ContentProviderOperation.newUpdate(ContentUris.withAppendedId(raws, id)).withValue(RawContacts.DIRTY, 0))
            .withValue(RawContacts.SOURCE_ID, key).withValue(RawContacts.SYNC1, stamp).withValue(RawContacts.STARRED, if (person.starred) 1 else 0).build()
        fun insert(values: ContentValues) {
            val op = ContentProviderOperation.newInsert(data).withValues(values)
            ops += (if (id == null) op.withValueBackReference(Data.RAW_CONTACT_ID, 0) else op.withValue(Data.RAW_CONTACT_ID, id)).build()
        }
        // Rows that say what they should stay the same rows: the number to call by default is one of them.
        val wanted = parts(person).toMutableList()
        if (id != null) for (row in rows("${Data.RAW_CONTACT_ID}=$id")) {
            if (!wanted.remove(row.kind to row.part)) ops += ContentProviderOperation.newDelete(ContentUris.withAppendedId(data, row.id)).build()
        }
        for ((kind, part) in wanted) insert(values(kind, part))
        val name = nameOf(picture)
        val mark = if (id == null) Mark("", "") else mark(id)
        val paint = mark.picture != name || (id != null && mark.row != pictureRow(id))
        if (paint) {
            if (id != null) ops += ContentProviderOperation.newDelete(data).withSelection("${Data.RAW_CONTACT_ID}=$id AND ${Data.MIMETYPE}='${Photo.CONTENT_ITEM_TYPE}'", null).build()
            picture?.let(::fitting)?.let { insert(ContentValues().apply { put(Data.MIMETYPE, Photo.CONTENT_ITEM_TYPE); put("data15", it) }) }
        }
        val made = resolver.applyBatch(ContactsContract.AUTHORITY, ops)
        if (paint) {
            val raw = id ?: ContentUris.parseId(made[0].uri ?: return@withContext)
            resolver.update(ContentUris.withAppendedId(raws, raw), ContentValues().apply { put(RawContacts.SYNC2, pictureRow(raw)); put(RawContacts.SYNC3, name) }, null, null)
        }
    }

    override suspend fun taken(entry: PhoneBook.Entry, key: String, stamp: String): Unit = withContext(Dispatchers.IO) {
        val own = account ?: return@withContext
        val raw = ContentUris.withAppendedId(RawContacts.CONTENT_URI.own(own), entry.id)
        // Not where it was changed again while it was read.
        resolver.update(raw, ContentValues().apply { put(RawContacts.DIRTY, 0) }, "${RawContacts.VERSION}=${entry.version}", null)
        val mark = given.remove(entry.id)
        resolver.update(
            raw,
            ContentValues().apply {
                put(RawContacts.SOURCE_ID, key)
                put(RawContacts.SYNC1, stamp)
                if (mark != null) { put(RawContacts.SYNC2, mark.row); put(RawContacts.SYNC3, mark.picture) }
            },
            null, null,
        )
    }

    override suspend fun remove(id: Long): Unit = withContext(Dispatchers.IO) {
        val own = account ?: return@withContext
        resolver.delete(ContentUris.withAppendedId(RawContacts.CONTENT_URI.own(own), id), null, null)
    }

    private fun nameOf(picture: ByteArray?): String = if (picture == null) "" else "${picture.size}-${picture.contentHashCode()}"

    /** [picture] in a size that Android keeps and that fits into a call to its store; `null` when it is none. */
    private fun fitting(picture: ByteArray): ByteArray? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(picture, 0, picture.size, bounds)
        val longer = maxOf(bounds.outWidth, bounds.outHeight)
        if (longer <= 0) return null
        if (longer <= PICTURE && picture.size <= PICTURE_BYTES) return picture
        val options = BitmapFactory.Options().apply { inSampleSize = maxOf(1, Integer.highestOneBit(longer / PICTURE)) }
        val bitmap = BitmapFactory.decodeByteArray(picture, 0, picture.size, options) ?: return null
        val scale = minOf(1f, PICTURE.toFloat() / maxOf(bitmap.width, bitmap.height))
        val small = Bitmap.createScaledBitmap(bitmap, maxOf(1, (bitmap.width * scale).toInt()), maxOf(1, (bitmap.height * scale).toInt()), true)
        return ByteArrayOutputStream().also { small.compress(Bitmap.CompressFormat.JPEG, 85, it) }.toByteArray()
    }

    // -----------------------------------------------------------------------------------------
    // The phone's other contacts
    // -----------------------------------------------------------------------------------------

    // The entries a contact consisted of when it was read: joining two contacts gives them a new id.
    private val origins = HashMap<Long, List<Long>>()

    // Accounts whose contacts only come down from their app: a messenger's copies of the phone's.
    private val readOnly: Set<String> by lazy {
        ContentResolver.getSyncAdapterTypes().filter { it.authority == ContactsContract.AUTHORITY && !it.supportsUploading() }.mapTo(HashSet()) { it.accountType }
    }

    override suspend fun others(): List<Long> = withContext(Dispatchers.IO) {
        // Which account a row belongs to is asked of the entries: Android 17 keeps it from Data.
        val kept = HashMap<Long, String?>()
        val ours = HashSet<Long>()
        val theirs = LinkedHashSet<Long>()
        query(RawContacts.CONTENT_URI, arrayOf(RawContacts._ID, RawContacts.CONTACT_ID, RawContacts.ACCOUNT_TYPE), "${RawContacts.DELETED}=0") { c ->
            kept[c.getLong(0)] = c.getString(2)
            if (c.getString(2) == TYPE) ours += c.getLong(1)
        }
        val kinds = listOf(Phone.CONTENT_ITEM_TYPE, Email.CONTENT_ITEM_TYPE, StructuredPostal.CONTENT_ITEM_TYPE).joinToString(",") { "'$it'" }
        query(Data.CONTENT_URI, arrayOf(Data.CONTACT_ID, Data.RAW_CONTACT_ID), "${Data.MIMETYPE} IN ($kinds)") { c ->
            val raw = c.getLong(1)
            if (c.getLong(0) !in ours && raw in kept && kept[raw] !in readOnly) theirs += c.getLong(0)
        }
        theirs.toList()
    }

    override suspend fun readOther(id: Long): PhoneBook.Reading? = withContext(Dispatchers.IO) {
        val contact = ContentUris.withAppendedId(ContactsContract.Contacts.CONTENT_URI, id)
        var starred = false
        var named = 0L
        query(contact, arrayOf(ContactsContract.Contacts.STARRED, ContactsContract.Contacts.NAME_RAW_CONTACT_ID), null) { c ->
            starred = c.getInt(0) != 0
            named = c.getLong(1)
        }
        val raws = ArrayList<Long>()
        query(RawContacts.CONTENT_URI, arrayOf(RawContacts._ID, RawContacts.ACCOUNT_TYPE), "${RawContacts.CONTACT_ID}=$id AND ${RawContacts.DELETED}=0") { c -> if (c.getString(1) !in readOnly) raws += c.getLong(0) }
        // The entry that gives the contact its name first; what several accounts know counts once.
        val rows = rows("${Data.CONTACT_ID}=$id").filter { it.raw in raws }.sortedBy { it.raw != named }.distinctBy {
            val part = it.part
            it.kind to if (part is PhoneNumber) (if (it.kind == Phone.CONTENT_ITEM_TYPE) part.number.filter { c -> c.isDigit() || c == '+' } else part.number.lowercase()) else part
        }
        if (rows.isEmpty()) return@withContext null
        origins[id] = raws
        val picture = ContactsContract.Contacts.openContactPhotoInputStream(resolver, contact, true)?.use { it.readBytes() }
        PhoneBook.Reading(person(rows, starred), picture?.let(::PictureChange))
    }

    override suspend fun join(key: String, id: Long): Unit = withContext(Dispatchers.IO) {
        val own = account ?: return@withContext
        val with = origins.remove(id) ?: return@withContext
        var raw = 0L
        var contact = 0L
        query(RawContacts.CONTENT_URI.own(own), arrayOf(RawContacts._ID, RawContacts.CONTACT_ID), "${RawContacts.SOURCE_ID}='$key' AND ${RawContacts.DELETED}=0") { c ->
            raw = c.getLong(0)
            contact = c.getLong(1)
        }
        if (raw == 0L) return@withContext
        // Android puts most of them together by itself, by the name and a number.
        val apart = ArrayList<Long>()
        query(RawContacts.CONTENT_URI, arrayOf(RawContacts._ID), "${RawContacts._ID} IN (${with.joinToString(",")}) AND ${RawContacts.CONTACT_ID}<>$contact") { c -> apart += c.getLong(0) }
        if (apart.isEmpty()) return@withContext
        val ops = apart.mapTo(ArrayList()) {
            ContentProviderOperation.newUpdate(ContactsContract.AggregationExceptions.CONTENT_URI)
                .withValue(ContactsContract.AggregationExceptions.TYPE, ContactsContract.AggregationExceptions.TYPE_KEEP_TOGETHER)
                .withValue(ContactsContract.AggregationExceptions.RAW_CONTACT_ID1, raw)
                .withValue(ContactsContract.AggregationExceptions.RAW_CONTACT_ID2, it).build()
        }
        resolver.applyBatch(ContactsContract.AUTHORITY, ops)
    }

    private inline fun query(uri: Uri, projection: Array<String>, where: String?, row: (Cursor) -> Unit) {
        (resolver.query(uri, projection, where, null, "_id") ?: throw IOException("The phone's contacts cannot be read")).use { c -> while (c.moveToNext()) row(c) }
    }

    companion object {
        /** The type of the app's account; res/xml/contacts_authenticator.xml and contacts_sync_adapter.xml have it too. */
        const val TYPE = "dev.kpui.examples.contacts"

        private val NEEDED = listOf(Manifest.permission.READ_CONTACTS, Manifest.permission.WRITE_CONTACTS)
        private const val HOUR = 3600L
        private const val PICTURE = 720
        private const val PICTURE_BYTES = 400_000
        private const val FIRST_DATA = 3
        private val COLUMNS = arrayOf(Data._ID, Data.MIMETYPE, Data.RAW_CONTACT_ID) + (1..10).map { "data$it" }
        private val DAY = Regex("""^(\d{4}|-)-\d{2}-\d{2}""")
    }
}
