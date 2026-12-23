package dev.kpui.examples.apps

import kotlin.test.Test
import kotlin.test.assertEquals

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
        )
    }
}
