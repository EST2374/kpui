package dev.kpui.examples.apps.contacts

/**
 * The names of the labels a phone number or an e-mail address is saved with, in English, as
 * every other text of the apps is (docs/ROADMAP.md: languages come later, for all texts at
 * once). Android names its label types in the phone's language (`Phone.getTypeLabel`), which
 * on a German phone put "Mobil" and "Arbeit" into an otherwise English editor; the Android
 * source asks here instead, by the type numbers of `ContactsContract.CommonDataKinds`, which
 * are fixed parts of its API. A label the user wrote (`TYPE_CUSTOM`) stays as written.
 */
object ContactLabels {
    /** `Phone.TYPE_CUSTOM` and `Email.TYPE_CUSTOM`: the label is the user's own text. */
    const val CUSTOM = 0

    /** `Phone.TYPE_HOME`, `TYPE_MOBILE`, `TYPE_WORK`, `TYPE_OTHER`. */
    const val PHONE_HOME = 1
    const val PHONE_MOBILE = 2
    const val PHONE_WORK = 3
    const val PHONE_OTHER = 7

    /** `Email.TYPE_HOME`, `TYPE_WORK`, `TYPE_OTHER`. */
    const val EMAIL_HOME = 1
    const val EMAIL_WORK = 2
    const val EMAIL_OTHER = 3

    /** The four number types every contacts app offers, the usual one first. */
    val numberTypes: List<Int> = listOf(PHONE_MOBILE, PHONE_HOME, PHONE_WORK, PHONE_OTHER)

    /** The three e-mail types every contacts app offers, the usual one first. */
    val emailTypes: List<Int> = listOf(EMAIL_HOME, EMAIL_WORK, EMAIL_OTHER)

    // Android's own English words for Phone.TYPE_* 1 to 20, by their numbers.
    private val phoneNames = arrayOf(
        null, "Home", "Mobile", "Work", "Work fax", "Home fax", "Pager", "Other", "Callback", "Car",
        "Company main", "ISDN", "Main", "Other fax", "Radio", "Telex", "TTY TDD", "Work mobile",
        "Work pager", "Assistant", "MMS",
    )

    // Email.TYPE_* 1 to 4.
    private val emailNames = arrayOf(null, "Home", "Work", "Other", "Mobile")

    // StructuredPostal.TYPE_* 1 to 3 and Website.TYPE_* 1 to 7.
    private val placeNames = arrayOf(null, "Home", "Work", "Other")
    private val siteNames = arrayOf(null, "Homepage", "Blog", "Profile", "Home", "Work", "FTP", "Other")

    /** The name of an address's label, as [number]. */
    fun place(type: Int, custom: String?): String = name(placeNames, type, custom)

    /** The name of a website's label, as [number]. */
    fun site(type: Int, custom: String?): String = name(siteNames, type, custom)

    /** The type that [number], [email], [place] or [site] calls [label], or [CUSTOM] for a word of the user's own. */
    fun numberType(label: String): Int = type(phoneNames, label)
    fun emailType(label: String): Int = type(emailNames, label)
    fun placeType(label: String): Int = type(placeNames, label)
    fun siteType(label: String): Int = type(siteNames, label)

    private fun type(names: Array<String?>, label: String): Int = names.indexOf(label).coerceAtLeast(CUSTOM)

    /** The name of a number's label: its [type], or [custom] for a label of the user's own. */
    fun number(type: Int, custom: String?): String = name(phoneNames, type, custom)

    /** The name of an e-mail address's label, as [number]. */
    fun email(type: Int, custom: String?): String = name(emailNames, type, custom)

    /** The labels a number can be given in the editor, the usual one first. */
    val numberLabels: List<String> = numberTypes.map { number(it, null) }

    /** The labels an e-mail address can be given in the editor, the usual one first. */
    val emailLabels: List<String> = emailTypes.map { email(it, null) }

    private fun name(names: Array<String?>, type: Int, custom: String?): String {
        // A custom label without words, or a type newer than this table: "Other".
        if (type == CUSTOM) return custom?.takeIf { it.isNotBlank() }?.let(::readable) ?: "Other"
        return names.getOrNull(type) ?: "Other"
    }

    /**
     * [label] as a word: some accounts save a type as a label of their own in capitals
     * ("MOBILE"), where the system's labels are written as words.
     */
    fun readable(label: String): String =
        if (label.length > 1 && label == label.uppercase()) label.lowercase().replaceFirstChar { it.titlecase() } else label

    /**
     * What to show for the account new contacts go to: its [name], or "This phone" or "SIM"
     * for the accounts Samsung keeps on the phone and on the SIM, whose names are their types
     * ("vnd.sec.contact.phone"), and for no account at all.
     */
    fun accountName(type: String?, name: String?): String = when {
        type == null || name == null -> "This phone"
        type == "vnd.sec.contact.phone" -> "This phone"
        type.startsWith("vnd.sec.contact.sim") -> "SIM"
        else -> name
    }
}
