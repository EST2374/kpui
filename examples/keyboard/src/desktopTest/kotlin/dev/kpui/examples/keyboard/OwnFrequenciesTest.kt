package dev.kpui.examples.keyboard

import dev.kpui.*
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertSame
import kotlin.test.assertTrue

/** W10 of APPS-ROADMAP.md: words the user writes often are as usual to the keyboard as they are to the user. */
class OwnFrequenciesTest {
    private val clock = VirtualClock()
    private val saved = Kpui.uiDispatcher

    init {
        Kpui.uiDispatcher = clock
    }

    @AfterTest
    fun restore() {
        Kpui.uiDispatcher = saved
    }

    private val list = WordList(
        listOf(
            "Trainer" to 130, "Training" to 110, "trainiert" to 120, "trainieren" to 115, "das" to 195, "dass" to 179, "und" to 209,
            "Schlampe" to 0, "Frage" to 160, "frage" to 120, "ist" to 197, "wir" to 200,
        ),
    )
    private val settings = SettingsStore.inMemory()
    private var now = 0L

    private fun keyboard() = KeyboardModel(settings, background = clock).apply { wordLists = mapOf(KeyboardLanguage.German to list) }

    private fun KeyboardModel.on(field: FakeField, learns: Boolean = true) = start(KeyboardField(capitals = Capitals.None, learns = learns), field)

    private fun KeyboardModel.type(text: String) {
        for (c in text) {
            now += 400
            val key = rows.flatten().first { it.id == if (c == ' ') "key-space" else "key-$c" }
            down(0, key, 0f, now)
            up(0)
            clock.advance(60)
        }
    }

    private fun KeyboardModel.offeredFor(text: String): List<String> {
        val field = FakeField()
        on(field)
        clock.advance(60)
        type(text)
        return suggestions.map { it.word }
    }

    @Test
    fun aWordWrittenOftenIsOfferedBeforeOneOthersWriteMore() {
        val model = keyboard()
        assertFalse("Training" in model.offeredFor("tra"), "the fourth of four")
        model.on(FakeField())
        model.type("training training training ")
        assertTrue("Training" in model.offeredFor("tra"), "${model.suggestions}")
        assertEquals(1, model.ownFrequencies)
        // And in the next days.
        model.finish()
        assertTrue("Training" in keyboard().offeredFor("tra"))
    }

    @Test
    fun aPrivateFieldTeachesNothing() {
        val model = keyboard()
        model.on(FakeField(), learns = false)
        model.type("training training training ")
        assertEquals(0, model.ownFrequencies)
        assertFalse("Training" in model.offeredFor("tra"))
    }

    @Test
    fun whatIsForgottenCountsNoMore() {
        val model = keyboard()
        for (forget in listOf<() -> Unit>({ model.forget("Training") }, { model.forgetAll() })) {
            model.on(FakeField())
            model.type("training training training ")
            assertTrue("Training" in model.offeredFor("tra"))
            forget()
            assertEquals(0, model.ownFrequencies)
            assertFalse("Training" in model.offeredFor("tra"))
        }
    }

    @Test
    fun ofTwoWordsWithTheSameStrokeTheUsersOwnComesFirst() {
        val raised = list.raised(mapOf("dass" to 800, "wir" to 60))
        assertTrue(raised.frequency("dass") > raised.frequency("das"))
        val keys = KeyNeighbours.of(KeyboardLanguage.German)
        fun drawn(words: WordList): List<String> {
            val stroke = Stroke()
            fun x(c: Char) = (keys.columnOf(c) - keys.columnOf('d')) * 35f
            fun y(c: Char) = (keys.rowOf(c) - keys.rowOf('d')) * 56f
            stroke.begin(0f, 0f)
            for ((a, b) in listOf('d' to 'a', 'a' to 's')) for (k in 1..12) stroke.add(x(a) + (x(b) - x(a)) * k / 12f, y(a) + (y(b) - y(a)) * k / 12f)
            return words.swiped(SwipeCosts(stroke, keys, 'd', 35f, 56f), 8).map { it.word }
        }
        assertEquals(listOf("das", "dass"), drawn(list).take(2))
        assertEquals(listOf("dass", "das"), drawn(raised).take(2), "each once")
    }

    @Test
    fun aListIsRaisedAsFarAsTheUserWritesMoreThanOthers() {
        assertSame(list, list.raised(emptyMap()))
        assertSame(list, list.raised(mapOf("training" to 1)), "once may have been by mistake")
        val raised = list.raised(mapOf("training" to 40, "frage" to 40, "schlampe" to 40, "und" to 1))
        assertTrue(raised.frequency("training") in 111..170, "${raised.frequency("training")}")
        assertEquals(list.frequency("und"), raised.frequency("und"), "none becomes rarer")
        assertEquals(0, raised.frequency("schlampe"), "known and never offered, as before")
        assertEquals(list.capitalFor("frage"), raised.capitalFor("frage"), "small and with a capital alike")
    }

    @Test
    fun aCorrectionTakenBackWasNotWritten() {
        val counts = OwnFrequencies(settings)
        counts.record("das", 3)
        counts.doubt("das", 1)
        assertEquals(mapOf("das" to 2), counts.all())
        counts.doubt("Das")
        assertEquals(emptyMap(), counts.all())
    }

    @Test
    fun whatIsLongAgoCountsLess() {
        val counts = OwnFrequencies(settings)
        counts.record("früher", 15_000)
        counts.record("einmal")
        counts.record("jetzt", 6_000)
        assertEquals(mapOf("früher" to 7_500, "jetzt" to 3_000), counts.all())
        counts.keep()
        assertEquals(counts.all(), OwnFrequencies(settings).all())
    }
}
