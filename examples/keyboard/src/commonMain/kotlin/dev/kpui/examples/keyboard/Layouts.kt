package dev.kpui.examples.keyboard

/** What a key does. */
enum class KeyKind {
    /** Types its [Key.text]; capitals with shift. */
    Char,

    /** Capitals for the next letter, or all of them while locked. */
    Shift,

    /** Deletes before the caret; held, it repeats and then deletes whole words. */
    Backspace,

    /** A space; slid along or held, it moves the caret instead, by characters and by lines. */
    Space,

    /** Enter, or what the field asks for: Send, Search, Go, Next, Done. */
    Action,

    /** Shows another layer ([Key.layer]): symbols, letters again. */
    Layer,

    /** Opens the keyboard's settings, where its language is chosen too. */
    Settings,

    /** A key of the code row that is not a character: Tab, Esc, an arrow ([Key.edit]). */
    Edit,

    /** Ctrl for the next key, in the code row. */
    Control,

    /** Among the emoji: brings the letters up to find an emoji by its name. */
    EmojiSearch,
}

/** The keys of the code row that are no characters, as a hardware keyboard sends them. */
enum class EditKey { Tab, Escape, Left, Up, Down, Right }

/**
 * One key of a layout. [width] is relative to a letter key; [alternates] come up on a long
 * press, as `€` on `e` and `ß` on `s`; [id] names it for tests and screen readers.
 */
class Key(
    val kind: KeyKind,
    val text: String = "",
    val label: String = text,
    val width: Float = 1f,
    val alternates: List<String> = emptyList(),
    val layer: Layer? = null,
    val edit: EditKey? = null,
    val id: String = when (kind) {
        KeyKind.Char -> "key-$text"
        KeyKind.Layer -> "key-layer-${layer?.name?.lowercase()}"
        KeyKind.Edit -> "key-${edit?.name?.lowercase()}"
        else -> "key-${kind.name.lowercase()}"
    },
) {
    override fun toString() = id
}

/**
 * A set of keys that is shown at once. [Emoji] is the emoji in their parts above one row of
 * keys ([EmojiGroup], [KeyboardModel.emojiShown]).
 */
enum class Layer { Letters, Symbols, MoreSymbols, Numbers, Phone, Emoji }

/** The languages whose letters the keyboard has. */
enum class KeyboardLanguage(val label: String) {
    German("Deutsch"),
    English("English"),
}

/** The keys of a layer, row by row; [Key.width] makes a row as wide as the others. */
typealias Rows = List<List<Key>>

private fun chars(row: String, alternates: Map<String, List<String>> = emptyMap()): List<Key> =
    row.map { Key(KeyKind.Char, it.toString(), alternates = alternates[it.toString()].orEmpty()) }

/**
 * What a long press offers, the last first: it is hinted in the key's corner and chosen
 * unless the finger moves (`ä` on `a`, `ß` on `s`, `€` on `e`).
 */
private val accents = mapOf(
    "a" to listOf("à", "á", "â", "ã", "å", "æ", "ä"),
    "e" to listOf("é", "è", "ê", "ë", "€"),
    "i" to listOf("í", "ì", "î", "ï"),
    "o" to listOf("ó", "ò", "ô", "õ", "ø", "œ", "ö"),
    "u" to listOf("ú", "ù", "û", "ü"),
    "s" to listOf("ś", "š", "ß"),
    "c" to listOf("ç", "ć", "č"),
    "n" to listOf("ñ", "ń"),
    "y" to listOf("ý", "ÿ"),
    "z" to listOf("ž", "ź", "ż"),
    "l" to listOf("ł"),
    "." to listOf("…", ":", ";", "!", "?"),
    "," to listOf("'", "\"", "-"),
)

private val digits = chars("1234567890", mapOf("1" to listOf("¹", "½"), "2" to listOf("²"), "3" to listOf("³"), "0" to listOf("°")))

/**
 * The row below the letters: symbols, the emoji (in a field of text), a comma (an `@` in an
 * e-mail field, a `/` in a URL), the space, a point and the action key. No key here changes the
 * language: hit by accident, every letter after it is another one. That is in the settings, whose
 * key ([settings]) stands on the last page of signs, where no thumb passes while it types.
 */
private fun bottomRow(field: KeyboardField, letters: Boolean, settings: Boolean = false): List<Key> {
    val comma = when (field.kind) {
        FieldKind.Email -> Key(KeyKind.Char, "@")
        FieldKind.Url -> Key(KeyKind.Char, "/")
        else -> Key(KeyKind.Char, ",", alternates = accents.getValue(","))
    }
    val switch = if (letters) Key(KeyKind.Layer, label = "?123", layer = Layer.Symbols, width = 1.5f) else Key(KeyKind.Layer, label = "ABC", layer = Layer.Letters, width = 1.5f)
    return listOfNotNull(
        switch,
        if (settings) Key(KeyKind.Settings) else null,
        // Where people write to each other; an address, a password or code takes none.
        if (letters && field.kind == FieldKind.Text) Key(KeyKind.Layer, label = "☺", layer = Layer.Emoji) else null,
        comma,
        Key(KeyKind.Space, " ", label = "", width = if (settings) 4f else 5f),
        Key(KeyKind.Char, ".", alternates = accents.getValue(".")),
        Key(KeyKind.Action, width = 1.5f),
    )
}

/**
 * The row above the letters in a field of code (`TextKind.Code`, kpui's editor), in the place of
 * the suggestions: Esc, Tab, Ctrl, the arrows and the brackets.
 */
val codeRow: List<Key> = listOf(
    Key(KeyKind.Edit, label = "Esc", edit = EditKey.Escape, width = 1.3f),
    Key(KeyKind.Edit, label = "Tab", edit = EditKey.Tab, width = 1.3f),
    Key(KeyKind.Control, label = "Ctrl", width = 1.3f),
    Key(KeyKind.Edit, label = "←", edit = EditKey.Left),
    Key(KeyKind.Edit, label = "↑", edit = EditKey.Up),
    Key(KeyKind.Edit, label = "↓", edit = EditKey.Down),
    Key(KeyKind.Edit, label = "→", edit = EditKey.Right),
) + chars("(){}[]")

/**
 * The letters' first row. Without the row of digits above it, each of its first ten letters has
 * its digit on a long press, hinted in the key's corner and chosen first.
 */
private fun firstRow(row: String, numberRow: Boolean): List<Key> = row.mapIndexed { i, char ->
    val letter = char.toString()
    val own = accents[letter].orEmpty()
    Key(KeyKind.Char, letter, alternates = if (numberRow || i >= 10) own else own + ((i + 1) % 10).toString())
}

private fun firstTwo(first: List<Key>, second: List<Key>, low: Boolean): Rows = if (low) listOf(first + second) else listOf(first, second)

/**
 * The rows of [layer] in [language] for [field]; the letters with the digits in a row above
 * them, or without it when [numberRow] is off. [low] is for a phone held sideways, with much
 * room beside each other and little above: the signs' first two rows stand in one.
 */
fun keyRows(layer: Layer, language: KeyboardLanguage, field: KeyboardField, numberRow: Boolean = true, low: Boolean = false): Rows = when (layer) {
    Layer.Letters -> listOfNotNull(
        digits.takeIf { numberRow },
        firstRow(if (language == KeyboardLanguage.German) "qwertzuiopü" else "qwertyuiop", numberRow),
        chars(if (language == KeyboardLanguage.German) "asdfghjklöä" else "asdfghjkl", accents),
        listOf(Key(KeyKind.Shift, width = 1.5f)) + chars(if (language == KeyboardLanguage.German) "yxcvbnm" else "zxcvbnm", accents) +
            Key(KeyKind.Backspace, width = 1.5f),
        bottomRow(field, letters = true),
    )
    Layer.Symbols -> firstTwo(digits, chars("@#€_&-+()/"), low) + listOf(
        chars("*\"':;!?%"),
        listOf(Key(KeyKind.Layer, label = "=\\<", layer = Layer.MoreSymbols, width = 1.5f)) + chars("$<>[]=") + Key(KeyKind.Backspace, width = 1.5f),
        bottomRow(field, letters = false),
    )
    Layer.MoreSymbols -> firstTwo(chars("~`|•√π÷×¶∆"), chars("£¥¢^°{}\\§"), low) + listOf(
        chars("©®™✓«»„“"),
        listOf(Key(KeyKind.Layer, label = "?123", layer = Layer.Symbols, width = 1.5f)) + chars("…·–—¿¡") + Key(KeyKind.Backspace, width = 1.5f),
        bottomRow(field, letters = false, settings = true),
    )
    // The emoji themselves are no keys (the view shows them in a grid that scrolls); below
    // them: back to the letters, the search, a space, the backspace and the action key.
    Layer.Emoji -> listOf(
        listOf(
            Key(KeyKind.Layer, label = "ABC", layer = Layer.Letters, width = 1.5f),
            Key(KeyKind.EmojiSearch, width = 1.5f),
            Key(KeyKind.Space, " ", label = "", width = 4f),
            Key(KeyKind.Backspace, width = 1.5f),
            Key(KeyKind.Action, width = 1.5f),
        ),
    )
    Layer.Numbers -> listOf(
        chars("123") + Key(KeyKind.Char, "-"),
        chars("456") + Key(KeyKind.Char, ","),
        chars("789") + Key(KeyKind.Backspace),
        listOf(Key(KeyKind.Char, "."), Key(KeyKind.Char, "0"), Key(KeyKind.Space, " ", label = ""), Key(KeyKind.Action)),
    )
    Layer.Phone -> listOf(
        chars("123") + Key(KeyKind.Char, "-"),
        chars("456") + Key(KeyKind.Space, " ", label = ""),
        chars("789") + Key(KeyKind.Backspace),
        listOf(Key(KeyKind.Char, "*", alternates = listOf("(", ")")), Key(KeyKind.Char, "0", alternates = listOf("+")), Key(KeyKind.Char, "#"), Key(KeyKind.Action)),
    )
}
