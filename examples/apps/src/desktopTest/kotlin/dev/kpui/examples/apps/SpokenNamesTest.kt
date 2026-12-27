package dev.kpui.examples.apps

import dev.kpui.*
import dev.kpui.desktop.HeadlessWindow
import dev.kpui.examples.apps.calculator.CalculatorModel
import dev.kpui.examples.apps.calculator.CalculatorView
import dev.kpui.examples.apps.clock.ClockModel
import dev.kpui.examples.apps.clock.ClockTab
import dev.kpui.examples.apps.clock.ClockView
import dev.kpui.examples.apps.clock.RecordedClockPlatform
import dev.kpui.examples.apps.clock.SetClockTime
import dev.kpui.examples.apps.contacts.SampleContacts
import dev.kpui.examples.apps.gallery.GalleryModel
import dev.kpui.examples.apps.gallery.GalleryView
import dev.kpui.examples.apps.gallery.SampleMedia
import dev.kpui.examples.apps.launcher.LauncherClock
import dev.kpui.examples.apps.launcher.LauncherModel
import dev.kpui.examples.apps.launcher.LauncherView
import dev.kpui.examples.apps.launcher.SampleCatalog
import dev.kpui.examples.apps.music.MusicModel
import dev.kpui.examples.apps.music.MusicView
import dev.kpui.examples.apps.phone.CallModel
import dev.kpui.examples.apps.phone.CallPhase
import dev.kpui.examples.apps.phone.CallView
import dev.kpui.examples.apps.phone.PhoneModel
import dev.kpui.examples.apps.phone.PhoneView
import dev.kpui.examples.apps.phone.SampleCallControl
import dev.kpui.examples.apps.phone.SampleLine
import java.util.TimeZone
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * What a screen reader is told where an app shows a sign or a picture and no word: every
 * control has a name. Found by driving the apps in a browser through the page's screen-reader
 * layer, where a grid of photos was a grid of buttons without names.
 */
class SpokenNamesTest {
    private var host: HeadlessWindow? = null
    private val released = ArrayList<Entity>()

    @AfterTest
    fun close() {
        host?.dispose()
        released.forEach { it.release() }
    }

    private fun open(height: Int = 800, view: () -> View): HeadlessWindow =
        HeadlessWindow(390, height, clock = VirtualClock(), root = view).also { host = it; it.advance(0) }

    private fun asker(window: () -> HeadlessWindow) = object : PlatformAsker {
        override suspend fun <A> ask(request: PlatformRequest<A>): A = window().window.ask(request)
        override suspend fun openSettings() {}
    }

    private fun HeadlessWindow.allow() {
        answerRequests = { r -> if (r is PermissionRequest) PermissionAnswer(r.permissions.associateWith { PermissionState.Granted }) else r.fallback }
    }

    /** The controls of the window that a screen reader would read as "button" and nothing more. */
    private fun HeadlessWindow.nameless(): List<String> {
        renderFrame()
        val controls = setOf(Role.Button, Role.ProgressBar, Role.Slider, Role.Switch, Role.Checkbox, Role.RadioButton, Role.Tab)
        return window.semantics().nodes.filter { it.role in controls && it.label.isEmpty() }.map { "${it.role} at ${it.bounds}" }
    }

    private fun HeadlessWindow.named(label: String): SemanticsNode {
        renderFrame()
        val tree = window.semantics()
        return assertNotNull(tree.find(label), "nothing is called \"$label\" in\n${tree.dump()}")
    }

    @Test
    fun theDialPadsKeysAreButtonsThatType() {
        lateinit var window: HeadlessWindow
        val model = PhoneModel(asker { window }, SampleContacts(), SampleLine()).also { released += it }
        window = open { PhoneView(model) }
        window.allow()
        model.resume()
        window.advance(0)
        assertEquals(emptyList(), window.nameless())
        for (key in listOf("5", "0, hold for plus", "Star")) {
            val node = window.named(key)
            assertEquals(Role.Button, node.role, key)
            assertTrue(window.window.performAccessibilityAction(node.id, AccessibilityAction.Default), key)
        }
        assertEquals("50*", model.dial.typed, "a key pressed by a screen reader types once and is not held")
        // Held, the 0 would turn into a plus and the backspace would empty the field.
        window.advance(2000)
        assertEquals("50*", model.dial.typed)
        assertTrue(window.window.performAccessibilityAction(window.named("Delete the last digit").id, AccessibilityAction.Default))
        window.advance(2000)
        assertEquals("50", model.dial.typed)
    }

    @Test
    fun theCallScreensRedButtonAndToneKeysHaveNames() {
        val model = CallModel(SampleDates()).also { released += it }
        val control = SampleCallControl()
        val window = open { CallView(model) }
        model.show(control, "0650 1234567", "Anna Berg", CallPhase.Active, connectedAt = SampleDates.DEC_6_2026_NOON - 5_000)
        window.advance(0)
        assertEquals(emptyList(), window.nameless())
        model.keypadOpen = true
        window.advance(0)
        assertEquals(emptyList(), window.nameless(), "with the keys for tones open")
        assertTrue(window.window.performAccessibilityAction(window.named("7").id, AccessibilityAction.Default))
        assertTrue(window.window.performAccessibilityAction(window.named("Hash").id, AccessibilityAction.Default))
        assertTrue(window.window.performAccessibilityAction(window.named("End the call").id, AccessibilityAction.Default))
        assertEquals(listOf("tone 7", "tone #", "hang up"), control.asked)
    }

    @Test
    fun aPhotosCellSaysWhatItShows() {
        lateinit var window: HeadlessWindow
        val dates = SampleDates()
        val source = SampleMedia()
        val model = GalleryModel(asker { window }, source, dates, EmptyCoroutineContext, SettingsStore.inMemory()).also { released += it }
        window = open { GalleryView(model) }
        window.allow()
        model.resume()
        window.advance(0)
        assertEquals(emptyList(), window.nameless())
        val photo = model.shown.first { !it.video && !it.favorite }
        assertEquals("Photo, " + model.dayLabel(dates.day(photo.taken)), model.spoken(photo))
        val video = model.shown.first { it.video && it.durationMillis > 0 }
        assertTrue(model.spoken(video).startsWith("Video, " + model.durationOf(video.durationMillis) + ", "), model.spoken(video))
        val first = model.shown.first()
        val cell = window.named(model.spoken(first))
        assertEquals(Role.Button, cell.role)
        assertTrue(window.window.performAccessibilityAction(cell.id, AccessibilityAction.Default))
        window.settle()
        assertEquals(first, model.viewing, "the cell opens its photo")
    }

    @Test
    fun signsWithoutWordsHaveNames() {
        val music = MusicModel().also { released += it }
        var window = open { MusicView(music) }
        assertEquals(emptyList(), window.nameless(), "music player")
        assertTrue(window.window.performAccessibilityAction(window.named("Play").id, AccessibilityAction.Default))
        window.named("Pause")
        window.dispose()

        val calculator = CalculatorModel().also { released += it }
        calculator.converter.open = true
        window = open { CalculatorView(calculator) }
        assertEquals(emptyList(), window.nameless(), "unit converter")
        window.named("Swap the units")
        window.dispose()

        val launcher = LauncherModel(SampleCatalog(), LauncherClock { "09:41" to "Wednesday, 2 December" })
        launcher.startEditing()
        window = open { LauncherView(launcher) }
        window.renderPng()
        assertEquals(emptyList(), window.nameless(), "the home screen while it is edited")
    }

    @Test
    fun aButtonThatIsOffIsStillAButton() {
        val time = SetClockTime(SampleDates.DEC_6_2026_NOON, TimeZone.getTimeZone("UTC"))
        val model = ClockModel(SettingsStore.inMemory(), time, RecordedClockPlatform(), RecordedNotifications()).also { released += it }
        model.tab = ClockTab.Timer
        val window = open { ClockView(model) }
        val start = window.named("Start")
        assertEquals(Role.Button, start.role)
        assertFalse(start.enabled, "no time is typed yet")
    }
}
