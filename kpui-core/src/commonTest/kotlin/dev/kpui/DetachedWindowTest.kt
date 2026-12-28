package dev.kpui

import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** A window the screen let go of, as Android does with an activity's view: nothing keeps it, and it can come back. */
class DetachedWindowTest {
    /** Lives as long as the app, like a model several screens share. */
    private class Shared : Entity() {
        var name by state("one")
    }

    private class Child(private val shared: Shared) : View() {
        var typed = ""
        var released = false
        override fun render() = div { text("child ${shared.name} $typed") }
        override fun release() {
            super.release()
            released = true
        }
    }

    private class Root(private val shared: Shared) : View() {
        val made = ArrayList<Child>()
        override fun render() = div {
            text("root ${shared.name}")
            child("child", { Child(shared).also { made.add(it) } })
            div { id("list"); h(40.px); overflowYScroll(); for (i in 0 until 9) div { h(20.px); text("Row $i") } }
        }
    }

    private val shared = Shared()
    private val root = Root(shared)
    private val host = FakeHost()
    private val window = Window(host, root)

    init { draw() }

    private fun draw() = window.draw(200f, 200f)

    @AfterTest
    fun close() = window.dispose()

    @Test
    fun nothingThatOutlivesAWindowKeepsItWhileItIsDetached() {
        assertEquals(listOf(window), shared.shownIn)
        window.detach()
        assertEquals(emptyList(), shared.shownIn)
        assertEquals(null, shared.trackedBy)
        assertEquals(emptyList(), root.shownIn)
        val frames = host.frames
        shared.name = "two"
        Kpui.invalidate()
        assertEquals(frames, host.frames, "nobody sees it, so nothing asks for a frame")
        window.detach()
        assertEquals(emptyList(), shared.shownIn)
    }

    @Test
    fun aWindowThatComesBackShowsWhatChangedAndKeepsWhatItHad() {
        val child = root.made.single()
        child.typed = "words"
        window.scroll(5f, 60f, 0f, 30f)
        draw()
        val scrolled = window.boundsOf("list")
        val rows = window.find { it.text?.startsWith("Row") == true }.map { it.bounds.y }

        window.detach()
        shared.name = "two"
        window.attach()
        assertEquals(listOf(window), shared.shownIn)
        draw()
        assertTrue(window.shows("root two") && window.shows("child two words"))
        assertEquals(listOf(child), root.made, "the view made for a key is the same one")
        assertFalse(child.released)
        assertEquals(scrolled, window.boundsOf("list"))
        assertEquals(rows, window.find { it.text?.startsWith("Row") == true }.map { it.bounds.y })

        // Its claims are counted once: it lets go of everything again.
        shared.name = "three"
        draw()
        assertTrue(window.shows("child three words"))
        window.dispose()
        assertEquals(emptyList(), shared.shownIn)
        assertTrue(child.released)
    }

    @Test
    fun aFrameOfADetachedWindowLeavesNothingBehind() {
        window.detach()
        shared.name = "two"
        draw()
        assertTrue(window.shows("root two"))
        assertEquals(emptyList(), shared.shownIn)
        assertEquals(emptyList(), root.shownIn)
        window.attach()
        draw()
        assertEquals(listOf(window), shared.shownIn)
    }

    @Test
    fun aWindowThatEndsWhileDetachedReleasesTheViewsItMade() {
        window.detach()
        window.dispose()
        assertTrue(root.made.single().released)
        // Android tells a view of the end of its activity in either order.
        window.attach()
        assertEquals(emptyList(), shared.shownIn)
    }

    @Test
    fun anotherWindowOfTheSameModelGoesOn() {
        val otherHost = FakeHost()
        val other = Window(otherHost, Root(shared))
        other.draw(200f, 200f)
        window.detach()
        assertEquals(listOf(other), shared.shownIn)
        val frames = host.frames
        val otherFrames = otherHost.frames
        shared.name = "two"
        assertEquals(frames, host.frames)
        assertTrue(otherHost.frames > otherFrames)
        other.draw(200f, 200f)
        assertTrue(other.shows("child two"))
        other.dispose()
    }
}
