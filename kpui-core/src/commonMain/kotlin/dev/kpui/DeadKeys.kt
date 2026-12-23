package dev.kpui

/**
 * The dead keys of a hardware keyboard for a host whose platform reports them as keys rather
 * than through an input method (Android's `KeyEvent`): `^`, `´` and `` ` `` on a German
 * keyboard type nothing themselves and put their accent on the next character. [combine] is
 * the platform's table (Android's `KeyEvent.getDeadChar`): the accented character, or 0 where
 * the two do not combine.
 */
internal class DeadKeys(private val combine: (accent: Int, char: Int) -> Int) {
    /** The accent of the dead key pressed last, or 0. */
    private var accent = 0

    /** A dead key with [accent] was pressed: it types nothing yet. */
    fun dead(accent: Int) {
        this.accent = accent
    }

    /**
     * What a key with the code point [char] types, with a pending accent before it: "ê" after
     * `^` and `e`, "^" after `^` and the space bar, both after `^` and a letter that takes no
     * accent. Empty for a control character or what is no code point, which also drop the accent.
     */
    fun typed(char: Int): String {
        val pending = accent
        accent = 0
        if (char < 0x20 || char in 0x7F..0x9F || char > 0x10FFFF || char in 0xD800..0xDFFF) return ""
        if (pending == 0) return codePointString(char)
        if (char == ' '.code) return codePointString(pending)
        val composed = combine(pending, char)
        return if (composed != 0) codePointString(composed) else codePointString(pending) + codePointString(char)
    }
}
