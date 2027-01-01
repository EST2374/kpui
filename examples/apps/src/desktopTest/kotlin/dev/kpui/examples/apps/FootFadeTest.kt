package dev.kpui.examples.apps

import dev.kpui.*
import dev.kpui.desktop.HeadlessWindow
import dev.kpui.examples.apps.calendar.CalendarModel
import dev.kpui.examples.apps.calendar.CalendarPage
import dev.kpui.examples.apps.calendar.CalendarView
import dev.kpui.examples.apps.calendar.MemoryCalendars
import dev.kpui.examples.apps.calendar.calendarThemes
import dev.kpui.examples.apps.chat.ChatModel
import dev.kpui.examples.apps.chat.ChatTab
import dev.kpui.examples.apps.chat.ChatView
import dev.kpui.examples.apps.chat.chatThemes
import dev.kpui.examples.apps.clock.Alarm
import dev.kpui.examples.apps.clock.ClockModel
import dev.kpui.examples.apps.clock.ClockTab
import dev.kpui.examples.apps.clock.ClockView
import dev.kpui.examples.apps.clock.SetClockTime
import dev.kpui.examples.apps.clock.clockThemes
import dev.kpui.examples.apps.gallery.GalleryModel
import dev.kpui.examples.apps.gallery.GalleryView
import dev.kpui.examples.apps.gallery.SampleMedia
import dev.kpui.examples.apps.gallery.galleryThemes
import dev.kpui.examples.apps.messages.MessagesModel
import dev.kpui.examples.apps.messages.MessagesView
import dev.kpui.examples.apps.messages.SampleMessages
import dev.kpui.examples.apps.messages.messagesThemes
import dev.kpui.examples.apps.music.MusicModel
import dev.kpui.examples.apps.music.MusicView
import dev.kpui.examples.apps.music.Page
import dev.kpui.examples.apps.music.musicThemes
import dev.kpui.examples.apps.notes.NoteColor
import dev.kpui.examples.apps.notes.NotesModel
import dev.kpui.examples.apps.notes.NotesView
import dev.kpui.examples.apps.notes.notesThemes
import dev.kpui.examples.apps.notes.tinted
import dev.kpui.examples.apps.phone.PhoneModel
import dev.kpui.examples.apps.phone.PhoneTab
import dev.kpui.examples.apps.phone.PhoneView
import dev.kpui.examples.apps.phone.phoneThemes
import java.io.ByteArrayInputStream
import java.io.File
import javax.imageio.ImageIO
import kotlin.math.abs
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * The apps' feet (docs/LOOK.md, "The foot is the page's too"): what scrolls above a bar that
 * stays, tabs or the field for a message, fades out into the page there and ends at no edge.
 * Each page is scrolled to several places, light and dark, and drawn into `build/foot-fade/`.
 */
class FootFadeTest {
    private val windows = ArrayList<HeadlessWindow>()
    private val directory = File("build/foot-fade").apply { mkdirs() }

    private val nobody = object : PlatformAsker {
        override suspend fun <A> ask(request: PlatformRequest<A>): A = request.fallback
        override suspend fun openSettings() {}
    }

    @BeforeTest
    fun bars() {
        SystemAppearance.safeArea = Edges(36f, 0f, 48f, 0f)
    }

    @AfterTest
    fun reset() {
        windows.forEach { it.dispose() }
        SystemAppearance.safeArea = Edges.Zero
    }

    private fun open(height: Int = 700, view: () -> View): HeadlessWindow =
        HeadlessWindow(390, height, scale = 2f, clock = VirtualClock()) { view() }.also { windows += it; it.advance(0); it.renderPng() }

    private fun HeadlessWindow.arrive() {
        renderPng()
        advance(600)
        renderPng()
    }

    /**
     * Scrolls [scroller] by a few steps of [by] and checks each time that the last line above its
     * foot is the [page]'s colour from side to side, and once at least that there was something to
     * fade right above it.
     */
    private fun checkFoot(window: HeadlessWindow, name: String, scroller: Any, page: Color, by: Float = 37f) {
        var faded = 0
        for (step in 1..6) {
            window.window.scroll(195f, 330f, 0f, by)
            window.advance(400)
            val png = window.renderPng()
            if (step == 3) File(directory, "$name.png").writeBytes(png)
            val image = ImageIO.read(ByteArrayInputStream(png))
            val foot = (window.boundsOf(scroller).bottom * 2f).toInt()
            assertTrue(foot < image.height - 2 * 48, "$name: a bar is below $scroller, which ends at ${foot / 2}")
            // White cards differ from the light page by no more than 11.
            fun differs(y: Int) = (4 until image.width - 4 step 2).count { x -> !near(image.getRGB(x, y), page.argb, by = 3) }
            val edge = differs(foot - 1)
            assertTrue(edge == 0, "$name, step $step: $edge points of the line above the bar are not the page's colour")
            if (differs(foot - 40) > 40) faded++
        }
        assertTrue(faded > 0, "$name: something was scrolled to the foot")
    }

    private fun near(a: Int, b: Int, by: Int) = listOf(16, 8, 0).all { abs(((a shr it) and 0xFF) - ((b shr it) and 0xFF)) <= by }

    private fun modes(block: (ThemeMode, String) -> Unit) {
        for (mode in listOf(ThemeMode.Light, ThemeMode.Dark)) block(mode, mode.name.lowercase())
    }

    @Test
    fun theCalendarsPagesFadeAboveTheTabs() = modes { mode, m ->
        val today = CalendarDate(2026, 12, 2).epochDay
        for ((page, scroller) in listOf(CalendarPage.List to "agenda", CalendarPage.Week to "hours", CalendarPage.Day to "hours")) {
            val model = CalendarModel(MemoryCalendars.sample(today), nobody, SetClockTime((today * 1440 + 581) * 60_000L))
            val window = open { CalendarView(model, calendarThemes(mode)) }
            model.resume()
            window.advance(0)
            model.openPage(page)
            window.arrive()
            checkFoot(window, "calendar-${page.name.lowercase()}-$m", scroller, calendarThemes(mode).current.palette.window, by = if (page == CalendarPage.List) 37f else -23f)
        }
    }

    @Test
    fun theClocksPagesFadeAboveTheTabs() = modes { mode, m ->
        val time = SetClockTime(SampleDates.DEC_6_2026_NOON)
        val model = ClockModel(SettingsStore.inMemory(), time)
        for (hour in 6..18) model.requestAlarm(hour, 30, Alarm.WEEKDAYS, "Alarm $hour", skipUi = true)
        val window = open { ClockView(model, clockThemes(mode)) }
        window.arrive()
        val page = clockThemes(mode).current.palette.window
        checkFoot(window, "clock-alarms-$m", "alarms", page)
        model.tab = ClockTab.Stopwatch
        model.stopwatchToggle()
        repeat(20) { time.millis += 61_300L; model.tick(); model.lap() }
        model.stopwatchToggle()
        window.arrive()
        checkFoot(window, "clock-laps-$m", "laps", page)
    }

    @Test
    fun thePhonesListsFadeAboveTheTabs() = modes { mode, m ->
        val page = phoneThemes(mode).current.palette.window
        for ((tab, scroller) in listOf(PhoneTab.Recents to "recents", PhoneTab.Contacts to "contacts")) {
            val model = PhoneModel(nobody).apply { this.tab = tab }
            val window = open(560) { PhoneView(model, phoneThemes(mode)) }
            model.resume()
            window.arrive()
            checkFoot(window, "phone-$scroller-$m", scroller, page)
        }
    }

    @Test
    fun thePhotosFadeAboveTheTabsAndTheActions() = modes { mode, m ->
        val model = GalleryModel(nobody, SampleMedia(), SampleDates(), kotlin.coroutines.EmptyCoroutineContext)
        val window = open { GalleryView(model, galleryThemes(mode)) }
        model.resume()
        window.arrive()
        val page = galleryThemes(mode).current.palette.window
        checkFoot(window, "photos-$m", "grid", page)
        model.select(model.media.first())
        window.arrive()
        checkFoot(window, "photos-selecting-$m", "grid", page)
    }

    @Test
    fun theChatsFadeAboveTheTabsAndTheComposer() = modes { mode, m ->
        val page = chatThemes(mode).current.palette.window
        val model = ChatModel()
        val window = open(560) { ChatView(model, chatThemes(mode)) }
        window.arrive()
        checkFoot(window, "chat-chats-$m", "chats", page)
        model.show(ChatTab.People)
        window.arrive()
        checkFoot(window, "chat-people-$m", "people-list", page)
        val chat = model.chats.maxBy { it.messages.size }
        model.select(chat.id)
        window.arrive()
        // It opens at its newest message, where nothing is below.
        checkFoot(window, "chat-thread-$m", "messages-${chat.id}", page, by = -37f)
    }

    @Test
    fun aConversationFadesAboveTheBar() = modes { mode, m ->
        val model = MessagesModel(nobody, SampleMessages(), SampleDates())
        val window = open(480) { MessagesView(model, messagesThemes(mode)) }
        model.resume()
        window.advance(0)
        model.openConversation(1)
        window.arrive()
        checkFoot(window, "messages-$m", "messages", messagesThemes(mode).current.palette.window, by = -23f)
    }

    @Test
    fun theMusicFadesAboveThePlayer() = modes { mode, m ->
        for (page in listOf(Page.Home, Page.OfPlaylist(1))) {
            val model = MusicModel().apply { open(page) }
            val window = open(520) { MusicView(model, musicThemes(mode)) }
            window.arrive()
            checkFoot(window, "music-${if (page == Page.Home) "home" else "playlist"}-$m", "music-page", if (mode == ThemeMode.Dark) rgb(0x121212) else rgb(0xFFFFFF), by = 17f)
        }
    }

    @Test
    fun aNoteFadesIntoItsOwnColourAboveTheBar() = modes { mode, m ->
        val model = NotesModel()
        val color = NoteColor.entries.first { it != NoteColor.None }
        model.setColor("trip.md", color)
        val window = open { NotesView(model, notesThemes(mode)) }
        model.start()
        window.advance(0)
        model.open(model.notes.first { it.name == "trip.md" })
        model.draft!!.insert(List(60) { "Line $it of a note that goes on for longer than the screen is high" }.joinToString("\n\n"))
        window.arrive()
        window.window.scroll(195f, 330f, 0f, -20_000f)
        window.arrive()
        checkFoot(window, "note-$m", "note-page", tinted(notesThemes(mode).current, color))
    }
}
