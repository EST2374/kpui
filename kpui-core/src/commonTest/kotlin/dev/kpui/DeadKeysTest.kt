package dev.kpui

import kotlin.test.Test
import kotlin.test.assertEquals

class DeadKeysTest {
    // A small table as Android's would answer: ^ and ´ on the vowels.
    private val keys = DeadKeys { accent, char ->
        when (accent.toChar() to char.toChar()) {
            '^' to 'e' -> 'ê'.code
            '´' to 'e' -> 'é'.code
            '^' to 'a' -> 'â'.code
            else -> 0
        }
    }

    @Test
    fun aDeadKeyPutsItsAccentOnTheNextCharacter() {
        keys.dead('^'.code)
        assertEquals("ê", keys.typed('e'.code))
        // The accent is used up.
        assertEquals("e", keys.typed('e'.code))
        keys.dead('´'.code)
        assertEquals("é", keys.typed('e'.code))
    }

    @Test
    fun aDeadKeyFollowedByTheSpaceBarOrALetterWithoutTheAccentTypesTheAccentItself() {
        keys.dead('^'.code)
        assertEquals("^", keys.typed(' '.code))
        keys.dead('^'.code)
        assertEquals("^x", keys.typed('x'.code))
        // A second dead key replaces the first.
        keys.dead('´'.code)
        keys.dead('^'.code)
        assertEquals("â", keys.typed('a'.code))
    }

    @Test
    fun controlCharactersAndWhatIsNoCodePointTypeNothing() {
        assertEquals("", keys.typed('\n'.code))
        assertEquals("", keys.typed(0x8000_005E.toInt()))
        assertEquals("", keys.typed(0xD800))
        keys.dead('^'.code)
        assertEquals("", keys.typed(0x1B))
        assertEquals("e", keys.typed('e'.code), "a control character drops the accent")
        assertEquals("😀", keys.typed(0x1F600))
    }
}
