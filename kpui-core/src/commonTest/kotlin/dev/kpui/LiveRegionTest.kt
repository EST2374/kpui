package dev.kpui

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** [Div.liveRegion]: a change the user is not looking at is told to a screen reader. */
class LiveRegionTest {
    private class Journey : View() {
        var stop by state("Walk to Harbour")
        var minutes by state(4)
        var showing by state(true)
        var urgent by state(false)

        override fun render(): Element = div {
            col()
            text("Route")
            if (showing) div {
                id("card")
                liveRegion(if (urgent) LiveRegion.Assertive else LiveRegion.Polite)
                text(stop)
                text("in $minutes min")
            }
            div { role(Role.Button); onClick {}; text("End") }
        }
    }

    private class Heard {
        val live = ArrayList<List<Int>>()
    }

    private fun open(view: Journey): Triple<Window, Heard, () -> Unit> {
        val window = Window(FakeHost(), view)
        val heard = Heard()
        window.onSemanticsChanged = { heard.live.add(it.live) }
        val draw = { window.draw(300f, 300f); Unit }
        draw()
        return Triple(window, heard, draw)
    }

    private fun Window.card(): SemanticsNode = semantics().nodes.single { it.liveRegion != null }

    @Test
    fun aChangeInsideTheRegionIsSaidAsAWhole() {
        val view = Journey()
        val (window, heard, draw) = open(view)
        assertEquals(listOf(emptyList()), heard.live, "nothing is said for the first frame")
        val card = window.card()
        assertEquals(LiveRegion.Polite, card.liveRegion)
        assertEquals("Walk to Harbour in 4 min", window.semantics().spokenText(card.id))
        // A text deep inside changes: the card is said, with all it shows.
        view.minutes = 3
        draw()
        assertEquals(listOf(card.id), heard.live.last())
        // A frame where nothing changed says nothing.
        heard.live.clear()
        draw()
        assertTrue(heard.live.all { it.isEmpty() })
        view.stop = "Ride the 5 to Harbour"
        draw()
        assertEquals(listOf(card.id), heard.live.last())
        assertEquals("Ride the 5 to Harbour in 3 min", window.semantics().spokenText(card.id))
    }

    @Test
    fun aRegionThatAppearsIsSaidAndOneThatGoesIsNot() {
        val view = Journey().apply { showing = false }
        val (window, heard, draw) = open(view)
        view.showing = true
        draw()
        val card = window.card()
        assertEquals(listOf(card.id), heard.live.last())
        view.showing = false
        draw()
        assertTrue(heard.live.last().isEmpty())
        assertTrue(window.semantics().nodes.none { it.liveRegion != null })
    }

    @Test
    fun anAssertiveRegionSaysSo() {
        val view = Journey().apply { urgent = true }
        val (window, _, _) = open(view)
        assertEquals(LiveRegion.Assertive, window.card().liveRegion)
        assertTrue(window.semantics().dump().contains("live=assertive"))
    }
}
