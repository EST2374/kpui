package dev.kpui.shell

import dev.kpui.*
import dev.kpui.native.HeadlessWindow
import kotlin.test.*
import kotlinx.coroutines.CompletableDeferred

/** The lock screen without a compositor or PAM; its picture in `build/shell/`. */
class LockTest {
    private class FakeSystem : ShellSystem {
        val calls = ArrayList<String>()
        override fun session(action: SessionAction) { calls.add("session $action") }
    }

    private val system = FakeSystem()
    private val model = ShellModel(system).apply {
        clock = ClockTime(2026, 12, 23, 2, 11, 9)
        media = Media("org.mpris.MediaPlayer2.test", "Clair de Lune", "Claude Debussy", playing = true)
        battery = Battery(62, charging = false)
    }
    private val asked = ArrayList<String>()
    private var answer = CompletableDeferred<Verdict>()
    private var opened = 0
    private val lock = LockModel("anna", check = { asked.add(it); answer.await() }, open = { opened++ })

    private fun window() = HeadlessWindow(1280, 720, clock = VirtualClock()) { LockView(model, lock, shellThemes(ThemeMode.Dark)) }

    @Test
    fun onlyTheRightPasswordOpens() {
        val window = window()
        window.render()
        window.window.textInput("wrong")
        window.render()
        assertFalse(window.shows("wrong"), "a password must not be readable")
        window.window.keyDown(Keys.Enter)
        window.advance(20)
        assertTrue(window.shows("Checking…"))
        // Typed and pressed too early: neither changes what is being looked at nor asks again.
        window.window.textInput("x")
        window.window.keyDown(Keys.Enter)
        answer.complete(Verdict(false))
        window.advance(20)
        assertTrue(window.shows("Wrong password"))
        assertEquals("", lock.password)
        assertEquals(0, opened)

        answer = CompletableDeferred(Verdict(true))
        window.window.textInput("right")
        assertFalse(window.shows("Wrong password"))
        window.window.keyDown(Keys.Enter)
        window.advance(20)
        assertEquals(listOf("wrong", "right"), asked)
        assertEquals(1, opened)
        assertEquals("", lock.password)
        window.dispose()
    }

    @Test
    fun anEmptyPasswordIsNoTry() {
        val window = window()
        window.render()
        window.window.keyDown(Keys.Enter)
        window.advance(20)
        assertEquals(emptyList(), asked)
        assertFalse(lock.checking)
        window.dispose()
    }

    @Test
    fun whatTheSystemSaysIsShown() {
        val window = window()
        answer.complete(Verdict(false, "The account is locked due to 3 failed logins."))
        lock.type("wrong")
        lock.submit()
        window.advance(20)
        assertTrue(window.shows("The account is locked due to 3 failed logins."))
        window.dispose()
    }

    @Test
    fun shuttingDownTakesASecondPress() {
        val window = window()
        platform.posix.mkdir("build", 0x1FFu)
        platform.posix.mkdir("build/shell", 0x1FFu)
        assertTrue(window.screenshot("build/shell/lock-dark.png"))
        window.click("lock ShutDown")
        window.render()
        assertEquals(emptyList(), system.calls)
        assertTrue(window.shows("Again to shut down"))
        window.click("lock ShutDown")
        window.click("lock Suspend")
        assertEquals(listOf("session ShutDown", "session Suspend"), system.calls)
        window.dispose()
    }

    @Test
    fun theOtherMonitorsFieldGoesOnWhereThisOneStopped() {
        val left = window()
        val right = window()
        left.render(); right.render()
        for (letter in listOf("a", "b", "c")) { left.window.textInput(letter); left.render(); right.render() }
        // The keyboard goes to the other monitor, as when the pointer moves there.
        right.window.textInput("d")
        left.render(); right.render()
        left.window.textInput("e")
        assertEquals("abcde", lock.password)
        left.dispose(); right.dispose()
    }

    @Test
    fun theNextWayIsTriedOnlyWhenTheOneBeforeCouldNotLock() = kotlinx.coroutines.runBlocking {
        val tried = ArrayList<String>()
        fun way(name: String, locks: Boolean) = LockWay(name) { tried.add(name); locks }
        assertTrue(lockWith(listOf(way("own", false), way("other", true), way("session", true))))
        assertEquals(listOf("own", "other"), tried, "what locked is the last one asked")
        tried.clear()
        // Nothing locked: whoever asked hears it, and tells the user instead of leaving the desk open without a word.
        assertFalse(lockWith(listOf(way("own", false), way("other", false))))
        assertEquals(listOf("own", "other"), tried)
        assertFalse(lockWith(emptyList()))
    }

    @Test
    fun aLockProgramThatEndsAtOnceHasNotLocked() = kotlinx.coroutines.runBlocking {
        val started = ArrayList<String>()
        suspend fun lock(installed: Set<String>, staying: Set<String>) =
            lockWithProgram(listOf("hyprlock", "swaylock"), { it in installed }, { started.add(it) }, { it in staying }) { }
        // The first one is there and stays: nothing else is started.
        assertTrue(lock(setOf("hyprlock", "swaylock"), setOf("hyprlock")))
        assertEquals(listOf("hyprlock"), started)
        started.clear()
        // It ends at once, as under a compositor it does not know: the next one is tried.
        assertTrue(lock(setOf("hyprlock", "swaylock"), setOf("swaylock")))
        assertEquals(listOf("hyprlock", "swaylock"), started)
        started.clear()
        // None stays, or none is installed: not locked, so that the user is told.
        assertFalse(lock(setOf("hyprlock", "swaylock"), emptySet()))
        assertFalse(lock(emptySet(), setOf("hyprlock")))
        assertEquals(listOf("hyprlock", "swaylock"), started)
    }
}
