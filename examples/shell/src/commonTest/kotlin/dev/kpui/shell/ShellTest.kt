package dev.kpui.shell

import dev.kpui.*
import dev.kpui.native.HeadlessWindow
import kotlin.test.*

/** The bar and its panels in a window without a screen, over the wallpaper; pictures in `build/shell/`. */
class ShellTest {
    private class FakeSystem : ShellSystem {
        val calls = ArrayList<String>()
        override fun focusWorkspace(id: Int) { calls.add("workspace $id") }
        override fun setVolume(volume: Float) { calls.add("volume $volume") }
        override fun setMuted(muted: Boolean) { calls.add("muted $muted") }
        override fun setBrightness(brightness: Float) { calls.add("brightness $brightness") }
        override fun media(player: String, command: MediaCommand) { calls.add("$player $command") }
        override fun launch(app: App) { calls.add("launch ${app.command}") }
        override fun session(action: SessionAction) { calls.add("session $action") }
        override fun closed(notice: Notice, reason: CloseReason) { calls.add("closed ${notice.id} $reason") }
        override fun invoke(notice: Notice, action: String) { calls.add("invoke ${notice.id} $action") }
        override fun copy(clip: Clip) { calls.add("copy ${clip.text}") }
        override fun connect(wifi: Wifi, password: String?) { calls.add("connect ${wifi.name} $password") }
        override fun forget(wifi: Wifi) { calls.add("forget ${wifi.name}") }
        override fun forget(device: BluetoothDevice) { calls.add("forget ${device.name}") }
        override fun activate(item: TrayItem) { calls.add("activate ${item.id}") }
        override fun choose(item: TrayItem, entry: TrayEntry) { calls.add("choose ${entry.label}") }
        override fun applyMonitors(rules: List<MonitorRule>) { calls.add("monitors ${rules.map { it.fields["scale"] }}") }

        /** What it was told about the panels, apart from [calls]. */
        val panels = ArrayList<String>()
        override fun opened(panel: Panel, page: Page) { panels.add("opened $panel $page") }
        override fun closedPanel() { panels.add("closed") }
        override fun readCalendar() { panels.add("calendar") }
        override fun pair(device: BluetoothDevice) { calls.add("pair ${device.name}") }
        override fun answer(pairing: Pairing, code: String?) { calls.add("${pairing.kind} $code") }
    }

    private class Desktop(val bar: BarView, model: ShellModel, look: Themes) : View() {
        private val wallpaper = WallpaperView(model, look)
        override fun render() = div {
            sizeFull(); relative()
            div { absolute(); inset(0.px); child(wallpaper) }
            div { absolute(); inset(0.px); child(bar) }
        }
    }

    private val system = FakeSystem()
    private val model = ShellModel(system).apply {
        clock = ClockTime(2026, 12, 21, 0, 22, 46)
        workspaces = listOf(Workspace(1, 1), Workspace(2, 1), Workspace(3, 2))
        activeWorkspace = 2
        windowTitle = "BarView.kt - kpui"
        volume = 0.45f
        microphone = 0.8f
        audio = Audio(
            listOf(AudioDevice("speaker", "Speaker"), AudioDevice("hdmi", "HDMI")), listOf(AudioDevice("mic", "Digital Microphone")), "speaker", "mic",
            listOf(AudioStream(7, "Firefox", 0.7f, false)),
        )
        brightness = 0.3f
        keyLight = 0.5f
        battery = Battery(62, charging = false, seconds = 6_660, watts = 12.9f, health = 0.94f, cycles = 231, limited = false)
        profiles = listOf("power-saver", "balanced", "performance")
        profile = "balanced"
        network = Network(Network.Kind.Wifi, "Home", "192.168.0.5", "wlan0")
        wifiOn = true
        wifis = listOf(Wifi("Home", "a", 82, true, true, "1"), Wifi("Neighbours", "b", 44, true, false, null), Wifi("Café", "c", 21, false, false, null))
        bluetooth = Bluetooth(true, false, false, listOf(BluetoothDevice("/1", "Headphones", "audio-headset", true, true, 80), BluetoothDevice("/2", "Keyboard", "input-keyboard", false, false, null)))
        media = Media("org.mpris.MediaPlayer2.test", "Clair de Lune", "Claude Debussy", playing = true, album = "Suite bergamasque", length = 305f, position = 92f)
        for (i in 0 until ShellModel.HISTORY) {
            addLoad(0.2f + 0.15f * kotlin.math.sin(i / 3f) + (i % 5) * 0.03f, 0.55f + i * 0.002f)
            addTraffic(400_000f + 300_000f * kotlin.math.sin(i / 4f), 90_000f + (i % 7) * 20_000f)
        }
        temperature = 48
        facts = Facts("anna", "laptop", "1 h 14 min", listOf("System" to "Linux", "Kernel" to "7.3.9"), listOf("Load" to "1.2 / 1.4 / 1.6", "Memory" to "16.0 / 30.8 GiB"))
        weather = Weather(
            "Vienna", 3, false, 6, 4, 8, 310, 0.4f, 216, "07:42", "16:03",
            (0..6).map { WeatherDay(it, listOf(3, 51, 80, 3, 45, 71, 0)[it], 5 - it % 3, 8 + it % 2) }, (0 until 24).map { WeatherHour("${it.toString().padStart(2, '0')}:00", 3, 6) },
        )
        tray = listOf(TrayItem("chat", "Chat", "", "/menu"), TrayItem("sync", "Sync", "", null, attention = true))
        apps = listOf(
            App("Alacritty", "A fast terminal", "alacritty", category = "System"), App("Files", "Browse the file system", "files", category = "Tools"),
            App("Firefox", "Browse the web", "firefox", category = "Internet"), App("Text Editor", "Edit text files", "editor", category = "Tools"),
        )
        monitors = listOf(Monitor("eDP-1", "Laptop", 3072, 1920, 120f, 0, 0, 2f, 0, false, listOf("3072x1920@120.00Hz", "3072x1920@60.00Hz", "1920x1200@120.00Hz")))
        monitorRules = MonitorConfig.parse(MONITORS).rules
        wallpapers = listOf("rocket_in_the_sky", "forest", "sea", "night").map { Wallpaper("/w/$it.png") }
        copied(Clip("https://example.org"))
        copied(Clip("fun main() {\n    println(\"Hello\")\n}"))
    }

    // The CPU draws these in a debug build, which takes a while: small, and without the wallpaper.
    private fun window(height: Int = 600): HeadlessWindow =
        HeadlessWindow(1400, height) { BarView(model, shellThemes(ThemeMode.Dark)) }

    private fun HeadlessWindow.picture(name: String) {
        platform.posix.mkdir("build", 0x1FFu)
        platform.posix.mkdir("build/shell", 0x1FFu)
        assertTrue(screenshot("build/shell/$name.png"))
    }

    @Test
    fun picturesOfTheShapes() {
        val look = shellThemes(ThemeMode.Dark)
        val window = HeadlessWindow(1536, 560) { Desktop(BarView(model, look), model, look) }
        model.notify(notice(1))
        model.toggle(Page.Home, "status")
        for (shape in ShellShape.entries) {
            model.chooseShape(shape, look)
            look.dark = look.dark.copy(motion = Motion.None)
            window.picture("home-${shape.name.lowercase()}")
        }
        model.open(Panel.Launcher)
        window.picture("launcher-material")
        window.dispose()
    }

    @Test
    fun theBatteryTakesTheShapeOfEverythingElse() {
        val look = shellThemes(ThemeMode.Dark)
        val window = HeadlessWindow(1536, 560) { Desktop(BarView(model, look), model, look) }
        fun battery(shape: ShellShape): List<Int> {
            model.chooseShape(shape, look)
            look.dark = look.dark.copy(motion = Motion.None)
            val pixels = window.render()
            // The gauge's body, 24 by 12 at the left of its button, which is 26 high with 6 on each side.
            val button = window.boundsOf("battery")
            val scale = pixels.width / 1536f
            val left = ((button.x + 6f) * scale).toInt()
            val top = ((button.y + 7f) * scale).toInt()
            return (top until top + (12 * scale).toInt()).flatMap { y -> (left until left + (24 * scale).toInt()).map { x -> pixels.argb[y * pixels.width + x] } }
        }
        val drawn = ShellShape.entries.associateWith(::battery)
        // Material 3 is a pill too; the other five differ from each other.
        val shapes = ShellShape.entries - ShellShape.Material
        assertEquals(shapes.size, shapes.map { drawn.getValue(it) }.distinct().size)
        window.dispose()
    }

    @Test
    fun theBarShowsWhatItIsToldTo() {
        val look = shellThemes(ThemeMode.Dark)
        look.dark = look.dark.copy(motion = Motion.None)
        val window = HeadlessWindow(1400, 560) { Desktop(BarView(model, look), model, look) }
        window.render()
        val volume = window.boundsOf("volume")
        model.moveOnBar(BarItem.Control, right = false)
        for (item in listOf(BarItem.Volume, BarItem.Control)) while (model.placeOf(item).side != BarSide.Start) model.moveOnBar(item, right = false)
        model.showOnBar(BarItem.Launcher, false)
        model.showOnBar(BarItem.Clock, false)
        model.colorOnBar(BarItem.Volume, rgb(0xF0803C))
        model.colorOnBar(BarItem.Workspaces, rgb(0x9A6CF0))
        model.colorOnBar(BarItem.Session, rgb(0xE5484D))
        window.render()
        assertTrue(window.boundsOf("volume").x < 700f && volume.x > 700f)
        for (gone in listOf("launcher", "clock")) assertEquals(emptyList(), window.find { it.id?.key == gone }, gone)
        window.picture("bar-own")
        // The key for the applications opens them all the same, where their button would be.
        model.open(Panel.Launcher)
        window.render()
        assertTrue(window.boundsOf("category-All").x < 300f)
        window.picture("bar-own-launcher")
        // The control center hangs from the side its button is on, and the settings where it was.
        window.click("control")
        window.render()
        assertEquals(BarSide.Start, model.panelSide)
        window.picture("bar-own-control")
        model.open(Panel.Settings)
        assertEquals(BarSide.Start, model.panelSide)
        model.close()
        // Toasts come up on the right, where nothing is open now.
        model.notify(notice(1))
        model.toggle(Page.Home, "status")
        assertEquals(1, model.shownToasts.size)
        model.close()
        window.dispose()
    }

    @Test
    fun aRightClickOnTheBarOpensTheSettings() {
        val window = window()
        window.render()
        for (item in BarItem.entries) model.showOnBar(item, false)
        window.render()
        window.window.mouseDown(500f, 20f, MouseButton.Right)
        window.window.mouseUp(500f, 20f, MouseButton.Right)
        assertEquals(Panel.Settings, model.panel)
        window.dispose()
    }

    private fun notice(id: Int, millis: Long = 0) = Notice(id, "Chat", "Anna", "Are you coming?", actions = listOf("default" to "Open", "reply" to "Reply"), millis = millis)

    @AfterTest
    fun systemMode() { SystemAppearance.isDark = false }

    @Test
    fun aLevelsValueStandsAsFarFromTheEdgeAsItsSign() {
        // The height of a button on the desktop and on a phone.
        for (button in listOf(32f, 44f)) {
            val look = shellThemes(ThemeMode.Dark).let { it.dark.copy(metrics = it.dark.metrics.copy(controlHeight = button.px)) }
            val window = HeadlessWindow(300, 60) {
                object : View() {
                    override fun render(): Element = surface(Themes(look, look)) { col(); level(ShellIcons.Sun, "Brightness", 0.45f) { } }
                }
            }
            window.render()
            val value = window.window.find { it.text == "45%" }.single().bounds
            assertEquals((button - 20f) / 2f, 300f - value.right, 0.1f, "beside a button of $button")
            window.dispose()
        }
    }

    @Test
    fun picturesOfTheBarAndItsPanels() {
        for (mode in listOf(ThemeMode.Dark, ThemeMode.Light)) {
            val look = shellThemes(mode)
            look.light = look.light.copy(motion = Motion.None)
            look.dark = look.dark.copy(motion = Motion.None)
            val window = HeadlessWindow(1536, 560) { Desktop(BarView(model, look), model, look) }
            val name = mode.name.lowercase()
            model.close()
            model.clearNotices()
            window.picture("bar-$name")
            for (panel in listOf(Panel.Launcher, Panel.Wallpapers, Panel.Monitors, Panel.Clipboard, Panel.Session)) {
                model.open(panel)
                window.picture("${panel.name.lowercase()}-$name")
            }
            model.notify(notice(1))
            model.notify(Notice(2, "System", "Battery low", "15 % left", urgent = true, millis = 0))
            // The light ones differ in their colours alone.
            for (page in if (mode == ThemeMode.Dark) Page.entries else listOf(Page.Home, Page.Weather)) {
                model.toggle(page, if (page == Page.Calendar) "clock" else "status")
                window.picture("page-${page.name.lowercase()}-$name")
            }
            window.dispose()
            // They hide while a panel is open in their corner.
            model.close()
            assertEquals(2, model.shownToasts.size)
            val toasts = HeadlessWindow(TOAST_WIDTH, 240, scale = 2f) { ToastView(model, look) }
            toasts.picture("toasts-$name")
            toasts.dispose()
        }
    }

    /** The whole of it in one picture, as sharp as the project's site shows it: bar, control center and dock. */
    @Test
    fun aPictureOfTheWholeDesktop() {
        val look = shellThemes(ThemeMode.Dark)
        look.dark = look.dark.copy(motion = Motion.None)
        model.windows = listOf(
            OpenWindow("a", "firefox", "kpui", 2, 0, active = true), OpenWindow("b", "files", "Home", 2, 1),
            OpenWindow("c", "alacritty", "One", 1, 2), OpenWindow("d", "alacritty", "Two", 3, 3),
        )
        model.toggleDock()
        class Whole : View() {
            private val wallpaper = WallpaperView(model, look)
            private val bar = BarView(model, look)
            private val dock = DockView(model, look)
            override fun render() = div {
                sizeFull(); relative()
                div { absolute(); inset(0.px); child(wallpaper) }
                div { absolute(); left(0.px); right(0.px); bottom(0.px); h(DOCK_SURFACE.px); child(dock) }
                div { absolute(); inset(0.px); child(bar) }
            }
        }
        val window = HeadlessWindow(1536, 720, scale = 2f) { Whole() }
        model.clearNotices()
        model.toggle(Page.Home, "status")
        window.picture("desktop-whole")
        assertEquals(listOf("Firefox", "Files", "Alacritty"), model.docked.map { it.name })
        window.dispose()
    }

    @Test
    fun workspacesAreFocusedByClickAndWheel() {
        val window = window()
        window.render()
        window.click("workspace-4")
        window.click("workspace-2")
        val at = window.boundsOf("workspaces")
        window.window.scroll(at.x + 5f, at.y + 5f, 0f, 48f)
        window.window.scroll(at.x + 5f, at.y + 5f, 0f, -48f)
        assertEquals(listOf("workspace 4", "workspace 3", "workspace 1"), system.calls)
        window.dispose()
    }

    @Test
    fun aPanelOpensClosesAndGivesWayToAnother() {
        val window = window()
        window.render()
        window.click("clock")
        window.render()
        assertTrue(window.shows("December 2026"))
        window.click("next")
        assertTrue(window.shows("January 2027"))
        window.click("volume")
        window.render()
        assertEquals(Page.Audio, model.page)
        assertTrue(window.shows("Applications"))
        window.click("page-System")
        assertTrue(window.shows("Processor"))
        // The page that is open looks the same with the pointer on its icon and beside it.
        val icon = window.boundsOf("page-System")
        fun ground(): Int = window.render().argb[(icon.y + icon.height / 2).toInt() * window.width + (icon.x + 4f).toInt()]
        val under = ground()
        window.window.mouseMove(300f, 550f)
        window.advance(500)
        assertEquals(ground(), under)
        window.click(100f, 550f)
        assertNull(model.panel)
        window.dispose()
    }

    private fun minute(day: Int, hour: Int, minute: Int = 0) = (epochDay(2026, 12, 1) + day - 1) * 1440L + hour * 60 + minute

    private val entries = listOf(
        CalendarEntry("Stand-up", minute(21, 9), minute(21, 9, 15), link = "standup@1"),
        CalendarEntry("Night train to Vienna", minute(21, 23, 10), minute(22, 7, 40), place = "Platform 4", color = 0x2E8B57, link = "it's@2"),
        CalendarEntry("Pack", minute(21, 0), minute(22, 0), allDay = true, color = 0xD9822B, task = true, done = true),
        CalendarEntry("Wrap the presents", minute(22, 18), minute(22, 18), color = 0xD9822B, task = true),
        CalendarEntry("Dinner with Anna and the whole family", minute(24, 19), minute(24, 22), place = "At home", color = 0x2E8B57),
        CalendarEntry("Holidays", minute(24, 0), minute(38, 0), allDay = true, color = 0xB3475E),
    )

    @Test
    fun theCalendarListsWhatIsOnADay() {
        model.apps += App("kpui Calendar", "", "desktop --app=calendar", file = "kpui-calendar")
        val window = window()
        model.toggle(Page.Calendar, "clock")
        window.render()
        // As it was, where nobody uses the calendar app.
        assertFalse(window.shows("Today"))
        model.entries = entries
        window.render()
        for (shown in listOf("Today", "Stand-up", "from 23:10", "Task", "Tomorrow", "Task, 18:00", "Th 24 December", "Holidays", "All day")) assertTrue(window.shows(shown), shown)
        // Of what goes on, only its end is on the next day, and today's is gone.
        window.click("day-22")
        window.render()
        assertTrue(window.shows("until 07:40") && window.shows("Night train to Vienna"))
        assertFalse(window.shows("Stand-up"))
        window.click("day-23")
        window.render()
        assertTrue(window.shows("We 23 December") && window.shows("Nothing planned") && window.shows("Holidays"))
        window.click("next")
        window.render()
        assertEquals("calendar", system.panels.last())
        assertEquals(epochDay(2027, 1, 1).toLong(), model.monthDays.first)
        assertTrue(window.shows("Fr 1 January") && window.shows("Holidays"))
        window.click("today")
        window.render()
        // The day chosen is in the shell's command line: an id is a file's name, whatever somebody called it.
        window.click("entry-${epochDay(2026, 12, 21)}-2")
        assertEquals("launch desktop --app=calendar '--event=it'\\''s@2'", system.calls.last())
        assertNull(model.panel)
        model.toggle(Page.Calendar, "clock")
        window.render()
        window.click("open calendar")
        assertEquals("launch desktop --app=calendar", system.calls.last())
        window.dispose()
    }

    @Test
    fun picturesOfTheCalendar() {
        model.entries = entries
        model.apps += App("kpui Calendar", "", "desktop --app=calendar", file = "kpui-calendar")
        model.toggle(Page.Calendar, "clock")
        for (mode in listOf(ThemeMode.Dark, ThemeMode.Light)) {
            val look = shellThemes(mode)
            look.dark = look.dark.copy(motion = Motion.None)
            look.light = look.light.copy(motion = Motion.None)
            val window = HeadlessWindow(1536, 560) { Desktop(BarView(model, look), model, look) }
            window.render()
            window.picture("calendar-events-${mode.name.lowercase()}")
            window.click("day-24")
            window.picture("calendar-events-chosen-${mode.name.lowercase()}")
            window.dispose()
        }
    }

    @Test
    fun aBluetoothDeviceAsksForItsCode() {
        val window = window()
        model.toggle(Page.Bluetooth, "status")
        window.render()
        val keyboard = model.bluetooth!!.devices.single { !it.paired }
        model.connect(keyboard)
        // Typed there, which it tells; there is nothing to answer, only to give up.
        for (typed in 0..2) model.ask(Pairing(keyboard.path, keyboard.name, Pairing.Kind.Show, "004711", typed))
        window.render()
        assertTrue(window.shows("Type this code on “Keyboard”, then press Enter there"))
        assertTrue(model.toasts.isEmpty())
        model.endPairing("/another")
        assertEquals(2, model.pairing?.typed)
        model.endPairing(keyboard.path)
        assertNull(model.pairing)
        // It is there on every page, and only six digits are an answer.
        model.turnTo(Page.Home)
        model.ask(Pairing(keyboard.path, keyboard.name, Pairing.Kind.Number))
        window.render()
        window.window.textInput("12a")
        window.window.keyDown(Keys.Enter)
        assertEquals(Pairing.Kind.Number, model.pairing?.kind)
        repeat(3) { window.window.keyDown(Keys.Backspace) }
        window.window.textInput("001234")
        window.window.keyDown(Keys.Enter)
        model.ask(Pairing(keyboard.path, keyboard.name, Pairing.Kind.Compare, "123456"))
        window.render()
        window.click("pairing no")
        assertEquals(listOf("pair Keyboard", "Number 001234", "Compare null"), system.calls)
        window.render()
        assertEquals(emptyList(), window.find { it.id?.key == "pairing" })
        window.dispose()
    }

    @Test
    fun aDeviceThatAsksByItselfComesAsANotification() {
        val phone = Pairing("/7", "Phone", Pairing.Kind.Compare, "004711")
        model.ask(phone)
        val toast = model.toasts.single()
        assertEquals("Phone" to "Does it show 004 711?", toast.title to toast.body)
        model.invoke(toast, "yes")
        assertEquals(listOf("Compare "), system.calls)
        assertTrue(model.toasts.isEmpty() && model.history.isEmpty())
        // Cancelled by the phone: nothing is left to press.
        model.ask(phone)
        model.endPairing()
        assertTrue(model.toasts.isEmpty() && model.history.isEmpty())
        model.answerPairing("")
        assertEquals(1, system.calls.size)
        // A code is typed in the control center.
        model.ask(phone.copy(kind = Pairing.Kind.Pin, code = ""))
        model.invoke(model.toasts.single(), "code")
        assertEquals(Page.Bluetooth, model.page)
        assertEquals(Panel.Control, model.panel)
        assertFalse(model.pairing!!.takes("") || model.pairing!!.takes("12345678901234567"))
        assertTrue(model.pairing!!.takes("0000"))
    }

    @Test
    fun picturesOfPairing() {
        for (mode in listOf(ThemeMode.Dark, ThemeMode.Light)) {
            val look = shellThemes(mode)
            look.dark = look.dark.copy(motion = Motion.None)
            look.light = look.light.copy(motion = Motion.None)
            val window = HeadlessWindow(1536, 560) { Desktop(BarView(model, look), model, look) }
            model.toggle(Page.Bluetooth, "status")
            for (kind in Pairing.Kind.entries) {
                model.ask(Pairing("/2", "Keyboard K380", kind, if (kind == Pairing.Kind.Show || kind == Pairing.Kind.Compare) "004711" else "", if (kind == Pairing.Kind.Show) 2 else 0))
                window.picture("pairing-${kind.name.lowercase()}-${mode.name.lowercase()}")
            }
            model.endPairing()
            window.dispose()
            model.close()
            model.ask(Pairing("/7", "Anna's phone", Pairing.Kind.Compare, "004711"))
            val toasts = HeadlessWindow(TOAST_WIDTH, 160, scale = 2f) { ToastView(model, look) }
            toasts.picture("pairing-toast-${mode.name.lowercase()}")
            toasts.dispose()
            model.endPairing()
        }
    }

    @Test
    fun aPanelWaitsForTheSurfaceToGrow() {
        val window = window(BAR_HEIGHT)
        model.toggle(Page.Calendar, "clock")
        window.render()
        assertFalse(window.shows("December 2026"))
        window.dispose()
    }

    @Test
    fun theLauncherFindsAndStartsAnApp() {
        val window = window()
        window.render()
        window.click("launcher")
        window.render()
        window.window.textInput("fi")
        window.render()
        assertFalse(window.shows("Alacritty"))
        window.window.keyDown(Keys.Down)
        window.window.keyDown(Keys.Enter)
        assertEquals(listOf("launch firefox"), system.calls)
        assertNull(model.panel)
        window.dispose()
    }

    @Test
    fun theWheelOverTheVolumeChangesIt() {
        val window = window()
        window.render()
        val at = window.boundsOf("volume")
        window.window.scroll(at.x + 2f, at.y + 2f, 0f, -48f)
        assertEquals(0.5f, model.volume!!, 0.001f)
        window.dispose()
    }

    @Test
    fun calendarMath() {
        assertEquals(0, weekdayOf(2026, 12, 21))
        assertEquals(3, weekdayOf(1970, 1, 1))
        assertEquals(1, weekdayOf(2000, 2, 29))
        assertEquals(29, daysIn(2028, 2))
        assertEquals(28, daysIn(2100, 2))
        assertEquals(52, isoWeek(2026, 12, 21))
        assertEquals(53, isoWeek(2027, 1, 1))
        assertEquals(1, isoWeek(2024, 12, 30))
    }

    @Test
    fun readsJson() {
        val value = parseJson("""{"a": [1, -2.5e1, true, null], "b": {"c": "x\"ä\n"}, "d": {}, "e": []}""")
        assertEquals(-25.0, value.at("a", 1))
        assertEquals("x\"ä\n", value.at("b", "c"))
        assertNull(value.at("b", "none", 3))
        for (bad in listOf("", "{", "[1,]", "{\"a\" 1}", "tru", "[1] 2", "\"\\u12")) assertNull(parseJson(bad), bad)
    }

    @Test
    fun readsDesktopEntries() {
        val entry = "[Desktop Entry]\nType=Application\nName=Files\nName[de]=Dateien\nExec=files --new %U\n[Desktop Action x]\nName=Other\nExec=other"
        assertEquals(App("Files", "", "files --new", category = "Other"), parseDesktopEntry(entry))
        assertEquals("Tools", parseDesktopEntry(entry.replace("Type=Application", "Type=Application\nCategories=GTK;Utility;"))?.category)
        assertNull(parseDesktopEntry(entry.replace("Type=Application", "Type=Application\nNoDisplay=true")))
        assertNull(parseDesktopEntry("[Desktop Entry]\nType=Link\nName=A\nExec=a"))
    }

    @Test
    fun aNotificationShowsExpiresAndStaysInTheHistory() {
        model.notify(notice(1))
        model.notify(notice(2))
        assertEquals(listOf(2, 1), model.toasts.map { it.id })
        assertEquals(2, model.unread)
        // The same one again takes its own place.
        model.notify(notice(1).copy(title = "Ben"))
        assertEquals(listOf("Ben", "Anna"), model.history.map { it.title })
        model.leave(1, CloseReason.Expired)
        assertEquals(listOf(2), model.toasts.map { it.id })
        assertEquals(2, model.history.size)
        model.leave(2, CloseReason.ClosedByApp)
        assertEquals(1, model.history.size)
        assertEquals(listOf("closed 1 Expired", "closed 2 ClosedByApp"), system.calls)
    }

    @Test
    fun whileQuietOnlyUrgentNotificationsShow() {
        model.toggleQuiet()
        model.notify(notice(1))
        model.notify(notice(2).copy(urgent = true))
        assertEquals(listOf(2), model.toasts.map { it.id })
        assertEquals(2, model.history.size)
    }

    @Test
    fun notificationsDoNotCoverAPanelInTheirCorner() {
        model.notify(notice(1))
        for (panel in listOf(Panel.Clipboard, Panel.Session)) { model.open(panel); assertTrue(model.shownToasts.isEmpty()) }
        model.toggle(Page.Home, "status")
        assertTrue(model.shownToasts.isEmpty())
        model.toggle(Page.Calendar, "clock")
        assertEquals(1, model.shownToasts.size)
        model.open(Panel.Launcher)
        assertEquals(1, model.shownToasts.size)
        model.open(Panel.Clipboard)
        model.close()
        assertEquals(1, model.shownToasts.size)
    }

    @Test
    fun theLeftCornersKeepClearOfThePanelsThere() {
        model.notify(notice(1))
        model.changeToasts(corner = ToastCorner.BottomLeft)
        model.open(Panel.Clipboard)
        assertEquals(1, model.shownToasts.size)
        model.open(Panel.Launcher)
        assertTrue(model.shownToasts.isEmpty())
    }

    @Test
    fun theNewestNotificationIsNextToTheEdge() {
        for (id in 1..2) model.notify(notice(id))
        val window = HeadlessWindow(TOAST_WIDTH, 300) { ToastView(model, shellThemes(ThemeMode.Dark)) }
        window.render()
        assertTrue(window.boundsOf("close-2").y < window.boundsOf("close-1").y)
        model.changeToasts(corner = ToastCorner.BottomRight)
        window.render()
        assertTrue(window.boundsOf("close-2").y > window.boundsOf("close-1").y)
        window.dispose()
    }

    @Test
    fun aNotificationsButtonsAnswerItsApplication() {
        model.notify(notice(4))
        val window = HeadlessWindow(TOAST_WIDTH, 300) { ToastView(model, shellThemes(ThemeMode.Dark)) }
        window.render()
        window.click("action-reply")
        assertEquals(listOf("invoke 4 reply", "closed 4 Dismissed"), system.calls)
        assertTrue(model.toasts.isEmpty())
        window.dispose()
    }

    @Test
    fun theHistoryIsOnItsPageAndLookingAtItReadsIt() {
        val window = window()
        model.notify(notice(1))
        window.render()
        window.click("notifications")
        window.render()
        assertTrue(window.shows("Are you coming?"))
        assertEquals(0, model.unread)
        window.click("clear notifications")
        assertTrue(window.shows("No notifications"))
        window.dispose()
    }

    @Test
    fun whatEndsTheSessionAsksOnceMore() {
        val window = window()
        window.render()
        window.click("session")
        window.render()
        window.click("session-ShutDown")
        assertTrue(system.calls.isEmpty())
        assertTrue(window.shows("Really?"))
        window.click("session-ShutDown")
        assertEquals(listOf("session ShutDown"), system.calls)
        window.click("session")
        window.render()
        window.window.keyDown("1")
        assertEquals("session Lock", system.calls.last())
        window.dispose()
    }

    @Test
    fun theClipboardKeepsWhatWasCopiedOnce() {
        val window = window()
        model.copied(Clip("https://example.org"))
        model.copied(Clip("  "))
        assertEquals(listOf("https://example.org"), model.clips.map { it.text }.filter { "fun" !in it })
        assertEquals("https://example.org", model.clips.first().text)
        window.render()
        window.click("clipboard")
        window.render()
        window.click("clip-0")
        assertEquals(listOf("copy https://example.org"), system.calls)
        assertNull(model.panel)
        window.dispose()
    }

    @Test
    fun whatCannotBeBroughtBackAsksBeforeItIsForgotten() {
        val window = window()
        model.copied(Clip("https://example.org"))
        window.render()
        window.click("clipboard")
        window.render()
        window.click("clear clipboard")
        window.render()
        window.picture("clipboard-asks")
        assertTrue(model.clips.isNotEmpty(), "asked first")
        window.click("keep clipboard")
        window.render()
        assertTrue(model.clips.isNotEmpty())
        window.click("clear clipboard")
        window.render()
        window.click("clear clipboard for good")
        window.render()
        assertTrue(model.clips.isEmpty())
        // A network's password goes with it, and a device has to be paired again.
        model.open(Panel.Control)
        model.turnTo(Page.Network)
        window.render()
        window.click("forget wifi")
        window.render()
        assertTrue(window.shows("You need its password to connect again"))
        window.picture("network-asks")
        assertFalse(system.calls.any { it.startsWith("forget") })
        window.click("forget for good")
        window.render()
        assertEquals("forget Home", system.calls.last())
        model.turnTo(Page.Bluetooth)
        window.render()
        window.click("forget device")
        window.render()
        assertTrue(window.shows("You have to pair it again to use it"))
        window.click("keep")
        window.render()
        assertFalse(window.shows("You have to pair it again to use it"))
        assertEquals("forget Home", system.calls.last(), "nothing more")
        window.dispose()
    }

    @Test
    fun theClipboardsSearchHasTheKeyboard() {
        val window = window()
        window.render()
        window.click("clipboard")
        window.render()
        // Typed without a click: the search takes it, not the button that clears the history.
        window.window.textInput("exam")
        window.render()
        assertTrue(window.shows("https://example.org"))
        assertFalse(window.shows("println"))
        window.window.keyDown(Keys.Enter)
        assertEquals(listOf("copy https://example.org"), system.calls)
        assertEquals(2, model.clips.size, "nothing was cleared")
        window.dispose()
    }

    @Test
    fun aListWithNothingInItSaysSo() {
        val window = window()
        window.render()
        window.click("launcher")
        window.render()
        window.window.textInput("zzzz")
        window.render()
        // In a panel that is as high as what is in it, the hint keeps its own height and is not cut away.
        assertTrue(window.shows("Nothing found"))
        model.clearClips()
        model.open(Panel.Clipboard)
        window.render()
        assertTrue(window.shows("Nothing copied yet"))
        window.dispose()
    }

    @Test
    fun theSystemIsToldWhatShows() {
        // What only a page shows is read while it shows, so the system has to know.
        model.toggle(Page.System, "status")
        model.turnTo(Page.Home)
        model.open(Panel.Launcher)
        model.close()
        model.close()
        assertEquals(listOf("opened Control System", "opened Control Home", "opened Launcher Home", "closed"), system.panels)
        // The courses of the load begin anew when their page comes back.
        assertEquals(ShellModel.HISTORY, model.cpu.size)
        model.clearLoad()
        assertTrue(model.cpu.isEmpty() && model.memory.isEmpty() && model.download.isEmpty() && model.upload.isEmpty())
    }

    @Test
    fun findsTheUsersFolders() {
        val dirs = "# made by xdg-user-dirs\nXDG_DESKTOP_DIR=\"\$HOME/Desktop\"\n  XDG_PICTURES_DIR=\"\$HOME/Bilder\"\nXDG_MUSIC_DIR=\"/mnt/music/\"\nXDG_VIDEOS_DIR=\"\$HOME/\"\n"
        assertEquals("/home/anna/Bilder", userDirectory(dirs, "PICTURES", "/home/anna"))
        assertEquals("/mnt/music", userDirectory(dirs, "MUSIC", "/home/anna"))
        assertNull(userDirectory(dirs, "VIDEOS", "/home/anna"), "the home folder itself means there is none")
        assertNull(userDirectory(dirs, "DOWNLOAD", "/home/anna"))
        assertNull(userDirectory("", "PICTURES", "/home/anna"))
    }

    @Test
    fun aMonitorWithoutADescriptionShowsItsSizeAlone() {
        model.monitors = model.monitors.map { it.copy(description = "") }
        val window = window()
        window.render()
        window.click("monitors")
        window.render()
        assertTrue(window.shows("3072×1920"))
        assertFalse(window.shows(" · 3072×1920"))
        window.dispose()
    }

    @Test
    fun aNewWifiAsksForItsPassword() {
        val window = window()
        window.render()
        window.click("network")
        window.render()
        // The second in the list; the first is connected and the third is open.
        window.click(window.find { it.key == "connect" }.first())
        window.render()
        assertTrue(system.calls.isEmpty())
        window.window.textInput("secret123")
        window.render()
        window.window.keyDown(Keys.Enter)
        assertEquals(listOf("connect Neighbours secret123"), system.calls)
        window.dispose()
    }

    @Test
    fun theTrayActivatesAndShowsItsMenu() {
        val window = window()
        window.render()
        window.click("tray-sync")
        assertEquals(listOf("activate sync"), system.calls)
        val at = window.boundsOf("tray-chat")
        window.window.mouseDown(at.x + 9f, at.y + 9f, MouseButton.Right)
        window.window.mouseUp(at.x + 9f, at.y + 9f, MouseButton.Right)
        assertEquals(Panel.Tray, model.panel)
        model.trayMenu = listOf(TrayEntry(1, "Open", true, false, false), TrayEntry(2, "", true, false, true), TrayEntry(3, "Quit", true, false, false))
        window.render()
        window.clickText("Quit")
        assertEquals("choose Quit", system.calls.last())
        window.dispose()
    }

    @Test
    fun monitorsAreAppliedTogether() {
        val window = window()
        window.render()
        window.click("monitors")
        window.render()
        window.click("Scale")
        window.render()
        window.clickText("1.5")
        window.render()
        assertTrue(system.calls.isEmpty())
        window.click("apply")
        // The other monitor's rule stays as it was.
        assertEquals(listOf("monitors [2, 1.5]"), system.calls)
        window.dispose()
    }

    @Test
    fun monitorConfigurationKeepsWhatItDoesNotKnow() {
        val config = MonitorConfig.parse(MONITORS)
        assertEquals(listOf("HDMI-A-1", "eDP-1"), config.rules.map { it.output })
        assertEquals("eDP-1", config.rules[0].fields["mirror"])
        val written = config.write(config.rules.map { if (it.output == "eDP-1") it.with("scale", "1.5") else it })
        assertTrue(written.startsWith("-- Monitors\n\nhl.monitor({\n    output = \"HDMI-A-1\",\n"))
        assertTrue("    scale   = 1.5,\n    special = \"x\",\n})\nother()" in written, written)
        assertEquals(config.rules, MonitorConfig.parse(config.write(config.rules)).rules)
        assertEquals("-- none\n\nhl.monitor({\n    output = \"A\",\n})\n", MonitorConfig.parse("-- none\n").write(listOf(MonitorRule(mapOf("output" to "A")))))
    }

    @Test
    fun knowsWhichMonitorsStopMirroring() {
        val before = MonitorConfig.parse(MONITORS).rules
        fun with(key: String, value: String?) = before.map { if (it.output == "HDMI-A-1") it.with(key, value) else it }
        assertEquals(listOf("HDMI-A-1"), endedMirrors(before, with("mirror", null)))
        assertEquals(listOf("HDMI-A-1"), endedMirrors(before, before.drop(1)))
        assertEquals(emptyList(), endedMirrors(before, with("scale", "1")))
        assertEquals(emptyList(), endedMirrors(before, with("mirror", null).map { if (it.output == "HDMI-A-1") it.with("disabled", "true") else it }))
        assertEquals(emptyList(), endedMirrors(with("mirror", null), before))
    }

    @Test
    fun findsAndCopiesAnEmoji() {
        model.emojis = parseEmojis("""[{"emoji":"😀","name":"grinning face","keywords":["smile","happy"]},{"emoji":"🐱","name":"cat face","keywords":["pet"]},{"emoji":"🎉","name":"party popper","keywords":["face"]}]""")
        assertEquals(listOf("😀", "🐱", "🎉"), model.findEmoji("face").map { it.text })
        assertEquals(listOf("🐱"), model.findEmoji("pet cat").map { it.text })
        val window = window()
        model.open(Panel.Emoji)
        window.render()
        window.window.textInput("cat")
        window.render()
        window.window.keyDown(Keys.Enter)
        assertEquals("copy 🐱", system.calls.last())
        assertNull(model.panel)
        assertEquals("🐱", model.findEmoji("").first().text)
        model.open(Panel.Emoji)
        window.picture("emoji-dark")
        window.dispose()
        assertTrue(parseEmojis("{}").isEmpty())
    }

    @Test
    fun showsWhatAKeyChanged() {
        val window = HeadlessWindow(OSD_WIDTH, OSD_HEIGHT, scale = 2f) { OsdView(model, shellThemes(ThemeMode.Dark)) }
        // The host's, where there is a desktop; nothing here waits for it to hide again.
        Kpui.uiDispatcher = kotlinx.coroutines.Dispatchers.Unconfined
        model.show(Osd.Volume)
        window.picture("osd-dark")
        assertTrue(window.shows("45%"))
        model.toggleMuted()
        window.render()
        assertTrue(window.shows("Off"))
        window.dispose()
    }

    @Test
    fun onlyWhatChangedOfTheSoundIsAskedFor() {
        assertEquals(SoundPart.Speakers, soundPart("Event 'change' on sink #54", emptySet()))
        assertEquals(SoundPart.Streams, soundPart("Event 'new' on sink-input #186", emptySet()))
        assertEquals(SoundPart.Server, soundPart("Event 'change' on server #4294967295", emptySet()))
        // Asking makes these itself: an answer to them would never end.
        assertEquals(null, soundPart("Event 'new' on client #191", emptySet()))
        assertEquals(null, soundPart("Event 'change' on card #45", emptySet()))
        // What records a speaker changes with it, a microphone does not.
        assertEquals(null, soundPart("Event 'change' on source #54", setOf(54)))
        assertEquals(SoundPart.Microphones, soundPart("Event 'change' on source #55", setOf(54)))
    }

    @Test
    fun theSoundKeepsWhatIsNotAskedAnew() {
        fun volume(percent: Int) = """"volume": {"front-left": {"value_percent": "$percent%"}}"""
        val sound = Sound()
        sound.take(SoundPart.Server, """{"default_sink_name": "speaker", "default_source_name": "mic"}""")
        sound.take(SoundPart.Speakers, """[{"index": 54, "name": "speaker", "description": "Card Speaker", "mute": false, ${volume(65)}},
            {"index": 60, "name": "hdmi", "description": "Card HDMI", "mute": true, ${volume(30)}}]""")
        sound.take(SoundPart.Microphones, """[{"index": 54, "name": "speaker.monitor", "description": "Monitor", "mute": false, ${volume(100)}},
            {"index": 55, "name": "mic", "description": "Microphone", "mute": true, ${volume(40)}}]""")
        sound.show(model)
        assertEquals(setOf(54), sound.monitors)
        assertEquals(0.65f, model.volume)
        assertEquals(false, model.muted)
        assertEquals(0.4f, model.microphone)
        assertEquals(true, model.microphoneMuted)
        assertEquals(listOf("Speaker", "HDMI"), model.audio.outputs.map { it.name })
        assertEquals(listOf("mic"), model.audio.inputs.map { it.id })

        sound.take(SoundPart.Server, """{"default_sink_name": "hdmi", "default_source_name": "mic"}""")
        sound.take(SoundPart.Streams, """[{"index": 7, "mute": false, ${volume(80)}, "properties": {"application.name": "Player"}}]""")
        sound.show(model)
        assertEquals(0.3f, model.volume)
        assertEquals(true, model.muted)
        assertEquals(0.4f, model.microphone)
        assertEquals(listOf(AudioStream(7, "Player", 0.8f, false)), model.audio.streams)
    }

    @Test
    fun aProgramThatComesBackIsHeardSoon() {
        fun pauses(installed: Boolean) = generateSequence(pause(0, ran = 5, installed)) { pause(it, ran = 5, installed) }.take(12).toList()
        // The sound server is away: looked for every half a minute, however long that lasts.
        assertEquals(listOf(1, 2, 4, 8, 16, 30, 30, 30, 30, 30, 30, 30), pauses(installed = true))
        // There is no such program: that costs next to nothing.
        assertEquals(600, pauses(installed = false).last())
        // It ran for a while, so what came before does not count.
        assertEquals(1, pause(before = 30, ran = 60_000, installed = true))
    }

    @Test
    fun calculates() {
        assertEquals("14", calculate("2 + 3 * 4"))
        assertEquals("20", calculate("(2+3)*4"))
        assertEquals("-1.5", calculate("3 / -2"))
        assertEquals("0.3", calculate("0,1 + 0.2"))
        assertEquals("1024", calculate("2^10"))
        for (none in listOf("", "42", "firefox", "7zip", "2 +", "1/0", "c++")) assertNull(calculate(none), none)
    }

    @Test
    fun readsTheWeatherAndWhereItIs() {
        val json = """{"elevation":216.0,"current":{"temperature_2m":5.6,"apparent_temperature":3.6,"is_day":0,"weather_code":3,"wind_speed_10m":8.2,"wind_direction_10m":310},
            "hourly":{"time":["2026-12-21T21:00","2026-12-21T22:00","2026-12-21T23:00"],"temperature_2m":[6.1,5.7,5.2],"weather_code":[3,3,61]},
            "daily":{"time":["2026-12-21"],"weather_code":[3],"temperature_2m_max":[8.9],"temperature_2m_min":[5.8],"sunrise":["2026-12-21T07:42"],"sunset":["2026-12-21T16:03"],"uv_index_max":[0.4]}}"""
        val weather = parseWeather(json, "Vienna", "2026-12-21T22")!!
        assertEquals(6, weather.temperature)
        assertFalse(weather.day)
        assertEquals(WeatherDay(0, 3, 6, 9), weather.days.single())
        assertEquals(listOf("22:00", "23:00"), weather.hours.map { it.time })
        assertEquals("NW", compass(weather.windFrom))
        assertNull(parseWeather("no", "", ""))
        val (city, latitude, longitude) = placeOfZone("# comment\nAT\t+4813+01620\tEurope/Vienna\n", "Europe/Vienna")!!
        assertEquals("Vienna", city)
        assertEquals(48.2167f, latitude, 0.001f)
        assertEquals(16.3333f, longitude, 0.001f)
    }

    @Test
    fun notificationTextLosesItsMarkup() {
        assertEquals("a & b\nlink <3", plainText("<b>a</b> &amp; b<br/><a href=\"x\">link</a> &lt;3"))
    }

    @Test
    fun markupIsReadAsItWasByPatterns() {
        assertEquals("a\nb\nc", plainText("a<br>b<BR />c"))
        assertEquals("1 < 2 > 1, </ 3>", plainText("1 < 2 > 1, </ 3>"))
        assertEquals("&lt; and <b>", plainText("&amp;lt; and &lt;b&gt;"))
        // The line's end first, then what is a tag around it.
        assertEquals("x", plainText("<a <br> >x"))
        assertEquals("it's \"so\"", plainText("  it&apos;s &quot;so&#39; ".replace("&#39;", "&quot;")))
        assertEquals("<br", plainText("<br"))
    }

    @Test
    fun aTextOfTagsThatNeverEndIsReadAtOnce() {
        // As patterns each "<a" looked to the text's end for its ">": this took most of a minute, and a hundred times as much ten times as long.
        val text = "<a".repeat(8_000)
        val began = kotlin.time.TimeSource.Monotonic.markNow()
        assertEquals(text, plainText(text))
        assertEquals("", plainText("<a href='".repeat(8_000) + ">"))
        assertEquals("&".repeat(8_000), plainText("&".repeat(8_000)))
        assertTrue(began.elapsedNow().inWholeSeconds < 5, "took ${began.elapsedNow()}")
    }

    @Test
    fun whatOthersSayIsCutToWhatALineShows() {
        assertEquals("abc", "abc".shortened(3))
        assertEquals("ab…", "abc".shortened(2))
        // Not between the halves of one sign.
        assertEquals("a…", "a😀b".shortened(2))
        assertEquals("a😀…", "a😀b".shortened(3))
        assertEquals(301, "x".repeat(1_000_000).shortened().length)
    }

    @Test
    fun jsonOfBracketsWithoutEndIsNoJson() {
        // A native program does not survive running out of stack, which this did at some ten thousand.
        assertNull(parseJson("[".repeat(200_000)))
        assertNull(parseJson("{\"a\":".repeat(200_000)))
        assertNull(parseJson("[".repeat(65) + "]".repeat(65)))
        assertEquals(1.0, parseJson("[".repeat(64) + "1" + "]".repeat(64)).at(*Array<Any>(64) { 0 }))
        // Side by side is not inside.
        assertEquals(5_000, (parseJson("[" + "[[1]],".repeat(4_999) + "[[1]]]") as List<*>).size)
    }

    @Test
    fun aSavedPlaceThatIsNoneIsNoPlace() {
        assertEquals(Triple("Vienna, Austria", 48.2f, 16.4f), savedPlace("Vienna, Austria\t48.2\t16.4"))
        // What an answer without a longitude once left in the settings: the shell ended at every start.
        for (none in listOf(null, "", "Vienna\t48.2", "Vienna\t48.2\tnull", "Vienna\tnorth\t16.4", "Vienna\tNaN\t16.4", "a\tb\t1\t2")) assertNull(savedPlace(none), none)
    }

    private companion object {
        const val MONITORS = """-- Monitors

hl.monitor({
    output    = "HDMI-A-1",
    mode      = "highres",
    scale     = 2,
    mirror    = "eDP-1", -- shows the same
})

hl.monitor({
    output   = "eDP-1",
    mode     = "3072x1920@120.00",
    scale    = 2,
    special  = "x",
})
other()
"""
    }
}
