package dev.kpui.shell

import dev.kpui.*
import dev.kpui.native.HeadlessWindow
import kotlinx.coroutines.CompletableDeferred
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
        override fun watchAway(on: Boolean) { calls.add("watch away $on") }
        override fun listen(on: Boolean) { calls.add("listen $on") }
        override fun save(key: String, value: String) { saved[key] = value }
        /** Who waits for the colour of which picture. */
        val asked = ArrayList<Pair<Wallpaper, (Color) -> Unit>>()
        override fun findColor(wallpaper: Wallpaper, then: (Color) -> Unit) { asked.add(wallpaper to then) }
        val pictures = HashMap<String, ImageRequest>()
        override fun picture(source: String, kind: PictureKind): ImageRequest? = pictures[source]
        val animations = HashMap<String, Lottie>()
        override fun readAnimation(name: String, then: (Lottie?) -> Unit) = then(animations[name])
        override fun readWallpapers() { calls.add("read wallpapers") }
        val folders = HashMap<String, Folder>()
        override fun readFolder(path: String, then: (Folder?) -> Unit) = then(folders[path])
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
        val theme = look()
        val window = HeadlessWindow(700, DOCK_SURFACE) { DockView(model, theme) }
        window.picture("dock-dark")
        // A dot for each window and a bar for the one in front, all clear of the entry's edge
        // and of the picture.
        fun marks(name: String): List<Rect> {
            val entry = window.boundsOf("dock-$name")
            return window.renderFrame().ops.filterIsInstance<DrawOp.Quad>()
                .filter { it.fill == theme.dark.palette.accent && it.bounds.height == 4f && entry.contains(it.bounds.center) }
                .map { it.bounds }
                .onEach { assertTrue(entry.bottom - it.bottom >= 2f && it.y >= entry.y + 36f, "$name: $it in $entry") }
        }
        assertEquals(listOf(10f), marks("Firefox").map { it.width }, "its window is in front")
        assertEquals(listOf(4f), marks("Files").map { it.width })
        assertEquals(listOf(4f, 4f), marks("Terminal").map { it.width })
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
    fun widgetsAreDraggedOnlyWhileTheyAreArranged() {
        // Those that move are too large for a screen as small as this one, and would lie over the others.
        for (widget in DesktopWidget.entries.filter { !it.moves }) model.toggleWidget(widget)
        val window = HeadlessWindow(1000, 600) { WallpaperView(model, look(), widgets = true) }
        window.picture("desktop-dark")
        val before = window.boundsOf("desktop-Weather")
        fun drag() {
            window.window.apply {
                mouseMove(before.x + 20f, before.y + 20f)
                mouseDown(before.x + 20f, before.y + 20f)
                mouseMove(before.x + 120f, before.y + 80f)
                mouseUp(before.x + 120f, before.y + 80f)
            }
            window.render()
        }
        val saved = system.saved["desktop"]
        drag()
        assertEquals(before, window.boundsOf("desktop-Weather"))
        assertEquals(saved, system.saved["desktop"])

        model.toggle(Panel.Settings)
        model.arrangeWidgets(true)
        // The panel would be in the way.
        assertNull(model.panel)
        window.picture("desktop-arranging")
        drag()
        val after = window.boundsOf("desktop-Weather")
        assertTrue(abs(after.x - before.x - 100f) < 1.5f && abs(after.y - before.y - 60f) < 1.5f, "$before to $after")
        assertTrue("Weather:0.6" in system.saved.getValue("desktop"))
        window.click("arranged")
        assertFalse(model.arranging)
        // It cannot get lost beyond the edge.
        assertEquals(0.95f to 0.08f, moved(0.5f to 0.5f, 5_000f, -5_000f, 1000f, 600f))
        model.toggleWidget(DesktopWidget.Weather)
        window.render()
        assertFalse(window.shows("Vienna"))
        window.dispose()
    }

    @Test
    fun theWeathersSceneMovesOnlyWhileSomebodyCanSeeIt() {
        model.workspaces = listOf(Workspace(1, 0), Workspace(2, 3))
        model.activeWorkspace = 1
        model.profile = "balanced"
        model.toggleWidget(DesktopWidget.Scene)
        assertEquals("watch away true", system.calls.last())
        val window = HeadlessWindow(1000, 600, clock = VirtualClock()) { WallpaperView(model, look(), widgets = true) }
        window.picture("desktop-scene")
        assertTrue(window.shows("Vienna"))
        fun shown() = window.render(maxFrames = 1).argb.copyOf()
        fun moves(): Boolean {
            val before = shown()
            window.advance(400)
            return !before.contentEquals(shown())
        }
        assertTrue(moves())
        model.activeWorkspace = 2
        assertFalse(moves(), "windows lie over it")
        model.activeWorkspace = 1
        assertTrue(moves())
        model.away = true
        assertFalse(moves(), "nobody is there")
        model.away = false
        model.profile = "power-saver"
        assertFalse(moves(), "power is saved")
        // It stands still, but goes with the hour.
        val before = shown()
        model.clock = model.clock.copy(hour = (model.clock.hour + 12) % 24)
        assertFalse(before.contentEquals(shown()))
        model.toggleWidget(DesktopWidget.Scene)
        assertEquals("watch away false", system.calls.last())
        window.dispose()
    }

    @Test
    fun theSoundsBarsListenOnlyWhileTheyAreSeen() {
        model.workspaces = listOf(Workspace(1, 0), Workspace(2, 3))
        model.activeWorkspace = 1
        model.profile = "balanced"
        model.toggleWidget(DesktopWidget.Sound)
        assertEquals(listOf("watch away true", "listen true"), system.calls.takeLast(2))
        val window = HeadlessWindow(1000, 600) { WallpaperView(model, look(), widgets = true) }
        val flat = window.render().argb.copyOf()
        val place = window.boundsOf("desktop-Sound")
        fun accent() = window.render().argb.count { it == look().dark.palette.accent.argb }
        val dots = accent()
        model.hear(FloatArray(Spectrum.BARS) { 1f - it / 40f })
        assertFalse(flat.contentEquals(window.render().argb))
        window.picture("desktop-sound")
        assertTrue(accent() > dots * 8, "$dots to ${accent()}")
        // Quiet again: the row of dots.
        model.hear(null)
        assertContentEquals(flat, window.render().argb)

        fun listens() = system.calls.last { it.startsWith("listen") } == "listen true"
        model.activeWorkspace = 2
        assertFalse(listens(), "windows lie over it")
        // What was on its way when it stopped is not shown.
        model.hear(FloatArray(Spectrum.BARS) { 1f })
        assertNull(model.heard)
        model.activeWorkspace = 1
        assertTrue(listens())
        // Who listens does not touch anything for a while.
        model.away = true
        assertTrue(listens())
        model.gone = true
        assertFalse(listens(), "nobody is there")
        model.gone = false
        model.away = false
        model.battery = Battery(62, charging = false)
        model.profile = "power-saver"
        assertFalse(listens(), "power is saved")
        window.render()
        assertTrue(window.shows("The bars rest to spare the battery"))
        window.picture("desktop-sound-saves")
        // Plugged in, the same profile is no reason.
        model.battery = Battery(62, charging = true)
        assertTrue(listens())
        window.render()
        assertFalse(window.shows("The bars rest to spare the battery"))
        // Nor is it for a machine without a battery.
        model.battery = null
        assertTrue(listens())
        model.battery = Battery(62, charging = false)
        model.profile = "balanced"
        // With two screens one that shows the desktop is enough.
        model.screens = listOf(ScreenState("left", 2), ScreenState("right", 1))
        assertTrue(listens())
        model.screens = listOf(ScreenState("left", 2), ScreenState("right", 2))
        assertFalse(listens())
        model.screens = emptyList()
        assertTrue(listens())
        val asked = system.calls.count { it.startsWith("listen") }
        model.clock = model.clock.copy(minute = 0)
        assertEquals(asked, system.calls.count { it.startsWith("listen") }, "asked once for each change")

        // Nothing plays: nothing to listen to, and nothing to show.
        model.media = model.media?.copy(playing = false)
        assertFalse(listens())
        window.render()
        assertFailsWith<NoSuchElementException> { window.boundsOf("desktop-Sound") }
        model.arrangeWidgets(true)
        window.render()
        assertEquals(place, window.boundsOf("desktop-Sound"))
        assertTrue(window.shows("Sound in bars"))
        model.arrangeWidgets(false)
        model.media = model.media?.copy(playing = true)
        assertTrue(listens())

        model.toggleWidget(DesktopWidget.Sound)
        assertFalse(listens())
        val after = system.calls.size
        model.media = model.media?.copy(playing = false)
        model.media = model.media?.copy(playing = true)
        assertEquals(after, system.calls.size, "nobody follows it any more")
        window.dispose()
    }

    @Test
    fun theWallpaperIsSeenThroughTheWidgets() {
        model.profile = "power-saver"
        for (widget in listOf(DesktopWidget.Weather, DesktopWidget.Scene)) model.toggleWidget(widget)
        val look = look()
        val window = HeadlessWindow(1200, 600) { WallpaperView(model, look, widgets = true) }
        // In the weather's card beside its text, and in the scene above the roof, where only sky is.
        val card = window.boundsOf("desktop-Weather").let { (it.x + it.width - 40).toInt() to (it.y + 12).toInt() }
        val sky = window.boundsOf("desktop-Scene").let { (it.x + it.width / 2).toInt() to (it.y + 6).toInt() }
        fun at(place: Pair<Int, Int>) = window.render().argb[place.second * 1200 + place.first]
        val full = at(card) to at(sky)
        model.toggle(Panel.Settings)
        val settings = HeadlessWindow(520, 860) { Framed(SettingsPanel(model, look), look) }
        settings.render()
        settings.window.scroll(260f, 400f, 0f, 5_000f)
        settings.picture("settings-widget-ground")
        settings.clickText("Faint")
        assertEquals("Faint", system.saved["widgetGround"])
        assertNotEquals(full.first, at(card))
        assertEquals(full.second, at(sky))
        window.picture("desktop-ground-faint")
        settings.clickText("None")
        window.picture("desktop-ground-none")
        val none = at(card) to at(sky)
        for (widget in listOf(DesktopWidget.Weather, DesktopWidget.Scene)) model.toggleWidget(widget)
        assertEquals(at(card) to at(sky), none, "nothing but the wallpaper")
        settings.dispose()
        window.dispose()
    }

    @Test
    fun theWeathersSceneTurnsWithTheMouse() {
        model.profile = "power-saver"
        model.toggleWidget(DesktopWidget.Scene)
        val window = HeadlessWindow(1000, 600, clock = VirtualClock()) { WallpaperView(model, look(), widgets = true) }
        fun shown() = window.render(maxFrames = 1).argb.copyOf()
        fun drag(by: Float) = window.window.apply { mouseDown(200f, 400f); mouseMove(200f + by / 2, 400f); mouseMove(200f + by, 400f); mouseUp(200f + by, 400f) }
        val straight = shown()
        val place = system.saved["desktop"]
        drag(120f)
        assertFalse(straight.contentEquals(shown()))
        window.picture("desktop-scene-turned")
        // As far as it goes, and no further.
        drag(190f)
        val most = shown()
        drag(100f)
        assertContentEquals(most, shown())
        assertEquals(place, system.saved["desktop"], "it stays where it is")
        window.window.apply { repeat(2) { mouseDown(200f, 400f, clickCount = it + 1); mouseUp(200f, 400f, clickCount = it + 1) } }
        assertContentEquals(straight, shown())
        // While the widgets are arranged it goes along as a whole.
        model.arrangeWidgets(true)
        window.render()
        drag(120f)
        assertNotEquals(place, system.saved["desktop"])
        window.dispose()
    }

    @Test
    fun anAnimationOfOnesOwnPlaysOnTheDesktop() {
        model.profile = "balanced"
        model.animationFolder = "~/.local/share/kpui-shell/animations"
        model.toggleWidget(DesktopWidget.Animation)
        val look = look()
        val window = HeadlessWindow(400, 300, clock = VirtualClock()) { WallpaperView(model, look, widgets = true) }
        fun shown() = window.render(maxFrames = 1).argb.copyOf()
        window.render(maxFrames = 1)
        window.advance(2_000)
        val before = shown()
        window.picture("desktop-animation")
        window.advance(500)
        assertFalse(before.contentEquals(shown()))
        model.away = true
        val still = shown()
        window.advance(500)
        assertContentEquals(still, shown(), "nobody is there")

        system.animations["dot.json"] = Lottie.parse(
            """{"w":100,"h":100,"fr":30,"ip":0,"op":30,"layers":[{"ty":4,"ip":0,"op":30,"ks":{},"shapes":[{"ty":"gr","it":[""" +
                """{"ty":"rc","p":{"a":0,"k":[50,50]},"s":{"a":0,"k":[100,100]},"r":{"a":0,"k":0}},{"ty":"fl","c":{"a":0,"k":[1,0,0,1]},"o":{"a":0,"k":100}},{"ty":"tr"}]}]}]}""",
        )
        model.animations = listOf("dot.json", "notes.json")
        model.toggle(Panel.Settings)
        val settings = HeadlessWindow(520, 1500) { Framed(SettingsPanel(model, look), look) }
        settings.render()
        // To the end of it, where the desktop's part is.
        settings.window.scroll(260f, 400f, 0f, 5_000f)
        settings.click("animation-dot.json")
        settings.picture("settings-animation")
        assertEquals("dot.json", system.saved["animation"])
        assertEquals(0xFF0000, shown()[186 * 400 + 320] and 0xFFFFFF)
        // One that is no Lottie is said to be none, and what plays is the one that is built in.
        settings.click("animation-notes.json")
        assertTrue(settings.shows("notes.json is not a Lottie that can be read"))
        settings.click("animation-")
        assertFalse(model.animationFailed)
        assertEquals("", system.saved["animation"])
        settings.dispose()
        window.dispose()
    }

    @Test
    fun aWidgetsMenuLetsThemBeArranged() {
        model.media = null
        for (widget in listOf(DesktopWidget.Clock, DesktopWidget.Media)) model.toggleWidget(widget)
        val window = HeadlessWindow(1000, 600) { WallpaperView(model, look(), widgets = true) }
        // It lies above, takes a press only while something is open, and has the keyboard then.
        val bar = HeadlessWindow(1000, 600) { BarView(model, look()) }
        window.render()
        bar.render()
        assertFalse(window.shows("What plays"))
        fun menu() {
            val clock = window.boundsOf("desktop-Clock")
            window.window.apply {
                mouseMove(clock.x + 200f, clock.y + 60f)
                mouseDown(clock.x + 200f, clock.y + 60f, MouseButton.Right)
                mouseUp(clock.x + 200f, clock.y + 60f, MouseButton.Right)
            }
            assertEquals(Panel.Widget, model.panel)
            bar.picture("desktop-menu")
            val shown = bar.find { it.text == "Hide" }.single().bounds
            assertTrue(shown.y >= clock.y + clock.height && shown.x > clock.x && shown.right < clock.right, "$shown is not below $clock")
        }
        menu()
        bar.window.keyDown(Keys.Escape)
        assertNull(model.panel)
        menu()
        bar.click("clock")
        bar.render()
        assertFalse(bar.shows("Arrange widgets"))
        model.close()
        menu()
        bar.click(40f, 580f)
        assertNull(model.panel)
        menu()
        bar.clickText("Arrange widgets")
        window.render()
        assertTrue(model.arranging)
        // What has nothing to show now can be put somewhere too.
        assertTrue(window.shows("What plays"))
        model.arrangeWidgets(false)
        window.render()
        menu()
        bar.clickText("Hide")
        assertNull(model.panel)
        assertEquals(setOf(DesktopWidget.Media), model.desktop.keys)
        model.arrangeWidgets(true)
        // Without a widget there is nothing to arrange, and nothing to end it with.
        model.toggleWidget(DesktopWidget.Media)
        assertFalse(model.arranging)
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
        // The row takes the click as well, beside the switch: on its name.
        switch.clickText("Dock")
        assertFalse(model.dock)
        switch.click("dock switch row")
        assertTrue(model.dock)
        switch.dispose()
        assertEquals("Gruvbox", system.saved["scheme"])
        window.dispose()
    }

    @Test
    fun thePicturesColorIsTheOneMostOfItHas() {
        fun picture(vararg parts: Pair<Int, Int>) = parts.flatMap { (color, count) -> List(count) { color } }.toIntArray()
        /** 0 to 360, as on a colour wheel. */
        fun hue(color: Color): Int {
            val parts = listOf(color.red, color.green, color.blue)
            val most = parts.max()
            val strength = (most - parts.min()).toFloat()
            val sixth = when (most) { color.red -> (color.green - color.blue) / strength + 6; color.green -> (color.blue - color.red) / strength + 2; else -> (color.red - color.green) / strength + 4 }
            return (sixth * 60).toInt() % 360
        }
        // A blue sky with a small sun; then the sun over a grey town.
        assertTrue(hue(mainColor(picture(0x4C7FC0 to 800, 0xF0A030 to 60, 0x202020 to 300))) in 205..225)
        assertTrue(hue(mainColor(picture(0x707274 to 800, 0xF0A030 to 60, 0x202020 to 300))) in 30..40)
        // Shades of red on both sides of where the circle of hues begins belong together.
        assertTrue(hue(mainColor(picture(0xC02030 to 300, 0xC03020 to 300, 0x20A040 to 400))).let { it < 15 || it > 345 })
        // A dark blue ground, as many wallpapers have, is a colour, however close to black.
        assertTrue(hue(mainColor(picture(0x2E3440 to 900, 0xECEFF4 to 100))) in 210..230)
        // A pale picture still gives a colour one can see, and one without any a grey.
        mainColor(picture(0xB0A890 to 500, 0xA09878 to 500)).let { assertTrue(maxOf(it.red, it.green, it.blue) - minOf(it.red, it.green, it.blue) > 100) }
        assertEquals(rgb(0x808080), mainColor(picture(0x101010 to 500, 0xE8E8EA to 500)))
        assertEquals(rgb(0x808080), mainColor(IntArray(0)))
    }

    @Test
    fun theSchemeFollowsTheWallpaper() {
        val look = look()
        val (sea, dunes) = listOf("sea", "dunes").map { Wallpaper("/w/$it.png") }
        model.wallpapers = listOf(sea, dunes)
        model.chooseWallpaper(sea)
        // Nobody asked for its colour, so nobody looks for it.
        assertEquals(0, system.asked.size)
        model.toggle(Panel.Settings)
        val window = HeadlessWindow(520, 860, clock = VirtualClock()) { Framed(SettingsPanel(model, look), look) }
        window.render()
        window.click("scheme-Wallpaper")
        assertEquals("Wallpaper", system.saved["scheme"])
        assertEquals(sea, system.asked.single().first)
        // Until it is known, the colours are kpui's own.
        assertEquals(SCHEMES.first().dark.accent, look.dark.palette.accent)
        system.asked.single().second(rgb(0x3070D0))
        // They go over into the new ones, no faster than the wallpaper itself.
        window.passes(FADE_MILLIS / 2)
        assertNotEquals(SCHEMES.first().dark.accent, look.dark.palette.accent)
        assertNotEquals(wallpaperScheme(rgb(0x3070D0)).dark.accent, look.dark.palette.accent)
        window.passes(FADE_MILLIS)
        assertEquals(wallpaperScheme(rgb(0x3070D0)).dark.accent, look.dark.palette.accent)
        assertEquals(wallpaperScheme(rgb(0x3070D0)).light.window, look.light.palette.window)
        assertEquals("#3070D0", system.saved["wallpaperColor"])
        assertEquals(wallpaperScheme(rgb(0x3070D0)).light.accent.hex(), system.saved["appColor"])
        window.picture("settings-wallpaper")

        // The next picture brings its own; an answer about one that is gone again is not taken.
        model.chooseWallpaper(dunes)
        model.chooseWallpaper(sea)
        system.asked[1].second(rgb(0xD09030))
        assertEquals("#3070D0", system.saved["wallpaperColor"])
        model.chooseWallpaper(dunes)
        system.asked.last().second(rgb(0xD09030))
        window.passes(FADE_MILLIS * 2)
        assertEquals(wallpaperScheme(rgb(0xD09030)).dark.accent, look.dark.palette.accent)
        // An accent somebody chose stays above it.
        window.click("accent-Blue")
        assertEquals(rgb(0x4C8DF5), look.dark.palette.accent)
        assertEquals(wallpaperScheme(rgb(0xD09030)).dark.window, look.dark.palette.window)
        val before = system.asked.size
        window.click("scheme-Nord")
        model.chooseWallpaper(sea)
        assertEquals(before, system.asked.size)
        window.dispose()
    }

    @Test
    fun whereAndHowLongNotificationsShowIsSet() {
        val look = look()
        model.toggle(Panel.Settings)
        val window = HeadlessWindow(520, 1500) { Framed(SettingsPanel(model, look), look) }
        window.render()
        window.window.scroll(260f, 600f, 0f, 360f)
        window.render()
        window.click("corner-BottomLeft")
        assertEquals(ToastCorner.BottomLeft, model.toastCorner)
        window.render()
        window.clickText("3")
        window.render()
        window.click("toasts alike")
        assertEquals("BottomLeft 3 true", system.saved["toasts"])
        window.picture("settings-notifications")
        window.dispose()
    }

    @Test
    fun aNotificationGoesAfterTheTimeThatWasSet() {
        val look = look()
        val clock = VirtualClock()
        // The model waits on the clock of the window it is drawn in.
        val window = HeadlessWindow(TOAST_WIDTH, 400, clock = clock) { ToastView(model, look) }
        fun notice(id: Int, millis: Long? = null, urgent: Boolean = false) = Notice(id, "Chat", "Anna $id", "", urgent = urgent, millis = millis)
        fun left() = model.toasts.map { it.id }.sorted()
        model.changeToasts(seconds = 3)
        model.notify(notice(1))
        model.notify(notice(2, millis = 10_000))
        model.notify(notice(3, urgent = true))
        window.render()
        clock.advance(3_100)
        assertEquals(listOf(2, 3), left())
        clock.advance(7_000)
        assertEquals(listOf(3), left())
        // With one time for all it is the application's wish that does not count; an urgent one stays still.
        model.changeToasts(alike = true)
        model.notify(notice(2, millis = 10_000))
        clock.advance(3_100)
        assertEquals(listOf(3), left())
        // Under the pointer none goes, and after it each has its time again.
        model.notify(notice(4))
        window.render()
        window.hoverText("Anna 4")
        clock.advance(20_000)
        assertEquals(listOf(3, 4), left())
        model.holdToasts(false)
        clock.advance(2_000)
        assertEquals(listOf(3, 4), left())
        clock.advance(1_100)
        assertEquals(listOf(3), left())
        model.changeToasts(seconds = 0)
        model.notify(notice(5))
        clock.advance(60_000)
        assertEquals(listOf(3, 5), left())
        window.dispose()
    }

    @Test
    fun theWallpaperChangesByItself() {
        val all = listOf("a", "b", "c").map { Wallpaper("/w/$it.png") }
        model.wallpapers = all
        model.chooseWallpaper(all[0])
        repeat(100) { model.followMinute() }
        assertEquals(all[0], model.wallpaper)
        model.toggle(Panel.Wallpapers)
        val look = look()
        val window = HeadlessWindow(600, 560) { Panelled(WallpaperPanel(model), look) }
        window.render()
        window.clickText("5")
        assertEquals("5", system.saved["wallpaperMinutes"])
        window.picture("wallpapers-timed")
        window.dispose()
        repeat(4) { model.followMinute() }
        assertEquals(all[0], model.wallpaper)
        model.followMinute()
        val second = model.wallpaper
        assertNotEquals(all[0], second)
        // One chosen by hand stays for the whole time.
        repeat(4) { model.followMinute() }
        model.chooseWallpaper(all[2])
        repeat(4) { model.followMinute() }
        assertEquals(all[2], model.wallpaper)
        // A monitor with a picture of its own keeps having one, and gets another one too.
        model.chooseWallpaper(all[1], on = "left")
        model.nextWallpaper()
        assertNotEquals(all[2], model.wallpaper)
        assertNotEquals(all[1], model.wallpaperOn("left"))
        assertEquals(setOf("left"), model.ownWallpapers.keys)
        // With a single picture there is no other.
        model.wallpapers = all.take(1)
        model.chooseWallpaper(all[0])
        model.nextWallpaper()
        assertEquals(all[0], model.wallpaper)
    }

    @Test
    fun theWallpapersComeFromAnotherFolder() {
        val home = Folder("/home/anna/Pictures", listOf("Holidays", "Screenshots", "Wallpapers", "With a rather long name, as folders of cameras have"), 0)
        val holidays = Folder(home.inside("Holidays"), emptyList(), 12)
        for (folder in listOf(home, holidays)) system.folders[folder.path] = folder
        model.wallpaperFolder = home.path
        model.toggle(Panel.Wallpapers)
        val look = look()
        val window = HeadlessWindow(600, 420) { Panelled(WallpaperPanel(model), look) }
        window.render()
        window.click("another folder")
        window.picture("wallpaper-folder")
        // One without pictures is only on the way to another.
        window.click("folder use")
        assertEquals(home, model.browsing)
        window.click("folder-Holidays")
        window.render()
        assertTrue(window.shows("12 pictures in this folder"))
        window.click("folder above")
        window.render()
        assertEquals(home, model.browsing)
        window.click("folder path")
        window.window.textInput("x")
        window.window.keyDown(Keys.Enter)
        window.render()
        assertTrue(window.shows("There is no such folder"))
        window.picture("wallpaper-folder-none")
        window.click("folder-Holidays")
        window.render()
        assertTrue(!window.shows("There is no such folder"))
        window.click("folder use")
        assertEquals(holidays.path, system.saved["wallpaperFolder"])
        assertEquals("read wallpapers", system.calls.last())
        assertNull(model.browsing)
        window.render()
        window.click("usual folder")
        assertEquals("", system.saved["wallpaperFolder"])
        // Closed on the way, it begins with the wallpapers again.
        model.browse()
        model.close()
        assertNull(model.browsing)
        window.dispose()
    }

    /** A picture of one colour that is read when the test says so. */
    private class Slow(override val key: String, private val color: Int) : ImageRequest() {
        val read = CompletableDeferred<Unit>()
        override suspend fun load(width: Int, height: Int): Image {
            read.await()
            return Image(4, 4, ByteArray(64) { if (it % 4 == 3) -1 else (color shr (16 - it % 4 * 8)).toByte() })
        }
    }

    @Test
    fun aWallpaperFadesInOnceItIsRead() {
        val (sea, dunes) = listOf("fade-sea", "fade-dunes").map(::Wallpaper)
        val pictures = listOf(Slow(sea.path, 0x3070D0), Slow(dunes.path, 0xD09030)).onEach { system.pictures[it.key] = it }
        pictures[0].read.complete(Unit)
        model.chooseWallpaper(sea)
        lateinit var view: WallpaperView
        val window = HeadlessWindow(320, 180, clock = VirtualClock()) { WallpaperView(model, shellThemes(ThemeMode.Dark)).also { view = it } }
        window.render()
        window.advance(200)
        assertFalse(view.isChanging)
        model.chooseWallpaper(dunes)
        window.advance(3_000)
        // Still being read: the one before stays all that time.
        assertTrue(view.isChanging)
        window.picture("wallpaper-before")
        pictures[1].read.complete(Unit)
        window.advance(FADE_MILLIS / 3L)
        assertTrue(view.isChanging)
        window.picture("wallpaper-fading")
        window.advance(FADE_MILLIS + 200L)
        assertFalse(view.isChanging)
        window.picture("wallpaper-after")
        window.dispose()
    }

    /** Lets [millis] go by with a frame for each 16 of them, as on a screen. */
    private fun HeadlessWindow.go(millis: Int) = repeat(millis / 16 + 1) { advance(16); renderFrame() }

    /** The same for what does not wait for a picture: a large window takes long to draw so often. */
    private fun HeadlessWindow.passes(millis: Int) = repeat(millis / 16 + 1) { advance(16) }

    /** One as large as it is asked for. */
    private class Sized(override val key: String, private val color: Int) : ImageRequest() {
        val asked = ArrayList<Int>()
        var hold: CompletableDeferred<Unit>? = null
        override suspend fun load(width: Int, height: Int): Image {
            asked += width
            hold?.await()
            return Image(width, height, ByteArray(width * height * 4) { if (it % 4 == 3) -1 else (color shr (16 - it % 4 * 8)).toByte() })
        }
    }

    @Test
    fun aWallpaperChosenInThePanelFadesToo() {
        val (sea, dunes) = listOf("seen-sea", "seen-dunes").map(::Wallpaper)
        val pictures = listOf(Sized(sea.path, 0x3070D0), Sized(dunes.path, 0xD09030)).onEach { system.pictures[it.key] = it }
        model.chooseWallpaper(sea)
        lateinit var view: WallpaperView
        val clock = VirtualClock()
        val window = HeadlessWindow(320, 180, clock = clock) { WallpaperView(model, shellThemes(ThemeMode.Dark)).also { view = it } }
        window.render()
        window.go(200)
        // The panel showed a small one.
        val panel = HeadlessWindow(40, 20, clock = clock) { object : View() { override fun render() = img(pictures[1]) { size(32.px, 18.px) } } }
        panel.render()
        panel.go(100)
        panel.dispose()
        assertEquals(1, pictures[1].asked.size)
        val large = CompletableDeferred<Unit>()
        pictures[1].hold = large
        fun middle(): Int = window.pixels.argb[90 * 320 + 160]
        val blue = middle()
        model.chooseWallpaper(dunes)
        window.go(1_000)
        assertEquals(2, pictures[1].asked.size)
        assertEquals(blue, middle(), "the small one is not shown large")
        large.complete(Unit)
        window.go(FADE_MILLIS / 4)
        val between = middle()
        window.go(FADE_MILLIS * 2)
        val sand = middle()
        assertFalse(view.isChanging)
        assertTrue(between != blue && between != sand, "$blue, $between, $sand")

        // Back to the one before.
        model.chooseWallpaper(sea)
        window.go(133 + FADE_MILLIS / 4)
        assertTrue(middle() != blue && middle() != sand, "it jumped to ${middle()}")
        window.go(FADE_MILLIS * 2)
        assertEquals(blue, middle())
        window.dispose()
    }

    @Test
    fun wallpapersChosenOneRightAfterAnotherDoNotJump() {
        val all = listOf("quick-sea" to 0x3070D0, "quick-dunes" to 0xD09030, "quick-wood" to 0x207040).map { (name, color) -> Sized(name, color) }
        for (one in all) system.pictures[one.key] = one
        val (sea, dunes, wood) = all.map { Wallpaper(it.key) }
        model.chooseWallpaper(sea)
        lateinit var view: WallpaperView
        val window = HeadlessWindow(320, 180, clock = VirtualClock()) { WallpaperView(model, shellThemes(ThemeMode.Dark)).also { view = it } }
        window.render()
        window.go(200)
        var was = window.pixels.argb[90 * 320 + 160]
        // The next while the one before still fades, then another one before that is over.
        for (next in listOf(dunes, wood, sea, null)) {
            next?.let { model.chooseWallpaper(it) }
            repeat(if (next == null) 150 else 16) {
                window.go(1)
                val now = window.pixels.argb[90 * 320 + 160]
                val step = listOf(0, 8, 16).maxOf { abs((now shr it and 0xFF) - (was shr it and 0xFF)) }
                assertTrue(step < 24, "from ${was.toUInt().toString(16)} to ${now.toUInt().toString(16)} in one frame")
                was = now
            }
        }
        assertFalse(view.isChanging)
        assertEquals(0x3070D0, was and 0xFFFFFF)
        window.dispose()
    }

    @Test
    fun theColoursComeWithTheWallpaperNotBeforeIt() {
        val pictures = listOf("with-sea" to 0x3070D0, "with-dunes" to 0xD09030, "with-wood" to 0x207040).map { (name, color) -> Slow(name, color) }
        for (one in pictures) system.pictures[one.key] = one
        val (sea, dunes, wood) = pictures.map { Wallpaper(it.key) }
        val look = look()
        model.chooseWallpaper(sea)
        model.chooseScheme(WALLPAPER_SCHEME, look)
        val window = HeadlessWindow(320, 180, clock = VirtualClock()) { WallpaperView(model, look) }
        pictures[0].read.complete(Unit)
        window.go(100)
        system.asked.clear()
        model.chooseWallpaper(dunes)
        model.chooseWallpaper(wood)
        window.go(3_000)
        assertEquals(0, system.asked.size, "it is not there yet")
        // It had begun to read this one, which comes first, with its own colour.
        pictures[1].read.complete(Unit)
        window.go(100)
        assertEquals(listOf(dunes), system.asked.map { it.first })
        pictures[2].read.complete(Unit)
        window.go(FADE_MILLIS * 2)
        assertEquals(listOf(dunes, wood), system.asked.map { it.first })
        // A monitor with a wallpaper of its own does not decide while there is one for all.
        model.chooseWallpaper(sea, on = "left")
        model.wallpaperComes(sea, "left")
        assertEquals(2, system.asked.size)
        window.dispose()
    }

    private class Panelled(private val panel: View, private val look: Themes) : View() {
        override fun render() = themed(look) { sizeFull(); bg(theme.palette.window); textColor(theme.palette.text); textSize(13.px); child(panel) }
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
        // Those of wallpapers too, for every hue, pale and strong, and for no hue at all.
        val made = listOf(0xE03030, 0xE08030, 0xD0D030, 0x70D030, 0x30D070, 0x30D0D0, 0x3070D0, 0x3030E0, 0x8030E0, 0xE030A0, 0x808080, 0x9A8F7A).map { wallpaperScheme(rgb(it)) }
        for (scheme in SCHEMES + made) for ((name, colors) in listOf("dark" to scheme.dark, "light" to scheme.light)) {
            fun check(what: String, on: Color, color: Color, least: Double) {
                val found = contrast(on, color)
                if (found < least) poor.add("${scheme.name} $name: $what ${(found * 100).toInt() / 100.0}")
            }
            for (ground in listOf(colors.window, colors.surface)) {
                check("text", ground, colors.text, 7.0)
                check("muted", ground, colors.muted, 4.5)
                check("accent", ground, colors.accent, 3.0)
                // Written small, as "There is no such folder".
                check("danger", ground, colors.danger, 4.5)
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
                // As words it takes more than as a shape, and no more than it needs.
                val words = with.accent.readOn(with.window, with.surface, with.text)
                assertTrue(contrast(words, colors.window) >= 4.5 && contrast(words, colors.surface) >= 4.5, "words in ${scheme.name} ${color.hex()} ${words.hex()}")
                if (minOf(contrast(with.accent, colors.window), contrast(with.accent, colors.surface)) >= 4.5) assertEquals(with.accent, words)
            }
        }
    }
}
