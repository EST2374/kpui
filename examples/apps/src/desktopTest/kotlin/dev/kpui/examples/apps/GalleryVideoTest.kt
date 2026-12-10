package dev.kpui.examples.apps

import dev.kpui.*
import dev.kpui.desktop.HeadlessWindow
import dev.kpui.examples.apps.gallery.GalleryModel
import dev.kpui.examples.apps.gallery.GalleryView
import dev.kpui.examples.apps.gallery.MediaItem
import dev.kpui.examples.apps.gallery.SampleMedia
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** G3 of APPS-ROADMAP.md: videos play in the viewer, with their controls below the picture. */
class GalleryVideoTest {
    private val staleReads = ArrayList<StaleRead>()
    private var host: HeadlessWindow? = null
    private val clock = VirtualClock()
    private val source = SampleMedia(picture = { _, w, h -> square(w, h) }, clock = { clock.nowMillis })

    private fun square(width: Int, height: Int): Image {
        val surface = org.jetbrains.skia.Surface.makeRasterN32Premul(width, height)
        surface.canvas.clear(0xFF6699CC.toInt())
        return Image(width, height, surface.makeImageSnapshot())
    }

    @BeforeTest
    fun fresh() {
        Kpui.staleReadCheck = { staleReads.add(it) }
        Kpui.images.clear()
    }

    @AfterTest
    fun reset() {
        host?.dispose()
        Kpui.staleReadCheck = null
        Kpui.images.clear()
        assertEquals(emptyList<String>(), staleReads.map { it.message })
    }

    private fun open(): Pair<HeadlessWindow, GalleryModel> {
        lateinit var window: HeadlessWindow
        val model = GalleryModel(object : PlatformAsker {
            override suspend fun <A> ask(request: PlatformRequest<A>): A = window.window.ask(request)
            override suspend fun openSettings() {}
        }, source, SampleDates(), EmptyCoroutineContext)
        window = HeadlessWindow(390, 800, clock = clock) { GalleryView(model) }
        window.answerRequests = { r ->
            if (r is PermissionRequest) PermissionAnswer(r.permissions.associateWith { PermissionState.Granted }) else r.fallback
        }
        host = window
        model.resume()
        window.advance(0)
        return window to model
    }

    // A video longer than [atLeast] whose neighbours are photos, opened as from its cell.
    private fun openVideo(window: HeadlessWindow, model: GalleryModel, atLeast: Long = 20_000): MediaItem {
        val media = model.media
        val item = (1 until media.size - 1).map { media[it] }.first { it.video && it.durationMillis >= atLeast && !media[media.indexOf(it) + 1].video }
        model.open(item)
        window.settle()
        return item
    }

    private fun HeadlessWindow.settle() {
        renderFrame()
        advance(1000)
        renderFrame()
    }

    private val touchAt: Long get() = host!!.timeNanos / 1_000_000L

    private fun HeadlessWindow.tap(x: Float, y: Float) {
        renderFrame()
        val t = touchAt
        window.touchDown(0, x, y, t)
        window.touchUp(0, x, y, t + 40)
        advance(50)
    }

    @Test
    fun aVideoPlaysAsItOpensAndItsPositionMoves() {
        val (window, model) = open()
        val item = openVideo(window, model)
        val video = assertNotNull(model.video)
        assertEquals(item.id, video.item.id)
        val player = source.players.single()
        assertTrue(player.prepared && player.playing, "it plays as soon as it opens")
        assertTrue(video.playing && video.ready)
        val before = video.position
        window.advance(3000)
        // It moves in steps of a point on the seek bar, a second at the most.
        assertTrue(video.position >= before + 2000, "the position follows the player: ${video.position}")
        assertTrue(window.shows(model.durationOf(video.position)), "the controls say where it is")
        // The pause button stops it, and the position with it.
        window.click("video-toggle")
        assertFalse(video.playing)
        assertFalse(player.playing)
        val paused = video.position
        window.advance(2000)
        assertEquals(paused, video.position)
        window.click("video-toggle")
        assertTrue(video.playing && player.playing)
    }

    @Test
    fun thePositionMovesAboutAPointOfTheSeekBarAtATime() {
        assertEquals(100L, dev.kpui.examples.apps.gallery.tickMillis(5_000))
        assertEquals(240L, dev.kpui.examples.apps.gallery.tickMillis(60_000))
        assertEquals(1000L, dev.kpui.examples.apps.gallery.tickMillis(3_600_000))
    }

    @Test
    fun thePictureLiesBetweenTheBarsAndTakesTheScreenWithoutThem() {
        val (window, model) = open()
        val item = openVideo(window, model)
        val key = assertNotNull(model.video?.player?.key)
        val box = window.platformViews.single()
        assertEquals(key, box.key)
        assertTrue(box.shown, "no bar lies over the picture: it would hide it (K12)")
        val controls = window.boundsOf("video-toggle")
        assertTrue(box.bounds.bottom <= controls.top + 0.5f, "the controls are below the picture: ${box.bounds} ${controls}")
        assertTrue(box.bounds.top >= 64f - 0.5f, "the top bar is above it: ${box.bounds}")
        // A tap hides the bars and the controls: the video has the whole screen.
        val before = box.bounds
        window.tap(195f, 400f)
        window.advance(400)
        window.renderFrame()
        val alone = window.platformViews.single()
        assertTrue(alone.shown)
        assertTrue(runCatching { window.boundsOf("video-toggle") }.isFailure, "the controls hide with the bars")
        // A video wider than the screen keeps its size; it moves to the screen's middle.
        assertEquals(400f, alone.bounds.y + alone.bounds.height / 2, 1f, "centred on the screen: ${alone.bounds}")
        assertTrue(before.y + before.height / 2 < 390f, "between the bars it sat higher: $before")
        assertEquals(item.id, model.video?.item?.id)
    }

    @Test
    fun onlyThePageInFrontHasAPlayer() {
        val (window, model) = open()
        openVideo(window, model)
        val first = source.players.single()
        // Swiped on to the photo beside it: the video stops and its player is freed.
        model.next()
        window.settle()
        assertTrue(first.released)
        assertNull(model.video)
        assertTrue(window.platformViews.isEmpty(), "a photo has no platform view")
        // Back to it: a new player, playing again.
        model.previous()
        window.settle()
        assertEquals(2, source.players.size)
        assertTrue(source.players.last().playing)
        // Closing the viewer frees it as well.
        model.back()
        window.settle()
        assertTrue(source.players.last().released)
        assertNull(model.video)
    }

    @Test
    fun theAppGoingAwayFreesThePlayerAndComingBackWaitsWhereItWas() {
        val (window, model) = open()
        openVideo(window, model)
        window.advance(3000)
        val at = assertNotNull(model.video).position
        model.stopVideo()
        assertTrue(source.players.single().released, "no decoder held in the background")
        assertNull(model.video)
        window.advance(0)
        model.startVideo()
        window.advance(5000)
        val back = assertNotNull(model.video)
        assertFalse(back.playing, "it waits for the play button")
        assertEquals(at, back.position)
        assertEquals(at to true, source.players.last().seeks.first())
        window.click("video-toggle")
        assertTrue(back.playing)
    }

    @Test
    fun atItsEndItOffersToPlayAgainFromTheStart() {
        val (window, model) = open()
        val item = openVideo(window, model)
        val video = assertNotNull(model.video)
        window.advance(item.durationMillis + 500)
        window.renderFrame()
        assertTrue(video.ended)
        assertFalse(video.playing)
        assertEquals(item.durationMillis, video.position)
        assertTrue(window.platformViews.isEmpty(), "the thumbnail shows, with a play mark over it")
        window.click("video-play-${item.id}")
        assertTrue(video.playing)
        assertFalse(video.ended)
        assertEquals(0L to true, source.players.single().seeks.last(), "from the start")
        window.renderFrame()
        assertTrue(window.platformViews.single().shown)
    }

    @Test
    fun theSeekBarDoubleTapsAndSoundMoveThePlayer() {
        val (window, model) = open()
        openVideo(window, model, atLeast = 50_000)
        val video = assertNotNull(model.video)
        val player = source.players.single()
        // Dragging seeks to key frames, letting go to the exact frame.
        video.seek(20_000)
        assertEquals(20_000L to false, player.seeks.last())
        video.seekDone()
        assertEquals(20_000L to true, player.seeks.last())
        assertEquals(20_000L, video.position)
        // A double tap on the right half skips ten seconds on, on the left half back.
        window.click("video-toggle")
        window.tap(300f, 400f)
        window.tap(300f, 400f)
        assertEquals(30_000L, video.position)
        window.advance(1000)
        window.tap(90f, 400f)
        window.tap(90f, 400f)
        assertEquals(20_000L, video.position)
        assertNotNull(runCatching { window.boundsOf("video-toggle") }.getOrNull(), "a double tap leaves the bars as they are")
        // The sound goes off and on again.
        window.click("video-mute")
        assertTrue(video.muted && player.muted)
        window.click("video-mute")
        assertFalse(video.muted || player.muted)
    }

    @Test
    fun draggingTheSeekBarWhileItPlays() {
        val (window, model) = open()
        openVideo(window, model, atLeast = 50_000)
        val video = assertNotNull(model.video)
        val toggle = window.boundsOf("video-toggle")
        val mute = window.boundsOf("video-mute")
        val y = toggle.y + toggle.height / 2
        val from = toggle.right + 60f
        val to = mute.x - 60f
        window.renderFrame()
        window.window.touchDown(0, from, y, touchAt)
        for (k in 1..12) {
            window.window.touchMove(0, from + (to - from) * k / 12, y, touchAt + 30L * k)
            window.advance(30)
            window.renderFrame()
        }
        window.window.touchUp(0, to, y, touchAt + 400)
        window.advance(0)
        window.renderFrame()
        assertTrue(video.position > video.duration / 2, "dragged on: ${video.position}")
        assertEquals(true, source.players.single().seeks.last().second, "the exact frame where it let go")
        assertTrue(window.platformViews.single().shown)
    }

    @Test
    fun aVideoThatCannotPlaySaysSo() {
        val (window, model) = open()
        val media = model.media
        val item = (1 until media.size - 1).map { media[it] }.first { it.video }
        source.brokenVideos = setOf(item.id)
        model.open(item)
        window.settle()
        val video = assertNotNull(model.video)
        assertTrue(video.failed)
        assertFalse(video.playing)
        assertTrue(window.shows("This video cannot be played"))
        assertTrue(runCatching { window.boundsOf("video-toggle") }.isFailure, "no controls for what cannot play")
        assertTrue(window.platformViews.isEmpty())
    }
}
