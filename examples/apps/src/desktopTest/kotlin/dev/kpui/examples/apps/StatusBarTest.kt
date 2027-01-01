package dev.kpui.examples.apps

import dev.kpui.*
import dev.kpui.desktop.HeadlessWindow
import dev.kpui.examples.apps.launcher.LauncherClock
import dev.kpui.examples.apps.launcher.LauncherModel
import dev.kpui.examples.apps.launcher.LauncherView
import dev.kpui.examples.apps.launcher.MemoryStore
import dev.kpui.examples.apps.launcher.SampleCatalog
import dev.kpui.examples.apps.settings.Grant
import dev.kpui.examples.apps.settings.PhoneSetting
import dev.kpui.examples.apps.settings.SamplePhoneSettings
import dev.kpui.examples.apps.statusbar.Backdrop
import dev.kpui.examples.apps.statusbar.BarGround
import dev.kpui.examples.apps.statusbar.BarGrounds
import dev.kpui.examples.apps.statusbar.BarMedia
import dev.kpui.examples.apps.statusbar.BarNotification
import dev.kpui.examples.apps.statusbar.BarStatus
import dev.kpui.examples.apps.statusbar.Cutout
import dev.kpui.examples.apps.statusbar.MediaButton
import dev.kpui.examples.apps.statusbar.MediaCardView
import dev.kpui.examples.apps.statusbar.MediaKey
import dev.kpui.examples.apps.statusbar.ShadePanelView
import dev.kpui.examples.apps.statusbar.StatusBarModel
import dev.kpui.examples.apps.statusbar.StatusBarPlatform
import dev.kpui.examples.apps.statusbar.StatusBarSwitch
import dev.kpui.examples.apps.statusbar.StatusBarView
import java.io.File
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** kpui's status bar and its panel, pulled and swiped with a finger on a phone-sized window. */
class StatusBarTest {
    private val phone = SamplePhoneSettings(granted = mutableSetOf(Grant.WriteSettings, Grant.DoNotDisturb))
    private val done = ArrayList<String>()
    private var host: HeadlessWindow? = null
    private var position = 45_000L

    private val platform = object : StatusBarPlatform {
        override fun showPanel(shown: Boolean) { done += if (shown) "show" else "hide" }
        override fun open(notification: BarNotification) { done += "open ${notification.key}" }
        override fun act(notification: BarNotification, index: Int) { done += "act ${notification.key} $index" }
        override fun dismiss(notification: BarNotification) { done += "dismiss ${notification.key}" }
        override fun showMedia(shown: Boolean) { done += if (shown) "show media" else "hide media" }
        override fun mediaPosition(): Long = position
        override fun press(key: MediaKey) { done += "press $key" }
        override fun pressMedia(index: Int) { done += "extra $index" }
        override fun seekMedia(position: Long) { done += "seek"; this@StatusBarTest.position = position }
        override fun openMedia() { done += "player" }
        override fun setTorch(on: Boolean) { done += "torch $on" }
        override fun openSystemPanel() { done += "system" }
        override fun openSettings() { done += "settings" }
        override fun requestNotificationAccess() { done += "access" }
    }

    /** The bar and the panel over a stand-in for an app, as their two windows lie on a phone. */
    private class Phone(val model: StatusBarModel, themes: Themes) : View() {
        private val bar = StatusBarView(model, themes)
        private val panel = ShadePanelView(model, themes)
        private val card = MediaCardView(model, themes)

        override fun render(): Element = div {
            relative(); sizeFull(); bg(rgb(0x7A8F86))
            div { absolute(); left(0.px); right(0.px); top(0.px); child(bar) }
            if (model.mediaShowing) div { id("card"); absolute(); left(0.px); right(0.px); bottom(0.px); top(model.barHeight.px); child(card) }
            if (model.showing) div { id("panel"); absolute(); inset(0.px); child(panel) }
        }
    }

    // The phone's time, which the virtual clock moves: 09:41 on the day the samples are of.
    private val clock = VirtualClock()
    private val nineFortyOne = 1_766_310_060_000L

    private fun open(mode: ThemeMode = ThemeMode.Dark, height: Int = 844): Pair<StatusBarModel, HeadlessWindow> {
        val model = StatusBarModel(phone, platform, now = { nineFortyOne + clock.nowMillis })
        model.status = BarStatus("09:41", "Mon, 21 December", battery = 78, wifi = 3, mobile = 4)
        model.torch = false
        model.cutout = Cutout(180f, 210f)
        model.screenHeight = height.toFloat()
        model.notifications = listOf(
            BarNotification("a", "kpui Messages", "Anna", "Are you coming to the market later? We meet at six by the big tree.", "now", actions = listOf("Mark as read")),
            BarNotification("b", "Calendar", "Dentist", "Tomorrow, 08:30", "12 min"),
            BarNotification("c", "Files", "Copying 214 photos", "61 %", clearable = false),
        )
        val window = HeadlessWindow(390, height, scale = 2f, clock = clock) { Phone(model, kpuiThemes(mode)) }
        window.renderPng()
        host = window
        return model to window
    }

    @AfterTest
    fun close() {
        host?.dispose()
    }

    // For what never settles: the bars of a song that plays move for as long as it does.
    private fun HeadlessWindow.later() {
        renderFrame(); advance(400); renderPng()
    }

    @Test
    fun aFlickThatIsOverAfterOneMoveOpensThePanel() {
        val (model, window) = open()
        window.window.touchDown(1, 300f, 10f, 1000)
        window.window.touchMove(1, 300f, 70f, 1012)
        window.window.touchUp(1, 300f, 500f, 1100)
        window.settle()
        assertTrue(model.open)
    }

    private val song = BarMedia(
        "Music", "MIRROR", "Ado", output = "JBL Tune Flex", duration = 180_000, canSeek = true, note = "c",
        cover = cover(), buttons = listOf(MediaButton("Like", dot()), MediaButton("Shuffle", dot())),
    )

    private fun cover(): Image {
        val picture = java.awt.image.BufferedImage(96, 96, java.awt.image.BufferedImage.TYPE_INT_ARGB)
        val g = picture.createGraphics()
        g.paint = java.awt.GradientPaint(0f, 0f, java.awt.Color(0x2B2F77), 96f, 96f, java.awt.Color(0xE0567A))
        g.fillRect(0, 0, 96, 96)
        g.dispose()
        return decoded(picture)
    }

    /** A white shape, as Android's small icons are. */
    private fun dot(): Image {
        val picture = java.awt.image.BufferedImage(36, 36, java.awt.image.BufferedImage.TYPE_INT_ARGB)
        val g = picture.createGraphics()
        g.color = java.awt.Color.WHITE; g.fillOval(8, 8, 20, 20); g.dispose()
        return decoded(picture)
    }

    private fun decoded(picture: java.awt.image.BufferedImage): Image {
        val bytes = java.io.ByteArrayOutputStream().also { javax.imageio.ImageIO.write(picture, "png", it) }.toByteArray()
        return decodeImage(bytes)!!
    }

    @Test
    fun aJourneyStandsBesideTheClockAndATapOpensIt() {
        val (model, window) = open()
        val before = model.notifications
        val journey = BarNotification("j", "Maps", "Tram 1 towards Lighthouse", "Leaves 08:52 from Harbour", glyph = dot(), clearable = false, live = "08:52")
        model.notifications = listOf(journey) + before
        window.settle()
        assertTrue(window.shows("08:52"))
        window.screenshot(File("build/statusbar/live-pill.png"))
        model.notifications = listOf(journey.copy(live = "2 stops")) + before
        // Beside it a song has room for its cover.
        model.media = song
        window.settle()
        assertTrue(window.shows("2 stops"))
        window.screenshot(File("build/statusbar/live-and-media-pill.png"))
        window.clickText("2 stops")
        assertEquals("open j", done.last())
        assertFalse(model.showing || model.mediaOpen, "a tap on the pill opens its app alone")

        // It goes with its notification.
        model.notifications = before
        window.settle()
        assertFalse(window.shows("2 stops") && window.find { it.key == "live-pill" }.single().bounds.width > 0f)
    }

    @Test
    fun aCallCountsBesideTheClockAndInThePanel() {
        val (model, window) = open()
        val before = model.notifications
        // Android counts a call's notification from `when`; the phone app posts it once, when
        // the call is answered, and its words do not change after.
        val call = BarNotification(
            "call", "kpui Phone", "Anna", "Ongoing call", glyph = dot(), clearable = false, actions = listOf("Hang up"),
            counting = nineFortyOne - 65_000L,
        )
        model.notifications = listOf(call) + before
        window.settle()
        assertTrue(window.shows("1:05"), "the call's length stands beside the clock")
        window.advance(1000)
        window.renderPng()
        assertTrue(window.shows("1:06"), "and goes on")
        window.screenshot(File("build/statusbar/call-pill.png"))

        window.advance(60_000)
        window.renderPng()
        assertTrue(window.shows("2:06"))
        model.openPanel()
        window.settle()
        assertTrue(window.shows("kpui Phone · 2:06"), "the panel counts it too")
        window.screenshot(File("build/statusbar/call-panel.png"))
        model.close()
        window.settle()

        // A timer counts down, and stands still at 0:00 once it is over.
        model.notifications = listOf(call.copy(key = "timer", app = "Clock", title = "Timer", text = "", actions = emptyList(), counting = nineFortyOne + clock.nowMillis + 10_000L, countsDown = true)) + before
        window.settle()
        assertTrue(window.shows("0:10"))
        window.advance(4000)
        window.renderPng()
        assertTrue(window.shows("0:06"))

        // With nothing that counts, nothing ticks any more.
        model.notifications = before
        window.settle()
        assertTrue(clock.isIdle, "no tick is left once nothing counts")
    }

    @Test
    fun aSongStandsBesideTheClockAndATapOpensItsPlayer() {
        val (model, window) = open()
        assertFalse(window.shows("MIRROR"))
        model.media = song
        window.later()
        window.screenshot(File("build/statusbar/media-pill.png"))
        window.clickText("MIRROR")
        assertTrue(model.mediaOpen)
        assertFalse(model.showing, "a tap on the pill does not pull the panel")
        window.later()
        window.screenshot(File("build/statusbar/media-card.png"))
        assertTrue(window.shows("JBL Tune Flex") && window.shows("Ado") && window.shows("0:45") && window.shows("3:00"))
        window.click("media-play"); window.click("media-next"); window.click("media-extra-1")
        assertEquals(listOf("show media", "press PlayPause", "press Next", "extra 1"), done)
        // A tap beside the card closes it, once it has gone back up.
        window.window.touchDown(1, 200f, 700f, 5000); window.window.touchUp(1, 200f, 700f, 5050)
        window.later()
        assertFalse(model.mediaShowing)
        assertEquals("hide media", done.last())
    }

    @Test
    fun theCardIsReadableInTheLightDesignToo() {
        val (model, window) = open(ThemeMode.Light)
        model.media = song
        model.toggleMedia()
        window.later()
        window.screenshot(File("build/statusbar/media-card-light.png"))
        assertTrue(window.shows("MIRROR") && window.shows("Ado"))
    }

    @Test
    fun theSongMovesOnWhileItsCardShowsAndAFingerTakesItElsewhere() {
        val (model, window) = open()
        model.media = song
        model.toggleMedia()
        window.later()
        position = 60_000
        window.advance(600)
        assertTrue(window.shows("1:00"))
        val line = window.find { it.key == "media-line" }.single().bounds
        val y = line.y + line.height / 2
        window.window.touchDown(1, line.x + 20f, y, 9000)
        window.window.touchMove(1, line.x + line.width / 2, y, 9200)
        window.renderFrame()
        assertTrue(window.shows("1:30"), "the line follows the finger")
        window.window.touchUp(1, line.x + line.width / 2, y, 9250)
        assertEquals("seek", done.last())
        assertEquals(90_000f, position.toFloat(), 1500f)
    }

    @Test
    fun aPausedSongKeepsItsPillForAWhileAndAGoneOneDoesNot() {
        val (model, window) = open()
        model.media = song
        window.settle()
        model.media = song.copy(playing = false)
        window.settle()
        assertTrue(model.pill)
        window.advance(StatusBarModel.PAUSED_MILLIS + 100)
        assertFalse(model.pill)
        model.media = song
        assertTrue(model.pill)
        model.toggleMedia()
        model.media = null
        window.settle()
        assertFalse(model.pill || model.mediaShowing)
    }

    @Test
    fun thePanelShowsThePlayerInPlaceOfItsNotification() {
        val (model, window) = open()
        assertTrue(model.stacks.any { it.key == "c" })
        model.media = song
        model.toggleMedia()
        model.openPanel()
        window.later()
        window.screenshot(File("build/statusbar/media-panel.png"))
        assertFalse(model.mediaShowing, "the panel has the card in it")
        assertTrue(window.shows("JBL Tune Flex"))
        assertFalse(window.shows("Copying 214 photos"))
        window.click("media-song")
        assertEquals("player", done.last { it != "hide" })
    }

    @Test
    fun overTheHomeScreenTheWallpaperShowsThroughAndTheSignsFollowIt() {
        val (model, window) = open()
        fun shot(name: String): java.awt.image.BufferedImage {
            window.settle()
            val file = File("build/statusbar/$name.png")
            window.screenshot(file)
            return javax.imageio.ImageIO.read(file)
        }
        // Between the clock and the cutout there is only the bar itself.
        fun java.awt.image.BufferedImage.luminance(x: Int, y: Int): Int =
            getRGB(x, y).let { ((it shr 16 and 0xFF) + (it shr 8 and 0xFF) + (it and 0xFF)) / 3 }
        fun java.awt.image.BufferedImage.clock(): List<Int> =
            (36 until 110).flatMap { x -> (0 until (model.barHeight * 2).toInt()).map { y -> luminance(x, y) } }
        val behind = (0x7A + 0x8F + 0x86) / 3

        assertTrue(shot("bar-app").luminance(300, 6) < 40)

        model.backdrop = Backdrop(light = true)
        val light = shot("bar-light-wallpaper")
        assertEquals(behind, light.luminance(300, 6))
        assertTrue(light.clock().min() < 60, "dark signs on a light wallpaper")
        assertTrue(light.clock().max() <= behind + 2)

        model.backdrop = Backdrop(light = false)
        val shaded = shot("bar-dark-wallpaper")
        assertTrue(shaded.clock().max() > 200, "white signs on a dark wallpaper")
        assertTrue(shaded.luminance(300, 6) < behind, "with a shade, since it may be bright there")
        model.backdrop = Backdrop(light = false, uneven = false)
        assertEquals(behind, shot("bar-dark-strip").luminance(300, 6), "none where it is known to be dark")

        model.backdrop = null
        window.renderFrame()
        assertTrue(shot("bar-app").luminance(300, 6) < 40)
    }

    @Test
    fun overAnAppTheBarHasTheAppsColourAndSignsThatCanBeReadOnIt() {
        val (model, window) = open()
        fun shot(name: String): java.awt.image.BufferedImage {
            window.settle()
            val file = File("build/statusbar/$name.png")
            window.screenshot(file)
            return javax.imageio.ImageIO.read(file)
        }
        fun java.awt.image.BufferedImage.bar(): Color = Color(getRGB(300, 6))
        fun java.awt.image.BufferedImage.clock(): List<Int> =
            (36 until 110).flatMap { x -> (0 until (model.barHeight * 2).toInt()).map { y -> getRGB(x, y) shr 8 and 0xFF } }

        // The weather's sky at night, and a page as light as paper, whatever the phone's mode is.
        val night = rgb(0x101733)
        model.ground = BarGround(night, dark = true)
        val dark = shot("bar-weather-night")
        assertEquals(night, dark.bar())
        assertTrue(dark.clock().max() > 200, "white signs on the night")
        val paper = rgb(0xF4F1EA)
        model.ground = BarGround(paper, dark = false)
        val light = shot("bar-paper")
        assertEquals(paper, light.bar())
        assertTrue(light.clock().min() < 60, "dark signs on paper")

        // The home screen's wallpaper goes before it, and without either the theme's colour is back.
        model.backdrop = Backdrop(light = false, uneven = false)
        assertTrue(shot("bar-app-left").bar() != paper)
        model.backdrop = null
        model.ground = null
        assertTrue(shot("bar-app").bar().let { it != paper && it != night })
    }

    @Test
    fun onlyTheAppInFrontSaysWhichColourTheBarHas() {
        val said = ArrayList<BarGround?>()
        val grounds = BarGrounds { said += it }
        val weather = BarGround(rgb(0x101733), dark = true)
        val notes = BarGround(rgb(0xFFFFFF), dark = false)
        grounds.tell("weather", weather)
        // The next app is there before the last one is gone.
        grounds.tell("notes", notes)
        grounds.left("weather")
        assertEquals(listOf<BarGround?>(weather, notes), said)
        grounds.left("notes")
        assertEquals(null, said.last())
        // A process that ends takes the word of its apps with it, and only theirs.
        grounds.tell("camera", weather)
        grounds.leftIf { it == "photos" }
        assertEquals(weather, said.last())
        grounds.leftIf { it == "camera" }
        assertEquals(null, said.last())
        assertEquals(5, said.size)
    }

    @Test
    fun aPullOnTheBarOpensThePanelAndItsEdgeFollowsTheFinger() {
        val (model, window) = open()
        window.screenshot(File("build/statusbar/bar.png"))
        assertTrue(window.shows("09:41"))
        assertFalse(model.showing)
        window.window.touchDown(1, 100f, 10f, 1000)
        window.window.touchMove(1, 100f, 200f, 1100)
        window.window.touchMove(1, 100f, 422f, 1400)
        assertEquals(0.5f, model.pull, 0.01f)
        assertEquals(listOf("show"), done)
        window.renderPng()
        window.screenshot(File("build/statusbar/half.png"))
        window.window.touchUp(1, 100f, 422f, 1900)
        window.settle()
        assertTrue(model.open)
        assertTrue(window.shows("Dentist"))
        window.screenshot(File("build/statusbar/panel-dark.png"))
    }

    @Test
    fun aShortSlowPullFallsBackAndAFlickOpens() {
        val (model, window) = open()
        window.drag(100f, 10f, 100f, 80f, millis = 600, holdMillis = 300)
        window.settle()
        assertFalse(model.showing)
        assertEquals(listOf("show", "hide"), done)
        window.drag(100f, 10f, 100f, 90f, millis = 80)
        window.settle()
        assertTrue(model.open)
    }

    @Test
    fun thePanelKeepsTheFingersSpeedAndForgetsItWhenAButtonOpensIt() {
        val (model, window) = open()
        window.drag(100f, 10f, 100f, 90f, millis = 80)
        // 1000 px a second on a screen of 844.
        assertTrue(model.speed in 0.8f..1.6f, "speed ${model.speed}")
        window.settle()
        model.close()
        assertEquals(0f, model.speed)
        window.settle()
        assertFalse(model.showing)
    }

    @Test
    fun aFingerUpTheHandleAndBackCloseIt() {
        val (model, window) = open()
        model.openPanel(); window.settle()
        window.drag("shade-handle", 0f, -400f)
        window.settle()
        assertFalse(model.showing)
        model.openPanel(); window.settle()
        assertTrue(window.window.back())
        window.settle()
        assertFalse(model.showing)
        model.openPanel(); window.settle()
        window.click("shade-handle"); window.settle()
        assertFalse(model.showing)
        // Opened again while it closes, it stays.
        model.openPanel(); window.settle()
        model.close(); window.advance(80); model.openPanel(); window.settle()
        assertTrue(model.showing)
        assertFalse(phone.watched.not(), "the settings are followed while it shows")
        model.hideNow()
        assertFalse(phone.watched)
    }

    @Test
    fun swipingTakesANotificationAwayButNotARunningOne() {
        val (model, window) = open()
        model.openPanel(); window.settle()
        window.drag("note-b", 220f, 0f); window.settle()
        assertEquals(listOf("a", "c"), model.notifications.map { it.key })
        assertTrue("dismiss b" in done)
        window.drag("note-c", 220f, 0f); window.settle()
        window.drag("note-a", 40f, 0f, holdMillis = 300); window.settle()
        assertEquals(listOf("a", "c"), model.notifications.map { it.key })
        assertFalse(done.any { it.startsWith("open") }, "a swipe is no tap")
        window.click("act-0")
        assertTrue("act a 0" in done)
        window.click("clear-all"); window.settle()
        assertEquals(listOf("c"), model.notifications.map { it.key })
        window.click("note-c"); window.settle()
        assertTrue("open c" in done)
        assertFalse(model.showing)
    }

    @Test
    fun notificationsOfAKindShareACardUntilItIsUnfolded() {
        // High enough for all four cards of the group.
        val (model, window) = open(height = 1200)
        model.notifications = listOf(
            BarNotification("m1", "Chat", "Anna", "Are you coming to the market later?", "now", group = "chat"),
            BarNotification("b", "Calendar", "Dentist", "Tomorrow, 08:30", "12 min"),
            BarNotification("m2", "Chat", "Ben", "See you there", "2 min", group = "chat"),
            BarNotification("m3", "Chat", "Clara of the long name next door", "Bring the big basket", "5 min", group = "chat"),
            BarNotification("m4", "Chat", "Dora", "Fine with me", "9 min", group = "chat"),
            // A group of one is a card like any other.
            BarNotification("s", "Shop", "Your parcel", "Arrives today", group = "shop"),
        )
        model.openPanel(); window.settle()
        assertEquals(listOf("chat" to 4, "b" to 1, "s" to 1), model.stacks.map { it.key to it.notes.size })
        assertTrue(window.shows("+ 1 more"))
        assertFalse(window.shows("Fine with me"), "the fourth is a number until the group is unfolded")
        window.screenshot(File("build/statusbar/stack-folded.png"))

        window.click("stack-chat"); window.settle()
        assertFalse(done.any { it.startsWith("open") }, "a tap on a group unfolds it and opens nothing")
        assertTrue(window.shows("Fine with me"))
        window.screenshot(File("build/statusbar/stack-unfolded.png"))
        window.drag("note-m4", 220f, 0f); window.settle()
        assertTrue("dismiss m4" in done)
        assertEquals(3, model.stacks.first().notes.size)

        window.click("fold-chat"); window.settle()
        assertTrue(model.unfolded.isEmpty())
        window.drag("stack-chat", 220f, 0f); window.settle()
        assertEquals(listOf("b", "s"), model.notifications.map { it.key })
        assertTrue(listOf("dismiss m1", "dismiss m2", "dismiss m3").all { it in done })
    }

    @Test
    fun aGroupIsFoldedAgainWhenThePanelComesBack() {
        val (model, window) = open()
        model.notifications = listOf(
            BarNotification("m1", "Chat", "Anna", "One", group = "chat"),
            BarNotification("m2", "Chat", "Ben", "Two", group = "chat"),
            BarNotification("r", "Music", "Night Drive", "Playing", clearable = false, group = "chat-running"),
        )
        model.openPanel(); window.settle()
        window.click("stack-chat"); window.settle()
        assertEquals(setOf("chat"), model.unfolded)
        model.close(); window.settle()
        model.openPanel(); window.settle()
        assertTrue(model.unfolded.isEmpty())
        assertEquals(1, window.find { it.key == "stack-chat" }.size)
    }

    @Test
    fun aGroupThatMayNotGoStaysUnderASwipe() {
        val (model, window) = open()
        model.notifications = listOf(
            BarNotification("d1", "Files", "Copying photos", "61 %", clearable = false, group = "files"),
            BarNotification("d2", "Files", "Copying music", "12 %", clearable = false, group = "files"),
        )
        model.openPanel(); window.settle()
        window.drag("stack-files", 220f, 0f); window.settle()
        assertEquals(2, model.notifications.size)
        // Nor is it a tap, however short it was.
        window.drag("stack-files", 30f, 0f, holdMillis = 200); window.settle()
        assertTrue(model.unfolded.isEmpty())
        assertFalse(done.any { it.startsWith("dismiss") })
    }

    @Test
    fun aPlayersButtonsArePicturesAndStillSayWhatTheyDo() {
        val (model, window) = open()
        val play = mark()
        model.notifications = listOf(
            BarNotification(
                "p", "Music", "Night Drive", "The Midnight", clearable = false,
                actions = listOf("Previous", "Pause", "Next", "Add to favourites", "Close"),
                actionGlyphs = listOf(play, play, play, play, play),
            ),
            // One picture missing: words, as before.
            BarNotification("a", "kpui Messages", "Anna", "Hello", "now", actions = listOf("Mark as read", "Mute"), actionGlyphs = listOf(play, null)),
        )
        model.openPanel(); window.settle()
        window.screenshot(File("build/statusbar/player.png"))
        // The one white picture an app gives is drawn in the colour of the words beside it.
        val tints = window.renderFrame().ops.filterIsInstance<DrawOp.Picture>().mapNotNull { it.tint }
        assertEquals(5, tints.size)
        assertEquals(kpuiThemes(ThemeMode.Dark).current.palette.text, tints.distinct().single())
        assertFalse(window.shows("Pause"))
        assertFalse(window.shows("Add to favourites"))
        assertTrue(window.shows("Mark as read"))
        // All five side by side, none pushed out of the card.
        val card = window.boundsOf("note-p")
        val last = window.boundsOf("act-4")
        assertTrue(last.x + last.width <= card.x + card.width, "the fifth button ends at ${last.x + last.width}, the card at ${card.x + card.width}")
        assertEquals(40f, last.width)
        window.click("act-3")
        assertTrue("act p 3" in done)
    }

    /** A filled white triangle, as a player's "play" comes from its app. */
    private fun mark(): Image {
        val picture = java.awt.image.BufferedImage(40, 40, java.awt.image.BufferedImage.TYPE_INT_ARGB)
        val g = picture.createGraphics()
        g.color = java.awt.Color.WHITE
        g.fillPolygon(intArrayOf(10, 32, 10), intArrayOf(6, 20, 34), 3)
        g.dispose()
        val bytes = java.io.ByteArrayOutputStream()
        javax.imageio.ImageIO.write(picture, "png", bytes)
        return decodeImage(bytes.toByteArray())
    }

    @Test
    fun theTilesSwitchWhatAnAppMayAndLeaveForTheRest() {
        val (model, window) = open(ThemeMode.Light)
        model.openPanel(); window.settle()
        window.screenshot(File("build/statusbar/panel-light.png"))
        val quiet = model.settings.doNotDisturb == true
        window.click("tile-Quiet"); window.settle()
        assertEquals(!quiet, model.settings.doNotDisturb)
        window.click("tile-Torch")
        assertTrue("torch true" in done)
        val before = model.settings.brightness
        window.drag("brightness", 60f, 0f); window.settle()
        assertTrue(model.settings.brightness != before)
        assertTrue(model.showing, "the slider's drag is not the panel's")
        window.click("tile-Wifi"); window.settle()
        assertEquals(listOf(PhoneSetting.Wifi), phone.opened)
        assertFalse(model.showing)
    }

    @Test
    fun aTileWithoutItsGrantAsksForItOnTheSystemsPage() {
        phone.granted.clear()
        val (model, window) = open()
        model.openPanel(); window.settle()
        window.click("tile-Rotate"); window.settle()
        assertEquals(listOf(Grant.WriteSettings), phone.unlocked)
        assertFalse(model.showing)
    }

    @Test
    fun itIsOffUntilTurnedOnInTheLaunchersSettings() {
        assertFalse(StatusBarSwitch.isOn(SettingsStore.inMemory()))
        val model = LauncherModel(SampleCatalog().apply { lockAccess = false }, LauncherClock { "09:41" to "Monday" }, store = MemoryStore())
        // As high as the settings are down to this row.
        val window = HeadlessWindow(390, 1100, scale = 2f, clock = VirtualClock()) { LauncherView(model) }
        host = window
        window.renderPng()
        assertEquals(false, model.statusBar)
        model.openSettings(); window.settle()
        window.scrollSettingsTo("status-bar-on")
        window.click("status-bar-on"); window.settle()
        assertEquals(true, model.statusBar)
        // Without its service the settings say what is missing.
        assertTrue(window.find { it.key == "allow-status-bar" }.isNotEmpty())
        window.screenshot(File("build/statusbar/launcher-settings.png"))
        window.click("status-bar-off"); window.settle()
        assertEquals(false, model.statusBar)
    }
}
