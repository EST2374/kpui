package dev.kpui.examples.apps.messages

/** What a tap on something found in a message opens. */
sealed interface TextTarget {
    /** A web address, for the browser. */
    data class Web(val address: String) : TextTarget

    /** A phone number, digits only with a `+` in front where it is international: for the dial pad, never a call at once. */
    data class Phone(val number: String) : TextTarget

    /** An e-mail address, for a new message to it. */
    data class Email(val address: String) : TextTarget

    /** A street address in one line, for a search on the map. */
    data class Place(val words: String) : TextTarget

    /**
     * An appointment, for the calendar to show before it is saved. [day] counts from 1 January
     * 1970 and [minute] from midnight, both as the phone's clock shows them; without a [minute]
     * it takes the whole day. [endDay] and [endMinute] are there when the message says both.
     */
    data class Event(
        val day: Long,
        val minute: Int?,
        val endDay: Long?,
        val endMinute: Int?,
        val title: String,
        val note: String,
        val location: String?,
    ) : TextTarget
}

/** Something in a text that opens [target]: the characters from [start] up to [end]. */
data class TextFind(val start: Int, val end: Int, val target: TextTarget)

/**
 * What a tap can open in [text], in its order: web links ([linksIn]), e-mail addresses, phone
 * numbers, street addresses and dates, in the German and English ways to write them. [today] is
 * the day the message came, which "tomorrow" and "Friday" count from.
 *
 * It would rather miss something than underline what is none: a customer's number that opens
 * the dial pad, or a price that opens the calendar, teaches people not to trust the lines.
 */
fun findsIn(text: String, today: Long): List<TextFind> {
    val finds = ArrayList<TextFind>()
    val taken = Taken(text.length)
    fun add(find: TextFind) {
        if (taken.take(find.start, find.end)) finds += find
    }
    for (link in linksIn(text)) add(TextFind(link.start, link.end, TextTarget.Web(link.address)))
    if ('@' in text) for (match in email.findAll(text)) add(TextFind(match.range.first, match.range.last + 1, TextTarget.Email(match.value)))
    // Everything else has a number in it; most messages end here.
    if (text.none { it in '0'..'9' }) return finds.sortedBy { it.start }
    for (find in phonesIn(text)) add(find)
    val dates = datesIn(text, today)
    // A place gives way to a date ("Hauptplatz 6. Dezember"), a date says where from the place.
    val dated = Taken(text.length)
    for (date in dates) dated.mark(date.start, date.end)
    val places = placesIn(text).filter { !dated.overlaps(it.start, it.end) }
    for (place in places) add(place)
    val location = finds.firstNotNullOfOrNull { (it.target as? TextTarget.Place)?.words }
    val titles = Titles(text)
    for (date in dates) add(TextFind(date.start, date.end, date.event(text, location, titles.of(date.start, date.end))))
    return finds.sortedBy { it.start }
}

/**
 * Which characters of a text belong to a find already. Whether a new find overlaps one is asked
 * of its own characters and not of every find before it: a message can hold ten thousand.
 */
private class Taken(length: Int) {
    private val taken = BooleanArray(length)

    fun overlaps(start: Int, end: Int): Boolean {
        for (i in start until end) if (taken[i]) return true
        return false
    }

    fun mark(start: Int, end: Int) = taken.fill(true, start, end)

    /** Marks the characters from [start] to [end], unless one of them is taken: `false` then. */
    fun take(start: Int, end: Int): Boolean {
        if (overlaps(start, end)) return false
        mark(start, end)
        return true
    }
}

/** The titles of the appointments in [text], each its line: cut out once for all the dates of a line. */
private class Titles(private val text: String) {
    private var from = 0
    private var to = -1
    private var title = ""

    /** The title of what stands from [start] to [end]. */
    fun of(start: Int, end: Int): String {
        if (start >= from && end <= to) return title
        val lineFrom = text.lastIndexOf('\n', start).coerceAtLeast(0)
        val lineTo = text.indexOf('\n', end).let { if (it < 0) text.length else it }
        val line = text.substring(lineFrom, lineTo).trim()
        val cut = if (line.length <= TITLE) line else line.take(TITLE).trimEnd() + "…"
        // Kept for the next date when it is one line: a date over two lines is named after both.
        if (text.indexOf('\n', lineFrom + 1).let { it < 0 || it >= lineTo }) {
            from = lineFrom
            to = lineTo
            title = cut
        }
        return cut
    }
}

private const val EDGE = "(?<![\\p{L}\\p{N}])"
private const val SPACE = "[ \\u00A0]"

private val email = Regex("(?<![\\p{L}\\p{N}._%+@/-])[A-Za-z0-9][A-Za-z0-9._%+-]{0,63}@(?:[\\p{L}\\p{N}-]{1,63}\\.){1,6}\\p{L}{2,24}(?![\\p{L}\\p{N}@-])")

// ---------------------------------------------------------------------------------------------
// Phone numbers
// ---------------------------------------------------------------------------------------------

// Groups of digits as phone numbers are written: "+43 (0)664 123 45 67", "0316/873-5000", "(555) 123-4567".
private val digitRun = Regex("[+(]?\\d+(?:(?:\\)$SPACE?|$SPACE?[/–-]$SPACE?|$SPACE)\\(?\\d+|\\(\\d+){0,40}")
private val dashedDate = Regex("\\d{1,2}\\D\\d{1,2}\\D\\d{4}|\\d{4}\\D\\d{1,2}\\D\\d{1,2}")
private val american = Regex("\\(\\d{3}\\)$SPACE?\\d{3}[ -]\\d{4}|\\d{3}-\\d{3}-\\d{4}")
private val secondNumber = Regex("$SPACE?/$SPACE?(?=0\\d)")
private val word = Regex("\\p{L}+")

private fun phonesIn(text: String): List<TextFind> {
    val finds = ArrayList<TextFind>()
    // Read out of the whole message, so once for all its numbers: for each of them it took
    // seconds in a message of a few thousand numbers.
    val code by lazy(LazyThreadSafetyMode.NONE) { oneTimeCode(text) }
    for (run in digitRun.findAll(text)) {
        var from = run.range.first
        val end = run.range.last + 1
        // Two numbers with a slash between them: "0664 1234567 / 0316 873500".
        for (cut in secondNumber.findAll(run.value)) {
            val at = run.range.first + cut.range.first
            if (text.substring(from, at).count { it.isDigit() } < 8) continue
            phoneAt(text, from, at) { code }?.let { finds += it }
            from = run.range.first + cut.range.last + 1
        }
        phoneAt(text, from, end) { code }?.let { finds += it }
    }
    return finds
}

private inline fun phoneAt(text: String, runStart: Int, runEnd: Int, code: () -> String?): TextFind? {
    // "(0664 1234567)": a bracket around the number is the sentence's.
    val start = if (text[runStart] == '(' && ')' !in text.substring(runStart, runEnd)) runStart + 1 else runStart
    val before = text.getOrNull(start - 1)
    if (before != null && (before.isLetterOrDigit() || before in "+.,:#€$£=_@%*")) return null
    var end = runEnd
    // The last digits can belong to what follows: "0664 1234567 18:30", "0664 1234567 2x".
    while (isCutOff(text, end)) {
        var at = end
        while (at > start && text[at - 1].isDigit()) at--
        if (at <= start + 1) return null
        while (at > start && !text[at - 1].isDigit()) at--
        end = at
    }
    if (end <= start) return null
    val shown = text.substring(start, end)
    val digits = shown.filter { it.isDigit() }
    val international = shown.startsWith("+")
    // "+43 (0)664": the zero is dialled only inside the country.
    val number = if (international) "+" + shown.replace("(0)", "").filter { it.isDigit() } else digits
    if (!international && dashedDate.matches(shown)) return null
    val named = namedAsPhone(text, start)
    val groups = shown.split(Regex("\\D+")).filter { it.isNotEmpty() }
    val looksIt = when {
        named == false || named == null && digits == code() -> false
        international -> digits.length in 8..15
        american.matches(shown) -> true
        // Groups of two alone are opening hours or dates, except for the five of a French number.
        digits.startsWith("0") -> digits.length in 8..14 && (groups.any { it.length > 2 } || groups.size == 5 && digits.length == 10)
        // A number without its area code only where the message calls it one.
        else -> named == true && digits.length in 5..12
    }
    return if (looksIt) TextFind(start, end, TextTarget.Phone(number)) else null
}

private fun isCutOff(text: String, end: Int): Boolean {
    val after = text.getOrNull(end) ?: return false
    if (after.isLetterOrDigit() || after in "€$£%_") return true
    return after in ".:,/" && text.getOrNull(end + 1)?.isDigit() == true
}

/** What the few words before [start] call the number: a phone's (`true`), something else (`false`), or neither (`null`). */
private fun namedAsPhone(text: String, start: Int): Boolean? {
    // Only back to the line's start or the number before, which had its own words.
    val since = text.substring((start - 40).coerceAtLeast(0), start).takeLastWhile { it != '\n' && !it.isDigit() }
    val words = word.findAll(since).toList().takeLast(3)
    var numbered = false
    for (match in words.asReversed()) {
        val name = match.value.lowercase()
        // "Nr. 0123456" can be anything's, unless "Tel." stands before it.
        if (name == "nr") numbered = true
        if (name in PHONE_WORDS || PHONE_STEMS.any { name.startsWith(it) }) return true
        if (name in OTHER_NUMBERS || (name.length > 6 && (name.endsWith("nummer") || name.endsWith("nr") || name.endsWith("code")))) return false
    }
    return if (numbered) false else null
}

private val PHONE_WORDS = setOf("tel", "mobil", "mobile", "cell", "call", "hotline", "fax", "whatsapp", "anrufen", "ruf", "rufen")
private val PHONE_STEMS = listOf("telefon", "handy", "mobilnummer", "rufnummer", "phone", "faxnummer", "durchwahl")
private val OTHER_NUMBERS = setOf(
    "iban", "konto", "blz", "code", "pin", "tan", "otp", "passwort", "password", "order", "invoice", "rechnung", "bestellung",
    "sendung", "paket", "tracking", "parcel", "booking", "buchung", "reference", "referenz", "ref", "id", "ticket", "kennwort",
)

// ---------------------------------------------------------------------------------------------
// Street addresses
// ---------------------------------------------------------------------------------------------

private const val UNIT = "(?:Uhr|h|min|minuten|minutes|std|stunden|hours|tage?|days?|km|m|euro?|eur|cent|leute|personen|people|jahren?|prozent|percent|mal|x)(?![\\p{L}\\p{N}])"
private const val CITY = "(?:(?:Bad|Sankt|St\\.|New|San|Los)$SPACE)?\\p{Lu}[\\p{L}'’-]{1,30}(?:$SPACE(?:am|an der|im|in der|ob der|bei)$SPACE\\p{Lu}[\\p{L}-]{1,30})?"
private const val ENDS = "(?=$SPACE?(?:$|[\\n.,;!?)]))"

// "Herrengasse 16", "Hauptstr. 3-5", "Wiener Straße 12/3/7": the last word of the street and the number.
private val germanStreet = Regex(
    "$EDGE(\\p{L}[\\p{L}'’-]{0,40}\\.?)(?:$SPACE{1,2}|(?<=\\.))(\\d{1,4}[a-zA-Z]?(?:[/–-]\\d{1,4}[a-z]?){0,3})" +
        "(?![\\p{L}\\p{N}%€$]|[.:,]\\d|[/–-]\\d|$SPACE?€|$SPACE?(?i:$UNIT))",
)
private val postalCity = Regex(
    "(?:,?$SPACE(?:Top|Stiege|Stg\\.?|Tür|Wohnung)$SPACE?[\\p{L}\\p{N}]{1,4}){0,3}(?:$SPACE?[,–-])?[\\s\\u00A0]{1,2}((?:(?:A|D|CH)-)?\\d{4,5}$SPACE$CITY)",
)
private val town = Regex("(?:,$SPACE|${SPACE}in$SPACE)($CITY)$ENDS")

private const val ENGLISH_STREET =
    "(?:\\p{Lu}[\\p{L}'’-]{0,30}\\.?$SPACE){1,3}(?:(?:Street|Road|Avenue|Lane|Drive|Boulevard|Square|Court|Way|Place|Terrace|Crescent|Close|Gardens|Parkway|Highway)|(?:St|Rd|Ave|Ln|Blvd)\\.?)(?![\\p{L}\\p{N}])"
private const val POSTCODE = "(?:[A-Z]{2}$SPACE\\d{5}|[A-Z]{1,2}\\d[A-Z\\d]?$SPACE\\d[A-Z]{2})(?![\\p{L}\\p{N}])"
private val englishStreet = Regex("(?<![\\p{L}\\p{N}.:,/+#-])\\d{1,5}[a-zA-Z]?$SPACE$ENGLISH_STREET")
private val englishTown = Regex(",$SPACE((?:$CITY(?:$SPACE\\p{Lu}[\\p{L}'’-]{1,30})?)(?:,?$SPACE$POSTCODE|$ENDS)|$POSTCODE)")

private val STREETS = listOf("straße", "strasse", "str.", "str", "gasse", "weg", "platz", "allee", "ring", "gürtel", "kai", "ufer", "promenade", "damm", "steig", "zeile", "markt")

/** Words that end like a street and are none, before a number: a seat, a rank, a way to somewhere. */
private val NO_STREETS = setOf(
    "sitzplatz", "stehplatz", "parkplatz", "startplatz", "stellplatz", "tabellenplatz", "arbeitsplatz", "liegeplatz", "fensterplatz",
    "campingplatz", "spielplatz", "gangplatz", "gehweg", "radweg", "heimweg", "rückweg", "hinweg", "umweg", "anfahrtsweg", "schulweg", "arbeitsweg",
    "supermarkt", "baumarkt", "flohmarkt", "drogeriemarkt", "hering", "ehering", "bahnsteig",
)
private val NO_NAMES = setOf(
    "auf", "der", "die", "das", "den", "dein", "ihr", "mein", "reihe", "sitz", "block", "sektor", "rang", "um", "von", "bis", "und", "noch", "wir", "ein", "kein", "jeder",
    "top", "stiege", "tür", "stock", "rechnung", "bestellung", "gate", "gleis", "zimmer", "raum", "halle", "saal", "linie", "bus", "nummer", "nr", "tisch", "seite",
)
private val wordBefore = Regex("(?<![\\p{L}\\p{N}])(\\p{Lu}[\\p{L}'’-]{0,30}\\.?)$SPACE$")

private fun placesIn(text: String): List<TextFind> {
    val finds = ArrayList<TextFind>()
    for (match in germanStreet.findAll(text)) {
        val name = match.groupValues[1]
        val numberEnd = match.range.last + 1
        val postal = postalCity.matchAt(text, numberEnd)
        val start = streetStart(text, match.range.first, name, postal != null) ?: continue
        val street = text.substring(start, numberEnd)
        val city = postal ?: town.matchAt(text, numberEnd)?.takeIf { it.groupValues[1].lowercase() !in NO_TOWNS }
        val words = if (city == null) street else "$street, ${city.groupValues[1]}"
        finds += TextFind(start, numberEnd + (city?.value?.length ?: 0), TextTarget.Place(words))
    }
    for (match in englishStreet.findAll(text)) {
        val end = match.range.last + 1
        val city = englishTown.matchAt(text, end)?.takeIf { it.groupValues[1].lowercase() !in NO_TOWNS }
        finds += TextFind(match.range.first, end + (city?.value?.length ?: 0), TextTarget.Place(match.value + (city?.value ?: "")))
    }
    return finds
}

/**
 * Where the street begins whose last word [name] stands at [at], or `null` when it is no street:
 * "Herrengasse" is one by itself, "Straße" and "Platz" need the words before them. After a
 * postal code and a town ([sure]) any name will do, since villages have no streets.
 */
private fun streetStart(text: String, at: Int, name: String, sure: Boolean): Int? {
    val lower = name.lowercase()
    if (lower in NO_NAMES) return null
    val kind = STREETS.firstOrNull { lower.endsWith(it) }
    val capital = name[0].isUpperCase()
    if (lower in NO_STREETS || kind == null) return if (sure && capital) at else null
    if (lower != kind) {
        // "treffen uns hauptstraße 5" is typed in a hurry; "unterweg 5" is no street.
        val certain = kind.startsWith("str") || kind == "gasse"
        // "Am Hauptmarkt" is a street, "Baumarkt" and "Automarkt" are shops.
        if (kind == "markt" && !sure || !capital && (!certain || kind == "str")) return null
        return at
    }
    var start = at
    var taken = 0
    while (taken < 3) {
        val before = wordBefore.find(text.substring((start - 34).coerceAtLeast(0), start)) ?: break
        val previous = before.groupValues[1]
        if (previous.lowercase() in NO_NAMES) break
        start -= previous.length + 1
        taken++
        // "Wiener Straße", "Alte Gasse": the word that belongs to it, and no "Treffpunkt" before it.
        if (previous.endsWith("er") || previous.endsWith("e") || previous.endsWith("en")) {
            if (text.startsWith("Am ", start - 3) || text.startsWith("Im ", start - 3)) start -= 3
            break
        }
        if (previous == "Am" || previous == "Im") break
    }
    return if (taken == 0) null else start
}

// ---------------------------------------------------------------------------------------------
// Dates
// ---------------------------------------------------------------------------------------------

private val MONTHS = listOf(
    listOf("januar", "jänner", "january", "jan"), listOf("februar", "feber", "february", "feb"), listOf("märz", "march", "mär", "mrz", "mar"),
    listOf("april", "apr"), listOf("mai", "may"), listOf("juni", "june", "jun"), listOf("juli", "july", "jul"), listOf("august", "aug"),
    listOf("september", "sept", "sep"), listOf("oktober", "october", "okt", "oct"), listOf("november", "nov"), listOf("dezember", "december", "dez", "dec"),
)

// Monday first.
private val WEEKDAYS = listOf(
    listOf("montag", "monday"), listOf("dienstag", "tuesday"), listOf("mittwoch", "wednesday"), listOf("donnerstag", "thursday"),
    listOf("freitag", "friday"), listOf("samstag", "sonnabend", "saturday"), listOf("sonntag", "sunday"),
)

// "Do", "So" and "Sun" are words too: they stand for a day only before a date written out.
private val SHORT_WEEKDAYS = listOf(
    listOf("Mo", "Mon"), listOf("Di", "Tue"), listOf("Mi", "Wed"), listOf("Thu", "Thur"), listOf("Fr", "Fri"), listOf("Sa", "Sat"), emptyList(),
)
private val NO_TOWNS = (WEEKDAYS + MONTHS).flatten().toSet() + setOf("ruhe", "eile", "ordnung", "treffpunkt", "danke", "bitte", "thanks", "please", "ok", "euro", "eur", "uhr")

private val weekdayNames = WEEKDAYS.flatten().joinToString("|")
private val monthNames = MONTHS.flatten().sortedByDescending { it.length }.let { names ->
    // "3 may" is a verb as often as a month; the longer names are typed in small letters too.
    names.joinToString("|") { it.replaceFirstChar { c -> if (it.length > 3) "[$c${c.uppercase()}]" else c.uppercase() } }
}
private val capitalMonths = MONTHS.flatten().sortedByDescending { it.length }.joinToString("|") { it.replaceFirstChar { c -> c.uppercase() } }
private val shortNames = SHORT_WEEKDAYS.flatten().sortedByDescending { it.length }.joinToString("|")

private const val YEAR = "(20\\d{2})(?![\\d:]|\\.\\d)"
private val weekdayFirst = "(?:(?:(?i:$weekdayNames)|$shortNames|Do|So|Sun)\\.?,?$SPACE(?:(?:den|dem|the|am)$SPACE)?)?"

// The groups of the four: day month year (four digits) year (two); day month year; month day year; year month day.
private val writtenDate = Regex(
    "(?<![\\p{L}\\p{N}.,:/+-])$weekdayFirst(?:" +
        "(\\d{1,2})\\.$SPACE?(\\d{1,2})\\.(?:$SPACE?$YEAR|(\\d{2})(?![\\d:.]))?(?!\\d)|" +
        "(\\d{1,2})(?:(?:\\.|st|nd|rd|th)$SPACE?|$SPACE)(?:of$SPACE)?($monthNames)(?!\\p{L})\\.?(?:,?$SPACE$YEAR)?|" +
        "($capitalMonths)\\.?$SPACE(\\d{1,2})(?:st|nd|rd|th)?(?![\\p{L}\\d:.]|$SPACE?Uhr)(?:,?$SPACE$YEAR)?|" +
        "(20\\d{2})-(\\d{2})-(\\d{2})(?!\\d))",
)
private val relativeDay = Regex(
    "$EDGE(?:((?i:übermorgen|heute|morgen|today|tonight|tomorrow))|(?:(?i:nächsten?|nächster|kommenden|diesen|next|this)$SPACE)?((?i:$weekdayNames)|(?:$shortNames)\\.?))" +
        "(?![\\p{L}\\p{N}])(?:$SPACE((?i:früh|vormittag|mittag|nachmittag|abend|nacht|morgen|morning|afternoon|evening|night))(?!\\p{L}))?",
)
private val NOT_THAT_DAY = setOf("guten", "good", "jeden", "jeder", "every", "each", "letzten", "letzter", "last", "vergangenen", "gestern", "yesterday")

private val clock = Regex("(\\d{1,2})(?:([:.])(\\d{2}))?(?:$SPACE?((?i:Uhr|h|am|pm|a\\.m\\.|p\\.m\\.)))?(?![\\p{L}\\p{N}€%$]|[.:,/]\\d|$SPACE?€)")
private val beforeClock = Regex("$SPACE{0,2}(?:[,(|–-]$SPACE{0,2})?(?:((?i:um|ab|gegen|von|zwischen|at|from|around|@))$SPACE)?(?:(?i:ca\\.?|circa|etwa|about)$SPACE)?")
private val untilClock = Regex("$SPACE?(?:[–-]|(?i:bis|to|till|until|und|and))$SPACE?")
private val clockFirst = Regex(
    "(?<![\\p{L}\\p{N}.:,/-])(?:((?i:um|ab|gegen|von|at|from))$SPACE)?(\\d{1,2}(?:[:.]\\d{2})?$SPACE?(?i:Uhr|h|am|pm)?(?:$SPACE?(?:[–-]|bis|to|until)$SPACE?\\d{1,2}(?:[:.]\\d{2})?$SPACE?(?i:Uhr|h|am|pm)?)?),?$SPACE?(?:(?i:am|on|on the)$SPACE)?$",
)
private val englishDay = Regex("(?i:day|tonight|tomorrow|\\d(?:st|nd|rd|th)|uary|march|may|june|july|october|december)|Tue|Wed|Thu|Fri|Sat|Sun|Mon(?!t)")
private val germanAm = Regex("(?<=$SPACE)(?i:am)$SPACE$")
// What makes a bare number after "um" or "at" no hour: "at 7 Baker Street", "um 8 Euro".
private val noHour = Regex("$SPACE$ENGLISH_STREET|$SPACE?(?i:$UNIT)")

private class Clock(val end: Int, val minute: Int, val dotted: Boolean, val colon: Boolean, val suffix: String?)

internal class Hours(val start: Int, val end: Int, val from: Int, val to: Int?)

internal class DateFind(val start: Int, val end: Int, val day: Long, val hours: Hours?) {
    /** The appointment: [title] is the line of [text] it stands in, the whole message its note. */
    fun event(text: String, location: String?, title: String): TextTarget.Event {
        val to = hours?.to
        return TextTarget.Event(
            day, hours?.from,
            // Until after midnight: "22-2 Uhr".
            endDay = to?.let { if (it >= DAY_MINUTES || it <= hours.from) day + 1 else day },
            endMinute = to?.let { it % DAY_MINUTES },
            title = title,
            note = text, location = location,
        )
    }
}

/** How much of its line a new event is named after. */
private const val TITLE = 80
private const val DAY_MINUTES = 24 * 60

/**
 * The dates in [text]. Those of a message are appointments only with a time or a clear date; in
 * what is written for a calendar ([meant]) "Friday" alone is a day too, and "tomorrow evening" a time.
 */
internal fun datesIn(text: String, today: Long, meant: Boolean = false): List<DateFind> {
    val finds = ArrayList<DateFind>()
    val taken = Taken(text.length)
    fun add(find: DateFind) {
        finds += find
        taken.mark(find.start, find.end)
    }
    for (match in writtenDate.findAll(text)) {
        val g = match.groupValues
        val end = match.range.last + 1
        val day = when {
            g[1].isNotEmpty() -> dayOf(g[3].ifEmpty { if (g[4].isEmpty()) "" else "20${g[4]}" }, g[2].toInt(), g[1].toInt(), today)
            g[5].isNotEmpty() -> dayOf(g[7], monthOf(g[6]), g[5].toInt(), today)
            g[8].isNotEmpty() -> dayOf(g[10], monthOf(g[8]), g[9].toInt(), today)
            else -> dayOf(g[11], g[12].toInt(), g[13].toInt(), today)
        } ?: continue
        val hours = hoursAt(text, match.range.first, end, evening = false, meant)
        // "Chapter 1.5." has the shape of a date: a short one needs a sign that it is one.
        val short = g[1].length == 1 && g[2].length == 1 && g[3].isEmpty() && g[4].isEmpty()
        if (!meant && short && hours == null && match.value[0].isDigit() && !dateWordBefore.containsMatchIn(before(text, match.range.first))) continue
        add(found(match.range.first, end, day, hours))
    }
    for (match in relativeDay.findAll(text)) {
        val start = match.range.first
        val end = match.range.last + 1
        if (taken.overlaps(start, end)) continue
        val word = match.groupValues[1].lowercase()
        val before = lastWord(text, start)
        if (before in NOT_THAT_DAY || word == "morgen" && before == "am") continue
        val part = match.groupValues[3].lowercase()
        // Without a time the word alone is talk, and no appointment.
        val said = hoursAt(text, start, end, evening = word == "tonight" || part in EVENINGS, meant)
        // "Fr. Huber" is a person, and "Mi" may be anything.
        val whole = word.isNotEmpty() || match.groupValues[2].removeSuffix(".").length > 3
        if (said == null && !(meant && whole)) continue
        val hours = said ?: PARTS[if (word == "tonight") "evening" else part]?.let { Hours(start, end, it * 60, null) }
        val day = when (word) {
            "heute", "today", "tonight" -> today
            "morgen", "tomorrow" -> today + 1
            "übermorgen" -> today + 2
            else -> {
                val name = match.groupValues[2].removeSuffix(".")
                val weekday = WEEKDAYS.indexOfFirst { name.lowercase() in it }.takeIf { it >= 0 } ?: SHORT_WEEKDAYS.indexOfFirst { name in it }
                // The next one; a message says "today" when it means the day it is sent.
                today + ((weekday - weekdayOf(today) + 6) % 7 + 1)
            }
        }
        add(found(start, end, day, hours))
    }
    return finds
}

// The end of what stands before [at]: enough for the longest of the words looked for there. All
// of it, for every date, is a minute in a message of a hundred thousand characters of "1.2. ".
private fun before(text: String, at: Int): String = text.substring((at - 24).coerceAtLeast(0), at)

private val dateWordBefore = Regex("$EDGE(?i:am|vom|zum|bis|ab|den|dem|on|by|until|datum|date|termin)[ :]{1,2}$")
private val EVENINGS = setOf("nachmittag", "abend", "nacht", "afternoon", "evening", "night")

// The hour that a part of the day begins with for somebody who writes it into a calendar.
private val PARTS = mapOf(
    "früh" to 8, "morgen" to 8, "morning" to 8, "vormittag" to 10, "mittag" to 12, "nachmittag" to 15, "afternoon" to 15,
    "abend" to 19, "evening" to 19, "nacht" to 22, "night" to 22,
)

private val aloneClock = Regex("(?<![\\p{L}\\p{N}.:,/–-])(?:((?i:um|ab|gegen|von|at|from))$SPACE)?(?=\\d)")

/** The first time in [text] that belongs to no day: "15:30", "um 8", "3-4 pm". */
internal fun hoursIn(text: String): Hours? = aloneClock.findAll(text).firstNotNullOfOrNull { lead ->
    clocksAt(text, lead.range.last + 1, lead.groupValues[1].isNotEmpty(), evening = false, early = true)?.let { Hours(lead.range.first, it.end, it.from, it.to) }
}

/** The first street address in [text], as a map finds it. */
internal fun placeIn(text: String): TextFind? = placesIn(text).firstOrNull()

/** The weekday [name], in German or English and written out, 0 for Monday, or -1. */
internal fun weekdayNamed(name: String): Int = WEEKDAYS.indexOfFirst { name.lowercase() in it }

/** The names [weekdayNamed] knows, for a pattern. */
internal val WEEKDAY_NAMES: String = weekdayNames

private fun found(start: Int, end: Int, day: Long, hours: Hours?) =
    DateFind(minOf(start, hours?.start ?: start), maxOf(end, hours?.end ?: end), day, hours)

private fun lastWord(text: String, at: Int): String =
    Regex("(\\p{L}+)$SPACE$").find(text.substring((at - 24).coerceAtLeast(0), at))?.groupValues?.get(1)?.lowercase() ?: ""

/** The time that belongs to the day at [start] until [end]: after it ("Friday at 7 pm"), or before it ("18:30 on Friday"). */
private fun hoursAt(text: String, start: Int, end: Int, evening: Boolean, meant: Boolean): Hours? {
    val lead = beforeClock.matchAt(text, end)
    if (lead != null && lead.value.isNotEmpty()) {
        clocksAt(text, lead.range.last + 1, lead.groupValues[1].isNotEmpty(), evening, meant)?.let { return Hours(end, it.end, it.from, it.to) }
    }
    val from = (start - 40).coerceAtLeast(0)
    // "Hauptplatz 5 am Samstag": before a German day it is the preposition, and no morning.
    val german = !englishDay.containsMatchIn(text.substring(start, end))
    val until = if (german) start - (germanAm.find(text.substring(from, start))?.value?.length ?: 0) else start
    val first = clockFirst.find(text.substring(from, until)) ?: return null
    val led = first.groupValues[1]
    val at = first.range.first + if (led.isEmpty()) 0 else led.length + 1
    // Read in the forty characters before the day, where it was found: nothing looks further back.
    return clocksAt(text.substring(from, until), at, led.isNotEmpty(), evening, meant)?.let { Hours(from + first.range.first, start, it.from, it.to) }
}

/**
 * The time at [at], or from one to another; [led] when a word before it says that an hour comes
 * ("um 8"). In what is written for a calendar ([meant]) "Friday 15.30" is a time, and "at 3" is in the
 * afternoon ([early]): nobody plans anything for that hour of the night without saying so.
 */
private fun clocksAt(text: String, at: Int, led: Boolean, evening: Boolean, meant: Boolean = false, early: Boolean = meant): Hours? {
    val first = clockAt(text, at) ?: return null
    val until = untilClock.matchAt(text, first.end)
    val second = until?.let { clockAt(text, it.range.last + 1) }?.takeIf { it.colon || it.suffix != null || led && !isNoHour(text, it) }
    val said = first.colon || first.suffix != null || second?.suffix != null || led && !isNoHour(text, first)
    val dots = first.dotted && first.suffix == null && second?.suffix == null && !led
    if (dots && !meant || !said && !dots) return null
    var from = first.minute
    val to = second?.minute
    // "7-9 pm" begins in the evening too, "11-1 pm" does not.
    if (first.suffix == null && second?.suffix?.startsWith("p") == true && from < 12 * 60 && from + 12 * 60 < second.minute) from += 12 * 60
    if (evening && from in 60 until 12 * 60 && first.suffix?.startsWith("a") != true) from += 12 * 60
    if (from >= DAY_MINUTES) return null
    if (early && led && !first.colon && !first.dotted && first.suffix == null && second?.colon != true && second?.suffix == null && from in 60..6 * 60) {
        return Hours(at, second?.end ?: first.end, from + 12 * 60, if (to != null && to <= 12 * 60) to + 12 * 60 else to)
    }
    val later = if (to != null && evening && to < from && to + 12 * 60 > from && to < 12 * 60) to + 12 * 60 else to
    return Hours(at, second?.end ?: first.end, from, later)
}

private fun isNoHour(text: String, clock: Clock) = !clock.colon && clock.suffix == null && noHour.matchesAt(text, clock.end)

private fun clockAt(text: String, at: Int): Clock? {
    val match = clock.matchAt(text, at) ?: return null
    val (hours, mark, minutes, suffix) = match.destructured
    val hour = hours.toInt()
    val minute = minutes.ifEmpty { "0" }.toInt()
    if (hour > 24 || minute > 59 || hour == 24 && minute > 0) return null
    val half = suffix.lowercase().firstOrNull()?.takeIf { it == 'a' || it == 'p' }
    // "um 18 am Freitag": the German word, and no half of a day.
    if (half != null && hour !in 1..12) return Clock(match.range.first + match.value.length - suffix.length - 1, hour * 60 + minute, mark == ".", mark == ":", null)
    val real = when (half) {
        'a' -> hour % 12
        'p' -> hour % 12 + 12
        else -> hour
    }
    return Clock(match.range.last + 1, real * 60 + minute, mark == ".", mark == ":", suffix.lowercase().ifEmpty { null })
}

private fun monthOf(name: String): Int = MONTHS.indexOfFirst { name.lowercase() in it } + 1

/**
 * The day of a date, or `null` when there is no such day or it is over by [today]: nobody makes
 * an appointment of an invoice's date. Without a [year] it is the next such day, as long as that
 * is not most of a year away, since then the date is more likely one that has just passed.
 */
private fun dayOf(year: String, month: Int, day: Int, today: Long): Long? {
    if (month !in 1..12 || day !in 1..31) return null
    if (year.isNotEmpty()) return exactDay(year.toInt(), month, day)?.takeIf { it >= today }
    val thisYear = yearOf(today)
    return (thisYear..thisYear + 1).firstNotNullOfOrNull { exactDay(it, month, day)?.takeIf { found -> found >= today } }
        ?.takeIf { it - today < 270 }
}

private fun exactDay(year: Int, month: Int, day: Int): Long? {
    val length = when (month) {
        2 -> if (year % 4 == 0 && (year % 100 != 0 || year % 400 == 0)) 29 else 28
        4, 6, 9, 11 -> 30
        else -> 31
    }
    if (day > length) return null
    // Howard Hinnant's days_from_civil, for years after 1970.
    val y = (if (month <= 2) year - 1 else year).toLong()
    val era = y / 400
    val yoe = y - era * 400
    val doy = (153 * (if (month > 2) month - 3 else month + 9) + 2) / 5 + day - 1
    return era * 146_097 + yoe * 365 + yoe / 4 - yoe / 100 + doy - 719_468
}

private fun yearOf(day: Long): Int {
    var year = 1970 + (day / 366).toInt()
    while (exactDay(year + 1, 1, 1)!! <= day) year++
    return year
}

// 1 January 1970 was a Thursday; Monday is 0.
private fun weekdayOf(day: Long): Int = ((day % 7 + 7 + 3) % 7).toInt()
