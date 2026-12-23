package dev.kpui.examples.apps.contacts.stored

import dev.kpui.examples.apps.calendar.ICalendar
import dev.kpui.examples.apps.calendar.IcalComponent
import dev.kpui.examples.apps.calendar.IcalLine
import dev.kpui.examples.apps.calendar.IcalTime
import dev.kpui.examples.apps.contacts.ContactDraft
import dev.kpui.examples.apps.contacts.ContactLabels
import dev.kpui.examples.apps.contacts.DraftNumber
import dev.kpui.examples.apps.contacts.PhoneNumber
import dev.kpui.examples.apps.sync.SyncedText
import java.util.Base64

/**
 * A person as a vCard 3.0 (RFC 2426), the format in which kpui-backend and every CardDAV server
 * keep contacts, and what this app reads of it. The rest, an address or a picture, stays in
 * [text] through every change made here.
 */
internal class VCard(val text: String) {
    /**
     * What belongs together: one line, or the lines of one group, as Apple's programs write a
     * number with a label of its own (`item1.TEL` with `item1.X-ABLabel`). The group's name, which
     * means nothing, is left off.
     */
    data class Property(val lines: List<IcalLine>) {
        /** The property the group is about. */
        val main: IcalLine get() = lines.firstOrNull { !it.name.startsWith("X-AB") } ?: lines[0]
        val name: String get() = main.name
        val label: String? get() = lines.firstOrNull { it.name == "X-ABLABEL" }?.let { ICalendar.unescape(it.value).trim() }
    }

    private val properties: List<Property> by lazy { propertiesOf(ICalendar.read(text)?.takeIf { it.name == "VCARD" }) }

    private fun value(name: String): String = properties.firstOrNull { it.name == name }?.let { ICalendar.unescape(it.main.value).trim() }.orEmpty()

    val uid: String? get() = value("UID").ifEmpty { null }

    /** The name, or an empty string for a card that has none, only a number where the name goes. */
    val name: String by lazy {
        val whole = value("FN")
        val parts = properties.firstOrNull { it.name == "N" }?.main?.let { parts(it.value) }.orEmpty()
        when {
            // Made here without a name ([create]).
            parts.all { it.isEmpty() } && value(UNNAMED).isNotEmpty() -> ""
            whole.isNotEmpty() -> whole
            // Family; given; further; before; after.
            else -> listOf(3, 1, 2, 0, 4).mapNotNull { parts.getOrNull(it)?.ifEmpty { null } }.joinToString(" ")
        }
    }

    val starred: Boolean get() = value(STARRED) == "1"

    val numbers: List<PhoneNumber> by lazy { all("TEL").map { PhoneNumber(it.main.value.trim(), numberLabel(it)) }.filter { it.number.isNotEmpty() } }

    val emails: List<PhoneNumber> by lazy { all("EMAIL").map { PhoneNumber(ICalendar.unescape(it.main.value).trim(), emailLabel(it)) }.filter { it.number.isNotEmpty() } }

    /** The picture's bytes, where it is in the card and not somewhere else. */
    val photo: ByteArray? get() {
        val line = all("PHOTO").firstOrNull()?.main ?: return null
        val inside = when {
            line.value.startsWith("data:", ignoreCase = true) -> line.value.substringAfter("base64,", "")
            line.parameter("ENCODING").let { it.equals("b", ignoreCase = true) || it.equals("base64", ignoreCase = true) } -> line.value
            else -> ""
        }
        if (inside.isBlank()) return null
        return try {
            Base64.getMimeDecoder().decode(inside)
        } catch (e: IllegalArgumentException) {
            null
        }
    }

    private fun all(name: String): List<Property> = properties.filter { it.name == name }

    /** The card as [draft], made of it by the editor, says. */
    fun with(draft: ContactDraft, now: Long): String {
        val numbers = all("TEL").filter { it.main.value.isNotBlank() }
        val emails = all("EMAIL").filter { it.main.value.isNotBlank() }
        val shown = properties.firstOrNull { it.name == "BDAY" }
        val out = ArrayList<Property>()
        // The rows are the places in the lists above; one that is not in the draft was taken out.
        for (property in properties) {
            when (property.name) {
                "TEL" -> {
                    val at = numbers.indexOfFirst { it === property }
                    if (at < 0) out += property else draft.numbers.firstOrNull { it.row == at.toLong() }?.let { new ->
                        out += if (new.number == property.main.value.trim() && new.label == numberLabel(property)) property else phone(new.number, new.label, property)
                    }
                }
                "EMAIL" -> {
                    val at = emails.indexOfFirst { it === property }
                    if (at < 0) out += property else draft.emails.firstOrNull { it.row == at.toLong() }?.let { new ->
                        out += if (new.address == ICalendar.unescape(property.main.value).trim() && new.label == emailLabel(property)) property else email(new.address, new.label, property)
                    }
                }
                "FN", "N", UNNAMED -> if (draft.name == name) out += property
                STARRED -> if (draft.starred) out += property
                // The one that was shown is replaced or goes; what else there is stays.
                "BDAY" -> if (draft.birthday == person.birthday || property !== shown) out += property
                else if (draft.birthday.isNotEmpty()) out += Property(listOf(birthday(draft.birthday)))
                "REV" -> {}
                else -> out += property
            }
        }
        // A name goes where it belongs, before everything that comes with it.
        if (draft.name != name) out.addAll(minOf(1, out.size), named(draft))
        out += draft.numbers.filter { it.row == null }.map { phone(it.number, it.label) }
        out += draft.emails.filter { it.row == null }.map { email(it.address, it.label) }
        if (draft.starred && !starred) out += line(STARRED, "1")
        if (shown == null && draft.birthday.isNotEmpty()) out += Property(listOf(birthday(draft.birthday)))
        out += line("REV", stamp(now))
        return write(out)
    }

    /** What a phone keeps of this card. */
    val person: Person by lazy {
        val org = first("ORG")?.let { parts(it.value) }.orEmpty()
        Person(
            name.ifEmpty { null }?.let { whole ->
                val n = first("N")?.let { parts(it.value) }.orEmpty()
                fun part(at: Int) = n.getOrNull(at).orEmpty()
                PersonName(whole, part(3), part(1), part(2), part(0), part(4))
            },
            starred, numbers, emails,
            all("ADR").map(::address).filter { it != PostalAddress(label = it.label) },
            all("URL").map(::site).filter { it.number.isNotEmpty() },
            first("BDAY")?.let(::day).orEmpty(), org.getOrNull(0).orEmpty(), org.getOrNull(1).orEmpty(),
            value("TITLE"), value("NICKNAME"), value("NOTE"),
        )
    }

    private fun first(name: String): IcalLine? = properties.firstOrNull { it.name == name }?.main

    /**
     * The card with what became of [person] on the phone. Only what is not as the card says is
     * written anew: what the phone has no place for, or a second birthday, stays. Without [now]
     * the card does not say when it was changed, so that it gives way to any that does.
     */
    fun with(changed: Person, picture: PictureChange?, now: Long?): String {
        val before = properties.filter { it.name != "REV" }
        val after = patched(before, changed, picture)
        return if (after == before) text else write(if (now == null) after else after + line("REV", stamp(now)))
    }

    private fun patched(card: List<Property>, changed: Person, picture: PictureChange?): List<Property> {
        val was = person
        val out = ArrayList(card)
        fun <T> list(name: String, wanted: List<T>, read: (Property) -> T, make: (T) -> Property) {
            val left = wanted.toMutableList()
            out.removeAll { it.name == name && !left.remove(read(it)) }
            left.mapTo(out, make)
        }
        fun one(name: String, isAsBefore: Boolean, made: IcalLine?) {
            if (isAsBefore) return
            val at = out.indexOfFirst { it.name == name }
            if (at >= 0) out.removeAt(at)
            if (made != null) out.add(if (at >= 0) at else out.size, Property(listOf(made)))
        }
        fun text(name: String, before: String, after: String) =
            one(name, before == after, after.ifEmpty { null }?.let { IcalLine(name, ICalendar.escape(it)) })

        // The parts count only where the card has any: the phone splits a whole name by itself.
        val name = changed.name
        if (name?.whole != was.name?.whole || (name != null && name != was.name && was.name?.parts?.any { it.isNotEmpty() } == true)) {
            out.removeAll { it.name == "FN" || it.name == "N" || it.name == UNNAMED }
            out.addAll(minOf(1, out.size), named(name, changed.numbers.firstOrNull()?.number ?: changed.emails.firstOrNull()?.number))
        }
        list("TEL", changed.numbers, { PhoneNumber(it.main.value.trim(), numberLabel(it)) }) { phone(it.number, it.label) }
        list("EMAIL", changed.emails, { PhoneNumber(ICalendar.unescape(it.main.value).trim(), emailLabel(it)) }) { email(it.number, it.label) }
        list("ADR", changed.addresses, ::address) { a ->
            labelled("ADR", listOf(a.box, a.quarter, a.street, a.city, a.region, a.code, a.country).joinToString(";") { ICalendar.escape(it) }, a.label, PLACE_TYPES[a.label], null)
        }
        list("URL", changed.sites, ::site) { labelled("URL", it.number, it.label, SITE_TYPES[it.label], null) }
        one("BDAY", was.birthday == changed.birthday, changed.birthday.ifEmpty { null }?.let(::birthday))
        one(
            "ORG", was.company == changed.company && was.department == changed.department,
            if (changed.company.isEmpty() && changed.department.isEmpty()) null
            else IcalLine("ORG", ICalendar.escape(changed.company) + if (changed.department.isEmpty()) "" else ";" + ICalendar.escape(changed.department)),
        )
        text("TITLE", was.title, changed.title)
        text("NICKNAME", was.nickname, changed.nickname)
        text("NOTE", was.note, changed.note)
        one(STARRED, was.starred == changed.starred, if (changed.starred) IcalLine(STARRED, "1") else null)
        if (picture != null) {
            // One only, whatever there was.
            out.removeAll { it.name == "PHOTO" }
            picture.bytes?.let { out += Property(listOf(IcalLine("PHOTO;ENCODING=b;TYPE=" + if (it.size > 1 && it[0] == 0x89.toByte()) "PNG" else "JPEG", Base64.getEncoder().encodeToString(it)))) }
        }
        return out
    }

    companion object {
        private const val STARRED = "X-KPUI-STARRED"
        private const val UNNAMED = "X-KPUI-UNNAMED"

        // Lists: two devices that each add one add both.
        private val LISTS = setOf("TEL", "EMAIL", "ADR", "LABEL", "URL", "IMPP", "X-SOCIALPROFILE", "X-ABRELATEDNAMES", "X-ABDATE", "RELATED", "X-JABBER", "X-SKYPE")

        /** A new card of [draft]. */
        fun create(draft: ContactDraft, uid: String, now: Long): String = write(
            listOf(line("VERSION", "3.0"), line("PRODID", "-//kpui//Contacts//EN"), line("UID", uid)) + named(draft) +
                draft.numbers.map { phone(it.number, it.label) } + draft.emails.map { email(it.address, it.label) } +
                (if (draft.starred) listOf(line(STARRED, "1")) else emptyList()) +
                (if (draft.birthday.isNotEmpty()) listOf(Property(listOf(birthday(draft.birthday)))) else emptyList()) + line("REV", stamp(now)),
        )

        private fun stamp(now: Long) = IcalTime.moment(now.floorDiv(1000L)) + "Z"

        private fun line(head: String, value: String) = Property(listOf(IcalLine(head, value)))

        // The format wants a name for everybody: whoever has none is called by their number.
        private fun named(draft: ContactDraft): List<Property> {
            val name = draft.name.trim()
            if (name.isEmpty()) {
                val called = draft.numbers.firstOrNull()?.number ?: draft.emails.firstOrNull()?.address ?: "?"
                return listOf(line("FN", ICalendar.escape(called)), line("N", ";;;;"), line(UNNAMED, "1"))
            }
            val family = name.substringAfterLast(' ', "")
            val given = if (family.isEmpty()) name else name.substringBeforeLast(' ').trim()
            return listOf(line("FN", ICalendar.escape(name)), line("N", "${ICalendar.escape(family)};${ICalendar.escape(given)};;;"))
        }

        private fun named(name: PersonName?, called: String?): List<Property> {
            if (name == null) return named(ContactDraft(numbers = listOf(DraftNumber(called ?: "?"))))
            if (name.parts.all { it.isEmpty() }) return named(ContactDraft(name = name.whole))
            return listOf(line("FN", ICalendar.escape(name.whole)), line("N", name.parts.joinToString(";") { ICalendar.escape(it) }))
        }

        /** A new card of [person], the only one with [uid]. */
        fun create(person: Person, picture: PictureChange?, uid: String, now: Long?): String {
            val called = person.numbers.firstOrNull() ?: person.emails.firstOrNull()
            val start = listOf(line("VERSION", "3.0"), line("PRODID", "-//kpui//Contacts//EN"), line("UID", uid)) +
                named(person.name, called?.number) + (if (now == null) emptyList() else listOf(line("REV", stamp(now))))
            return VCard(write(start)).with(person, picture, now)
        }

        private fun address(property: Property): PostalAddress {
            val parts = parts(property.main.value)
            fun part(at: Int) = parts.getOrNull(at).orEmpty()
            return PostalAddress(part(2), part(3), part(4), part(5), part(6), part(0), part(1), placeLabel(property))
        }

        // An address of the web has no escapes, but some programs write them.
        private fun site(property: Property) = PhoneNumber(ICalendar.unescape(property.main.value).trim(), placeLabel(property))

        private fun placeLabel(property: Property): String {
            custom(property)?.let { return it }
            val types = types(property.main)
            return if ("WORK" in types) "Work" else if ("HOME" in types) "Home" else "Other"
        }

        // `1990-05-01`, `19900501`, with a time behind it, and without a year as Apple writes it
        // (a year that `X-APPLE-OMIT-YEAR` says is none) and as vCard 4 does (`--0501`).
        private fun day(line: IcalLine): String {
            val match = BIRTHDAY.find(line.value.trim()) ?: return ""
            val (year, month, day) = match.destructured
            val known = year.length == 4 && year != line.parameter("X-APPLE-OMIT-YEAR")
            return (if (known) year else "-") + "-$month-$day"
        }

        private fun birthday(day: String): IcalLine =
            if (day.startsWith("--")) IcalLine("BDAY;X-APPLE-OMIT-YEAR=1604", "1604" + day.drop(1)) else IcalLine("BDAY", day)

        private val BIRTHDAY = Regex("""^(\d{4}|-)-?(\d{2})-?(\d{2})(?=$|T)""")
        private val PLACE_TYPES = mapOf("Home" to "HOME", "Work" to "WORK", "Other" to "POSTAL")
        private val SITE_TYPES = mapOf("Home" to "HOME", "Work" to "WORK", "Other" to "")

        private fun parts(value: String): List<String> {
            val out = ArrayList<String>()
            var from = 0
            var i = 0
            while (i <= value.length) {
                if (i == value.length || value[i] == ';') {
                    out += ICalendar.unescape(value.substring(from, i)).trim()
                    from = i + 1
                } else if (value[i] == '\\') i++
                i++
            }
            return out
        }

        /** The types of [line]: `TYPE=HOME,CELL`, `TYPE=HOME;TYPE=CELL`, and `HOME;CELL` as older programs write. */
        private fun types(line: IcalLine): Set<String> = IcalLine.split(line.head, ';').drop(1).flatMapTo(LinkedHashSet()) { parameter ->
            val name = parameter.substringBefore('=', "TYPE").trim()
            if (!name.equals("TYPE", ignoreCase = true)) emptyList()
            else parameter.substringAfter('=').trim().removeSurrounding("\"").split(',').map { it.trim().uppercase() }.filter { it.isNotEmpty() }
        }

        // Apple's own words come as `_$!<Mobile>!$_`.
        private fun custom(property: Property): String? =
            property.label?.removeSurrounding("_\$!<", ">!\$_")?.ifBlank { null }?.let(ContactLabels::readable)

        private fun numberLabel(property: Property): String {
            custom(property)?.let { return it }
            val types = types(property.main)
            val work = "WORK" in types
            return when {
                "FAX" in types -> if (work) "Work fax" else if ("HOME" in types) "Home fax" else "Other fax"
                "PAGER" in types -> if (work) "Work pager" else "Pager"
                "CELL" in types || "IPHONE" in types -> if (work) "Work mobile" else "Mobile"
                "MAIN" in types -> "Main"
                "CAR" in types -> "Car"
                "ISDN" in types -> "ISDN"
                work -> "Work"
                "HOME" in types -> "Home"
                else -> "Other"
            }
        }

        private fun emailLabel(property: Property): String {
            custom(property)?.let { return it }
            val types = types(property.main)
            return if ("WORK" in types) "Work" else if ("HOME" in types) "Home" else if ("CELL" in types) "Mobile" else "Other"
        }

        private val NUMBER_TYPES = mapOf(
            "Mobile" to "CELL", "Home" to "HOME", "Work" to "WORK", "Other" to "VOICE", "Work mobile" to "WORK,CELL", "Work fax" to "WORK,FAX",
            "Home fax" to "HOME,FAX", "Other fax" to "FAX", "Pager" to "PAGER", "Work pager" to "WORK,PAGER", "Main" to "MAIN", "Car" to "CAR", "ISDN" to "ISDN",
        )
        private val EMAIL_TYPES = mapOf("Home" to "HOME", "Work" to "WORK", "Mobile" to "CELL", "Other" to "INTERNET")

        private fun phone(number: String, label: String, old: Property? = null) = labelled("TEL", number.trim(), label, NUMBER_TYPES[label], old)

        private fun email(address: String, label: String, old: Property? = null) = labelled("EMAIL", ICalendar.escape(address.trim()), label, EMAIL_TYPES[label], old)

        // The preferred one stays the preferred one; every other parameter goes with the label.
        private fun labelled(name: String, value: String, label: String, type: String?, old: Property?): Property {
            val pref = if (old != null && "PREF" in types(old.main)) ";TYPE=PREF" else ""
            if (type != null || label.isBlank()) return Property(listOf(IcalLine(name + type?.split(',').orEmpty().filter { it.isNotEmpty() }.joinToString("") { ";TYPE=$it" } + pref, value)))
            return Property(listOf(IcalLine(name + pref, value), IcalLine("X-ABLabel", ICalendar.escape(label))))
        }

        private fun propertiesOf(card: IcalComponent?): List<Property> {
            val out = ArrayList<Any>()
            val groups = HashMap<String, ArrayList<IcalLine>>()
            for (line in card?.lines.orEmpty()) {
                val group = line.name.substringBefore('.', "")
                if (group.isEmpty()) {
                    out += line
                    continue
                }
                val bare = IcalLine(line.head.substringAfter('.'), line.value)
                // In the place of its first line.
                groups.getOrPut(group) { ArrayList<IcalLine>().also { lines -> out.add(lines) } }.add(bare)
            }
            @Suppress("UNCHECKED_CAST")
            return out.map { if (it is IcalLine) Property(listOf(it)) else Property(it as List<IcalLine>) }
        }

        private fun write(properties: List<Property>): String {
            var group = 0
            val lines = properties.flatMap { property ->
                if (property.lines.size == 1) property.lines else {
                    group++
                    property.lines.map { IcalLine("item$group.${it.head}", it.value) }
                }
            }
            return ICalendar.write(IcalComponent("VCARD", lines))
        }

        /** Two versions of one card in one, as [SyncedText.merge] has it. */
        fun merge(base: String, local: String, remote: String): String? {
            if (local == remote || local == base) return remote
            if (remote == base) return local
            fun read(text: String) = ICalendar.read(text)?.takeIf { it.name == "VCARD" }?.let(::propertiesOf)
            // A name is one thing, however many lines say it.
            fun groups(card: List<Property>) = card.groupBy { if (it.name == "N" || it.name == UNNAMED) "FN" else it.name }
            val was = groups(read(base) ?: return null)
            val here = groups(read(local) ?: return null)
            val there = groups(read(remote) ?: return null)
            val out = ArrayList<Property>()
            for (name in there.keys + here.keys) {
                val b = was[name].orEmpty()
                val l = here[name].orEmpty()
                val r = there[name].orEmpty()
                out += when {
                    l == r || l == b -> r
                    r == b -> l
                    // Written anew with every change: the later one is right for both.
                    name == "REV" -> listOf(maxOf(l.lastOrNull() ?: r.last(), r.lastOrNull() ?: l.last(), compareBy { it.main.value.trim() }))
                    // What one added is there and what one took out is gone; a number both changed is there both ways.
                    name in LISTS -> r.filter { it in l || it !in b } + l.filter { it !in b && it !in r }
                    else -> return null
                }
            }
            return write(out)
        }
    }
}

/** The contract's rules for `contacts`. */
internal object VCardText : SyncedText {
    override fun uid(text: String): String? = VCard(text).uid

    // `REV` with and without the dashes and colons.
    override fun changedAt(text: String): String =
        ICalendar.read(text)?.line("REV")?.value?.filter { it.isLetterOrDigit() }?.uppercase().orEmpty()

    override fun merge(base: String, local: String, remote: String): String? = VCard.merge(base, local, remote)
}
