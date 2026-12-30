package dev.kpui.examples.apps

import dev.kpui.*
import dev.kpui.desktop.HeadlessWindow
import dev.kpui.examples.apps.camera.CameraInfo
import dev.kpui.examples.apps.camera.CameraModel
import dev.kpui.examples.apps.camera.CameraState
import dev.kpui.examples.apps.camera.CameraView
import dev.kpui.examples.apps.camera.CaptureMode
import dev.kpui.examples.apps.camera.Facing
import dev.kpui.examples.apps.camera.Flash
import dev.kpui.examples.apps.camera.SampleCamera
import dev.kpui.examples.apps.camera.CodeAction
import dev.kpui.examples.apps.camera.ScannedCode
import dev.kpui.examples.apps.camera.SelfTimer
import dev.kpui.examples.apps.camera.Shot
import dev.kpui.examples.apps.camera.VideoLimits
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
        startIn: CaptureMode = CaptureMode.Photo,
        limits: VideoLimits = VideoLimits(),
    ): Pair<HeadlessWindow, CameraModel> {
        val clock = VirtualClock()
        val model = CameraModel(camera, settings, request = request, startIn = startIn, limits = limits, now = { clock.nowMillis })
        val window = HeadlessWindow(390, 800, clock = clock) { CameraView(model) }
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
        assertEquals(listOf("open Back", "scan", "zoom 1.0"), camera.calls)
        window.click("shutter")
        assertEquals("capture Auto", camera.calls.last())
        assertEquals("sample:photo/1", model.last?.uri)
        window.click("last-photo")
        assertEquals("review sample:photo/1", camera.calls.last())
    }

    /** On a window as low as a phone's on its side, the controls stand at its sides and nothing leaves the window. */
    @Test
    fun aLowWindowHasTheControlsAtItsSides() {
        for ((width, height) in listOf(780 to 300, 640 to 280, 568 to 260)) {
            host?.dispose()
            val model = CameraModel(SampleCamera(), SettingsStore.inMemory())
            val window = HeadlessWindow(width, height, clock = VirtualClock()) { CameraView(model) }
            host = window
            model.resume()
            window.renderFrame()
            val picture = window.boundsOf("preview")
            assertEquals(Rect(0f, 0f, width.toFloat(), height.toFloat()), picture, "the picture fills the window")
            for (id in listOf("flash", "grid", "sound", "last-photo", "shutter", "switch-camera", "mode-photo", "mode-video")) {
                val it = window.boundsOf(id)
                assertTrue(it.x >= 0f && it.y >= 0f && it.right <= width && it.bottom <= height, "$id at $it in $width x $height")
                assertTrue(it.right <= width * 0.25f || it.x >= width * 0.75f, "$id at $it leaves the middle of $width x $height free")
            }
            // The last photo at the top, the shutter in the middle, the other camera at the foot.
            assertEquals(12f, window.boundsOf("last-photo").y, 0.5f)
            assertEquals(height / 2f, window.boundsOf("shutter").center.y, 0.5f)
            assertEquals(height - 12f, window.boundsOf("switch-camera").bottom, 0.5f)
            window.click("mode-video")
            assertEquals(CaptureMode.Video, model.mode)
        }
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

    /** Nothing black around the picture: it lies behind the phone's bars, and the controls keep out of them. */
    @Test
    fun thePictureFillsTheScreenBehindThePhonesBars() {
        SystemAppearance.safeArea = Edges(36f, 0f, 48f, 0f)
        try {
            val (window, model) = open(SampleCamera())
            assertEquals(Rect(0f, 0f, 390f, 800f), window.boundsOf("preview"))
            for (id in listOf("flash", "timer", "grid", "feedback", "last-photo", "shutter", "switch-camera", "mode-photo")) {
                val it = window.boundsOf(id)
                assertTrue(it.y >= 36f && it.bottom <= 752f && it.x >= 0f && it.right <= 390f, "$id keeps out of the phone's bars: $it")
            }
            // The picture is seen between the controls and at every edge of the window.
            val image = javax.imageio.ImageIO.read(java.io.ByteArrayInputStream(window.renderPng()))
            for ((x, y) in listOf(3 to 100, 386 to 100, 195 to 90, 3 to 640, 386 to 740, 100 to 700, 3 to 797, 3 to 3)) {
                val argb = image.getRGB(x, y)
                assertTrue(((argb shr 8) and 0xFF) > 24, "the picture is seen at $x, $y: ${argb.toUInt().toString(16)}")
            }
            // Its slider keeps clear of the controls, wherever the ring is.
            for (y in listOf(0f, 1f)) {
                model.focusAt(0.5f, y)
                window.renderFrame()
                val slider = window.boundsOf("exposure")
                assertTrue(slider.y >= window.boundsOf("flash").bottom && slider.bottom <= window.boundsOf("mode-photo").y, "$slider")
            }
        } finally {
            SystemAppearance.safeArea = Edges.Zero
        }
    }

    @Test
    fun aTapFocusesAndTheRingFades() {
        val camera = SampleCamera()
        val (window, model) = open(camera)
        val preview = window.boundsOf("preview")
        window.click(preview.x + preview.width / 4, preview.y + preview.height / 2)
        val (x, y) = assertNotNull(model.focusPoint)
        // The picture, 4:3, is as high as the window, 600 wide, and 105 of it lie past each side.
        assertEquals((97.5f + 105f) / 600f, x, 0.01f)
        val slider = window.boundsOf("exposure")
        assertEquals(97.5f + 36f, slider.x, 0.5f, "the ring, whose slider is at its right, is where the finger was")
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

    @Test
    fun aQrCodeInThePictureOffersWhatItHolds() {
        val camera = SampleCamera()
        val (window, model) = open(camera)
        camera.showCode("https://kpui.dev/docs/")
        window.renderFrame()
        assertTrue(window.shows("kpui.dev/docs"), "the address, without the scheme")
        window.click("use-code")
        window.renderFrame()
        assertEquals("open code https://kpui.dev/docs/", camera.calls.last())
        assertNull(model.code, "the chip went away")
        // Still in the picture: it stays away until it was out of sight for a moment.
        camera.showCode("https://kpui.dev/docs/")
        assertNull(model.code)
        window.advance(CameraModel.CODE_MILLIS + 10)
        camera.showCode("https://kpui.dev/docs/")
        assertNotNull(model.code)

        // Text is copied, onto the window's clipboard.
        camera.showCode("Hello from a poster")
        window.renderFrame()
        assertTrue(window.shows("Copy"))
        window.click("use-code")
        window.renderFrame()
        assertEquals("Hello from a poster", window.window.clipboardText)

        // The chip itself does what its button says.
        camera.showCode("https://example.org/")
        window.renderFrame()
        window.clickText("example.org")
        window.renderFrame()
        assertEquals("open code https://example.org/", camera.calls.last())

        // Out of the picture, the chip goes after a moment.
        camera.showCode("tel:+43 1 234")
        window.renderFrame()
        assertTrue(window.shows("+43 1 234"))
        window.advance(CameraModel.CODE_MILLIS + 10)
        assertNull(model.code)
    }

    @Test
    fun scanningCanBeTurnedOffAndStaysOff() {
        val camera = SampleCamera()
        val settings = SettingsStore.inMemory()
        val (window, model) = open(camera, settings)
        window.click("scan")
        window.renderFrame()
        assertEquals("no scan", camera.calls.last())
        camera.showCode("https://example.com")
        assertNull(model.code, "not looked for")
        val again = CameraModel(SampleCamera(), settings)
        assertFalse(again.scanning, "kept")
    }

    @Test
    fun codesAreReadForWhatTheyHold() {
        val wifi = ScannedCode.read("WIFI:T:WPA;S:Home\\;Net;P:se\\:cret;;")
        assertIs<ScannedCode.Wifi>(wifi)
        assertEquals("Home;Net", wifi.network)
        assertEquals("se:cret", wifi.password)
        assertEquals("Copy password", wifi.action.label)
        assertIs<ScannedCode.Link>(ScannedCode.read("www.example.com"))
        assertEquals("a@b.at", (ScannedCode.read("mailto:a@b.at?subject=Hi") as ScannedCode.Email).address)
        assertEquals(48.2, (ScannedCode.read("geo:48.2,16.37") as ScannedCode.Place).latitude)
        assertIs<ScannedCode.Text>(ScannedCode.read("geo:nowhere"))
        assertIs<ScannedCode.Text>(ScannedCode.read("just words"))
    }

    @Test
    fun passkeysAndOtherModernCodesAreRecognised() {
        val passkey = ScannedCode.read("FIDO:/1234567890123456789012345678901234567890")
        assertIs<ScannedCode.Passkey>(passkey)
        assertEquals(CodeAction.SignIn, passkey.action)
        val otp = ScannedCode.read("otpauth://totp/Example%20Co:alice@example.org?secret=JBSWY3DPEHPK3PXP&issuer=Example%20Co")
        assertIs<ScannedCode.OneTimeCodes>(otp)
        assertEquals("Example Co · alice@example.org", otp.detail)
        assertFalse("JBSWY3DPEHPK3PXP" in otp.detail, "the secret stays out of the chip")
        assertIs<ScannedCode.Text>(ScannedCode.read("otpauth://totp/x"), "no secret, no key")
        val sms = ScannedCode.read("SMSTO:+4312345:Hello there") as ScannedCode.Sms
        assertEquals("+4312345", sms.number)
        assertEquals("Hello there", sms.message)
        assertEquals("Hi you", (ScannedCode.read("sms:+4312345?body=Hi%20you") as ScannedCode.Sms).message)
        val card = ScannedCode.read("BEGIN:VCARD\r\nVERSION:3.0\r\nN:Muster;Anna\r\nTEL;TYPE=cell:+43 660 1234\r\nEMAIL:anna@example.org\r\nEND:VCARD")
        assertIs<ScannedCode.Contact>(card)
        assertEquals("Anna Muster", card.name)
        assertEquals("+43 660 1234", card.phone)
        assertEquals("Anna Muster", (ScannedCode.read("MECARD:N:Muster,Anna;TEL:+431;;") as ScannedCode.Contact).name)
        val event = ScannedCode.read("BEGIN:VEVENT\nSUMMARY:Christmas dinner\nDTSTART:20261224T180000\nLOCATION:Vienna\nEND:VEVENT")
        assertIs<ScannedCode.Event>(event)
        assertEquals("Christmas dinner · 2026-12-24 18:00", event.detail)
        assertEquals(CodeAction.Add, event.action)
    }

    @Test
    fun theVideoModeRecordsAndKeepsTheVideo() {
        val camera = SampleCamera()
        val (window, model) = open(camera)
        window.click("mode-video")
        assertEquals(CaptureMode.Video, model.mode)
        assertEquals("open Back video", camera.calls.last { it.startsWith("open") })
        window.renderFrame()
        assertEquals(16f / 9f, (model.status as CameraState.Ready).info.aspect)

        window.click("shutter")
        assertEquals("record", camera.calls.last())
        assertTrue(model.recording)
        window.advance(65_000)
        window.renderFrame()
        assertTrue(window.shows("01:05"), "the time it runs")
        assertFalse(window.shows("PHOTO"), "no changing modes while filming")
        // Turning to the other camera waits until the video is done.
        model.switchSide()
        assertEquals(Facing.Back, model.facing)

        window.click("shutter")
        assertEquals("stop", camera.calls.last())
        assertFalse(model.recording)
        assertEquals("sample:video/1", model.last?.uri)
        assertTrue(model.last?.video == true)

        window.click("mode-photo")
        assertEquals("open Back", camera.calls.last { it.startsWith("open") })
        window.click("shutter")
        assertEquals("capture Auto", camera.calls.last())
    }

    @Test
    fun theVolumeKeysAndTheTimerWorkForVideosToo() {
        val camera = SampleCamera()
        val (window, model) = open(camera)
        model.switchMode(CaptureMode.Video)
        model.nextTimer()
        model.shutter()
        window.advance(2000)
        assertFalse(model.recording)
        window.advance(1000)
        assertTrue(model.recording)
        // The shutter again ends it at once, as a volume key does.
        model.shutter()
        assertEquals("stop", camera.calls.last())
    }

    @Test
    fun theScreenStaysOnWhileFilmingAndCountingDown() {
        val (window, model) = open()
        window.renderFrame()
        assertFalse(window.screenKeptOn, "a preview nobody uses may go dark")
        model.nextTimer()
        model.shutter()
        window.renderFrame()
        assertTrue(window.screenKeptOn, "the self-timer runs")
        window.advance(3000)
        window.renderFrame()
        assertFalse(window.screenKeptOn)

        model.nextTimer()
        model.nextTimer()
        model.switchMode(CaptureMode.Video)
        model.shutter()
        window.renderFrame()
        assertTrue(model.recording)
        assertTrue(window.screenKeptOn, "a video runs")
        model.shutter()
        window.renderFrame()
        assertFalse(window.screenKeptOn)
    }

    @Test
    fun aHeldVideoStandsStillAndGoesOn() {
        val camera = SampleCamera()
        val (window, model) = open(camera)
        model.switchMode(CaptureMode.Video)
        model.shutter()
        window.advance(5400)
        window.renderFrame()
        window.click("pause-video")
        assertTrue(model.paused)
        assertEquals("hold", camera.calls.last())
        window.advance(60_000)
        window.renderFrame()
        assertTrue(window.shows("00:05"), "nothing goes into the video meanwhile")
        assertTrue(window.shows("Paused"))
        assertTrue(window.screenKeptOn)

        window.click("pause-video")
        assertFalse(model.paused)
        assertEquals("go on", camera.calls.last())
        window.advance(500)
        assertEquals(5, model.recordedSeconds)
        window.advance(100)
        assertEquals(6, model.recordedSeconds, "the part of a second before the pause counts")

        // Ended while held, it is kept, and the next video starts running.
        window.renderFrame()
        window.click("pause-video")
        window.click("shutter")
        assertEquals("stop", camera.calls.last())
        assertEquals("sample:video/1", model.last?.uri)
        assertFalse(model.paused)
        model.shutter()
        assertTrue(model.recording)
        window.advance(2000)
        assertEquals(2, model.recordedSeconds)
    }

    @Test
    fun aVideoThatCannotBeHeldRunsOn() {
        val camera = SampleCamera().apply { canPause = false }
        val (window, model) = open(camera)
        model.switchMode(CaptureMode.Video)
        model.shutter()
        model.togglePause()
        window.advance(3000)
        window.renderFrame()
        assertFalse(model.paused)
        assertEquals(3, model.recordedSeconds)
    }

    @Test
    fun aPhotoWhileFilmingLeavesTheVideoRunning() {
        val camera = SampleCamera()
        val (window, model) = open(camera)
        model.switchMode(CaptureMode.Video)
        model.shutter()
        camera.answerAtOnce = false
        window.advance(2000)
        window.renderFrame()
        window.click("snap")
        assertEquals("capture Off silent", camera.calls.last(), "the video would hold the shutter's sound")
        assertTrue(model.snapping)
        window.click("snap")
        assertEquals(1, camera.calls.count { it.startsWith("capture") }, "one at a time")
        camera.finishCapture()
        assertFalse(model.snapping)
        assertEquals("sample:photo/1", model.last?.uri)
        window.advance(1000)
        assertTrue(model.recording)
        assertEquals(3, model.recordedSeconds)

        // One that fails says so, and the video goes on too.
        window.renderFrame()
        window.click("snap")
        camera.fail(video = false)
        window.renderFrame()
        assertTrue(window.shows("Could not take the photo"))
        assertTrue(model.recording)

        // A photo that is ready only after the video ended still comes, and the camera waits.
        window.click("snap")
        window.click("shutter")
        model.switchMode(CaptureMode.Photo)
        assertEquals(CaptureMode.Video, model.mode)
        assertEquals("sample:video/1", model.last?.uri)
        camera.finishCapture()
        assertEquals("sample:photo/2", model.last?.uri)
        model.switchMode(CaptureMode.Photo)
        assertEquals(CaptureMode.Photo, model.mode)
    }

    @Test
    fun aCameraWithoutPhotosWhileFilmingShowsNoButtonForThem() {
        val camera = SampleCamera(CameraInfo(hasOtherSide = true, hasFlash = true, minZoom = 1f, maxZoom = 4f))
        val (window, model) = open(camera)
        model.switchMode(CaptureMode.Video)
        model.shutter()
        window.renderFrame()
        assertTrue(window.find { it.key == "snap" }.isEmpty())
        model.snap()
        assertEquals("record", camera.calls.last())
    }

    @Test
    fun anotherAppsVideoEndsAtItsLength() {
        val camera = SampleCamera()
        val (window, model) = open(camera, request = true, startIn = CaptureMode.Video, limits = VideoLimits(seconds = 10))
        window.click("shutter")
        window.advance(4000)
        window.renderFrame()
        assertTrue(window.shows("of 00:10"))
        // The time it is held does not count.
        window.click("pause-video")
        window.advance(20_000)
        window.click("pause-video")
        window.advance(5900)
        assertTrue(model.recording)
        window.advance(100)
        assertFalse(model.recording)
        assertEquals(1, camera.calls.count { it == "stop" })
        window.renderFrame()
        assertTrue(window.shows("Video, 0:10"))
        assertTrue(window.shows("Use video"))
    }

    @Test
    fun aVideoThatEndsByItselfAtItsSizeIsShown() {
        val camera = SampleCamera()
        val (window, model) = open(camera, request = true, startIn = CaptureMode.Video, limits = VideoLimits(bytes = 300_000))
        model.shutter()
        window.advance(3000)
        model.captured(Shot("sample:video/1", null, video = true))
        assertFalse(model.recording)
        window.advance(3000)
        window.renderFrame()
        assertTrue(window.shows("Video, 0:03"))
    }

    @Test
    fun goingAwayWhileFilmingKeepsTheVideo() {
        val camera = SampleCamera()
        val (_, model) = open(camera)
        model.switchMode(CaptureMode.Video)
        model.shutter()
        model.pause()
        assertEquals(listOf("stop", "close"), camera.calls.takeLast(2))
        assertEquals("sample:video/1", model.last?.uri)
        assertFalse(model.recording)
        assertFalse(model.capturing)
    }

    @Test
    fun theFlashIsALightWhileFilming() {
        val camera = SampleCamera()
        val (window, model) = open(camera)
        model.switchMode(CaptureMode.Video)
        window.renderFrame()
        window.click("flash")
        assertTrue(model.light)
        assertEquals("torch on", camera.calls.last())
        // The light comes back when the camera opens again.
        model.pause()
        model.resume()
        assertEquals("torch on", camera.calls.last())
        model.switchMode(CaptureMode.Photo)
        assertFalse(model.light)
    }

    @Test
    fun anotherAppsRequestHasNoVideo() {
        val (window, model) = open(request = true)
        window.renderFrame()
        assertFalse(window.shows("VIDEO"))
        model.switchMode(CaptureMode.Video)
        assertEquals(CaptureMode.Photo, model.mode)
    }

    @Test
    fun swipesChangeTheModeAndTheSide() {
        val camera = SampleCamera()
        val (window, model) = open(camera)
        val preview = window.boundsOf("preview")
        val y = preview.y + preview.height / 2
        swipe(window, preview.x + preview.width * 0.8f, y, preview.x + preview.width * 0.2f, y)
        assertEquals(CaptureMode.Video, model.mode, "content follows the finger: video is on the right")
        assertNull(model.focusPoint, "a swipe is not a tap")
        swipe(window, preview.x + preview.width * 0.2f, y, preview.x + preview.width * 0.8f, y)
        assertEquals(CaptureMode.Photo, model.mode)
        val x = preview.x + preview.width / 2
        swipe(window, x, preview.y + preview.height * 0.7f, x, preview.y + preview.height * 0.3f)
        assertEquals(Facing.Front, model.facing)
    }

    // A pause before lifting: a swipe by its length, not by its speed.
    private fun swipe(window: HeadlessWindow, fromX: Float, fromY: Float, toX: Float, toY: Float) =
        window.drag(fromX, fromY, toX, toY, millis = 160, holdMillis = 300)

    @Test
    fun theExposureSliderFollowsTheFocusRing() {
        val camera = SampleCamera()
        val (window, model) = open(camera)
        model.focusAt(0.5f, 0.5f)
        window.renderFrame()
        assertTrue(model.canExpose)
        val slider = window.boundsOf("exposure")
        val preview = window.boundsOf("preview")
        assertTrue(slider.x > preview.x + preview.width / 2, "on the ring's right")

        // Dragged up a fifth of its height: about one EV brighter, on the camera's steps.
        val x = slider.x + slider.width / 2
        val from = slider.y + slider.height / 2
        var time = 5_000_000L
        window.window.touchDown(0, x, from, time)
        for (step in 1..5) {
            time += 16
            window.window.touchMove(0, x, from - step * 6f, time)
        }
        window.window.touchUp(0, x, from - 30f, time + 16)
        window.renderFrame()
        assertTrue(model.exposure > 0.6f && model.exposure < 1.4f, "brighter: ${model.exposure}")
        assertEquals(0f, (model.exposure * 3) - Math.round(model.exposure * 3), 0.001f)
        assertTrue(camera.calls.last().startsWith("exposure"))
        assertEquals(Facing.Back, model.facing, "the drag up was not a swipe")
        assertNotNull(model.focusPoint, "the ring stays while the slider moves")

        // Once the ring is gone, a badge says the exposure is changed, and gives it back.
        window.advance(CameraModel.FOCUS_RING_MILLIS + 10)
        assertNull(model.focusPoint)
        window.click("exposure-reset")
        assertEquals(0f, model.exposure)
        assertEquals("exposure 0.0", camera.calls.last())

        // Within its range, and a new tap starts from the camera's own.
        model.focusAt(0.2f, 0.2f)
        model.exposeTo(9f)
        assertEquals(2f, model.exposure, 0.001f)
        model.focusAt(0.3f, 0.3f)
        assertEquals(0f, model.exposure)
    }

    @Test
    fun theLevelFollowsThePhone() {
        val camera = SampleCamera()
        val (window, model) = open(camera)
        window.click("grid")
        camera.turn(3)
        assertEquals(3, model.tilt)
        window.renderFrame()
        // Held landscape, and lying flat: the level has no side that is up.
        camera.turn(268)
        window.renderFrame()
        assertEquals(268, model.tilt)
        camera.turn(null)
        window.renderFrame()
        assertNull(model.tilt)
    }

    @Test
    fun thePictureBesideTheShutterIsTheGallerysNewest() {
        val camera = SampleCamera().apply { galleryNewest = dev.kpui.examples.apps.camera.Shot("sample:gallery/7", null) }
        val (window, model) = open(camera)
        window.renderFrame()
        assertEquals("sample:gallery/7", model.last?.uri)
        window.click("last-photo")
        assertEquals("review sample:gallery/7", camera.calls.last())
        // A photo taken replaces it, and stays when the app comes back.
        window.click("shutter")
        assertEquals("sample:photo/1", model.last?.uri)
        camera.galleryNewest = model.last
        model.pause()
        model.resume()
        window.renderFrame()
        assertEquals("sample:photo/1", model.last?.uri)
    }

    @Test
    fun anEmptyGalleryOpensTheGallery() {
        val camera = SampleCamera()
        val (window, model) = open(camera)
        window.renderFrame()
        assertNull(model.last)
        window.click("last-photo")
        assertEquals("gallery", camera.calls.last())
    }

    @Test
    fun anotherAppsVideoIsShownToKeepOrRetake() {
        val camera = SampleCamera()
        val (window, model) = open(camera, request = true, startIn = CaptureMode.Video)
        assertEquals("open Back video", camera.calls.first())
        window.click("shutter")
        assertTrue(model.recording)
        window.advance(12_000)
        window.click("shutter")
        window.renderFrame()
        assertTrue(window.shows("Use video"))
        assertTrue(window.shows("Video, 0:12"))
        assertNull(model.last, "not the gallery's: the other app keeps it")
        window.clickText("Retake")
        assertNull(model.pending)
        assertEquals(CaptureMode.Video, model.mode)
        window.click("shutter")
        window.click("shutter")
        window.clickText("Use video")
        assertEquals("deliver sample:video/2", camera.calls.last())
    }

    @Test
    fun openedForAVideoItStartsInVideo() {
        val camera = SampleCamera()
        val (window, model) = open(camera, startIn = CaptureMode.Video)
        assertEquals(CaptureMode.Video, model.mode)
        window.renderFrame()
        assertTrue(window.shows("PHOTO"), "a plain start in video can still change to photos")
        window.click("mode-photo")
        assertEquals(CaptureMode.Photo, model.mode)
    }

    @Test
    fun aCameraThatFailedIsTriedAgain() {
        val camera = SampleCamera().apply { failure = "Another app uses the camera." }
        val (window, model) = open(camera)
        assertFalse(window.shows("Take photos with the back camera"), "that is the one which failed")
        window.click("camera-again")
        window.renderFrame()
        assertIs<CameraState.Failed>(model.status)
        // The other app is done with it.
        camera.failure = null
        window.click("camera-again")
        assertIs<CameraState.Ready>(model.status)
    }

    @Test
    fun aMissingFrontCameraLeavesAWayBack() {
        // The side is kept, so the app would fail at every start.
        val settings = SettingsStore.inMemory()
        val (_, before) = open(settings = settings)
        before.switchSide()
        assertEquals(Facing.Front, before.facing)
        host!!.dispose()
        val camera = SampleCamera().apply { failure = "This phone has no camera on that side." }
        val (window, model) = open(camera, settings, startIn = CaptureMode.Video)
        camera.failure = null
        window.click("camera-back")
        assertIs<CameraState.Ready>(model.status)
        assertEquals(Facing.Back, model.facing)
        assertEquals(CaptureMode.Photo, model.mode)
        host!!.dispose()
        assertEquals(Facing.Back, open(settings = settings).second.facing, "and the next start is fine")
    }
}
