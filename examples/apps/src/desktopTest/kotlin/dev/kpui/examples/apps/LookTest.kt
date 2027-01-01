package dev.kpui.examples.apps

import dev.kpui.*
import dev.kpui.desktop.HeadlessWindow
import dev.kpui.examples.apps.calculator.CalculatorModel
import dev.kpui.examples.apps.calculator.CalculatorView
import dev.kpui.examples.apps.calculator.calculatorThemes
import dev.kpui.examples.apps.camera.cameraThemes
import dev.kpui.examples.apps.chat.ChatColors
import dev.kpui.examples.apps.chat.ChatModel
import dev.kpui.examples.apps.chat.ChatView
import dev.kpui.examples.apps.chat.chatThemes
import dev.kpui.examples.apps.gallery.galleryThemes
import dev.kpui.examples.apps.isle.IsleAccent
import dev.kpui.examples.apps.launcher.LauncherClock
import dev.kpui.examples.apps.launcher.LauncherModel
import dev.kpui.examples.apps.launcher.LauncherView
import dev.kpui.examples.apps.launcher.MemoryStore
import dev.kpui.examples.apps.launcher.SampleCatalog
import dev.kpui.examples.apps.launcher.WallpaperTone
import dev.kpui.examples.apps.launcher.launcherThemes
import dev.kpui.examples.apps.maps.mapsThemes
import dev.kpui.examples.apps.messages.messagesThemes
import dev.kpui.examples.apps.music.musicThemes
import dev.kpui.examples.apps.pdf.pdfThemes
import dev.kpui.examples.apps.phone.phoneThemes
import dev.kpui.examples.apps.settings.SamplePhoneSettings
import dev.kpui.examples.apps.settings.LookView
import dev.kpui.examples.apps.settings.SettingsModel
import dev.kpui.examples.apps.settings.SettingsScreen
import dev.kpui.examples.apps.settings.SettingsView
import dev.kpui.examples.apps.settings.settingsThemes
import kotlin.math.abs
import kotlin.math.pow
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The shape and the colour the user picks for all apps ([AppLook]), and the page to pick them on. */
class LookTest {
    private var window: HeadlessWindow? = null

    @AfterTest
    fun asDesigned() {
        window?.dispose()
        // Kept nowhere again, and as every other test expects it.
        AppLook.keepIn(SettingsStore.inMemory())
    }

    private val red = AppColor.named.first { it.first == "Red" }.second

    private fun everyTheme(mode: ThemeMode): Map<String, Themes> = mapOf(
        "kpui" to kpuiThemes(mode), "calculator" to calculatorThemes(mode), "chat" to chatThemes(mode), "photos" to galleryThemes(mode),
        "maps" to mapsThemes(mode), "messages" to messagesThemes(mode), "music" to musicThemes(mode), "pdf" to pdfThemes(mode),
        "settings" to settingsThemes(mode), "phone" to phoneThemes(mode),
    )

    private fun contrast(a: Color, b: Color): Double {
        fun part(c: Int) = (c / 255.0).let { if (it <= 0.03928) it / 12.92 else ((it + 0.055) / 1.055).pow(2.4) }
        fun luminance(c: Color) = 0.2126 * part(c.red) + 0.7152 * part(c.green) + 0.0722 * part(c.blue)
        val (dark, light) = listOf(luminance(a), luminance(b)).sorted()
        return (light + 0.05) / (dark + 0.05)
    }

    @Test
    fun withoutAChoiceEveryAppKeepsItsOwnColourAndTheDrop() {
        assertEquals(KpuiGreen.Light, kpuiThemes(ThemeMode.Light).current.palette.accent)
        assertEquals(KpuiGreen.Dark, kpuiThemes(ThemeMode.Dark).current.palette.accent)
        for ((app, themes) in everyTheme(ThemeMode.Light)) {
            assertEquals(themes.light.palette, themes.current.palette, app)
            assertEquals(CornerStyle.Drop, themes.current.metrics.cornerStyle, app)
        }
        assertFalse(AppLook.isChanged)
    }

    @Test
    fun aPickedColourAndShapeReachEveryApp() {
        AppLook.choose(red)
        AppLook.choose(AppShape.Square)
        for ((app, themes) in everyTheme(ThemeMode.Light)) {
            assertEquals(red.light, themes.current.palette.accent, app)
            assertEquals(CornerStyle.Square, themes.current.metrics.cornerStyle, app)
        }
        for ((app, themes) in everyTheme(ThemeMode.Dark) + ("camera" to cameraThemes()) + ("launcher" to launcherThemes())) {
            assertEquals(red.dark, themes.current.palette.accent, app)
            assertEquals(red.onDark, themes.current.palette.onAccent, app)
        }
        // Isle has its own choice of accents and takes the shape only.
        val isle = kpuiThemes(ThemeMode.Light, accentLight = IsleAccent.entries.last().light, follows = Follows.Shape).current
        assertEquals(IsleAccent.entries.last().light, isle.palette.accent)
        assertEquals(CornerStyle.Square, isle.metrics.cornerStyle)
    }

    @Test
    fun aThemeIsMadeOnceForALook() {
        val themes = kpuiThemes(ThemeMode.Light)
        val first = themes.current
        assertTrue(first === themes.current, "asked for by every component, so it must not be made anew")
        AppLook.choose(red)
        val second = themes.current
        assertNotEquals(first.palette.accent, second.palette.accent)
        assertTrue(second === themes.current)
        themes.mode = ThemeMode.Dark
        assertTrue(themes.current.isDark)
    }

    @Test
    fun everyColourCanBeReadInBothThemes() {
        val light = kpuiThemes(ThemeMode.Light).light.palette
        val dark = kpuiThemes(ThemeMode.Dark).dark.palette
        for ((name, color) in AppColor.named + (0 until 360 step 15).map { "hue $it" to AppColor.ofHue(it.toFloat()) }) {
            val pairs = listOf(
                "white on it" to contrast(Color.White, color.light), "on a light window" to contrast(color.light, light.window),
                "text on it, dark" to contrast(color.onDark, color.dark), "on a dark surface" to contrast(color.dark, dark.surface),
            )
            for ((where, value) in pairs) assertTrue(value >= 4.5, "$name, $where: $value")
        }
    }

    /** docs/LOOK.md, "Colour": who goes from the phone app to the messages stays on one ground. */
    @Test
    fun theAppsStandOnOneGround() {
        // The music player has window colours of its own.
        for (mode in listOf(ThemeMode.Light, ThemeMode.Dark)) for ((app, themes) in everyTheme(mode) - "music") {
            val its = themes.current.palette
            val suite = kpuiThemes(mode).current.palette
            assertEquals(suite.window, its.window, "$app's window, $mode")
            assertEquals(suite.surface, its.surface, "$app's surface, $mode")
            assertEquals(suite.text, its.text, "$app's text, $mode")
            assertEquals(suite.danger, its.danger, "$app's red, $mode")
        }
        assertEquals(rgb(0xF4F4F2), kpuiThemes(ThemeMode.Light).current.palette.window)
        assertEquals(rgb(0x111111), kpuiThemes(ThemeMode.Dark).current.palette.window)
    }

    /** docs/DESIGN-STANDARDS.md, section 2: what is written straight on the page as well as on a card. */
    @Test
    fun theWordsOfEveryAppCanBeReadOnItsPageAndItsCards() {
        for (mode in listOf(ThemeMode.Light, ThemeMode.Dark)) for ((app, themes) in everyTheme(mode) - "music") {
            val its = themes.current.palette
            val pairs = listOf("text" to its.text, "muted" to its.textMuted, "accent" to its.accent, "danger" to its.danger).flatMap { (name, color) ->
                listOf("$name on the window" to contrast(color, its.window), "$name on a card" to contrast(color, its.surface))
            } + listOf("on the accent" to contrast(its.onAccent, its.accent), "on the danger" to contrast(its.onDanger, its.danger))
            for ((what, value) in pairs) assertTrue(value >= 4.5, "$app, $mode, $what: $value")
        }
    }

    /** What an app says for a few seconds looks the same in all of them. */
    @Test
    fun everyAppSaysWhatHappenedInTheSameBar() {
        for (mode in listOf(ThemeMode.Light, ThemeMode.Dark)) for ((app, themes) in everyTheme(mode) - "music") {
            val open = HeadlessWindow(390, 200, clock = VirtualClock()) { SaidOnce(themes) }
            try {
                val drawn = open.coloursIn(open.boundsOf("snackbar"))
                val ground = if (mode == ThemeMode.Dark) rgb(0x2C2C2C) else rgb(0x222222)
                assertEquals(ground.drawn, drawn.maxBy { it.value }.key, "$app's bar, $mode")
                assertTrue(KpuiGreen.Dark.drawn in drawn, "$app's \"Undo\", $mode")
            } finally {
                open.dispose()
            }
        }
    }

    private class SaidOnce(private val themes: Themes) : View() {
        override fun render(): Element = surface(themes) { snackbar("Moved to the trash", action = "Undo") }
    }

    @Test
    fun theHueOfAColourIsWhereTheSliderPutIt() {
        for (hue in 0 until 360 step 7) {
            val back = AppColor.ofHue(hue.toFloat()).hue
            val off = abs(back - hue).let { minOf(it, 360f - it) }
            assertTrue(off < 1f, "$hue came back as $back")
        }
        assertEquals(0f, AppColor.of(rgb(0x808080)).hue, "a grey has none")
    }

    @Test
    fun theLookIsKeptAndFollowsWhatChangesTheStore() {
        val store = SettingsStore.inMemory()
        AppLook.keepIn(store)
        AppLook.choose(red)
        AppLook.choose(AppShape.Leaf)
        // The next start reads it again.
        AppLook.keepIn(SettingsStore.inMemory(mapOf("shape" to store["shape"]!!, "color" to store["color"]!!)))
        assertEquals(AppShape.Leaf, AppLook.shape)
        assertEquals(red, AppLook.color)
        // Nonsense in the store is the look as designed, not a crash.
        AppLook.keepIn(SettingsStore.inMemory(mapOf("shape" to "Hexagon", "color" to "reddish")))
        assertFalse(AppLook.isChanged)
        // The first store is no longer the one that counts; the current one is followed.
        AppLook.keepIn(store)
        store["shape"] = AppShape.Pill.name
        assertEquals(AppShape.Pill, AppLook.shape)
        AppLook.reset()
        assertNull(store["shape"])
        assertNull(store["color"])
    }

    @Test
    fun aBubbleCanBeReadInEveryLook() {
        val colors = listOf("its own" to null) + AppColor.named + (0 until 360 step 30).map { "hue $it" to AppColor.ofHue(it.toFloat()) }
        for (mode in listOf(ThemeMode.Light, ThemeMode.Dark)) for (shape in listOf(AppShape.Drop, AppShape.Material)) for ((name, color) in colors) {
            AppLook.choose(shape)
            AppLook.choose(color)
            val theme = chatThemes(mode).current
            val chat = ChatColors.of(theme)
            val pairs = listOf(
                "words on the user's own" to contrast(theme.palette.text, chat.mine), "its time" to contrast(chat.mineMeta, chat.mine),
                "its quote" to contrast(theme.palette.text, chat.mineQuote), "a second button" to contrast(theme.palette.text, chat.quiet),
                "the others' time" to contrast(theme.palette.textMuted, theme.palette.surface),
            ) + (0 until 360 step 30).map { "a name at hue $it" to contrast(chat.name(it.toFloat()), theme.palette.surface) }
            for ((what, value) in pairs) assertTrue(value >= 4.5, "$mode, $shape, $name, $what: $value")
        }
    }

    @Test
    fun theMessengerKeepsItsLayoutInEveryShape() {
        val open = HeadlessWindow(390, 844, clock = VirtualClock()) { ChatView(ChatModel().apply { select("1") }, chatThemes(ThemeMode.Light)) }
        window = open
        open.renderPng()
        val bubble = open.boundsOf("6")
        val send = open.boundsOf("record")
        var before = open.renderPng()
        for (shape in AppShape.entries - AppShape.Drop) {
            AppLook.choose(shape)
            val now = open.renderPng()
            assertFalse(before.contentEquals(now), "$shape shows in the open chat")
            assertEquals(bubble, open.boundsOf("6"), "$shape")
            assertEquals(send, open.boundsOf("record"), "$shape")
            before = now
        }
    }

    @Test
    fun anOpenAppChangesWithTheChoice() {
        val open = HeadlessWindow(390, 800, clock = VirtualClock()) { CalculatorView(CalculatorModel(), calculatorThemes(ThemeMode.Light)) }
        window = open
        val before = open.renderPng()
        AppLook.choose(red)
        val coloured = open.renderPng()
        assertFalse(before.contentEquals(coloured), "the colour")
        AppLook.choose(AppShape.Square)
        val square = open.renderPng()
        assertFalse(coloured.contentEquals(square), "the shape")
        AppLook.reset()
        assertTrue(before.contentEquals(open.renderPng()), "and back to what it was")
    }

    private object Nobody : PlatformAsker {
        override suspend fun <A> ask(request: PlatformRequest<A>): A = request.fallback
        override suspend fun openSettings() {}
    }

    /** The look is every app's and has a card of its own, above the switches of single apps. */
    @Test
    fun theLookHasItsOwnCardAboveTheAppsSwitches() {
        val model = SettingsModel(SamplePhoneSettings(), Nobody)
        val open = HeadlessWindow(390, 4000, clock = VirtualClock()) { SettingsView(model, settingsThemes(ThemeMode.Light)) }
        window = open
        open.advance(1000); open.renderFrame()
        fun top(text: String) = open.find { it.text == text }.first().bounds.y
        val look = open.boundsOf("look")!!
        assertTrue(top("Appearance") < look.y && look.bottom < top("kpui apps"), "the look's row is between the two headings")
    }

    @Test
    fun theSettingsPickShapeAndColour() {
        val clock = VirtualClock()
        val model = SettingsModel(SamplePhoneSettings(), Nobody)
        val open = HeadlessWindow(390, 1100, clock = clock) { SettingsView(model, settingsThemes(ThemeMode.Light)) }
        window = open
        fun settle() { open.advance(1000); open.renderFrame() }
        model.query = "material"
        settle()
        open.click("look")
        settle()
        assertEquals(SettingsScreen.Look, model.nav.top)
        assertTrue(open.find { it.id?.toString()?.contains("look-reset") == true }.isEmpty(), "nothing to take back yet")

        for (shape in AppShape.entries) {
            open.click("shape-${shape.name}"); settle()
            assertEquals(shape, AppLook.shape)
        }
        for ((name, color) in AppColor.named) {
            open.click("color-$name"); settle()
            assertEquals(color, AppLook.color, name)
        }
        open.click("color-own"); settle()
        assertNull(AppLook.color)
        open.click("color-hue"); settle()
        assertTrue(abs(AppLook.color!!.hue - 180f) < 4f, "the middle of the hues: ${AppLook.color!!.hue}")

        // Android may drop the activity: the page is there again.
        val again = SettingsModel(SamplePhoneSettings(), Nobody)
        model.stateSaver().saveInto(again.stateSaver())
        assertEquals(SettingsScreen.Look, again.nav.top)
        open.click("look-reset"); settle()
        assertFalse(AppLook.isChanged)
        open.click("back"); settle()
        assertTrue(open.find { it.text == "Drop · Each app its own colour" }.isNotEmpty())
    }

    @Test
    fun theLaunchersSettingsLeadToTheSamePage() {
        val store = SettingsStore.inMemory()
        AppLook.keepIn(store)
        val model = LauncherModel(SampleCatalog(), LauncherClock { "09:41" to "Wednesday, 2 December" }, store = MemoryStore())
        val open = HeadlessWindow(390, 1100, clock = VirtualClock()) { LauncherView(model) }
        window = open
        fun settle() { open.advance(1000); open.renderFrame() }
        fun shown(id: String) = open.find { it.id?.toString()?.contains(id) == true }.isNotEmpty()
        model.wallpaperTone = WallpaperTone.Light
        assertTrue(model.darkSigns)
        model.openSettings(); settle()
        open.scrollSettingsTo("look-open")
        open.click("look-open"); settle()
        assertTrue(model.lookOpen)
        assertFalse(model.darkSigns, "the phone's clock can be read on the dark page")
        assertTrue(model.settingsOpen, "a page of the settings")
        open.click("shape-Leaf"); settle()
        open.click("color-Red"); settle()
        assertEquals(AppShape.Leaf, AppLook.shape)
        assertEquals("Leaf", store["shape"])
        assertEquals(red.dark, launcherThemes().current.palette.accent, "the launcher wears it too")

        open.window.back(); settle()
        assertFalse(model.lookOpen)
        assertTrue(model.settingsOpen, "back to where it was opened from")
        open.scrollSettingsTo("look-open")
        open.click("look-open"); settle()
        open.click("back"); settle()
        assertTrue(model.settingsOpen)

        // The home button leaves all of it.
        open.scrollSettingsTo("look-open")
        open.click("look-open"); settle()
        model.goHome(); settle()
        assertFalse(model.lookOpen || model.settingsOpen || model.editing)
        assertFalse(shown("launcher-look"))
    }

    @Test
    fun aScreenReaderReadsTheLaunchersPagePieceByPiece() {
        val model = LauncherModel(SampleCatalog(), LauncherClock { "09:41" to "Wednesday, 2 December" }, store = MemoryStore())
        val open = HeadlessWindow(390, 1100, clock = VirtualClock()) { LauncherView(model) }
        window = open
        model.openLook()
        open.advance(1000); open.renderFrame()
        val read = open.window.semantics().nodes.mapNotNull { it.label }
        for (name in listOf("Leaf", "Material 3", "Teal", "Hue")) assertTrue(name in read, "$name in $read")
    }

    private val leafRed = mapOf(AppLook.SHAPE to "Leaf", AppLook.COLOR to "d32f2f")

    @Test
    fun anAppReleasedAloneWearsWhatTheOthersSay() {
        val store = SettingsStore.inMemory()
        AppLook.keepIn(store)
        val followed = FollowedLook(store)
        assertTrue(followed.picksItself, "nobody has answered yet")
        followed.heard(leafRed)
        assertFalse(followed.picksItself)
        assertEquals(AppShape.Leaf, AppLook.shape)
        assertEquals(red, AppLook.color)
        // Taken back there, it is taken back here.
        followed.heard(mapOf(AppLook.SHAPE to "Leaf"))
        assertNull(AppLook.color)
        // The other app may be in the middle of its update.
        followed.heard(null)
        assertEquals(AppShape.Leaf, AppLook.shape)

        // The next start shows it before anybody was asked.
        AppLook.keepIn(SettingsStore.inMemory())
        assertFalse(AppLook.isChanged)
        AppLook.keepIn(store)
        assertEquals(AppShape.Leaf, AppLook.shape)
    }

    @Test
    fun theAppsReadTheLookOfTheDesktopsShell() {
        // Picked nothing there yet: the apps keep what was picked in them.
        assertNull(lookOfShell("mode=Dark\nscheme=Nord\nwallpaper=/a/shape=Leaf.png"))
        assertNull(lookOfShell(""))
        assertEquals(leafRed, lookOfShell("mode=Dark\nshape=Leaf\nappColor=#D32F2F\ndock=true"))
        // As designed is no entry, as in the apps' own store.
        assertEquals(emptyMap(), lookOfShell("shape=Drop\nappColor="))
        assertEquals(emptyMap(), lookOfShell("shape=Star\nappColor=#red"))
        for (shape in AppShape.entries) if (shape != AppShape.Drop) assertEquals(shape.name, lookOfShell("shape=$shape")!![AppLook.SHAPE])
    }

    @Test
    fun theSettingsSayThatTheAppsLookLikeTheDesktop() {
        val store = SettingsStore.inMemory()
        AppLook.keepIn(store)
        val shell = FollowedLook(store)
        val model = SettingsModel(SamplePhoneSettings(), Nobody)
        model.nav.push(SettingsScreen.Look)
        val open = HeadlessWindow(390, 1100, clock = VirtualClock()) { SettingsView(model, settingsThemes(ThemeMode.Light), shell) }
        window = open
        fun settle() { open.advance(1000); open.renderFrame() }
        fun shown(id: String) = open.find { it.id?.toString()?.endsWith(id) == true }.isNotEmpty()
        settle()
        assertTrue(shown("shape-Pill") && !shown("look-follows"), "the shell has nothing picked")
        shell.heard(leafRed); settle()
        assertEquals(AppShape.Leaf, AppLook.shape)
        assertFalse(shown("shape-Pill"))
        open.click("look-follows-switch"); settle()
        open.click("shape-Pill"); settle()
        shell.heard(mapOf(AppLook.SHAPE to "Square"))
        assertEquals(AppShape.Pill, AppLook.shape)
        model.release()
    }

    @Test
    fun anAppReleasedAloneMayHaveALookOfItsOwn() {
        val store = SettingsStore.inMemory()
        AppLook.keepIn(store)
        val followed = FollowedLook(store)
        var closed = false
        val open = HeadlessWindow(390, 1100, clock = VirtualClock()) { LookView(followed, settingsThemes(ThemeMode.Light)) { closed = true } }
        window = open
        fun settle() { open.advance(1000); open.renderFrame() }
        fun shown(id: String) = open.find { it.id?.toString()?.endsWith(id) == true }.isNotEmpty()
        settle()
        assertFalse(shown("look-follows"), "nobody to look like")
        open.click("shape-Pill"); settle()
        assertEquals(AppShape.Pill, AppLook.shape)

        // The launcher is installed: from now on the app looks like it, until the user says no.
        followed.heard(leafRed); settle()
        assertEquals(AppShape.Leaf, AppLook.shape)
        assertFalse(shown("shape-Pill"), "it is picked there")
        open.click("look-follows-switch"); settle()
        assertEquals(AppShape.Leaf, AppLook.shape, "it starts from what it wore")
        open.click("shape-Square"); settle()
        followed.heard(mapOf(AppLook.SHAPE to "Round"))
        assertEquals(AppShape.Square, AppLook.shape)
        assertFalse(FollowedLook(store).follows, "kept for the next start")

        open.click("look-follows"); settle()
        assertEquals(AppShape.Round, AppLook.shape)
        open.click("back")
        assertTrue(closed)
    }
}
