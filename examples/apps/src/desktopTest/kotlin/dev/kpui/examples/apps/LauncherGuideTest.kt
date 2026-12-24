package dev.kpui.examples.apps

import dev.kpui.*
import dev.kpui.desktop.HeadlessWindow
import dev.kpui.examples.apps.launcher.DragSource
import dev.kpui.examples.apps.launcher.GuideStep
import dev.kpui.examples.apps.launcher.LauncherClock
import dev.kpui.examples.apps.launcher.LauncherModel
import dev.kpui.examples.apps.launcher.LauncherView
import dev.kpui.examples.apps.launcher.MemoryStore
import dev.kpui.examples.apps.launcher.SampleCatalog
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The guide of the launcher's first start (LAUNCHER-ROADMAP.md, H14), on a phone-sized window. */
class LauncherGuideTest {
    private val catalog = SampleCatalog()
    private val store = MemoryStore()
    private lateinit var host: HeadlessWindow
    private lateinit var model: LauncherModel
    private val window: Window get() = host.window

    private fun newModel(store: MemoryStore = this.store) =
        LauncherModel(catalog, LauncherClock { "09:41" to "Wednesday, 2 December" }, store = store, guideNewUsers = true)

    @BeforeTest
    fun open() {
        model = newModel()
        host = HeadlessWindow(390, 800, clock = VirtualClock()) { LauncherView(model) }
        settle()
    }

    @AfterTest
    fun close() = host.dispose()

    private fun settle() {
        host.advance(600)
        host.renderPng()
    }

    /** A finger that goes from one place to another and lifts, on the simulated clock. */
    private fun swipe(x: Float, from: Float, to: Float) {
        val now = { host.timeNanos / 1_000_000L }
        window.touchDown(0, x, from, now())
        for (i in 1..8) {
            host.advance(16)
            window.touchMove(0, x, from + (to - from) * i / 8f, now())
        }
        window.touchUp(0, x, to, now())
        settle()
    }

    private fun hold(x: Float, y: Float) {
        window.touchDown(0, x, y, host.timeNanos / 1_000_000L)
        settle()
        window.touchUp(0, x, y, host.timeNanos / 1_000_000L)
        settle()
    }

    private fun goTo(step: GuideStep) {
        while (model.guide.step != step) model.guide.next()
        settle()
    }

    @Test
    fun onlyALauncherWithNothingSavedShowsTheGuide() {
        assertEquals(GuideStep.Welcome, model.guide.step)
        assertTrue(window.shows("Your new home screen"))
        // One from before the guide, or with a text nobody can read, is no new launcher.
        assertNull(newModel(MemoryStore("kpui-launcher 2\ndock sample.phone\n")).guide.step)
        assertNull(newModel(MemoryStore("something else")).guide.step)
        // Nor is one whose host does not ask for the guide: tests, pictures.
        assertNull(LauncherModel(catalog, LauncherClock { "" to "" }).guide.step)
    }

    @Test
    fun everyStepCanBeGoneThrough() {
        for (step in model.guide.steps) {
            assertEquals(step, model.guide.step)
            window.click("guide-next")
            settle()
        }
        assertNull(model.guide.step)
        assertFalse(window.shows("Make it yours"))
        assertNull(newModel().guide.step, "it does not come back")
    }

    @Test
    fun skippingSavesTheSameAsFinishing() {
        window.click("guide-next")
        settle()
        window.click("guide-skip")
        settle()
        assertNull(model.guide.step)
        assertNull(newModel().guide.step)
        val skipped = store.load()
        val finished = MemoryStore()
        val other = newModel(finished)
        while (other.guide.due) other.guide.next()
        assertEquals(finished.load(), skipped)
    }

    @Test
    fun aGuideThatWasNotEndedIsStillDue() {
        // The layout is saved by something else, and Android ends the launcher in between.
        model.toggleDock(model.dock.first())
        assertEquals(GuideStep.Welcome, newModel().guide.step)
    }

    @Test
    fun doingWhatAStepExplainsMovesOn() {
        goTo(GuideStep.AllApps)
        // Up into the drawer, over the card too; the card then says how to come back.
        swipe(195f, 620f, 300f)
        assertTrue(model.drawerOpen)
        assertTrue(window.shows("All your apps"))
        assertEquals(GuideStep.AllApps, model.guide.step)
        swipe(195f, 200f, 560f)
        assertFalse(model.drawerOpen)
        assertEquals(GuideStep.AppMenu, model.guide.step)

        // An app's menu has the screen to itself.
        val app = model.dock.first()
        val at = window.boundsOf(app.id)
        hold(at.x + at.width / 2, at.y + at.height / 2)
        assertEquals(app.id, model.menu?.first)
        assertFalse(window.shows("Hold an app"))
        model.closeMenu()
        settle()
        assertEquals(GuideStep.EditMode, model.guide.step)

        model.startEditing()
        settle()
        assertFalse(window.shows("Hold a free place"))
        model.stopEditing()
        settle()
        assertEquals(GuideStep.More, model.guide.step)
    }

    @Test
    fun anAppLiftedOutOfItsMenuIsStillBeingTried() {
        goTo(GuideStep.AppMenu)
        val app = model.dock.first()
        model.openMenu(app, Point(60f, 700f))
        settle()
        model.startDrag(app, DragSource.Dock, Point(60f, 700f))
        settle()
        assertEquals(GuideStep.AppMenu, model.guide.step)
        model.cancelDrag()
        settle()
        assertEquals(GuideStep.EditMode, model.guide.step)
    }

    @Test
    fun theLastStepOffersWhatOnlyTheUserCanAllow() {
        catalog.homeApp = false
        catalog.notificationAccess = false
        model.checkNotificationAccess()
        goTo(GuideStep.Finish)
        window.click("guide-home")
        window.click("guide-badges")
        assertEquals(listOf("home-app", "notification-access"), catalog.launched)
        // Allowed in the system's settings, both are gone when the launcher comes back.
        catalog.homeApp = true
        catalog.notificationAccess = true
        model.leave()
        model.checkNotificationAccess()
        settle()
        assertEquals(GuideStep.Finish, model.guide.step)
        assertFalse(window.shows("Open it with the home button"))
        assertTrue(host.find().any { it.text?.startsWith("All is set") == true })
    }

    @Test
    fun theSettingsShowItAgain() {
        model.guide.finish()
        settle()
        model.openSettings()
        settle()
        host.scrollSettingsTo("guide-again")
        window.click("guide-again")
        settle()
        assertFalse(model.editing)
        assertEquals(GuideStep.Welcome, model.guide.step)
        assertTrue(window.shows("Your new home screen"))
        assertTrue(newModel().guide.due, "saved like a first start's")
    }

    @Test
    fun theCardRestsAndAsksForNoFrames() {
        goTo(GuideStep.EditMode)
        // The gesture has played its few times.
        repeat(20) { host.advance(500); host.renderPng() }
        host.advance(10_000)
        repeat(3) { host.renderFrame() }
        host.advance(100)
        host.renderFrame()
        assertFalse(host.frameRequested)
    }
}
