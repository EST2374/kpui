package dev.kpui

/**
 * What kind of text an element takes, so that a soft keyboard offers the right help: Android's
 * keyboards correct and capitalise prose, and leave code alone.
 */
enum class TextKind {
    /** One line, as a text field holds: Enter finishes it. */
    Line,

    /**
     * One line that means what it says to the letter, as a [TextInput.literal] holds: a command,
     * an address, a user name. The keyboard neither corrects nor capitalises it, and Enter
     * finishes it. Suggestions, gesture typing and composing still work.
     */
    Literal,

    /** Several lines of prose, as a text area holds: corrections, capitals at sentence starts, Enter breaks the line. */
    Prose,

    /**
     * Several lines of code: Enter breaks the line, and the keyboard neither corrects words
     * nor capitalises them. Suggestions, gesture typing and composing still work.
     */
    Code,

    /**
     * One line of secret text, as a [TextInput.password] holds: the keyboard neither suggests,
     * corrects nor learns what is typed, and Enter finishes it.
     */
    Password,
}

/**
 * An element's text as an input method reads and edits it besides composing (Android's
 * keyboards read the words before the caret, select, and delete around it). [TextInput] is one;
 * an editor of its own, such as a code view, gives one with [Div.imeEditable], next to its
 * [Div.onComposition] and [Div.onTextInput].
 *
 * Offsets count UTF-16 code units from the start of the whole text. [imeText] may hold only the
 * part around the selection (see [ImeText.offset]), so that a file of a hundred thousand lines
 * is not copied for every key.
 */
interface ImeEditable {
    /** What kind of text this is, which picks the keyboard's behaviour. */
    val textKind: TextKind

    /** The text around the selection, with what is composed in place, the selection and the composition. */
    fun imeText(): ImeText

    /** Selects from [start] to [end], a caret when they are equal. Nothing is being composed when this is called. */
    fun imeSelect(start: Int, end: Int)

    /**
     * Makes the text from [start] to [end] what is composed, without changing it, and returns
     * that text: the next composition replaces it. The caret stays where it is if it is inside.
     * Nothing is being composed when this is called.
     */
    fun imeCompose(start: Int, end: Int): String

    /**
     * Deletes [before] characters before the selection and [after] after it, or around the
     * composition while there is one; the selection, and the composition, stay.
     */
    fun imeDelete(before: Int, after: Int)
}
