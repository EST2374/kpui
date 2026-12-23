package dev.kpui.examples.android

import android.accounts.Account
import android.accounts.AccountManager
import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.ContentProviderOperation
import android.content.ContentUris
import android.content.Context
import android.content.Intent
import android.database.ContentObserver
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.ContactsContract
import android.provider.ContactsContract.CommonDataKinds.Email
import android.provider.ContactsContract.CommonDataKinds.Event
import android.provider.ContactsContract.CommonDataKinds.Phone
import android.provider.ContactsContract.CommonDataKinds.StructuredName
import android.provider.ContactsContract.Data
import android.provider.ContactsContract.RawContacts
import android.telephony.PhoneNumberUtils
import android.telephony.TelephonyManager
import android.util.Log
import dev.kpui.Image
import dev.kpui.Subscription
import dev.kpui.examples.apps.contacts.Contact
import dev.kpui.examples.apps.contacts.ContactDraft
import dev.kpui.examples.apps.contacts.ContactLabels
import dev.kpui.examples.apps.contacts.ContactSource
import dev.kpui.examples.apps.contacts.DraftEmail
import dev.kpui.examples.apps.contacts.DraftNumber
import dev.kpui.examples.apps.contacts.PhoneNumber
import dev.kpui.examples.apps.contacts.PhoneNumbers
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * The phone's contacts from `ContactsContract` (needs `READ_CONTACTS`): every contact with its
 * numbers and e-mail addresses, their labels, the birthday, whether it is a favourite, and its
 * thumbnail.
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
        PhoneNumbers.country(telephony?.networkCountryIso, telephony?.simCountryIso, Locale.getDefault().country)
    }

    override suspend fun contacts(): List<Contact> = withContext(Dispatchers.IO) {
        // A few queries for all contacts, not some for each: what a person can be reached by first.
        class Reached {
            val numbers = ArrayList<PhoneNumber>()
            val emails = ArrayList<PhoneNumber>()
            val seen = HashSet<String>()
            var birthday = ""
        }
        val byId = HashMap<Long, Reached>()
        val phones = arrayOf(Phone.CONTACT_ID, Phone.NUMBER, Phone.NORMALIZED_NUMBER, Phone.TYPE, Phone.LABEL)
        resolver.query(Phone.CONTENT_URI, phones, null, null, Phone._ID)?.use { c ->
            while (c.moveToNext()) {
                val number = c.getString(1) ?: continue
                val reached = byId.getOrPut(c.getLong(0)) { Reached() }
                // The same number saved twice (from two accounts) shows once.
                if (!reached.seen.add(c.getString(2) ?: number.filter { it.isDigit() || it == '+' })) continue
                reached.numbers += PhoneNumber(number, ContactLabels.number(c.getInt(3), c.getString(4)))
            }
        }
        val addresses = arrayOf(Email.CONTACT_ID, Email.ADDRESS, Email.TYPE, Email.LABEL)
        resolver.query(Email.CONTENT_URI, addresses, null, null, Email._ID)?.use { c ->
            while (c.moveToNext()) {
                val address = c.getString(1)?.takeIf { it.isNotBlank() } ?: continue
                val reached = byId.getOrPut(c.getLong(0)) { Reached() }
                // As the numbers; an address never looks like one, so both share the set.
                if (!reached.seen.add(address.lowercase(Locale.ROOT))) continue
                reached.emails += PhoneNumber(address, ContactLabels.email(c.getInt(2), c.getString(3)))
            }
        }
        resolver.query(Data.CONTENT_URI, arrayOf(Data.CONTACT_ID, Event.START_DATE), BIRTHDAYS, null, Data._ID)?.use { c ->
            while (c.moveToNext()) {
                val day = birthday(c.getString(1)) ?: continue
                val reached = byId.getOrPut(c.getLong(0)) { Reached() }
                if (reached.birthday.isEmpty()) reached.birthday = day
            }
        }
        val people = arrayOf(
            ContactsContract.Contacts._ID, ContactsContract.Contacts.DISPLAY_NAME_PRIMARY,
            ContactsContract.Contacts.STARRED, ContactsContract.Contacts.PHOTO_THUMBNAIL_URI,
        )
        val out = ArrayList<Contact>()
        resolver.query(ContactsContract.Contacts.CONTENT_URI, people, null, null, "${ContactsContract.Contacts.DISPLAY_NAME_PRIMARY} COLLATE LOCALIZED ASC")?.use { c ->
            while (c.moveToNext()) {
                // One without a name, a number, an address or a company has nothing to show.
                val name = c.getString(1) ?: continue
                val id = c.getLong(0)
                val reached = byId[id]
                out += Contact(id, name, reached?.numbers.orEmpty(), c.getInt(2) != 0, c.getString(3)?.let(::photo), reached?.emails.orEmpty(), reached?.birthday.orEmpty())
            }
        }
        out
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

    // -----------------------------------------------------------------------------------------
    // kpui's own editor (T7): reads and writes through ContactsContract's data rows
    // -----------------------------------------------------------------------------------------

    override val writes: Boolean get() = true

    // The four types every contacts app offers, named in English as the rest of the app is
    // (ContactLabels), not by Phone.getTypeLabel in the phone's language.
    private val labelTypes = ContactLabels.numberTypes

    override val numberLabels: List<String> get() = ContactLabels.numberLabels

    private val emailTypes = ContactLabels.emailTypes

    override val emailLabels: List<String> get() = ContactLabels.emailLabels

    /** An e-mail address's data row: one per row, as the system's editor shows them. */
    private class EmailRow(val row: Long, val address: String, val label: String, val fixed: Boolean)

    /**
     * The raw contacts of contact [id] that another app owns and that may not be written: those
     * of an account whose sync adapter for contacts does not upload (a messenger's). Worked out
     * from the account and not read from `Data.IS_READ_ONLY` or
     * `RawContacts.RAW_CONTACT_IS_READ_ONLY`: Samsung's provider refuses both columns ("Invalid
     * column"), and the editor crashed on them. An account without such an adapter (the phone's
     * own, Samsung's `vnd.sec.contact.phone`) is written as the system's editor writes it.
     */
    private fun readOnlyRaws(id: Long): Set<Long> {
        val raws = HashSet<Long>()
        resolver.query(RawContacts.CONTENT_URI, arrayOf(RawContacts._ID, RawContacts.ACCOUNT_TYPE), "${RawContacts.CONTACT_ID}=?", arrayOf(id.toString()), null)?.use { c ->
            while (c.moveToNext()) if (c.getString(1) in readOnlyAccounts) raws += c.getLong(0)
        }
        return raws
    }

    // Account types whose contacts only come down from their app, never go up.
    private val readOnlyAccounts: Set<String> by lazy {
        android.content.ContentResolver.getSyncAdapterTypes()
            .filter { it.authority == ContactsContract.AUTHORITY && !it.supportsUploading() }
            .mapTo(HashSet()) { it.accountType }
    }

    /** The raw contacts of contact [id] that are not deleted, and whether each may be written. */
    private fun rawContacts(id: Long): List<Pair<Long, Boolean>> {
        val readOnly = readOnlyRaws(id)
        val raws = ArrayList<Pair<Long, Boolean>>()
        resolver.query(RawContacts.CONTENT_URI, arrayOf(RawContacts._ID), "${RawContacts.CONTACT_ID}=? AND ${RawContacts.DELETED}=0", arrayOf(id.toString()), RawContacts._ID)?.use { c ->
            while (c.moveToNext()) raws += c.getLong(0) to (c.getLong(0) !in readOnly)
        }
        return raws
    }

    private fun emailRows(id: Long): List<EmailRow> {
        val readOnly = readOnlyRaws(id)
        val projection = arrayOf(Data._ID, Email.ADDRESS, Email.TYPE, Email.LABEL, Data.RAW_CONTACT_ID)
        val rows = ArrayList<EmailRow>()
        resolver.query(Data.CONTENT_URI, projection, "${Data.CONTACT_ID}=? AND ${Data.MIMETYPE}=?", arrayOf(id.toString(), Email.CONTENT_ITEM_TYPE), Data._ID)?.use { c ->
            while (c.moveToNext()) {
                val address = c.getString(1) ?: continue
                val label = ContactLabels.email(c.getInt(2), c.getString(3))
                rows += EmailRow(c.getLong(0), address, label, c.getLong(4) in readOnly)
            }
        }
        return rows
    }

    /** A birthday of a contact, as one of its rows has it. */
    private class BirthdayRow(val row: Long, val day: String, val fixed: Boolean)

    private fun birthdayRows(id: Long): List<BirthdayRow> {
        val readOnly = readOnlyRaws(id)
        val rows = ArrayList<BirthdayRow>()
        resolver.query(Data.CONTENT_URI, arrayOf(Data._ID, Event.START_DATE, Data.RAW_CONTACT_ID), "$BIRTHDAYS AND ${Data.CONTACT_ID}=?", arrayOf(id.toString()), Data._ID)?.use { c ->
            while (c.moveToNext()) rows += BirthdayRow(c.getLong(0), birthday(c.getString(1)) ?: continue, c.getLong(2) in readOnly)
        }
        return rows
    }

    // Some apps write a time behind the day. What is no day at all is left to the app it is from.
    private fun birthday(text: String?): String? = text?.let(DAY::find)?.value

    private fun ContentProviderOperation.Builder.birthday(day: String): ContentProviderOperation.Builder =
        withValue(Data.MIMETYPE, Event.CONTENT_ITEM_TYPE).withValue(Event.TYPE, Event.TYPE_BIRTHDAY).withValue(Event.START_DATE, day)

    // As labelled(), for e-mail rows.
    private fun ContentProviderOperation.Builder.emailLabelled(label: String): ContentProviderOperation.Builder {
        val index = emailLabels.indexOf(label)
        return if (index >= 0) withValue(Email.TYPE, emailTypes[index]).withValue(Email.LABEL, null)
        else withValue(Email.TYPE, Email.TYPE_CUSTOM).withValue(Email.LABEL, label)
    }

    /**
     * The account new contacts go to: the user's kpui server where its contacts are on this phone
     * ([OwnContacts]), else as the user chose it in the system's contacts settings, or `null` for
     * the phone itself. Android 16 names it with its kind; Android 13 to 15 name
     * the account only; before that there is no such setting to read.
     */
    private fun newContactAccount(): Account? = try {
        val server = AccountManager.get(context).getAccountsByType(AndroidPhoneBook.TYPE).firstOrNull()
        when {
            server != null -> server
            Build.VERSION.SDK_INT >= 36 -> RawContacts.DefaultAccount.getDefaultAccountForNewContacts(resolver).account
            Build.VERSION.SDK_INT >= 33 -> @Suppress("DEPRECATION") ContactsContract.Settings.getDefaultAccount(resolver)
            else -> null
        }
    } catch (e: RuntimeException) {
        // Asking needs READ_CONTACTS, and a vendor's provider may not answer at all.
        null
    }

    override suspend fun newContactHome(): String? = withContext(Dispatchers.IO) {
        newContactAccount().let { ContactLabels.accountName(it?.type, it?.name) }
    }

    /** A number as the contact holds it, once or in several accounts' rows. */
    private class PhoneRows(val number: String, val type: Int, val custom: String?, val label: String) {
        /** The data rows that may be written, and whether one may not. */
        val writable = ArrayList<Long>()
        var fixed = 0

        /** The first row names the number to the editor. */
        var first = 0L
    }

    // The contact's numbers in the order and with the merging of the list (contacts()).
    private fun phoneRows(id: Long): List<PhoneRows> {
        val readOnly = readOnlyRaws(id)
        val projection = arrayOf(Data._ID, Phone.NUMBER, Phone.NORMALIZED_NUMBER, Phone.TYPE, Phone.LABEL, Data.RAW_CONTACT_ID)
        val byNumber = LinkedHashMap<String, PhoneRows>()
        resolver.query(Data.CONTENT_URI, projection, "${Data.CONTACT_ID}=? AND ${Data.MIMETYPE}=?", arrayOf(id.toString(), Phone.CONTENT_ITEM_TYPE), Data._ID)?.use { c ->
            while (c.moveToNext()) {
                val number = c.getString(1) ?: continue
                val key = c.getString(2) ?: number.filter { it.isDigit() || it == '+' }
                val rows = byNumber.getOrPut(key) {
                    val type = c.getInt(3)
                    val custom = c.getString(4)
                    PhoneRows(number, type, custom, ContactLabels.number(type, custom)).also { it.first = c.getLong(0) }
                }
                if (c.getLong(5) in readOnly) rows.fixed++ else rows.writable += c.getLong(0)
            }
        }
        return byNumber.values.toList()
    }

    override suspend fun draft(id: Long): ContactDraft? = withContext(Dispatchers.IO) {
        val projection = arrayOf(ContactsContract.Contacts.DISPLAY_NAME_PRIMARY, ContactsContract.Contacts.DISPLAY_NAME_SOURCE, ContactsContract.Contacts.STARRED)
        val contact = ContentUris.withAppendedId(ContactsContract.Contacts.CONTENT_URI, id)
        resolver.query(contact, projection, null, null, null)?.use { c ->
            if (!c.moveToFirst()) return@use null
            // A contact without a name shows its number or its company there: no name to edit.
            val named = c.getInt(1) >= ContactsContract.DisplayNameSources.STRUCTURED_NAME
            val numbers = phoneRows(id).map { DraftNumber(it.number, it.label, it.first, fixed = it.writable.isEmpty()) }
            val emails = emailRows(id).map { DraftEmail(it.address, it.label, it.row, it.fixed) }
            val birthday = birthdayRows(id).let { rows -> rows.firstOrNull { !it.fixed } ?: rows.firstOrNull() }
            ContactDraft(id, if (named) c.getString(0) ?: "" else "", numbers, c.getInt(2) != 0, emails, birthday?.day.orEmpty(), birthday?.fixed == true)
        }
    }

    override suspend fun save(draft: ContactDraft): Long? = withContext(Dispatchers.IO) {
        try {
            if (draft.id == null) insert(draft) else update(draft, draft.id!!)
        } catch (e: Exception) {
            // No permission, a provider that refuses, a contact that went away: nothing is
            // written (the operations go in one batch). The name of the failure only, never
            // what was typed.
            Log.w("kpui", "A contact was not saved: ${e.javaClass.simpleName}")
            null
        }
    }

    // The label's type, and the label itself where it is none of the four.
    private fun ContentProviderOperation.Builder.labelled(label: String): ContentProviderOperation.Builder {
        val index = numberLabels.indexOf(label)
        return if (index >= 0) withValue(Phone.TYPE, labelTypes[index]).withValue(Phone.LABEL, null)
        else withValue(Phone.TYPE, Phone.TYPE_CUSTOM).withValue(Phone.LABEL, label)
    }

    private fun insert(draft: ContactDraft): Long? {
        val account = newContactAccount()
        val ops = ArrayList<ContentProviderOperation>()
        ops += ContentProviderOperation.newInsert(RawContacts.CONTENT_URI)
            .withValue(RawContacts.ACCOUNT_TYPE, account?.type)
            .withValue(RawContacts.ACCOUNT_NAME, account?.name)
            .withValue(RawContacts.STARRED, if (draft.starred) 1 else 0)
            .build()
        if (draft.name.isNotBlank()) {
            // The provider splits the name into its parts when only the whole is given.
            ops += ContentProviderOperation.newInsert(Data.CONTENT_URI)
                .withValueBackReference(Data.RAW_CONTACT_ID, 0)
                .withValue(Data.MIMETYPE, StructuredName.CONTENT_ITEM_TYPE)
                .withValue(StructuredName.DISPLAY_NAME, draft.name)
                .build()
        }
        for (number in draft.numbers) {
            ops += ContentProviderOperation.newInsert(Data.CONTENT_URI)
                .withValueBackReference(Data.RAW_CONTACT_ID, 0)
                .withValue(Data.MIMETYPE, Phone.CONTENT_ITEM_TYPE)
                .withValue(Phone.NUMBER, number.number)
                .labelled(number.label)
                .build()
        }
        for (email in draft.emails) {
            ops += ContentProviderOperation.newInsert(Data.CONTENT_URI)
                .withValueBackReference(Data.RAW_CONTACT_ID, 0)
                .withValue(Data.MIMETYPE, Email.CONTENT_ITEM_TYPE)
                .withValue(Email.ADDRESS, email.address)
                .emailLabelled(email.label)
                .build()
        }
        if (draft.birthday.isNotEmpty()) {
            ops += ContentProviderOperation.newInsert(Data.CONTENT_URI)
                .withValueBackReference(Data.RAW_CONTACT_ID, 0)
                .birthday(draft.birthday)
                .build()
        }
        val raw = resolver.applyBatch(ContactsContract.AUTHORITY, ops)[0].uri ?: return null
        return resolver.query(raw, arrayOf(RawContacts.CONTACT_ID), null, null, null)?.use { c ->
            if (c.moveToFirst() && !c.isNull(0)) c.getLong(0) else null
        }
    }

    /** The raw contact that gives contact [id] its name. */
    private fun namedRaw(id: Long): Long {
        var named = 0L
        resolver.query(ContentUris.withAppendedId(ContactsContract.Contacts.CONTENT_URI, id), arrayOf(ContactsContract.Contacts.NAME_RAW_CONTACT_ID), null, null, null)?.use { c ->
            if (c.moveToFirst()) named = c.getLong(0)
        }
        return named
    }

    /**
     * The raw contact of [id] that new rows go to: the one on the user's kpui server, so that the
     * other devices get them, else the one its name comes from ([named]) where that may be
     * written, else the first that may. `null` when every part belongs to another app.
     */
    private fun writableRaw(id: Long, named: Long): Long? {
        resolver.query(RawContacts.CONTENT_URI, arrayOf(RawContacts._ID), "${RawContacts.CONTACT_ID}=? AND ${RawContacts.DELETED}=0 AND ${RawContacts.ACCOUNT_TYPE}=?", arrayOf(id.toString(), AndroidPhoneBook.TYPE), null)?.use { c ->
            if (c.moveToFirst()) return c.getLong(0)
        }
        var first: Long? = null
        for ((raw, writable) in rawContacts(id)) {
            if (!writable) continue
            if (raw == named) return named
            if (first == null) first = raw
        }
        return first
    }

    private fun update(draft: ContactDraft, id: Long): Long? {
        val before = phoneRows(id)
        val contact = ContentUris.withAppendedId(ContactsContract.Contacts.CONTENT_URI, id)
        var name = ""
        var starred = false
        resolver.query(contact, arrayOf(ContactsContract.Contacts.DISPLAY_NAME_PRIMARY, ContactsContract.Contacts.DISPLAY_NAME_SOURCE, ContactsContract.Contacts.STARRED), null, null, null)?.use { c ->
            if (!c.moveToFirst()) return null
            if (c.getInt(1) >= ContactsContract.DisplayNameSources.STRUCTURED_NAME) name = c.getString(0) ?: ""
            starred = c.getInt(2) != 0
        } ?: return null
        val named = namedRaw(id)
        val target = writableRaw(id, named)
        val ops = ArrayList<ContentProviderOperation>()

        if (draft.name != name) {
            // The row that the contact is called by and the one on the server, where they may be
            // written; else the first that may, as the system's editor shows one.
            val names = LinkedHashMap<Long, Long>()
            val readOnly = readOnlyRaws(id)
            val where = "${Data.CONTACT_ID}=? AND ${Data.MIMETYPE}=?"
            resolver.query(Data.CONTENT_URI, arrayOf(Data._ID, Data.RAW_CONTACT_ID), where, arrayOf(id.toString(), StructuredName.CONTENT_ITEM_TYPE), Data._ID)?.use { c ->
                while (c.moveToNext()) if (c.getLong(1) !in readOnly) names[c.getLong(1)] = c.getLong(0)
            }
            val rows = names.filterKeys { it == named || it == target }.values.ifEmpty { names.values.take(1) }
            for (row in rows) {
                val uri = ContentUris.withAppendedId(Data.CONTENT_URI, row)
                if (draft.name.isEmpty()) {
                    ops += ContentProviderOperation.newDelete(uri).build()
                    continue
                }
                val change = ContentProviderOperation.newUpdate(uri).withValue(StructuredName.DISPLAY_NAME, draft.name)
                // The provider splits the new name, and leaves the parts it finds none for as they
                // were: a "Dr." of the old name would stay.
                for (part in NAME_PARTS) change.withValue(part, null)
                ops += change.build()
            }
            if (rows.isEmpty()) {
                if (draft.name.isEmpty()) return null
                ops += ContentProviderOperation.newInsert(Data.CONTENT_URI)
                    .withValue(Data.RAW_CONTACT_ID, target ?: return null)
                    .withValue(Data.MIMETYPE, StructuredName.CONTENT_ITEM_TYPE)
                    .withValue(StructuredName.DISPLAY_NAME, draft.name).build()
            }
        }

        // Each number the contact had: left out, changed, or as it was.
        for (rows in before) {
            val now = draft.numbers.firstOrNull { it.row == rows.first }
            for (row in rows.writable) {
                val uri = ContentUris.withAppendedId(Data.CONTENT_URI, row)
                when {
                    now == null -> ops += ContentProviderOperation.newDelete(uri).build()
                    now.number != rows.number || now.label != rows.label -> {
                        val change = ContentProviderOperation.newUpdate(uri)
                        if (now.number != rows.number) change.withValue(Phone.NUMBER, now.number)
                        if (now.label != rows.label) change.labelled(now.label)
                        ops += change.build()
                    }
                }
            }
        }
        for (number in draft.numbers) {
            if (number.row != null) continue
            ops += ContentProviderOperation.newInsert(Data.CONTENT_URI)
                .withValue(Data.RAW_CONTACT_ID, target ?: return null)
                .withValue(Data.MIMETYPE, Phone.CONTENT_ITEM_TYPE)
                .withValue(Phone.NUMBER, number.number)
                .labelled(number.label)
                .build()
        }
        // The addresses: each row by itself, since the system's editor does not merge them.
        for (row in emailRows(id)) {
            if (row.fixed) continue
            val uri = ContentUris.withAppendedId(Data.CONTENT_URI, row.row)
            val now = draft.emails.firstOrNull { it.row == row.row }
            when {
                now == null -> ops += ContentProviderOperation.newDelete(uri).build()
                now.address != row.address || now.label != row.label -> {
                    val change = ContentProviderOperation.newUpdate(uri)
                    if (now.address != row.address) change.withValue(Email.ADDRESS, now.address)
                    if (now.label != row.label) change.emailLabelled(now.label)
                    ops += change.build()
                }
            }
        }
        for (email in draft.emails) {
            if (email.row != null) continue
            ops += ContentProviderOperation.newInsert(Data.CONTENT_URI)
                .withValue(Data.RAW_CONTACT_ID, target ?: return null)
                .withValue(Data.MIMETYPE, Email.CONTENT_ITEM_TYPE)
                .withValue(Email.ADDRESS, email.address)
                .emailLabelled(email.label)
                .build()
        }
        // The birthday: every row of it that says what the editor showed, in each account.
        val birthdays = birthdayRows(id).filter { !it.fixed }
        val shown = birthdays.firstOrNull()?.day.orEmpty()
        if (!draft.birthdayFixed && draft.birthday != shown) {
            for (row in birthdays) {
                if (row.day != shown) continue
                val uri = ContentUris.withAppendedId(Data.CONTENT_URI, row.row)
                ops += if (draft.birthday.isEmpty()) ContentProviderOperation.newDelete(uri).build()
                else ContentProviderOperation.newUpdate(uri).withValue(Event.START_DATE, draft.birthday).build()
            }
            if (birthdays.isEmpty()) {
                ops += ContentProviderOperation.newInsert(Data.CONTENT_URI)
                    .withValue(Data.RAW_CONTACT_ID, target ?: return null)
                    .birthday(draft.birthday)
                    .build()
            }
        }
        if (draft.starred != starred) {
            ops += ContentProviderOperation.newUpdate(contact).withValue(ContactsContract.Contacts.STARRED, if (draft.starred) 1 else 0).build()
        }
        if (ops.isNotEmpty()) resolver.applyBatch(ContactsContract.AUTHORITY, ops)
        return id
    }

    override suspend fun delete(id: Long): Boolean = withContext(Dispatchers.IO) {
        try {
            // Every raw contact that may be written; another app's (a messenger's) stays, and
            // the contact with it, which the editor then says.
            val raws = rawContacts(id).filter { it.second }.map { it.first }
            if (raws.isEmpty()) return@withContext false
            val ops = ArrayList<ContentProviderOperation>()
            for (raw in raws) ops += ContentProviderOperation.newDelete(ContentUris.withAppendedId(RawContacts.CONTENT_URI, raw)).build()
            resolver.applyBatch(ContactsContract.AUTHORITY, ops)
            // Gone only when nothing of it is left.
            resolver.query(RawContacts.CONTENT_URI, arrayOf(RawContacts._ID), "${RawContacts.CONTACT_ID}=? AND ${RawContacts.DELETED}=0", arrayOf(id.toString()), null)?.use { it.count == 0 } ?: true
        } catch (e: Exception) {
            Log.w("kpui", "A contact was not deleted: ${e.javaClass.simpleName}")
            false
        }
    }

    override fun observe(onChange: () -> Unit): Subscription {
        val observer = object : ContentObserver(Handler(Looper.getMainLooper())) {
            override fun onChange(selfChange: Boolean) = onChange()
        }
        resolver.registerContentObserver(ContactsContract.Contacts.CONTENT_URI, true, observer)
        return Subscription { resolver.unregisterContentObserver(observer) }
    }

    private fun photo(uri: String): Image? = photos[uri] ?: try {
        resolver.openInputStream(Uri.parse(uri))?.use { BitmapFactory.decodeStream(it) }
            ?.let { Image(it.width, it.height, it) }
            ?.also { photos[uri] = it }
    } catch (e: Exception) {
        // A photo that went away between the query and here: the contact shows its initials.
        null
    }

    private companion object {
        val NAME_PARTS = listOf(StructuredName.PREFIX, StructuredName.GIVEN_NAME, StructuredName.MIDDLE_NAME, StructuredName.FAMILY_NAME, StructuredName.SUFFIX)
        const val BIRTHDAYS = "${Data.MIMETYPE}='${Event.CONTENT_ITEM_TYPE}' AND ${Event.TYPE}=${Event.TYPE_BIRTHDAY}"

        // As Birthdays has it.
        val DAY = Regex("""^(\d{4}|-)-\d{2}-\d{2}""")
    }
}
