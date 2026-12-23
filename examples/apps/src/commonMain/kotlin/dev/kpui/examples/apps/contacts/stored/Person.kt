package dev.kpui.examples.apps.contacts.stored

import dev.kpui.examples.apps.contacts.PhoneNumber

/**
 * What a phone keeps of a person, in the parts its store has places for: what [PhoneBridge]
 * carries between a vCard and the phone's contacts. Lists have the labels the apps show
 * ([ContactLabels]); a text that is not there is empty.
 */
data class Person(
    /** `null` for one who has none, only a number for example. */
    val name: PersonName? = null,
    val starred: Boolean = false,
    val numbers: List<PhoneNumber> = emptyList(),
    val emails: List<PhoneNumber> = emptyList(),
    val addresses: List<PostalAddress> = emptyList(),
    val sites: List<PhoneNumber> = emptyList(),
    /** `yyyy-MM-dd`, or `--MM-dd` where nobody told the year. */
    val birthday: String = "",
    val company: String = "",
    val department: String = "",
    val title: String = "",
    val nickname: String = "",
    val note: String = "",
)

/** A name as a whole, and the parts it is known to have. */
data class PersonName(
    val whole: String,
    val before: String = "",
    val given: String = "",
    val further: String = "",
    val family: String = "",
    val after: String = "",
) {
    /** The parts as vCard's `N` orders them; empty where nobody split the name. */
    internal val parts: List<String> get() = listOf(family, given, further, before, after)
}

/** Where a person lives or works. */
data class PostalAddress(
    val street: String = "",
    val city: String = "",
    val region: String = "",
    val code: String = "",
    val country: String = "",
    val box: String = "",
    /** The part of a town; vCard's "extended address". */
    val quarter: String = "",
    val label: String = "Home",
)

/** What became of a person's picture. */
class PictureChange(
    /** The new one, JPEG or PNG, or `null` where it was taken away. */
    val bytes: ByteArray?,
)
