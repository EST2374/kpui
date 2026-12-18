package dev.kpui.examples.apps

import dev.kpui.*
import dev.kpui.desktop.HeadlessWindow
import dev.kpui.examples.apps.camera.CameraModel
import dev.kpui.examples.apps.camera.CameraState
import dev.kpui.examples.apps.camera.CameraView
import dev.kpui.examples.apps.camera.Facing
import dev.kpui.examples.apps.camera.Flash
import dev.kpui.examples.apps.camera.SampleCamera
import dev.kpui.examples.apps.camera.SelfTimer
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** W6 of APPS-ROADMAP.md: the camera. */
class CameraTest {
    private val staleReads = ArrayList<StaleRead>()
    private var host: HeadlessWindow? = null

    @BeforeTest
    fun checkStaleReads() {
        Kpui.staleReadCheck = { staleReads.add(it) }
    }

    @AfterTest
    fun reset() {
        host?.dispose()
        Kpui.staleReadCheck = null
        assertEquals(emptyList<String>(), staleReads.map { it.message })
    }

    private fun open(
        camera: SampleCamera = SampleCamera(),
        settings: SettingsStore = SettingsStore.inMemory(),
        request: Boolean = false,
    ): Pair<HeadlessWindow, CameraModel> {
        val model = CameraModel(camera, settings, request = request)
        val window = HeadlessWindow(390, 800, clock = VirtualClock()) { CameraView(model) }
        host = window
        model.resume()
        window.renderFrame()
        return window to model
    }

    @Test
    fun theShutterTakesAPhotoThatShowsBesideIt() {
        val camera = SampleCamera()
        val (window, model) = open(camera)
        assertIs<CameraState.Ready>(model.status)
        assertEquals(listOf("open Back", "zoom 1.0"), camera.calls)
        window.click("shutter")
        assertEquals("capture Auto", camera.calls.last())
        assertEquals("sample:photo/1", model.last?.uri)
        window.click("last-photo")
        assertEquals("review sample:photo/1", camera.calls.last())
    }

    @Test
    fun theShutterSoundCanBeTurnedOffAndStaysOff() {
        val settings = SettingsStore.inMemory()
        val camera = SampleCamera()
        val (window, model) = open(camera, settings)
        assertTrue(model.sound)
        window.click("sound")
        window.renderFrame()
        assertFalse(model.sound)
        assertTrue(window.shows("Shutter sound off"))
        window.click("shutter")
        assertEquals("capture Auto silent", camera.calls.last())
        window.dispose()

        val again = SampleCamera()
        val (window2, _) = open(again, settings)
        window2.click("shutter")
        assertEquals("capture Auto silent", again.calls.last(), "the choice is kept")
    }

    @Test
    fun whereTheLawWantsTheShutterSoundItStaysOn() {
        val camera = SampleCamera().apply { soundRequired = true }
        val (window, model) = open(camera)
        window.click("sound")
        window.renderFrame()
        assertTrue(model.soundOn)
        assertTrue(window.shows("The shutter sound cannot be turned off here"))
        window.click("shutter")
        assertEquals("capture Auto", camera.calls.last())
    }

    @Test
    fun theShutterWaitsForThePhotoItTakes() {
        val camera = SampleCamera().apply { answerAtOnce = false }
        val (window, model) = open(camera)
        window.click("shutter")
        assertTrue(model.capturing)
        window.click("shutter")
        assertEquals(1, camera.calls.count { it.startsWith("capture") })
        camera.finishCapture()
        assertFalse(model.capturing)
    }

    @Test
    fun theSelfTimerCountsDownAndCanBeStopped() {
        val camera = SampleCamera()
        val (window, model) = open(camera)
        window.click("timer")
        assertEquals(SelfTimer.Three, model.timer)
        window.click("shutter")
        window.renderFrame()
        assertTrue(window.shows("3"))
        window.advance(1000)
        assertTrue(window.shows("2"))
        assertTrue(camera.calls.none { it.startsWith("capture") })
        window.advance(2000)
        assertEquals("capture Auto", camera.calls.last())
        assertNull(model.countdown)

        window.click("shutter")
        window.advance(1000)
        window.click("shutter")
        assertNull(model.countdown)
        window.advance(5000)
        assertEquals(1, camera.calls.count { it.startsWith("capture") })
    }

    @Test
    fun flashTimerGridAndSideAreKept() {
        val settings = SettingsStore.inMemory()
        val first = SampleCamera()
        val (window, model) = open(first, settings)
        window.click("flash")
        assertEquals(Flash.On, model.flash)
        window.click("timer")
        window.click("timer")
        window.click("grid")
        window.click("switch-camera")
        assertEquals(Facing.Front, model.facing)
        assertEquals("open Front", first.calls.last { it.startsWith("open") })
        window.dispose()

        val again = SampleCamera()
        val (_, kept) = open(again, settings)
        assertEquals(Flash.On, kept.flash)
        assertEquals(SelfTimer.Ten, kept.timer)
        assertTrue(kept.grid)
        assertEquals("open Front", again.calls.first())
    }

    @Test
    fun zoomStepsFollowTheLensesAndTheFingers() {
        val camera = SampleCamera()
        val (window, model) = open(camera)
        assertEquals(listOf(0.6f, 1f, 2f, 5f, 10f), model.zoomSteps())
        window.click("zoom-2")
        assertEquals(2f, model.zoom)
        model.zoomTo(40f)
        assertEquals(10f, model.zoom)
        model.zoomTo(0.1f)
        assertEquals(0.6f, model.zoom)
        window.renderFrame()
        assertTrue(window.shows("0.6×"))
    }

    @Test
    fun aTapFocusesAndTheRingFades() {
        val camera = SampleCamera()
        val (window, model) = open(camera)
        val preview = window.boundsOf("preview")
        window.click(preview.x + preview.width / 4, preview.y + preview.height / 2)
        val (x, y) = assertNotNull(model.focusPoint)
        assertEquals(0.25f, x, 0.01f)
        assertEquals(0.5f, y, 0.01f)
        assertEquals("focus", camera.calls.last())
        window.advance(CameraModel.FOCUS_RING_MILLIS + 10)
        assertNull(model.focusPoint)
    }

    @Test
    fun pausingGivesTheCameraBack() {
        val camera = SampleCamera()
        val (window, model) = open(camera)
        window.click("timer")
        window.click("shutter")
        model.pause()
        assertEquals("close", camera.calls.last())
        assertNull(model.countdown)
        window.advance(5000)
        assertTrue(camera.calls.none { it.startsWith("capture") })
        model.resume()
        assertIs<CameraState.Ready>(model.status)
    }

    @Test
    fun aCameraThatFailsSaysWhy() {
        val camera = SampleCamera().apply { failure = "The camera is used by another app" }
        val (window, _) = open(camera)
        assertTrue(window.shows("The camera is used by another app"))
    }

    @Test
    fun anotherAppsRequestShowsThePhotoToKeepOrRetake() {
        val camera = SampleCamera()
        val (window, model) = open(camera, request = true)
        window.click("shutter")
        assertNull(model.last)
        window.renderFrame()
        assertTrue(window.shows("Use photo"))
        window.clickText("Retake")
        assertNull(model.pending)
        window.click("shutter")
        window.clickText("Use photo")
        assertEquals("deliver sample:photo/2", camera.calls.last())
    }

    @Test
    fun withoutThePermissionItAsks() {
        val states = HashMap<String, PermissionState>()
        var answer = PermissionState.Denied
        lateinit var window: HeadlessWindow
        val asker = object : PlatformAsker {
            override suspend fun <A> ask(request: PlatformRequest<A>): A = window.window.ask(request)
            override suspend fun openSettings() {}
        }
        val camera = SampleCamera()
        val model = CameraModel(camera, asker = asker)
        window = HeadlessWindow(390, 800, clock = VirtualClock()) { CameraView(model) }
        window.answerRequests = { request ->
            if (request is PermissionRequest) {
                if (request.ask) for (name in request.permissions) states[name] = answer
                PermissionAnswer(request.permissions.associateWith { states[it] ?: PermissionState.Denied })
            } else {
                request.fallback
            }
        }
        host = window
        model.resume()
        // The answer comes in the first frame; the second shows it.
        window.renderFrame()
        window.renderFrame()
        assertEquals(CameraState.NoAccess(forGood = false), model.status)
        assertTrue(window.shows("Photos are kept on the phone only."))
        assertTrue(camera.calls.isEmpty())

        answer = PermissionState.Granted
        window.click("allow-camera")
        window.renderFrame()
        assertIs<CameraState.Ready>(model.status)
        assertEquals("open Back", camera.calls.first())
    }
}
