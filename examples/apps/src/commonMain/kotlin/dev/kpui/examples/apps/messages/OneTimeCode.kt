package dev.kpui.examples.apps.messages

/**
 * The one-time code in a message (S1), as Google's Messages offers to copy it: the digits of
 * "Your verification code is 481 516" or "G-482913 is your Google code", without the spaces
 * and dashes that group them; null where the message holds none.
 *
 * A code is 4 to 8 digits, written in one piece or in groups of the same length ("123 456",
 * "12-34-56"), near a word that names it: code, PIN, TAN, OTP, password, verification and
 * their German forms (Bestätigungscode, Einmalpasswort, mTAN...). Where several numbers stand
 * near such a word, the nearest one is the code. Numbers that only look like one are left
 * out by what stands around them: phone numbers (a `+`, or groups too long together), dates
 * and times (dots, slashes, colons), amounts (a currency or decimals beside them), a year that
 * the word does not name directly, and numbers inside words or references (`#123456`,
 * `AT61 1904`, `5000MB`).
 */
fun oneTimeCode(text: String): String? {
    val keywords = keywordsIn(text)
    if (keywords.isEmpty()) return null
    var best: String? = null
    var bestGap = Int.MAX_VALUE
    var i = 0
    while (i < text.length) {
        if (!text[i].isAsciiDigit() || (i > 0 && text[i - 1].isAsciiDigit())) {
            i++
            continue
        }
        // A run of digit groups, each joined to the next by one space or dash.
        val start = i
        val groups = ArrayList<Int>(4)
        val digits = StringBuilder()
        var end = i
        while (true) {
            var j = end
            while (j < text.length && text[j].isAsciiDigit()) digits.append(text[j++])
            groups += j - end
            end = j
            if (end + 1 < text.length && text[end] in JOINERS && text[end + 1].isAsciiDigit()) end++ else break
        }
        i = end
        if (!looksLikeCode(text, start, end, groups)) continue
        for ((from, to) in keywords) {
            val gap = if (start >= to) start - to else if (from >= end) from - end else 0
            if (gap > MAX_GAP || gap >= bestGap) continue
            // A year is a code only right after the word that names it: "Code: 2024".
            val year = digits.length == 4 && (digits.startsWith("19") || digits.startsWith("20"))
            if (year) {
                if (start < to || text.substring(to, start).any { it !in " :-\"'„“”=" } || start - to > 3) continue
            }
            best = digits.toString()
            bestGap = gap
        }
    }
    return best
}

/** Whether the digits at [start] until [end], in [groups] of these lengths, can be a code by their shape and neighbours. */
private fun looksLikeCode(text: String, start: Int, end: Int, groups: List<Int>): Boolean {
    val total = groups.sum()
    if (total !in 4..8) return false
    // Groups only of one length, as codes are printed: "123 456", "1234-5678", "12 34 56".
    if (groups.size > 1 && (groups.any { it != groups[0] } || groups[0] !in 2..4)) return false
    val before = text.getOrNull(start - 1)
    if (before != null) {
        // "G-482913": a single letter and a dash before the digits are the code's prefix.
        val prefix = before == '-' && text.getOrNull(start - 2)?.isLetter() == true &&
            text.getOrNull(start - 3)?.isLetterOrDigit() != true
        if (!prefix && (before.isLetterOrDigit() || before in NOT_BEFORE)) return false
    }
    val after = text.getOrNull(end)
    if (after != null) {
        if (after.isLetterOrDigit() || after in NOT_AFTER) return false
        // A dot or comma ends a sentence, unless more digits follow: "1.250", "21.12.".
        if ((after == '.' || after == ',' || after == ':') && text.getOrNull(end + 1)?.isAsciiDigit() == true) return false
    }
    // An amount or a quantity ("EUR 1234", "1234 Euro", "5000 MB"), or a number that its word
    // calls something else ("Tel. 0800 1234", "Kundennummer 12345678").
    val named = wordBefore(text, start)
    if (named in UNITS || named in NOT_CODES || named.endsWith("nummer") || named.endsWith("number")) return false
    return wordAfter(text, end) !in UNITS
}

/** The spans of the words in [text] that name a code. */
private fun keywordsIn(text: String): List<Pair<Int, Int>> {
    val found = ArrayList<Pair<Int, Int>>()
    var i = 0
    while (i < text.length) {
        if (!text[i].isLetter()) {
            i++
            continue
        }
        val start = i
        while (i < text.length && text[i].isLetter()) i++
        if (isKeyword(text.substring(start, i).lowercase())) found += start to i
    }
    return found
}

private fun isKeyword(word: String): Boolean = when {
    word in KEYWORDS -> true
    word in NOT_KEYWORDS -> false
    word.endsWith("code") || word.endsWith("codes") -> true
    word.endsWith("passwort") || word.endsWith("password") || word.endsWith("kennwort") -> true
    word.startsWith("einmal") && (word.endsWith("pin") || word.endsWith("tan")) -> true
    word.startsWith("verif") || word.startsWith("authenti") -> true
    else -> false
}

private fun wordBefore(text: String, start: Int): String {
    var end = start
    while (end > 0 && text[end - 1] in " .:") end--
    var from = end
    while (from > 0 && (text[from - 1].isLetter() || text[from - 1] in CURRENCIES)) from--
    return text.substring(from, end).lowercase()
}

private fun wordAfter(text: String, end: Int): String {
    var from = end
    while (from < text.length && text[from] == ' ') from++
    var to = from
    while (to < text.length && (text[to].isLetter() || text[to] in CURRENCIES)) to++
    return text.substring(from, to).lowercase()
}

private fun Char.isAsciiDigit() = this in '0'..'9'

/** How far from the word that names it a code may stand, in characters. */
private const val MAX_GAP = 120

/** What joins the groups of a code: a space, a no-break space or a dash. */
private const val JOINERS = "  -"

/** Before a number, these make it something else: a phone number, a date, an amount, a reference. */
private const val NOT_BEFORE = "+./:,#€$£%=_@"

/** After a number, these make it something else: a time, a date, a percentage, an amount. */
private const val NOT_AFTER = "/€$£%_@+"

private const val CURRENCIES = "€$£"

private val KEYWORDS = setOf("code", "codes", "pin", "tan", "mtan", "smstan", "pushtan", "otp", "passcode", "kennwort", "password", "passwort")

private val NOT_KEYWORDS = setOf("barcode", "postcode", "zipcode", "decode", "encode", "unicode", "qrcode", "dresscode", "sourcecode", "quellcode")

/** Words before a number that say what it is when it is not a code. */
private val NOT_CODES = setOf("tel", "telefon", "phone", "fax", "nr", "no", "order", "iban", "blz", "konto", "rechnung", "invoice", "ref")

private val UNITS = setOf(
    "€", "$", "£", "eur", "euro", "euros", "usd", "chf", "gbp", "dollar", "dollars", "cent", "ct",
    "prozent", "percent", "uhr", "kb", "mb", "gb", "km", "kg", "punkte", "points", "stück",
)
