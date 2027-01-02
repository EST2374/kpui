package dev.kpui.examples.apps

import dev.kpui.*
import dev.kpui.desktop.HeadlessWindow
import dev.kpui.examples.apps.calendar.CalendarModel
import dev.kpui.examples.apps.calendar.CalendarPage
import dev.kpui.examples.apps.calendar.CalendarView
import dev.kpui.examples.apps.calendar.MemoryCalendars
import dev.kpui.examples.apps.clock.SetClockTime
import dev.kpui.examples.apps.contacts.SampleContacts
import dev.kpui.examples.apps.gallery.GalleryModel
import dev.kpui.examples.apps.gallery.GalleryTab
import dev.kpui.examples.apps.gallery.GalleryView
import dev.kpui.examples.apps.gallery.SampleMedia
import dev.kpui.examples.apps.phone.PhoneContract
import dev.kpui.examples.apps.phone.PhoneModel
import dev.kpui.examples.apps.phone.PhoneTab
import dev.kpui.examples.apps.phone.PhoneView
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * What switches an app's main pages ([navigationFrame]): a bar at the foot of a phone held upright,
 * a rail at the side of a wide window and of a phone held sideways, in every app that has tabs.
 * `ClockViewTest` has the clock's.
 */
class NavigationFrameTest {
    private var host: HeadlessWindow? = null

    private object Granting : PlatformAsker {
        @Suppress("UNCHECKED_CAST")
        override suspend fun <A> ask(request: PlatformRequest<A>): A =
            if (request is PermissionRequest) PermissionAnswer(request.permissions.associateWith { PermissionState.Granted }) as A else request.fallback

        override suspend fun openSettings() {}
    }

    private val upright = 390 to 800
    private val beside = listOf(1100 to 720, 844 to 390)

    private fun open(size: Pair<Int, Int>, view: () -> View): HeadlessWindow {
        host?.dispose()
        return HeadlessWindow(size.first, size.second, clock = VirtualClock(), root = view).also { host = it; it.settle() }
    }

    private fun HeadlessWindow.settle() {
        advance(400)
        renderPng()
        advance(400)
        renderPng()
    }

    private fun HeadlessWindow.press(key: String) {
        click(key)
        settle()
    }

    private fun HeadlessWindow.has(key: String) = find { it.key == key && it.isVisible }.isNotEmpty()

    /** Checks that the [tabs] are below each other at the left and [page] begins right of them, or beside each other at the foot. */
    private fun HeadlessWindow.tabsStand(size: Pair<Int, Int>, tabs: List<String>, page: String) {
        val bounds = tabs.map { boundsOf(it) }
        if (size == upright) {
            assertTrue(bounds.all { it.y > size.second - 70f } && bounds.zipWithNext().all { (a, b) -> a.right <= b.left + 0.5f }, "$size: $bounds")
        } else {
            assertTrue(bounds.all { it.right <= 80f } && bounds.zipWithNext().all { (a, b) -> a.bottom <= b.top + 0.5f }, "$size: $bounds")
            assertTrue(boundsOf(page).left >= 80f, "$size: ${boundsOf(page)}")
        }
    }

    @AfterTest
    fun reset() {
        host?.dispose()
    }

    @Test
    fun theCalendarsPages() {
        val today = CalendarDate(2026, 12, 2).epochDay
        for (size in beside + upright) {
            val model = CalendarModel(MemoryCalendars.sample(today), Granting, SetClockTime((today * 1440 + 9 * 60 + 41) * 60_000L))
            val window = open(size) { CalendarView(model) }
            model.resume()
            window.settle()
            window.tabsStand(size, listOf("tab-month", "tab-week", "tab-day", "tab-list"), "go-to")
            assertTrue(window.boundsOf("more").right > size.first - 20f, "$size: the page has the rest")
            window.press("tab-week")
            assertEquals(CalendarPage.Week, model.page)
            model.release()
        }
    }

    @Test
    fun thePhotosAndTheirAlbums() {
        for (size in beside + upright) {
            val model = GalleryModel(Granting, SampleMedia(), SampleDates(), EmptyCoroutineContext)
            val window = open(size) { GalleryView(model) }
            model.resume()
            window.settle()
            window.tabsStand(size, listOf("tab-photos", "tab-albums"), "grid")
            // The cells share what the rail leaves: a row, were it full, would reach to the window's edge and not past it.
            val cells = window.find { it.key.toString().startsWith("media-") && it.isVisible }
            val first = cells.minWith(compareBy({ it.bounds.y }, { it.bounds.x })).bounds
            val room = size.first - first.x
            val columns = model.columnsFor(room, 110f)
            assertEquals(room, first.width * columns + 2f * (columns - 1), 5f, "$size")
            assertTrue(cells.all { it.bounds.right <= size.first }, "$size")
            // The strip at the right edge takes the tap for the last cell of the row beside it.
            val last = cells.filter { it.bounds.y == first.y }.maxBy { it.bounds.x }
            window.click(size.first - 6f, last.bounds.center.y)
            window.settle()
            assertEquals(last.key, "media-${model.viewing?.id}", "$size")
            model.back()
            window.settle()
            window.press("tab-albums")
            assertEquals(GalleryTab.Albums, model.tab)
            val cards = window.find { it.key.toString().startsWith("album-") && it.isVisible }
            assertTrue(cards.isNotEmpty() && cards.all { it.bounds.right <= size.first }, "$size")
            // While photos are chosen, what is done with them stands at the foot; the rail stays.
            window.press("tab-photos")
            model.select(model.media.first())
            window.settle()
            assertTrue(window.has("selection-actions"))
            assertEquals(size != upright, window.has("tab-photos"), "$size")
        }
    }

    @Test
    fun thePhonesPages() {
        for (size in beside + upright) {
            val model = PhoneModel(Granting, SampleContacts()).apply { tab = PhoneTab.Contacts }
            val window = open(size) { PhoneView(model) }
            model.resume()
            window.settle()
            window.tabsStand(size, listOf("tab-keypad", "tab-recents", "tab-contacts"), "contact-search")
            window.press("contact-1")
            // On a tablet the list stays beside the contact, both right of the rail.
            assertEquals(size == 1100 to 720, window.has("contact-search"), "$size")
            window.press("tab-keypad")
            assertEquals(PhoneTab.Keypad, model.tab)
            for (key in PhoneContract.keys.map { it.slot.id }) assertTrue(window.boundsOf(key).let { it.bottom <= size.second && it.right <= size.first }, "$size: $key")
            model.release()
        }
        // The contacts of a computer are one page: there is nothing to switch.
        val model = PhoneModel(Granting, SampleContacts(), contactsOnly = true)
        val window = open(1100 to 720) { PhoneView(model) }
        model.resume()
        window.settle()
        assertFalse(window.has("tab-contacts"))
        assertEquals(12f, window.boundsOf("contact-search").left)
        model.release()
    }

    @Test
    fun aWiderRailTakesItsRoomFromThePage() {
        val model = GalleryModel(Granting, SampleMedia(), SampleDates(), EmptyCoroutineContext)
        val window = open(1100 to 720) { GalleryView(model) }
        model.resume()
        window.settle()
        window.press("navigation-menu")
        assertEquals(240f, window.boundsOf("grid").left)
        val cells = window.find { it.key.toString().startsWith("media-") && it.isVisible }
        assertEquals(1100f, cells.maxOf { it.bounds.right }, 1f)
    }
}
