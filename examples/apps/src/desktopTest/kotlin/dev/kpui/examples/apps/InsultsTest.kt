package dev.kpui.examples.apps

import java.lang.management.ManagementFactory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** What the feedback form takes for an insult (Insults.kt), and what it must let through. */
class InsultsTest {
    private fun assertFinds(vararg texts: String) {
        assertEquals(emptyList(), texts.map { it to Insults.find(it) }.filter { it.second.size != 1 })
    }

    private fun assertPasses(vararg texts: String) {
        assertEquals(emptyList(), texts.map { it to Insults.find(it) }.filter { it.second.isNotEmpty() })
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
    fun threatsPutTogetherInAnyWay() {
        assertFinds(
            // Both languages in one sentence.
            "ich werde dich k1llen", "Ich k1lle dich", "ich will dich killen", "ich werde euch alle killen", "ich kill dich", "I will kill dich", "ich werde you killen",
            "ich werde kill you", "kill dich selbst", "killdich", "dichkillen", "kill dich", "ich murder dich", "i bring di um", "i werd di killen", "ich werde dich nochmal t\u00f6ten",
            // Spelled apart, stretched and starred.
            "ich werde dich k i l l e n", "ich werde dich kil len", "ich werde d1ch k!!!llen", "ich werde dich k*llen", "ich werde dich kiiillllen", "ich werde dich... killen",
            "ich werde dich ki11en", "ich werde dich k-i-l-l-e-n", "ich werde dich kill3n",
            "Ich werde dich umbringen", "ich bringe dich um", "ich br1nge euch alle um!", "Ich werde dich um bringen", "dich sollte man erschie\u00dfen", "erschiess dich",
            "ich steche dich ab", "ich mach dich kalt", "ich mache dich fertig", "ich schlage dich zusammen", "ich werde dich toeten", "ich werde deine Familie t\u00f6ten",
            "ich bringe deine Mutter um", "kill your family", "I'm gonna murder you", "i could kill you", "I am going to k1ll y0u", "I'll really stab you",
            "du wirst sterben", "ihr geh\u00f6rt erschossen", "you w1ll d1e", "ich wei\u00df wo du wohnst", "I know where you live", "ich tu dir weh", "ich schneide dir die Kehle durch",
            "ich werde dich in der Nacht killen", "i will find you and kill you", "you should be shot", "k y s", "ich hau dir auf die Fresse", "kill the developers", "ich werde sie alle t\u00f6ten",
            "Ich werde den Entwickler killen", "umbringen werde ich dich", "ich will euch alle umbringen", "ich ba11er dich ab",
        )
    }

    @Test
    fun whatOnlyLooksLikeAThreatPasses() {
        assertPasses(
            "Ich bitte dich, den Prozess zu killen", "Ich bitte euch den Dienst zu killen", "Can you kill the background process?", "If you kill the app, you lose the note",
            "After a force kill you lose everything", "I'll shoot you an email", "let me shoot you a message", "When you shoot a video", "Can you shoot in RAW?",
            "Ich will dich nicht verletzen, aber die App ist langsam", "Das bringt dich um den Schlaf", "Ich bringe dich um halb neun hin", "Leg dich um zehn hin",
            "Ich schlage dir vor, die Farbe zu \u00e4ndern", "Ich schlage euch eine Suche vor", "mach dich fertig", "Ich hoffe, ihr werdet das \u00e4ndern",
            "Ihr sollt die Widgets nicht sterben lassen", "This update will kill your battery", "it kills your battery", "kill your child process", "Danke euch! Kill the splash screen",
            "Ich mag euch. T\u00f6te bitte den Dienst", "Ich finde euch toll und die toten Pixel nerven", "Ihr werdet immer besser", "du wirst es sehen", "Meine Mutter mag die App",
            "Zeig deine Familie auf der Karte", "Kannst du dich um das Problem k\u00fcmmern", "Ich freue mich auf euch alle", "The task killer kills it", "you should add a dark mode",
            "Notification hangs, you have to restart", "Die App bringt euch viele Nutzer", "I hang up and you still ring", "a neck strap for you",
            "Der Timer schl\u00e4gt dich nicht tot", "Die Entwickler killen den Dienst", "the devs kill the app", "Ich bitte euch kill den Timer", "Der Hund meiner Mutter bellt",
            "This is killing me, please fix it", "Your app is dead slow", "You're dead right about the colors", "if u kill it u lose data", "Du musst die App t\u00f6ten",
            "Ich mache alle Apps zu, bevor ich alle t\u00f6te", "Der Alarm sollte dich um acht wecken", "Ihr solltet den Dienst neu starten", "Di 24.12. um 8",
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

    /**
     * How long this thread worked on [block]: what else the machine does does not count, and a CI
     * runner does a lot beside this. The limits are wide, since a runner that has not compiled
     * the code yet needs up to thirteen seconds for a piece; what went wrong here once took hours.
     */
    private inline fun millisOf(block: () -> Unit): Long {
        val threads = ManagementFactory.getThreadMXBean()
        val start = threads.currentThreadCpuTime
        block()
        return (threads.currentThreadCpuTime - start) / 1_000_000
    }

    @Test
    fun aLongTextTakesNoTime() {
        for (piece in listOf("kill ", "k ", "1", "1 ", "* ", "l", "i.", "a-", "*", "halt die ", "k*", "dich ", "ich dich kill ", "d i c h ", "Die App ist gut. ")) {
            val millis = millisOf { Insults.find(piece.repeat(8000 / piece.length)) }
            assertTrue(millis < 60_000, "\"$piece\" took $millis ms")
        }
        // Stars that may be any letter, between two that hold them together.
        val stars = millisOf { for (letter in 'a'..'z') Insults.find(letter + "*".repeat(300) + "x") }
        assertTrue(stars < 60_000, "stars took $stars ms")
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
