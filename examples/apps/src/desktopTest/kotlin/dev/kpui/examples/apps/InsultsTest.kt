package dev.kpui.examples.apps

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** What the feedback form takes for an insult (Insults.kt), and what it must let through. */
class InsultsTest {
    private fun assertFinds(vararg texts: String) {
        for (text in texts) assertEquals(1, Insults.find(text).size, "\"$text\" -> ${Insults.find(text)}")
    }

    private fun assertPasses(vararg texts: String) {
        for (text in texts) assertEquals(emptyList(), Insults.find(text), text)
    }

    @Test
    fun insultsInGermanAndEnglish() {
        assertFinds(
            "Du Arschloch", "ihr VOLLIDIOTEN!", "Scheiße, schon wieder weg", "scheissapp", "so ein Bl\u00f6dmann",
            "you are all morons", "what a shitty app", "fucking thing", "Halt's Maul", "Verpiss dich.",
        )
    }

    @Test
    fun theUsualDisguises() {
        assertFinds(
            "Arschl0ch", "Arschl*ch", "f*ck", "f**k", "F***", "Sch***", "sch***e", "sh!t", "\$hit", "b1tch", "fuuuuck",
            "Hurensoooohn", "f u c k", "i.d.i.o.t", "Idi\u200Bot", "*Idiot*", "@Idiot",
        )
    }

    @Test
    fun threatsAndPhrasesHoweverTheyAreWritten() {
        assertFinds(
            "kill yourself", "k1ll yours3lf", "K!LL YOURSELF", "ki11 yourse1f", "k*ll yourself", "k i l l yourself", "k 1 l l y o u r s e l f", "killyourself",
            "kiiilll yourseeelf", "kill.yourself", "kill\nyourself", "please go kill urself now", "I'll k1ll you", "g0 t0 h3ll", "h0pe you d1e",
            "Bring dich um!", "br1ng d1ch um", "Bringt euch um", "Geh st3rben", "Ich t\u00f6te dich", "ich t0te d1ch", "H4lt d1e Fr3sse", "h4lts m4ul", "Verp1ss d1ch",
            "f4hr zur H\u00f6lle", "v3rrecke", "ST1RB", "piece of sh1t", "h\u00e4ng dich auf",
        )
    }

    @Test
    fun moreDisguises() {
        assertFinds(
            "1diot", "id1ot", "I d 1 o t", "s o i d i o t", "id-iot", "a.rsch", "ni99er", "8itch", "sch€isse", "5ch3iss3", "Sch3iß App", "Vo11idiot", "wh0re",
            "\u0456diot", "\u00eddi\u00f3t", "fvck", "phuck", "@rschl0ch", "f|ck", "b!tch!!",
        )
    }

    @Test
    fun whatIsNamedIsWhatWasWritten() {
        assertEquals(listOf("k1ll yours3lf"), Insults.find("well, k1ll yours3lf!"))
        assertEquals(listOf("Halt's Maul"), Insults.find("Ach, Halt's Maul."))
        assertEquals(listOf("piece of shit"), Insults.find("This piece of shit"), "the word in it is not named again")
        assertEquals(listOf("Idiot", "leck mich am Arsch"), Insults.find("Idiot, leck mich am Arsch"))
    }

    @Test
    fun aLongTextTakesNoTime() {
        for (piece in listOf("kill ", "k ", "1", "1 ", "* ", "l", "i.", "a-", "*", "halt die ", "k*", "Die App ist gut. ")) {
            val start = System.nanoTime()
            Insults.find(piece.repeat(8000 / piece.length))
            val millis = (System.nanoTime() - start) / 1_000_000
            assertTrue(millis < 1_000, "\"$piece\" took $millis ms")
        }
    }

    @Test
    fun eachWordOnceAsItWasWritten() {
        assertEquals(listOf("Idioten", "Schei\u00dfe"), Insults.find("Idioten, Idioten! Schei\u00dfe."))
    }

    @Test
    fun honestAngerAndHarmlessWordsPass() {
        assertPasses(
            "Die App ist dumm und nervt, so ein Mist.", "Das ist bl\u00f6d gel\u00f6st, echt Bl\u00f6dsinn", "This is terrible, I hate it!!!",
            "Der Barsch im Rheinmarsch", "Uhren aus Scunthorpe", "eine dicke Linie, zu dick", "Pik Ass", "the class passes an assertion",
            "Mongo und MongoDB", "Der Knopf behindert die Sicht", "shiitake, shitake", "Nigeria und Niger", "der Mixer", "Fickle, Grafik",
            "a*b*c und 3*4", "**wichtig** und *kursiv*", "Schritt 1! Dann 2!", "A B C D E", "anna@example.org", "\$100 und 50\$", "Zoooom", "",
            // What a report says of an app, near the threats.
            "Die App stirbt nach 5 Minuten", "the app dies in the background", "Android kills the process, it kills itself", "kill your cache", "skill yourself up",
            "Ich bring dich um 8 nach Hause", "Bring dich um 18 Uhr hin", "Go to hello world", "go die App ist super", "I will kill the app", "Der Akku ist tot",
            "Win11 und H264 mit 1080p", "Push-it", "Wix-Erweiterung", "S24, A55 und X1", "v1.2.3-beta", "z.B. i.d.R. u.s.w.", "Es h\u00e4ngt sich auf", "Leck im Ger\u00e4t",
            "Ich halte die Maus", "1l Milch, 2l Saft", "ill", "F1 F2 F3 F4", "Привет, приложение отличное",
        )
    }
}
