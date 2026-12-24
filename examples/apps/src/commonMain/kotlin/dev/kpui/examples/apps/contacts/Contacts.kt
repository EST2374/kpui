package dev.kpui.examples.apps.contacts

import dev.kpui.Image
import dev.kpui.Subscription

/** One of a contact's numbers, or e-mail addresses, with the label the phone gives it ("Mobile", "Work"). */
data class PhoneNumber(val number: String, val label: String = "")

/**
 * A person from the phone's contacts. [id] is the platform's own; [photo] is a thumbnail where
 * the contact has one, [hue] colours the initials where not.
 */
data class Contact(
    val id: Long,
    val name: String,
    val numbers: List<PhoneNumber>,
    val starred: Boolean = false,
    val photo: Image? = null,
    /** The e-mail addresses with their labels, where the source lists them with the contact. */
    val emails: List<PhoneNumber> = emptyList(),
    /** As [Birthdays] has it, empty where it is not known. */
    val birthday: String = "",
) {
    /** A colour for the initials that stays the same for the same name. */
    val hue: Float get() = ((name.hashCode() % 360 + 360) % 360).toFloat()
}

/**
 * One number as kpui's own editor holds it (APPS-ROADMAP.md, T7). [row] is the source's name for
 * the number it was read from, `null` for one the editor added. A [fixed] number belongs to
 * another app's account (a messenger's, for example) and cannot be changed here.
 */
data class DraftNumber(val number: String, val label: String = "", val row: Long? = null, val fixed: Boolean = false)

/** One e-mail address as kpui's own editor holds it; [row] and [fixed] as for [DraftNumber]. */
data class DraftEmail(val address: String, val label: String = "", val row: Long? = null, val fixed: Boolean = false)

/**
 * A contact as kpui's own editor reads and writes it: the name, the numbers and e-mail
 * addresses with their labels, whether it is a favourite, and the birthday. [id] is `null` for a
 * contact that is not saved yet. Everything else a contact holds (a photo, an address) is the
 * platform editor's ([ContactSource.edit]) and stays as it is when this is saved.
 */
data class ContactDraft(
    val id: Long? = null,
    val name: String = "",
    val numbers: List<DraftNumber> = emptyList(),
    val starred: Boolean = false,
    val emails: List<DraftEmail> = emptyList(),
    /** As [Birthdays] has it, empty for none. */
    val birthday: String = "",
    /** Whether the birthday belongs to another app's account and cannot be changed here. */
    val birthdayFixed: Boolean = false,
)

/** The platform names of what changing contacts asks for. */
object ContactPermissions {
    const val Write = "android.permission.WRITE_CONTACTS"
}

/**
 * Where the phone app and the messages find people (APPS-ROADMAP.md, U3). On Android it reads
 * `ContactsContract`; the desktop, the tests and the screenshots use [SampleContacts].
 * Reading may take a while with thousands of contacts: the functions suspend, and Android's
 * runs off the UI thread.
 */
interface ContactSource {
    /** Every contact, also one without a phone number, sorted by name. */
    suspend fun contacts(): List<Contact>

    /**
     * The contact that has [number], however it is written (`+49 151 …`, `0151 …`), or `null`.
     */
    suspend fun lookup(number: String): Contact?

    /** [number] as the phone's country writes it, for showing. */
    fun format(number: String): String = number

    /** Calls [onChange] when a contact was added, changed or removed, in this app or another. */
    fun observe(onChange: () -> Unit): Subscription = Subscription {}

    /**
     * Opens the platform's contact editor for the contact [id], or for a new contact holding
     * [number] when [id] is `null` (APPS-ROADMAP.md, T7: the system's editor at first). What is
     * saved there comes back through [observe].
     */
    fun edit(id: Long?, number: String = "") {}

    /**
     * Whether this source reads and writes [ContactDraft]s, so that the app can edit contacts
     * itself (T7). Where it does not, the app opens the platform's editor with [edit].
     */
    val writes: Boolean get() = false

    /** The labels a number can be given, the usual one first, in English ([ContactLabels]). */
    val numberLabels: List<String> get() = ContactLabels.numberLabels

    /** The labels an e-mail address can be given, the usual one first, in English ([ContactLabels]). */
    val emailLabels: List<String> get() = ContactLabels.emailLabels

    /** Where a new contact is kept ("This phone", an account's name), or `null` if unknown. */
    suspend fun newContactHome(): String? = null

    /** The contact [id] as the editor shows it, or `null` when it is gone. */
    suspend fun draft(id: Long): ContactDraft? = null

    /**
     * Writes [draft]: a new contact when its id is `null`, else the changes to that contact,
     * which are its name, the numbers and addresses that were changed, added or left out, the
     * favourite and the birthday.
     * Returns the contact's id, or `null` when nothing could be written. Needs
     * [ContactPermissions.Write] on Android; what was written comes back through [observe].
     */
    suspend fun save(draft: ContactDraft): Long? = null

    /**
     * Deletes the contact [id] with everything it holds, from every account that may be
     * written. Returns whether it is gone. Needs [ContactPermissions.Write] on Android.
     */
    suspend fun delete(id: Long): Boolean = false
}

/**
 * Phone numbers as the apps compare them. A number is written in many ways (`+49 151 2345678`,
 * `0049 1512345678`, `0151/2345678`); comparing their [normalized] forms in the phone's
 * country finds them equal. Android's `PhoneLookup` does the same with the system's rules; this
 * is the version for common code and the made-up sources, not a full numbering plan.
 */
object PhoneNumbers {
    /** The digits of [number], with a leading `+` kept. */
    fun digits(number: String): String {
        val out = StringBuilder()
        for (c in number) {
            if (c.isDigit()) out.append(c) else if (c == '+' && out.isEmpty()) out.append(c)
        }
        return out.toString()
    }

    /**
     * [number] in international form for a phone in the country with calling code [country]
     * (`"49"` for Germany): `0151 2345678` becomes `+491512345678`, `0049…` becomes `+49…`.
     * Short numbers (`112`, `*100#`) stay as they are.
     */
    fun normalized(number: String, country: String = "49"): String {
        val d = digits(number)
        return when {
            d.startsWith("+") -> d
            d.startsWith("00") -> "+" + d.substring(2)
            d.startsWith("0") && d.length > 3 -> "+" + country + d.substring(1)
            else -> d
        }
    }

    /**
     * Whether [a] and [b] are the same number without knowing the phone's country: equal, or
     * one written nationally (`0650 4201076`) and the other internationally with one to three
     * digits of country code (`+43 650 4201076`). For matching the call log to a contact, where
     * a wrong country code would hide every call.
     */
    fun sameAnywhere(a: String, b: String): Boolean {
        val da = digits(a)
        val db = digits(b)
        if (da.isEmpty() || db.isEmpty()) return false
        if (da == db || normalized(da) == normalized(db)) return true
        fun national(d: String) = if (d.startsWith("0") && !d.startsWith("00")) d.substring(1) else null
        fun international(d: String) = when {
            d.startsWith("+") -> d.substring(1)
            d.startsWith("00") -> d.substring(2)
            else -> null
        }
        fun match(n: String?, i: String?) = n != null && i != null && n.length >= 6 && i.endsWith(n) && i.length - n.length in 1..3
        return match(national(da), international(db)) || match(national(db), international(da))
    }

    /** Whether [a] and [b] are the same number in the phone's [country]. */
    fun same(a: String, b: String, country: String = "49"): Boolean {
        val na = normalized(a, country)
        return na.isNotEmpty() && na == normalized(b, country)
    }

    /**
     * Whether [number] contains the digits of [query], when [query] is at least two digits. A
     * query in national form matches the international one in any country and the other way
     * round: `"0151"` finds `+49 151 …`, on an Austrian phone `"0650"` finds `+43 650 …`, and
     * `"+49170"` finds `0170 …`, without knowing the country's code.
     */
    fun contains(number: String, query: String): Boolean {
        val written = digits(query)
        val international = written.startsWith("+") || written.startsWith("00")
        val typed = written.removePrefix("+").removePrefix(if (written.startsWith("00")) "00" else "")
        if (typed.length < 2) return false
        val stored = digits(number)
        val storedNational = stored.startsWith("0") && !stored.startsWith("00")
        val all = stored.removePrefix("+").removePrefix(if (stored.startsWith("00")) "00" else "")
        return when {
            typed in all -> true
            // "0151" typed, "+49 151 …" saved: "151" right after the country code, which is one
            // to three digits. Typed with its 0 the number is typed from its start, so 151
            // further on, in "+49 30 2151234", is no match.
            !international && typed.startsWith("0") -> typed.length > 2 && !storedNational &&
                (1..3).any { all.startsWith(typed.substring(1), it) }
            // "+49170" typed, "0170 …" saved: the same, the other way round.
            international && storedNational -> (1..3).any { typed.length - it >= 2 && all.startsWith(typed.substring(it), 1) }
            else -> false
        }
    }

    /**
     * Numbers that are emergency numbers in many countries, for platforms that cannot ask the
     * network. Android asks the SIM and the network instead (`TelephonyManager`).
     */
    val emergency: Set<String> = setOf("112", "911", "999", "000", "110", "118", "119", "08")

    /**
     * The country numbers are written for, as two upper-case letters: the first of [candidates]
     * that names one (on Android the network's, the SIM's, then the language's). Empty when none
     * does, a phone without a SIM in a language without a region: numbers then stay as typed.
     */
    fun country(vararg candidates: String?): String =
        candidates.firstOrNull { it != null && it.length == 2 && it.all(Char::isLetter) }?.uppercase() ?: ""
}

/**
 * Whether this contact matches what was typed in a search: words of its name that start with
 * [query] (`"an"` finds "Anna Berg" and "Jonas Anders"), the start of an e-mail address, or one
 * of its numbers ([PhoneNumbers.contains]).
 */
fun Contact.matches(query: String): Boolean {
    val q = query.trim()
    if (q.isEmpty()) return true
    val lower = q.lowercase()
    if (name.lowercase().split(' ', '-').any { it.startsWith(lower) }) return true
    if (emails.any { it.number.startsWith(q, ignoreCase = true) }) return true
    if (q.any { it.isLetter() }) return false
    return numbers.any { PhoneNumbers.contains(it.number, q) }
}

/** Made-up contacts for the desktop, the tests and the screenshots. */
class SampleContacts(
    private val people: List<Contact> = defaults,
    /** Whether the app edits these itself; `false` sends it to [edit], as a platform without [save] does. */
    override val writes: Boolean = true,
) : ContactSource {
    private var listeners = emptyList<() -> Unit>()
    private var current = people

    /** Whether [save] works; a test turns it off to see what a failed save shows. */
    var saves: Boolean = true

    /** What [save] was given, oldest first. */
    val saved = ArrayList<ContactDraft>()

    /** The contacts [delete] took away, oldest first. */
    val deleted = ArrayList<Long>()

    // The e-mail addresses that were saved, by contact.
    private val emails = HashMap<Long, List<DraftEmail>>()

    /** The e-mail addresses contact [id] has. */
    fun emails(id: Long): List<String> = emails[id].orEmpty().map { it.address }

    override suspend fun newContactHome(): String? = "This phone"

    // A number's place in the contact's list is its row.
    override suspend fun draft(id: Long): ContactDraft? = current.firstOrNull { it.id == id }?.let { contact ->
        ContactDraft(
            contact.id,
            contact.name,
            contact.numbers.mapIndexed { index, n -> DraftNumber(n.number, n.label, index.toLong()) },
            contact.starred,
            emails[contact.id].orEmpty().mapIndexed { index, e -> e.copy(row = index.toLong()) },
            contact.birthday,
        )
    }

    override suspend fun save(draft: ContactDraft): Long? {
        if (!saves) return null
        saved += draft
        val numbers = draft.numbers.filter { it.number.isNotBlank() }.map { PhoneNumber(it.number.trim(), it.label) }
        val id = draft.id ?: ((current.maxOfOrNull { it.id } ?: 0L) + 1L)
        val before = current.firstOrNull { it.id == id }
        if (draft.id != null && before == null) return null
        val contact = Contact(id, draft.name.trim().ifEmpty { numbers.firstOrNull()?.number ?: draft.emails.firstOrNull()?.address ?: "" }, numbers, draft.starred, before?.photo, birthday = draft.birthday)
        current = current.filter { it.id != id } + contact
        emails[id] = draft.emails.filter { it.address.isNotBlank() }.map { DraftEmail(it.address.trim(), it.label) }
        for (listener in listeners) listener()
        return id
    }

    override suspend fun delete(id: Long): Boolean {
        if (!saves || current.none { it.id == id }) return false
        deleted += id
        current = current.filter { it.id != id }
        emails -= id
        for (listener in listeners) listener()
        return true
    }

    /** What [edit] was asked to open, oldest first: a contact's id, or `null` for a new one. */
    val edits = ArrayList<Pair<Long?, String>>()

    override fun edit(id: Long?, number: String) {
        edits += id to number
    }

    override suspend fun contacts(): List<Contact> = current.sortedBy { it.name.lowercase() }
        .map { contact -> emails[contact.id]?.let { all -> contact.copy(emails = all.map { PhoneNumber(it.address, it.label) }) } ?: contact }

    override suspend fun lookup(number: String): Contact? =
        current.firstOrNull { contact -> contact.numbers.any { PhoneNumbers.same(it.number, number) } }

    override fun observe(onChange: () -> Unit): Subscription {
        listeners = listeners + onChange
        return Subscription { listeners = listeners - onChange }
    }

    /** Adds [contact], as another app saving one would, and tells the observers. */
    fun add(contact: Contact) {
        current = current + contact
        for (listener in listeners) listener()
    }

    companion object {
        val defaults = listOf(
            Contact(1, "Anna Berg", listOf(PhoneNumber("+49 151 23456789", "Mobile")), starred = true),
            Contact(2, "Jonas Anders", listOf(PhoneNumber("0170 9876543", "Mobile"), PhoneNumber("030 1234567", "Work"))),
            Contact(3, "Mia Schneider", listOf(PhoneNumber("+49 160 5550123", "Mobile")), starred = true),
            Contact(4, "Luca Romano", listOf(PhoneNumber("+39 347 1234567", "Mobile"))),
            Contact(5, "Sophie Wagner", listOf(PhoneNumber("0176 44455566", "Mobile"))),
            Contact(6, "Ben Hoffmann", listOf(PhoneNumber("089 7654321", "Home"))),
            Contact(7, "Clara Fischer", listOf(PhoneNumber("+49 157 77788899", "Mobile"))),
            Contact(8, "David Klein", listOf(PhoneNumber("0152 3332221", "Mobile"))),
            Contact(9, "Emma Weber", listOf(PhoneNumber("+49 171 2223334", "Mobile"))),
            Contact(10, "Felix Braun", listOf(PhoneNumber("040 5556667", "Work"))),
            Contact(11, "Hanna Wolf", listOf(PhoneNumber("0162 1112223", "Mobile"))),
            Contact(12, "Paul Neumann", listOf(PhoneNumber("+49 175 9998887", "Mobile"))),
        )
    }
}
