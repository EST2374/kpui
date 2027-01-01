package dev.kpui.examples.apps

import dev.kpui.*
import dev.kpui.desktop.HeadlessWindow
import dev.kpui.examples.apps.contacts.SampleContacts
import dev.kpui.examples.apps.phone.CallEntry
import dev.kpui.examples.apps.phone.CallSource
import dev.kpui.examples.apps.phone.CallType
import dev.kpui.examples.apps.phone.CallsModel
import dev.kpui.examples.apps.phone.PhoneModel
import dev.kpui.examples.apps.phone.phoneThemes
import dev.kpui.examples.apps.phone.PhoneTab
import dev.kpui.examples.apps.phone.PhoneView
import dev.kpui.examples.apps.phone.PlacedCall
import dev.kpui.examples.apps.phone.SampleCalls
import dev.kpui.examples.apps.phone.SampleLine
import dev.kpui.examples.apps.phone.callDuration
import dev.kpui.examples.apps.phone.groupCalls
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import java.io.File

/** T2 of APPS-ROADMAP.md: the call log grouped by day, calling back, and the favourites. */
class CallsTest {
    private val staleReads = ArrayList<StaleRead>()
    private var host: HeadlessWindow? = null
    private val line = SampleLine()
    private val dates = SampleDates()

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
        source: CallSource = SampleCalls(),
        allowed: Boolean = true,
        contacts: SampleContacts = SampleContacts(),
        themes: Themes = phoneThemes(),
    ): Pair<HeadlessWindow, PhoneModel> {
        lateinit var window: HeadlessWindow
        val model = PhoneModel(object : PlatformAsker {
            override suspend fun <A> ask(request: PlatformRequest<A>): A = window.window.ask(request)
            override suspend fun openSettings() {}
        }, contacts, line, source, dates)
        model.tab = PhoneTab.Recents
        window = HeadlessWindow(390, 800, clock = VirtualClock()) { PhoneView(model, themes) }
        if (!allowed) {
            window.answerRequests = { r ->
                if (r is PermissionRequest) PermissionAnswer(r.permissions.associateWith { PermissionState.Denied }) else r.fallback
            }
        }
        host = window
        model.resume()
        window.advance(0)
        return window to model
    }

    @Test
    fun callsInARowFromOneNumberOfOneKindOnOneDayAreOneRow() = runBlocking {
        val groups = groupCalls(SampleCalls().calls(), dates)
        val rows = groups.map { (it.latest.name ?: it.latest.number.ifEmpty { "?" }) to it.calls.size }
        assertEquals(
            listOf(
                "Anna Berg" to 2, "Jonas Anders" to 1, "0221 4455667" to 1,
                // Mia called and was called: two kinds, two rows.
                "Mia Schneider" to 1, "?" to 1, "Mia Schneider" to 1,
                "Ben Hoffmann" to 1, "Luca Romano" to 1, "Luca Romano" to 1, "Sophie Wagner" to 2,
            ),
            rows,
        )
        // A row keeps its key when a newer call joins it.
        val anna = groups.first()
        assertEquals(anna.key, groupCalls(anna.calls.drop(1), dates).first().key)
    }

    @Test
    fun daysAreNamedFromToday() {
        val model = CallsModel(SampleCalls(), dates)
        val today = dates.day(dates.now())
        assertEquals("Today", model.dayLabel(today))
        assertEquals("Yesterday", model.dayLabel(today - 1))
        assertEquals("Friday, 4 December", model.dayLabel(today - 2))
        assertEquals("Thursday, 29 February 2024", dates.dayName(dates.day(1_709_208_000_000L)))
        assertEquals("11:35", dates.time(dates.now() - 25 * 60_000L))
        assertEquals("0:05", dates.time(SampleDates.DEC_6_2026_NOON - 12 * 3_600_000L + 5 * 60_000L))
        model.release()
    }

    @Test
    fun durationsAreShort() {
        assertEquals("45 s", callDuration(45))
        assertEquals("5 min 12 s", callDuration(312))
        assertEquals("21 min", callDuration(1260))
        assertEquals("1 h 7 min", callDuration(4020))
    }

    @Test
    fun theLogShowsDaysNamesCountsAndTimes() {
        val (window, _) = open()
        assertTrue(window.shows("Recents"))
        assertTrue(window.shows("Today"))
        assertTrue(window.shows("Anna Berg (2)"))
        assertTrue(window.shows("11:35"))
        // A number without a contact is shown formatted; a hidden one says so.
        assertTrue(window.shows("0221 4455667"))
        assertTrue(window.shows("Yesterday"))
        assertTrue(window.shows("Unknown number"))
    }

    @Test
    fun aTapOpensTheRowAndItsButtonCallsBack() {
        val (window, model) = open()
        val anna = model.calls.groups.first()
        window.clickText("Anna Berg (2)")
        assertEquals(anna.key, model.calls.open)
        assertTrue(window.shows("+49 151 23456789"))
        assertTrue(window.shows("11:20"))
        assertTrue(line.calls.isEmpty(), "opening a row calls nobody")
        window.click("call-back")
        window.advance(0)
        assertEquals(listOf(PlacedCall("+49 151 23456789", mayCall = true)), line.calls)
        window.clickText("Anna Berg (2)")
        assertEquals(null, model.calls.open)
    }

    @Test
    fun aNewCallShowsAtOnce() {
        val source = SampleCalls()
        val (window, _) = open(source)
        source.add(CallEntry(99, "+49 151 23456789", CallType.Missed, dates.now() - 60_000L, name = "Anna Berg"))
        window.advance(0)
        assertTrue(window.shows("Anna Berg (3)"))
    }

    @Test
    fun nothingIsReadBeforeTheAppMay() {
        var read = 0
        val source = object : CallSource {
            override suspend fun calls(): List<CallEntry> { read++; return emptyList() }
        }
        val (window, model) = open(source, allowed = false)
        assertEquals(0, read)
        assertFalse(model.calls.loaded)
        assertTrue(window.shows("Your contacts and calls"))
    }

    @Test
    fun favouritesAreTilesAboveTheContactsAndATapCalls() {
        val (window, model) = open()
        window.click("tab-contacts")
        assertTrue(window.shows("Favourites"))
        window.click("favourite-3")
        window.advance(0)
        assertEquals(listOf(PlacedCall("+49 160 5550123", mayCall = true)), line.calls)
        // A search shows matches only, without the tiles.
        model.contacts.query = "mia"
        window.renderFrame()
        assertFalse(window.shows("Favourites"))
    }

    @Test
    fun theMissedFilterShowsOnlyCallsThatDidNotArrive() {
        val (window, model) = open()
        window.click("calls-missed")
        assertTrue(model.calls.missedOnly)
        assertTrue(model.calls.shown.isNotEmpty() && model.calls.shown.all { it.type.missed })
        assertTrue(window.shows("Anna Berg (2)"))
        assertTrue(window.shows("Unknown number"), "a declined call did not arrive either")
        assertFalse(window.shows("0221 4455667"), "an answered call is not shown")
        // Days without a missed call have no header.
        val days = model.calls.groups.map { dates.day(it.latest.at) }.distinct().size
        assertEquals(3, days)
        window.click("calls-missed")
        assertFalse(model.calls.missedOnly)
        assertTrue(window.shows("0221 4455667"))
    }

    /** The light theme's green nearly vanishes on a dark card (2.7:1). */
    @Test
    fun theArrowOfACallMadeIsTheGreenOfTheTheme() {
        for ((mode, green, other) in listOf(Triple(ThemeMode.Light, KpuiGreen.Light, KpuiGreen.Dark), Triple(ThemeMode.Dark, KpuiGreen.Dark, KpuiGreen.Light))) {
            val (window, model) = open(themes = phoneThemes(mode))
            val made = model.calls.groups.first { it.latest.type == CallType.Outgoing }
            // The arrow stands before the name, in the row's first 50 pixels.
            window.renderFrame()
            val name = window.find { it.text == made.latest.name }.first().bounds
            val drawn = window.coloursIn(Rect(0f, name.y - 4f, name.x, name.height + 8f))
            assertTrue(green.drawn in drawn, "$mode")
            assertFalse(other.drawn in drawn, "$mode, the other theme's")
            window.dispose()
        }
    }

    @Test
    fun callsAFilterLeavesNextToEachOtherAreOneRow() {
        val now = dates.now()
        val source = object : CallSource {
            override suspend fun calls() = listOf(
                CallEntry(3, "+49 151 23456789", CallType.Missed, now - 60_000L, name = "Anna Berg"),
                CallEntry(2, "+49 151 23456789", CallType.Outgoing, now - 120_000L, 30, name = "Anna Berg"),
                CallEntry(1, "+49 151 23456789", CallType.Missed, now - 180_000L, name = "Anna Berg"),
            )
        }
        val (window, model) = open(source)
        assertEquals(3, model.calls.groups.size)
        window.click("calls-missed")
        assertEquals(listOf(2), model.calls.groups.map { it.calls.size })
        assertTrue(window.shows("Anna Berg (2)"))
    }

    @Test
    fun theLogIsSearchedByNameAndByNumber() {
        val (window, model) = open()
        window.click("call-search")
        window.window.textInput("berg anna")
        window.renderFrame()
        assertEquals("berg anna", model.calls.query)
        assertTrue(model.calls.shown.isNotEmpty() && model.calls.shown.all { it.name == "Anna Berg" }, "the words in any order")
        assertTrue(window.shows("Anna Berg (2)"))
        assertFalse(window.shows("Unknown number"))

        // Digits are looked for in the number, however it is written.
        model.calls.query = "0221"
        window.renderFrame()
        assertEquals(listOf("0221 4455667"), model.calls.shown.map { it.number })
        model.calls.query = "0151 2345"
        assertEquals(setOf("+49 151 23456789"), model.calls.shown.map { it.number }.toSet(), "a national zero finds the number saved with its country")
        model.calls.query = "+49 (160)"
        assertEquals(setOf("+49 160 5550123"), model.calls.shown.map { it.number }.toSet())

        // The search and the filter work together, and say so when nothing is left.
        model.calls.query = "5550123"
        model.calls.missedOnly = true
        window.renderFrame()
        assertTrue(model.calls.shown.isEmpty())
        assertTrue(window.shows("No call matches."))
        assertTrue(window.find { it.key == "call-search" }.isNotEmpty(), "the way back stays")
        model.calls.query = ""
        window.renderFrame()
        assertTrue(window.shows("Anna Berg (2)"))
    }

    @Test
    fun aMessageStandsRightAboveTheTabsAndAtTheFootWithoutThem() {
        val (window, model) = open()
        try {
            SystemAppearance.safeArea = Edges(24f, 0f, 34f, 0f)
            model.say("The phone did not take this number onto its list.")
            window.renderPng()
            File("build/phone").mkdirs()
            window.screenshot(File("build/phone/said-over-the-tabs.png"))
            // The tabs are 56 high above the system's 34.
            assertEquals(800f - 34f - 56f - 16f, window.boundsOf("phone-said").bottom, 0.5f)

            model.showsBlocked = true
            window.renderPng()
            window.screenshot(File("build/phone/said-over-blocked-numbers.png"))
            assertEquals(800f - 34f - 16f, window.boundsOf("phone-said").bottom, 0.5f)
        } finally {
            SystemAppearance.safeArea = Edges.Zero
        }
    }

    @Test
    fun theTabsStayBehindTheKeyboardOfTheSearch() {
        val (window, model) = open()
        window.click("call-search")
        try {
            // The keyboard opens for the search: 320 pixels above the system's 34 at the bottom.
            SystemAppearance.safeArea = Edges(24f, 0f, 354f, 0f)
            SystemAppearance.keyboardHeight = 320f
            window.window.textInput("anna")
            window.renderFrame()
            File("build/phone").mkdirs()
            window.screenshot(File("build/phone/call-search-keyboard.png"))
            assertTrue(window.find { it.key == "tab-recents" }.isEmpty(), "the tabs do not ride on top of the keyboard")
            val search = window.boundsOf("call-search")
            assertTrue(search.bottom <= 800f - 354f, "the search stays above the keyboard")
            val rows = window.find { it.text == "Anna Berg (2)" }
            assertTrue(rows.isNotEmpty() && rows.all { it.bounds.bottom <= 800f - 354f }, "the matches show above it")
            assertEquals("anna", model.calls.query)
        } finally {
            SystemAppearance.safeArea = Edges.Zero
            SystemAppearance.keyboardHeight = 0f
        }
        window.renderFrame()
        assertTrue(window.find { it.key == "tab-recents" }.isNotEmpty(), "the tabs are back once the keyboard closes")
    }

    @Test
    fun aLogWithoutMissedCallsSaysSo() {
        val source = object : CallSource {
            override suspend fun calls() = listOf(CallEntry(1, "0221 4455667", CallType.Incoming, dates.now() - 60_000L, 48))
        }
        val (window, _) = open(source)
        window.click("calls-missed")
        assertTrue(window.shows("No missed calls."))
    }

    @Test
    fun anOpenRowWritesAMessage() {
        val (window, _) = open()
        window.clickText("Anna Berg (2)")
        window.click("call-message")
        assertEquals(listOf("+49 151 23456789"), line.messages)
        assertTrue(line.calls.isEmpty())
        // The three buttons stay inside the row at a phone's width.
        val row = window.boundsOf("call-contact")
        assertTrue(row.right <= 390f - 12f, "the last button ends at ${row.right}")
    }

    @Test
    fun aFavouritesLongNameTakesTwoLines() {
        // A name that fits no tile's line in any font, where "Mia Schneider" just does in some.
        val people = SampleContacts.defaults.map { if (it.id == 3L) it.copy(name = "Maximilian Schneider") else it }
        val (window, _) = open(contacts = SampleContacts(people))
        window.click("tab-contacts")
        // Both words are shown, one under the other.
        val tile = window.boundsOf("favourite-3")
        // A line that was broken keeps the space it was broken at.
        fun inTile(text: String) = window.find { it.text?.trim() == text }.firstOrNull { it.bounds.y >= tile.y && it.bounds.bottom <= tile.bottom && it.bounds.x >= tile.x && it.bounds.right <= tile.right }
        val first = inTile("Maximilian")
        val family = inTile("Schneider")
        assertTrue(first != null && family != null, "both words inside the tile")
        assertTrue(family!!.bounds.y > first!!.bounds.y)
        // A short name stays on one line, and its picture stands where the other tile's does.
        assertTrue(window.find { it.text == "Anna Berg" }.any { it.bounds.x >= window.boundsOf("favourite-1").x && it.bounds.bottom <= window.boundsOf("favourite-1").bottom })
        val pictures = window.find { it.text == "AB" || it.text == "MS" }.filter { it.bounds.bottom <= tile.bottom }.map { it.bounds.y }
        assertEquals(2, pictures.size)
        assertEquals(pictures[0], pictures[1], 0.5f)
    }
}
