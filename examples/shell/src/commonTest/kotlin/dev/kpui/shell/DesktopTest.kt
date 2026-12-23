package dev.kpui.shell

import dev.kpui.*
import dev.kpui.native.HeadlessWindow
import kotlin.math.abs
import kotlin.test.*

/** Windows, the dock, the desktop's widgets and the settings; pictures in `build/shell/`. */
class DesktopTest {
    private class FakeSystem : ShellSystem {
        val calls = ArrayList<String>()
        val saved = HashMap<String, String>()
        override fun launch(app: App) { calls.add("launch ${app.command}") }
        override fun focusWindow(window: OpenWindow) { calls.add("focus ${window.id}") }
        override fun closeWindow(window: OpenWindow) { calls.add("close ${window.id}") }
        override fun setNightLight(on: Boolean, kelvin: Int) { calls.add("night $on $kelvin") }
        override fun setIdle(lock: Int, off: Int) { calls.add("idle $lock $off") }
        override fun setDark(dark: Boolean?) { calls.add("dark $dark") }
        override fun save(key: String, value: String) { saved[key] = value }
    }

    private val system = FakeSystem()
    private val firefox = App("Firefox", "Browse the web", "/usr/lib/firefox %u", windowClass = "firefox")
    private val files = App("Files", "Browse the file system", "nautilus", file = "org.gnome.Nautilus")
    private val model = ShellModel(system).apply {
        clock = ClockTime(2026, 12, 23, 2, 21, 59)
        weather = Weather("Vienna", 0, false, 7, 5, 8, 310, 0.4f, 216, "07:42", "16:03", emptyList(), emptyList())
        media = Media("player", "Clair de Lune", "Claude Debussy", playing = true)
        apps = listOf(firefox, files, App("Terminal", "", "foot"))
        windows = listOf(
            OpenWindow("a", "foot", "One", 1, 1), OpenWindow("b", "firefox", "kpui", 1, 0, active = true),
            OpenWindow("c", "org.gnome.Nautilus", "Home", 2, 3), OpenWindow("d", "foot", "Two", 2, 2),
        )
    }

    private fun HeadlessWindow.picture(name: String) {
        platform.posix.mkdir("build", 0x1FFu)
        platform.posix.mkdir("build/shell", 0x1FFu)
        assertTrue(screenshot("build/shell/$name.png"))
    }

    private fun look(mode: ThemeMode = ThemeMode.Dark, scheme: Scheme = SCHEMES.first()) = shellThemes(mode, scheme).apply {
        light = light.copy(motion = Motion.None)
        dark = dark.copy(motion = Motion.None)
    }

    @Test
    fun theSwitcherGoesThroughTheWindowsByWhenTheyWereUsed() {
        model.nextWindow(1)
        assertEquals("One", model.switchable[model.switching!!].title)
        // A window that opens meanwhile does not move the others.
        model.windows = listOf(OpenWindow("e", "foot", "New", 1, 0)) + model.windows
        model.nextWindow(1)
        assertEquals("Two", model.switchable[model.switching!!].title)
        model.nextWindow(-1)
        model.nextWindow(-1)
        model.nextWindow(-1)
        assertEquals("Home", model.switchable[model.switching!!].title)
        model.takeWindow()
        assertNull(model.switching)
        assertEquals(listOf("focus c"), system.calls)
        // Letting go without a switcher does nothing.
        model.takeWindow()
        assertEquals(1, system.calls.size)
        model.windows = emptyList()
        model.nextWindow(1)
        assertNull(model.switching)
    }

    @Test
    fun theSwitcherListensToKeysAndThePointer() {
        model.nextWindow(1)
        val window = HeadlessWindow(1000, 400) { SwitcherView(model, look()) }
        window.picture("switcher-dark")
        assertTrue(window.shows("One"))
        window.window.keyDown(Keys.Tab)
        window.window.keyDown(Keys.Right)
        assertEquals(3, model.switching)
        window.window.keyDown(Keys.Tab, Modifiers(shift = true))
        assertEquals(2, model.switching)
        window.window.keyDown(Keys.Escape)
        assertNull(model.switching)
        assertEquals(emptyList(), system.calls)
        model.nextWindow(1)
        window.render()
        window.click("window-c")
        assertEquals(listOf("focus c"), system.calls)
        // Pressing beside it leaves everything as it was.
        model.nextWindow(1)
        window.render()
        window.click(5f, 5f)
        assertNull(model.switching)
        assertEquals(1, system.calls.size)
        window.dispose()
    }

    @Test
    fun aWindowFindsItsApplication() {
        fun of(name: String) = model.appOf(OpenWindow("x", name, "", 1, 0))?.name
        assertEquals("Firefox", of("Firefox"))
        assertEquals("Files", of("org.gnome.Nautilus"))
        assertEquals("Files", of("nautilus"))
        assertEquals("Terminal", of("foot"))
        assertNull(of("something"))
    }

    @Test
    fun theDockShowsWhatIsKeptAndWhatRuns() {
        model.toggleDock()
        model.kept = listOf("Files", "Firefox", "Gone")
        assertEquals(listOf("Files", "Firefox", "Terminal"), model.docked.map { it.name })
        val window = HeadlessWindow(700, DOCK_SURFACE) { DockView(model, look()) }
        window.picture("dock-dark")
        window.click("dock-Files")
        // The one used last, and then on to the next.
        window.click("dock-Terminal")
        model.windows = model.windows.map { it.copy(active = it.id == "a") }
        window.render()
        window.click("dock-Terminal")
        assertEquals(listOf("focus c", "focus a", "focus d"), system.calls)
        model.windows = emptyList()
        window.render()
        window.click("dock-Files")
        assertEquals("launch nautilus", system.calls.last())
        model.keepInDock(model.docked.first(), false)
        assertEquals("Firefox\tGone", system.saved["kept"])
        assertEquals("true", system.saved["dock"])
        window.dispose()
    }

    @Test
    fun widgetsLieOnTheDesktopWhereTheyAreDragged() {
        for (widget in DesktopWidget.entries) model.toggleWidget(widget)
        val window = HeadlessWindow(1000, 600) { WallpaperView(model, look(), widgets = true) }
        window.picture("desktop-dark")
        val before = window.boundsOf("desktop-Weather")
        window.window.apply {
            mouseMove(before.x + 20f, before.y + 20f)
            mouseDown(before.x + 20f, before.y + 20f)
            mouseMove(before.x + 120f, before.y + 80f)
            mouseUp(before.x + 120f, before.y + 80f)
        }
        window.render()
        val after = window.boundsOf("desktop-Weather")
        assertTrue(abs(after.x - before.x - 100f) < 1.5f && abs(after.y - before.y - 60f) < 1.5f, "$before to $after")
        assertTrue("Weather:0.6" in system.saved.getValue("desktop"))
        // It cannot get lost beyond the edge.
        assertEquals(0.95f to 0.08f, moved(0.5f to 0.5f, 5_000f, -5_000f, 1000f, 600f))
        model.toggleWidget(DesktopWidget.Weather)
        window.render()
        assertFalse(window.shows("Vienna"))
        window.dispose()
    }

    @Test
    fun theNightLightFollowsItsPlanAndTheHandInBetween() {
        model.planNight(NightPlan.Times, "22:00", "07:30")
        assertFalse(model.nightLight)
        model.clock = model.clock.copy(hour = 22, minute = 0)
        model.followNight()
        assertTrue(model.nightLight)
        // Switched off by hand, it stays off until the next evening.
        model.toggleNightLight()
        model.clock = model.clock.copy(hour = 23)
        model.followNight()
        assertFalse(model.nightLight)
        model.clock = model.clock.copy(hour = 7, minute = 30)
        model.followNight()
        model.clock = model.clock.copy(hour = 22)
        model.followNight()
        assertTrue(model.nightLight)
        // The sun was up at noon.
        model.clock = model.clock.copy(hour = 12)
        model.planNight(NightPlan.Sun)
        assertFalse(model.nightLight)
        assertEquals("Sun 22:00 07:30", system.saved["nightPlan"])
    }

    @Test
    fun timesAndWarmth() {
        assertEquals(1_325, minuteOf("22:05"))
        assertEquals(450, minuteOf("7:30"))
        for (wrong in listOf("", "7", "7:3", "24:00", "12:60", "a:bc")) assertNull(minuteOf(wrong), wrong)
        assertTrue(isBetween(10, 1_320, 450))
        assertFalse(isBetween(450, 1_320, 450))
        assertTrue(isBetween(600, 500, 700))
        // White stays about white at daylight, and loses blue before green.
        val (_, greenDay, blueDay) = warmth(6_500)
        assertTrue(greenDay > 0.98 && blueDay > 0.96)
        val (red, green, blue) = warmth(3_000)
        assertEquals(1.0, red)
        assertTrue(green in 0.6..0.8 && blue < green)
    }

    @Test
    fun settingsAreMadeAndKept() {
        val look = look()
        model.toggle(Panel.Settings)
        val panel = SettingsPanel(model, look)
        val window = HeadlessWindow(520, 760) { Framed(panel, look) }
        window.picture("settings-dark")
        window.click("scheme-Gruvbox")
        assertEquals("Gruvbox", model.scheme)
        assertEquals(rgb(0x282828), look.dark.palette.window)
        window.render()
        window.clickText("Light")
        assertEquals(ThemeMode.Light, look.mode)
        assertEquals("dark false", system.calls.last())
        window.picture("settings-light")
        window.clickText("At set times")
        window.render()
        assertEquals("Times 22:00 07:00", system.saved["nightPlan"])
        val switch = HeadlessWindow(520, 1200) { Framed(SettingsPanel(model, look), look) }
        switch.render()
        switch.window.scroll(260f, 600f, 0f, 2_000f)
        switch.render()
        switch.click("dock switch")
        assertTrue(model.dock)
        switch.dispose()
        assertEquals("Gruvbox", system.saved["scheme"])
        window.dispose()
    }

    @Test
    fun aShapeIsForEverythingAndKept() {
        val look = look()
        model.toggle(Panel.Settings)
        val window = HeadlessWindow(520, 860) { Framed(SettingsPanel(model, look), look) }
        window.render()
        assertEquals(CornerStyle.Drop, look.dark.metrics.cornerStyle)
        for (shape in ShellShape.entries) {
            window.click("shape-${shape.name}")
            assertEquals(shape.name, system.saved["shape"])
            // Both themes: the desktop may turn light later.
            for (theme in listOf(look.dark, look.light)) assertEquals(shape.corners, theme.metrics.cornerStyle)
            window.picture("shape-${shape.name.lowercase()}")
        }
        // The colours are the scheme's in every shape, and another scheme leaves the shape alone.
        assertEquals(SCHEMES.first().dark.window, look.dark.palette.window)
        assertEquals(SCHEMES.first().dark.accent, look.dark.palette.accent)
        window.click("scheme-Nord")
        assertEquals(CornerStyle.Pill, look.dark.metrics.cornerStyle)
        assertEquals(rgb(0x2E3440), look.dark.palette.window)
        // The apps, which know no schemes, are told its accent, and kpui's own is no colour at all.
        assertEquals("#4C6E99", system.saved["appColor"])
        window.picture("shape-material-nord")
        // The thumb of a switch that is off is drawn with it.
        for (theme in listOf(look.dark, look.light)) assertTrue(contrast(theme.palette.borderStrong, theme.palette.track) >= 2.0)
        window.click("accent-Red")
        assertEquals(CornerStyle.Pill, look.dark.metrics.cornerStyle)
        assertEquals("#E5484D", system.saved["appColor"])
        model.chooseAccent(null, look)
        model.chooseScheme(SCHEMES.first(), look)
        assertEquals("", system.saved["appColor"])
        window.dispose()
    }

    @Test
    fun theBarIsArrangedInTheSettingsAndKept() {
        val look = look()
        model.toggle(Panel.Settings)
        val window = HeadlessWindow(520, 1100) { Framed(SettingsPanel(model, look), look) }
        window.render()
        window.click("bar-Volume")
        window.render()
        window.click("bar left")
        assertEquals(listOf(BarItem.Volume, BarItem.Bluetooth), model.bar.map { it.item }.filter { it == BarItem.Volume || it == BarItem.Bluetooth })
        window.render()
        window.click("colour-Orange")
        assertEquals(rgb(0xF0803C), model.placeOf(BarItem.Volume).color)
        window.render()
        window.click("bar-Clipboard")
        window.render()
        window.click("bar shown")
        assertFalse(model.placeOf(BarItem.Clipboard).shown)
        window.picture("settings-bar")
        // What is in the file is the same bar again.
        assertEquals(model.bar, barOf(system.saved.getValue("bar")))
        // The tray's icons are other programs' and have no colour to choose.
        window.click("bar-Tray")
        window.render()
        assertEquals(emptyList(), window.find { it.id?.key == "colour-Orange" })
        window.click("bar usual")
        assertEquals(USUAL_BAR, model.bar)
        assertEquals("", system.saved["bar"])
        window.dispose()
    }

    @Test
    fun aStepPastTheLastGoesToTheNextSide() {
        fun List<BarPlace>.on(side: BarSide) = filter { it.side == side }.map { it.item }
        val once = USUAL_BAR.moved(BarItem.Title, right = true)
        assertEquals(listOf(BarItem.Title, BarItem.Clock), once.on(BarSide.Middle))
        val back = once.moved(BarItem.Title, right = false)
        assertEquals(USUAL_BAR, back)
        // At either end of the bar there is nowhere to go.
        assertEquals(USUAL_BAR, USUAL_BAR.moved(BarItem.Launcher, right = false))
        assertEquals(USUAL_BAR, USUAL_BAR.moved(BarItem.Session, right = true))
        // A walk over the whole bar loses nothing.
        var walked = USUAL_BAR
        repeat(BarItem.entries.size + 2) { walked = walked.moved(BarItem.Launcher, right = true) }
        assertEquals(BarItem.Launcher, walked.last().item)
        assertEquals(BarItem.entries.toSet(), walked.map { it.item }.toSet())
        assertEquals(BarItem.entries.size, walked.size)
    }

    @Test
    fun aBarFromAnotherVersionIsRead() {
        val read = barOf("Clock:Start:shown:#4C8DF5 Gone:End:shown: Clock:End:shown: Session:Nowhere:shown: Tray:End:hidden:red")
        assertEquals(BarItem.entries.toSet(), read.map { it.item }.toSet())
        assertEquals(BarItem.entries.size, read.size)
        assertEquals(BarPlace(BarItem.Clock, BarSide.Start, true, rgb(0x4C8DF5)), read.first())
        assertEquals(BarPlace(BarItem.Tray, BarSide.End, shown = false), read.first { it.side == BarSide.End })
        assertEquals(USUAL_BAR, barOf(""))
        assertEquals(USUAL_BAR, barOf(USUAL_BAR.saved()))
    }

    private class Framed(private val panel: SettingsPanel, private val look: Themes) : View() {
        override fun render() = themed(look) { sizeFull(); bg(theme.palette.window); textColor(theme.palette.text); textSize(13.px); child(panel) }
    }

    @Test
    fun everySchemeCanBeRead() {
        val poor = ArrayList<String>()
        for (scheme in SCHEMES) for ((name, colors) in listOf("dark" to scheme.dark, "light" to scheme.light)) {
            fun check(what: String, on: Color, color: Color, least: Double) {
                val found = contrast(on, color)
                if (found < least) poor.add("${scheme.name} $name: $what ${(found * 100).toInt() / 100.0}")
            }
            for (ground in listOf(colors.window, colors.surface)) {
                check("text", ground, colors.text, 7.0)
                check("muted", ground, colors.muted, 4.5)
                check("accent", ground, colors.accent, 3.0)
                check("danger", ground, colors.danger, 3.0)
            }
            check("on accent", colors.accent, colors.onAccent, 4.5)
        }
        assertEquals(emptyList(), poor)
    }

    @Test
    fun anyAccentCanBeChosenAndSeen() {
        val look = look()
        model.toggle(Panel.Settings)
        val window = HeadlessWindow(520, 760) { Framed(SettingsPanel(model, look), look) }
        window.render()
        window.click("accent-Blue")
        assertEquals("#4C8DF5", system.saved["accent"])
        assertEquals(rgb(0x4C8DF5), look.dark.palette.accent)
        window.picture("settings-blue")
        // It stays when the scheme changes, and goes back to the scheme's.
        window.click("scheme-Nord")
        assertEquals(rgb(0x4C8DF5), look.dark.palette.accent)
        window.render()
        window.click("accent-The scheme's own")
        assertEquals(rgb(0x88C0D0), look.dark.palette.accent)
        assertEquals("", system.saved["accent"])
        window.dispose()

        assertEquals(rgb(0xFF0080), colorOf("ff0080"))
        for (wrong in listOf("", "#12", "red", "-12345", "#GGGGGG")) assertNull(colorOf(wrong), wrong)
        for (scheme in SCHEMES) for (colors in listOf(scheme.dark, scheme.light)) {
            for (color in ACCENTS.map { it.second } + listOf(rgb(0x000000), rgb(0xFFFFFF), rgb(0x000080), rgb(0xFFFF00), rgb(0x808080))) {
                val with = colors.withAccent(color)
                assertTrue(contrast(with.accent, colors.window) >= 3.0 && contrast(with.accent, colors.surface) >= 3.0, "${scheme.name} ${color.hex()}")
                assertTrue(contrast(with.accent, with.onAccent) >= 4.5, "on ${scheme.name} ${color.hex()} ${with.accent.hex()}")
            }
        }
    }
}
