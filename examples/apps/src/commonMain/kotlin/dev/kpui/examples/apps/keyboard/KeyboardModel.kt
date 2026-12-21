package dev.kpui.examples.apps.keyboard

import dev.kpui.Entity
import dev.kpui.SettingsStore
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlin.math.abs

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

    /** Moves the caret [steps] characters, to the right when positive. */
    fun moveCaret(steps: Int)

    /** Whether the field wants a capital at the caret now (a sentence's start). */
    fun capitalHere(): Boolean

    /**
     * Does what the action key says: sends, searches, goes to the next field; [ActionKey.Enter]
     * is a new line, or the Enter key where the field has only one.
     */
    fun perform(action: ActionKey)

    /** The tick of a key, as the phone's settings want it (K4's haptics). */
    fun keyFeedback() {}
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

/**
 * A field as the keyboard sees it. [learns] is false for passwords and for fields that say
 * `IME_FLAG_NO_PERSONALIZED_LEARNING`: the keyboard then remembers nothing typed there.
 */
data class KeyboardField(
    val kind: FieldKind = FieldKind.Text,
    val action: ActionKey = ActionKey.Enter,
    val capitals: Capitals = Capitals.Sentences,
    val learns: Boolean = true,
) {
    /** Whether letters are composed into words (later: suggested and corrected). */
    val composes: Boolean get() = kind == FieldKind.Text || kind == FieldKind.Email || kind == FieldKind.Url
}

/** The state of the shift key. */
enum class ShiftState { Off, Once, Locked }

/** The alternates of a long-pressed key, with the one the finger is on. */
data class Alternates(val pointer: Int, val key: Key, val choices: List<String>, val chosen: Int)

/**
 * The soft keyboard (APPS-ROADMAP.md, W10): what each key does when a finger goes down, moves
 * and lifts. Letters are written as the finger comes down (K15: within the frame the touch came
 * in); a long press on a key with alternates then offers them, and the one chosen replaces the
 * letter. Words are composed while typed ([TextTarget.compose]) and kept with a space or a
 * sign, so that suggestions can work on them later.
 *
 * Fingers are told apart by the host's pointer id, so the next key may go down before the last
 * is up.
 */
class KeyboardModel(private val settings: SettingsStore = SettingsStore.inMemory()) : Entity() {
    /** Where text goes; set by the host for each field ([start]). */
    var target: TextTarget? = null
        private set

    /** The field the keyboard types into. */
    var field: KeyboardField by state(KeyboardField())
        private set

    /** The layer shown. */
    var layer: Layer by state(Layer.Letters)
        private set

    /** The shift key's state. */
    var shift: ShiftState by state(ShiftState.Off)
        private set

    private var languageName: String by saved(LANGUAGE, KeyboardLanguage.German.name, settings)

    /** The language of the letters. */
    val language: KeyboardLanguage
        get() = KeyboardLanguage.entries.firstOrNull { it.name == languageName } ?: KeyboardLanguage.German

    /** How tall a row of keys is, in logical pixels; changed in the keyboard's settings. */
    var rowHeight: Float by saved(ROW_HEIGHT, 50f, settings)

    /** The keys of the layer shown. */
    val rows: Rows get() = keyRows(layer, language, this.field)

    /** The keys fingers hold now, by pointer, for their previews. */
    var held: Map<Int, Key> by state(emptyMap())
        private set

    /** The alternates a long press brought up, or `null`. */
    var alternates: Alternates? by state(null)
        private set

    /** The word being typed, shown underlined in the field. */
    var composing: String = ""
        private set

    // A finger on a key: where it came down, and what its key did since.
    private class Press(val key: Key, val downX: Float) {
        var job: Job? = null
        var slid = 0
        var typed = ""
    }

    private val presses = HashMap<Int, Press>()

    // The shift key's last tap, for a double tap that locks it, and whether shift came by itself.
    private var lastShiftTap = Long.MIN_VALUE
    private var autoShift = false

    /** The keyboard comes up for [field], writing to [target]. */
    fun start(field: KeyboardField, target: TextTarget) {
        this.target = target
        this.field = field
        cancelAll()
        composing = ""
        layer = when (field.kind) {
            FieldKind.Number -> Layer.Numbers
            FieldKind.Phone -> Layer.Phone
            else -> Layer.Letters
        }
        shift = ShiftState.Off
        updateAutoShift()
    }

    /** The keyboard went away, or the field lost its focus. */
    fun finish() {
        cancelAll()
        if (composing.isNotEmpty()) target?.finishComposing()
        composing = ""
        target = null
    }

    /**
     * The app moved the caret or changed the text by itself (a tap into the field): the word
     * being typed is kept where it is, and the shift follows the new place.
     */
    fun selectionMoved() {
        if (composing.isNotEmpty()) {
            target?.finishComposing()
            composing = ""
        }
        updateAutoShift()
    }

    /** A finger [pointer] came down on [key] at [x] (window coordinates) at [timeMillis]. */
    fun down(pointer: Int, key: Key, x: Float, timeMillis: Long) {
        val target = target ?: return
        presses.remove(pointer)?.job?.cancel()
        val press = Press(key, x)
        presses[pointer] = press
        held = held + (pointer to key)
        target.keyFeedback()
        when (key.kind) {
            KeyKind.Char -> {
                press.typed = type(key)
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
                backspace()
                press.job = launch {
                    delay(REPEAT_START_MILLIS)
                    var repeats = 0
                    while (true) {
                        if (repeats++ < WORDS_AFTER) backspace() else deleteWord()
                        delay(REPEAT_MILLIS)
                    }
                }
            }
            KeyKind.Shift -> {
                shift = when {
                    shift == ShiftState.Locked -> ShiftState.Off
                    lastShiftTap != Long.MIN_VALUE && timeMillis - lastShiftTap <= DOUBLE_TAP_MILLIS -> ShiftState.Locked
                    shift == ShiftState.Once && !autoShift -> ShiftState.Off
                    else -> ShiftState.Once
                }
                autoShift = false
                lastShiftTap = timeMillis
            }
            KeyKind.Layer -> {
                layer = key.layer ?: Layer.Letters
                if (layer == Layer.Letters) updateAutoShift()
            }
            KeyKind.Language -> {
                val all = KeyboardLanguage.entries
                languageName = all[(all.indexOf(language) + 1) % all.size].name
            }
            KeyKind.Space, KeyKind.Action -> Unit
        }
    }

    /** Finger [pointer] moved to [x], [y]: a slide along the space bar, or through alternates. */
    fun move(pointer: Int, x: Float, y: Float) {
        val press = presses[pointer] ?: return
        val dx = x - press.downX
        val shown = alternates
        if (shown != null && shown.pointer == pointer) {
            // The last, hinted on the key, is chosen first; the finger moves from there.
            val steps = kotlin.math.floor(dx / ALTERNATE_WIDTH + 0.5f).toInt()
            val chosen = (shown.choices.lastIndex + steps).coerceIn(0, shown.choices.lastIndex)
            if (chosen != shown.chosen) alternates = shown.copy(chosen = chosen)
            return
        }
        if (press.key.kind == KeyKind.Space) {
            if (press.slid == 0 && abs(dx) < SLIDE_START) return
            val steps = (dx / SLIDE_STEP).toInt()
            if (steps != press.slid) {
                val target = target ?: return
                if (composing.isNotEmpty()) {
                    target.finishComposing()
                    composing = ""
                }
                target.moveCaret(steps - press.slid)
                press.slid = steps
                // A slide that came back to where it began still was one: no space.
                press.typed = "slid"
            }
        }
    }

    /** Finger [pointer] lifted. */
    fun up(pointer: Int) {
        val press = presses.remove(pointer) ?: return
        press.job?.cancel()
        held = held - pointer
        val target = target ?: return
        val shown = alternates
        if (shown != null && shown.pointer == pointer) {
            alternates = null
            replaceTyped(press.typed, shown.choices[shown.chosen])
            return
        }
        when (press.key.kind) {
            KeyKind.Space -> if (press.typed.isEmpty()) {
                endWord()
                target.commit(" ")
                updateAutoShift()
            }
            KeyKind.Action -> {
                endWord()
                target.perform(field.action)
                updateAutoShift()
            }
            else -> Unit
        }
    }

    /** The system took finger [pointer]'s touch: what it typed stays, nothing more happens. */
    fun cancel(pointer: Int) {
        val press = presses.remove(pointer) ?: return
        press.job?.cancel()
        held = held - pointer
        if (alternates?.pointer == pointer) alternates = null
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
    }

    /** [text] as shift wants it: `ß` has no capital of its own here. */
    private fun cased(text: String): String = if (shift == ShiftState.Off || text == "ß") text else text.uppercase()

    /** Types [key]'s character and answers what was typed. */
    private fun type(key: Key): String {
        val target = target ?: return ""
        val text = cased(key.text)
        val letter = text.all { it.isLetter() }
        if (field.composes && letter) {
            composing += text
            target.compose(composing)
        } else {
            endWord()
            target.commit(text)
        }
        if (shift == ShiftState.Once) {
            shift = ShiftState.Off
            autoShift = false
        }
        if (!letter) updateAutoShift()
        return text
    }

    /** Puts [replacement] where [typed] was just typed: a long press's alternate. */
    private fun replaceTyped(typed: String, replacement: String) {
        val target = target ?: return
        if (composing.endsWith(typed) && typed.isNotEmpty()) {
            composing = composing.dropLast(typed.length)
            if (field.composes && replacement.all { it.isLetter() }) {
                composing += replacement
                target.compose(composing)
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

    /** Keeps the word being typed as it is. */
    private fun endWord() {
        if (composing.isEmpty()) return
        target?.finishComposing()
        composing = ""
    }

    private fun backspace() {
        val target = target ?: return
        if (composing.isNotEmpty()) {
            composing = composing.dropLastCodePoint()
            target.compose(composing)
        } else {
            target.deleteBefore(1)
        }
        updateAutoShift()
    }

    /** Deletes the word before the caret, with the spaces after it. */
    private fun deleteWord() {
        val target = target ?: return
        if (composing.isNotEmpty()) {
            composing = ""
            target.compose("")
            updateAutoShift()
            return
        }
        val before = target.textBefore(WORD_LOOKBACK)
        if (before.isEmpty()) return
        var end = before.length
        while (end > 0 && before[end - 1].isWhitespace()) end--
        var start = end
        while (start > 0 && !before[start - 1].isWhitespace()) start--
        val count = before.substring(start).codePointCount().coerceAtLeast(1)
        target.deleteBefore(count)
        updateAutoShift()
    }

    /** Shift comes by itself where the field wants a capital, and goes again where it does not. */
    private fun updateAutoShift() {
        if (shift == ShiftState.Locked) return
        val target = target ?: return
        val wanted = layer == Layer.Letters && when (field.capitals) {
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
        const val ROW_HEIGHT = "keyboard.rowHeight"
        const val LONG_PRESS_MILLIS = 350L
        const val DOUBLE_TAP_MILLIS = 300L
        const val REPEAT_START_MILLIS = 400L
        const val REPEAT_MILLIS = 60L
        const val WORDS_AFTER = 15
        const val WORD_LOOKBACK = 64
        const val SLIDE_START = 16f
        const val SLIDE_STEP = 12f
        const val ALTERNATE_WIDTH = 36f
        const val TAP_POINTER = -100
    }
}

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
