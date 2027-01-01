package dev.kpui.examples.apps.phone

import dev.kpui.Entity
import dev.kpui.PermissionRequest
import dev.kpui.SettingsStore
import dev.kpui.examples.apps.PlatformAsker
import dev.kpui.examples.apps.contacts.Contact
import dev.kpui.examples.apps.contacts.ContactsModel
import dev.kpui.examples.apps.contacts.PhoneNumber
import dev.kpui.examples.apps.contacts.PhoneNumbers
import dev.kpui.examples.apps.messages.Sim
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay

/**
 * What the phone app needs from the platform to dial (APPS-ROADMAP.md, T1). Android places
 * calls and plays the keys' tones; the desktop, the tests and the screenshots use [SampleLine].
 */
interface PhoneLine {
    /**
     * Calls [number]. [mayCall] says whether the app may place the call itself (Android's
     * `CALL_PHONE`); where not, the platform's own dialer opens with the number, and the user
     * places it there. Emergency numbers come with [mayCall] `false`, without asking first: the
     * line places them the way the platform allows ([isEmergency]).
     */
    fun call(number: String, mayCall: Boolean)

    /**
     * The SIMs the phone can call with (T6), in the order of their slots; [Sim.default] marks
     * the one the phone's settings call with when nobody chose. Fewer than two leave no choice.
     */
    fun sims(): List<Sim> = emptyList()

    /** Calls [number] as [call] does, with the SIM whose [Sim.id] is [sim] where it is not `null`. */
    fun call(number: String, mayCall: Boolean, sim: Int?) = call(number, mayCall)

    /** Whether the network told the phone a mailbox to call (T6). */
    val hasVoicemail: Boolean get() = false

    /** Calls the mailbox of the network, of SIM [sim] where the phone has several. */
    fun callVoicemail(mayCall: Boolean, sim: Int?) {}

    /** Whether [number] is an emergency number where the phone is. */
    fun isEmergency(number: String): Boolean = PhoneNumbers.digits(number) in PhoneNumbers.emergency

    /** [typed] as the phone's country writes it while it is still being typed. */
    fun formatTyping(typed: String): String = typed

    /** The tone of a key of the dial pad, as the phone's settings want it; the view plays its tick. */
    fun keyFeedback(key: Char) {}

    /** Opens a text message to [number] in the phone's messages app, until kpui's writes (S3). */
    fun message(number: String) {}
}

/** A call a [SampleLine] was asked to place, with the SIM asked for where the phone has several. */
data class PlacedCall(val number: String, val mayCall: Boolean, val sim: Int? = null)

/** A made-up line for the desktop and the tests: it notes the calls and formats German numbers. */
class SampleLine : PhoneLine {
    /** The calls placed, oldest first. */
    val calls = ArrayList<PlacedCall>()

    /** The numbers a message was started to, oldest first. */
    val messages = ArrayList<String>()

    override fun message(number: String) {
        messages += number
    }

    /** The SIMs of the made-up phone: none, so that nothing asks which one. */
    var simCards: List<Sim> = emptyList()

    /** The mailbox of the made-up network, or `null` for a SIM that knows none. */
    var voicemail: String? = "+49 151 3311"

    override fun call(number: String, mayCall: Boolean) {
        calls += PlacedCall(number, mayCall)
    }

    override fun sims(): List<Sim> = simCards

    override fun call(number: String, mayCall: Boolean, sim: Int?) {
        calls += PlacedCall(number, mayCall, sim)
    }

    override val hasVoicemail: Boolean get() = voicemail != null

    override fun callVoicemail(mayCall: Boolean, sim: Int?) {
        voicemail?.let { calls += PlacedCall(it, mayCall, sim) }
    }

    // Enough of Germany's numbering plan for the made-up contacts: the area or mobile code,
    // then the rest. Android formats with the system's plans instead.
    override fun formatTyping(typed: String): String {
        if (typed.any { it == '*' || it == '#' }) return typed
        val (prefix, national) = when {
            typed.startsWith("+49") -> "+49 " to typed.substring(3)
            typed.startsWith("0") && !typed.startsWith("00") -> "0" to typed.substring(1)
            else -> return typed
        }
        val code = when {
            national.length < 3 -> return (prefix + national).trimEnd()
            national[0] == '1' -> 3
            national.take(2) in setOf("30", "40", "69", "89") -> 2
            else -> 3
        }
        val rest = national.substring(minOf(code, national.length))
        return prefix + national.take(code) + if (rest.isEmpty()) "" else " $rest"
    }
}

/**
 * The digit of a phone key for each letter, as printed under the keys (`2` ABC … `9` WXYZ), for
 * T9 matching. Letters with accents count as the plain letter.
 */
object T9 {
    private const val keys = "22233344455566677778889999"

    // The accented letters of the European languages the phone is used in.
    private val plain = mapOf(
        'ä' to 'a', 'á' to 'a', 'à' to 'a', 'â' to 'a', 'ã' to 'a', 'å' to 'a', 'ç' to 'c', 'č' to 'c',
        'ć' to 'c', 'é' to 'e', 'è' to 'e', 'ê' to 'e', 'ë' to 'e', 'í' to 'i', 'ì' to 'i', 'î' to 'i',
        'ï' to 'i', 'ł' to 'l', 'ñ' to 'n', 'ö' to 'o', 'ó' to 'o', 'ò' to 'o', 'ô' to 'o', 'õ' to 'o',
        'ø' to 'o', 'ß' to 's', 'š' to 's', 'ü' to 'u', 'ú' to 'u', 'ù' to 'u', 'û' to 'u', 'ý' to 'y',
        'ž' to 'z',
    )

    /** The letters printed under [digit]'s key, or `""`. */
    fun letters(digit: Char): String = when (digit) {
        '2' -> "ABC"; '3' -> "DEF"; '4' -> "GHI"; '5' -> "JKL"
        '6' -> "MNO"; '7' -> "PQRS"; '8' -> "TUV"; '9' -> "WXYZ"
        '0' -> "+"
        else -> ""
    }

    /** [word] as the keys that type it: `"Anna"` is `"2662"`. Digits stay; other signs go. */
    fun keysOf(word: String): String {
        val out = StringBuilder(word.length)
        for (c in word.lowercase()) {
            val letter = plain[c] ?: c
            when (letter) {
                in 'a'..'z' -> out.append(keys[letter - 'a'])
                in '0'..'9' -> out.append(letter)
            }
        }
        return out.toString()
    }
}

/**
 * Whether the keys [typed] spell the start of a word of this contact's name (`"2662"` finds
 * "Anna Berg"), or, with two keys or more, the start of its initials (`"22"` finds her too).
 */
fun Contact.t9(typed: String): Boolean {
    if (typed.isEmpty() || typed.any { it !in '0'..'9' }) return false
    val words = name.split(' ', '-').map(T9::keysOf).filter { it.isNotEmpty() }
    if (words.any { it.startsWith(typed) }) return true
    return typed.length >= 2 && words.joinToString("") { it.take(1) }.startsWith(typed)
}

/** A contact the dial pad suggests for what was typed, with the number a tap takes. */
data class DialSuggestion(val contact: Contact, val number: PhoneNumber)

/**
 * The contacts that match [typed] on the dial pad: those whose number contains it, then those
 * whose name it spells (T9), each number once, at most [limit].
 */
fun dialSuggestions(contacts: List<Contact>, typed: String, limit: Int = 30): List<DialSuggestion> {
    if (typed.isEmpty()) return emptyList()
    val out = ArrayList<DialSuggestion>()
    val seen = HashSet<Pair<Long, String>>()
    fun add(contact: Contact, number: PhoneNumber) {
        if (out.size < limit && seen.add(contact.id to number.number)) out += DialSuggestion(contact, number)
    }
    for (contact in contacts) {
        for (number in contact.numbers) if (PhoneNumbers.contains(number.number, typed)) add(contact, number)
    }
    for (contact in contacts) {
        val first = contact.numbers.firstOrNull() ?: continue
        if (contact.t9(typed)) add(contact, first)
    }
    return out
}

/**
 * The dial pad (T1): what was typed, the contacts it matches, and placing the call. A key acts
 * when it goes down, as on a phone; holding `0` types `+`, holding the backspace clears all.
 */
class DialModel(
    private val line: PhoneLine,
    private val contacts: ContactsModel,
    private val asker: PlatformAsker,
    /** Where the SIM chosen for a number is kept (T6). */
    private val settings: SettingsStore = SettingsStore.inMemory(),
) : Entity() {
    /** The digits and signs typed, without the formatting. */
    var typed: String by state("")
        private set

    /** The number called last, which the call button brings back when nothing is typed. */
    var lastCalled: String? by state(null)
        private set

    private var holding: Job? = null

    /** The SIMs the phone can call with; a choice is offered from two on. */
    var sims: List<Sim> by state(emptyList())
        private set

    // The SIM picked on the pad for the next call, until that call is placed.
    private var picked: Int? by state(null)

    /** Where the pad says that something did not work; the phone app shows it for a few seconds. */
    var onSay: (String) -> Unit = {}

    init {
        refreshSims()
    }

    /** Reads the phone's SIMs again: when the app starts and each time it comes to the front. */
    fun refreshSims() {
        sims = line.sims()
        if (sims.none { it.id == picked }) picked = null
    }

    /**
     * The SIM a call to [number] goes with, `null` where the phone has no choice: the one picked
     * on the pad for this call, else the one this number was called with after a choice, else
     * the phone's default, else the first.
     */
    fun simFor(number: String = typed): Sim? {
        if (sims.size < 2) return null
        sims.firstOrNull { it.id == picked }?.let { return it }
        remembered(number)?.let { id -> sims.firstOrNull { it.id == id }?.let { return it } }
        return sims.firstOrNull { it.default } ?: sims.first()
    }

    /** Takes the next SIM for the call that is being typed; the number keeps it once it is called. */
    fun nextSim() {
        val now = simFor() ?: return
        picked = sims[(sims.indexOf(now) + 1) % sims.size].id
    }

    // "number<tab>sim id" per line, the latest choice first; numbers match in any of their forms.
    private fun remembered(number: String): Int? {
        if (number.isBlank()) return null
        for (line in settings.lines(SIMS)) {
            val at = line.lastIndexOf('\t')
            if (at > 0 && PhoneNumbers.sameAnywhere(line.substring(0, at), number)) return line.substring(at + 1).toIntOrNull()
        }
        return null
    }

    private fun remember(number: String, sim: Int) {
        val others = settings.lines(SIMS).filter { line ->
            val at = line.lastIndexOf('\t')
            at > 0 && !PhoneNumbers.sameAnywhere(line.substring(0, at), number)
        }
        settings.setLines(SIMS, (listOf("$number\t$sim") + others).take(REMEMBERED))
    }

    /**
     * Calls the network's mailbox, as holding `1` does. A SIM that knows no mailbox number says
     * so instead of doing nothing.
     */
    fun callVoicemail() {
        if (!line.hasVoicemail) {
            onSay("Your SIM has no mailbox number. Your network operator can tell you which number to call.")
            return
        }
        val sim = simFor("")?.id
        picked = null
        launch {
            val answer = asker.ask(PermissionRequest(listOf(PhonePermissions.CallPhone)))
            line.callVoicemail(answer.allGranted, sim)
        }
    }

    /** [typed] as the phone's country writes it. */
    val shown: String get() = line.formatTyping(typed)

    /** The contacts [typed] matches, once the app may read them. */
    val suggestions: List<DialSuggestion> get() = dialSuggestions(contacts.contacts, typed)

    /** A key went down: `0`–`9`, `*` or `#`. */
    fun press(key: Char) {
        require(key in '0'..'9' || key == '*' || key == '#') { "Not a key of the dial pad: $key" }
        typed += key
        line.keyFeedback(key)
        if (key == '0') hold { if (typed.endsWith('0')) typed = typed.dropLast(1) + '+' }
        // Held as the first key, `1` calls the mailbox, as on every phone.
        if (key == '1' && typed == "1") hold {
            if (typed == "1") {
                typed = ""
                callVoicemail()
            }
        }
    }

    /** The backspace went down: removes the last sign, and all of them when held. */
    fun backspace() {
        if (typed.isEmpty()) return
        typed = typed.dropLast(1)
        hold { typed = "" }
    }

    /** The finger left the key: a hold that has not acted yet does not. */
    fun lift() {
        holding?.cancel()
        holding = null
    }

    /** Puts [number] into the field, as another app's "dial this" does: the user calls it. */
    fun enter(number: String) {
        typed = number.filter { it in '0'..'9' || it == '*' || it == '#' || it == '+' }
    }

    /** Takes [suggestion]'s number into the field, to call it or change it. */
    fun pick(suggestion: DialSuggestion) {
        typed = PhoneNumbers.digits(suggestion.number.number)
    }

    /**
     * Calls [number], what was typed by default. With nothing typed, brings back the number
     * called last instead, as phones do. The app asks for `CALL_PHONE` the first time; refused,
     * the platform's dialer places the call. Emergency numbers are never held up by asking.
     */
    fun call(number: String = typed) {
        val dialed = number.trim()
        if (dialed.isEmpty()) {
            lastCalled?.let { typed = it }
            return
        }
        lastCalled = dialed
        // A SIM picked on the pad stays this number's from now on: "per contact".
        val sim = simFor(dialed)?.id
        if (sim != null && sim == picked) remember(dialed, sim)
        picked = null
        if (dialed == typed) typed = ""
        if (line.isEmergency(dialed)) {
            line.call(dialed, mayCall = false, sim = sim)
            return
        }
        launch {
            val answer = asker.ask(PermissionRequest(listOf(PhonePermissions.CallPhone)))
            line.call(dialed, mayCall = answer.allGranted, sim = sim)
        }
    }

    private fun hold(action: () -> Unit) {
        holding?.cancel()
        holding = launch {
            delay(HOLD_MILLIS)
            holding = null
            action()
        }
    }

    private companion object {
        const val HOLD_MILLIS = 500L
        const val SIMS = "sims-of-numbers"
        const val REMEMBERED = 300
    }
}
