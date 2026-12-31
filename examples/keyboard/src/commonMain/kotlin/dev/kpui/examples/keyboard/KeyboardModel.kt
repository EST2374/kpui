package dev.kpui.examples.keyboard

import dev.kpui.Entity
import dev.kpui.Graphemes
import dev.kpui.SettingsStore
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlin.math.abs
import kotlin.math.hypot

/**
 * The field the keyboard types into, as the app describes it (Android's `EditorInfo`), and
 * what it writes there through. Android's `InputConnection` is one; tests use a fake.
 */
interface TextTarget {
    /** Shows [text] as the word being typed, replacing the last one shown; `""` removes it. */
    fun compose(text: String)

    /** Keeps the word being typed as it is. */
    fun finishComposing()

    /** Writes [text] at the caret, in place of a selection. */
    fun commit(text: String)

    /** Deletes [count] characters (code points) before the caret, or the selection if there is one. */
    fun deleteBefore(count: Int)

    /** Up to [length] characters before the caret. */
    fun textBefore(length: Int): String

    /** Up to [length] characters after the caret, or after the selection. */
    fun textAfter(length: Int): String = ""

    /**
     * Makes [word], which is in the field already and ends at the caret, the word being typed
     * again, so that [compose] replaces it. `false`, with nothing changed, where the field does
     * not say where its caret is, or where that is not the end of [word] ([endsWordAt]).
     */
    fun takeUp(word: String): Boolean = false

    /** Moves the caret [steps] characters, to the right when positive. */
    fun moveCaret(steps: Int)

    /**
     * Moves the caret [steps] lines, down when positive. At the first and at the last line it
     * stays in the field: an arrow key there would leave for the next view.
     */
    fun moveCaretLines(steps: Int) {}

    /** Whether the field wants a capital at the caret now (a sentence's start). */
    fun capitalHere(): Boolean

    /**
     * Does what the action key says: sends, searches, goes to the next field; [ActionKey.Enter]
     * is a new line, or the Enter key where the field has only one.
     */
    fun perform(action: ActionKey)

    /** The tick of a key, as strong as [tick] and as the phone's settings allow (K4's haptics). */
    fun keyFeedback(tick: KeyTick) {}

    /** The [sound] of a key, as loud as the phone's settings make it; none while the phone is silent. */
    fun keySound(sound: KeySound) {}

    /** The lighter tick of the caret going one place under the space bar's finger. */
    fun caretFeedback() {}

    /** The text copied last, in any app, where that was a moment ago; `null` where there is none. */
    fun copied(): Copied? = null

    /** Opens the keyboard's settings: its height and the words it learned (the key among the last signs). */
    fun openSettings() {}

    /** Presses [key] as a hardware keyboard would, with Ctrl held when [control]. */
    fun press(key: EditKey, control: Boolean = false) {}

    /** Ctrl and [letter] together, as a hardware keyboard sends a shortcut (Ctrl+S). */
    fun pressWithControl(letter: Char) {}
}

/** What kind of text a field takes; each kind gets its own keys. */
enum class FieldKind { Text, Number, Phone, Email, Url, Password, Code }

/** What the action key does and says, from the field's `imeOptions`. */
enum class ActionKey(val label: String) {
    Enter("⏎"),
    Send("Send"),
    Search("Search"),
    Go("Go"),
    Next("Next"),
    Previous("Back"),
    Done("Done"),
}

/** Which capitals the field wants by itself. */
enum class Capitals { None, Sentences, Words, All }

/** What a field lets the keyboard do with words. */
enum class FieldWords {
    /** Nothing: a user name, a filter, a page that wants none. */
    None,

    /**
     * Words are offered above the keys and can be drawn, but what was typed stays as it is, and
     * nothing is learned from it.
     */
    Offered,

    /** Words are offered, and a space puts a mistyped one right. */
    Corrected,
}

/**
 * A field as the keyboard sees it. [learns] is false for passwords and for fields that say
 * `IME_FLAG_NO_PERSONALIZED_LEARNING`: the keyboard then remembers nothing typed there.
 */
data class KeyboardField(
    val kind: FieldKind = FieldKind.Text,
    val action: ActionKey = ActionKey.Enter,
    val capitals: Capitals = Capitals.Sentences,
    val learns: Boolean = true,
    val words: FieldWords = FieldWords.Corrected,
) {
    /** Whether the code row shows above the keys, in the suggestions' place. */
    val codeKeys: Boolean get() = kind == FieldKind.Code

    /** Whether letters are composed into words (later: suggested and corrected). */
    val composes: Boolean get() = kind == FieldKind.Text || kind == FieldKind.Email || kind == FieldKind.Url

    /** Whether words are offered above the keys: in text, not in addresses or passwords. */
    val offers: Boolean get() = kind == FieldKind.Text && words != FieldWords.None

    /** Whether the keyboard may change by itself what was typed. */
    val corrects: Boolean get() = kind == FieldKind.Text && words == FieldWords.Corrected

    /** Whether what the user writes is learned here, and what they wrote after the same word before is offered. */
    val remembers: Boolean get() = learns && corrects
}

/**
 * What a text field of Android's [inputType] wants of words; [searches] says that its action key
 * searches. A field can say no with `NO_SUGGESTIONS`. Gemini's says that and asks for
 * corrections in the same breath, as nobody does who wants to be left alone: it gets both. In a
 * web page the two together mean something else, `autocomplete="off"`, and there the no counts.
 * A search says no because it has suggestions of its own (Google's app, and its page). Words are of
 * use there as well, but what is looked for may be no word at all, so it stays as typed.
 */
fun fieldWords(inputType: Int, searches: Boolean): FieldWords {
    val variation = inputType and 0xff0
    if (variation == VARIATION_FILTER || variation == VARIATION_PERSON_NAME) return FieldWords.None
    if (inputType and FLAG_NO_SUGGESTIONS == 0) return FieldWords.Corrected
    if (variation != VARIATION_WEB_EDIT_TEXT && inputType and FLAG_AUTO_CORRECT != 0) return FieldWords.Corrected
    return if (searches) FieldWords.Offered else FieldWords.None
}

// `android.text.InputType`, which common code cannot name.
private const val VARIATION_PERSON_NAME = 0x60
private const val VARIATION_WEB_EDIT_TEXT = 0xa0
private const val VARIATION_FILTER = 0xb0
private const val FLAG_AUTO_CORRECT = 0x8000
private const val FLAG_NO_SUGGESTIONS = 0x80000

/** How strongly a key ticks under the finger. */
enum class KeyTick { Off, Light, Normal, Strong }

/** What a key sounds like: the space bar, the backspace and Enter are told apart by ear. */
enum class KeySound { Key, Space, Delete, Enter }

/** The state of the shift key. */
enum class ShiftState { Off, Once, Locked }

/**
 * A word offered above the keys. [corrects] marks the one a space puts in place of the typed
 * word; [typed] the typed word itself, offered to keep it.
 */
data class Suggestion(val word: String, val corrects: Boolean = false, val typed: Boolean = false)

/**
 * What the user copied [ageMillis] ago, to be pasted. [secret] text (a password) is written, but
 * not shown. [id] tells one copy from the next, of the same text as well.
 */
class Copied(val text: String, val id: Long, val ageMillis: Long, val secret: Boolean = false) {
    companion object {
        /** How long after it was copied it is offered: long enough to find the field it is for. */
        const val OFFERED_MILLIS = 180_000L
    }
}

/** The skin tones a long press on [emoji] offers: itself first, then light to dark. */
data class EmojiTones(val emoji: Emoji, val choices: List<String>)

/**
 * The alternates of a long-pressed key, a letter's accents, with the one the finger is on.
 * The last, hinted on the key, is chosen while the finger has not moved.
 */
data class Alternates(val pointer: Int, val key: Key, val choices: List<String>, val chosen: Int) {
    /** How wide an alternate is and how far the finger moves from one to the next, in logical pixels. */
    companion object {
        const val WIDTH = 36f
    }
}

/**
 * The soft keyboard (APPS-ROADMAP.md, W10): what each key does when a finger goes down, moves
 * and lifts. Letters are written as the finger comes down (K15: within the frame the touch came
 * in); a long press on a key with alternates then offers them, and the one chosen replaces the
 * letter. Words are composed while typed ([TextTarget.compose]) and kept with a space or a
 * sign, so that suggestions can work on them later.
 *
 * The space bar is the caret's as well: slid along, or held, it moves the caret under the
 * finger, by characters and by lines ([caretMode]).
 *
 * Slid to the left, the backspace takes a word for every bit of the way, and gives them back as
 * the finger returns ([wiping]).
 *
 * A word can also be drawn in one stroke over its letters ([swipes]): the letter the finger came
 * down on is written as any, and as the finger lifts the word takes its place.
 *
 * Fingers are told apart by the host's pointer id, so the next key may go down before the last
 * is up.
 */
class KeyboardModel(
    private val settings: SettingsStore = SettingsStore.inMemory(),
    private val loadWords: (KeyboardLanguage) -> WordList? = { null },
    private val background: CoroutineDispatcher = Dispatchers.Default,
    private val loadEmoji: () -> EmojiList? = { null },
    private val phoneLanguage: KeyboardLanguage = KeyboardLanguage.German,
) : Entity() {
    /**
     * Where text goes; set by the host for each field ([start]). The keyboard remembers what it
     * wrote before the caret there, and asks the field only where it lost track.
     */
    var target: TextTarget? = null
        private set

    private var remembered: RememberedField? = null

    /** How many keys went down while there was no field to write to: they are lost, and none should be. */
    var keysWithoutField: Int = 0
        private set

    // When the last key came down: after a while without one, the field is asked again.
    private var lastDownAt = 0L

    /** The field the keyboard types into. */
    var field: KeyboardField by state(KeyboardField())
        private set

    /** The layer shown. */
    var layer: Layer by state(Layer.Letters)
        private set

    /** The shift key's state. */
    var shift: ShiftState by state(ShiftState.Off)
        private set

    private var languageName: String by saved(LANGUAGE, phoneLanguage.name, settings)

    /**
     * The language of the letters and the words, chosen in the keyboard's settings; until then
     * the phone's own, as the host says it.
     */
    var language: KeyboardLanguage
        get() = KeyboardLanguage.entries.firstOrNull { it.name == languageName } ?: KeyboardLanguage.German
        set(value) {
            if (value == language) return
            languageName = value.name
            loadLanguages()
            suggest()
        }

    private var otherToo: String by saved(BOTH_LANGUAGES, "", settings)

    /**
     * Whether words of the other language are words here too, whatever the letters' language:
     * they are not corrected into others, and where the last words were the other language's its
     * words are the ones offered. Until it is chosen, on for everyone but who has both the phone
     * and the keyboard in English, and may well know no other language.
     */
    var bothLanguages: Boolean
        get() = otherToo.toBooleanStrictOrNull() ?: (language != KeyboardLanguage.English || phoneLanguage != KeyboardLanguage.English)
        set(value) {
            otherToo = value.toString()
            loadLanguages()
            suggest()
        }

    /** The language whose words count beside those of the [language], or `null`. */
    private val otherLanguage: KeyboardLanguage?
        get() = if (bothLanguages) KeyboardLanguage.entries.first { it != language } else null

    /** The shape and the colour of the keys. */
    val look: KeyboardLook = KeyboardLook(settings)

    /** How tall a row of keys is, in logical pixels; changed in the keyboard's settings. */
    var rowHeight: Float by saved(ROW_HEIGHT, 50f, settings)

    /**
     * Whether a space puts the best correction in place of a mistyped word. Off, corrections
     * are still offered above the keys, and nothing is changed by itself.
     */
    var autoCorrect: Boolean by saved(AUTO_CORRECT, true, settings)

    /**
     * Whether the keyboard learns from the user's own slips: the words put right by hand
     * ([ownSlips]), and where the thumbs land on the keys ([thumbPlaces]).
     */
    var learnsSlips: Boolean by saved(LEARN_SLIPS, true, settings)

    /** Whether a second space right after a word's makes a point and a space of the two. */
    var pointAfterSpaces: Boolean by saved(POINT_AFTER_SPACES, true, settings)

    /** Whether a finger that goes on over the letters without lifting writes a word. */
    var swipes: Boolean by saved(SWIPES, true, settings)

    /** Whether what was just copied is offered above the keys, to be pasted with a tap ([copied]). */
    var offersCopied: Boolean by saved(OFFERS_COPIED, true, settings)

    private var emojiForWords: Boolean by saved(OFFERS_EMOJI, true, settings)

    /** Whether a word that stands for a picture is offered it above the keys ([emojiOffered]). */
    var offersEmoji: Boolean
        get() = emojiForWords
        set(value) {
            emojiForWords = value
            suggest()
        }

    /** Whether the letters have the digits in a row above them; without it they are a long press on the first row. */
    var numberRow: Boolean by saved(NUMBER_ROW, true, settings)

    // Before there were strengths there was a switch: who turned it off keeps it so.
    private val ticked: Boolean by saved(KEY_TICKS, true, settings)
    private var tickName: String by saved(KEY_TICK, "", settings)

    /** How strongly a key ticks under the finger ([TextTarget.keyFeedback]). */
    var keyTick: KeyTick
        get() = KeyTick.entries.firstOrNull { it.name == tickName } ?: if (ticked) KeyTick.Normal else KeyTick.Off
        set(value) {
            tickName = value.name
        }

    private val ticks: Boolean get() = keyTick != KeyTick.Off

    /** Whether a key is heard as well ([TextTarget.keySound]); off until the user asks for it. */
    var keySounds: Boolean by saved(KEY_SOUNDS, false, settings)

    /** A key answers the finger: it ticks and sounds, each as the user has it. */
    private fun answer(target: TextTarget, sound: KeySound = KeySound.Key) {
        if (ticks) target.keyFeedback(keyTick)
        if (keySounds) target.keySound(sound)
    }

    // The phone's screen in logical pixels as it is held now; 0 while the host has not said.
    private var screenWidth: Float by state(0f)
    private var screenHeight: Float by state(0f)

    /** The host says how large the phone's screen is, as it is held now, in logical pixels. */
    fun screen(width: Float, height: Float) {
        if (width == screenWidth && height == screenHeight) return
        screenWidth = width
        screenHeight = height
    }

    /**
     * Whether the phone is held sideways and its screen is low: the keyboard then goes without
     * the row of digits (they are a long press on the first row) and has lower keys.
     */
    val low: Boolean get() = screenHeight > 0f && screenHeight < LOW && screenWidth > screenHeight

    /**
     * How tall the keys' caps are now, with [others] logical pixels of the keyboard's height
     * that are no keys and [gap] between two rows: [rowHeight], or less where the keyboard
     * would leave the app under it too little of the screen.
     */
    fun capHeight(others: Float, gap: Float): Float {
        if (screenHeight <= 0f) return rowHeight
        val letters = keyRows(Layer.Letters, language, field, numberRow && !low, low).size
        return ((screenHeight * MOST_OF_SCREEN - others) / letters - gap).coerceIn(LOWEST_CAP, rowHeight)
    }

    /** The keys of the layer shown. */
    val rows: Rows get() = keyRows(layer, language, this.field, numberRow && !low, low)

    /** Whether Ctrl of the code row holds for the next key. */
    var control: Boolean by state(false)
        private set

    // What changes with every key is kept apart from the rest: a view that reads only the
    // layer and the shift (the keys themselves) is not drawn again for a finger coming down.
    private val fingers = Apart(emptyMap<Int, Key>())
    private val offered = Apart<Alternates?>(null)
    private val words = Apart(emptyList<Suggestion>())
    private val picture = Apart<Emoji?>(null)
    private val drawing = Apart<Int?>(null)
    private val clip = Apart<Copied?>(null)

    /** The keys fingers hold now, by pointer, for their previews. */
    var held: Map<Int, Key>
        get() = fingers.value
        private set(value) {
            fingers.value = value
        }

    /**
     * What was just copied and can be pasted with a tap ([paste]), or `null`: shown where the
     * words offered are, until something is typed, it was pasted or some minutes are over. It is kept
     * nowhere else.
     */
    var copied: Copied?
        get() = clip.value
        private set(value) {
            forgetCopied?.cancel()
            forgetCopied = null
            if (value !== clip.value) clip.value = value
        }

    private var forgetCopied: Job? = null

    // The copy that was pasted last: whoever pasted it is done with it.
    private var pasted: Long? = null

    /** Whether a field that has no words offered got their row all the same, for [copied]. */
    var pasteRow: Boolean by state(false)
        private set

    /** Whether there is a row above the keys: the words offered, the code keys, or what was copied. */
    val hasStrip: Boolean get() = this.field.offers || this.field.codeKeys || pasteRow

    /** The alternates a long press brought up, or `null`. */
    var alternates: Alternates?
        get() = offered.value
        private set(value) {
            offered.value = value
        }

    /**
     * Whether the space bar's finger moves the caret now, as on a touchpad: after a slide along
     * the bar, or once the bar was held. The other keys step back until it lifts, or until one
     * of them is pressed.
     */
    var caretMode: Boolean by state(false)
        private set

    /**
     * Whether a finger that came down on the backspace is on its way to the left and takes words
     * now. The other keys step back until it lifts, or until one of them is pressed.
     */
    var wiping: Boolean by state(false)
        private set

    /** The pointer of the finger that draws a word over the letters now, or `null`. */
    var swiping: Int?
        get() = drawing.value
        private set(value) {
            if (value != drawing.value) drawing.value = value
        }

    // The way of the finger that came down on a letter last, and of the word it draws.
    private val stroke = Stroke()

    // The word being typed was drawn: what else the stroke may have meant is offered with it.
    private var swiped: List<Suggestion>? = null

    // Words drawn and taken back again: the same stroke drawn once more meant another.
    private var refused: Set<String> = emptySet()

    // When the last letter was typed: who types fast lets a finger slip further than who draws.
    private var lastLetterAt = NEVER

    /** The word being typed, shown underlined in the field. */
    var composing: String = ""
        private set(value) {
            field = value
            swiped = null
            if (value.isEmpty()) {
                taken = false
                untouched = false
                fragment = false
            }
            while (landings.size > value.length) landings.removeAt(landings.lastIndex)
            while (landings.size < value.length) landings.add(null)
        }

    // Where the finger landed for each letter of [composing]; `null` where that is not known.
    private val landings = ArrayList<Landing?>()

    /**
     * The word lists by language: loaded with `loadWords` away from the UI thread the first time
     * a language is typed in (they are large), or set by a test.
     */
    var wordLists: Map<KeyboardLanguage, WordList> by state(emptyMap())

    private val loading = HashSet<KeyboardLanguage>()

    /**
     * The words offered for the one being typed, the best first. Always those of the text as it
     * is: worked out here where a key is still waiting for them ([suggestionsShown]).
     */
    val suggestions: List<Suggestion>
        get() {
            if (suggestDue) suggestNow()
            return suggestionsShown
        }

    /**
     * What the strip above the keys shows, the best in the middle: [suggestions] as they were
     * worked out last, which is a moment after the key that changed them. Read this in a view;
     * [suggestions] would do the work within the key's own frame.
     */
    var suggestionsShown: List<Suggestion>
        get() = words.value
        private set(value) {
            words.value = value
        }

    /**
     * The emoji the word being typed, or the one just written, stands for: "Pizza" and its slice.
     * It takes the last place above the keys, and a tap on it writes it after the word
     * ([pickEmoji]). `null` where there is none.
     */
    var emojiOffered: Emoji?
        get() = picture.value
        private set(value) {
            if (value !== picture.value) picture.value = value
        }

    private var suggestDue = false
    private var suggestJob: Job? = null

    /**
     * The emoji: loaded with `loadEmoji` away from the UI thread when they are first opened, or
     * set by a test.
     */
    var emoji: EmojiList? by state(null)

    private var loadingEmoji = false

    /** The part of the emoji shown ([Layer.Emoji]). */
    var emojiGroup: EmojiGroup by state(EmojiGroup.Smileys)
        private set

    /**
     * What was typed to find an emoji by its name, or `null` when none is searched for. While
     * it is not `null` the letters are up and write here, not into the field.
     */
    var emojiQuery: String? by state(null)
        private set

    /** The skin tones a long press on an emoji brought up, or `null`. */
    var emojiTones: EmojiTones? by state(null)
        private set

    // The emoji used last, the newest first, and the skin tone chosen for each that has them.
    private var recentEmoji: List<String> by state(settings.lines(EMOJI_RECENT))
    private var chosenTones: Map<String, Int> by state(
        settings.lines(EMOJI_TONES).mapNotNull { line ->
            val tab = line.indexOf('\t')
            val tone = if (tab > 0) line.substring(tab + 1).toIntOrNull() else null
            if (tone == null) null else line.substring(0, tab) to tone
        }.toMap(),
    )

    private val learned = LearnedWords(settings)
    private val nextWords = NextWords(settings)
    private val slips = OwnSlips(settings)
    private val frequencies = OwnFrequencies(settings)

    // A list as usual as its words are with the user, of which list and of how many changes to
    // [frequencies] it was made.
    private class Raised(val list: WordList, val of: WordList, val changes: Int)

    private val raised = HashMap<KeyboardLanguage, Raised>()
    private var raising: Job? = null

    /** The words of [language], as usual as they are with the user where that is known. */
    private fun wordsOf(language: KeyboardLanguage): WordList? {
        val list = wordLists[language] ?: return null
        return raised[language]?.takeIf { it.of === list }?.list ?: list
    }

    /** The [language] a text is written in with its [list], and the list of the other one, if that counts too. */
    private class Spoken(val language: KeyboardLanguage, val list: WordList, val other: WordList?) {
        /** How usual [word] is that may be the other language's, or -1. */
        fun elsewhere(word: String): Int = maxOf((other?.usualAs(word) ?: -1) - STRANGE, -1)
    }

    /** What is written up to the caret, without the last [count] characters, and in which language. */
    private fun spoken(count: Int): Spoken? {
        val list = wordsOf(language) ?: return null
        val otherLanguage = otherLanguage
        val other = otherLanguage?.let(::wordsOf) ?: return Spoken(language, list, null)
        val text = target?.textBefore(SPOKEN_LOOKBACK + count)?.dropLast(count).orEmpty()
        return if (leaning(text, list, other) > LEANS) Spoken(otherLanguage, other, list) else Spoken(language, list, other)
    }

    /** The language that is written which has [word], or `null` where none does. */
    private fun listWith(word: String): WordList? =
        listOfNotNull(language, otherLanguage).firstNotNullOfOrNull { language -> wordLists[language]?.takeIf { it.frequency(word) >= 0 } }

    private val thumbs = ThumbPlaces(settings)
    private val layouts = HashMap<KeyboardLanguage, KeyNeighbours>()

    /** The layout's keys and where the user's thumbs hit them, where the keyboard learns that. */
    private val neighbours: KeyNeighbours
        get() = if (learnsSlips) layouts.getOrPut(language) { KeyNeighbours.of(language, thumbs) } else NEIGHBOURS.getValue(language)

    /** Letters as they were typed, and where the finger landed for each. */
    private class Typed(val letters: String, val landings: List<Landing?>)

    // What was typed of this word before the backspace took some of it back: what the word turns
    // out to be was meant by it.
    private var takenBack: Typed? = null

    // What a space corrected last, and into what: learned from once the user went on without
    // taking it back.
    private var corrected: Pair<Typed, String>? = null

    // Whether the letters right before the caret, or before the word being typed, are to be made
    // one word with it: see [joinWord]. And whether the caret was put there, not typed there.
    private var joinDue = false
    private var caretPut = false

    // Whether the word being typed was in the field before, and whether it is still as it was
    // there: then nobody asked for it to be changed, or typed it now.
    private var taken = false
    private var untouched = false

    // Whether the word being typed is the end of one the keyboard could not take up: neither
    // corrected nor learned, since it is no word by itself.
    private var fragment = false

    // The last correction a space made, which a backspace right after takes back.
    private var lastCorrection: Pair<String, String>? = null

    // What the keyboard last wrote by itself, which the next key builds on or takes back.
    private enum class Own {
        None,

        /** The space after a picked suggestion: a sign after it goes before the space. */
        SpaceAfterPick,

        /** The space moved behind a sign: the space bar after it adds no second one. */
        SpaceAfterSign,

        /** The point two spaces made: a backspace gives the two spaces back. */
        PointFromSpaces,
    }

    private var own = Own.None

    // When the space bar that wrote the last plain space came down, for the second one after it.
    private var lastSpaceAt = NEVER

    // A sign was typed in the symbols since they came up: the next space goes back to the letters.
    private var symbolTyped = false

    // A finger on a key: where and when it came down, and what its key did since.
    private class Press(val key: Key, val downX: Float, val downY: Float, val downAt: Long) {
        var job: Job? = null
        var typed = ""

        // Where the finger is now.
        var x = downX
        var y = downY

        // For the space bar once it moves the caret: how far the finger went since the caret's
        // last step, and which edges of the window it rests at (the caret goes on that way).
        var caret = false
        var alongX = 0f
        var alongY = 0f
        var edgeX = 0
        var edgeY = 0

        // For the backspace: what was before the caret as the finger came down (`null` where it
        // took from the search for an emoji), and once it takes words, those it took, in turn.
        var before: String? = null
        var wiped: ArrayList<String>? = null

        // What the key does as it lifts was done already, because another finger came down.
        var settled = false

        // For a letter a word may be drawn from: where the finger landed on it, the shift as it
        // was then, and whether another letter was typed right before it.
        var from: Landing? = null
        var shift = ShiftState.Off
        var autoShift = false
        var hasty = false

        // For a layer key: the layer it left. For it and for the shift key: whether a character
        // was typed while it was held.
        var layerBefore: Layer? = null
        var chorded = false
    }

    private val presses = HashMap<Int, Press>()

    // The shift key's last tap, for a double tap that locks it, and whether shift came by itself.
    private var lastShiftTap = Long.MIN_VALUE
    private var autoShift = false

    // How many keys went down so far, and how many it were at the shift key's last tap: two taps
    // lock it only with no key between them ("A", shift, "B" typed fast are two capitals).
    private var downs = 0L
    private var lastShiftDown = -1L

    /** The keyboard comes up for [field], writing to [target]. */
    fun start(field: KeyboardField, target: TextTarget) {
        learnCorrected()
        takenBack = null
        val kept = RememberedField(target, field.capitals)
        remembered = kept
        this.target = kept
        this.field = field
        cancelAll()
        // Android also starts anew on the same field in the middle of a word, which the field may
        // still hold as being typed. A backspace deletes what is before such a word, and so
        // did nothing.
        kept.finishComposing()
        composing = ""
        lastCorrection = null
        own = Own.None
        lastSpaceAt = NEVER
        refused = emptySet()
        symbolTyped = false
        emojiQuery = null
        emojiTones = null
        noSuggestions()
        if (field.offers) {
            loadLanguages()
            raise(now = true)
        }
        copied = null
        pasteRow = false
        copiedChanged()
        layer = when (field.kind) {
            FieldKind.Number -> Layer.Numbers
            FieldKind.Phone -> Layer.Phone
            else -> Layer.Letters
        }
        shift = ShiftState.Off
        control = false
        updateAutoShift()
        // What the user often begins with stands there before the first letter. A word the cursor is in waits for a key.
        if (field.offers && kept.textBefore(CONTEXT_LOOKBACK).let(::contextOf) == NextWords.START) suggest()
    }

    /** Something was copied while the keyboard is up, or before it came: offers it. */
    fun copiedChanged() {
        if (!offersCopied || field.codeKeys) return
        val now = target?.copied()?.takeIf { it.id != pasted && it.text.isNotBlank() && it.ageMillis in 0 until Copied.OFFERED_MILLIS }
        copied = now
        if (now == null) return
        // The row stays when it is empty again, so that the keys do not jump under the fingers.
        if (!field.offers) pasteRow = true
        forgetCopied = launch {
            delay(Copied.OFFERED_MILLIS - now.ageMillis)
            copied = null
        }
    }

    /** Writes what was [copied] at the caret. */
    fun paste() {
        val text = copied ?: return
        val target = target ?: return
        answer(target)
        pasted = text.id
        copied = null
        endWord()
        own = Own.None
        lastSpaceAt = NEVER
        lastCorrection = null
        takenBack = null
        target.commit(text.text)
        suggest()
        updateAutoShift()
    }

    /** The keyboard went away, or the field lost its focus. */
    fun finish() {
        copied = null
        cancelAll()
        learnCorrected()
        thumbs.save()
        learned.keep()
        frequencies.keep()
        nextWords.keep()
        takenBack = null
        if (composing.isNotEmpty()) target?.finishComposing()
        composing = ""
        emojiQuery = null
        emojiTones = null
        noSuggestions()
        target = null
        remembered = null
    }

    /**
     * The app moved the caret or changed the text by itself (a tap into the field): the word
     * being typed is kept where it is, and the shift follows the new place. [collapsed] says
     * that the caret is one place now and no selection.
     */
    fun selectionMoved(collapsed: Boolean = false) {
        // What is before the caret now is the field's to say.
        remembered?.moved(collapsed)
        // The space bar's own steps, or the backspace's: the new place is looked at once, as the
        // finger lifts.
        if (caretMode || wiping) return
        // The caret the correction's own space moved keeps it; a caret moved elsewhere does not.
        val corrected = lastCorrection
        if (corrected != null && target?.textBefore(corrected.second.length + 1) != corrected.second + " ") lastCorrection = null
        // Elsewhere, nothing before the caret is the keyboard's own any more.
        own = Own.None
        lastSpaceAt = NEVER
        takenBack = null
        refused = emptySet()
        if (composing.isNotEmpty()) {
            target?.finishComposing()
            composing = ""
        }
        // The words offered follow the caret: those for the word it stands behind, or the next
        // word after a word and a space, else none.
        joinDue = collapsed
        caretPut = true
        suggest()
        updateAutoShift()
    }

    /**
     * The field told of a change of its own among the keyboard's (the line Enter began, say),
     * which does not end the word being typed: what is before that word is the field's to say.
     */
    internal fun fieldChanged() {
        remembered?.forget()
    }

    /**
     * A finger [pointer] came down on [key] at [x], [y] (window coordinates) at [timeMillis].
     * [landing] says where in the key that is, for the corrections.
     */
    fun down(pointer: Int, key: Key, x: Float, timeMillis: Long, y: Float = 0f, landing: Landing? = null) {
        val target = target ?: run {
            keysWithoutField++
            return
        }
        downs++
        // Within a run of keys the keyboard knows what it wrote; after a pause the app may
        // have changed its text without moving the caret (a message sent, a number formatted).
        if (abs(timeMillis - lastDownAt) > IDLE_MILLIS) remembered?.forget()
        lastDownAt = timeMillis
        val stale = presses.remove(pointer)
        stale?.job?.cancel()
        if (stale?.caret == true) caretMode = false
        if (stale?.wiped != null) wiping = false
        if (caretMode) {
            // A key under another finger ends the caret's turn and types where the caret is:
            // a thumb that slid along the bar while typing fast must not cost the next letter.
            for (other in presses.values) if (other.caret) {
                other.job?.cancel()
                other.job = null
                other.caret = false
                other.settled = true
            }
            caretMode = false
            updateAutoShift()
        }
        if (emojiTones != null) emojiTones = null
        // A shift held on purpose makes capitals until it lifts; one that is only slow to lift
        // behind its capital does not make a second one ("Ha", not "HA").
        val slow = key.kind == KeyKind.Char && shift == ShiftState.Once &&
            presses.values.any { it.key.kind == KeyKind.Shift && it.chorded && timeMillis - it.downAt < SHIFT_HOLD_MILLIS }
        if (slow) shift = ShiftState.Off
        // Two thumbs overlap when typing fast: the space bar's is often still down as the next
        // letter's lands. What a held key does as it lifts is done now, so that the text keeps
        // the order the fingers came down in ("a b", not "ab ").
        for ((other, held) in presses) {
            settle(other, held)
            // A sign typed while the symbols' key is held: lifting that key brings the letters back.
            if (key.kind == KeyKind.Char) held.chorded = true
        }
        val press = Press(key, x, y, timeMillis)
        presses[pointer] = press
        held = held + (pointer to key)
        answer(
            target,
            when (key.kind) {
                KeyKind.Space -> KeySound.Space
                KeyKind.Backspace -> KeySound.Delete
                KeyKind.Action -> KeySound.Enter
                else -> KeySound.Key
            },
        )
        when (key.kind) {
            KeyKind.Char -> if (control && key.text.length == 1 && key.text[0].isLetter()) {
                // Ctrl and a letter is a shortcut, not the letter.
                control = false
                target.pressWithControl(key.text[0].lowercaseChar())
            } else {
                if (control) control = false
                press.shift = shift
                press.autoShift = autoShift
                press.typed = type(key, landing)
                track(press, landing)
                if (key.alternates.isNotEmpty()) {
                    // As the letter was typed: shift has gone by the time the alternates show.
                    val upper = press.typed != press.typed.lowercase()
                    press.job = launch {
                        delay(LONG_PRESS_MILLIS)
                        val choices = key.alternates.map { if (upper && it != "ß") it.uppercase() else it }
                        alternates = Alternates(pointer, key, choices, choices.lastIndex)
                    }
                }
            }
            KeyKind.Backspace -> {
                val searching = emojiQuery != null
                if (!searching) press.before = target.textBefore(WORD_LOOKBACK)
                backspace()
                press.job = launch {
                    delay(REPEAT_START_MILLIS)
                    var repeats = 0
                    // Held over a search, it empties what was typed there and goes no further:
                    // not on into the field's text once the search has ended.
                    while (searching == (emojiQuery != null)) {
                        if (repeats++ < WORDS_AFTER) backspace(held = true) else deleteWord()
                        delay(REPEAT_MILLIS)
                    }
                }
            }
            KeyKind.Shift -> {
                shift = when {
                    shift == ShiftState.Locked -> ShiftState.Off
                    lastShiftTap != Long.MIN_VALUE && timeMillis - lastShiftTap <= DOUBLE_TAP_MILLIS && downs == lastShiftDown + 1 -> ShiftState.Locked
                    shift == ShiftState.Once && !autoShift -> ShiftState.Off
                    else -> ShiftState.Once
                }
                autoShift = false
                lastShiftTap = timeMillis
                lastShiftDown = downs
            }
            KeyKind.Layer -> {
                press.layerBefore = layer
                layer = key.layer ?: Layer.Letters
                symbolTyped = false
                if (layer == Layer.Emoji) openEmoji()
                if (layer == Layer.Letters) updateAutoShift()
            }
            KeyKind.EmojiSearch -> {
                endWord()
                emojiQuery = ""
                layer = Layer.Letters
                updateAutoShift()
            }
            // Held, the space bar is the caret's: it follows the finger from where that is
            // then. Not while an emoji is searched for: the caret is the field's, the letters
            // the search's.
            KeyKind.Space -> if (emojiQuery == null) press.job = launch {
                delay(LONG_PRESS_MILLIS)
                beginCaret(press)
                if (ticks) this@KeyboardModel.target?.keyFeedback(keyTick)
                drift(press)
            }
            KeyKind.Edit -> {
                val edit = key.edit ?: return
                val withControl = control
                if (control) control = false
                target.press(edit, withControl)
                // Arrows repeat while held, as the backspace does.
                if (edit == EditKey.Left || edit == EditKey.Right || edit == EditKey.Up || edit == EditKey.Down) {
                    press.job = launch {
                        delay(REPEAT_START_MILLIS)
                        while (true) {
                            this@KeyboardModel.target?.press(edit, withControl)
                            delay(REPEAT_MILLIS)
                        }
                    }
                }
            }
            KeyKind.Control -> control = !control
            KeyKind.Action, KeyKind.Settings -> Unit
        }
    }

    /**
     * Finger [pointer] moved to [x], [y]: through alternates, over the letters, where it draws a
     * word, or on the space bar, which moves the caret. [width] and [height] are the window's: a finger that rests at its left, right
     * or lower edge while the space bar moves the caret keeps it going that way.
     */
    fun move(pointer: Int, x: Float, y: Float, width: Float = Float.MAX_VALUE, height: Float = Float.MAX_VALUE) {
        val press = presses[pointer] ?: return
        val dx = x - press.downX
        val shown = alternates
        if (shown != null && shown.pointer == pointer) {
            // The last, hinted on the key, is chosen first; the finger moves from there.
            val steps = kotlin.math.floor(dx / Alternates.WIDTH + 0.5f).toInt()
            val chosen = (shown.choices.lastIndex + steps).coerceIn(0, shown.choices.lastIndex)
            if (chosen != shown.chosen) alternates = shown.copy(chosen = chosen)
            return
        }
        if (press.from != null) draw(pointer, press, x, y)
        if (press.key.kind == KeyKind.Backspace) wipe(press, dx, y - press.downY)
        if (press.key.kind != KeyKind.Space) return
        // Its space is written: what the thumb does on the bar now moves no caret. Nor does it
        // while an emoji is searched for.
        if (press.settled || emojiQuery != null) return
        if (press.caret) {
            press.alongX += x - press.x
            press.alongY += y - press.y
        } else if (abs(dx) >= SLIDE_START && abs(dx) >= 2f * abs(y - press.downY)) {
            // A slide well along the bar moves the caret at once, without the wait of a hold:
            // not a thumb that rolls as it taps, nor one on its way up to the keys.
            press.job?.cancel()
            beginCaret(press)
            // The first step is taken as the slide begins.
            press.alongX = (abs(dx) - SLIDE_START + CARET_STEP) * (if (dx < 0f) -1f else 1f)
            press.job = launch { drift(press) }
        }
        press.x = x
        press.y = y
        if (!press.caret) return
        press.edgeX = if (x <= EDGE) -1 else if (x >= width - EDGE) 1 else 0
        press.edgeY = if (y >= height - EDGE) 1 else 0
        stepCaret(press)
    }

    /**
     * The backspace's finger of [press] is [dx] beside where it came down, and [dy] below: far
     * enough to the left it has taken a word, and one more for every bit of the way from there.
     * On its way back it gives them back, the last one first. Where it came down all is as it was
     * before, the character included that went as the finger touched the key.
     */
    private fun wipe(press: Press, dx: Float, dy: Float) {
        val target = target ?: return
        if (press.wiped == null) {
            // A thumb that rolls as it taps takes no word, nor does one on its way up to the
            // letters, and none once another finger types.
            if (emojiQuery != null || press.before == null || press.job == null || dx > -SLIDE_START || -dx < 2f * abs(dy)) return
            beginWipe(press, target)
        }
        val wiped = press.wiped ?: return
        val way = -dx - SLIDE_START
        // A finger that rests between two words does not take and give one in turn.
        val wanted = (if (way < 0f) 0 else 1 + (way / WIPE_STEP).toInt())
            .let { if (it < wiped.size) (if (way + WIPE_REST < 0f) 0 else 1 + ((way + WIPE_REST) / WIPE_STEP).toInt()) else it }
        var changed = false
        while (wiped.size < wanted) {
            val before = target.textBefore(WORD_LOOKBACK)
            // The first word is the one the character belonged to that went with the touch.
            val gone = press.before.orEmpty()
            val word = lastWord(before + gone)
            if (word.isEmpty()) break
            if (word.length > gone.length) target.deleteBefore(word.dropLast(gone.length).codePointCount())
            // A finger that rested on the key first may have taken more than a word already.
            wiped.add(if (word.length > gone.length) word else gone)
            press.before = ""
            changed = true
        }
        while (wiped.size > wanted) {
            target.commit(wiped.removeAt(wiped.lastIndex))
            changed = true
        }
        if (changed && ticks) target.caretFeedback()
    }

    /** The finger of [press] takes words from now on: the word being typed is one of them, and the other keys step back. */
    private fun beginWipe(press: Press, target: TextTarget) {
        press.job?.cancel()
        press.job = null
        press.wiped = ArrayList()
        if (composing.isNotEmpty()) {
            target.finishComposing()
            composing = ""
        }
        // What went since the finger came down: the character it took at once, or a few more
        // where it was held. Nothing where the backspace took back a correction of the
        // keyboard's, which stays taken back.
        val now = target.textBefore(WORD_LOOKBACK)
        val was = press.before.orEmpty()
        val gone = (0..was.length).first { now.endsWith(was.dropLast(it)) }
        press.before = if (gone == was.length && now.isNotEmpty()) "" else was.takeLast(gone)
        takenBack = null
        corrected = null
        lastCorrection = null
        own = Own.None
        lastSpaceAt = NEVER
        // They come back as the finger lifts, for the place where the caret is then.
        noSuggestions()
        wiping = true
    }

    /** The finger of [press] takes no more words: those it took are gone, and the keys come back. */
    private fun endWipe(press: Press) {
        press.wiped = null
        press.settled = true
        wiping = false
        joinDue = true
        caretPut = false
        suggest()
        updateAutoShift()
    }

    /** The last word of [text], with the spaces after it. */
    private fun lastWord(text: String): String {
        var start = text.length
        while (start > 0 && text[start - 1].isWhitespace()) start--
        while (start > 0 && !text[start - 1].isWhitespace()) start--
        return text.substring(start)
    }

    /**
     * The space bar of [press] moves the caret from now on: the word being typed is kept, and
     * the keys step back.
     */
    private fun beginCaret(press: Press) {
        val target = target ?: return
        press.caret = true
        // No space as it lifts, and none for another thumb that comes down.
        press.typed = "caret"
        press.alongX = 0f
        press.alongY = 0f
        if (composing.isNotEmpty()) {
            target.finishComposing()
            composing = ""
        }
        lastCorrection = null
        own = Own.None
        lastSpaceAt = NEVER
        // The words offered are for another place soon: they come back as the finger lifts.
        noSuggestions()
        caretMode = true
    }

    /** Moves the caret as far as the finger of [press] went since its last step. */
    private fun stepCaret(press: Press) {
        val target = target ?: return
        val columns = (press.alongX / CARET_STEP).toInt()
        if (columns != 0) {
            press.alongX -= columns * CARET_STEP
            // A sweep along a line is never quite level: what it rose or fell by is no line.
            val level = SLANT * CARET_STEP * abs(columns)
            press.alongY -= press.alongY.coerceIn(-level, level)
            target.moveCaret(columns)
        }
        val lines = (press.alongY / LINE_STEP).toInt()
        if (lines != 0) {
            press.alongY -= lines * LINE_STEP
            val upright = SLANT * LINE_STEP * abs(lines)
            press.alongX -= press.alongX.coerceIn(-upright, upright)
            target.moveCaretLines(lines)
        }
        if ((columns != 0 || lines != 0) && ticks) target.caretFeedback()
    }

    /** While the finger of [press] rests at an edge of the window, the caret goes on that way. */
    private suspend fun drift(press: Press) {
        var beat = 0
        while (true) {
            delay(REPEAT_MILLIS)
            beat++
            val target = target ?: return
            val lines = if (beat % LINE_BEATS == 0) press.edgeY else 0
            if (press.edgeX != 0) target.moveCaret(press.edgeX)
            if (lines != 0) target.moveCaretLines(lines)
            if ((press.edgeX != 0 || lines != 0) && ticks) target.caretFeedback()
        }
    }

    /** Finger [pointer] lifted. */
    fun up(pointer: Int) {
        val press = presses.remove(pointer) ?: return
        press.job?.cancel()
        held = held - pointer
        if (target == null) return
        val shown = alternates
        if (shown != null && shown.pointer == pointer) {
            alternates = null
            replaceTyped(press.typed, shown.choices[shown.chosen])
            return
        }
        if (press.caret) {
            // The caret is where it was wanted: the keys come back, with the words and the
            // capital of that place.
            caretMode = false
            joinDue = true
            caretPut = true
            suggest()
            updateAutoShift()
            return
        }
        if (press.wiped != null) endWipe(press)
        if (swiping == pointer) endSwipe(press)
        if (press.settled) return
        when (press.key.kind) {
            KeyKind.Space -> if (press.typed.isEmpty()) space(press.downAt)
            KeyKind.Action -> act()
            KeyKind.Settings -> target?.openSettings()
            // Held while a sign was typed with another finger, the symbols' key was a shift for
            // it: the layer it left comes back, as on the phone's own keyboards.
            KeyKind.Layer -> if (press.chorded) {
                layer = press.layerBefore ?: Layer.Letters
                symbolTyped = false
                if (layer == Layer.Letters) updateAutoShift()
            }
            KeyKind.Shift -> endHeldShift(press)
            else -> Unit
        }
    }

    /** The shift key of [press] is let go: the capitals typed while it was held were all it was for. */
    private fun endHeldShift(press: Press) {
        if (!press.chorded || shift != ShiftState.Once) return
        shift = ShiftState.Off
        autoShift = false
        updateAutoShift()
    }

    /**
     * Does now what [press] would do as its finger [pointer] lifts: the space of a space bar
     * that does not move the caret, the action of the action key.
     */
    private fun settle(pointer: Int, press: Press) {
        hush(pointer, press)
        if (press.settled || press.typed.isNotEmpty() || alternates?.pointer == pointer) return
        when (press.key.kind) {
            KeyKind.Space -> space(press.downAt)
            KeyKind.Action -> act()
            else -> return
        }
        press.job?.cancel()
        press.job = null
        press.settled = true
    }

    /**
     * The space of the bar that came down at [at]: it ends the word, corrected where a
     * correction is offered. Right after a word's space it makes a point of the two
     * ([pointAfterSpaces]), and after a sign it gives the letters back.
     */
    private fun space(at: Long) {
        val target = target ?: return
        val query = emojiQuery
        if (query != null) {
            if (query.isNotEmpty() && !query.endsWith(" ")) emojiQuery = "$query "
            return
        }
        copied = null
        val was = own
        own = Own.None
        val before = if (composing.isEmpty()) target.textBefore(2) else ""
        if (was == Own.SpaceAfterSign && before.endsWith(" ")) {
            // The space is there already: the keyboard put it behind the sign.
            lastSpaceAt = NEVER
            lettersAfterSign()
            return
        }
        val second = was == Own.SpaceAfterPick || lastSpaceAt != NEVER && at - lastSpaceAt <= DOUBLE_SPACE_MILLIS
        lastSpaceAt = NEVER
        if (second && pointAfterSpaces && field.corrects && endsWord(before)) {
            target.deleteBefore(1)
            target.commit(". ")
            own = Own.PointFromSpaces
            suggest()
            lettersAfterSign()
            updateAutoShift()
            return
        }
        val corrected = suggestions.firstOrNull { it.corrects }?.word
        val typed = composing
        if (corrected != null && typed.isNotEmpty()) {
            val hit = typedNow()
            composeWords(corrected)
            endWord()
            lastCorrection = typed to corrected
            if (teaches) this.corrected = hit to corrected
        } else {
            endWord()
        }
        target.commit(" ")
        lastSpaceAt = at
        suggest()
        lettersAfterSign()
        updateAutoShift()
    }

    /** Whether [before], the two characters at the caret, is a word's end and one space. */
    private fun endsWord(before: String): Boolean =
        before.length == 2 && before[1] == ' ' && (before[0].isLetterOrDigit() || before[0] in AFTER_WORD)

    /** The letters come back once a sign from the symbols is followed by a space or the action key. */
    private fun lettersAfterSign() {
        if (symbolTyped && (layer == Layer.Symbols || layer == Layer.MoreSymbols)) layer = Layer.Letters
        symbolTyped = false
    }

    /** The action key: Enter, or what the field asks for. */
    private fun act() {
        val target = target ?: return
        if (emojiQuery != null) {
            // Among the search's letters the action key ends the search.
            endEmojiSearch()
            return
        }
        own = Own.None
        lastSpaceAt = NEVER
        endWord()
        target.perform(field.action)
        lettersAfterSign()
        updateAutoShift()
    }

    /** The system took finger [pointer]'s touch: what it typed stays, nothing more happens. */
    fun cancel(pointer: Int) {
        val press = presses.remove(pointer) ?: return
        press.job?.cancel()
        held = held - pointer
        if (alternates?.pointer == pointer) alternates = null
        if (swiping == pointer) swiping = null
        if (press.caret) caretMode = false
        if (press.wiped != null) endWipe(press)
        if (press.key.kind == KeyKind.Shift) endHeldShift(press)
    }

    /**
     * A key still held when another finger comes down does nothing later that would land among
     * what is typed from here on. A thumb that rests on a letter brings no alternates up: lifting
     * on one took away the letter typed since and wrote the alternate behind its own letter
     * ("aä" for "ab"). Alternates that are up are taken now, as lifting would. A held backspace
     * or arrow does not begin to repeat into the next letters.
     */
    private fun hush(pointer: Int, press: Press) {
        if (press.settled) return
        val shown = alternates
        if (shown != null && shown.pointer == pointer) {
            alternates = null
            replaceTyped(press.typed, shown.choices[shown.chosen])
            press.job?.cancel()
            press.job = null
            press.settled = true
            return
        }
        if (press.wiped != null) return endWipe(press)
        // A word drawn is one as the next finger comes down, and no letter goes on to be one.
        if (swiping == pointer) endSwipe(press)
        press.from = null
        when (press.key.kind) {
            KeyKind.Char, KeyKind.Backspace, KeyKind.Edit -> {
                press.job?.cancel()
                press.job = null
            }
            else -> Unit
        }
    }

    /** A key pressed whole, as a screen reader clicks it. */
    fun tap(key: Key, timeMillis: Long) {
        down(TAP_POINTER, key, 0f, timeMillis)
        up(TAP_POINTER)
    }

    private fun cancelAll() {
        for (press in presses.values) press.job?.cancel()
        presses.clear()
        held = emptyMap()
        alternates = null
        swiping = null
        caretMode = false
        wiping = false
    }

    /** A word may be drawn from the letter of [press], which the finger hit at [landing]. */
    private fun track(press: Press, landing: Landing?) {
        val letter = press.typed.length == 1 && press.typed[0].isLetter()
        val hasty = letter && composing.length > 1 && lastLetterAt != NEVER && press.downAt - lastLetterAt < HASTY_MILLIS
        lastLetterAt = if (letter) press.downAt else NEVER
        if (!letter || !swipes || !field.offers || emojiQuery != null || layer != Layer.Letters || landing == null) return
        if (landing.width <= 0f || language !in wordLists || !neighbours.has(press.typed[0].lowercaseChar())) return
        press.from = landing
        press.hasty = hasty
        stroke.begin(landing.x, landing.y)
    }

    /**
     * The finger of [press] went on to [x], [y]: once it has left its letter it draws a word. A
     * thumb that rolls as it taps stays on the letter or beside it, and one that types fast may
     * slip a little further.
     */
    private fun draw(pointer: Int, press: Press, x: Float, y: Float) {
        val from = press.from ?: return
        val nowX = from.x + x - press.downX
        val nowY = from.y + y - press.downY
        stroke.add(nowX, nowY)
        if (swiping == pointer) return
        val gone = hypot(x - press.downX, y - press.downY) / from.width
        // On its way: no longer held for the letter's accents.
        if (gone > SWIPE_MOVES) press.job?.cancel()
        val left = abs(nowX) > from.width * SWIPE_LEAVES || abs(nowY) > from.height * SWIPE_LEAVES
        if (!left || gone < (if (press.hasty) SWIPE_HASTY else SWIPE_LEAST)) return
        noSuggestions()
        swiping = pointer
        press.job?.cancel()
        press.job = launch { showDrawn(pointer, press) }
    }

    /**
     * While the finger of [press] draws, the strip shows the words it would write if it lifted
     * now, so that one sees the word come right and need not look at the text afterwards. They are looked for
     * away from the UI thread: the trail stays under the finger however long that takes.
     */
    private suspend fun showDrawn(pointer: Int, press: Press) {
        var seen = 0
        while (true) {
            delay(LOOK_MILLIS)
            if (stroke.count == seen) continue
            seen = stroke.count
            val from = press.from ?: return
            val text = target?.textBefore(CONTEXT_LOOKBACK) ?: return
            val look = lookFor(press, from, text.dropLast(press.typed.length)) ?: return
            val meant = withContext(background) { look.words() }
            if (swiping != pointer) return
            suggestionsShown = offered(meant, press.shift).map { Suggestion(it) }
            emojiOffered = null
        }
    }

    /** What the stroke is compared with: all of it is there once, so that another thread can do it. */
    private class Look(
        private val costs: SwipeCosts,
        private val spoken: Spoken,
        private val learned: WordList,
        private val next: List<String>,
        private val refused: Set<String>,
    ) {
        /** The words the stroke may mean, the likeliest first. */
        fun words(): List<Swiped> {
            val own = spoken.list.swiped(costs, SWIPED)
            // The other language's only where they are near enough to be offered beside these.
            val less = STRANGE * SwipeCosts.USED
            val under = own.firstOrNull()?.let { it.score + WordList.SWIPED_APART - less } ?: SwipeCosts.NEVER
            val others = spoken.other?.swiped(costs, SWIPED, under).orEmpty().map { it.copy(score = it.score + less) }
            return (own + learned.swiped(costs, SWIPED) + others)
                .sortedBy { if (it.word.lowercase() in next) it.score - FOLLOWS else it.score }
                .sortedBy { it.word.lowercase() in refused }
                .distinctBy { it.word }
        }
    }

    /** The stroke of [press] as it is now, which began at [from], after [text]. */
    private fun lookFor(press: Press, from: Landing, text: String): Look? {
        val spoken = spoken(press.typed.length) ?: return null
        // What the user writes after the word before is likelier than its letters alone say.
        val previous = if (field.remembers) contextOf(if (text.isEmpty() || text.endsWith(" ")) text else "$text ") else null
        val next = if (previous == null) emptyList() else nextWords.after(previous, FOLLOWING).map { it.lowercase() }
        return Look(SwipeCosts(stroke, neighbours, press.typed[0].lowercaseChar(), from.width, from.height), spoken, learned.list(), next, refused)
    }

    /** The first of the words [meant] as [capital] writes them. */
    private fun offered(meant: List<Swiped>, capital: ShiftState): List<String> = meant.map {
        when (capital) {
            ShiftState.Off -> it.word
            ShiftState.Once -> it.word.replaceFirstChar { c -> c.uppercaseChar() }
            ShiftState.Locked -> it.word.uppercase()
        }
    }.distinct().take(3)

    /**
     * The finger of [press] has drawn a word: it takes the place of the letter the finger came down
     * on, with a space before it where the text needs one. It stays the word being typed, so
     * that a space or a sign ends it, a backspace takes it back whole, and one of the others the
     * stroke may have meant can be picked for it. Where no word is anywhere near the stroke
     * the letter stays.
     */
    private fun endSwipe(press: Press) {
        swiping = null
        val from = press.from ?: return
        press.from = null
        val target = target ?: return
        // The app may have ended the word under the finger.
        if (press.typed.isEmpty() || !composing.endsWith(press.typed)) return
        val text = target.textBefore(CONTEXT_LOOKBACK).dropLast(press.typed.length)
        val meant = lookFor(press, from, text)?.words() ?: return
        if (meant.isEmpty()) {
            suggest()
            return
        }
        val typedBefore = composing.dropLast(press.typed.length)
        var capital = press.shift
        // A shift the user pressed holds; one that came by itself is for where the word goes.
        val itself = capital == ShiftState.Off || press.autoShift
        if (typedBefore.isNotEmpty()) {
            // The word typed before ends as with a space, but one from the field stays as it is.
            composing = typedBefore
            target.compose(typedBefore)
            if (taken) untouched = true
            suggest()
            space(press.downAt)
            if (itself) capital = shift
        } else {
            composing = ""
            if (text.isNotEmpty() && needsSpaceAfter(text.last())) {
                target.compose("")
                target.commit(" ")
                updateAutoShift()
                if (itself) capital = shift
            }
        }
        val offered = offered(meant, capital)
        composing = offered.first()
        target.compose(composing)
        joinDue = false
        takenBack = null
        lastCorrection = null
        own = Own.None
        lastSpaceAt = NEVER
        if (shift == ShiftState.Once) shift = ShiftState.Off
        autoShift = false
        noSuggestions()
        swiped = offered.map { Suggestion(it) }.also { suggestionsShown = it }
        emojiOffered = emojiForWord()
    }

    private fun needsSpaceAfter(char: Char): Boolean = char.isLetterOrDigit() || char.isLowSurrogate() || char in BEFORE_SPACE

    /** [text] as shift wants it: `ß` has no capital of its own here. */
    private fun cased(text: String): String = if (shift == ShiftState.Off || text == "ß") text else text.uppercase()

    /** Types [key]'s character, hit at [landing], and answers what was typed. */
    private fun type(key: Key, landing: Landing?): String {
        val target = target ?: return ""
        val query = emojiQuery
        if (query != null) {
            // The letters write what an emoji is searched by, not into the field.
            if (query.length < QUERY_LENGTH) emojiQuery = query + key.text.lowercase()
            if (shift == ShiftState.Once) shift = ShiftState.Off
            return key.text.lowercase()
        }
        copied = null
        val was = own
        own = Own.None
        lastSpaceAt = NEVER
        val text = cased(key.text)
        if (swiped != null && text.length == 1 && (text[0].isLetterOrDigit() || text[0] in OPENING_SIGNS)) {
            // A word drawn is whole: what is typed after it is the next one.
            endWord()
            target.commit(" ")
        }
        // An apostrophe in a word is part of it ("don't", "geht's"), so that the word is offered
        // and corrected whole.
        val letter = text.all { it.isLetter() } || composing.isNotEmpty() && field.offers && text.isApostrophe()
        if (field.composes && letter) {
            if (composing.isEmpty()) joinDue = true
            untouched = false
            composing += text
            if (text.length == 1) landings[landings.lastIndex] = landing
            target.compose(composing)
            suggest()
        } else {
            endWord()
            if ((was == Own.SpaceAfterPick || was == Own.SpaceAfterSign) && text.length == 1 && text[0] in CLOSING_SIGNS &&
                target.textBefore(1) == " "
            ) {
                // The space the keyboard put after a picked word goes behind the sign: "Haus. ",
                // not "Haus .".
                target.deleteBefore(1)
                target.commit("$text ")
                own = Own.SpaceAfterSign
            } else {
                target.commit(text)
            }
            suggest()
        }
        if (layer == Layer.Symbols || layer == Layer.MoreSymbols) symbolTyped = true
        if (shift == ShiftState.Once) {
            // Under a finger still on it the shift goes on: see [endHeldShift].
            if (presses.values.none { it.key.kind == KeyKind.Shift }) shift = ShiftState.Off
            autoShift = false
        }
        if (!letter) updateAutoShift()
        return text
    }

    /** Puts [replacement] where [typed] was just typed: a long press's alternate. */
    private fun replaceTyped(typed: String, replacement: String) {
        val target = target ?: return
        val query = emojiQuery
        if (query != null) {
            if (typed.isNotEmpty() && query.endsWith(typed)) emojiQuery = query.dropLast(typed.length) + replacement.lowercase()
            return
        }
        if (composing.endsWith(typed) && typed.isNotEmpty()) {
            composing = composing.dropLast(typed.length)
            if (field.composes && replacement.all { it.isLetter() }) {
                composing += replacement
                target.compose(composing)
                suggest()
            } else {
                target.compose(composing)
                endWord()
                target.commit(replacement)
            }
        } else {
            target.deleteBefore(typed.codePointCount())
            target.commit(replacement)
        }
    }

    /**
     * Puts [text] in place of the word being typed: a word, or two with a space between them,
     * of which the first is kept and learned as one that was typed.
     */
    private fun composeWords(text: String) {
        val target = target ?: return
        val words = text.split(' ')
        words.forEachIndexed { i, word ->
            composing = word
            // The fingers landed for other letters than these.
            landings.fill(null)
            target.compose(word)
            if (i < words.lastIndex) {
                endWord()
                target.commit(" ")
            }
        }
    }

    /** Keeps the word being typed as it is, and learns it where the field allows. */
    private fun endWord() {
        // The end of a word is learned as that word, however fast it was typed.
        if (composing.isNotEmpty()) joinWord()
        joinDue = false
        if (composing.isEmpty()) return
        refused = emptySet()
        learnCorrected()
        target?.finishComposing()
        // A closing quote is not the word's ('so'), an apostrophe inside it is.
        val word = composing.trimEnd('\'', '\u2019')
        if (word.length == composing.length && !untouched && !fragment) {
            learn(word, 1)
            learnPair(word)
            if (teaches) {
                takenBack?.let { learnSlip(it, word) }
                if (word.length == composing.length && listWith(word) != null) {
                    neighbours.learn(word, word, landings)
                }
            }
        }
        takenBack = null
        composing = ""
        lastCorrection = null
        suggest()
    }

    /** Keeps that [word], just written, followed the word before it, where the field allows. */
    private fun learnPair(word: String) {
        if (!field.remembers) return
        val before = target?.textBefore(word.length + CONTEXT_LOOKBACK) ?: return
        if (!before.endsWith(word)) return
        val previous = contextOf(before.dropLast(word.length)) ?: return
        nextWords.record(previous, word)
    }

    /** Whether slips are learned from here: not where the field asks for privacy. */
    private val teaches: Boolean get() = learnsSlips && this.field.remembers

    private fun typedNow() = Typed(composing, landings.toList())

    /** The word a space corrected last was meant so: the user went on with it. */
    private fun learnCorrected() {
        val (typed, meant) = corrected ?: return
        corrected = null
        if (learnsSlips) neighbours.learn(typed.letters, meant, typed.landings)
    }

    /**
     * The user put [typed] right to [meant], by hand or with a word offered. What is only longer
     * or shorter, has another ending or is another word altogether was thought better of, and is
     * no slip.
     */
    private fun learnSlip(typed: Typed, meant: String) {
        val a = typed.letters.lowercase()
        val b = meant.lowercase()
        if (a.length < 2 || a == b) return
        neighbours.learn(a, b.take(a.length), typed.landings)
        if (a.startsWith(b) || b.startsWith(a) || WordList.onlyEnding(a, b)) return
        // A long word has room for a second slip.
        val most = if (a.length < 6) WordList.MAX_COST else WordList.MAX_COST * 1.5f
        // The same letters in another order are always one ("nchit").
        if (a.toList().sorted() != b.toList().sorted() && neighbours.distance(a, b, most) > most) return
        if (language !in wordLists) return
        slips.record(a, listWith(b)?.spelled(b) ?: meant)
        // Typed before without being put right, it was taken for a word of the user's.
        learned.doubt(typed.letters)
        frequencies.doubt(typed.letters)
        if (listWith(a) == null && !learned.knows(typed.letters)) nextWords.forget(a)
    }

    private fun learn(word: String, times: Int) {
        if (!field.remembers) return
        if (listWith(word) != null) {
            frequencies.record(word, times)
            raise()
            return
        }
        learned.record(word, times)
    }

    /**
     * The words the keyboard learned on this phone, the most typed first, for its settings,
     * where each can be forgotten ([forget], [forgetAll]).
     */
    val learnedWords: List<String> get() = learned.all()

    /** How many pairs of words the keyboard keeps for the next word. */
    val learnedPairs: Int get() = nextWords.size

    /** How many words of the word list the keyboard knows the user to write often. */
    val ownFrequencies: Int get() = frequencies.size

    /** The words the user mistyped and put right, the newest first, for the keyboard's settings. */
    val ownSlips: List<OwnSlip> get() = slips.all()

    /** Where the user's thumbs land on the keys, for the keyboard's settings. */
    val thumbPlaces: ThumbPlaces get() = thumbs

    /** Forgets [word]: no longer offered, and nothing offered after it or before it. */
    fun forget(word: String) {
        learned.forget(word)
        frequencies.forget(word)
        nextWords.forget(word)
        slips.forgetMeant(word)
        raise(now = true)
        notify()
    }

    /** Forgets [slip]: it is typed as any other word from now on. */
    fun forget(slip: OwnSlip) {
        slips.forget(slip.typed)
        notify()
    }

    /** Forgets every word and every pair the keyboard learned, and the emoji used last. */
    fun forgetAll() {
        learned.clear()
        frequencies.clear()
        raising?.cancel()
        raised.clear()
        nextWords.clear()
        slips.clear()
        thumbs.clear()
        corrected = null
        forgetEmoji()
        notify()
    }

    /** Puts [suggestion] in place of the word being typed, with a space after it. */
    fun pick(suggestion: Suggestion) {
        val target = target ?: return
        // Picked with another finger while one still draws: the word is written as if that one had
        // lifted, and the picked one takes its place.
        val drawing = swiping
        if (drawing != null) presses[drawing]?.let(::endSwipe)
        if (suggestion.typed) {
            learn(suggestion.word, 2)
            if (teaches) slips.forget(suggestion.word)
        } else if (teaches && composing.isNotEmpty() && drawing == null && swiped == null && ' ' !in suggestion.word) {
            // What a space would have put in too needs no learning, but where the thumbs were.
            if (suggestion.corrects) neighbours.learn(composing, suggestion.word, landings) else learnSlip(typedNow(), suggestion.word)
        }
        takenBack = null
        // A word put right within a text has its space already.
        val spaced = taken && target.textAfter(1).firstOrNull()?.isWhitespace() == true
        composeWords(suggestion.word)
        target.finishComposing()
        // Two words picked at once are no word.
        if (!suggestion.typed && ' ' !in suggestion.word) learn(suggestion.word, 1)
        learnPair(composing)
        composing = ""
        lastCorrection = null
        if (spaced) {
            own = Own.None
        } else {
            target.commit(" ")
            own = Own.SpaceAfterPick
        }
        lastSpaceAt = NEVER
        suggest()
        updateAutoShift()
    }

    /**
     * Writes [emoji] after the word it was offered for: that word ends as with a space, which
     * puts it right where it was mistyped.
     */
    fun pickEmoji(emoji: Emoji) {
        if (composing.isNotEmpty()) space(NEVER)
        typeEmoji(emoji)
    }

    /** The emoji of the part shown: of [emojiGroup], or those used last, each in the skin tone chosen for it. */
    val emojiShown: List<Emoji>
        get() {
            val list = emoji ?: return emptyList()
            return if (emojiGroup == EmojiGroup.Recent) recentEmoji.mapNotNull { list.find(it) } else list.of(emojiGroup)
        }

    /** The emoji found for [emojiQuery]; those used last while nothing is typed yet. */
    val emojiFound: List<Emoji>
        get() {
            val list = emoji ?: return emptyList()
            val query = emojiQuery ?: return emptyList()
            return if (query.isBlank()) recentEmoji.mapNotNull { list.find(it) } else list.search(query, FOUND)
        }

    /** [emoji] as it is written: in the skin tone last chosen for it. */
    fun written(emoji: Emoji): String = emoji.toned(chosenTones[emoji.text] ?: 0)

    /** Shows the part [group] of the emoji. */
    fun showEmoji(group: EmojiGroup) {
        emojiTones = null
        emojiGroup = group
    }

    /**
     * Writes [emoji] into the field, in the skin tone chosen for it before, or in [tone] (0 for
     * none, 1 light to 5 dark), which is then kept for it.
     */
    fun typeEmoji(emoji: Emoji, tone: Int? = null) {
        val target = target ?: return
        emojiTones = null
        if (tone != null && emoji.tones && tone in 0..5) {
            chosenTones = if (tone == 0) chosenTones - emoji.text else chosenTones + (emoji.text to tone)
            settings.setLines(EMOJI_TONES, chosenTones.map { "${it.key}\t${it.value}" })
        }
        answer(target)
        copied = null
        own = Own.None
        lastSpaceAt = NEVER
        endWord()
        target.commit(written(emoji))
        // A field that asks for privacy leaves no trace among the emoji used last either. One
        // written from among them keeps its place while they show: nothing jumps under the finger.
        val shown = layer == Layer.Emoji && emojiGroup == EmojiGroup.Recent && emoji.text in recentEmoji
        if (field.learns && !shown) {
            recentEmoji = (listOf(emoji.text) + recentEmoji.filter { it != emoji.text }).take(RECENT)
            settings.setLines(EMOJI_RECENT, recentEmoji)
        }
        suggest()
        updateAutoShift()
    }

    /** A long press on [emoji]: its skin tones come up, where it has them. */
    fun offerTones(emoji: Emoji) {
        if (!emoji.tones) return
        target?.let { if (ticks) it.keyFeedback(keyTick) }
        emojiTones = EmojiTones(emoji, List(6) { emoji.toned(it) })
    }

    /** The skin tones go away without one chosen. */
    fun dismissTones() {
        emojiTones = null
    }

    /** Ends the search for an emoji: its part of the emoji shows again. */
    fun endEmojiSearch() {
        if (emojiQuery == null) return
        emojiQuery = null
        emojiTones = null
        layer = Layer.Emoji
        if (shift != ShiftState.Locked) {
            shift = ShiftState.Off
            autoShift = false
        }
    }

    // The emoji come up: with those used last where there are some, and loaded the first time.
    private fun openEmoji() {
        emojiQuery = null
        emojiTones = null
        emojiGroup = if (recentEmoji.isEmpty()) EmojiGroup.Smileys else EmojiGroup.Recent
        needEmoji()
    }

    // Loaded once; where there is no list to load, it is not asked for again with every word.
    private fun needEmoji() {
        if (emoji != null || loadingEmoji) return
        loadingEmoji = true
        launch {
            val list = withContext(background) { loadEmoji() } ?: return@launch
            loadingEmoji = false
            emoji = list
            // The word that asked for it may stand there still.
            if (swiping == null) emojiOffered = emojiForWord()
        }
    }

    /** Forgets the emoji used last and the skin tones chosen. */
    fun forgetEmoji() {
        recentEmoji = emptyList()
        chosenTones = emptyMap()
        settings.remove(EMOJI_RECENT)
        settings.remove(EMOJI_TONES)
    }

    /** How many emoji the keyboard keeps as used last. */
    val recentEmojiCount: Int get() = recentEmoji.size

    /**
     * The words offered are to be worked out again, once the key that changed them has shown
     * under the finger: searching the list for a long word takes as long as a frame, and after
     * a space it begins with a question to the app. Keys that follow closely wait together.
     */
    private fun suggest() {
        suggestDue = true
        suggestJob?.cancel()
        suggestJob = launch {
            delay(SUGGEST_AFTER_MILLIS)
            if (suggestDue) suggestNow()
        }
    }

    /** Works out [suggestions] for the word being typed, and [emojiOffered]. */
    private fun suggestNow() {
        suggestDue = false
        joinWord()
        suggestWords()
        emojiOffered = emojiForWord()
    }

    /** The emoji for the word being typed as a space would write it, or for the word before the caret. */
    private fun emojiForWord(): Emoji? {
        if (!offersEmoji || !field.offers || fragment) return null
        val word = if (composing.isEmpty()) {
            target?.textBefore(CONTEXT_LOOKBACK)?.let(::wordBeforeSpace)
        } else {
            // A short word is the beginning of many others ("bee" of "been"): its emoji waits for
            // the space, and the place is a word's until then.
            (suggestionsShown.firstOrNull { it.corrects }?.word ?: composing).takeIf { it.length >= EMOJI_WHILE_TYPED }
        }
        val meant = EmojiWords.of(word ?: return null, spoken(composing.length)?.language ?: language) ?: return null
        needEmoji()
        return emoji?.find(meant)
    }

    private fun suggestWords() {
        swiped?.let {
            if (it != suggestionsShown) suggestionsShown = it
            return
        }
        val typed = composing
        if (field.offers) loadLanguages()
        if (field.offers && typed.isEmpty()) {
            // After a word and a space: what the user wrote after it before, then what is usual
            // there. In a field that asked not to learn, which shows no history either, only that.
            val previous = target?.textBefore(CONTEXT_LOOKBACK)?.let(::contextOf)
            // The strip of an empty field is for what the user often begins with, not for what was begun with once.
            val least = if (previous == NextWords.START) NextWords.OFTEN else 1
            val own = if (previous == null || !field.remembers) emptyList() else nextWords.after(previous, 3, least)
            val usual = if (previous == null || own.size >= 3) emptyList() else usualNext { UsualNext.after(previous, it) }
            val next = (own + usual).distinctBy { it.lowercase() }.take(3).map { Suggestion(it) }
            if (next != suggestionsShown) suggestionsShown = next
            return
        }
        val spoken = if (!field.offers || typed.isEmpty() || fragment) null else spoken(typed.length)
        if (spoken == null) {
            if (suggestionsShown.isNotEmpty()) suggestionsShown = emptyList()
            return
        }
        val neighbours = neighbours
        val list = spoken.list
        // How usual it is as a word of the other language, which it may be though this one is written.
        val elsewhere = spoken.elsewhere(typed)
        val known = list.frequency(typed) >= 0 || elsewhere >= 0 || learned.knows(typed)
        val offered = ArrayList<Suggestion>(3)
        fun offer(word: String, corrects: Boolean = false, isTyped: Boolean = false) {
            val shown = if (isTyped) word else casedLike(typed, word)
            if (offered.size < 3 && offered.none { it.word == shown }) offered.add(Suggestion(shown, corrects, isTyped))
        }
        // Words that may be meant, each with how unlikely it is.
        val likely = ArrayList<Pair<String, Float>>()
        // A quote's end ('so') or a word not yet finished ("don'"): offered for, never changed.
        val open = typed.last().toString().isApostrophe()
        if (!learned.knows(typed)) {
            // Known, but not as it was typed: a noun's or a name's capital ("haus" for "Haus",
            // "i" for "I"), or the far more usual word with an apostrophe ("cant" for "can't")
            // or with an "ß" or an umlaut ("gross" for "groß", "gluck" for "Glück").
            // What the user put right twice is put right by itself from then on, unless it is a
            // usual word too: that is only offered the other.
            val own = if (learnsSlips && !open) slips.meant(typed) else null
            val slip = own?.takeIf { it.sure && !list.isUsual(typed) }
            val home = if (elsewhere > list.frequency(typed)) spoken.other ?: list else list
            // A word in place of another, a key beside ("hast di"): what the user wrote after the word before tells.
            val before = if (open || !field.remembers) null else wordBefore(typed)
            val told = before?.let { nextWords.meant(it, typed, list.isEverywhere(typed) || spoken.other?.isEverywhere(typed) == true, neighbours, landings) }
            val marked = if (known && !open) list.withSharpS(typed) ?: home.withUmlaut(typed) ?: home.capitalFor(typed) else null
            // A noun typed small, or a word without its dots, is a more usual word's slip where the finger was all but
            // on that one's key ("fass" for "dass", "gabe" for "habe").
            val beside = if (marked == null || slip != null || told != null) null else list.beside(typed, neighbours, NEAR, landings, elsewhere)?.word
            val better = slip?.meant ?: told ?: beside ?: marked ?: if (known && !open) home.withApostrophe(typed) else null
            // Of the words a word that is none may be, the one the user wrote after the word before is
            // likelier than its letters say: looked for among twice as many.
            val followed = before?.takeIf { !known && nextWords.knows(it) }
            var corrections = if (better == null && typed.length >= 2) list.corrections(typed, neighbours, if (followed != null) 2 * NEAR else NEAR, landings) else emptyList()
            if (followed != null) corrections = nextWords.likelier(followed, corrections).take(NEAR)
            // The first word of a message, or one between the others, may be the other language's with a slip in it.
            val strange = if (known || typed.length < 2) null else spoken.other?.corrections(typed, neighbours, 2, landings)
            if (strange != null) corrections = (corrections + strange.map { it.copy(frequency = it.frequency - STRANGE) }).sortedBy { it.score }
            val correction = if (open || better != null) null else list.correction(typed, corrections, elsewhere)
            // Or two words, the space bar between them missed.
            val split = if (known || open) null else list.split(typed, neighbours, LoneWords.of(spoken.language), landings)
            // Two words that are likelier than any one: offered, where a space may not make them.
            val two = split != null && (correction == null || split.score < correction.score)
            // Or a German compound the list lacks, with a slip in one of its words.
            val joined = if (known || open || correction != null || split?.sure == true || spoken.language != KeyboardLanguage.German) null else list.compound(typed, neighbours, landings)
            // Or a long word with several letters of the keys beside, which no single slip explains ("schilsrneut").
            val slipped = if (known || open || correction != null || split?.sure == true || joined?.sure == true) null
            else list.slipped(typed, neighbours, landings) ?: spoken.other?.slipped(typed, neighbours, landings)
            // Or one that is right, and a noun: German writes it with a capital, as it does those the list has.
            val noun = if (known || open || spoken.language != KeyboardLanguage.German) null else list.joinedNoun(typed)
            val best = better ?: (if (two) split.words.takeIf { split.sure } else correction?.word) ?: joined?.takeIf { it.sure }?.word ?: slipped?.word ?: noun
            // A word that stood there before is changed only by who picks another.
            if (best != null && autoCorrect && field.corrects && !untouched) offer(best, corrects = true)
            if (best != null || !known || own != null) offer(typed, isTyped = true)
            if (best != null) offer(best)
            if (own != null) offer(own.meant)
            if (split != null && best == null) likely += split.words to split.score
            if (joined != null && best == null) likely += joined.word to joined.score
            if (!known) corrections.mapTo(likely) { it.word to it.score }
            // What the user wrote after the word before so far, a key beside what was typed, is offered where it is not put in.
            if (told == null) before?.let { nextWords.near(it, typed, neighbours, landings) }?.let {
                offer(typed, isTyped = true)
                offer(it)
            }
            // A word that is one, but may be another's slip, is offered that one.
            if (known && best == null && !open) list.nearest(typed, corrections)?.let {
                offer(typed, isTyped = true)
                offer(it.word)
            }
        }
        if (offered.isEmpty()) offer(typed, isTyped = true)
        if (untouched && typed.length >= 2) {
            // Whoever goes back to a word may be there because it is the wrong one, though the
            // keyboard knows it ("sank" for "dank"): the words nearest to it, with room for one
            // that goes on from it where a backspace led there.
            for (near in list.corrections(typed, neighbours, if (caretPut) 2 else 1)) offer(near.word)
        }
        // What the user wrote before after the same word is likelier than any other, unless the field
        // asked not to learn, where it would show their history.
        val previous = wordBefore(typed)
        if (previous != null) {
            if (field.remembers) for (word in nextWords.completions(previous, typed, 2)) offer(word)
            for (word in usualNext { UsualNext.completions(previous, typed, it) }.take(2)) offer(word)
        }
        // The word that is meant, whether it was typed with a slip or is not all typed yet: what
        // is likelier first.
        for (words in listOf(learned.list(), list)) words.goingOn(typed, neighbours, 3, landings).mapTo(likely) { it.word to it.score + WordList.BEGUN }
        spoken.other?.goingOn(typed, neighbours, 3, landings)?.mapTo(likely) { it.word to it.score + WordList.BEGUN + STRANGE }
        likely.sortBy { it.second }
        for ((word) in likely) offer(word)
        suggestionsShown = offered
    }

    /**
     * What the next word follows, where [before] is the text up to it: the word before, or
     * [NextWords.START] at a sentence's beginning. That only where sentences are written, which
     * a field says by asking for their capitals ([capitalAfter] knows where): what a search or a name begins with is no
     * message's first word.
     */
    private fun contextOf(before: String): String? =
        wordBeforeSpace(before) ?: if (field.capitals == Capitals.Sentences && capitalAfter(before, whole = true, Capitals.Sentences) == true) NextWords.START else null

    /** The word before [typed], which ends right before the caret, or a sentence's beginning ([contextOf]). */
    private fun wordBefore(typed: String): String? =
        target?.textBefore(typed.length + CONTEXT_LOOKBACK)?.takeIf { it.endsWith(typed) }?.let { contextOf(it.dropLast(typed.length)) }

    /** What [words] has for the language that is written, or for the other one where it has nothing for that. */
    private inline fun usualNext(words: (KeyboardLanguage) -> List<String>): List<String> {
        val written = spoken(composing.length)?.language ?: language
        return words(written).ifEmpty { if (bothLanguages) words(KeyboardLanguage.entries.first { it != written }) else emptyList() }
    }

    /**
     * Makes the letters right before the caret one word with what is being typed, once after the
     * caret came there ([joinDue]): a backspace went back to a word, or a tap put the caret
     * behind one. "Tisch", a space, a backspace and "lerei" are one word to the suggestions,
     * and "lerei" is not corrected by itself. Looked for with the suggestions, so that no key
     * waits for the field's answer.
     */
    private fun joinWord() {
        if (!joinDue) return
        joinDue = false
        val target = target ?: return
        if (!field.offers || emojiQuery != null || caretMode) return
        val typed = composing
        val before = target.textBefore(CONTEXT_LOOKBACK)
        if (!before.endsWith(typed)) return
        val word = lettersAtEnd(before)
        if (word.length <= typed.length) return
        // As long as all that was looked at, it may go on before that: no word anyone types.
        if (word.length < before.length || before.length < CONTEXT_LOOKBACK) {
            if (target.takeUp(word)) {
                val hit = landings.toList()
                composing = word
                // Where the letters typed just now were hit is still known, of the others it is not.
                for (i in word.indices) landings[i] = hit.getOrNull(i - (word.length - typed.length))
                taken = true
                untouched = typed.isEmpty()
                return
            }
        }
        fragment = typed.isNotEmpty()
    }

    /** Nothing is offered, and nothing is being worked out. */
    private fun noSuggestions() {
        suggestDue = false
        suggestJob?.cancel()
        suggestJob = null
        if (suggestionsShown.isNotEmpty()) suggestionsShown = emptyList()
        emojiOffered = null
    }

    /**
     * Makes the lists as usual as the user's words are, of what was written so far, away from the
     * UI thread, where enough has changed since the last time or [at once][now].
     */
    private fun raise(now: Boolean = false) {
        val own = wordLists[language] ?: return
        val lists = listOfNotNull(language, otherLanguage).mapNotNull { language -> wordLists[language]?.let { language to it } }
        val same = lists.all { (language, list) -> raised[language]?.of === list }
        val changes = frequencies.changes
        val at = raised[language]?.changes ?: 0
        if (same && changes == at) return
        if (!now && (same && changes - at < RAISE_AFTER || raising?.isActive == true)) return
        raising?.cancel()
        val counts = frequencies.all()
        raising = launch {
            for ((language, list) in lists) {
                val made = withContext(background) {
                    // "die" is no English word used often because a German one is.
                    list.raised(if (list === own) counts else counts.filter { own.frequency(it.key) < 0 })
                }
                raised[language] = Raised(made, list, changes)
            }
        }
    }

    /** Has the lists of the languages written here read, where they are not yet. */
    private fun loadLanguages() {
        load(language)
        otherLanguage?.let(::load)
    }

    private fun load(language: KeyboardLanguage) {
        if (language in wordLists || !loading.add(language)) return
        launch {
            val list = withContext(background) { loadWords(language)?.plus(EverydayWords.of(language))?.also { it.prepareSwipes() } } ?: return@launch
            wordLists = wordLists + (language to list)
            raise()
            suggest()
        }
    }

    /** [word] in the case [typed] was written in: a capital first, or all capitals. */
    private fun casedLike(typed: String, word: String): String = when {
        typed.length > 1 && typed == typed.uppercase() && typed != typed.lowercase() -> word.uppercase()
        typed.first().isUpperCase() -> word.replaceFirstChar { it.uppercaseChar() }
        else -> word
    }

    private fun backspace(held: Boolean = false) {
        val target = target ?: return
        val query = emojiQuery
        if (query != null) {
            // With nothing typed left, a tap on the backspace ends the search; a held one stops there.
            if (query.isNotEmpty()) emojiQuery = query.dropLastCodePoint() else if (!held) endEmojiSearch()
            return
        }
        val undone = lastCorrection
        lastCorrection = null
        val was = own
        own = Own.None
        lastSpaceAt = NEVER
        if (was == Own.PointFromSpaces && composing.isEmpty() && target.textBefore(2) == ". ") {
            // Right after the point two spaces made: the two spaces come back.
            target.deleteBefore(2)
            target.commit("  ")
            suggest()
            updateAutoShift()
            return
        }
        if (swiped != null) {
            // Drawn in one go, taken back in one go; the space before it stays for the next.
            refused = refused + composing.lowercase()
            takenBack = null
            composing = ""
            target.compose("")
            joinDue = false
            if (target.textBefore(1) == " ") own = Own.SpaceAfterPick
            suggest()
        } else if (composing.isNotEmpty()) {
            takeBack()
            untouched = false
            composing = composing.dropLastCodePoint()
            target.compose(composing)
            suggest()
        } else if (undone != null && target.textBefore(undone.second.length + 1) == undone.second + " ") {
            // Right after a correction: the typed word comes back, and is kept from then on.
            corrected = null
            if (teaches) slips.forget(undone.first)
            target.deleteBefore(undone.second.codePointCount() + 1)
            target.commit(undone.first)
            // Also a word the list knows otherwise ("haus" kept against "Haus").
            if (field.remembers) {
                learned.record(undone.first, 2)
                // The one it was changed into was not written, nor after the word before it.
                frequencies.doubt(undone.second, 1)
                wordBefore(undone.first)?.let {
                    nextWords.takeBack(it, undone.second)
                    nextWords.record(it, undone.first)
                }
            }
        } else {
            // Further back than the word: what is typed now is not that word again.
            takenBack = null
            // A character as a reader counts it: an emoji goes whole, however many code points
            // it is made of (a family, a flag, a hand with its skin's colour).
            val before = target.textBefore(CHARACTER_LOOKBACK)
            val from = Graphemes.backspace(before, before.length)
            target.deleteBefore(if (before.isEmpty()) 1 else before.substring(from).codePointCount())
        }
        if (composing.isEmpty() && own == Own.None) {
            // Back at the end of a word: typed on, it is that word, and not one of its own.
            joinDue = true
            caretPut = false
            suggest()
        }
        updateAutoShift()
    }

    /** The word being typed is about to lose letters: the longest it was is what was meant to be a word. */
    private fun takeBack() {
        if (teaches && swiped == null && composing.length >= (takenBack?.letters?.length ?: 0)) takenBack = typedNow()
    }

    /** Deletes the word before the caret, with the spaces after it. */
    private fun deleteWord() {
        val target = target ?: return
        if (emojiQuery != null) {
            emojiQuery = ""
            return
        }
        own = Own.None
        lastSpaceAt = NEVER
        if (composing.isNotEmpty()) {
            takeBack()
            composing = ""
            target.compose("")
            suggest()
            updateAutoShift()
            return
        }
        takenBack = null
        val before = target.textBefore(WORD_LOOKBACK)
        if (before.isEmpty()) return
        target.deleteBefore(lastWord(before).codePointCount())
        suggest()
        updateAutoShift()
    }

    /** Shift comes by itself where the field wants a capital, and goes again where it does not. */
    private fun updateAutoShift() {
        if (shift == ShiftState.Locked) return
        val target = target ?: return
        val wanted = layer == Layer.Letters && emojiQuery == null && when (field.capitals) {
            Capitals.None -> false
            Capitals.All -> true
            Capitals.Words, Capitals.Sentences -> composing.isEmpty() && target.capitalHere()
        }
        if (wanted) {
            shift = ShiftState.Once
            autoShift = true
        } else if (autoShift) {
            shift = ShiftState.Off
            autoShift = false
        }
    }

    private companion object {
        const val LANGUAGE = "keyboard.language"
        const val BOTH_LANGUAGES = "keyboard.bothLanguages"
        const val ROW_HEIGHT = "keyboard.rowHeight"
        const val AUTO_CORRECT = "keyboard.autoCorrect"
        const val LEARN_SLIPS = "keyboard.learnSlips"
        const val POINT_AFTER_SPACES = "keyboard.pointAfterSpaces"
        const val SWIPES = "keyboard.swipes"
        const val OFFERS_COPIED = "keyboard.offersCopied"
        const val OFFERS_EMOJI = "keyboard.offersEmoji"
        const val NUMBER_ROW = "keyboard.numberRow"
        const val KEY_TICKS = "keyboard.keyTicks"
        const val KEY_TICK = "keyboard.keyTick"
        const val KEY_SOUNDS = "keyboard.keySounds"
        const val EMOJI_RECENT = "keyboard.emoji.recent"
        const val EMOJI_TONES = "keyboard.emoji.tones"
        // Five rows of eight.
        const val RECENT = 40
        const val FOUND = 48
        const val QUERY_LENGTH = 40

        // How long a word is that is offered its emoji before its space.
        const val EMOJI_WHILE_TYPED = 4
        const val NEVER = Long.MIN_VALUE
        // As LatinIME's: a second space this soon after the first is meant as a point.
        const val DOUBLE_SPACE_MILLIS = 1100L
        // What a point may follow besides letters and digits, and the signs a space goes behind.
        const val AFTER_WORD = ")]}\"'%\u201C\u201D\u2019\u00BB"
        const val CLOSING_SIGNS = ".,!?:;"

        // The signs a word drawn after them needs a space for, and those that need one after it.
        const val BEFORE_SPACE = ".,!?:;)]}%\u2026\u201D\u00BB"
        const val OPENING_SIGNS = "([{\u201E\u00AB"

        // How far a finger goes, in widths of its key, until it is no longer held for the
        // accents, and until it draws a word: out of the key and this far at least, further
        // right after another letter.
        const val SWIPE_MOVES = 0.45f
        const val SWIPE_LEAVES = 0.6f
        const val SWIPE_LEAST = 0.6f
        const val SWIPE_HASTY = 1.3f
        const val HASTY_MILLIS = 300L

        // After how many words more the list is made anew of how often the user writes them.
        const val RAISE_AFTER = 10

        // How often it is looked what a finger that draws would write.
        const val LOOK_MILLIS = 70L

        // How many words are looked for that a typed word may have been meant as.
        const val NEAR = 4

        // How many words are looked for that a stroke may mean, how many the user wrote after
        // the word before count as likelier, and by how much.
        const val SWIPED = 8
        const val FOLLOWING = 20
        const val FOLLOWS = 4f
        const val CHARACTER_LOOKBACK = 32
        const val LONG_PRESS_MILLIS = 350L
        const val DOUBLE_TAP_MILLIS = 300L
        // Held this long when the second letter comes, the shift is held on purpose.
        const val SHIFT_HOLD_MILLIS = 200L
        const val REPEAT_START_MILLIS = 400L
        const val REPEAT_MILLIS = 60L
        const val WORDS_AFTER = 15
        const val WORD_LOOKBACK = 64
        const val CONTEXT_LOOKBACK = 48
        // How far along the bar a slide begins, and how far the finger goes for one character
        // and for one line, in logical pixels: lines are further apart, as they are in a text.
        // After the frame that shows the key, on a screen of 60 Hz too.
        const val SUGGEST_AFTER_MILLIS = 30L
        const val IDLE_MILLIS = 2000L
        const val SLIDE_START = 28f
        const val CARET_STEP = 14f
        const val LINE_STEP = 26f
        // The backspace's finger takes a word more each time it is this much further to the left,
        // and gives it back once it is this much on the other side.
        const val WIPE_STEP = 28f
        const val WIPE_REST = 8f
        // How far a sweep may lean and still count for one direction only (about 35 degrees).
        const val SLANT = 0.7f
        // How near the window's edge a finger rests for the caret to go on, and every which
        // beat of the repeat it then takes a line.
        const val EDGE = 10f
        const val LINE_BEATS = 3
        const val TAP_POINTER = -100
        // A screen lower than this has no room for a keyboard as tall as an upright phone's.
        const val LOW = 480f
        // The most of the screen's height the keyboard takes, and the least a cap is tall.
        const val MOST_OF_SCREEN = 0.6f
        const val LOWEST_CAP = 30f
        val NEIGHBOURS = KeyboardLanguage.entries.associateWith { KeyNeighbours.of(it) }
    }
}

/**
 * A value in an entity of its own: the views that read it are drawn again when it changes, and
 * those that read only the rest of what it belongs to are not (a view depends on the entities
 * it read, not on single properties).
 */
private class Apart<T>(initial: T) : Entity() {
    var value: T by state(initial)
}

/** The letters [text] ends with, and the apostrophes among them ("geht's"); `""` where it ends with none. */
private fun lettersAtEnd(text: String): String {
    var start = text.length
    while (start > 0 && (text[start - 1].isLetter() || text[start - 1].toString().isApostrophe())) start--
    // An apostrophe that begins or ends it is a quote.
    while (start < text.length && !text[start].isLetter()) start++
    return if (start < text.length && text.last().isLetter()) text.substring(start) else ""
}

/**
 * Whether [word] ends where the caret is in a field that holds [text] around it, with its
 * selection from [start] to [end] there: one place, no letter after it. What
 * [TextTarget.takeUp] asks before it hands the word to the keyboard, which will replace it.
 */
fun endsWordAt(text: CharSequence, start: Int, end: Int, word: String): Boolean =
    start == end && start in word.length..text.length && text.subSequence(start - word.length, start).toString() == word &&
        (start == text.length || !text[start].isLetter())

/** Whether this is an apostrophe, the keys' straight one or a typeset one. */
internal fun String.isApostrophe(): Boolean = this == "'" || this == "\u2019"

private fun String.codePointCount(): Int {
    var count = 0
    var i = 0
    while (i < length) {
        i += if (this[i].isHighSurrogate() && i + 1 < length && this[i + 1].isLowSurrogate()) 2 else 1
        count++
    }
    return count
}

private fun String.dropLastCodePoint(): String {
    if (isEmpty()) return this
    val cut = if (length >= 2 && this[length - 1].isLowSurrogate() && this[length - 2].isHighSurrogate()) 2 else 1
    return dropLast(cut)
}
