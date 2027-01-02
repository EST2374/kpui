package dev.kpui.examples.apps

import dev.kpui.*
import dev.kpui.desktop.HeadlessWindow
import dev.kpui.examples.apps.calendar.CalendarModel
import dev.kpui.examples.apps.calendar.CalendarPage
import dev.kpui.examples.apps.calendar.CalendarScreen
import dev.kpui.examples.apps.calendar.CalendarView
import dev.kpui.examples.apps.calendar.MemoryCalendars
import dev.kpui.examples.apps.chat.ChatModel
import dev.kpui.examples.apps.chat.ChatPage
import dev.kpui.examples.apps.chat.ChatTab
import dev.kpui.examples.apps.chat.ChatView
import dev.kpui.examples.apps.clock.ClockModel
import dev.kpui.examples.apps.clock.ClockTab
import dev.kpui.examples.apps.clock.ClockView
import dev.kpui.examples.apps.clock.SetClockTime
import dev.kpui.examples.apps.files.DiskFiles
import dev.kpui.examples.apps.files.FilesModel
import dev.kpui.examples.apps.files.FilesView
import dev.kpui.examples.apps.files.SampleFiles
import dev.kpui.examples.apps.launcher.LauncherClock
import dev.kpui.examples.apps.launcher.LauncherModel
import dev.kpui.examples.apps.launcher.LauncherView
import dev.kpui.examples.apps.launcher.SampleCatalog
import dev.kpui.examples.apps.phone.PhoneModel
import dev.kpui.examples.apps.phone.PhoneTab
import dev.kpui.examples.apps.phone.PhoneView
import dev.kpui.examples.apps.settings.PhoneSetting
import dev.kpui.examples.apps.settings.SamplePhoneSettings
import dev.kpui.examples.apps.settings.SettingsModel
import dev.kpui.examples.apps.settings.SettingsScreen
import dev.kpui.examples.apps.settings.SettingsView
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertTrue
import kotlinx.coroutines.Dispatchers

/**
 * How much of what takes a click the Tab key comes by, page by page: the rows are [listItem]s, which
 * take the focus, where a `div` with an `onClick` does not. Each page says how many it must at least
 * reach and how many it may miss, so that a row built by hand again is noticed.
 */
class RowsReachTest {
    private val windows = ArrayList<HeadlessWindow>()
    private val noon = SampleDates.DEC_6_2026_NOON

    @AfterTest
    fun reset() = windows.forEach { it.dispose() }

    private val nobody = object : PlatformAsker {
        override suspend fun <A> ask(request: PlatformRequest<A>): A = request.fallback
        override suspend fun openSettings() {}
    }

    private val controls = setOf(Role.Switch, Role.RadioButton, Role.Checkbox)

    // High enough for a whole page: what is scrolled away is not counted.
    private fun open(view: View, start: () -> Unit = {}): HeadlessWindow =
        HeadlessWindow(390, 3600, clock = VirtualClock()) { view }.also { windows += it; start(); it.settle() }

    /**
     * Presses Tab until the focus comes round. A row that only turns the switch, the radio or the box
     * in it counts as reached with that; one of [opensMore], by the start of its id, does something
     * else than its switch, and has to take the focus itself.
     */
    private fun HeadlessWindow.reaches(page: String, atLeast: Int, vararg opensMore: String, misses: Int = 0) {
        settle()
        val clickable = window.semantics().nodes.filter {
            AccessibilityAction.Default in it.actions && it.enabled && it.visibleBounds.width > 0f && it.visibleBounds.height > 0f
        }
        val stops = HashSet<Int>()
        val seen = HashSet<ElementId>()
        while (true) {
            window.keyDown(Keys.Tab)
            settle()
            val focused = window.focused ?: break
            if (!seen.add(focused)) break
            val nodes = window.semantics().nodes
            // In a radio button and a check box it is the small box that has the focus, which is no node of its own.
            val box = window.find { it.id == focused }.first().bounds
            val node = nodes.firstOrNull { it.focused } ?: nodes.lastOrNull { it.role in controls && it.bounds.contains(box.center) } ?: continue
            stops += node.id
        }
        val tree = window.semantics()
        // A control is a node beside the row it is in, not inside it: where it lies tells.
        val turned = stops.mapNotNull(tree::node).filter { it.role in controls }.map { it.bounds.center }
        // The segments of a bar are chosen with the arrow keys once the bar has the focus.
        val bars = stops.mapNotNull(tree::node).filter { it.role !in controls }.map { it.bounds }
        val others = window.find { found -> opensMore.any { (found.key as? String)?.startsWith(it) == true } }.map { it.bounds }
        val missed = clickable.filter {
            it.id !in stops && (it.role != Role.RadioButton || bars.none { bar -> bar.contains(it.bounds.center) }) &&
                (it.bounds in others || turned.none(it.bounds::contains))
        }
        val reached = clickable.size - missed.size
        println("REACH|$page|$reached|${clickable.size}")
        val left = missed.map { tree.spokenText(it.id).ifEmpty { it.bounds.toString() } }
        assertTrue(reached >= atLeast && missed.size <= misses, "$page: Tab reaches $reached of ${clickable.size} and not $left")
    }

    @Test
    fun settings() {
        val model = SettingsModel(SamplePhoneSettings(), nobody)
        val window = open(SettingsView(model), model::resume)
        window.reaches("settings: the list", 48, "setting-")
        val pages = mapOf(PhoneSetting.Privacy to 2, PhoneSetting.Sound to 11, PhoneSetting.DoNotDisturb to 4, PhoneSetting.Storage to 3)
        for ((setting, atLeast) in pages) {
            model.nav.push(SettingsScreen.Page(setting))
            window.reaches("settings: ${setting.name}", atLeast, "schedule-")
            model.nav.pop()
        }
    }

    @Test
    fun theLaunchersSettings() {
        val model = LauncherModel(SampleCatalog(), LauncherClock { "09:41" to "Wednesday, 2 December" })
        val window = open(LauncherView(model))
        model.openSettings()
        window.reaches("launcher's settings: the list", 45)
        model.openHiddenApps()
        window.reaches("launcher's settings: hidden apps", 25)
        model.openLook()
        window.reaches("launcher's settings: shape and colour", 19)
    }

    @Test
    fun files() {
        val root = kotlin.io.path.createTempDirectory("kpui-files").toFile()
        try {
            SampleFiles.create(root, noon)
            val model = FilesModel(DiskFiles(root, io = Dispatchers.Unconfined))
            val window = open(FilesView(model), model::start)
            window.reaches("files: start", 15)
            model.goTo("")
            window.reaches("files: a folder", 13)
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun clock() {
        val model = ClockModel(SettingsStore.inMemory(), SetClockTime(noon)).apply { requestAlarm(6, 0, skipUi = true) }
        val window = open(ClockView(model))
        window.reaches("clock: alarms", 8, "alarm-")
        model.edit(model.alarms.first())
        window.reaches("clock: an alarm's editor", 17)
        model.nav.pop()
        model.tab = ClockTab.World
        window.reaches("clock: world", 6)
        model.openAddCity()
        window.reaches("clock: add a city", 40)
    }

    @Test
    fun calendar() {
        fun model() = CalendarModel(MemoryCalendars.sample(noon / 86_400_000L), nobody, SetClockTime(noon))
        val first = model()
        // The days of the month are left out: a grid of them would be six weeks of stops.
        open(CalendarView(first), first::resume).reaches("calendar: the month", 17, misses = 36)
        val list = model()
        open(CalendarView(list), list::resume).also { list.openPage(CalendarPage.List) }.reaches("calendar: the list", 40)
        val new = model()
        open(CalendarView(new), new::resume).also { new.newEvent() }.reaches("calendar: a new event", 17)
        val kept = model()
        open(CalendarView(kept), kept::resume).also { kept.nav.push(CalendarScreen.Calendars) }.reaches("calendar: calendars", 7)
    }

    @Test
    fun phone() {
        val model = PhoneModel(nobody)
        val window = open(PhoneView(model), model::resume)
        model.tab = PhoneTab.Keypad
        // The twelve keys are not reached yet.
        window.reaches("phone: the keypad", 4, misses = 12)
        model.tab = PhoneTab.Recents
        window.reaches("phone: recent calls", 16)
        model.tab = PhoneTab.Contacts
        window.reaches("phone: contacts", 31)
        model.edit(null)
        window.reaches("phone: a new contact", 12)
    }

    @Test
    fun chat() {
        val model = ChatModel()
        val window = open(ChatView(model))
        window.reaches("chat: the chats", 19)
        model.show(ChatTab.You)
        window.reaches("chat: you", 16)
        model.show(ChatTab.Chats)
        model.select("2")
        // The pictures in the messages are not reached yet.
        window.reaches("chat: a chat", 9, misses = 3)
        model.open(ChatPage.Info)
        window.reaches("chat: about a group", 14)
    }
}
