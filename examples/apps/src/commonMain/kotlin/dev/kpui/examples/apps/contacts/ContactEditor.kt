package dev.kpui.examples.apps.contacts

import dev.kpui.Entity
import dev.kpui.PermissionRequest
import dev.kpui.PermissionState
import dev.kpui.examples.apps.PlatformAsker

/** One number's row in the editor. [key] names the row for as long as the editor is open. */
data class EditedNumber(
    val key: Int,
    val number: String,
    val label: String,
    /** The source's name for the number this row was read from; `null` for a row added here. */
    val row: Long? = null,
    /** Kept by another app's account: shown, not changed. */
    val fixed: Boolean = false,
)

/** One e-mail address's row in the editor; as [EditedNumber]. */
data class EditedEmail(
    val key: Int,
    val address: String,
    val label: String,
    val row: Long? = null,
    val fixed: Boolean = false,
)

/** Why the editor could not save or delete. */
enum class EditorProblem {
    /** The user said no to changing contacts; saving asks again. */
    NotAllowed,

    /** Refused for good: only the app's page in the system's settings changes it. */
    NotAllowedForGood,

    /** The source wrote nothing (the contact is gone, or it belongs to another app). */
    Failed,

    /** The source did not delete the contact (it belongs to another app, or is gone already). */
    NotDeleted,
}

/**
 * kpui's own contact editor (APPS-ROADMAP.md, T7): the name, the numbers and e-mail addresses
 * with their labels, the favourite and the birthday of a new contact, or of the contact [id],
 * which it can also delete. It asks for the right to change contacts only when the user saves or deletes,
 * never before. [onDone] hears the saved contact's id, or `null` when the editor was left
 * without saving; [onDeleted] hears that the contact is gone.
 */
class ContactEditorModel(
    private val source: ContactSource,
    private val asker: PlatformAsker,
    /** The contact being edited, or `null` for a new one. */
    val id: Long? = null,
    /** A number a new contact starts with: the caller's, from the call log. */
    number: String = "",
    private val onDeleted: () -> Unit = {},
    private val onDone: (Long?) -> Unit,
) : Entity() {
    /** The labels a number can have, the usual one first. */
    val labels: List<String> = source.numberLabels

    /** The labels an e-mail address can have, the usual one first. */
    val emailLabels: List<String> = source.emailLabels

    private var nextKey = 0

    /** What was read, to tell what changed; a new contact starts from nothing. */
    private var original = ContactDraft()

    /** Whether the contact was read; a new contact has nothing to read. */
    var loaded: Boolean by state(id == null)
        private set

    /** The contact went away while the editor was opening. */
    var gone: Boolean by state(false)
        private set

    var name: String by state("")

    var starred: Boolean by state(false)

    var numbers: List<EditedNumber> by state(listOf(EditedNumber(nextKey++, number, labels.first())))
        private set

    /** The e-mail addresses; a contact may have none, so there is no empty row to start with. */
    var emails: List<EditedEmail> by state(emptyList())
        private set

    /** What is typed for the birthday: day, month and year, each as numbers; `null` while there is none. */
    var typedBirthday: Triple<String, String, String>? by state(null)
        private set

    /** Whether another app's account keeps the birthday, so that it is only shown. */
    val birthdayFixed: Boolean get() = original.birthdayFixed

    /** The birthday that is typed, empty for none, `null` while it is no day. */
    val birthday: String? get() {
        val typed = typedBirthday ?: return ""
        if (typed.toList().all { it.isBlank() }) return ""
        // One that another program wrote and this one would not take stays as it is.
        if (typed == Birthdays.parts(original.birthday)) return original.birthday
        return Birthdays.of(typed.first, typed.second, typed.third)
    }

    /** Whether the birthday is still being typed, so that it is no mistake yet. */
    val birthdayUnfinished: Boolean get() = typedBirthday?.let { (day, month, year) -> day.isBlank() || month.isBlank() || year.length in 1..3 } == true

    /** Where a new contact is kept, once the source said so. */
    var home: String? by state(null)
        private set

    /** A save is on its way. */
    var saving: Boolean by state(false)
        private set

    var problem: EditorProblem? by state(null)
        private set

    /** The row a new number was added in, for the view to put the caret there. */
    var added: Int? by state(null)
        private set

    init {
        launch {
            if (id == null) {
                home = source.newContactHome()
            } else {
                val draft = source.draft(id)
                if (draft == null) {
                    gone = true
                } else {
                    original = draft
                    name = draft.name
                    starred = draft.starred
                    numbers = draft.numbers.map { EditedNumber(nextKey++, it.number, it.label, it.row, it.fixed) }
                        .ifEmpty { listOf(EditedNumber(nextKey++, "", labels.first())) }
                    typedBirthday = Birthdays.parts(draft.birthday)
                    emails = draft.emails.map { EditedEmail(nextKey++, it.address, it.label, it.row, it.fixed) }
                }
                loaded = true
            }
        }
    }

    /** What would be saved: rows without a number or an address are left out. */
    val draft: ContactDraft get() = ContactDraft(
        id,
        name.trim(),
        numbers.filter { it.number.isNotBlank() }.map { DraftNumber(it.number.trim(), it.label, it.row, it.fixed) },
        starred,
        emails.filter { it.address.isNotBlank() }.map { DraftEmail(it.address.trim(), it.label, it.row, it.fixed) },
        // What the fields cannot show, or do not show a day of yet, is as it was read.
        if (typedBirthday == null && Birthdays.parts(original.birthday) == null) original.birthday else birthday ?: original.birthday,
        original.birthdayFixed,
    )

    /** Whether anything differs from what was read, or was typed into a new contact. */
    val changed: Boolean get() = loaded && !gone && (draft != original.copy(id = id) || birthday == null)

    /**
     * Whether saving makes sense: something changed, and the contact has anything to know it
     * by: a name, a number or an e-mail address. A birthday has to be a day.
     */
    val canSave: Boolean get() = changed && !saving && birthday != null &&
        (name.isNotBlank() || numbers.any { it.number.isNotBlank() } || emails.any { it.address.isNotBlank() })

    /** Types [text] into the number of row [key]. */
    fun setNumber(key: Int, text: String) {
        numbers = numbers.map { if (it.key == key && !it.fixed) it.copy(number = text) else it }
    }

    /** Gives row [key]'s number the label [label]. */
    fun setLabel(key: Int, label: String) {
        numbers = numbers.map { if (it.key == key && !it.fixed) it.copy(label = label) else it }
    }

    /** Adds an empty row, labelled with the first label no row has yet. */
    fun addNumber() {
        val used = numbers.map { it.label }
        val row = EditedNumber(nextKey++, "", labels.firstOrNull { it !in used } ?: labels.last())
        numbers = numbers + row
        added = row.key
    }

    /** Takes row [key] away; the last row is emptied instead, so that there is one to type in. */
    fun removeNumber(key: Int) {
        val row = numbers.firstOrNull { it.key == key } ?: return
        if (row.fixed) return
        numbers = if (numbers.size == 1) listOf(EditedNumber(nextKey++, "", row.label)) else numbers - row
    }

    /** Types [text] into the address of e-mail row [key]. */
    fun setEmail(key: Int, text: String) {
        emails = emails.map { if (it.key == key && !it.fixed) it.copy(address = text) else it }
    }

    /** Gives e-mail row [key] the label [label]. */
    fun setEmailLabel(key: Int, label: String) {
        emails = emails.map { if (it.key == key && !it.fixed) it.copy(label = label) else it }
    }

    /** Adds an empty e-mail row, labelled with the first label no row has yet. */
    fun addEmail() {
        val used = emails.map { it.label }
        val row = EditedEmail(nextKey++, "", emailLabels.firstOrNull { it !in used } ?: emailLabels.last())
        emails = emails + row
        added = row.key
    }

    /** Takes e-mail row [key] away; unlike numbers, the last one may go too. */
    fun removeEmail(key: Int) {
        emails = emails.filter { it.key != key || it.fixed }
    }

    /** Opens the fields of the birthday. */
    fun addBirthday() {
        if (typedBirthday == null) typedBirthday = Triple("", "", "")
        added = null
    }

    /** Types the birthday: only digits, the [year] may stay empty. */
    fun setBirthday(day: String, month: String, year: String) {
        if (birthdayFixed) return
        fun digits(text: String, most: Int) = text.filter { it in '0'..'9' }.take(most)
        typedBirthday = Triple(digits(day, 2), digits(month, 2), digits(year, 4))
    }

    /** Takes the birthday away. */
    fun removeBirthday() {
        if (!birthdayFixed) typedBirthday = null
    }

    // Asks for the right to change contacts if the app lacks it; says why where it is refused.
    private suspend fun mayWrite(): Boolean {
        val allowed = asker.ask(PermissionRequest(listOf(ContactPermissions.Write)))[ContactPermissions.Write]
        if (allowed == PermissionState.Granted) return true
        problem = if (allowed == PermissionState.DeniedForGood) EditorProblem.NotAllowedForGood else EditorProblem.NotAllowed
        return false
    }

    /** Asks for the right to change contacts if the app lacks it, and writes the contact. */
    fun save() {
        if (!canSave) return
        saving = true
        problem = null
        val writing = draft
        launch {
            if (!mayWrite()) {
                saving = false
                return@launch
            }
            val saved = source.save(writing)
            saving = false
            if (saved != null) onDone(saved) else problem = EditorProblem.Failed
        }
    }

    /** Whether there is a saved contact to delete. */
    val canDelete: Boolean get() = id != null && loaded && !gone && !saving

    /**
     * Deletes the contact, after asking for the right to change contacts if the app lacks it.
     * The view asks the user first; this does not.
     */
    fun delete() {
        val contact = id ?: return
        if (!canDelete) return
        saving = true
        problem = null
        launch {
            if (!mayWrite()) {
                saving = false
                return@launch
            }
            val deleted = source.delete(contact)
            saving = false
            if (deleted) onDeleted() else problem = EditorProblem.NotDeleted
        }
    }

    /** The app's page in the system's settings, where a refusal for good is taken back. */
    fun openSettings() {
        launch {
            asker.openSettings()
            problem = null
        }
    }

    /** Leaves without saving. */
    fun close() = onDone(null)
}
