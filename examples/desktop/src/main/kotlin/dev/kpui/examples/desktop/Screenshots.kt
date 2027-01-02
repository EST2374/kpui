package dev.kpui.examples.desktop

import dev.kpui.*
import dev.kpui.desktop.HeadlessWindow
import dev.kpui.examples.apps.PlatformAsker
import dev.kpui.examples.apps.messages.MessagesModel
import dev.kpui.examples.apps.messages.MessagesView
import dev.kpui.examples.apps.gallery.GalleryModel
import dev.kpui.examples.apps.gallery.MediaItem
// The component gallery is GalleryView too.
import dev.kpui.examples.apps.gallery.GalleryView as PhotosView
import dev.kpui.examples.apps.gallery.SampleMedia
import dev.kpui.examples.apps.gallery.galleryThemes
import dev.kpui.examples.apps.messages.SampleMessages
import dev.kpui.examples.apps.messages.messagesThemes
import dev.kpui.examples.apps.chat.ChatFile
import dev.kpui.examples.apps.chat.ChatModel
import dev.kpui.examples.apps.chat.ChatPage
import dev.kpui.examples.apps.chat.ChatPicture
import dev.kpui.examples.apps.chat.ChatTab
import dev.kpui.examples.apps.chat.ChatView
import dev.kpui.examples.apps.chat.FacePicture
import dev.kpui.examples.apps.chat.FakeChatBackend
import dev.kpui.examples.apps.chat.chatThemes
import dev.kpui.examples.apps.launcher.AppJob
import dev.kpui.examples.apps.launcher.ClockAlign
import dev.kpui.examples.apps.launcher.ClockSize
import dev.kpui.examples.apps.launcher.DrawerOrder
import dev.kpui.examples.apps.launcher.GuideStep
import dev.kpui.examples.apps.launcher.CommandEvent
import dev.kpui.examples.apps.launcher.CommandRunner
import dev.kpui.examples.apps.launcher.LauncherClock
import dev.kpui.examples.apps.launcher.SearchBarPlace
import dev.kpui.examples.apps.launcher.LauncherModel
import dev.kpui.examples.apps.launcher.LauncherView
import dev.kpui.examples.apps.launcher.MemoryStore
import dev.kpui.examples.apps.launcher.LauncherApp
import dev.kpui.examples.apps.launcher.PinRequest
import dev.kpui.examples.apps.launcher.PinRequestView
import dev.kpui.examples.apps.launcher.SampleCatalog
import dev.kpui.examples.apps.launcher.SampleWidgets
import dev.kpui.examples.apps.launcher.WallpaperTone
import dev.kpui.examples.apps.launcher.launcherSkins
import dev.kpui.examples.apps.SampleDates
import dev.kpui.examples.apps.contacts.Contact
import dev.kpui.examples.apps.contacts.ContactSource
import dev.kpui.examples.apps.contacts.PhoneNumber
import dev.kpui.examples.apps.contacts.SampleContacts
import dev.kpui.examples.apps.phone.AudioRoute
import dev.kpui.examples.apps.phone.AudioRouteKind
import dev.kpui.examples.apps.phone.CallModel
import dev.kpui.examples.apps.phone.CallParty
import dev.kpui.examples.apps.phone.CallPhase
import dev.kpui.examples.apps.phone.CallView
import dev.kpui.examples.apps.phone.SampleCallControl
import dev.kpui.examples.apps.phone.PhoneModel
import dev.kpui.examples.apps.phone.PhoneTab
import dev.kpui.examples.apps.phone.PhoneView
import dev.kpui.examples.apps.phone.phoneSkins
import dev.kpui.examples.apps.phone.phoneThemes
import dev.kpui.examples.apps.toolbox.AppIcon
import dev.kpui.examples.apps.toolbox.AppIconLayer
import dev.kpui.examples.apps.toolbox.ToolboxIcons
import dev.kpui.examples.apps.toolbox.appIcon
import dev.kpui.examples.gallery.GalleryView
import kotlinx.coroutines.flow.flowOf
import java.awt.Rectangle
import java.awt.RenderingHints
import java.awt.TexturePaint
import java.awt.geom.RoundRectangle2D
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import java.io.File
import javax.imageio.ImageIO

/**
 * Renders the gallery and the example apps off-screen. Run it with `./gradlew :examples:desktop:screenshots` to see
 * what a change looks like without opening a window, in light and dark and at phone width.
 */
fun main(args: Array<String>) {
    val directory = File(args.firstOrNull() ?: "screenshots")
    val only = System.getProperty("kpui.shots").orEmpty()

    fun shot(
        name: String,
        width: Int,
        height: Int,
        mode: ThemeMode,
        view: (ThemeMode) -> View = { GalleryView() },
        interact: (HeadlessWindow) -> Unit = {},
    ) {
        // `-Pshots=top-` renders only the shots whose names begin so.
        if (!name.startsWith(only)) return
        // The "top-" shots are of a phone with a status bar, scrolled down a little, and the
        // "foot-" ones of the same phone, for the bar at the foot.
        val top = name.startsWith("top-") || name.startsWith("foot-")
        // The camera's picture goes on behind the bars of the phone.
        val bars = top || name.startsWith("camera")
        if (bars) SystemAppearance.safeArea = Edges(36f, 0f, 48f, 0f)
        // Each shot runs on a clock of its own, which moves only when the shot says so: what the
        // apps' models wait for comes out the same every run.
        val window = HeadlessWindow(width, height, scale = 2f, clock = VirtualClock()) { view(mode) }
        // Every shot has themes of its own: the gallery's are the window's, the apps bring
        // theirs and take the mode from `view`.
        window.window.themes = Themes(mode = mode)
        window.renderPng()
        interact(window)
        if (top) {
            // The scroll aims at what was painted last, which may be the page before this one.
            window.advance(500)
            window.renderPng()
            window.window.scroll(width / 2f, height * 0.6f, 0f, 260f)
            window.advance(500)
            window.renderPng()
        }
        val file = File(directory, "$name.png")
        window.screenshot(file)
        window.dispose()
        if (bars) SystemAppearance.safeArea = Edges.Zero
        println("wrote ${file.absolutePath}")
    }

    shot("gallery-light", 1100, 760, ThemeMode.Light)
    shot("gallery-dark", 1100, 760, ThemeMode.Dark)
    shot("gallery-phone", 390, 800, ThemeMode.Light)
    shot("gallery-pills", 1100, 760, ThemeMode.Light) { window ->
        // The theme card's switch: every button, field and chip of the gallery turns round.
        window.click("pills")
    }
    shot("gallery-text", 1100, 760, ThemeMode.Light) { window ->
        // The last card is below what fits: scroll the page to its end.
        window.window.scroll(550f, 400f, 0f, 2000f)
    }
    // The gallery as an interface in Arabic or Hebrew would lay it out: every box mirrored.
    shot("gallery-rtl", 1100, 760, ThemeMode.Light, view = { RightToLeft(GalleryView()) })
    shot("gallery-selection", 1100, 760, ThemeMode.Light) { window ->
        // Text in two directions in the name field, and six steps to the right on screen from
        // its start with Shift held: through "abc ", into the Hebrew word at its left end and two
        // letters on. That selects the first six characters of the text, "abc " and the two
        // letters at the right end of the word: two highlights, with the caret between them.
        window.clickText("Your name")
        window.window.textInput("abc שלום def")
        window.window.keyDown(Keys.Home)
        repeat(6) { window.window.keyDown(Keys.Right, Modifiers(shift = true)) }
    }
    shot("gallery-textarea", 1100, 760, ThemeMode.Light) { window ->
        // Three paragraphs in the notes, the middle one long enough to wrap, then a selection
        // from the middle of the first line down two lines on screen: across a line break and
        // into the wrapped paragraph's second line.
        window.clickText("Notes, as many lines as you like")
        window.window.textInput("Shopping list")
        window.window.keyDown(Keys.Enter)
        window.window.textInput("Milk, bread, apples, coffee beans and something for the weekend")
        window.window.keyDown(Keys.Enter)
        window.window.textInput("Call the plumber")
        window.window.keyDown(Keys.Home, Modifiers(control = true))
        repeat(4) { window.window.keyDown(Keys.Right) }
        repeat(2) { window.window.keyDown(Keys.Down, Modifiers(shift = true)) }
    }
    shot("gallery-composition", 1100, 760, ThemeMode.Light) { window ->
        // An input method composing in the name field, after text that was committed: the
        // composition underlined, with the input method's caret after its second character.
        window.clickText("Your name")
        window.window.textInput("東京で")
        window.window.setComposition("にほんご", cursor = 2)
    }
    shot("gallery-interaction", 1100, 760, ThemeMode.Light) { window ->
        // Tab to the first control, activate it twice, then leave the pointer over a button.
        window.window.keyDown(Keys.Tab)
        window.window.keyDown(Keys.Enter)
        window.window.keyDown(Keys.Enter)
        window.advance(300)
    }

    shot("gallery-inspector", 1100, 760, ThemeMode.Light) { window ->
        // The inspector (ToggleInspector, roadmap D5) after the counter went up once, with the
        // pointer on the button that did it: the view that rendered, and the button's box.
        window.window.inspecting = true
        window.clickText("+")
        window.hoverText("+")
        window.renderPng()
    }

    overlayShots(::shot)
    appShots(::shot)
    launcherShots(::shot)
}

/** [inner] in a box that runs from the right, as `textDirection(TextDirection.Rtl)` at a root does. */
private class RightToLeft(private val inner: View) : View() {
    override fun render(): Element = div {
        textDirection(TextDirection.Rtl); sizeFull()
        child(inner)
    }
}

/** What `df -h` says on a phone. */
private fun sampleOutput() = flowOf(
    CommandEvent.Output("Filesystem       Size  Used Avail Use%\ntmpfs            3.6G  2.1M  3.6G   1%\n/dev/block/dm-9  1.1G  1.1G     0 100%\n/dev/fuse        226G   97G  129G  43%\n"),
    CommandEvent.Ended(0),
)

/**
 * The launcher on a phone: its home screen, the drawer, a search, an app's menu after a long
 * press, the edit mode, an app being dragged and folders. Its clock is fixed, so the shots do not change
 * with the time they are taken.
 */
private fun launcherShots(shot: Shot) {
    fun launcher(
        name: String,
        width: Int = 390,
        layout: String? = null,
        height: Int = 800,
        catalog: SampleCatalog = SampleCatalog(),
        guide: Boolean = false,
        runner: CommandRunner? = null,
        skin: String = "kpui",
        mode: ThemeMode = ThemeMode.Dark,
        interact: (HeadlessWindow, LauncherModel) -> Unit = { _, _ -> },
    ) {
        // Its own look is always dark; a skin goes by the system.
        SystemAppearance.isDark = mode == ThemeMode.Dark && skin != "kpui"
        val skins = launcherSkins().also { host -> host.choose(host.skins.first { it.name == skin }) }
        val model = LauncherModel(
            catalog, LauncherClock { "09:41" to "Wednesday, 2 December" }, store = MemoryStore(layout), guideNewUsers = guide, commandRunner = runner,
        )
        shot(name, width, height, mode, { LauncherView(model, skins = skins) }) { window ->
            if (name == "launcher-skins" || name.startsWith("launcher-skin-adjust")) skins.open()
            if (name.startsWith("launcher-skin-adjust")) skins.adjust()
            interact(window, model)
            window.renderPng()
        }
        SystemAppearance.isDark = false
    }
    launcher("launcher-home")
    launcher("launcher-home-light") { _, model -> model.wallpaperTone = WallpaperTone.Light }
    launcher("launcher-drawer") { window, model ->
        model.openDrawer()
        window.advance(600)
    }
    // The apps of a work profile, in a tab of their own.
    launcher("launcher-drawer-work", catalog = SampleCatalog().apply { workLabels = listOf("Mail", "Calendar", "Contacts", "Files", "Notes", "Browser") }) { window, model ->
        model.openDrawer()
        model.showWork(true)
        window.advance(600)
    }
    launcher("launcher-search") { window, model ->
        model.openDrawer()
        window.advance(600)
        window.renderPng()
        window.clickText("Search apps")
        window.window.textInput("ca")
    }
    // A command in the search, with what it wrote and two that were kept, and what the phone is like.
    val kept = "kpui-launcher 3\ndock\nset commands on\ncmd uptime\ncmd ping%20-c%203%20kpui.dev\n"
    for ((name, typed) in listOf("launcher-commands" to "> df -h", "launcher-commands-kept" to ">", "launcher-device-values" to "wifi")) {
        launcher(name, layout = kept, runner = { sampleOutput() }) { window, model ->
            model.openDrawer()
            window.advance(600)
            window.renderPng()
            window.clickText("Search apps")
            window.window.textInput(typed)
            window.renderPng()
            if (typed != "wifi") window.window.keyDown("enter")
            window.advance(200)
        }
    }
    launcher("launcher-menu") { window, model ->
        model.openDrawer()
        window.advance(600)
        window.renderPng()
        // A finger resting on "Maps".
        val maps = window.window.boundsOf("sample.maps")
        window.window.touchDown(0, maps.x + maps.width / 2, maps.y + 20f, window.timeNanos / 1_000_000)
        window.advance(600)
        // The window's long press fires before a frame.
        window.renderPng()
    }
    launcher("launcher-shortcuts") { window, model ->
        model.openDrawer()
        window.advance(600)
        window.renderPng()
        // A finger resting on "Messages", whose shortcuts come first in its menu.
        val messages = window.window.boundsOf("sample.messages")
        window.window.touchDown(0, messages.x + messages.width / 2, messages.y + 20f, window.timeNanos / 1_000_000)
        window.advance(600)
        window.renderPng()
    }
    // A phone on its side: the page's rows in two halves beside each other, the dock at the side.
    launcher("launcher-landscape", width = 844, height = 390)
    launcher("launcher-landscape-drawer", width = 844, height = 390) { window, model ->
        model.openDrawer()
        window.advance(600)
    }
    launcher("launcher-drawer-wide", width = 1100) { window, model ->
        model.openDrawer()
        window.advance(600)
    }
    // The search at the bottom, as the settings offer, and badges on the icons.
    launcher("launcher-drawer-bottom") { window, model ->
        model.changeSettings { it.copy(searchBar = SearchBarPlace.Bottom) }
        model.badges = mapOf("sample.messages" to 4, "sample.mail" to 12)
        model.openDrawer()
        window.advance(600)
    }
    launcher("launcher-badges") { _, model ->
        model.badges = mapOf("sample.messages" to 4, "sample.mail" to 12, "sample.phone" to 1)
    }
    // The settings over the edit mode, with the clock centred and large.
    // The first start's guide: over the home screen, over the drawer it explains, on its side,
    // and with what only the user can allow.
    for ((name, step) in listOf("launcher-guide" to 0, "launcher-guide-menu" to 2, "launcher-guide-edit" to 3, "launcher-guide-more" to 4)) {
        launcher(name, guide = true) { window, model ->
            repeat(step) { model.guide.next() }
            window.advance(900)
        }
    }
    launcher("launcher-guide-landscape", width = 844, height = 390, guide = true) { window, model ->
        model.guide.next()
        window.advance(900)
    }
    launcher("launcher-guide-drawer", guide = true) { window, model ->
        model.guide.next()
        window.renderPng()
        model.openDrawer()
        window.advance(900)
    }
    val asking = SampleCatalog().apply { homeApp = false; notificationAccess = false }
    launcher("launcher-guide-allow", catalog = asking, guide = true) { window, model ->
        while (model.guide.step != GuideStep.Finish) model.guide.next()
        window.advance(900)
    }
    // Which app does what: kpui's beside the phone's own, from the guide and from the settings.
    val both = suiteIcons()
    fun suite() = SampleCatalog(suite = true).apply { icons = both }
    fun LauncherModel.someByKpui() {
        choices.look()
        for (job in listOf(AppJob.Clock, AppJob.Calendar, AppJob.Maps, AppJob.Notes)) choices.kpui(job)?.let { choices.choose(job, it) }
    }
    val atHome = "kpui-launcher 2\ndock sample.phone sample.messages sample.browser sample.camera sample.music\n" +
        "page - - - - - - - - sample.mail sample.calendar sample.maps sample.notes sample.weather sample.gallery sample.clock sample.settings\n" +
        AppJob.entries.filter { it.role == null && it != AppJob.Keyboard }
            .joinToString("") { "app ${it.name} sample.${if (it == AppJob.Photos) "gallery" else it.name.lowercase()}\n" }
    launcher("launcher-guide-apps", catalog = suite(), guide = true) { window, model ->
        while (model.guide.step != GuideStep.Apps) model.guide.next()
        window.advance(900)
    }
    launcher("launcher-choices-home-before", catalog = suite(), layout = atHome)
    launcher("launcher-choices-home-after", catalog = suite(), layout = atHome) { _, model -> model.someByKpui() }
    launcher("launcher-choices", catalog = suite(), layout = atHome) { window, model ->
        model.someByKpui()
        model.showChoices()
        window.advance(600)
    }
    launcher("launcher-choices-landscape", width = 844, height = 390, catalog = suite(), layout = atHome) { window, model ->
        model.showChoices()
        window.advance(600)
    }
    launcher("launcher-choices-list", catalog = suite(), layout = atHome) { window, model ->
        model.showChoices()
        window.advance(600)
        window.click("job-${AppJob.Messages.name}")
        window.advance(900)
    }
    launcher("launcher-settings") { window, model ->
        model.changeSettings { it.copy(clockAlign = ClockAlign.Center, clockSize = ClockSize.Large) }
        model.openSettings()
        window.advance(600)
    }
    // Who gets a search of the web, chosen from a list.
    launcher("launcher-settings-search-engine") { window, model ->
        model.openSettings()
        window.advance(600)
        window.renderPng()
        window.window.scroll(195f, 500f, 0f, 300f)
        window.renderPng()
        window.window.click("search-engine")
        window.advance(600)
    }
    // Its lower groups, scrolled to.
    launcher("launcher-settings-more") { window, model ->
        model.openSettings()
        window.advance(600)
        window.renderPng()
        window.window.scroll(195f, 500f, 0f, 2000f)
        window.advance(100)
    }
    // The apps that the drawer leaves out, two of them picked.
    launcher("launcher-hidden-apps") { window, model ->
        model.setHidden("sample.browser", true)
        model.setHidden("sample.files", true)
        model.openHiddenApps()
        window.advance(600)
    }
    // The page of one app, from its menu, with another name for it.
    launcher("launcher-name-and-icon") { window, model ->
        model.renameApp("sample.maps", "Atlas")
        model.openAppLook(model.apps.first { it.id == "sample.maps" })
        window.advance(600)
    }
    // On a phone with a status bar, scrolled: the cards run on under the title.
    launcher("top-launcher-settings") { window, model ->
        model.openSettings()
        window.advance(600)
    }
    launcher("top-launcher-hidden-apps") { window, model ->
        model.openHiddenApps()
        window.advance(600)
    }
    // On its side the cards keep to the middle, and scroll under the title.
    launcher("launcher-settings-landscape", width = 844, height = 390) { window, model ->
        model.openSettings()
        window.advance(600)
    }
    // The page for the shape and the colour of all apps, opened from those settings.
    launcher("launcher-look") { window, model ->
        model.openLook()
        window.advance(600)
    }
    // A finger resting on a free place of the home screen starts the edit mode.
    launcher("launcher-edit") { window, _ ->
        window.window.touchDown(0, 300f, 440f, window.timeNanos / 1_000_000)
        window.advance(600)
        window.renderPng()
        window.window.touchUp(0, 300f, 440f, window.timeNanos / 1_000_000)
    }
    // "Remove page" asks first, saying what goes with the page.
    launcher("launcher-remove-page") { window, model ->
        model.startEditing()
        window.renderPng()
        window.window.click("edit.remove-page")
        window.advance(600)
    }
    // The clock lifted in the edit mode and carried down the page, where two rows are free.
    val fourApps = "kpui-launcher 2\ndock sample.phone sample.messages sample.browser\n" +
        "page - - - - - - - - sample.mail sample.calendar sample.maps sample.notes\n"
    launcher("launcher-widget-drag", layout = fourApps) { window, model ->
        model.startEditing()
        window.renderPng()
        val clock = window.window.boundsOf("clock")
        val x = clock.x + clock.width / 2
        val y = clock.y + clock.height / 2
        window.window.mouseDown(x, y, touch = true)
        window.window.mouseMove(x, y + 20f)
        window.renderPng()
        val slot = window.window.boundsOf("cell-0-17")
        window.window.mouseMove(slot.x + slot.width / 2, slot.y + slot.height / 2)
    }
    // The clock carried onto rows that hold apps: they move aside into the rows it left.
    val eightApps = "kpui-launcher 2\ndock sample.phone sample.messages sample.browser\n" +
        "page - - - - - - - - sample.mail sample.calendar sample.maps sample.notes" +
        " sample.camera sample.music sample.clock sample.terminal\n"
    launcher("launcher-widget-shove", layout = eightApps) { window, model ->
        model.startEditing()
        window.renderPng()
        val clock = window.window.boundsOf("clock")
        val x = clock.x + clock.width / 2
        val y = clock.y + clock.height / 2
        window.window.mouseDown(x, y, touch = true)
        window.window.mouseMove(x, y + 20f)
        window.renderPng()
        val slot = window.window.boundsOf("cell-0-17")
        window.window.mouseMove(slot.x + slot.width / 2, slot.y + slot.height / 2)
    }
    // Widgets added from the picker below the apps (the sample ones kpui draws; Android shows
    // apps' widgets in the same cells), and the picker itself over the edit mode.
    val clockOnly = "kpui-launcher 2\ndock sample.phone sample.messages sample.browser\n" +
        "page" + " -".repeat(LauncherModel.PAGE_SIZE) + "\n"
    launcher("launcher-widgets", layout = clockOnly) { window, model ->
        for (provider in SampleWidgets().providers().filter { it.cols == LauncherModel.COLUMNS }) model.pickWidget(provider)
        window.advance(600)
    }
    // A widget half the page wide, in the middle, with apps beside it; and in the edit mode.
    val narrow = "kpui-launcher 2\ndock sample.phone sample.messages sample.browser\n" +
        "page" + " -".repeat(8) + " sample.mail - - sample.calendar sample.maps - - sample.notes" +
        " sample.camera sample.music sample.clock sample.terminal\n" +
        "widgets clock:0:0 sample-SmallWeather-1:0:2:2:1:2\n"
    launcher("launcher-widget-narrow", layout = narrow) { window, _ ->
        window.advance(600)
    }
    // The same widget pulled by its handle a row further down, over an app, which makes room.
    launcher("launcher-widget-resize", layout = narrow.replace(" sample.camera sample.music", " - sample.music").replace(" sample.terminal", " -")) { window, model ->
        model.startEditing()
        window.advance(600)
        window.renderPng()
        val handle = window.window.boundsOf("resize-bottom-sample-SmallWeather-1")
        val row = window.window.boundsOf("widget-sample-SmallWeather-1").height / 2
        val x = handle.x + handle.width / 2
        val y = handle.y + handle.height / 2
        window.window.mouseDown(x, y, touch = true)
        window.window.mouseMove(x, y + 20f)
        window.renderPng()
        window.window.mouseMove(x, y + row)
        window.renderPng()
        window.advance(400)
    }
    launcher("launcher-widget-narrow-edit", layout = narrow) { window, model ->
        model.startEditing()
        window.advance(600)
    }
    launcher("launcher-widget-picker") { window, model ->
        model.startEditing()
        model.openWidgetPicker()
        window.advance(600)
    }
    // "Maps" lifted after a long press and carried to the next row, beside an icon there, where
    // the apps make room once it rests; and in the middle of an icon, to make a folder.
    fun liftMaps(window: HeadlessWindow) {
        val maps = window.window.boundsOf("sample.maps")
        val x = maps.x + maps.width / 2
        val y = maps.y + 20f
        window.window.touchDown(0, x, y, window.timeNanos / 1_000_000)
        window.advance(600)
        window.renderPng()
        window.window.touchMove(0, x + 20f, y + 20f, window.timeNanos / 1_000_000)
        window.renderPng()
    }
    launcher("launcher-drag") { window, _ ->
        liftMaps(window)
        val slot = window.window.boundsOf("cell-0-13")
        window.window.touchMove(0, slot.x + 6f, slot.y + slot.height / 2, window.timeNanos / 1_000_000)
        window.renderPng()
        window.advance(350)
    }
    // The drawer in the user's order: Terminal lifted and carried to the first cell, the apps
    // making room, the bar at the top that carries it onto the home screen instead.
    launcher("launcher-drawer-arrange") { window, model ->
        model.changeSettings { it.copy(drawerOrder = DrawerOrder.Custom) }
        model.openDrawer()
        window.advance(600)
        window.renderPng()
        // A finger, so that the window times the long press that lifts the app (I4).
        val app = window.window.boundsOf("sample.terminal")
        val x = app.x + app.width / 2
        val y = app.y + app.height / 2
        window.window.touchDown(0, x, y, window.timeNanos / 1_000_000)
        window.advance(600)
        window.renderPng()
        window.window.touchMove(0, x + 20f, y + 20f, window.timeNanos / 1_000_000)
        window.renderPng()
        val first = window.window.boundsOf("drawer-cell-0-sample.browser")
        window.window.touchMove(0, first.x + 6f, first.y + first.height / 2, window.timeNanos / 1_000_000)
        window.renderPng()
        window.advance(350)
    }
    launcher("launcher-folder-onto") { window, _ ->
        liftMaps(window)
        val slot = window.window.boundsOf("cell-0-13")
        window.window.touchMove(0, slot.x + slot.width / 2, slot.y + slot.height / 2, window.timeNanos / 1_000_000)
    }
    // A folder on the home screen, and the same folder opened, with a badge from one of its apps.
    val withFolder = "kpui-launcher 2\ndock sample.phone sample.messages sample.browser sample.camera sample.music\n" +
        "page - - - - - - - - sample.mail folder:1 sample.maps sample.notes\n" +
        "folder folder:1 n:Day%20to%20day sample.calendar sample.weather sample.gallery sample.clock sample.settings\n"
    launcher("launcher-folder", layout = withFolder) { _, model ->
        model.badges = mapOf("sample.calendar" to 2, "sample.weather" to 1)
    }
    launcher("launcher-folder-open", layout = withFolder) { _, model ->
        model.openFolder("folder:1")
    }
    // The same in the skins that come with it (docs/SKINS.md).
    for (skin in listOf("Paper", "Rail", "Mono")) {
        val shot = "launcher-skin-${skin.lowercase()}"
        launcher(shot, skin = skin, mode = ThemeMode.Light)
        launcher("$shot-dark", skin = skin) { _, model -> model.badges = mapOf("sample.mail" to 12, "sample.phone" to 3) }
        launcher("$shot-light-wallpaper", skin = skin, mode = ThemeMode.Light) { _, model -> model.wallpaperTone = WallpaperTone.Light }
        launcher("$shot-edit", skin = skin, mode = ThemeMode.Light) { _, model -> model.startEditing() }
        launcher("$shot-drawer", skin = skin, mode = ThemeMode.Light) { window, model -> model.openDrawer(); window.advance(600) }
        launcher("$shot-search", skin = skin, mode = ThemeMode.Light) { window, model -> model.openDrawer(); model.search("ma"); window.advance(600) }
        launcher("$shot-landscape", 844, height = 390, skin = skin, mode = ThemeMode.Light)
        launcher("$shot-landscape-drawer", 844, height = 390, skin = skin, mode = ThemeMode.Light) { window, model -> model.openDrawer(); window.advance(600) }
        launcher("$shot-folder", layout = withFolder, skin = skin, mode = ThemeMode.Light) { window, model -> model.openFolder("folder:1"); window.advance(600) }
        launcher("$shot-remove", skin = skin, mode = ThemeMode.Light) { window, model -> model.startEditing(); window.renderPng(); window.window.click("edit.remove-page"); window.advance(600) }
    }
    launcher("launcher-skins", mode = ThemeMode.Light)
    launcher("launcher-skin-adjust", skin = "Rail", mode = ThemeMode.Light)
    launcher("launcher-skin-adjust-landscape", 844, height = 390, skin = "Rail", mode = ThemeMode.Light)
    // A folder of 21 apps: its panel is as large as one of sixteen, with a mark for the scrolling.
    val many = SampleCatalog().apps().map { it.id }.filter { it != "sample.mail" }.take(21)
    val withManyApps = "kpui-launcher 2\ndock sample.phone sample.messages sample.browser\n" +
        "page - - - - - - - - sample.mail folder:1\n" +
        "folder folder:1 n:Kpui%20Suite " + many.joinToString(" ") + "\n"
    // Folders in the drawer, in the user's order.
    val drawerFolders = "kpui-launcher 2\ndock sample.phone sample.messages sample.browser sample.camera sample.music\n" +
        "set drawer-order custom\ndrawer sample.mail drawer-folder:1 sample.maps drawer-folder:2\n" +
        "drawer-folder drawer-folder:1 n:Day%20to%20day sample.calendar sample.weather sample.clock\n" +
        "drawer-folder drawer-folder:2 n:Tools sample.calculator sample.terminal sample.files sample.recorder sample.translate\n"
    launcher("launcher-drawer-folders", layout = drawerFolders) { window, model ->
        model.badges = mapOf("sample.calendar" to 2, "sample.weather" to 1)
        model.openDrawer()
        window.advance(600)
    }
    launcher("launcher-folder-many", layout = withManyApps) { window, model ->
        model.openFolder("folder:1")
        window.renderPng()
        val apps = window.window.boundsOf("folder-apps")
        window.window.scroll(apps.center.x, apps.center.y, 0f, 60f)
    }
    // A web app that Chrome pinned, on the first free cell, and the question before it.
    launcher("launcher-pinned", catalog = SampleCatalog().apply { pin("Plant quiz") }) { _, model ->
        model.refreshPins()
    }
    val request = PinRequest(LauncherApp(LauncherModel.PIN + "new", "Plant quiz", 140f), "Chrome")
    shot("launcher-pin-request", 390, 800, ThemeMode.Dark, { PinRequestView(request) {} }) { window -> window.renderPng() }
}

/**
 * The gallery's Overlays and Commands cards, at its end: a menu, a dialog, a tooltip, a sheet, a
 * menu bar and the command palette, opened.
 */
private fun overlayShots(shot: Shot) {
    fun atEnd(window: HeadlessWindow) {
        window.window.scroll(window.width / 2f, 400f, 0f, 4000f)
        window.renderPng()
    }
    val menu: (HeadlessWindow) -> Unit = { window ->
        // Opened with the pointer, which then rests on the second entry.
        atEnd(window)
        window.clickText("Menu")
        window.hoverText("Duplicate")
        window.renderPng()
    }
    shot("gallery-menu", 1100, 760, ThemeMode.Light, { GalleryView() }, menu)
    shot("gallery-menu-dark", 1100, 760, ThemeMode.Dark, { GalleryView() }, menu)
    val submenu: (HeadlessWindow) -> Unit = { window ->
        // The pointer rested on "Move to", went on into its submenu and rests on "Older",
        // whose own submenu opened in turn.
        atEnd(window)
        window.clickText("Menu")
        window.hoverText("Move to")
        window.advance(300)
        window.renderPng()
        window.hoverText("Older")
        window.advance(300)
        window.renderPng()
    }
    shot("gallery-submenu", 1100, 760, ThemeMode.Light, { GalleryView() }, submenu)
    shot("gallery-submenu-dark", 1100, 760, ThemeMode.Dark, { GalleryView() }, submenu)
    shot("gallery-dialog", 1100, 760, ThemeMode.Light, { GalleryView() }) { window ->
        atEnd(window)
        window.clickText("Dialog")
        window.renderPng()
    }
    shot("gallery-tooltip", 1100, 760, ThemeMode.Light, { GalleryView() }) { window ->
        atEnd(window)
        window.hoverText("Hover me")
        window.renderPng()
        window.advance(600)
        window.renderPng()
    }
    // Popups come in and go out with motion (roadmap I3b). A thousand times slower than it
    // is, a quarter of the way in stands still long enough for a picture: the menu faint and
    // a little above its place, the dialog and its scrim faint and a little below it.
    fun slowly(window: HeadlessWindow) {
        window.window.themes = Themes(light = Theme.light().copy(motion = Motion().scaled(1000f)), mode = ThemeMode.Light)
        window.renderPng()
    }
    shot("gallery-menu-entering", 1100, 760, ThemeMode.Light, { GalleryView() }) { window ->
        slowly(window)
        atEnd(window)
        window.clickText("Menu")
        window.advance(37_500)
    }
    shot("gallery-dialog-entering", 1100, 760, ThemeMode.Light, { GalleryView() }) { window ->
        slowly(window)
        atEnd(window)
        window.clickText("Dialog")
        window.advance(50_000)
    }
    // The dialog a third of its way out, after Escape: still painted, nothing of it to press.
    shot("gallery-dialog-leaving", 1100, 760, ThemeMode.Light, { GalleryView() }) { window ->
        atEnd(window)
        window.clickText("Dialog")
        window.renderPng()
        slowly(window)
        window.window.keyDown(Keys.Escape)
        window.advance(100_000)
    }
    val sheet: (HeadlessWindow) -> Unit = { window ->
        atEnd(window)
        window.clickText("Sheet")
        window.renderPng()
    }
    // A finger's selection in the name field (roadmap I5): a tap focuses it, then a long press
    // on the second word selects it, with both handles and the toolbar.
    fun longPressed(window: HeadlessWindow) {
        val field = window.window.find { it.text == "Your name" }.single().bounds
        val w = window.window
        w.touchDown(0, field.x + 4f, field.center.y, 0)
        w.touchUp(0, field.x + 4f, field.center.y, 50)
        window.renderPng()
        w.textInput("Ada Lovelace")
        window.renderPng()
        val word = w.find { it.text == "Ada Lovelace" }.single().bounds
        val x = word.right - 20f
        w.touchDown(0, x, word.center.y, 1000)
        window.advance(500)
        window.renderPng()
        w.touchUp(0, x, word.center.y, 1500)
        window.renderPng()
    }
    shot("gallery-touch-selection-phone", 390, 800, ThemeMode.Light, { GalleryView() }, ::longPressed)
    shot("gallery-touch-selection-phone-dark", 390, 800, ThemeMode.Dark, { GalleryView() }, ::longPressed)
    shot("gallery-selectable-text-phone", 390, 800, ThemeMode.Light, { GalleryView() }) { window ->
        // A long press on text that only shows: the word, its handles and a toolbar to copy.
        val w = window.window
        val line = window.boundsOf("parcel")
        val x = line.x + 60f
        w.touchDown(0, x, line.y + 8f, 0)
        window.advance(500)
        // The long press fires when the window draws after its time.
        window.renderPng()
        w.touchUp(0, x, line.y + 8f, 500)
        window.renderPng()
    }
    shot("gallery-touch-magnifier-phone", 390, 800, ThemeMode.Light, { GalleryView() }) { window ->
        // The start handle dragged two letters to the left: the magnifier shows the text there.
        longPressed(window)
        val handle = window.boundsOf("selectionStart")
        val w = window.window
        w.touchDown(0, handle.center.x, handle.center.y, 3000)
        w.touchMove(0, handle.center.x - 20f, handle.center.y, 3020)
        w.touchMove(0, handle.center.x - 26f, handle.center.y, 3040)
        window.renderPng()
    }
    shot("gallery-sheet-phone", 390, 800, ThemeMode.Light, { GalleryView() }, sheet)
    shot("gallery-sheet-phone-dark", 390, 800, ThemeMode.Dark, { GalleryView() }, sheet)

    // The Commands card: its menu bar and the command palette, for the notes list, which has focus.
    val menuBar: (HeadlessWindow) -> Unit = { window ->
        atEnd(window)
        window.clickText("Groceries")
        window.clickText("File")
        window.hoverText("Duplicate note")
        window.renderPng()
    }
    shot("gallery-menubar", 1100, 760, ThemeMode.Light, { GalleryView() }, menuBar)
    shot("gallery-menubar-dark", 1100, 760, ThemeMode.Dark, { GalleryView() }, menuBar)
    val palette: (HeadlessWindow) -> Unit = { window ->
        atEnd(window)
        window.clickText("Groceries")
        window.window.keyDown("p", Modifiers(control = true, shift = true))
        window.renderPng()
        window.window.textInput("n")
        window.renderPng()
    }
    shot("gallery-palette", 1100, 760, ThemeMode.Light, { GalleryView() }, palette)
    shot("gallery-palette-phone-dark", 390, 800, ThemeMode.Dark, { GalleryView() }, palette)
}

private typealias Shot = (String, Int, Int, ThemeMode, (ThemeMode) -> View, (HeadlessWindow) -> Unit) -> Unit

/**
 * The chat and the other apps. Their models wait with `delay`, so on the shot's clock a shot
 * shows the same moment every run. Each brings its own themes, in the shot's mode.
 */
private fun appShots(shot: Shot) {
    shot("chat-light", 1200, 780, ThemeMode.Light, { ChatView(ChatModel(), chatThemes(it)) }) {}
    shot("chat-dark", 1200, 780, ThemeMode.Dark, { ChatView(ChatModel(), chatThemes(it)) }) {}
    val sent = ChatModel()
    shot("chat-typing", 1200, 780, ThemeMode.Light, { ChatView(sent, chatThemes(it)) }) { window ->
        // Into the composer at the bottom of the conversation, a message, Enter, and a second
        // and a half: the other side has read it and is typing.
        window.clickText("Message")
        window.window.textInput("Is that the one by the lake?")
        window.window.keyDown(Keys.Enter)
        window.advance(1_500)
        window.renderPng()
    }
    shot("chat-phone", 390, 800, ThemeMode.Light, { ChatView(ChatModel(), chatThemes(it)) }) {}
    // Scrolled: the search stays in the bar, the filters go with the chats.
    shot("chat-phone-scrolled", 390, 600, ThemeMode.Light, { ChatView(ChatModel(), chatThemes(it)) }) { window ->
        window.window.scroll(195f, 400f, 0f, 160f)
        window.advance(400)
    }
    val phone = ChatModel().apply { select("1") }
    shot("chat-phone-open", 390, 800, ThemeMode.Dark, { ChatView(phone, chatThemes(it)) }) {}
    // A search in the list: the pill with its cross, and the chats that match.
    val searching = ChatModel().apply { search = "ta" }
    shot("chat-search", 1200, 780, ThemeMode.Dark, { ChatView(searching, chatThemes(it)) }) {}
    // The rest of the messenger, on a phone: each page as the user first sees it.
    fun phone(name: String, mode: ThemeMode = ThemeMode.Light, signedIn: Boolean = true, locked: Boolean = false, act: (HeadlessWindow, ChatModel) -> Unit) {
        val model = ChatModel(FakeChatBackend(signedIn, locked))
        shot(name, 390, 844, mode, { ChatView(model, chatThemes(it)) }) { window ->
            act(window, model)
            window.renderPng()
        }
    }
    phone("chat-phone-group") { _, model -> model.select("2") }
    phone("chat-phone-delete") { window, model ->
        model.select("1")
        window.renderPng()
        val mine = model.chats.first { it.id == "1" }.messages.last { it.mine && it.isOut }.id
        val at = window.boundsOf(mine).center
        window.window.mouseDown(at.x, at.y, dev.kpui.MouseButton.Right)
        window.window.mouseUp(at.x, at.y, dev.kpui.MouseButton.Right)
        window.renderPng()
        window.click("delete")
    }
    phone("chat-phone-menu", ThemeMode.Dark) { window, model ->
        model.select("1")
        window.renderPng()
        val bubble = window.boundsOf("6").center
        window.window.mouseDown(bubble.x, bubble.y, MouseButton.Right)
        window.window.mouseUp(bubble.x, bubble.y, MouseButton.Right)
    }
    // Without a connection: one message on its way, one that did not get through.
    val offline = ChatModel(FakeChatBackend().apply { offline = true })
    shot("chat-phone-unsent", 390, 844, ThemeMode.Light, { ChatView(offline, chatThemes(it)) }) { window ->
        offline.select("1")
        for (words in listOf("I'm at the parking lot", "Where are you?")) {
            window.advance(1_000)
            offline.setDraft("1", words)
            offline.send("1")
        }
        window.renderPng()
    }
    // Pictures and files: sent, waiting beside the draft, and a picture large.
    fun files(name: String, mode: ThemeMode, wait: Long = 1_000, act: (HeadlessWindow, ChatModel) -> Unit) = phone(name, mode) { window, model ->
        fun attach(vararg files: Pair<String, ByteArray>, originals: Boolean = false) {
            model.attach("2", files.map { (file, bytes) -> PickedFile(file, bytes.size.toLong()) { bytes } }, originals)
            // They are read on another thread, which the shot's clock doesn't move.
            while (model.attaching("2")) {
                Thread.sleep(5)
                window.renderPng()
            }
        }
        model.select("2")
        attach("program.pdf" to ByteArray(482_000), originals = true)
        model.send("2")
        attach("lake.png" to lake())
        model.setDraft("2", "This is where we'll swim")
        model.send("2")
        attach("lake-2.png" to lake(), "list.txt" to ByteArray(2_100))
        window.advance(3_000)
        window.renderPng()
        act(window, model)
        val id = model.chats.first { it.id == "2" }.messages.last { it.file?.kind == ChatFile.Kind.Picture }.id
        while (Kpui.images.cached(ChatPicture.Key(id, whole = false)) == null) {
            Thread.sleep(5)
            window.renderPng()
        }
        window.advance(wait)
    }
    files("chat-phone-files", ThemeMode.Light) { _, _ -> }
    files("chat-phone-files-dark", ThemeMode.Dark) { _, _ -> }
    files("chat-phone-picture", ThemeMode.Light) { window, _ -> window.click("picture") }
    // Two on their way, each with how much of it is there, and files held over the chat.
    files("chat-phone-sending", ThemeMode.Dark, wait = 0) { window, model ->
        model.send("2")
        window.advance(130)
    }
    // A video with its picture and how long it plays, beside one that nobody here could look into.
    val shown = decodeImage(lake())
    val films = ChatModel(FakeChatBackend(still = { file -> shown.takeIf { file.name == "lake.mp4" } }))
    shot("chat-phone-video", 390, 844, ThemeMode.Light, { ChatView(films, chatThemes(it)) }) { window ->
        films.select("2")
        for (name in listOf("lake.mp4", "evening.webm")) {
            films.attach("2", listOf(PickedFile(name, 12_400_000) { ByteArray(12_400_000) }), originals = false)
            while (films.attaching("2")) {
                Thread.sleep(5)
                window.renderPng()
            }
            films.send("2")
            window.advance(1_000)
        }
        val id = films.chats.first { it.id == "2" }.messages.last { it.file?.still == true }.id
        while (Kpui.images.cached(ChatPicture.Key(id, whole = false)) == null) {
            Thread.sleep(5)
            window.renderPng()
        }
    }
    shot("chat-drop", 1200, 780, ThemeMode.Dark, { ChatView(ChatModel(), chatThemes(it)) }) { window ->
        window.window.dragFiles(800f, 400f)
        window.advance(300)
        window.renderPng()
    }
    phone("chat-phone-people") { _, model -> model.show(ChatTab.People) }
    phone("chat-phone-you", ThemeMode.Dark) { _, model -> model.show(ChatTab.You) }
    phone("chat-phone-info") { _, model ->
        model.select("2")
        model.open(ChatPage.Info)
    }
    // A group that changes: another picture and name, somebody new, and the lines in the chat that say so.
    fun changed(name: String, mode: ThemeMode, act: (HeadlessWindow, ChatModel) -> Unit) = phone(name, mode) { window, model ->
        window.answerRequests = { request -> if (request is PickFilesRequest) PickFilesAnswer(listOf(PickedFile("lake.png", null) { lake() })) else request.fallback }
        model.select("2")
        model.open(ChatPage.Info)
        window.renderPng()
        window.click("change-group")
        window.renderPng()
        window.click("pick-picture")
        fun picture() = model.chats.first { it.id == "2" }.picture?.let { Kpui.images.cached(FacePicture.Key(it)) }
        while (picture() == null) {
            Thread.sleep(5)
            window.renderPng()
        }
        act(window, model)
        window.advance(1_000)
    }
    changed("chat-phone-group-edit-dark", ThemeMode.Dark) { _, _ -> }
    changed("chat-phone-group-changed", ThemeMode.Light) { window, model ->
        window.click("profile-cancel")
        model.closePage()
        model.renameGroup("2", "Lake Crew")
        model.addPeople("2", listOf(model.chats.first { it.id == "6" }.people.first { it.firstName == "Jonas" }))
        model.setDraft("2", "Welcome! We meet at nine.")
        model.send("2")
    }
    phone("chat-phone-group-new") { window, model ->
        window.answerRequests = { request -> if (request is PickFilesRequest) PickFilesAnswer(listOf(PickedFile("lake.png", null) { lake() })) else request.fallback }
        model.show(ChatTab.People)
        window.renderPng()
        window.click("new-group")
        window.renderPng()
        window.click("group-picture")
        while (model.groupPicture == null) {
            Thread.sleep(5)
            window.renderPng()
        }
        window.renderPng()
        window.clickText("Name of the group")
        window.window.textInput("Lake Crew")
        window.click("pick-@maya")
        window.advance(1_000)
    }
    phone("chat-phone-group-add") { window, model ->
        model.select("2")
        model.open(ChatPage.Info)
        window.renderPng()
        window.click("add-people")
        window.renderPng()
        window.click("pick-@jonas")
    }
    // Who keeps order in a group, and who is out of it for good.
    phone("chat-phone-group-kept-out") { window, model ->
        model.select("2")
        model.open(ChatPage.Info)
        val people = model.chats.first { it.id == "2" }.people
        model.setModerator("2", people.first { it.firstName == "Priya" }, true)
        model.keepOut("2", people.first { it.firstName == "Tom" })
        window.advance(1_000)
        window.renderPng()
        window.window.scroll(195f, 500f, 0f, 2000f)
        window.advance(100)
    }
    phone("chat-phone-group-manage", ThemeMode.Dark) { window, model ->
        model.select("2")
        model.open(ChatPage.Info)
        window.renderPng()
        window.click("manage-@priya")
        window.advance(1_000)
    }
    // A group that anybody comes into who has its link, and such a link pasted where people are looked for.
    phone("chat-phone-group-link") { window, model ->
        model.select("2")
        model.open(ChatPage.Info)
        model.setOpen("2", true)
        window.advance(1_000)
    }
    phone("chat-phone-join-link", ThemeMode.Dark) { window, model ->
        model.show(ChatTab.People)
        window.renderPng()
        window.clickText("Name, @address or a group's link")
        window.window.textInput("https://chat.example/g/readers")
        window.advance(1_000)
    }
    // Somebody asks to be let into a group, over its messages and on its page; and the user waits to be let into one.
    phone("chat-phone-knocking") { window, model ->
        model.select("2")
        model.setOpen("2", open = true, asksFirst = true)
        window.advance(3_000)
    }
    phone("chat-phone-let-in", ThemeMode.Dark) { window, model ->
        model.select("2")
        model.open(ChatPage.Info)
        model.setOpen("2", open = true, asksFirst = true)
        window.advance(3_000)
        window.renderPng()
        window.window.scroll(195f, 500f, 0f, 260f)
        window.advance(1_000)
    }
    // The messages and a group's page under their tops, on a phone with a status bar.
    for (mode in listOf(ThemeMode.Light, ThemeMode.Dark)) {
        phone("top-chat-thread-${mode.name.lowercase()}", mode) { window, model ->
            model.select("2")
            window.advance(3_000)
            window.renderPng()
            window.window.scroll(195f, 400f, 0f, -500f)
        }
        phone("top-chat-info-${mode.name.lowercase()}", mode) { window, model ->
            model.select("2")
            model.open(ChatPage.Info)
            window.advance(3_000)
        }
    }
    phone("chat-phone-asked-to-join") { window, model ->
        model.joinGroup("https://chat.example/g/ask-choir")
        window.advance(1_000)
    }
    // A poll of which this device can't open two of the votes.
    val asked = FakeChatBackend()
    val partly = kotlinx.coroutines.flow.MutableStateFlow(
        asked.state.value.let { all -> all.copy(chats = all.chats.map { chat -> chat.copy(messages = chat.messages.map { one -> one.poll?.let { one.copy(poll = it.copy(unread = 2)) } ?: one }) }) },
    )
    val counting = ChatModel(object : dev.kpui.examples.apps.chat.ChatBackend by asked { override val state = partly })
    shot("chat-phone-poll-unread", 390, 844, ThemeMode.Light, { ChatView(counting, chatThemes(it)) }) { window ->
        counting.select("2")
        window.renderPng()
    }
    phone("chat-phone-poll-ended") { window, model ->
        model.select("2")
        model.sendPoll("2", "Who drives?", listOf("Priya", "Tom", "Me, if nobody else can"))
        // Nobody can vote before the server has it.
        window.advance(3_000)
        window.renderPng()
        val id = model.chats.first { it.id == "2" }.messages.last { it.poll != null }.id
        model.vote("2", id, 1)
        model.endPoll("2", id)
    }
    phone("chat-phone-voice") { window, model ->
        model.select("1")
        window.renderPng()
        model.play(model.chats.first { it.id == "1" }.messages.last { it.voice != null })
        window.advance(8_000)
    }
    // A voice that gets louder and quieter, in place of a microphone.
    val microphone = object : dev.kpui.examples.apps.chat.ChatSound {
        override suspend fun record() = object : dev.kpui.examples.apps.chat.ChatSound.Recording {
            private var parts = 1
            override val millis get() = parts * 100L
            override val loudness get() = (0.45f + 0.4f * kotlin.math.sin(++parts * 0.9f)) * if (parts / 9 % 3 == 2) 0.2f else 1f
            override fun hold() {}
            override suspend fun end() = throw dev.kpui.examples.apps.chat.ChatProblem("")
            override fun cancel() {}
        }

        override fun player(bytes: ByteArray, type: String?, listener: dev.kpui.examples.apps.messages.VoiceListener) = throw UnsupportedOperationException()
    }
    val recorded = ChatModel(sound = microphone).apply { select("1") }
    shot("chat-phone-recording", 390, 800, ThemeMode.Dark, { ChatView(recorded, chatThemes(it)) }) { window ->
        window.renderPng()
        window.click("record")
        window.advance(7_300)
    }
    phone("chat-phone-answer", ThemeMode.Light) { window, model ->
        model.select("1")
        window.renderPng()
        val at = window.boundsOf("9").center
        window.window.touchDown(1, at.x, at.y, 1_000)
        window.window.touchMove(1, at.x + 70f, at.y, 1_200)
    }
    phone("chat-phone-poll-new", ThemeMode.Dark) { window, model ->
        model.select("2")
        window.renderPng()
        window.click("attach")
        window.renderPng()
        window.click("new-poll")
        window.renderPng()
        window.window.textInput("Who drives?")
        for ((i, name) in listOf("Priya", "Tom").withIndex()) {
            window.click("poll-answer-$i")
            window.window.textInput(name)
        }
    }
    phone("chat-phone-welcome", signedIn = false) { _, _ -> }
    phone("chat-phone-server", signedIn = false) { window, _ ->
        window.click("other-server")
        window.renderPng()
        window.window.textInput("chat.example")
        window.click("start-go")
        window.renderPng()
        window.window.textInput("anna")
    }
    phone("chat-phone-key", signedIn = false) { _, model -> model.signIn() }
    // A second device: what opens the messages there, and the pictures that two devices or two people compare.
    phone("chat-phone-unlock", signedIn = false, locked = true) { _, model -> model.signIn() }
    phone("chat-phone-compare", ThemeMode.Dark) { _, model ->
        model.select("3")
        model.open(ChatPage.Info)
        model.compare(model.selected!!.people.single())
    }
    phone("chat-phone-import") { window, model ->
        model.open(ChatPage.Import)
        window.renderPng()
        window.click("import-start")
        window.advance(3_300)
    }

    // The call screen (APPS-ROADMAP.md, T3): a call ringing, and one that goes on, muted.
    fun call(name: String, phase: CallPhase) {
        val model = CallModel(SampleDates())
        shot(name, 390, 800, ThemeMode.Dark, { CallView(model) }) { window ->
            val connected = if (phase == CallPhase.Active) SampleDates.DEC_6_2026_NOON - 83_000 else 0L
            model.show(SampleCallControl(), "0650 1234567", "Anna Berg", phase, connectedAt = connected, muted = phase == CallPhase.Active)
            window.advance(0)
        }
    }
    call("phone-call-ringing", CallPhase.Ringing)
    call("phone-call-active", CallPhase.Active)

    // During a call (T5): a second call beside one on hold with headphones on, the list of
    // where to hear it, a second call ringing, a conference, and two calls on a phone held sideways.
    fun calls(name: String, width: Int = 390, height: Int = 800, arrange: (CallModel) -> Unit) {
        val model = CallModel(SampleDates())
        shot(name, width, height, ThemeMode.Dark, { CallView(model) }) { window ->
            arrange(model)
            window.settle()
        }
    }
    val since = SampleDates.DEC_6_2026_NOON - 83_000
    val anna = CallParty(SampleCallControl(), "0650 1234567", "Anna Berg", CallPhase.Holding)
    val buds = AudioRoute("bt:1", AudioRouteKind.Bluetooth, "Galaxy Buds2 Pro")
    fun two(model: CallModel) {
        model.show(SampleCallControl(), "0660 7654321", "Ben Huber", CallPhase.Active, connectedAt = since, others = listOf(anna), canMerge = true)
        model.showAudio(listOf(AudioRoute.Earpiece, buds, AudioRoute.Speaker), buds)
    }
    calls("phone-call-two") { two(it) }
    calls("phone-call-keypad") { model ->
        model.show(SampleCallControl(), "0650 1234567", "Anna Berg", CallPhase.Active, connectedAt = since)
        model.keypadOpen = true
        for (key in "1204") model.tone(key)
    }
    calls("phone-call-two-sideways", 780, 360) { two(it) }
    calls("phone-call-routes") { model ->
        model.show(SampleCallControl(), "0650 1234567", "Anna Berg", CallPhase.Active, connectedAt = since, canAdd = true)
        model.showAudio(listOf(AudioRoute.Earpiece, buds, AudioRoute.Speaker), buds)
        model.toggleSpeaker()
    }
    calls("phone-call-second-ringing") { model ->
        model.show(
            SampleCallControl(), "0660 7654321", "Ben Huber", CallPhase.Ringing,
            others = listOf(CallParty(SampleCallControl(), "0650 1234567", "Anna Berg", CallPhase.Active)),
        )
    }
    calls("phone-call-conference") { model ->
        model.show(
            SampleCallControl(), "", null, CallPhase.Active, connectedAt = since,
            people = listOf(CallParty(SampleCallControl(), "0650 1234567", "Anna Berg"), CallParty(SampleCallControl(), "0660 7654321", "Ben Huber")),
        )
    }

    // The phone app before it may read contacts and calls (APPS-ROADMAP.md, U1): refused once,
    // and refused for good, when it sends the user to the settings.
    fun phone(name: String, mode: ThemeMode, state: PermissionState) {
        val asker = object : PlatformAsker {
            override suspend fun <A> ask(request: PlatformRequest<A>): A {
                @Suppress("UNCHECKED_CAST")
                return if (request is PermissionRequest) PermissionAnswer(request.permissions.associateWith { state }) as A else request.fallback
            }
            override suspend fun openSettings() {}
        }
        val model = PhoneModel(asker).apply { tab = PhoneTab.Contacts }
        shot(name, 390, 800, mode, { PhoneView(model, phoneThemes(it)) }) { window ->
            model.resume()
            window.advance(0)
        }
    }
    phone("phone-access", ThemeMode.Light, PermissionState.Denied)
    phone("phone-access-settings-dark", ThemeMode.Dark, PermissionState.DeniedForGood)
    // Allowed: the made-up contacts under their initials (U3).
    phone("phone-contacts", ThemeMode.Light, PermissionState.Granted)
    phone("phone-contacts-dark", ThemeMode.Dark, PermissionState.Granted)
    // A contact's page (T7): numbers, buttons and the calls with them.
    fun contactPage(name: String, mode: ThemeMode, id: Long, people: ContactSource = SampleContacts()) {
        val model = PhoneModel(object : PlatformAsker {
            override suspend fun <A> ask(request: PlatformRequest<A>): A = request.fallback
            override suspend fun openSettings() {}
        }, people).apply { tab = PhoneTab.Contacts }
        shot(name, 390, 800, mode, { PhoneView(model, phoneThemes(it)) }) { window ->
            model.resume()
            window.advance(0)
            // Jonas is below the fold; the page is what the shot is about.
            model.open(model.contacts.contacts.first { it.id == id })
            window.advance(0)
        }
    }
    // On a wide window: the rail with the tabs, the list and the contact beside each other, and the keypad of a phone held sideways.
    fun phoneBeside(name: String, width: Int, height: Int, mode: ThemeMode, page: PhoneTab, contact: Long? = null) {
        val model = PhoneModel(object : PlatformAsker {
            override suspend fun <A> ask(request: PlatformRequest<A>): A = request.fallback
            override suspend fun openSettings() {}
        }).apply { tab = page }
        shot(name, width, height, mode, { PhoneView(model, phoneThemes(it)) }) { window ->
            model.resume()
            window.advance(0)
            if (contact != null) model.open(model.contacts.contacts.first { it.id == contact })
            window.advance(400)
        }
    }
    phoneBeside("phone-wide", 1100, 720, ThemeMode.Light, PhoneTab.Contacts, contact = 2)
    phoneBeside("phone-wide-recents-dark", 1100, 720, ThemeMode.Dark, PhoneTab.Recents)
    phoneBeside("phone-sideways-keypad", 844, 390, ThemeMode.Light, PhoneTab.Keypad)
    contactPage("phone-contact", ThemeMode.Light, 2)
    contactPage("phone-contact-dark", ThemeMode.Dark, 1)
    // One with a photo: the light behind it is the photo's own colour.
    val portrait = org.jetbrains.skia.Surface.makeRasterN32Premul(256, 256).run {
        fun paint(argb: Long) = org.jetbrains.skia.Paint().apply { color = argb.toInt() }
        canvas.clear(0xFF2F8F83.toInt())
        canvas.drawCircle(128f, 104f, 52f, paint(0xFFE2B08F))
        canvas.drawCircle(128f, 262f, 96f, paint(0xFF3B4252))
        Image(256, 256, makeImageSnapshot())
    }
    val withPhoto = SampleContacts(listOf(Contact(1, "Mira Holm", listOf(PhoneNumber("0170 5550123", "Mobile")), photo = portrait)))
    contactPage("phone-contact-photo", ThemeMode.Light, 1, withPhoto)
    contactPage("phone-contact-photo-dark", ThemeMode.Dark, 1, withPhoto)
    // kpui's own contact editor (T7): a contact with two numbers, a new one being typed with an
    // e-mail address, and the question before a contact is deleted.
    fun contactEditor(name: String, mode: ThemeMode, id: Long?, deleting: Boolean = false) {
        val model = PhoneModel(object : PlatformAsker {
            override suspend fun <A> ask(request: PlatformRequest<A>): A = request.fallback
            override suspend fun openSettings() {}
        }).apply { tab = PhoneTab.Contacts }
        shot(name, 390, 800, mode, { PhoneView(model, phoneThemes(it)) }) { window ->
            model.resume()
            window.advance(0)
            model.edit(model.contacts.contacts.firstOrNull { it.id == id })
            window.advance(0)
            if (id == null) {
                window.click("editor-name")
                window.window.textInput("Nora Lang")
                window.click("editor-number-0")
                window.window.textInput("0660 1234567")
                window.click("editor-star")
                window.click("editor-add-email")
                window.advance(0)
                window.window.textInput("nora@example.org")
                window.advance(200)
            }
            if (deleting) {
                window.click("editor-delete")
                // Past the dialog's way in.
                window.advance(400)
            }
        }
    }
    contactEditor("phone-contact-edit", ThemeMode.Light, 2)
    contactEditor("phone-contact-new-dark", ThemeMode.Dark, null)
    contactEditor("phone-contact-delete", ThemeMode.Light, 2, deleting = true)
    // The dial pad (T1): typing "26" suggests the names it spells and the numbers holding it.
    fun keypad(name: String, mode: ThemeMode, keys: String) {
        val model = PhoneModel(object : PlatformAsker {
            override suspend fun <A> ask(request: PlatformRequest<A>): A = request.fallback
            override suspend fun openSettings() {}
        })
        shot(name, 390, 800, mode, { PhoneView(model, phoneThemes(it)) }) { window ->
            model.resume()
            window.advance(0)
            for (key in keys) window.click("dial.key.$key")
        }
    }
    keypad("phone-keypad", ThemeMode.Light, "26")
    keypad("phone-keypad-dark", ThemeMode.Dark, "0151")
    // The dial pad and a call in every skin (docs/SKINS.md), and the page they are chosen on.
    fun inSkin(name: String, skin: String, mode: ThemeMode, width: Int = 390, height: Int = 800, interact: (HeadlessWindow) -> Unit = {}) {
        val model = PhoneModel(object : PlatformAsker {
            override suspend fun <A> ask(request: PlatformRequest<A>): A = request.fallback
            override suspend fun openSettings() {}
        })
        val skins = phoneSkins().also { host -> host.choose(host.skins.first { it.name == skin }) }
        shot(name, width, height, mode, { PhoneView(model, phoneThemes(it), skins = skins) }) { window ->
            model.resume()
            window.advance(0)
            for (key in "26") window.click("dial.key.$key")
            interact(window)
        }
    }
    fun callInSkin(name: String, skin: String, width: Int = 390, height: Int = 800, arrange: (CallModel) -> Unit) {
        val model = CallModel(SampleDates())
        val skins = phoneSkins().also { host -> host.choose(host.skins.first { it.name == skin }) }
        shot(name, width, height, ThemeMode.Dark, { CallView(model, skins = skins) }) { window ->
            arrange(model)
            window.settle()
        }
    }
    for (skin in listOf("Paper", "Handset", "Board")) {
        val name = "phone-skin-${skin.lowercase()}"
        inSkin(name, skin, ThemeMode.Light)
        callInSkin("$name-ringing", skin) { it.show(SampleCallControl(), "0650 1234567", "Anna Berg", CallPhase.Ringing) }
        callInSkin("$name-two", skin) { two(it) }
        callInSkin("$name-keypad", skin) { model ->
            model.show(SampleCallControl(), "0650 1234567", "Anna Berg", CallPhase.Active, connectedAt = since)
            model.keypadOpen = true
            for (key in "1204") model.tone(key)
        }
    }
    inSkin("phone-skin-board-dark", "Board", ThemeMode.Dark)
    inSkin("phone-skin-board-sideways", "Board", ThemeMode.Light, 780, 360)
    callInSkin("phone-skin-handset-sideways", "Handset", 780, 360) { two(it) }
    inSkin("phone-skins", "Handset", ThemeMode.Light) { window ->
        window.click("tab-recents")
        window.click("phone-look")
    }
    // One that somebody sent as a file, as it is shown before it is added.
    inSkin("phone-skin-offer", "kpui", ThemeMode.Light) { window ->
        window.dropFiles("dial.key.5", files = listOf(harbour("phone", "")))
        window.settle()
    }
    // The recent calls (T2), one row open in the dark one.
    fun recents(name: String, mode: ThemeMode, openFirst: Boolean, missedOnly: Boolean = false, query: String = "") {
        val model = PhoneModel(object : PlatformAsker {
            override suspend fun <A> ask(request: PlatformRequest<A>): A = request.fallback
            override suspend fun openSettings() {}
        }).apply { tab = PhoneTab.Recents }
        shot(name, 390, 800, mode, { PhoneView(model, phoneThemes(it)) }) { window ->
            model.resume()
            window.advance(0)
            model.calls.missedOnly = missedOnly
            model.calls.query = query
            if (openFirst) model.calls.toggle(model.calls.groups.first().key)
        }
    }
    recents("phone-recents", ThemeMode.Light, openFirst = false)
    recents("phone-recents-dark", ThemeMode.Dark, openFirst = true)
    // What T2 left for later: only the missed calls, and the log searched by a number.
    recents("phone-recents-missed", ThemeMode.Light, openFirst = true, missedOnly = true)
    recents("phone-recents-search-dark", ThemeMode.Dark, openFirst = false, query = "0160 555")

    // The messages app (APPS-ROADMAP.md, S1-S4): the conversations, a thread with an MMS picture,
    // a group conversation, writing as the default app, and a voice message being recorded.
    fun messages(
        name: String,
        mode: ThemeMode,
        conversation: Long?,
        becomeDefault: Boolean = false,
        writing: Boolean = false,
        chosen: Boolean = false,
        picked: Boolean = false,
        recording: Boolean = false,
        isDefault: Boolean = writing || chosen || picked,
        menu: Boolean = false,
        backup: Boolean = false,
        search: String? = null,
        blocked: Boolean = false,
        blockedList: Boolean = false,
        sims: Boolean = false,
        spam: Boolean = false,
        archived: Boolean = false,
        // S8: "page" for the page about chat messages, anything else for the app beside the
        // phone's own messages app, with chats seen in its notifications.
        chats: String? = null,
        // Links in messages (S1): the first one's preview shown, the second's only offered.
        links: Boolean = false,
        finds: Boolean = false,
    ) {
        // Two SIMs (S6): a work card and a private eSIM, which the phone sends SMS with.
        val simCards = if (sims) listOf(
            dev.kpui.examples.apps.messages.Sim(1, 0, "Work"),
            dev.kpui.examples.apps.messages.Sim(2, 1, "Private", default = true),
        ) else emptyList()
        val store = SampleMessages(simCards = simCards).apply {
            pictures["lake"] = decodeImage(lake())
            // The parcel service's message and the stranger's code reported as spam (S6).
            if (spam) spamThreads += listOf(4L, 5L)
            // Jonas's conversation and the parcel service's archived (S1), as of now.
            if (archived) for (thread in listOf(2L, 4L)) archivedThreads[thread] = dev.kpui.examples.apps.SampleDates.DEC_6_2026_NOON
        }
        // Two pictures from the photo picker (S4), the same one twice under two keys.
        val photos = object : dev.kpui.examples.apps.messages.MessagePictures {
            override suspend fun pick(max: Int) = listOf("pick-1", "pick-2").map {
                store.pictures[it] = decodeImage(lake())
                dev.kpui.examples.apps.messages.Attachment(it)
            }
            override fun show(key: String) {}
        }
        // A recorder that records until the shot is over: enough for the recording bar.
        val recorder = if (recording) object : dev.kpui.examples.apps.messages.MessageRecorder {
            override suspend fun start(maxMillis: Long, maxBytes: Long) = true
            override suspend fun stop() = dev.kpui.examples.apps.messages.Attachment("rec:1", "audio/mp4", "voice.m4a")
            override fun cancel() {}
        } else null
        // An MMS that the network announced (S2), in Anna's conversation.
        store.receive(1, dev.kpui.examples.apps.messages.Message(
            "notice", listOf(dev.kpui.examples.apps.messages.MessagePart.NotFetched(184_000L)),
            dev.kpui.examples.apps.SampleDates.DEC_6_2026_NOON - 20 * 60_000L, outgoing = false, mms = true, read = false,
        ))
        if (links) {
            fun said(id: String, text: String, ago: Long, outgoing: Boolean = false) = store.receive(1, dev.kpui.examples.apps.messages.Message(
                id, listOf(dev.kpui.examples.apps.messages.MessagePart.Text(text)),
                dev.kpui.examples.apps.SampleDates.DEC_6_2026_NOON - ago * 60_000L, outgoing = outgoing,
            ))
            said("hut", "Shall we stay here? https://sho.rt/hut", 9)
            said("bus", "Yes! The bus there: www.bus.example/lake", 5, outgoing = true)
        }
        if (finds) {
            fun said(id: String, text: String, ago: Long, outgoing: Boolean = false) = store.receive(2, dev.kpui.examples.apps.messages.Message(
                id, listOf(dev.kpui.examples.apps.messages.MessagePart.Text(text)),
                dev.kpui.examples.apps.SampleDates.DEC_6_2026_NOON - ago * 60_000L, outgoing = outgoing,
            ))
            said("dentist", "Ihr Termin: Mo, 14.12.2026 um 9:15 Uhr, Hauptplatz 1, 8010 Graz. Absagen bitte unter 0316 873500, Kundennummer 0123456789.", 9)
            said("dinner", "Dinner on Friday at 7 pm? 10 Market Street, London", 5, outgoing = true)
            said("mail", "Good morning! Yes. Write to anna@example.com if it gets late", 3)
        }
        // A video that an MMS brought (S4), for the shot that opens the group; the lake stands
        // in for the frame the platform would pull out of it.
        if (picked) {
            store.pictures["vid"] = decodeImage(lake())
            store.receive(3, dev.kpui.examples.apps.messages.Message(
                "clip", listOf(dev.kpui.examples.apps.messages.MessagePart.Video("vid", "clip.mp4", 5_000)),
                dev.kpui.examples.apps.SampleDates.DEC_6_2026_NOON - 1000, outgoing = false, mms = true, read = true,
            ))
        }
        // Chats from the notifications of the phone's own app (S8): two messages of Anna's,
        // whose notification still takes an answer, and a group that only the notifications know.
        val noon = dev.kpui.examples.apps.SampleDates.DEC_6_2026_NOON
        val beside = chats != null && chats != "page"
        val shownStore: dev.kpui.examples.apps.messages.MessageStore = if (!beside) store else {
            val pressed = object : dev.kpui.examples.apps.messages.ChatActions {
                override fun reply(key: String, text: String) = true
                override fun markRead(key: String) = true
            }
            dev.kpui.examples.apps.messages.ChatMessages(store, dev.kpui.examples.apps.messages.ChatCapture(), pressed) { noon }.also { merged ->
                fun said(text: String, ago: Long, sender: String, number: String? = null) =
                    dev.kpui.examples.apps.messages.NoticeMessage(text, noon - ago * 60_000L, sender, number)
                kotlinx.coroutines.runBlocking {
                    merged.take(dev.kpui.examples.apps.messages.ChatNotice(
                        "anna", "Anna Berg",
                        listOf(said("Back now. The lake was freezing!", 12, "Anna Berg", "+4915123456789"), said("Dinner at ours on Friday?", 11, "Anna Berg", "+4915123456789")),
                        canReply = true, canMarkRead = true,
                    ))
                    merged.take(dev.kpui.examples.apps.messages.ChatNotice(
                        "hiking", "Hiking on Sunday",
                        listOf(said("Who drives?", 34, "Mia Roth"), said("I can take three", 31, "Tom"), said("Then 8:30 at the station", 30, "Mia Roth")),
                        group = true, canReply = true, canMarkRead = true,
                    ))
                }
            }
        }
        val model = MessagesModel(object : PlatformAsker {
            // Writing (S3) needs kpui as the default SMS app.
            @Suppress("UNCHECKED_CAST")
            override suspend fun <A> ask(request: PlatformRequest<A>): A =
                if (isDefault && request is RoleRequest) true as A else request.fallback
            override suspend fun openSettings() {}
        }, shownStore, notifier = if (menu) dev.kpui.examples.apps.messages.MessageNotifier(store, RecordedNotifications()) else null, photos = photos, recorder = recorder,
            // Backups into memory (S7): enough for the page and the line about the last one.
            backups = object : dev.kpui.examples.apps.messages.BackupPlatform {
                override suspend fun create(name: String, type: String) = object : dev.kpui.examples.apps.messages.BackupSink {
                    override fun write(text: String) {}
                    override fun close() {}
                }
                override suspend fun open(): dev.kpui.examples.apps.messages.BackupSource? = null
                override fun openDefaultApps() {}
            },
            // Jonas and a number without a conversation on the phone's list (S6).
            blocker = if (blocked || blockedList) dev.kpui.examples.apps.messages.MemoryBlockedNumbers(listOf("0170 9876543", "+44 20 7946 0000")) else null,
            chats = if (chats == null) null else object : dev.kpui.examples.apps.messages.ChatAccess {
                override fun allowed() = beside
                override fun openSettings() {}
            },
            io = kotlinx.coroutines.Dispatchers.Unconfined,
            links = if (links || finds) object : dev.kpui.examples.apps.messages.LinkReader {
                override fun open(target: dev.kpui.examples.apps.messages.TextTarget) {}
                override suspend fun read(address: String) = dev.kpui.examples.apps.messages.LinkPreview(
                    "https://huts.example/lake", "Hut by the lake, 6 beds", "A wooden hut with a stove, ten minutes from the station. Open all winter.", decodeImage(lake()),
                )
            } else null,
        )
        shot(name, 390, 800, mode, { MessagesView(model, messagesThemes(it)) }) { window ->
            model.resume()
            window.advance(0)
            if (chats == "page") {
                // What chat messages take and what they cannot do (S8).
                model.showChats()
                window.advance(dev.kpui.Nav.SLIDE_MILLIS.toLong())
                window.renderFrame()
                window.advance(0)
            }
            if (chats == "answer") {
                // An answer that went through the notification, and the next one being written.
                window.click("conversation-1")
                window.advance(dev.kpui.Nav.SLIDE_MILLIS.toLong())
                model.editDraft("Friday works!")
                model.send()
                model.editDraft("Shall I bring dessert?")
                window.advance(0)
                window.renderFrame()
                window.advance(0)
            }
            if (conversation != null) {
                window.click("conversation-$conversation")
                window.advance(0)
                window.renderFrame()
                window.advance(0)
            }
            if (writing) {
                model.editDraft("On my way, 10 minutes")
                model.send()
                model.editDraft(
                    "Could you also bring the blue folder from the shelf in the hall? It has the papers " +
                        "for Monday in it, and I left mine at the office this morning, sorry",
                )
                window.advance(0)
                window.renderFrame()
                window.advance(0)
            }
            if (picked) {
                model.attach()
                model.editDraft("Photos from Saturday")
                window.advance(0)
                window.renderFrame()
                window.advance(0)
            }
            if (recording) {
                model.startRecording()
                window.advance(2000)
                window.renderFrame()
                window.advance(0)
            }
            if (chosen) {
                model.choose(model.messages.first { it.outgoing })
                window.advance(400)
                window.renderFrame()
                window.advance(0)
            }
            if (menu) {
                // The conversation's menu (S5), with the way to its notification settings.
                window.advance(dev.kpui.Nav.SLIDE_MILLIS.toLong())
                window.click("conversation-menu")
                window.advance(400)
                window.renderFrame()
                window.advance(0)
            }
            if (links) {
                window.advance(dev.kpui.Nav.SLIDE_MILLIS.toLong())
                window.renderFrame()
                window.click("preview-hut")
                repeat(3) {
                    window.advance(16)
                    window.renderFrame()
                }
            }
            if (search != null) {
                // A search over every conversation (S6).
                model.search(search)
                window.advance(dev.kpui.examples.apps.messages.SEARCH_DELAY_MILLIS)
                window.renderFrame()
                window.advance(0)
            }
            if (sims) {
                // The list of SIMs over the send button (S6).
                window.advance(dev.kpui.Nav.SLIDE_MILLIS.toLong())
                window.click("sim")
                window.advance(400)
                window.renderFrame()
                window.advance(0)
            }
            if (spam) {
                // The spam folder (S6).
                model.showSpam()
                window.advance(dev.kpui.Nav.SLIDE_MILLIS.toLong())
                window.renderFrame()
                window.advance(0)
            }
            if (archived) {
                // The archived folder (S1).
                model.showArchived()
                window.advance(dev.kpui.Nav.SLIDE_MILLIS.toLong())
                window.renderFrame()
                window.advance(0)
            }
            if (blockedList) {
                // The phone's blocked numbers (S6).
                model.showBlocked()
                window.advance(dev.kpui.Nav.SLIDE_MILLIS.toLong())
                window.renderFrame()
                window.advance(0)
            }
            if (backup) {
                // The backup page (S7), after a backup was saved.
                model.showBackup()
                window.advance(dev.kpui.Nav.SLIDE_MILLIS.toLong())
                model.backUp()
                window.advance(0)
                window.renderFrame()
                window.advance(0)
            }
            if (becomeDefault) {
                model.showBecomeDefault()
                window.advance(0)
                window.renderFrame()
                window.advance(0)
            }
        }
    }
    messages("messages", ThemeMode.Light, null)
    messages("messages-default", ThemeMode.Light, null, becomeDefault = true)
    messages("messages-thread-dark", ThemeMode.Dark, 1)
    messages("messages-group", ThemeMode.Light, 3)
    // A conversation of one message, at the bottom above the bar (S1).
    messages("messages-short-dark", ThemeMode.Dark, 4)
    messages("messages-writing", ThemeMode.Light, 2, writing = true)
    messages("messages-sheet-dark", ThemeMode.Dark, 2, chosen = true)
    messages("messages-reply-dark", ThemeMode.Dark, 1, isDefault = true)
    messages("messages-menu", ThemeMode.Light, 1, isDefault = true, menu = true)
    messages("messages-mms", ThemeMode.Light, 3, picked = true)
    messages("messages-recording", ThemeMode.Light, 1, recording = true, isDefault = true)
    messages("messages-backup", ThemeMode.Light, null, isDefault = true, backup = true)
    messages("messages-search", ThemeMode.Light, null, search = "the")
    // A one-time code with its chip, which copies it (S1).
    messages("messages-code", ThemeMode.Light, 5)
    // Links with their previews, loaded by a tap (S1).
    messages("messages-links", ThemeMode.Light, 1, links = true, isDefault = true)
    messages("messages-links-dark", ThemeMode.Dark, 1, links = true)
    // Phone numbers, addresses, e-mail addresses and dates, each a tap from its app (S1).
    messages("messages-finds", ThemeMode.Light, 2, finds = true, isDefault = true)
    messages("messages-finds-dark", ThemeMode.Dark, 2, finds = true)
    messages("messages-backup-dark", ThemeMode.Dark, null, backup = true)
    messages("messages-blocked", ThemeMode.Light, 2, isDefault = true, blocked = true)
    messages("messages-blocked-list-dark", ThemeMode.Dark, null, isDefault = true, blockedList = true)
    messages("messages-sims", ThemeMode.Light, 2, isDefault = true, sims = true)
    messages("messages-spam", ThemeMode.Light, null, isDefault = true, spam = true)
    messages("messages-archived-dark", ThemeMode.Dark, null, archived = true)
    messages("messages-chats", ThemeMode.Light, null, chats = "list")
    messages("messages-chat-answer-dark", ThemeMode.Dark, null, chats = "answer")
    messages("messages-chat-group", ThemeMode.Light, -2, chats = "group")
    messages("messages-chat-access", ThemeMode.Light, null, chats = "page")

    // The calculator (W2): a calculation with its preview, the history, and on its side with
    // the scientific keys.
    fun calculator(name: String, width: Int, height: Int, mode: ThemeMode, keys: List<String>, history: Boolean = false, scientific: Boolean = false, second: Boolean = false, group: String = "Trig", programmer: Boolean = false) {
        val model = dev.kpui.examples.apps.calculator.CalculatorModel()
        model.scientific = scientific
        model.inverse = second
        model.scienceGroup = group
        if (programmer) {
            model.programmer.open = true
            model.programmer.base = dev.kpui.examples.apps.calculator.NumberBase.Hex
            for (key in keys) model.programmer.press(key)
        }
        if (!programmer) for (key in keys) model.press(key)
        // The light one shows the caret, placed after "1,250" and before "×".
        if (name == "calculator") model.placeCaret(4)
        model.historyOpen = history
        shot(name, width, height, mode, { dev.kpui.examples.apps.calculator.CalculatorView(model, dev.kpui.examples.apps.calculator.calculatorThemes(it), dev.kpui.examples.apps.calculator.NumberSymbols.English) }) {}
    }
    calculator("calculator", 390, 800, ThemeMode.Light, listOf("1", "2", "5", "0", "×", "1", "5", "%", "+", "0", ".", "1"))
    calculator("calculator-history-dark", 390, 800, ThemeMode.Dark,
        listOf("0", ".", "1", "+", "0", ".", "2", "=", "C", "2", "^", "1", "0", "=", "C", "1", "÷", "3", "="), history = true)
    calculator("calculator-landscape", 800, 390, ThemeMode.Light, listOf("√", "2", ")", "×", "π"))
    calculator("calculator-scientific", 390, 800, ThemeMode.Light, listOf("1", "0", "nCr", "3", "+", "log₂", "6", "4"), scientific = true, group = "More")
    calculator("calculator-scientific-dark", 390, 800, ThemeMode.Dark, listOf("sin⁻¹", "0", ".", "5"), scientific = true, second = true)
    calculator("calculator-programmer", 390, 800, ThemeMode.Light, listOf("f", "f", "<<", "4", "XOR", "a"), programmer = true)
    calculator("calculator-programmer-landscape", 800, 390, ThemeMode.Dark, listOf("f", "f", "<<", "4", "XOR", "a"), programmer = true)
    calculator("calculator-history-landscape", 800, 390, ThemeMode.Light, listOf("1", "2", "×", "3", "=", "8", "4", "÷", "7", "="), history = true)
    // The same calculation in every skin (docs/SKINS.md), and the page they are chosen on.
    fun skinned(name: String, skin: String, mode: ThemeMode, width: Int = 390, height: Int = 800, prepare: dev.kpui.examples.apps.calculator.CalculatorModel.() -> Unit = {}, interact: (HeadlessWindow) -> Unit = {}) {
        val model = dev.kpui.examples.apps.calculator.CalculatorModel()
        for (key in listOf("1", "2", "5", "0", "×", "1", "5", "%")) model.press(key)
        model.prepare()
        val skins = dev.kpui.examples.apps.calculator.calculatorSkins()
        skins.choose(skins.skins.first { it.name == skin })
        shot(name, width, height, mode, { dev.kpui.examples.apps.calculator.CalculatorView(model, dev.kpui.examples.apps.calculator.calculatorThemes(it), dev.kpui.examples.apps.calculator.NumberSymbols.English, skins) }, interact)
    }
    skinned("calculator-skin-paper", "Paper", ThemeMode.Light)
    skinned("calculator-skin-paper-dark", "Paper", ThemeMode.Dark)
    skinned("calculator-skin-pocket", "Pocket", ThemeMode.Light)
    skinned("calculator-skin-pocket-landscape", "Pocket", ThemeMode.Light, 800, 390)
    skinned("calculator-skin-pocket-converter", "Pocket", ThemeMode.Light, prepare = { converter.open = true; converter.press("2") })
    skinned("calculator-skin-pocket-scientific", "Pocket", ThemeMode.Light, prepare = { scientific = true; inverse = true; degrees = true })
    skinned("calculator-skin-pocket-programmer", "Pocket", ThemeMode.Light, prepare = { programmer.open = true; for (key in listOf("7", "7", "AND", "5", "1")) programmer.press(key) })
    skinned("calculator-skin-pocket-programmer-landscape", "Pocket", ThemeMode.Light, 800, 390, prepare = { programmer.open = true; for (key in listOf("7", "NOT")) programmer.press(key) })
    skinned("calculator-skin-paper-small", "Paper", ThemeMode.Dark, 360, 592, prepare = { scientific = true })
    skinned("calculator-skin-till-roll", "Till roll", ThemeMode.Light, prepare = { press("="); for (key in listOf("8", "4", "÷", "7")) press(key); press("="); for (key in listOf("1", "9", "×", "3", "+", "4", "0")) press(key) })
    skinned("calculator-skin-till-roll-history", "Till roll", ThemeMode.Dark, prepare = { press("="); historyOpen = true })
    skinned("calculator-skin-numpad", "Numpad", ThemeMode.Light)
    skinned("calculator-skin-numpad-dark", "Numpad", ThemeMode.Dark, prepare = { scientific = true })
    skinned("calculator-skins", "Paper", ThemeMode.Light) { it.click("tools.look") }
    // One that somebody sent as a file: before it is added, among the others, and with a fault.
    // The sample with pictures of docs/skins, dropped onto the calculator as the ZIP file it is given to others as.
    fun workbench(name: String, mode: ThemeMode, width: Int = 390, height: Int = 800, scientific: Boolean = false, offered: Boolean = false) {
        val skins = dev.kpui.examples.apps.calculator.calculatorSkins(files = MemorySkins())
        val model = dev.kpui.examples.apps.calculator.CalculatorModel()
        for (key in listOf("1", "2", "5", "0", "×", "1", "5", "%")) model.press(key)
        model.scientific = scientific
        shot(name, width, height, mode, { dev.kpui.examples.apps.calculator.CalculatorView(model, dev.kpui.examples.apps.calculator.calculatorThemes(it), dev.kpui.examples.apps.calculator.NumberSymbols.English, skins) }) { window ->
            window.dropFiles("display.primary", files = listOf(zippedSkin("workbench")))
            window.settle()
            if (!offered) window.click("skin-add")
            window.settle()
        }
    }
    workbench("calculator-skin-workbench", ThemeMode.Light)
    workbench("calculator-skin-workbench-small", ThemeMode.Dark, 360, 640)
    workbench("calculator-skin-workbench-landscape", ThemeMode.Light, 800, 390)
    workbench("calculator-skin-workbench-scientific", ThemeMode.Light, scientific = true)
    workbench("calculator-skin-workbench-offer", ThemeMode.Light, offered = true)
    // What a user changes about a skin: the page for it, a colour with its sliders, one that could not be read, and what came of it.
    fun adjusting(window: HeadlessWindow) {
        window.click("tools.look")
        window.click("adjust-skin")
        window.settle()
    }
    fun adjusted(window: HeadlessWindow, color: String, code: String) {
        window.click("adjust-color-$color")
        window.settle()
        window.click("adjust-code")
        window.window.keyDown("a", Modifiers(control = true))
        window.window.textInput(code)
        window.settle()
    }
    skinned("calculator-skin-adjust", "Pocket", ThemeMode.Light, interact = ::adjusting)
    skinned("calculator-skin-adjust-color", "Pocket", ThemeMode.Light) { adjusting(it); adjusted(it, "accent", "#6fd0c0") }
    skinned("calculator-skin-adjust-unreadable", "Paper", ThemeMode.Dark) { adjusting(it); adjusted(it, "window", "#8a8a90") }
    skinned("calculator-skin-adjust-small", "Paper", ThemeMode.Light, 360, 640) { adjusting(it); adjusted(it, "window", "#8a8a90") }
    skinned("calculator-skin-adjusted", "Pocket", ThemeMode.Light) {
        adjusting(it)
        for ((color, code) in listOf("window" to "#1d2b3a", "surface" to "#2f4257", "accent" to "#6fd0c0")) { adjusted(it, color, code); it.click("adjust-color-$color") }
        it.click("adjust-done")
        it.window.keyDown(Keys.Escape)
    }
    // The workshop: a part that is picked, one that is carried to another, the text with a fault, the colours, and a wide window.
    fun making(window: HeadlessWindow) {
        window.click("tools.look")
        window.click("make-skin")
        window.settle()
    }
    fun carried(window: HeadlessWindow, from: String, to: String) {
        fun middle(key: String) = window.find { it.key == "part-$key" }.single().bounds.center
        val (start, end) = middle(from) to middle(to)
        window.window.mouseDown(start.x, start.y)
        for (step in 1..4) window.window.mouseMove(start.x + (end.x - start.x) * step / 4, start.y + (end.y - start.y) * step / 4)
        window.renderFrame()
    }
    fun faulty(window: HeadlessWindow) {
        making(window)
        window.click("part-keypad.equals")
        window.settle()
        window.click("part-tool-swap")
        window.click("part-tools.look")
        window.settle()
    }
    skinned("calculator-skin-workshop", "Paper", ThemeMode.Light) { making(it); it.click("part-keypad.equals") }
    skinned("calculator-skin-workshop-drag", "Pocket", ThemeMode.Dark) { making(it); carried(it, "keypad.equals", "keypad.clear") }
    skinned("calculator-skin-workshop-start", "kpui", ThemeMode.Light, interact = ::making)
    // A swap that does not fit: the long display where a small button was.
    skinned("calculator-skin-workshop-fault", "Paper", ThemeMode.Light) {
        making(it)
        carried(it, "display.primary", "keypad.digit.7")
        val end = it.find { one -> one.key == "part-keypad.digit.7" }.single().bounds.center
        it.window.mouseUp(end.x, end.y)
    }
    skinned("calculator-skin-workshop-small", "Paper", ThemeMode.Light, 360, 640, interact = ::faulty)
    skinned("calculator-skin-workshop-colours", "Paper", ThemeMode.Light) { making(it); it.clickText("Colours") }
    skinned("calculator-skin-workshop-text", "Paper", ThemeMode.Light) { faulty(it); it.clickText("Text") }
    skinned("calculator-skin-workshop-name", "Paper", ThemeMode.Light) { making(it); it.clickText("Name") }
    skinned("calculator-skin-workshop-wide", "Paper", ThemeMode.Light, 1280, 860) { making(it); it.click("part-display.primary"); it.clickText("Text", within = "workshop-pages") }
    fun sent(window: HeadlessWindow, file: PickedFile = harbour("calculator", HARBOUR_KEYS)) {
        window.dropFiles("display.primary", files = listOf(file))
        window.settle()
    }
    fun added(window: HeadlessWindow) {
        sent(window)
        window.click("skin-add")
        window.settle()
        window.click("tools.look")
    }
    skinned("calculator-skin-offer", "kpui", ThemeMode.Light) { sent(it) }
    skinned("calculator-skin-added-dark", "kpui", ThemeMode.Dark, interact = ::added)
    skinned("calculator-skin-added-tablet", "kpui", ThemeMode.Light, 900, 1000, interact = ::added)
    skinned("calculator-skin-removed", "kpui", ThemeMode.Light) { window ->
        added(window)
        window.settle()
        window.click("remove-com.example.harbour")
    }
    skinned("calculator-skin-fault", "kpui", ThemeMode.Light) { sent(it, harbour("calculator", HARBOUR_KEYS.replace("\"keypad.sign\"", "\"keypad.sing\""), ink = "#e0e6ea")) }
    // The unit converter: a value typed, its result in the other unit, the categories as chips
    // and the digit keys under it.
    run {
        val model = dev.kpui.examples.apps.calculator.CalculatorModel()
        model.converter.open = true
        for (key in listOf("2", "5", "0")) model.converter.press(key)
        shot("calculator-converter", 390, 800, ThemeMode.Light, { dev.kpui.examples.apps.calculator.CalculatorView(model, dev.kpui.examples.apps.calculator.calculatorThemes(it), dev.kpui.examples.apps.calculator.NumberSymbols.English) }) {}
        shot("calculator-converter-landscape", 800, 390, ThemeMode.Light, { dev.kpui.examples.apps.calculator.CalculatorView(model, dev.kpui.examples.apps.calculator.calculatorThemes(it), dev.kpui.examples.apps.calculator.NumberSymbols.English) }) {}
    }

    // The clock (W1): alarms, the alarm's editor with its dial, the world clock, the stopwatch
    // with laps, the timer running and its keys, and an alarm that rings.
    fun clock(name: String, mode: ThemeMode, setUp: (dev.kpui.examples.apps.clock.ClockModel, dev.kpui.examples.apps.clock.SetClockTime) -> Unit, ringing: Boolean = false, is24Hour: Boolean = true, width: Int = 390, height: Int = 800, hand: (HeadlessWindow) -> Unit = {}) {
        val vienna = java.util.TimeZone.getTimeZone("Europe/Vienna")
        // Saturday, 5 December 2026, 9:41 in Vienna.
        val time = dev.kpui.examples.apps.clock.SetClockTime(dev.kpui.examples.apps.SampleDates.DEC_6_2026_NOON - 86_400_000L - (3 * 60 - 41) * 60_000L - 3_600_000L, vienna, is24Hour)
        val model = dev.kpui.examples.apps.clock.ClockModel(dev.kpui.SettingsStore.inMemory(), time)
        setUp(model, time)
        model.tick()
        shot(name, width, height, mode, {
            if (ringing) dev.kpui.examples.apps.clock.RingingView(model, dev.kpui.examples.apps.clock.clockThemes(it))
            else dev.kpui.examples.apps.clock.ClockView(model, dev.kpui.examples.apps.clock.clockThemes(it))
        }) { window ->
            hand(window)
            window.advance(dev.kpui.Nav.SLIDE_MILLIS.toLong())
            window.renderFrame()
            window.advance(0)
        }
    }
    fun dev.kpui.examples.apps.clock.ClockModel.someAlarms() {
        requestAlarm(6, 30, dev.kpui.examples.apps.clock.Alarm.WEEKDAYS, "Work", skipUi = true)
        requestAlarm(9, 0, dev.kpui.examples.apps.clock.Alarm.WEEKEND, skipUi = true)
        requestAlarm(14, 15, label = "Pick up the bread", skipUi = true)
        requestAlarm(22, 45, dev.kpui.examples.apps.clock.Alarm.EVERY_DAY, "Bed", skipUi = true)
        setOn(alarms.first { it.hour == 22 }, false)
    }
    clock("clock-alarms", ThemeMode.Light, { m, _ -> m.someAlarms() })
    clock("clock-alarms-dark", ThemeMode.Dark, { m, _ -> m.someAlarms() })
    // The same beside a rail: on a phone held sideways, and in a desktop's window with the rail narrow and wide.
    for (mode in listOf(ThemeMode.Light, ThemeMode.Dark)) {
        val dark = if (mode == ThemeMode.Dark) "-dark" else ""
        clock("clock-sideways$dark", mode, { m, _ -> m.someAlarms() }, width = 800, height = 360)
        clock("clock-wide$dark", mode, { m, _ -> m.someAlarms() }, width = 900, height = 640)
        clock("clock-wide-expanded$dark", mode, { m, _ -> m.someAlarms() }, width = 900, height = 640) { it.click("navigation-menu"); it.settle() }
    }
    clock("clock-edit", ThemeMode.Light, { m, _ -> m.someAlarms(); m.edit(m.alarms.first()) })
    for (mode in listOf(ThemeMode.Light, ThemeMode.Dark)) {
        clock("clock-edit-wheels" + if (mode == ThemeMode.Dark) "-dark" else "", mode, { m, _ ->
            m.someAlarms()
            m.timeInput = dev.kpui.examples.apps.clock.TimeInput.Wheels
            m.edit(m.alarms.first())
        })
    }
    clock("clock-world", ThemeMode.Light, { m, _ ->
        m.tab = dev.kpui.examples.apps.clock.ClockTab.World
        listOf("America/New_York", "Asia/Tokyo", "Europe/London", "Australia/Sydney").forEach(m::addCity)
    })
    // One taken off the list, with the way back.
    clock("clock-world-removed", ThemeMode.Light, { m, _ ->
        m.tab = dev.kpui.examples.apps.clock.ClockTab.World
        listOf("America/New_York", "Asia/Tokyo", "Europe/London", "Australia/Sydney").forEach(m::addCity)
    }) { window ->
        window.click("city-Asia/Tokyo")
        window.settle()
        window.clickText("Remove")
        window.settle()
    }
    clock("clock-stopwatch-dark", ThemeMode.Dark, { m, t ->
        m.tab = dev.kpui.examples.apps.clock.ClockTab.Stopwatch
        m.stopwatchToggle()
        for (lap in listOf(62_310L, 58_920L, 61_040L)) { t.millis += lap; m.tick(); m.lap() }
        t.millis += 23_470L
    })
    clock("clock-timer", ThemeMode.Light, { m, t ->
        m.tab = dev.kpui.examples.apps.clock.ClockTab.Timer
        "1000".forEach { m.timerKey(it.toString()) }
        m.timerStart()
        t.millis += 3 * 60_000L + 12_000L
    })
    clock("clock-timer-keys", ThemeMode.Light, { m, _ ->
        m.tab = dev.kpui.examples.apps.clock.ClockTab.Timer
        "130".forEach { m.timerKey(it.toString()) }
    })
    clock("clock-ringing", ThemeMode.Dark, { m, t ->
        m.requestAlarm(9, 42, label = "Tea", skipUi = true)
        t.millis += 60_000L
        m.fire()
    }, ringing = true)
    clock("clock-ringing-12-hours", ThemeMode.Dark, { m, t ->
        // 12:43 PM, as wide as a time gets.
        t.millis += (3 * 60 + 1) * 60_000L
        m.requestAlarm(12, 43, label = "Tea", skipUi = true)
        t.millis += 60_000L
        m.fire()
    }, ringing = true, is24Hour = false)

    // The calendar (W12): its four pages on a phone, the month and the week on a wide window, an
    // event with its editor, the calendars, and an event's alarm among the clock's.
    fun calendar(name: String, width: Int, height: Int, mode: ThemeMode, page: dev.kpui.examples.apps.calendar.CalendarPage, hand: (HeadlessWindow) -> Unit = {}, step: (dev.kpui.examples.apps.calendar.CalendarModel) -> Unit = {}) {
        // Wednesday, 2 December 2026, 9:41.
        val today = dev.kpui.CalendarDate(2026, 12, 2).epochDay
        val time = dev.kpui.examples.apps.clock.SetClockTime((today * 1440 + 9 * 60 + 41) * 60_000L)
        val model = dev.kpui.examples.apps.calendar.CalendarModel(dev.kpui.examples.apps.calendar.MemoryCalendars.sample(today), object : PlatformAsker {
            override suspend fun <A> ask(request: PlatformRequest<A>): A = request.fallback
            override suspend fun openSettings() {}
        }, time)
        shot(name, width, height, mode, { dev.kpui.examples.apps.calendar.CalendarView(model, dev.kpui.examples.apps.calendar.calendarThemes(it)) }) { window ->
            model.resume()
            if (page != model.page) model.openPage(page)
            window.advance(0)
            step(model)
            // A file is read on a thread of its own.
            if (name.startsWith("calendar-file")) while (model.importing?.there == null) { Thread.sleep(5); window.advance(0) }
            window.renderFrame()
            window.advance(dev.kpui.Nav.SLIDE_MILLIS.toLong())
            hand(window)
        }
    }
    // An event under the finger, on its way to another day.
    for (mode in listOf(ThemeMode.Light, ThemeMode.Dark)) {
        calendar("calendar-drag" + if (mode == ThemeMode.Dark) "-dark" else "", 390, 800, mode, dev.kpui.examples.apps.calendar.CalendarPage.Week, hand = { window ->
            window.renderFrame()
            val block = window.boundsOf("block-e12-${(dev.kpui.CalendarDate(2026, 12, 2).epochDay * 24 + 14) * 60 + 30}")
            val at = dev.kpui.Point(block.center.x, block.y + 10f)
            window.window.touchDown(0, at.x, at.y, 0)
            window.advance(600)
            window.renderFrame()
            window.window.touchMove(0, at.x + 45f, at.y + 60f, 700)
        })
    }
    for (page in dev.kpui.examples.apps.calendar.CalendarPage.entries) {
        val name = "calendar-" + page.name.lowercase()
        calendar(name, 390, 800, ThemeMode.Light, page)
        calendar("$name-dark", 390, 800, ThemeMode.Dark, page)
    }
    // Its home-screen widget as it is added, larger, in two cells by two, and with nothing to show.
    for (dark in listOf(false, true)) {
        val today = dev.kpui.CalendarDate(2026, 12, 2).epochDay
        val now = today * 1440 + 9 * 60 + 41
        val source = dev.kpui.examples.apps.calendar.MemoryCalendars.sample(today)
        val (events, colors) = kotlinx.coroutines.runBlocking { source.events(today, today + 90) to source.calendars().associate { it.id to it.color } }
        shot("calendar-widgets" + if (dark) "-dark" else "", 390, 850, ThemeMode.Light, {
            object : View() {
                override fun render() = div {
                    col(); sizeFull(); bg(if (dark) rgb(0x2B3A55) else rgb(0xF6C9CF)); p(20.px); gap(20.px)
                    for ((w, h) in listOf(350 to 170, 350 to 270, 165 to 165, 350 to 110)) {
                        val plan = dev.kpui.examples.apps.calendar.CalendarWidgetPlan.of(events, now, w.toFloat(), h.toFloat(), true) { colors.getValue(it.calendar) }
                        div { w(w.px); h(h.px); flexNone(); child(dev.kpui.examples.apps.calendar.CalendarWidget(plan.takeIf { h != 110 }, dark)) }
                    }
                }
            }
        }) {}
    }
    // A file of events that another app sent.
    for (mode in listOf(ThemeMode.Light, ThemeMode.Dark)) {
        fun event(uid: String, title: String, day: Int, vararg more: String) =
            (listOf("BEGIN:VEVENT", "UID:$uid", "SUMMARY:$title", "DTSTART:202612${day.toString().padStart(2, '0')}T080000", "DTEND:202612${day.toString().padStart(2, '0')}T094000") + more + "END:VEVENT").joinToString("\n")
        val file = listOf(
            "BEGIN:VCALENDAR\nVERSION:2.0", event("a", "Maths exam", 10, "LOCATION:Room 210"), event("b", "Physics lab", 11, "RRULE:FREQ=WEEKLY;COUNT=6", "LOCATION:Lab 3"),
            event("c", "Open day", 12).replace("T080000", "").replace("T094000", "").replace("DTEND:20261212", "DTEND:20261213"), "END:VCALENDAR",
        ).joinToString("\n")
        calendar("calendar-file" + if (mode == ThemeMode.Dark) "-dark" else "", 390, 800, mode, dev.kpui.examples.apps.calendar.CalendarPage.Month) { model ->
            model.importFile("school.ics") { file.encodeToByteArray() }
        }
    }
    calendar("calendar-month-wide", 1100, 720, ThemeMode.Light, dev.kpui.examples.apps.calendar.CalendarPage.Month)
    calendar("calendar-sideways", 844, 390, ThemeMode.Light, dev.kpui.examples.apps.calendar.CalendarPage.Week)
    calendar("calendar-week-wide-dark", 1100, 720, ThemeMode.Dark, dev.kpui.examples.apps.calendar.CalendarPage.Week)
    fun dev.kpui.examples.apps.calendar.CalendarModel.dentist() = open(on(today).first { it.title == "Dentist" })
    calendar("calendar-event", 390, 800, ThemeMode.Light, dev.kpui.examples.apps.calendar.CalendarPage.Month) { it.dentist() }
    calendar("calendar-new", 390, 800, ThemeMode.Light, dev.kpui.examples.apps.calendar.CalendarPage.Month) { model ->
        model.newEvent()
        model.editor!!.apply { setTitle("Guitar lesson"); repeatBy(dev.kpui.examples.apps.calendar.RepeatUnit.Week); ring = 60 }
    }
    // More than one notification, and one at a time that no list has.
    calendar("calendar-notifications", 390, 800, ThemeMode.Light, dev.kpui.examples.apps.calendar.CalendarPage.Month) { model ->
        model.newEvent()
        model.editor!!.apply { setTitle("Flight to Lisbon"); notifyBefore(180); notifyBefore(1440, 1) }
    }
    calendar("calendar-notification-custom-dark", 390, 800, ThemeMode.Dark, dev.kpui.examples.apps.calendar.CalendarPage.Month, hand = {
        it.click("edit-notify"); it.advance(400); it.clickText("Custom…"); it.advance(400)
    }) { model ->
        model.newEvent()
        model.editor!!.apply { setTitle("Flight to Lisbon"); notifyBefore(180) }
    }
    calendar("calendar-notification-custom-days", 390, 800, ThemeMode.Light, dev.kpui.examples.apps.calendar.CalendarPage.Month, hand = {
        it.click("edit-notify"); it.advance(400); it.clickText("Custom…"); it.advance(400)
    }) { model ->
        model.newEvent()
        model.editor!!.apply { setTitle("Flight to Lisbon"); setAllDay(true); notifyBefore(900) }
    }
    // An event's own colour, chosen, and what the calendar looks like with some.
    for (mode in ThemeMode.entries) calendar("calendar-event-color" + if (mode == ThemeMode.Dark) "-dark" else "", 390, 800, mode, dev.kpui.examples.apps.calendar.CalendarPage.Month, hand = {
        it.click("edit-color"); it.advance(400); it.window.scroll(195f, 600f, 0f, 300f); it.advance(400)
    }) { model ->
        model.newEvent()
        model.editor!!.apply { setTitle("Flight to Lisbon"); setColor(if (mode == ThemeMode.Dark) null else 0xDC143C) }
    }
    // The way to another month under the month's name, and to a day in the week.
    calendar("calendar-go-to-month", 390, 800, ThemeMode.Light, dev.kpui.examples.apps.calendar.CalendarPage.Month, hand = { it.click("go-to"); it.advance(400) })
    calendar("calendar-go-to-day-dark", 390, 800, ThemeMode.Dark, dev.kpui.examples.apps.calendar.CalendarPage.Week, hand = { it.click("go-to"); it.advance(400) })
    // The month on the whole page of a phone.
    for (mode in ThemeMode.entries) calendar("calendar-month-large" + if (mode == ThemeMode.Dark) "-dark" else "", 390, 800, mode, dev.kpui.examples.apps.calendar.CalendarPage.Month) { it.showLargeMonth(true) }
    // A title that says when it is, and what is taken over from it.
    for (mode in ThemeMode.entries) calendar("calendar-quick" + if (mode == ThemeMode.Dark) "-dark" else "", 390, 800, mode, dev.kpui.examples.apps.calendar.CalendarPage.Month) { model ->
        model.newEvent()
        model.editor!!.setTitle("Dentist Friday 15:30 for 45 min")
    }
    // The time an event starts, on its two wheels.
    calendar("calendar-time-dark", 390, 800, ThemeMode.Dark, dev.kpui.examples.apps.calendar.CalendarPage.Month) { model ->
        model.newEvent()
        model.editor!!.apply { setTitle("Guitar lesson"); pick(dev.kpui.examples.apps.calendar.Picking.StartTime) }
    }
    // A task that is due again every week, and the editor on one that gets a day.
    calendar("calendar-task", 390, 800, ThemeMode.Light, dev.kpui.examples.apps.calendar.CalendarPage.Tasks) { model -> model.open(model.openTasks.first { it.repeats }) }
    calendar("calendar-task-new", 390, 800, ThemeMode.Dark, dev.kpui.examples.apps.calendar.CalendarPage.Tasks) { model ->
        model.newTask()
        model.editor!!.apply { setTitle("Hand in the form"); setDated(true) }
    }
    calendar("calendar-calendars", 390, 800, ThemeMode.Dark, dev.kpui.examples.apps.calendar.CalendarPage.Month) { it.nav.push(dev.kpui.examples.apps.calendar.CalendarScreen.Calendars) }
    // The step counter (W13): a day under way and one that reached its goal, the settings, the
    // first evening, and what is said before Android is asked.
    fun steps(name: String, mode: ThemeMode, width: Int = 390, height: Int = 800, model: (dev.kpui.examples.apps.clock.SetClockTime) -> dev.kpui.examples.apps.steps.StepsModel = { dev.kpui.examples.apps.steps.SampleSteps.model(it) }, access: dev.kpui.examples.apps.AccessModel? = null, step: (dev.kpui.examples.apps.steps.StepsModel) -> Unit = {}) {
        // Wednesday, 2 December 2026, 16:41.
        val time = dev.kpui.examples.apps.clock.SetClockTime((dev.kpui.CalendarDate(2026, 12, 2).epochDay * 1440 + 16 * 60 + 41) * 60_000L)
        val steps = model(time)
        shot(name, width, height, mode, { dev.kpui.examples.apps.steps.StepsView(steps, access, dev.kpui.examples.apps.steps.stepsThemes(it)) }) { window ->
            steps.resume()
            access?.check()
            window.advance(0)
            step(steps)
            window.renderFrame()
            window.advance(1000)
        }
    }
    steps("steps", ThemeMode.Light)
    steps("steps-dark", ThemeMode.Dark)
    steps("steps-reached", ThemeMode.Light) { model -> model.show(model.best()!!.day) }
    steps("steps-wide-dark", ThemeMode.Dark, width = 900, height = 1080)
    steps("steps-settings", ThemeMode.Light) { it.nav.push(dev.kpui.examples.apps.steps.StepsScreen.Settings) }
    steps("steps-first-day", ThemeMode.Light, model = { time ->
        dev.kpui.examples.apps.steps.StepsModel(SettingsStore.inMemory(), time).apply {
            count(true)
            read(dev.kpui.examples.apps.steps.StepReading(48_210, time.millis - 3 * 3_600_000L))
            read(dev.kpui.examples.apps.steps.StepReading(49_830, time.millis - 3_600_000L))
        }
    })
    steps("steps-asking", ThemeMode.Light, model = { dev.kpui.examples.apps.steps.StepsModel(time = it) }, access = dev.kpui.examples.apps.AccessModel(
        dev.kpui.examples.apps.Need(listOf("steps")),
        object : PlatformAsker {
            @Suppress("UNCHECKED_CAST")
            override suspend fun <A> ask(request: PlatformRequest<A>): A =
                dev.kpui.PermissionAnswer((request as dev.kpui.PermissionRequest).permissions.associateWith { dev.kpui.PermissionState.Denied }) as A
            override suspend fun openSettings() {}
        },
    ))
    // kpui Health around it: the overview, before Android is asked for the screen time, the screen
    // time's page, and the settings.
    fun health(name: String, mode: ThemeMode, width: Int = 390, height: Int = 800, allowed: Boolean = true, step: (dev.kpui.examples.apps.health.HealthModel) -> Unit = {}) {
        val time = dev.kpui.examples.apps.clock.SetClockTime((dev.kpui.CalendarDate(2026, 12, 2).epochDay * 1440 + 16 * 60 + 41) * 60_000L)
        val health = dev.kpui.examples.apps.health.SampleUse.model(time, platform = dev.kpui.examples.apps.health.SampleUse(time, allowed))
        shot(name, width, height, mode, { dev.kpui.examples.apps.health.HealthView(health, null, dev.kpui.examples.apps.health.healthThemes(it)) }) { window ->
            health.resume()
            window.advance(0)
            step(health)
            window.renderFrame()
            window.advance(1000)
        }
    }
    health("health", ThemeMode.Light)
    health("health-dark", ThemeMode.Dark)
    health("health-asking", ThemeMode.Light, allowed = false)
    health("health-screen-time", ThemeMode.Light, height = 1400) { it.nav.push(dev.kpui.examples.apps.health.HealthScreen.ScreenTime) }
    health("health-screen-time-dark", ThemeMode.Dark) { it.nav.push(dev.kpui.examples.apps.health.HealthScreen.ScreenTime); it.show(it.today - 3) }
    health("health-screen-time-asking", ThemeMode.Light, allowed = false) { it.nav.push(dev.kpui.examples.apps.health.HealthScreen.ScreenTime) }
    health("health-steps", ThemeMode.Light) { it.nav.push(dev.kpui.examples.apps.health.HealthScreen.Steps) }
    health("health-settings", ThemeMode.Light, height = 1100) { it.nav.push(dev.kpui.examples.apps.health.HealthScreen.Settings) }
    // The steps' home-screen widget as it is added, in two cells by two, in one row, and before it counts.
    for (dark in listOf(false, true)) {
        val time = dev.kpui.examples.apps.clock.SetClockTime((dev.kpui.CalendarDate(2026, 12, 2).epochDay * 1440 + 16 * 60 + 41) * 60_000L)
        val says = dev.kpui.examples.apps.steps.StepsWidgetContent.of(dev.kpui.examples.apps.steps.SampleSteps.model(time))
        val none = dev.kpui.examples.apps.steps.StepsWidgetContent.of(dev.kpui.examples.apps.steps.StepsModel(time = time))
        shot("steps-widgets" + if (dark) "-dark" else "", 390, 850, ThemeMode.Light, {
            object : View() {
                override fun render() = div {
                    col(); sizeFull(); bg(if (dark) rgb(0x2B3A55) else rgb(0xF6C9CF)); p(20.px); gap(20.px)
                    for ((w, h) in listOf(350 to 170, 165 to 165, 350 to 110, 165 to 72, 350 to 72, 350 to 71)) {
                        div { w(w.px); h(h.px); flexNone(); child(dev.kpui.examples.apps.steps.StepsWidget(if (h == 71) none else says, w.toFloat(), h.toFloat(), dark)) }
                    }
                }
            }
        }) {}
    }
    // The calendars that a desktop keeps itself, and where they are kept in step with a server.
    fun ownCalendar(name: String, width: Int, height: Int, mode: ThemeMode, step: (HeadlessWindow, dev.kpui.examples.apps.calendar.CalendarModel) -> Unit) {
        val today = dev.kpui.CalendarDate(2026, 12, 2).epochDay
        val time = dev.kpui.examples.apps.clock.SetClockTime((today * 1440 + 9 * 60 + 41) * 60_000L)
        val folder = kotlin.io.path.createTempDirectory("kpui-calendars").toFile()
        val stored = dev.kpui.examples.apps.calendar.StoredCalendars(dev.kpui.examples.platform.JavaFolder(folder), { java.util.TimeZone.getTimeZone("UTC") }, starting = dev.kpui.examples.apps.calendar.CalendarSync.first)
        // A calendar that a city publishes, beside them.
        val bins = "BEGIN:VCALENDAR\r\nVERSION:2.0\r\nX-WR-CALNAME:Waste collection\r\nBEGIN:VEVENT\r\nUID:1\r\nSUMMARY:Paper\r\n" +
            "DTSTART;VALUE=DATE:20261203\r\nRRULE:FREQ=WEEKLY;INTERVAL=2\r\nEND:VEVENT\r\nEND:VCALENDAR\r\n"
        val web = dev.kpui.examples.apps.calendar.SubscribedCalendars(
            java.io.File(folder, dev.kpui.examples.apps.calendar.SubscribedCalendars.FOLDER),
            { _, _ -> dev.kpui.examples.apps.calendar.FetchedCalendar(bins.encodeToByteArray()) }, { java.util.TimeZone.getTimeZone("UTC") }, time::now,
        )
        kotlinx.coroutines.runBlocking {
            stored.saveCalendar(null, "School", 0x3367D6)
            stored.saveCalendar(null, "Family", 0xB2475E)
            web.subscribe("webcal://city.example.org/waste.ics")
        }
        val source = dev.kpui.examples.apps.calendar.JoinedCalendars.withSubscriptions(stored, web)
        val backend = dev.kpui.backend.Backend(SettingsStore.inMemory(), dev.kpui.backend.DeviceInfo("Desktop", "linux"), dev.kpui.backend.MemoryVault())
        val sync = dev.kpui.examples.apps.calendar.CalendarSync(stored, backend, dev.kpui.backend.MemorySyncStore(), listen = false)
        val model = dev.kpui.examples.apps.calendar.CalendarModel(source, object : PlatformAsker {
            override suspend fun <A> ask(request: PlatformRequest<A>): A = request.fallback
            override suspend fun openSettings() {}
        }, time, platform = dev.kpui.examples.apps.calendar.RecordedCalendarPlatform(canNotify = false), hasOwn = { true }, subscriptions = web)
        shot(name, width, height, mode, { dev.kpui.examples.apps.calendar.CalendarView(model, dev.kpui.examples.apps.calendar.calendarThemes(it), sync) }) { window ->
            model.resume()
            // The folder is read on another thread.
            val end = System.currentTimeMillis() + 5_000
            while (model.calendars.size < 4 && System.currentTimeMillis() < end) { Thread.sleep(5); window.advance(0) }
            step(window, model)
            window.renderFrame()
            window.advance(dev.kpui.Nav.SLIDE_MILLIS.toLong())
        }
        folder.deleteRecursively()
    }
    ownCalendar("calendar-own", 390, 800, ThemeMode.Light) { _, model -> model.nav.push(dev.kpui.examples.apps.calendar.CalendarScreen.Calendars) }
    ownCalendar("calendar-own-name-dark", 390, 800, ThemeMode.Dark) { window, model ->
        model.nav.push(dev.kpui.examples.apps.calendar.CalendarScreen.Calendars)
        window.advance(dev.kpui.Nav.SLIDE_MILLIS.toLong())
        window.click("new-calendar")
    }
    ownCalendar("calendar-web-dark", 390, 800, ThemeMode.Dark) { _, model -> model.askSubscribe("webcal://school.example.org/4b.ics") }
    ownCalendar("calendar-sync", 390, 800, ThemeMode.Light) { _, model -> model.nav.push(dev.kpui.examples.apps.calendar.CalendarScreen.Account) }
    // The birthdays of the contacts: one of them, and what there is to set.
    for ((name, mode) in listOf("calendar-birthday" to ThemeMode.Light, "calendar-birthdays-dark" to ThemeMode.Dark)) {
        val today = dev.kpui.CalendarDate(2026, 12, 2).epochDay
        val settings = SettingsStore.inMemory()
        val birthdays = dev.kpui.examples.apps.calendar.BirthdayCalendar(object : dev.kpui.examples.apps.calendar.BirthdaySource {
            override suspend fun all() = listOf("Anna Berger" to "1996-12-04", "Ben" to "--12-02", "Grandma" to "1948-12-20").map { (who, born) -> dev.kpui.examples.apps.calendar.Birthday.of(who, who, born)!! }
        }, settings).also { it.add() }
        val model = dev.kpui.examples.apps.calendar.CalendarModel(
            dev.kpui.examples.apps.calendar.JoinedCalendars.withBirthdays(dev.kpui.examples.apps.calendar.MemoryCalendars.sample(today), birthdays), object : PlatformAsker {
                override suspend fun <A> ask(request: PlatformRequest<A>): A = request.fallback
                override suspend fun openSettings() {}
            }, dev.kpui.examples.apps.clock.SetClockTime((today * 1440 + 9 * 60 + 41) * 60_000L), settings, birthdays = birthdays,
        )
        shot(name, 390, 800, mode, { dev.kpui.examples.apps.calendar.CalendarView(model, dev.kpui.examples.apps.calendar.calendarThemes(it)) }) { window ->
            model.resume()
            window.advance(0)
            if (mode == ThemeMode.Light) model.on(today + 2).first { it.title.startsWith("Anna") }.let(model::open) else model.nav.push(dev.kpui.examples.apps.calendar.CalendarScreen.Calendars)
            window.renderFrame()
            window.advance(dev.kpui.Nav.SLIDE_MILLIS.toLong())
            if (mode == ThemeMode.Dark) {
                window.click("name-birthdays:all")
                window.advance(1_000)
            }
        }
    }
    // Public holidays: where to choose them, and a December with two countries' of them.
    for ((name, mode) in listOf("calendar-holidays" to ThemeMode.Light, "calendar-holidays-dark" to ThemeMode.Dark, "calendar-holidays-month" to ThemeMode.Light)) {
        val today = dev.kpui.CalendarDate(2026, 12, 2).epochDay
        val settings = SettingsStore.inMemory()
        val holidays = dev.kpui.examples.apps.calendar.HolidayCalendar(settings, home = if (mode == ThemeMode.Dark) "DE" else "AT")
        val model = dev.kpui.examples.apps.calendar.CalendarModel(
            dev.kpui.examples.apps.calendar.JoinedCalendars.withHolidays(dev.kpui.examples.apps.calendar.MemoryCalendars.sample(today), holidays), object : PlatformAsker {
                override suspend fun <A> ask(request: PlatformRequest<A>): A = request.fallback
                override suspend fun openSettings() {}
            }, dev.kpui.examples.apps.clock.SetClockTime((today * 1440 + 9 * 60 + 41) * 60_000L), settings, holidays = holidays,
        )
        shot(name, 390, 800, mode, { dev.kpui.examples.apps.calendar.CalendarView(model, dev.kpui.examples.apps.calendar.calendarThemes(it)) }) { window ->
            model.resume()
            window.advance(0)
            if (name.endsWith("month")) {
                holidays.countries.first().let { model.showHolidays(it, true) }
            } else {
                model.nav.push(dev.kpui.examples.apps.calendar.CalendarScreen.Holidays)
                window.renderFrame()
                window.advance(dev.kpui.Nav.SLIDE_MILLIS.toLong())
                window.click(if (mode == ThemeMode.Dark) "holidays-DE-BY" else "holidays-AT")
            }
            window.advance(1_000)
        }
    }
    // The contacts that a desktop keeps itself.
    fun ownContacts(name: String, width: Int, height: Int, mode: ThemeMode, step: (HeadlessWindow, dev.kpui.examples.apps.phone.PhoneModel) -> Unit) {
        val folder = kotlin.io.path.createTempDirectory("kpui-contacts").toFile()
        val source = dev.kpui.examples.apps.contacts.stored.StoredContacts(dev.kpui.examples.platform.JavaFolder(folder))
        kotlinx.coroutines.runBlocking {
            fun number(text: String, label: String) = listOf(dev.kpui.examples.apps.contacts.DraftNumber(text, label))
            fun email(text: String, label: String) = listOf(dev.kpui.examples.apps.contacts.DraftEmail(text, label))
            source.save(dev.kpui.examples.apps.contacts.ContactDraft(null, "Anna Berg", number("+43 660 1234567", "Mobile"), true, email("anna@example.org", "Home")))
            source.save(dev.kpui.examples.apps.contacts.ContactDraft(null, "Ben Hoffmann", emails = email("ben@example.org", "Work")))
            source.save(dev.kpui.examples.apps.contacts.ContactDraft(null, "Clara Winter", number("01 2345678", "Home")))
        }
        val backend = dev.kpui.backend.Backend(SettingsStore.inMemory(), dev.kpui.backend.DeviceInfo("Desktop", "linux"), dev.kpui.backend.MemoryVault())
        val sync = dev.kpui.examples.apps.contacts.stored.ContactsSync(source, backend, dev.kpui.backend.MemorySyncStore(), listen = false)
        val model = dev.kpui.examples.apps.phone.PhoneModel(MadeUpPhone, source, contactsOnly = true)
        shot(name, width, height, mode, { dev.kpui.examples.apps.phone.PhoneView(model, dev.kpui.examples.apps.phone.phoneThemes(it), account = sync.account()) }) { window ->
            model.resume()
            // The folder is read on another thread.
            val end = System.currentTimeMillis() + 5_000
            while (model.contacts.contacts.size < 3 && System.currentTimeMillis() < end) { Thread.sleep(5); window.advance(0) }
            step(window, model)
            window.renderFrame()
            window.advance(dev.kpui.Nav.SLIDE_MILLIS.toLong())
        }
        folder.deleteRecursively()
    }
    ownContacts("contacts-own", 460, 760, ThemeMode.Light) { _, _ -> }
    ownContacts("contacts-own-page-dark", 460, 760, ThemeMode.Dark) { window, _ -> window.click(window.find { it.text == "Anna Berg" }.last()) }
    ownContacts("contacts-sync", 460, 760, ThemeMode.Light) { window, _ -> window.click("contacts-sync") }
    clock("clock-alarms-calendar", ThemeMode.Light, { m, _ ->
        m.requestAlarm(6, 30, dev.kpui.examples.apps.clock.Alarm.WEEKDAYS, "Work", skipUi = true)
        val today = dev.kpui.CalendarDate(2026, 12, 5).epochDay
        m.setLinked(listOf(
            dev.kpui.examples.apps.clock.LinkedAlarm("a@1", today + 1, 17, 0, "Dinner at Grandma's"),
            dev.kpui.examples.apps.clock.LinkedAlarm("b@1", today + 5, 7, 15, "Maths test"),
        ))
    })

    // A note that could not be written, over it and over the list.
    for ((name, mode, open) in listOf(Triple("notes-unsaved", ThemeMode.Light, true), Triple("notes-unsaved-list-dark", ThemeMode.Dark, false))) {
        val samples = dev.kpui.examples.apps.notes.SampleNotes
        val full = object : dev.kpui.examples.apps.notes.NoteStore by dev.kpui.examples.apps.notes.MemoryNoteStore(samples.notes, samples.trash) {
            override val unsaved = kotlinx.coroutines.flow.MutableStateFlow(
                dev.kpui.examples.apps.notes.Unsaved(setOf("shopping.md"), dev.kpui.examples.apps.reasonOf(java.io.IOException("No space left on device"))),
            )
        }
        val model = dev.kpui.examples.apps.notes.NotesModel(full)
        shot(name, 390, 800, mode, { dev.kpui.examples.apps.notes.NotesView(model, dev.kpui.examples.apps.notes.notesThemes(it)) }) { window ->
            model.start()
            window.advance(0)
            if (open) model.open(model.notes.first { it.name == "shopping.md" })
            window.advance(1_000)
        }
    }

    // The notes (W3): the list with pinned notes, a checklist open in the dark, and two
    // columns on a wide window; a note with Markdown to read, its table as a grid to write
    // in, its first toggle list folded away, and presented as slides; notes tinted in their
    // colours, in the list and open in the dark.
    fun notes(name: String, width: Int, height: Int, mode: ThemeMode, open: String? = null, read: Boolean = false, present: Int? = null, scroll: Float = 0f, fold: Boolean = false, colours: Map<String, dev.kpui.examples.apps.notes.NoteColor> = emptyMap(), taps: List<String> = emptyList(), title: String? = null, skin: String = "kpui", look: Boolean = false) {
        // A phone's, which hands notes to other apps.
        val model = dev.kpui.examples.apps.notes.NotesModel(platform = object : dev.kpui.examples.apps.notes.NotesPlatform {
            override val canShare get() = true
        })
        val skins = dev.kpui.examples.apps.notes.notesSkins().also { host -> host.choose(host.skins.first { it.name == skin }) }
        for ((note, colour) in colours) model.setColor(note, colour)
        shot(name, width, height, mode, { dev.kpui.examples.apps.notes.NotesView(model, dev.kpui.examples.apps.notes.notesThemes(it), skins = skins) }) { window ->
            if (look) skins.open()
            model.start()
            window.advance(0)
            if (open != null) {
                model.open(model.notes.first { it.name == open })
                window.advance(dev.kpui.Nav.SLIDE_MILLIS.toLong())
            }
            // A longer title, typed into the open note's field (W3).
            if (title != null) {
                model.draft?.editTitle(title)
                window.advance(0)
            }
            if (read) {
                model.readMode(true)
                window.advance(0)
            }
            // The scroll aims at the hitboxes of the last painted frame, which is still the
            // list until the open note is drawn.
            window.renderFrame()
            if (scroll > 0f) window.window.scroll(width / 2f, 400f, 0f, scroll)
            if (fold) {
                // The note's first toggle list folds the items under it away.
                window.window.find { it.key.toString().startsWith("md-tg-") }.firstOrNull()?.let { window.click(it.key.toString()) }
                window.advance(0)
                window.renderFrame()
            }
            // Taps on the open note, a frame apart: the insert button and its menus.
            for (key in taps) {
                window.click(key)
                window.advance(0)
                window.renderFrame()
            }
            if (present != null) {
                model.present()
                repeat(present) { model.turn(1) }
                window.advance(dev.kpui.Nav.SLIDE_MILLIS.toLong())
            }
        }
    }
    notes("notes", 390, 800, ThemeMode.Light)
    notes("notes-checklist-dark", 390, 800, ThemeMode.Dark, open = "trip.md")
    notes("notes-long-title", 390, 800, ThemeMode.Light, open = "trip.md", title = "Weekend in Salzburg, with a day at the lakes of the Salzkammergut")
    notes("notes-insert", 390, 800, ThemeMode.Light, open = "trip.md", taps = listOf("note.insert"))
    notes("notes-insert-components", 390, 800, ThemeMode.Dark, open = "trip.md", taps = listOf("note.insert", "insert-components"))
    notes("notes-wide", 900, 700, ThemeMode.Light)
    notes("notes-table", 390, 800, ThemeMode.Light, open = "talk.md", scroll = 500f)
    notes("notes-markdown", 390, 1400, ThemeMode.Light, open = "talk.md", read = true)
    notes("notes-markdown-dark", 390, 800, ThemeMode.Dark, open = "talk.md", read = true)
    notes("notes-fold", 390, 800, ThemeMode.Light, open = "talk.md", read = true, fold = true)
    notes("notes-present", 390, 800, ThemeMode.Light, open = "talk.md", present = 2)
    val tints = mapOf(
        "shopping.md" to dev.kpui.examples.apps.notes.NoteColor.Amber,
        "trip.md" to dev.kpui.examples.apps.notes.NoteColor.Blue,
        "soup.md" to dev.kpui.examples.apps.notes.NoteColor.Green,
        "ideas.md" to dev.kpui.examples.apps.notes.NoteColor.Pink,
    )
    notes("notes-coloured", 390, 800, ThemeMode.Light, colours = tints)
    notes("notes-coloured-dark", 390, 800, ThemeMode.Dark, open = "trip.md", colours = tints)
    // The same in the skins that come with them (docs/SKINS.md).
    for (skin in listOf("Paper", "Dock", "Index")) {
        val name = "notes-skin-${skin.lowercase()}"
        notes(name, 390, 800, ThemeMode.Light, skin = skin)
        notes("$name-open", 390, 800, ThemeMode.Light, open = "trip.md", skin = skin)
        notes("$name-read-dark", 390, 800, ThemeMode.Dark, open = "talk.md", read = true, skin = skin)
        notes("$name-coloured-dark", 390, 800, ThemeMode.Dark, colours = tints, skin = skin)
        notes("$name-wide", 900, 700, ThemeMode.Light, open = "trip.md", skin = skin)
        notes("$name-low", 800, 360, ThemeMode.Light, open = "trip.md", skin = skin, colours = tints)
    }
    notes("notes-skins", 390, 800, ThemeMode.Light, skin = "Dock", look = true)
    // The export: the list's menu, and the bar that says how it went.
    run {
        val model = dev.kpui.examples.apps.notes.NotesModel()
        shot("notes-export", 390, 800, ThemeMode.Light, { dev.kpui.examples.apps.notes.NotesView(model, dev.kpui.examples.apps.notes.notesThemes(it)) }) { window ->
            model.start()
            window.advance(0)
            window.click("list.menu")
            window.advance(0)
        }
    }
    // No syncing until one of the two is updated: an app too old for its server, and a server too old for the app.
    fun outdatedNotes(name: String, mode: ThemeMode, account: Boolean = false, age: dev.kpui.backend.FakeServer.() -> Unit) {
        val server = dev.kpui.backend.FakeServer { 1_796_000_000_000L }
        server.addUser("anna", "secret-password")
        val app = dev.kpui.backend.AppInfo("notes", "1.0.0", "Android") {}
        val backend = dev.kpui.backend.Backend(SettingsStore.inMemory(), dev.kpui.backend.DeviceInfo("Phone", "android"), dev.kpui.backend.MemoryVault(), app = app) { server.transport("Phone") }
        val model = dev.kpui.examples.apps.notes.NotesModel()
        val sync = dev.kpui.examples.apps.notes.NotesSync(model, backend, dev.kpui.backend.MemorySyncStore(), listen = false)
        shot(name, 390, 800, mode, { dev.kpui.examples.apps.notes.NotesView(model, dev.kpui.examples.apps.notes.notesThemes(it), sync) }) { window ->
            model.start()
            window.advance(0)
            kotlinx.coroutines.runBlocking {
                backend.signIn("kpui.example.org", "anna", "secret-password")
                server.age()
                sync.sync.syncNow()
            }
            if (account) model.openAccount()
            window.renderFrame()
            window.advance(dev.kpui.Nav.SLIDE_MILLIS.toLong())
        }
        sync.release()
    }
    outdatedNotes("notes-app-outdated", ThemeMode.Light) { contract = "1.2.0"; oldest = "1.0.0" }
    outdatedNotes("notes-app-outdated-account", ThemeMode.Light, account = true) { contract = "1.2.0"; oldest = "1.0.0" }
    outdatedNotes("notes-server-outdated-dark", ThemeMode.Dark) { contract = null; unknown += "notes" }
    notes("notes-present-wide", 1280, 720, ThemeMode.Light, open = "talk.md", present = 3)
    // The feedback button of every app (Feedback.kt), here the notes': its form, a bug filled in.
    run {
        val model = dev.kpui.examples.apps.notes.NotesModel()
        dev.kpui.examples.apps.Feedback.platform = "Android 17 (API 37, SM-S928B)"
        shot("feedback-form", 390, 800, ThemeMode.Light, { dev.kpui.examples.apps.notes.NotesView(model, dev.kpui.examples.apps.notes.notesThemes(it)) }) { window ->
            model.start()
            window.advance(0)
            window.click("feedback")
            window.advance(0)
            window.click("feedback-bug")
            window.window.clickText("What happened, and what did you expect?")
            window.window.textInput("The list jumps when I delete a note.")
            window.advance(300)
        }
        // Once the mail app has it: sending is still to be done there.
        shot("feedback-mailed", 390, 800, ThemeMode.Light, { dev.kpui.examples.apps.notes.NotesView(model, dev.kpui.examples.apps.notes.notesThemes(it)) }) { window ->
            window.advance(0)
            window.click("feedback")
            window.advance(0)
            window.window.clickText("What would you like the app to do?")
            window.window.textInput("A dark mode for the list of notes.")
            window.advance(300)
            window.click("feedback-send")
            window.advance(300)
        }
        // The same form where a build names the project's feedback service: it sends by itself.
        dev.kpui.examples.apps.Feedback.server = "https://feedback.example.org/reports"
        shot("feedback-service", 390, 800, ThemeMode.Dark, { dev.kpui.examples.apps.notes.NotesView(model, dev.kpui.examples.apps.notes.notesThemes(it)) }) { window ->
            window.advance(0)
            window.click("feedback")
            window.advance(0)
            window.window.clickText("What would you like the app to do?")
            window.window.textInput("A dark mode for the list of notes.")
            window.advance(300)
        }
        dev.kpui.examples.apps.Feedback.server = null
    }

    // The tools of the README: a log viewer and a database client.
    fun logs(name: String, width: Int, height: Int, mode: ThemeMode, act: (dev.kpui.examples.apps.logs.LogModel, HeadlessWindow) -> Unit = { _, _ -> }) {
        val model = dev.kpui.examples.apps.logs.LogModel("service.log")
        model.append(dev.kpui.examples.apps.logs.SampleLogs.text(5000))
        shot(name, width, height, mode, { dev.kpui.examples.apps.logs.LogsView(model, dev.kpui.examples.apps.logs.logsThemes(it)) }) { window ->
            window.advance(0)
            window.advance(0)
            act(model, window)
            window.advance(0)
            window.advance(0)
        }
    }
    logs("logs", 1200, 780, ThemeMode.Light)
    logs("logs-warnings-dark", 1200, 780, ThemeMode.Dark) { model, window ->
        window.click("level-warn")
        window.advance(0)
        window.advance(0)
        model.select(model.shown.indexOfFirst { model.line(it).message.contains("failed") })
    }
    logs("logs-phone", 390, 800, ThemeMode.Light) { model, _ -> model.filter("pool") }
    logs("logs-phone-cleared", 390, 800, ThemeMode.Light) { model, _ -> model.clear() }
    // Half of a tiled screen: too narrow for the levels beside the field, so they get a row of their own.
    logs("logs-half", 736, 780, ThemeMode.Light) { model, _ -> model.append(dev.kpui.examples.apps.logs.SampleLogs.text(15_000)) }
    // W11's next steps: a line looked at with its Copy button, pressed once.
    logs("logs-copy", 1200, 780, ThemeMode.Light) { model, window ->
        window.click("level-error")
        window.advance(0)
        window.advance(0)
        // One near the end, where the list stands, so that the line looked at is in the picture.
        model.select(model.shown.withIndex().filter { model.line(it.value).message.contains("failed") }.let { it[it.size - 3].index })
        window.advance(0)
        window.click("line-copy")
    }
    fun database(name: String, width: Int, height: Int, mode: ThemeMode, act: (dev.kpui.examples.apps.db.DbModel, HeadlessWindow) -> Unit) {
        // A real SQLite file, made with the sample tables, through JDBC.
        val model = dev.kpui.examples.apps.db.DbModel(JdbcDatabase(null), io = kotlinx.coroutines.Dispatchers.Unconfined, opener = JdbcDatabase::copyOf)
        shot(name, width, height, mode, { dev.kpui.examples.apps.db.DbView(model, dev.kpui.examples.apps.db.dbThemes(it)) }) { window ->
            model.start()
            window.advance(0)
            act(model, window)
            window.advance(0)
            window.advance(0)
        }
    }
    database("database", 1200, 780, ThemeMode.Light) { model, window ->
        window.click("table-contacts")
        window.advance(0)
        model.select(2 to 3)
    }
    database("database-query-dark", 1200, 780, ThemeMode.Dark) { model, _ ->
        model.sql = "SELECT folder, COUNT(*) AS notes, SUM(pinned) AS pinned,\n       MAX(changed) AS last_changed\nFROM notes GROUP BY folder ORDER BY notes DESC"
        model.run()
    }
    database("database-phone", 390, 800, ThemeMode.Light) { model, window ->
        window.click("table-notes")
    }
    // W11's next steps, on the real SQLite file: sorted by a column, and a cell edited where it
    // stands after another one was written.
    database("database-sorted", 1200, 780, ThemeMode.Light) { model, window ->
        window.click("table-contacts")
        window.advance(0)
        window.click("column-1")
        window.click("column-1")
        window.advance(0)
        model.select(model.rowAt(1) to 1)
    }
    database("database-edit-dark", 1200, 780, ThemeMode.Dark) { model, window ->
        window.click("table-contacts")
        window.advance(0)
        model.edit(1, 2)
        model.draft = "+43 676 0000000"
        model.commitEdit()
        window.advance(0)
        model.edit(2, 1)
        model.draft = "Clara Huber-Lang"
    }
    database("database-edit-phone", 390, 800, ThemeMode.Light) { model, window ->
        window.click("table-alarms")
        window.advance(0)
        model.edit(2, 3)
    }
    // The keys: a press in the grid, then Ctrl+End, which scrolls both ways to the last cell.
    database("database-keys-phone", 390, 800, ThemeMode.Light) { _, window ->
        window.click("table-notes")
        window.advance(0)
        window.click("rows")
        window.advance(0)
        window.window.keyDown(Keys.End, Modifiers(control = true))
        window.advance(0)
        window.window.keyDown(Keys.Up)
    }

    // The files (W4): the start, a folder with a selection, the paste bar, the trash, dark.
    fun files(name: String, width: Int, height: Int, mode: ThemeMode, step: (dev.kpui.examples.apps.files.FilesModel) -> Unit = {}) {
        val root = java.nio.file.Files.createTempDirectory("kpui-files").toFile()
        dev.kpui.examples.apps.files.SampleFiles.create(root, dev.kpui.examples.apps.SampleDates.DEC_6_2026_NOON)
        // The sample files are empty: made-up pictures stand for the photos and the videos.
        val source = dev.kpui.examples.apps.files.DiskFiles(root, io = kotlinx.coroutines.Dispatchers.Unconfined, pictures = { file, _ ->
            object : dev.kpui.ImageRequest() {
                override val key: Any = file.path
                override suspend fun load(width: Int, height: Int): Image =
                    fileSwatch(file.name.hashCode() and 0xFFFF, width, height)
            }
        })
        // A phone's, which hands files to other apps.
        val model = dev.kpui.examples.apps.files.FilesModel(source, dates = dev.kpui.examples.apps.SampleDates(), platform = object : dev.kpui.examples.apps.files.FilesPlatform {
            override val canShare get() = true
        })
        shot(name, width, height, mode, { dev.kpui.examples.apps.files.FilesView(model, dev.kpui.examples.apps.files.filesThemes(it)) }) { window ->
            model.start()
            window.advance(0)
            step(model)
            window.advance(dev.kpui.Nav.SLIDE_MILLIS.toLong())
            // Twice: the first frame asks for the previews it shows, the second draws them.
            repeat(2) {
                window.renderFrame()
                window.advance(0)
            }
        }
        root.deleteRecursively()
    }
    files("files", 390, 800, ThemeMode.Light)
    files("files-camera", 390, 800, ThemeMode.Light) { it.goTo("DCIM/Camera") }
    files("files-folder", 390, 800, ThemeMode.Light) { it.goTo("Download"); it.toggle("Download/train-tickets.pdf"); it.toggle("Download/kpui-gallery.apk") }
    files("files-search-selected", 390, 800, ThemeMode.Light) {
        it.query = "2026"
        it.itemsOf(dev.kpui.examples.apps.files.FilesScreen.Home)!!.take(2).forEach { file -> it.toggle(file.path) }
    }
    files("files-paste-dark", 390, 800, ThemeMode.Dark) { it.goTo("DCIM/Camera"); it.toggle("DCIM/Camera/20261205_183044.jpg"); it.takeSelection(move = true); it.goTo("Pictures") }
    // What was just moved to the trash, at once and with the way back.
    files("files-trashed", 390, 800, ThemeMode.Light) { it.goTo("Download"); it.toggle("Download/train-tickets.pdf"); it.toggle("Download/kpui-gallery.apk"); it.deleteSelection() }
    files("files-trash", 390, 800, ThemeMode.Light) { it.goTo("Download"); it.toggle("Download/train-tickets.pdf"); it.deleteSelection(); it.dismissMessage(); it.openTrash() }
    // The camera's folder as a grid, and the details of a folder (W4).
    files("files-grid", 390, 800, ThemeMode.Light) { it.goTo("DCIM/Camera"); if (!it.grid) it.toggleGrid() }
    files("files-details-dark", 390, 800, ThemeMode.Dark) {
        it.goTo("DCIM")
        it.showDetails(dev.kpui.examples.apps.files.FileItem("DCIM/Camera", folder = true, size = 0, modified = dev.kpui.examples.apps.SampleDates.DEC_6_2026_NOON))
    }

    // The weather (W5): made-up weather for two places at noon and in the evening, and the
    // list of places with a search.
    fun weather(
        name: String,
        mode: ThemeMode,
        at: Long,
        places: Boolean = false,
        search: String = "",
        units: dev.kpui.examples.apps.weather.WeatherUnits? = null,
        removed: Boolean = false,
    ) {
        val service = dev.kpui.examples.apps.weather.SampleWeather { at }
        val model = dev.kpui.examples.apps.weather.WeatherModel(service, clock = { at })
        shot(name, 390, 800, mode, { dev.kpui.examples.apps.weather.WeatherView(model, dev.kpui.examples.apps.weather.weatherThemes(it), animate = false) }) { window ->
            model.add(dev.kpui.examples.apps.weather.SampleWeather.PLACES[0])
            model.add(dev.kpui.examples.apps.weather.SampleWeather.PLACES[4])
            model.select(dev.kpui.examples.apps.weather.SampleWeather.PLACES[0])
            if (units != null) model.useUnits(units)
            window.advance(0)
            if (places) {
                model.openPlaces()
                window.advance(dev.kpui.Nav.SLIDE_MILLIS.toLong())
                if (search.isNotEmpty()) {
                    model.search(search)
                    window.advance(dev.kpui.examples.apps.weather.WeatherModel.SEARCH_DELAY_MILLIS + 10)
                }
                if (removed) model.remove(model.places.last())
            }
        }
    }
    val noon = dev.kpui.examples.apps.SampleDates.DEC_6_2026_NOON
    weather("weather", ThemeMode.Light, noon)
    weather("weather-dark", ThemeMode.Dark, noon + 8 * 3_600_000L)
    weather("weather-places", ThemeMode.Light, noon, places = true)
    weather("weather-search-dark", ThemeMode.Dark, noon, places = true, search = "Gr")
    weather("weather-place-removed", ThemeMode.Light, noon, places = true, removed = true)
    // Fahrenheit, miles an hour and inches (W5): the page, and the choices under the places.
    val us = dev.kpui.examples.apps.weather.WeatherUnits(
        dev.kpui.examples.apps.weather.TemperatureUnit.Fahrenheit,
        dev.kpui.examples.apps.weather.WindUnit.MilesPerHour,
        dev.kpui.examples.apps.weather.PrecipitationUnit.Inches,
    )
    weather("weather-fahrenheit", ThemeMode.Light, noon, units = us)
    weather("weather-units", ThemeMode.Light, noon, places = true, units = us)
    // Rain in the next two hours (W5): the card under the hours, in a shower.
    val shower = dev.kpui.examples.apps.weather.WeatherModel(dev.kpui.examples.apps.weather.SampleWeather { noon }, clock = { noon })
    shot("weather-rain", 390, 800, ThemeMode.Light, {
        dev.kpui.examples.apps.weather.WeatherView(shower, dev.kpui.examples.apps.weather.weatherThemes(it), animate = false)
    }) { window ->
        shower.add(dev.kpui.examples.apps.weather.SampleWeather.PLACES[4])
        window.advance(0)
        window.renderFrame()
        window.window.scroll(195f, 400f, 0f, 420f)
    }
    // The weather's notifications (W5): the switches under the places, two of them on, and the dial
    // for the hour of the day's weather.
    for ((label, mode, dial) in listOf(Triple("weather-notifications", ThemeMode.Light, false), Triple("weather-notifications-dark", ThemeMode.Dark, false), Triple("weather-notifications-time", ThemeMode.Light, true))) {
        val model = dev.kpui.examples.apps.weather.WeatherModel(
            dev.kpui.examples.apps.weather.SampleWeather { noon }, clock = { noon }, warningService = dev.kpui.examples.apps.weather.SampleWarnings { noon },
            planner = { _, _ -> },
        )
        shot(label, 390, 800, mode, { dev.kpui.examples.apps.weather.WeatherView(model, dev.kpui.examples.apps.weather.weatherThemes(it), animate = false) }) { window ->
            model.add(dev.kpui.examples.apps.weather.SampleWeather.PLACES[0])
            model.useNotices(dev.kpui.examples.apps.weather.NoticeChoices(summary = true, rain = true))
            model.openPlaces()
            window.advance(dev.kpui.Nav.SLIDE_MILLIS.toLong())
            window.renderFrame()
            // To the end of the page: the line under the switches says what they cost.
            window.scrollTo("notice-warnings")
            window.renderFrame()
            window.window.scroll(195f, 400f, 0f, 400f)
            if (dial) {
                window.renderFrame()
                window.click("notice-summary-time")
            }
        }
    }
    // The rain radar (W5): the way to it on the page, and its own page as a front comes in. Without
    // a map under the rain, which would come from a server.
    for ((label, mode) in listOf("weather-radar" to ThemeMode.Light, "weather-radar-dark" to ThemeMode.Dark, "top-weather-radar-light" to ThemeMode.Light, "top-weather-radar-dark" to ThemeMode.Dark)) {
        val radar = dev.kpui.examples.apps.weather.RadarModel(
            dev.kpui.examples.apps.weather.SampleRadar { noon }, { noon }, worker = kotlinx.coroutines.Dispatchers.Unconfined,
        )
        val model = dev.kpui.examples.apps.weather.WeatherModel(dev.kpui.examples.apps.weather.SampleWeather { noon }, clock = { noon }, radar = radar)
        shot(label, 390, 800, mode, { dev.kpui.examples.apps.weather.WeatherView(model, dev.kpui.examples.apps.weather.weatherThemes(it), animate = false) }) { window ->
            model.add(dev.kpui.examples.apps.weather.SampleWeather.PLACES[1])
            window.advance(0)
            model.openRadar()
            window.advance(dev.kpui.Nav.SLIDE_MILLIS.toLong())
            radar.show(6)
        }
    }
    // The day's scene behind the weather, through a day: its hours side by side in one picture
    // each, for a look at all of them.
    for ((label, hour) in listOf("0700" to -6.0, "0745" to -5.25, "0820" to -4.67, "1830" to 5.5, "1730" to 4.6, "2330" to 10.5)) {
        weather("weather-scene-$label", ThemeMode.Light, noon + (hour * 3_600_000L).toLong())
    }

    // The settings (W9): a made-up phone with the kpui launcher as its home screen, the list
    // from its top and from its end, a search, and pages of kpui's own (SETTINGS-ROADMAP.md):
    // one that changes the phone, one waiting for a grant, one of facts and what a computer unlocks.
    fun settings(
        name: String,
        mode: ThemeMode,
        height: Int = 800,
        query: String = "",
        dark: Boolean = false,
        end: Boolean = false,
        granted: Set<dev.kpui.examples.apps.settings.Grant> = emptySet(),
        shizuku: Boolean = false,
        screen: dev.kpui.examples.apps.settings.SettingsScreen? = null,
        then: (dev.kpui.examples.apps.settings.SettingsModel) -> Unit = {},
    ) {
        val shell = dev.kpui.examples.apps.settings.Grant.Shell
        val phone = dev.kpui.examples.apps.settings.SamplePhoneSettings(granted = granted.toMutableSet(), shizuku = shell in granted || shizuku)
        if (dark) phone.now = phone.now.copy(darkMode = true, bluetooth = true, doNotDisturb = true, charging = dev.kpui.examples.apps.settings.Charging.No, battery = 37, powerSaving = true)
        val asker = object : dev.kpui.examples.apps.PlatformAsker {
            @Suppress("UNCHECKED_CAST")
            override suspend fun <A> ask(request: PlatformRequest<A>): A = when (request) {
                is RoleRequest -> (request.role == dev.kpui.examples.apps.settings.AppRole.HOME) as A
                // The microphone and the devices nearby not allowed, the rest allowed.
                is PermissionRequest -> PermissionAnswer(
                    request.permissions.associateWith {
                        if (it == "android.permission.RECORD_AUDIO" || it.startsWith("android.permission.BLUETOOTH")) PermissionState.Denied
                        else PermissionState.Granted
                    },
                ) as A
                else -> request.fallback
            }
            override suspend fun openSettings() {}
        }
        val model = dev.kpui.examples.apps.settings.SettingsModel(phone, asker)
        shot(name, 390, height, mode, { dev.kpui.examples.apps.settings.SettingsView(model, dev.kpui.examples.apps.settings.settingsThemes(it)) }) { window ->
            model.resume()
            model.query = query
            if (end) model.set(model.switches.first(), true)
            // A page is opened as a tap opens it, which reads its list.
            when (screen) {
                null -> {}
                is dev.kpui.examples.apps.settings.SettingsScreen.Page -> model.tap(screen.setting)
                is dev.kpui.examples.apps.settings.SettingsScreen.App -> {
                    model.tap(dev.kpui.examples.apps.settings.PhoneSetting.AllApps)
                    window.advance(0)
                    model.nav.push(screen)
                }
                is dev.kpui.examples.apps.settings.SettingsScreen.Tones -> {
                    model.tap(dev.kpui.examples.apps.settings.PhoneSetting.Sound)
                    window.advance(0)
                    model.openTones(screen.kind)
                }
                else -> model.nav.push(screen)
            }
            window.advance(0)
            then(model)
            if (screen != null) window.advance(1000)
            window.advance(0)
            window.renderFrame()
            if (end) {
                val page = window.boundsOf("settings-page")
                window.window.scroll(page.x + page.width / 2, page.y + page.height / 2, 0f, 4000f)
            }
        }
    }
    settings("settings", ThemeMode.Light)
    settings("settings-dark", ThemeMode.Dark, dark = true)
    settings("settings-apps", ThemeMode.Light, end = true)
    // The whole list at once, down to the rows that open Android's own pages (SE6).
    settings("settings-all-dark", ThemeMode.Dark, dark = true, height = 2850)
    settings("settings-search-dark", ThemeMode.Dark, query = "de", dark = true)
    // The look of all apps: as designed, and then a look of the user's own, taken back after it.
    val look = dev.kpui.examples.apps.AppLook
    settings("settings-look", ThemeMode.Light, height = 960, screen = dev.kpui.examples.apps.settings.SettingsScreen.Look)
    look.choose(dev.kpui.examples.apps.AppShape.Leaf)
    look.choose(dev.kpui.examples.apps.AppColor.named.first { it.first == "Red" }.second)
    settings("settings-look-red-dark", ThemeMode.Dark, height = 1000, dark = true, screen = dev.kpui.examples.apps.settings.SettingsScreen.Look)
    // The same page in an app that is released alone: it looks as the others do, and with that off.
    for ((name, alone) in listOf("look-follows" to false, "look-alone" to true)) {
        val followed = dev.kpui.examples.apps.FollowedLook(SettingsStore.inMemory())
        followed.heard(emptyMap())
        followed.follow(!alone)
        shot(name, 390, 844, ThemeMode.Light, { mode -> dev.kpui.examples.apps.settings.LookView(followed, dev.kpui.examples.apps.settings.settingsThemes(mode)) }) {}
    }
    look.choose(dev.kpui.examples.apps.AppShape.Material)
    look.choose(dev.kpui.examples.apps.AppColor.named.first { it.first == "Blue" }.second)
    settings("settings-look-material", ThemeMode.Light, height = 1000, screen = dev.kpui.examples.apps.settings.SettingsScreen.Look)
    look.reset()
    settings("settings-volume", ThemeMode.Light, screen = dev.kpui.examples.apps.settings.SettingsScreen.Page(dev.kpui.examples.apps.settings.PhoneSetting.Volume))
    settings("settings-brightness-locked", ThemeMode.Light, screen = dev.kpui.examples.apps.settings.SettingsScreen.Page(dev.kpui.examples.apps.settings.PhoneSetting.Brightness))
    settings(
        "settings-brightness-dark", ThemeMode.Dark, dark = true,
        granted = setOf(dev.kpui.examples.apps.settings.Grant.WriteSettings),
        screen = dev.kpui.examples.apps.settings.SettingsScreen.Page(dev.kpui.examples.apps.settings.PhoneSetting.Brightness),
    )
    settings("settings-battery", ThemeMode.Light, screen = dev.kpui.examples.apps.settings.SettingsScreen.Page(dev.kpui.examples.apps.settings.PhoneSetting.Battery))
    settings("settings-unlock-dark", ThemeMode.Dark, dark = true, screen = dev.kpui.examples.apps.settings.SettingsScreen.Unlock(dev.kpui.examples.apps.settings.Grant.SecureSettings))
    // The lists (SE2, SE3): the networks around, the devices paired and found, the kinds of
    // notification, the permissions, all apps and one of them.
    settings("settings-wifi", ThemeMode.Light, height = 1300, screen = dev.kpui.examples.apps.settings.SettingsScreen.Page(dev.kpui.examples.apps.settings.PhoneSetting.Wifi))
    settings(
        "settings-bluetooth-dark", ThemeMode.Dark, dark = true,
        screen = dev.kpui.examples.apps.settings.SettingsScreen.Page(dev.kpui.examples.apps.settings.PhoneSetting.Bluetooth),
    ) { it.search() }
    settings("settings-notifications", ThemeMode.Light, screen = dev.kpui.examples.apps.settings.SettingsScreen.Page(dev.kpui.examples.apps.settings.PhoneSetting.Notifications))
    settings("settings-permissions", ThemeMode.Light, height = 900, screen = dev.kpui.examples.apps.settings.SettingsScreen.Page(dev.kpui.examples.apps.settings.PhoneSetting.Permissions))
    settings("settings-all-apps-dark", ThemeMode.Dark, dark = true, screen = dev.kpui.examples.apps.settings.SettingsScreen.Page(dev.kpui.examples.apps.settings.PhoneSetting.AllApps))
    settings(
        "settings-app", ThemeMode.Light, height = 1100,
        granted = setOf(dev.kpui.examples.apps.settings.Grant.UsageAccess),
        screen = dev.kpui.examples.apps.settings.SettingsScreen.App("org.mozilla.firefox"),
    )
    // Usage access (SE3): the apps by size, and the storage's biggest apps.
    settings(
        "settings-apps-size-dark", ThemeMode.Dark, dark = true,
        granted = setOf(dev.kpui.examples.apps.settings.Grant.UsageAccess),
        screen = dev.kpui.examples.apps.settings.SettingsScreen.Page(dev.kpui.examples.apps.settings.PhoneSetting.AllApps),
    ) { it.appOrder = dev.kpui.examples.apps.settings.AppOrder.Size }
    settings(
        "settings-storage", ThemeMode.Light, height = 1400,
        granted = setOf(dev.kpui.examples.apps.settings.Grant.UsageAccess),
        screen = dev.kpui.examples.apps.settings.SettingsScreen.Page(dev.kpui.examples.apps.settings.PhoneSetting.Storage),
    )
    settings("settings-sound", ThemeMode.Light, screen = dev.kpui.examples.apps.settings.SettingsScreen.Page(dev.kpui.examples.apps.settings.PhoneSetting.Sound))
    settings(
        "settings-tones-dark", ThemeMode.Dark,
        granted = setOf(dev.kpui.examples.apps.settings.Grant.WriteSettings),
        screen = dev.kpui.examples.apps.settings.SettingsScreen.Tones(dev.kpui.examples.apps.settings.ToneKind.Ringtone),
    )
    // Usage access (SE3) once more: the apps that used the most mobile data, and the battery's
    // apps by time on screen.
    settings(
        "settings-mobile-data-dark", ThemeMode.Dark, dark = true, height = 1200,
        granted = setOf(dev.kpui.examples.apps.settings.Grant.UsageAccess),
        screen = dev.kpui.examples.apps.settings.SettingsScreen.Page(dev.kpui.examples.apps.settings.PhoneSetting.MobileData),
    )
    settings(
        "settings-battery", ThemeMode.Light, height = 1400,
        granted = setOf(dev.kpui.examples.apps.settings.Grant.UsageAccess),
        screen = dev.kpui.examples.apps.settings.SettingsScreen.Page(dev.kpui.examples.apps.settings.PhoneSetting.Battery),
    )
    // kpui's own Do not disturb schedules (SE3): the list on the page, and one to change.
    settings(
        "settings-dnd", ThemeMode.Light, height = 1100,
        granted = setOf(dev.kpui.examples.apps.settings.Grant.DoNotDisturb),
        screen = dev.kpui.examples.apps.settings.SettingsScreen.Page(dev.kpui.examples.apps.settings.PhoneSetting.DoNotDisturb),
    )
    settings(
        "settings-schedule-dark", ThemeMode.Dark, dark = true, height = 1500,
        granted = setOf(dev.kpui.examples.apps.settings.Grant.DoNotDisturb),
    ) { it.openSchedule(dev.kpui.examples.apps.settings.SamplePhoneSettings.sampleSchedules.first()) }
    // With Shizuku (SE5): the switches in the rows, the page that waits for it, and what it asks.
    settings("settings-shizuku", ThemeMode.Light, granted = setOf(dev.kpui.examples.apps.settings.Grant.Shell))
    settings(
        "settings-shizuku-needed-dark", ThemeMode.Dark, dark = true, shizuku = true,
        screen = dev.kpui.examples.apps.settings.SettingsScreen.Page(dev.kpui.examples.apps.settings.PhoneSetting.AirplaneMode),
    )
    settings(
        "settings-shizuku-ask", ThemeMode.Light, shizuku = true,
        screen = dev.kpui.examples.apps.settings.SettingsScreen.Unlock(dev.kpui.examples.apps.settings.Grant.Shell),
    )
    settings("settings-storage-usage-access", ThemeMode.Light, screen = dev.kpui.examples.apps.settings.SettingsScreen.Unlock(dev.kpui.examples.apps.settings.Grant.UsageAccess))

    // The PDF reader (W7): a made-up handbook whose pages the desktop draws itself; a page, a
    // search with its marks, all pages small, and a locked document.
    fun pdf(name: String, mode: ThemeMode, width: Int = 390, locked: Boolean = false, step: (dev.kpui.examples.apps.pdf.PdfModel, HeadlessWindow) -> Unit = { _, _ -> }) {
        val sample = dev.kpui.examples.apps.pdf.SamplePdf(pictures = ::samplePdfPicture)
        val source = dev.kpui.examples.apps.pdf.PdfSource {
            if (locked) dev.kpui.examples.apps.pdf.PdfOpening.Locked else dev.kpui.examples.apps.pdf.PdfOpening.Opened(sample)
        }
        val model = dev.kpui.examples.apps.pdf.PdfModel(source, openAddress = {})
        shot(name, width, 800, mode, { dev.kpui.examples.apps.pdf.PdfView(model, dev.kpui.examples.apps.pdf.pdfThemes(it)) }) { window ->
            model.start()
            window.advance(0)
            step(model, window)
            // The pages are drawn off the UI thread: wait until none is on its way.
            for (attempt in 0 until 200) {
                window.renderFrame()
                if (Kpui.images.pendingCount == 0) break
                Thread.sleep(10)
                window.advance(0)
            }
            window.renderFrame()
        }
    }
    pdf("pdf", ThemeMode.Light) { model, _ -> model.show(1) }
    // A double tap near a page's top left corner: the tiles in view, as sharp as the zoom.
    pdf("pdf-zoom", ThemeMode.Light) { model, window ->
        model.show(1)
        window.advance(0)
        repeat(2) {
            window.renderFrame()
            val t = window.timeNanos / 1_000_000L
            window.window.touchDown(0, 110f, 200f, t)
            window.window.touchUp(0, 110f, 200f, t + 40)
            window.advance(50)
        }
        window.renderFrame()
        window.advance(1000)
    }
    pdf("pdf-search-dark", ThemeMode.Dark) { model, window ->
        model.openSearch()
        model.search("list")
        window.advance(dev.kpui.examples.apps.pdf.PdfModel.SEARCH_DELAY_MILLIS + 10)
    }
    pdf("pdf-pages", ThemeMode.Light) { model, window ->
        model.show(4)
        model.openPages()
        window.advance(dev.kpui.Nav.SLIDE_MILLIS.toLong())
    }
    pdf("pdf-landscape", ThemeMode.Light, width = 800) { model, _ -> model.show(dev.kpui.examples.apps.pdf.SamplePdf.LANDSCAPE) }
    pdf("pdf-locked-dark", ThemeMode.Dark, locked = true)
    // The first page's links, and the question a link out of the document asks first.
    pdf("pdf-link", ThemeMode.Light) { model, window ->
        val site = model.document!!.let { it as dev.kpui.examples.apps.pdf.SamplePdf }.pageLinks(0)
            .filterIsInstance<dev.kpui.examples.apps.pdf.PdfLink.ToAddress>().single()
        model.follow(site)
        window.advance(400)
    }

    // The maps app on the island that is not there (SampleMapTiles.kt): the town, a search's
    // results, the place chosen from them with its card, the phone's place, the settings, and
    // the map at a desktop window's width.
    // How long after the morning the clock stands, for what comes a while after "Start".
    var mapsLater = 0L
    fun maps(
        name: String,
        mode: ThemeMode,
        width: Int = 390,
        height: Int = 800,
        zoom: Float = 15f,
        safe: Edges = Edges.Zero,
        here: dev.kpui.examples.apps.maps.MapFix = dev.kpui.examples.apps.maps.MapFix(dev.kpui.examples.apps.maps.SampleTown.point(230.0, -140.0), 70f),
        pointing: Float? = null,
        store: dev.kpui.examples.apps.maps.TileStore? = null,
        server: dev.kpui.examples.apps.maps.SampleMapServer = dev.kpui.examples.apps.maps.SampleMapServer(::sampleMapTile),
        step: (dev.kpui.examples.apps.maps.MapsModel, HeadlessWindow) -> Unit = { _, _ -> },
    ) {
        // A phone's bars over the window, which the app's surface keeps clear.
        SystemAppearance.safeArea = safe
        mapsLater = 0L
        val settings = SettingsStore.inMemory(mapOf("camera" to "0.5\t0.5\t$zoom"), "maps-shot-$name")
        val phone = object : dev.kpui.examples.apps.maps.MapsPlatform {
            override fun follow(onFix: (dev.kpui.examples.apps.maps.MapFix) -> Unit): AutoCloseable {
                onFix(here)
                return AutoCloseable { }
            }

            override fun open(link: String) = true

            override fun compass(onHeading: (Float, Long) -> Unit): AutoCloseable? {
                val degrees = pointing ?: return null
                onHeading(degrees, 0L)
                return AutoCloseable { }
            }

            override val drawTiles: (dev.kpui.examples.apps.maps.TilePicture) -> dev.kpui.Image? = ::drawTile
            override val darkTiles: (ByteArray) -> dev.kpui.Image? = ::darkTile
        }
        val user = object : dev.kpui.examples.apps.PlatformAsker {
            override suspend fun <A> ask(request: PlatformRequest<A>): A = request.fallback
            override suspend fun openSettings() {}
        }
        // A fixed morning in Vienna, so that the routes' times stay the same from run to run.
        val morning = java.time.Instant.parse("2026-12-21T07:45:00Z").toEpochMilli()
        val model = dev.kpui.examples.apps.maps.MapsModel(server, store, settings, phone, user, clock = { morning + mapsLater }, zone = java.time.ZoneId.of("Europe/Vienna"))
        shot(name, width, height, mode, { dev.kpui.examples.apps.maps.MapsView(model, dev.kpui.examples.apps.maps.mapsThemes(it)) }) { window ->
            step(model, window)
            // The tiles are drawn off the UI thread: wait until none is on its way.
            for (attempt in 0 until 400) {
                window.advance(0)
                window.renderFrame()
                if (Kpui.images.pendingCount == 0) break
                Thread.sleep(10)
            }
            // Past the fade of a card or a panel.
            window.advance(300)
            window.renderFrame()
        }
        SystemAppearance.safeArea = Edges.Zero
    }
    maps("maps", ThemeMode.Light)
    maps("maps-search-dark", ThemeMode.Dark) { model, window ->
        model.type("r")
        model.submit()
        window.advance(0)
    }
    // Places while they are typed, without Enter: one chosen before, then the suggestions.
    maps("maps-suggestions", ThemeMode.Light) { model, window ->
        dev.kpui.examples.apps.maps.SampleTown.places.first { it.name == "Harbour" }.let(model::choose)
        model.closePlace()
        // How far each is, now that the phone's place is known.
        model.locate()
        window.advance(0)
        model.type("isl")
        window.advance(400)
        window.renderFrame()
    }
    maps("maps-place", ThemeMode.Light) { model, window ->
        model.type("museum")
        model.submit()
        window.advance(0)
        model.results?.firstOrNull()?.let(model::choose)
    }
    // The places saved as home, work and by a name: in the search, and one of them being saved.
    fun savePlaces(model: dev.kpui.examples.apps.maps.MapsModel) {
        val town = dev.kpui.examples.apps.maps.SampleTown.places.associateBy { it.name }
        model.savedPlaces.save(town.getValue("Lighthouse"), dev.kpui.examples.apps.maps.PlaceTag.Other, "Grandma")
        model.savedPlaces.save(town.getValue("Central Station"), dev.kpui.examples.apps.maps.PlaceTag.Work)
        model.savedPlaces.save(town.getValue("Harbour"), dev.kpui.examples.apps.maps.PlaceTag.Home)
        model.choose(town.getValue("Canvas Museum"))
    }
    maps("maps-saved-places", ThemeMode.Light) { model, window ->
        savePlaces(model)
        model.closePlace()
        model.locate()
        window.advance(0)
        model.openSearch()
    }
    maps("maps-saved-removed", ThemeMode.Light) { model, window ->
        savePlaces(model)
        val home = model.savedPlaces.list.first()
        model.choose(home.place)
        window.advance(400)
        model.savedPlaces.remove(home)
    }
    maps("maps-saved-on-map", ThemeMode.Light, zoom = 14f) { model, _ ->
        savePlaces(model)
        model.closePlace()
        model.show(dev.kpui.examples.apps.maps.SampleTown.places.first { it.name == "Flexbox Market" }, 13.5f)
        model.closePlace()
    }
    maps("maps-save-place-dark", ThemeMode.Dark) { model, window ->
        savePlaces(model)
        window.advance(400)
        // The card rises from the foot: its star is clicked where it rests.
        window.renderPng()
        window.click("place-star")
        window.advance(0)
        window.click("place-tag-home")
    }
    maps("maps-route-saved-places", ThemeMode.Light) { model, window ->
        savePlaces(model)
        model.choose(dev.kpui.examples.apps.maps.SampleTown.places.first { it.name == "Harbour" })
        model.closePlace()
        model.locate()
        window.advance(0)
        model.directionsTo(null)
    }
    maps("maps-here-dark", ThemeMode.Dark, zoom = 16f) { model, window ->
        model.locate()
        window.advance(0)
    }
    // Standing still with the phone held to the north-east, and the map turned with it.
    maps(
        "maps-heading", ThemeMode.Light, zoom = 16f, pointing = 50f,
        here = dev.kpui.examples.apps.maps.MapFix(dev.kpui.examples.apps.maps.SampleTown.point(230.0, -140.0), 12f),
    ) { model, window ->
        repeat(2) {
            model.locate()
            window.advance(0)
        }
        window.advance(dev.kpui.examples.apps.maps.MapsModel.TURN_MILLIS + 32)
        window.renderFrame()
        window.advance(dev.kpui.examples.apps.maps.MapsModel.SWAP_MILLIS)
        window.renderFrame()
    }
    // Every kind of stop with its mark, and the marks upright on a turned map.
    maps("maps-stations", ThemeMode.Light, zoom = 17f) { model, _ -> model.panBy(-230f, 0f) }
    maps("maps-stations-dark", ThemeMode.Dark, zoom = 15.5f) { model, _ ->
        model.panBy(110f, 60f)
        // The first turn only takes hold of the map.
        repeat(2) { model.pinchBy(0f, 0f, 0f, 0f, 0f, 30f) }
        model.settle()
    }
    maps("maps-settings", ThemeMode.Light) { model, window ->
        model.openSettings()
        window.advance(dev.kpui.Nav.SLIDE_MILLIS.toLong())
    }
    maps("maps-wide", ThemeMode.Light, width = 1100, height = 700, zoom = 14f)
    // The directions (W8): from the museum to the harbour by the island's tram and bus, the
    // list with the route on the map, one route in detail with its stops, the time dialog, and
    // the column of a wide window.
    fun route(model: dev.kpui.examples.apps.maps.MapsModel, window: HeadlessWindow) {
        val museum = dev.kpui.examples.apps.maps.SampleTown.places.first { it.name == "Canvas Museum" }
        val harbour = dev.kpui.examples.apps.maps.SampleTown.places.first { it.name == "Harbour" }
        model.directionsTo(harbour)
        model.directions.pick(dev.kpui.examples.apps.maps.RouteEnd.From, museum)
        repeat(3) {
            window.advance(0)
            window.renderFrame()
        }
    }
    maps("maps-route", ThemeMode.Light) { model, window -> route(model, window) }
    maps("maps-route-dark", ThemeMode.Dark) { model, window -> route(model, window) }
    maps("maps-route-details", ThemeMode.Light) { model, window ->
        route(model, window)
        model.directions.choose(0)
        model.directions.toggleStops(3)
    }
    maps("maps-route-details-dark", ThemeMode.Dark) { model, window ->
        route(model, window)
        model.directions.choose(0)
    }
    maps("maps-route-time", ThemeMode.Light) { model, window ->
        route(model, window)
        model.directions.openTime()
        model.directions.chooseTimeMode(dev.kpui.examples.apps.maps.TimeMode.DepartAt)
    }
    maps("maps-route-from", ThemeMode.Light) { model, window ->
        route(model, window)
        model.directions.edit(dev.kpui.examples.apps.maps.RouteEnd.To)
    }
    maps("maps-route-suggestions-dark", ThemeMode.Dark) { model, window ->
        route(model, window)
        model.directions.type(dev.kpui.examples.apps.maps.RouteEnd.To, "sta")
        window.advance(400)
        window.renderFrame()
    }
    // The phone's place stays the start, and its field is empty for what is typed instead.
    maps("maps-route-here", ThemeMode.Light) { model, window ->
        route(model, window)
        model.directions.useHere(dev.kpui.examples.apps.maps.RouteEnd.From)
        model.directions.edit(dev.kpui.examples.apps.maps.RouteEnd.From)
    }
    maps("maps-route-wide", ThemeMode.Light, width = 1100, height = 700, zoom = 14f) { model, window -> route(model, window) }
    maps("maps-far", ThemeMode.Light, zoom = 5f)
    // The same at a Galaxy S24 Ultra's size (384 × 832 at its density, the status bar and the
    // keys' bar over the window), where the map's buttons once lay under the directions' card;
    // and a journey along the route: at the tram's stop, and on the walk to it.
    val s24 = Edges(34f, 0f, 48f, 0f)
    maps("maps-route-phone", ThemeMode.Dark, width = 384, height = 832, safe = s24) { model, window -> route(model, window) }
    maps("maps-route-details-phone", ThemeMode.Light, width = 384, height = 832, safe = s24) { model, window ->
        route(model, window)
        model.directions.choose(0)
    }
    // The same with the map along the route saved for offline.
    val saved = java.nio.file.Files.createTempDirectory("maps-shot").toFile()
    maps(
        "maps-route-saved", ThemeMode.Light, width = 384, height = 832, safe = s24,
        store = dev.kpui.examples.apps.maps.TileStore(saved),
    ) { model, window ->
        route(model, window)
        model.directions.choose(0)
        fun wait(state: dev.kpui.examples.apps.maps.OfflineState) {
            for (attempt in 0 until 400) {
                window.advance(0)
                window.renderFrame()
                if (model.offline.state == state) return
                Thread.sleep(10)
            }
        }
        wait(dev.kpui.examples.apps.maps.OfflineState.Missing)
        model.directions.save()
        wait(dev.kpui.examples.apps.maps.OfflineState.Kept)
    }
    saved.deleteRecursively()
    // The routes saved, offered when a place is about to be typed; and one of them a little later,
    // opened where there is no connection.
    fun savedRoutes(model: dev.kpui.examples.apps.maps.MapsModel, window: HeadlessWindow) {
        route(model, window)
        for (index in listOf(2, 1, 0)) {
            model.directions.choose(index)
            model.directions.save()
        }
        model.directions.close()
        window.renderFrame()
    }
    maps("maps-saved-routes", ThemeMode.Light, width = 384, height = 832, safe = s24) { model, window ->
        savedRoutes(model, window)
        model.savedRoutes.remove(model.savedRoutes.list[1].id)
        model.directions.start()
        model.directions.edit(dev.kpui.examples.apps.maps.RouteEnd.To)
    }
    // What leaves the stop where one changes, from the time the route is there.
    maps("maps-route-stop", ThemeMode.Light, width = 384, height = 832, safe = s24) { model, window ->
        route(model, window)
        model.directions.choose(0)
        val ride = model.directions.options[0].rides.first()
        model.directions.showStop(ride.to, ride.end)
        // The server is asked a second after the route at the earliest.
        repeat(3) {
            window.advance(500)
            window.renderFrame()
        }
    }
    val cut = dev.kpui.examples.apps.maps.SampleMapServer(::sampleMapTile)
    maps("maps-saved-offline-dark", ThemeMode.Dark, width = 384, height = 832, safe = s24, server = cut) { model, window ->
        savedRoutes(model, window)
        cut.offline = true
        mapsLater = 5 * 60_000L
        model.directions.openSaved(model.savedRoutes.list.first().id)
    }
    // What leaves a tram stop, and the station with its trains, tapped on the map.
    fun departures(model: dev.kpui.examples.apps.maps.MapsModel, window: HeadlessWindow, east: Double, north: Double) {
        val stop = dev.kpui.examples.apps.maps.SampleTown.point(east, north)
        // The stops' names come with the map's tiles.
        for (attempt in 0 until 400) {
            window.advance(0)
            window.renderFrame()
            if (model.stopAt(model.camera.screenX(stop), model.camera.screenY(stop)) != null) break
            Thread.sleep(10)
        }
        check(model.tapStop(model.camera.screenX(stop), model.camera.screenY(stop))) { "no stop there" }
        repeat(3) {
            window.advance(0)
            window.renderFrame()
        }
        window.advance(400)
        window.renderFrame()
    }
    maps("maps-departures", ThemeMode.Light, width = 384, height = 832, zoom = 16f, safe = s24) { model, window -> departures(model, window, 300.0, 0.0) }
    maps("maps-departures-dark", ThemeMode.Dark, width = 384, height = 832, safe = s24) { model, window ->
        model.panBy(150f, 60f)
        departures(model, window, -900.0, 300.0)
    }
    // The way of one of them: a tram that is late, and the bus with the stops before listed.
    fun follow(model: dev.kpui.examples.apps.maps.MapsModel, window: HeadlessWindow, headsign: String) {
        model.departures.follow(model.departures.coming.first { it.headsign == headsign })
        window.advance(dev.kpui.examples.apps.maps.Transitous.GAP_MILLIS)
        repeat(3) {
            window.advance(0)
            window.renderFrame()
        }
        window.advance(400)
        window.renderFrame()
    }
    maps("maps-line-way", ThemeMode.Light, width = 384, height = 832, zoom = 16f, safe = s24) { model, window ->
        departures(model, window, 300.0, 0.0)
        follow(model, window, "Lighthouse")
    }
    maps("maps-line-way-dark", ThemeMode.Dark, width = 384, height = 832, zoom = 16f, safe = s24) { model, window ->
        val hall = dev.kpui.examples.apps.maps.SampleTown.point(0.0, 0.0)
        model.choose(dev.kpui.examples.apps.maps.MapPlace("Town Hall", "Stop", hall, kind = dev.kpui.examples.apps.maps.PlaceKind.Stop))
        repeat(3) {
            window.advance(0)
            window.renderFrame()
        }
        follow(model, window, "Harbour")
        model.departures.toggleEarlier()
    }
    // Lines with a long name instead of a number, as London's Underground and Poland's trains have.
    val longNames = dev.kpui.examples.apps.maps.SampleMapServer(::sampleMapTile).also {
        it.lineNames = mapOf("1" to "Hammersmith & City", "7" to "IC 17106/7 Lubuszanin")
    }
    maps("maps-departures-long-names", ThemeMode.Light, width = 384, height = 832, zoom = 16f, safe = s24, server = longNames) { model, window ->
        val hall = dev.kpui.examples.apps.maps.SampleTown.point(0.0, 0.0)
        model.choose(dev.kpui.examples.apps.maps.MapPlace("Town Hall", "Stop", hall, kind = dev.kpui.examples.apps.maps.PlaceKind.Stop))
        repeat(3) {
            window.advance(0)
            window.renderFrame()
        }
        window.advance(400)
    }
    maps("maps-route-long-names-dark", ThemeMode.Dark, width = 384, height = 832, safe = s24, server = longNames) { model, window ->
        route(model, window)
        model.directions.choose(0)
        window.renderFrame()
    }
    // The same with works on the bus's line, behind their one line and listed.
    for (open in listOf(false, true)) {
        maps(
            if (open) "maps-stop-notices-dark" else "maps-stop-notices", if (open) ThemeMode.Dark else ThemeMode.Light, width = 384, height = 832, zoom = 16f, safe = s24,
            server = dev.kpui.examples.apps.maps.SampleMapServer(::sampleMapTile).also { it.notices = true },
        ) { model, window ->
            val hall = dev.kpui.examples.apps.maps.SampleTown.point(0.0, 0.0)
            model.choose(dev.kpui.examples.apps.maps.MapPlace("Town Hall", "Stop", hall, kind = dev.kpui.examples.apps.maps.PlaceKind.Stop))
            repeat(3) {
                window.advance(0)
                window.renderFrame()
            }
            window.advance(400)
            window.renderFrame()
            if (open) {
                model.departures.toggleNotices()
                model.departures.toggleNotice(model.departures.notices[0].alerts[0])
                window.renderFrame()
            }
        }
    }
    fun journey(model: dev.kpui.examples.apps.maps.MapsModel, window: HeadlessWindow) {
        route(model, window)
        model.directions.choose(0)
        model.directions.startJourney()
        repeat(3) {
            window.advance(0)
            window.renderFrame()
        }
        // The map turns to the way the phone goes.
        window.advance(dev.kpui.examples.apps.maps.MapsModel.TURN_MILLIS + 32)
        window.renderFrame()
        // And its tiles come without their streets' names, which are written over them.
        window.advance(dev.kpui.examples.apps.maps.MapsModel.SWAP_MILLIS)
        window.renderFrame()
    }
    maps(
        "maps-journey", ThemeMode.Light, width = 384, height = 832, safe = s24,
        here = dev.kpui.examples.apps.maps.MapFix(dev.kpui.examples.apps.maps.SampleTown.point(305.0, 12.0), 8f, 270f),
    ) { model, window -> journey(model, window) }
    maps(
        "maps-journey-dark", ThemeMode.Dark, width = 384, height = 832, safe = s24,
        here = dev.kpui.examples.apps.maps.MapFix(dev.kpui.examples.apps.maps.SampleTown.point(345.0, 200.0), 8f, 195f),
    ) { model, window -> journey(model, window) }
    // On the tram, the stop before the exit left behind.
    maps(
        "maps-journey-exit", ThemeMode.Light, width = 384, height = 832, safe = s24,
        here = dev.kpui.examples.apps.maps.MapFix(dev.kpui.examples.apps.maps.SampleTown.point(170.0, 0.0), 8f, 270f),
    ) { model, window ->
        journey(model, window)
        model.journey.next()
        mapsLater = model.journey.current!!.start - java.time.Instant.parse("2026-12-21T07:45:00Z").toEpochMilli() + 30_000L
        window.advance(dev.kpui.examples.apps.maps.Journey.TICK_MILLIS)
        repeat(3) {
            window.advance(dev.kpui.examples.apps.maps.MapsModel.TURN_MILLIS)
            window.renderFrame()
        }
        check(model.journey.getsOff) { "not told to get off" }
    }
    maps(
        "maps-journey-long-names", ThemeMode.Light, width = 384, height = 832, safe = s24, server = longNames,
        here = dev.kpui.examples.apps.maps.MapFix(dev.kpui.examples.apps.maps.SampleTown.point(305.0, 12.0), 8f, 270f),
    ) { model, window -> journey(model, window) }
    maps("maps-journey-wide", ThemeMode.Light, width = 1100, height = 700) { model, window -> journey(model, window) }
    // The island's operator has notices, and on the way a bus is cancelled.
    fun noticing() = dev.kpui.examples.apps.maps.SampleMapServer(::sampleMapTile).also { it.notices = true }
    maps("maps-notices", ThemeMode.Light, width = 384, height = 832, safe = s24, server = noticing()) { model, window -> route(model, window) }
    maps("maps-notices-details", ThemeMode.Dark, width = 384, height = 832, safe = s24, server = noticing()) { model, window ->
        route(model, window)
        model.directions.choose(0)
        model.directions.toggleNotice("3-0")
        model.directions.toggleNotice("3-stops")
        // The sheet has come up before the wheel turns over it.
        window.renderPng()
        window.window.scroll(190f, 700f, 0f, 260f)
    }
    for (mode in listOf(ThemeMode.Light, ThemeMode.Dark)) {
        val server = noticing()
        maps(
            if (mode == ThemeMode.Light) "maps-trouble" else "maps-trouble-dark", mode, width = 384, height = 832, safe = s24, server = server,
            here = dev.kpui.examples.apps.maps.MapFix(dev.kpui.examples.apps.maps.SampleTown.point(345.0, 200.0), 8f, 195f),
        ) { model, window ->
            journey(model, window)
            server.cancelled.add(model.journey.route!!.legs[3].trip!!)
            mapsLater = 180_000L
            window.advance(dev.kpui.examples.apps.maps.Journey.TICK_MILLIS)
            repeat(5) {
                window.advance(dev.kpui.examples.apps.maps.Transitous.GAP_MILLIS)
                window.renderFrame()
            }
            check(model.journey.trouble != null) { "no trouble" }
        }
    }
    // Back from it leads to the routes, where the journey can be gone on with.
    maps(
        "maps-journey-left", ThemeMode.Light, width = 384, height = 832, safe = s24,
        here = dev.kpui.examples.apps.maps.MapFix(dev.kpui.examples.apps.maps.SampleTown.point(305.0, 12.0), 8f, 270f),
    ) { model, window ->
        journey(model, window)
        model.back()
    }

    // The weather's widgets on a home screen's pink, at noon, at dusk and at night: the
    // forecast (4×2), the small one (2×1) and the clock (4×2).
    // And transparent, with dark and with light type, at noon.
    val clearDark = dev.kpui.examples.apps.weather.WeatherWidgetLook(sky = false, dark = true)
    val clearLight = dev.kpui.examples.apps.weather.WeatherWidgetLook(sky = false)
    for ((label, hour, look) in listOf(
        Triple("noon", 0.0, dev.kpui.examples.apps.weather.WeatherWidgetLook()),
        Triple("dusk", 4.6, dev.kpui.examples.apps.weather.WeatherWidgetLook()),
        Triple("night", 10.5, dev.kpui.examples.apps.weather.WeatherWidgetLook()),
        Triple("clear-dark", 0.0, clearDark),
        Triple("clear-light", 0.0, clearLight),
    )) {
        val at = noon + (hour * 3_600_000L).toLong()
        val service = dev.kpui.examples.apps.weather.SampleWeather { at }
        val model = dev.kpui.examples.apps.weather.WeatherModel(service, clock = { at })
        shot("weather-widgets-$label", 390, 670, ThemeMode.Light, {
            object : View() {
                override fun render() = div {
                    val place = model.place
                    val forecast = place?.let { model.forecasts[it.id] }
                    col(); sizeFull(); bg(if (!look.sky && !look.dark) rgb(0x2B3A55) else rgb(0xF6C9CF)); p(20.px); gap(20.px)
                    for ((kind, w, h) in listOf(
                        Triple(dev.kpui.examples.apps.weather.WeatherWidgetKind.Forecast, 350, 170),
                        Triple(dev.kpui.examples.apps.weather.WeatherWidgetKind.Small, 165, 165),
                        Triple(dev.kpui.examples.apps.weather.WeatherWidgetKind.Clock, 350, 150),
                        Triple(dev.kpui.examples.apps.weather.WeatherWidgetKind.Strip, 125, 60),
                    )) {
                        div {
                            w(w.px); h(h.px); flexNone()
                            child(dev.kpui.examples.apps.weather.WeatherWidget(place, forecast, kind, at, look = look))
                        }
                    }
                }
            }
        }) { window ->
            model.add(dev.kpui.examples.apps.weather.SampleWeather.PLACES[0])
            window.advance(0)
        }
    }

    // A widget's settings: transparent with dark type chosen.
    run {
        val service = dev.kpui.examples.apps.weather.SampleWeather { noon }
        val model = dev.kpui.examples.apps.weather.WeatherModel(service, clock = { noon })
        shot("weather-widget-settings", 390, 800, ThemeMode.Light, {
            object : View() {
                override fun render() = div {
                    sizeFull()
                    val place = model.place
                    child(place?.id ?: "none", {
                        dev.kpui.examples.apps.weather.WeatherWidgetSettings(
                            dev.kpui.examples.apps.weather.WeatherWidgetKind.Forecast, place,
                            place?.let { model.forecasts[it.id] }, noon,
                            dev.kpui.examples.apps.weather.WeatherWidgetLook(),
                        ) {}
                    })
                }
            }
        }) { window ->
            model.add(dev.kpui.examples.apps.weather.SampleWeather.PLACES[0])
            window.advance(0)
            window.clickText("Transparent")
            window.clickText("Dark, for a bright wallpaper")
        }
    }

    // The gallery (APPS-ROADMAP.md, G1): made-up media as coloured pictures, a phone and a
    // wide window.
    fun swatch(item: dev.kpui.examples.apps.gallery.MediaItem, width: Int, height: Int): Image {
        val surface = org.jetbrains.skia.Surface.makeRasterN32Premul(width, height)
        val canvas = surface.canvas
        val hue = (item.id * 47 % 360).toFloat()
        canvas.clear(org.jetbrains.skia.Color.makeRGB(0, 0, 0))
        val sky = org.jetbrains.skia.Paint().apply { color = hsla(hue, 0.55f, 0.72f).argb }
        canvas.drawRect(org.jetbrains.skia.Rect.makeWH(width.toFloat(), height.toFloat()), sky)
        val ground = org.jetbrains.skia.Paint().apply { color = hsla((hue + 40) % 360, 0.45f, 0.38f).argb }
        canvas.drawCircle(width * 0.3f, height * 1.05f, height * 0.55f, ground)
        canvas.drawCircle(width * 0.85f, height * 1.1f, height * 0.5f, ground)
        val sun = org.jetbrains.skia.Paint().apply { color = 0xFFFFF1B8.toInt() }
        canvas.drawCircle(width * 0.72f, height * 0.28f, height * 0.12f, sun)
        return Image(width, height, surface.makeImageSnapshot())
    }
    fun photos(name: String, width: Int, mode: ThemeMode, step: (GalleryModel) -> Unit = {}) {
        val model = GalleryModel(object : PlatformAsker {
            override suspend fun <A> ask(request: PlatformRequest<A>): A = request.fallback
            override suspend fun openSettings() {}
        }, SampleMedia(picture = ::swatch))
        shot(name, width, 800, mode, { PhotosView(model, galleryThemes(it)) }) { window ->
            model.resume()
            window.advance(0)
            step(model)
            // Twice: the first frame asks for the thumbnails it shows, the second draws them.
            repeat(2) {
                window.renderFrame()
                window.advance(0)
            }
        }
    }
    // The viewer and the editor (G2, G9), at phone width: the first landscape photo.
    fun photo(
        name: String,
        replaces: Boolean = false,
        media: SampleMedia = SampleMedia(picture = ::swatch, toImage = ::imageOf, pixelSide = 800, writer = ::writtenBySkia).also { it.replaces = replaces },
        mode: ThemeMode = ThemeMode.Light,
        step: (GalleryModel, HeadlessWindow) -> Unit,
    ) {
        val model = GalleryModel(object : PlatformAsker {
            override suspend fun <A> ask(request: PlatformRequest<A>): A = request.fallback
            override suspend fun openSettings() {}
        }, media, SampleDates(), kotlin.coroutines.EmptyCoroutineContext)
        shot(name, 390, 800, mode, { PhotosView(model, galleryThemes(it)) }) { window ->
            model.resume()
            window.advance(0)
            model.open(model.media.first { !it.video && it.width > it.height })
            repeat(2) {
                window.renderFrame()
                window.advance(0)
            }
            step(model, window)
            repeat(2) {
                window.renderFrame()
                window.advance(0)
            }
        }
    }
    photo("photos-viewer") { _, _ -> }
    photo("photos-edit-crop") { model, window ->
        window.click("viewer-edit")
        window.advance(0)
        model.editor!!.aspect(dev.kpui.examples.apps.gallery.Aspect.FourThree)
        model.editor!!.dragCorner(dev.kpui.examples.apps.gallery.Corner.TopLeft, model.editor!!.edit.crop, 0.15f, 0f, last = true)
    }
    photo("photos-edit-straighten") { model, window ->
        window.click("viewer-edit")
        window.advance(0)
        model.editor!!.straighten(-6.5f)
    }
    photo("photos-edit-adjust") { model, window ->
        window.click("viewer-edit")
        window.advance(0)
        val editor = model.editor!!
        editor.turn()
        editor.show(dev.kpui.examples.apps.gallery.EditTool.Adjust)
        editor.adjustment = dev.kpui.examples.apps.gallery.Adjustment.Saturation
        editor.adjust(dev.kpui.examples.apps.gallery.Adjustment.Saturation, -0.6f)
    }
    photo("photos-edit-filters") { model, window ->
        window.click("viewer-edit")
        window.advance(0)
        val editor = model.editor!!
        editor.show(dev.kpui.examples.apps.gallery.EditTool.Filters)
        editor.filter(dev.kpui.examples.apps.gallery.PhotoFilter.Warm)
        editor.filterStrength(0.7f)
    }
    photo("photos-edit-colours") { model, window ->
        window.click("viewer-edit")
        window.advance(0)
        val editor = model.editor!!
        editor.show(dev.kpui.examples.apps.gallery.EditTool.Adjust)
        editor.mixing = true
        editor.pickColour(0.5f, 0.8f)
        editor.shift(dev.kpui.examples.apps.gallery.ColourShift(hue = -0.7f, saturation = -0.4f, brightness = 0.3f))
    }
    photo("photos-edit-remove") { model, window ->
        window.click("viewer-edit")
        window.advance(0)
        val editor = model.editor!!
        editor.show(dev.kpui.examples.apps.gallery.EditTool.Remove)
        // Painted over at the left, circled at the right.
        editor.drawFrom(0.2f, 0.7f)
        for (i in 1..20) editor.drawTo(0.2f + i * 0.01f, 0.7f + (i % 2) * 0.03f)
        editor.endDrawing()
        editor.reach = 0f
        editor.drawFrom(0.85f, 0.3f)
        for (i in 1..40) editor.drawTo(0.72f + 0.13f * kotlin.math.cos(i * 0.157f), 0.3f + 0.17f * kotlin.math.sin(i * 0.157f))
        editor.endDrawing()
    }
    // A video cut at both ends and made faster, and how far its copy is.
    fun videoEditor(model: dev.kpui.examples.apps.gallery.GalleryModel, window: HeadlessWindow): dev.kpui.examples.apps.gallery.PhotoEditor {
        model.open(model.media.first { it.video && it.durationMillis > 30_000 })
        window.renderFrame()
        window.advance(1000)
        window.renderFrame()
        window.click("viewer-edit")
        window.advance(0)
        val editor = model.editor!!
        val film = editor.film!!
        film.trim(dev.kpui.examples.apps.gallery.ClipEnd.From, film.length / 5, last = true)
        film.trim(dev.kpui.examples.apps.gallery.ClipEnd.To, film.length * 3 / 4, last = true)
        film.speed(1.5f)
        film.seek(film.length / 2, last = true)
        return editor
    }
    photo("photos-edit-video") { model, window -> videoEditor(model, window) }
    photo("photos-edit-video-filter") { model, window ->
        val editor = videoEditor(model, window)
        editor.show(dev.kpui.examples.apps.gallery.EditTool.Filters)
        window.advance(0)
        editor.filter(dev.kpui.examples.apps.gallery.PhotoFilter.Film)
    }
    // A video drawn and written on: at the picture it stands at, and under the cut while it plays.
    fun markedVideo(model: dev.kpui.examples.apps.gallery.GalleryModel, window: HeadlessWindow): dev.kpui.examples.apps.gallery.PhotoEditor {
        val editor = videoEditor(model, window)
        editor.show(dev.kpui.examples.apps.gallery.EditTool.Text)
        window.advance(0)
        window.renderFrame()
        editor.write("First snow")
        editor.labelField(true)
        editor.holdLabel()
        editor.moveLabel(-0.18f, 0.3f, last = true)
        editor.select(-1)
        editor.show(dev.kpui.examples.apps.gallery.EditTool.Draw)
        window.advance(0)
        editor.ink = dev.kpui.examples.apps.gallery.INKS[4]
        editor.thickness = 0.35f
        editor.drawFrom(0.9f, 0.28f)
        for (i in 1..40) editor.drawTo(0.72f + 0.18f * kotlin.math.cos(i * 0.157f), 0.28f + 0.2f * kotlin.math.sin(i * 0.157f))
        editor.endDrawing()
        return editor
    }
    photo("photos-edit-video-draw") { model, window -> markedVideo(model, window) }
    photo("photos-edit-video-marks") { model, window ->
        val editor = markedVideo(model, window)
        window.advance(0)
        editor.show(dev.kpui.examples.apps.gallery.EditTool.Trim)
    }
    photo("photos-edit-draw") { model, window ->
        window.click("viewer-edit")
        window.advance(0)
        val editor = model.editor!!
        editor.show(dev.kpui.examples.apps.gallery.EditTool.Draw)
        fun line(brush: dev.kpui.examples.apps.gallery.Brush, vararg at: Float) {
            editor.brush = brush
            editor.drawFrom(at[0], at[1])
            for (i in 2 until at.size step 2) editor.drawTo(at[i], at[i + 1])
            editor.endDrawing()
        }
        editor.thickness = 0.7f
        line(dev.kpui.examples.apps.gallery.Brush.Mosaic, 0.08f, 0.55f, 0.35f, 0.55f)
        editor.thickness = 0.3f
        editor.ink = dev.kpui.examples.apps.gallery.INKS[4]
        line(dev.kpui.examples.apps.gallery.Brush.Marker, 0.45f, 0.8f, 0.9f, 0.8f)
        editor.ink = dev.kpui.examples.apps.gallery.INKS[0]
        line(dev.kpui.examples.apps.gallery.Brush.Pen, *FloatArray(82) { i -> if (i % 2 == 0) 0.6f + 0.2f * kotlin.math.cos(i * 0.0785f) else 0.3f + 0.2f * kotlin.math.sin(i * 0.0785f) })
    }
    photo("photos-edit-text") { model, window ->
        window.click("viewer-edit")
        window.advance(0)
        val editor = model.editor!!
        editor.show(dev.kpui.examples.apps.gallery.EditTool.Text)
        window.renderFrame()
        editor.addLabel("\uD83D\uDE0E", 0.18f)
        editor.holdLabel()
        editor.moveLabel(0.3f, -0.25f, last = true)
        editor.labelColor(dev.kpui.examples.apps.gallery.INKS[4])
        editor.select(-1)
        editor.write("Christmas\n2026")
        editor.labelField(true)
        editor.holdLabel()
        editor.pullLabel(50f, 20f, 50f, 8f, last = true)
    }
    // Edited once and saved to the photo itself, then opened and edited again.
    photo("photos-edit-save", replaces = true) { model, window ->
        window.click("viewer-edit")
        window.advance(0)
        model.editor!!.filter(dev.kpui.examples.apps.gallery.PhotoFilter.Warm)
        model.editor!!.saveOver()
        repeat(2) { window.advance(300) }
        window.click("viewer-edit")
        window.advance(300)
        model.editor!!.turn()
        window.renderFrame()
        window.click("edit-save")
        window.advance(300)
    }
    photo("photos-edit-original", replaces = true) { model, window ->
        window.click("viewer-edit")
        window.advance(0)
        model.editor!!.filter(dev.kpui.examples.apps.gallery.PhotoFilter.Warm)
        model.editor!!.saveOver()
        repeat(2) { window.advance(300) }
        window.click("viewer-edit")
        repeat(2) { window.advance(300) }
    }
    photo("photos-viewer-details") { model, window ->
        model.openDetails()
        window.advance(0)
    }
    // G2: a double click zooms, a drag sideways shows the next photo coming, a pull down shrinks
    // the photo over the grid it goes back to.
    photo("photos-viewer-zoomed") { _, window ->
        window.renderFrame()
        window.window.mouseDown(240f, 380f, clickCount = 2)
        window.window.mouseUp(240f, 380f, clickCount = 2)
        window.renderFrame()
        window.advance(1000)
    }
    photo("photos-viewer-swiping") { _, window ->
        window.renderFrame()
        window.window.mouseDown(330f, 400f)
        for (k in 1..6) window.window.mouseMove(330f - 30f * k, 400f)
    }
    photo("photos-viewer-pulled") { _, window ->
        window.renderFrame()
        window.window.mouseDown(195f, 300f)
        for (k in 1..6) window.window.mouseMove(195f + 4f * k, 300f + 30f * k)
    }
    // G3: a video, paused at 0:12, with its controls over the picture, above the bottom bar (K12).
    // The desktop has no player, so its thumbnail stands where the picture plays on a phone.
    photo("photos-viewer-video") { model, window ->
        model.open(model.media.first { it.video && it.durationMillis > 30_000 })
        window.renderFrame()
        window.advance(1000)
        val video = model.video!!
        video.pause()
        video.seek(12_000, dragging = false)
    }
    // The same over a white photo and a white video that fill the screen: every sign still shows.
    fun white(): SampleMedia = SampleMedia(picture = { _, w, h ->
        val surface = org.jetbrains.skia.Surface.makeRasterN32Premul(w, h)
        surface.canvas.clear(org.jetbrains.skia.Color.WHITE)
        Image(w, h, surface.makeImageSnapshot())
    }).apply {
        add(MediaItem(id = 9001, taken = SampleDates.DEC_6_2026_NOON, width = 1080, height = 2215))
        add(MediaItem(id = 9002, taken = SampleDates.DEC_6_2026_NOON, width = 1080, height = 2215, video = true, durationMillis = 42_000))
    }
    photo("photos-viewer-white", media = white()) { model, _ -> model.open(model.media.first { it.id == 9001L }) }
    photo("photos-viewer-white-video", media = white()) { model, window ->
        model.open(model.media.first { it.id == 9002L })
        window.renderFrame()
        window.advance(1000)
        model.video!!.pause()
        model.video!!.seek(12_000, dragging = false)
    }
    photo("photos-viewer-trashed") { model, _ -> model.trashShown() }
    photo("photos-trashed") { model, window ->
        model.back()
        window.advance(400)
        model.media.take(3).forEach(model::select)
        window.renderFrame()
        window.click("selection-trash")
    }
    photo("photos-trash") { model, window ->
        repeat(5) {
            model.open(model.media.first())
            model.trashShown()
            window.advance(0)
        }
        // Past the line that says so.
        window.advance(5_000)
        model.back()
        model.openTrash()
        window.advance(0)
    }
    photos("photos", 390, ThemeMode.Light)
    photos("photos-dark", 390, ThemeMode.Dark)
    photos("photos-wide", 1100, ThemeMode.Light)
    photos("photos-wide-albums-dark", 1100, ThemeMode.Dark) { it.show(dev.kpui.examples.apps.gallery.GalleryTab.Albums) }
    photos("photos-wide-selecting", 1100, ThemeMode.Light) { model -> model.media.take(3).forEach(model::select) }
    // Selecting (G7), and the grid pinched to three and to seven columns.
    photos("photos-selecting", 390, ThemeMode.Light) { model ->
        val today = model.dates.day(model.media.first().taken)
        model.toggleDay(today)
        model.select(model.media.first { model.dates.day(it.taken) != today })
    }
    photos("photos-selecting-dark", 390, ThemeMode.Dark) { model -> model.media.take(3).forEach(model::select) }
    photos("photos-three-columns", 390, ThemeMode.Light) { model -> model.pinchColumns(-1, 390f, 110f) }
    photos("photos-seven-columns", 390, ThemeMode.Light) { model -> repeat(3) { model.pinchColumns(1, 390f, 110f) } }
    // The albums (G4) and one of them open.
    photos("photos-albums", 390, ThemeMode.Light) { it.show(dev.kpui.examples.apps.gallery.GalleryTab.Albums) }
    photos("photos-albums-dark", 390, ThemeMode.Dark) { it.show(dev.kpui.examples.apps.gallery.GalleryTab.Albums) }
    photos("photos-albums-arranged", 390, ThemeMode.Light) { model ->
        model.show(dev.kpui.examples.apps.gallery.GalleryTab.Albums)
        val folders = model.albums.filter { it.arrangeable }
        model.pinAlbum(folders.last(), true)
        folders.dropLast(1).drop(1).forEach { model.hideAlbum(it, true) }
        model.toggleHidden()
    }
    // The user's own albums: among the others, one open, choosing photos for one, the list to
    // choose from for photos, and a new one still empty.
    fun trip(model: GalleryModel, window: HeadlessWindow): dev.kpui.examples.apps.gallery.Album {
        model.createAlbum("Family", model.media.drop(40).take(9))
        val made = model.createAlbum("Lisbon 2026", model.media.filter { !it.video }.drop(5).take(17))!!
        // Past the line that says so.
        window.advance(5_000)
        return made
    }
    photo("photos-own-albums") { model, window ->
        trip(model, window)
        model.back()
        model.show(dev.kpui.examples.apps.gallery.GalleryTab.Albums)
        window.advance(400)
    }
    photo("photos-own-album-taken-out") { model, window ->
        model.back()
        model.openAlbum(trip(model, window))
        window.advance(400)
        model.album!!.items.take(2).forEach(model::select)
        model.removeFromAlbum(model.selection)
        model.album!!.items.drop(3).take(2).forEach(model::select)
        window.advance(400)
    }
    photo("photos-own-album-choose") { model, window ->
        trip(model, window)
        model.back()
        window.advance(400)
        model.media.take(3).forEach(model::select)
        window.advance(400)
        window.click("selection-album")
        window.advance(400)
    }
    photo("photos-own-album-pick") { model, window ->
        model.back()
        val album = trip(model, window)
        model.openAlbum(album)
        model.pickFor(album)
        window.advance(400)
        model.media.drop(1).take(3).forEach(model::select)
    }
    photo("photos-own-album-empty") { model, window ->
        model.back()
        model.openAlbum(model.createAlbum("Lisbon 2026")!!)
        window.advance(400)
        window.click("album-more")
        window.advance(400)
        window.clickText("Rename")
        window.advance(400)
    }
    photos("photos-album", 390, ThemeMode.Light) { model ->
        model.show(dev.kpui.examples.apps.gallery.GalleryTab.Albums)
        model.openAlbum(model.albums.first { it.name == "Camera" })
    }
    // The search (G8): the places, and what a query finds.
    fun photoSearch(name: String, mode: ThemeMode, query: String, towns: Boolean = false) {
        val model = GalleryModel(object : PlatformAsker {
            override suspend fun <A> ask(request: PlatformRequest<A>): A = request.fallback
            override suspend fun openSettings() {}
        }, SampleMedia(picture = ::swatch), SampleDates(), kotlin.coroutines.EmptyCoroutineContext)
        shot(name, 390, 800, mode, { PhotosView(model, galleryThemes(it)) }) { window ->
            model.resume()
            window.advance(0)
            model.openSearch()
            model.showTownNames(towns)
            model.query = query
            window.advance(600)
            repeat(2) {
                window.renderFrame()
                window.advance(0)
            }
        }
    }
    photoSearch("photos-search", ThemeMode.Light, "")
    photoSearch("photos-search-dark", ThemeMode.Dark, "", towns = true)
    photoSearch("photos-search-town-names", ThemeMode.Light, "", towns = true)
    photoSearch("photos-search-found", ThemeMode.Light, "nov")
    photoSearch("photos-search-place", ThemeMode.Light, "vienna", towns = true)

    // The camera (W6), with a made-up camera: the grid, a tap's focus ring, the zoom at 2 and
    // the last photo; the self-timer counting; the photo another app asked for; no permission.
    val cameraPhoto = kotlinx.coroutines.runBlocking {
        val media = dev.kpui.examples.apps.gallery.SampleMedia(picture = ::swatch)
        media.picture(media.media().items.first { !it.video && it.width > it.height })
    }
    fun camera(name: String, request: Boolean = false, setUp: (dev.kpui.examples.apps.camera.CameraModel) -> Unit) {
        val hardware = dev.kpui.examples.apps.camera.SampleCamera(pictures = { cameraPhoto })
        val model = dev.kpui.examples.apps.camera.CameraModel(hardware, request = request)
        model.resume()
        // In the window: the self-timer's count runs on the window's clock.
        shot(name, 390, 800, ThemeMode.Dark, { dev.kpui.examples.apps.camera.CameraView(model) }) { window ->
            setUp(model)
            window.renderFrame()
        }
    }
    camera("camera") { model ->
        model.toggleGrid()
        model.zoomTo(2f)
        model.shutter()
        model.focusAt(0.62f, 0.4f)
    }
    camera("camera-timer") { model ->
        model.nextTimer()
        model.nextFlash()
        model.shutter()
    }
    camera("camera-request", request = true) { it.shutter() }
    // A video being recorded for a minute and a quarter; the exposure set brighter beside the
    // focus ring, and the grid's level with the phone turned a little.
    fun cameraWindow(name: String, setUp: (dev.kpui.examples.apps.camera.CameraModel, dev.kpui.examples.apps.camera.SampleCamera, HeadlessWindow) -> Unit) {
        val hardware = dev.kpui.examples.apps.camera.SampleCamera(pictures = { cameraPhoto })
        // How long a video runs is read from the shot's clock, which exists only with its window.
        var clock = { 0L }
        val model = dev.kpui.examples.apps.camera.CameraModel(hardware, now = { clock() })
        shot(name, 390, 800, ThemeMode.Dark, { dev.kpui.examples.apps.camera.CameraView(model) }) { window ->
            clock = { window.clock!!.nowMillis }
            // Only now, so that what the model waits for waits on that clock too.
            model.resume()
            window.renderFrame()
            setUp(model, hardware, window)
            window.renderFrame()
        }
    }
    cameraWindow("camera-video") { model, _, window ->
        model.switchMode(dev.kpui.examples.apps.camera.CaptureMode.Video)
        model.nextFlash()
        model.shutter()
        window.advance(75_000)
    }
    // The same held: the time stands still, and the pause has become the dot that goes on.
    cameraWindow("camera-video-paused") { model, _, window ->
        model.switchMode(dev.kpui.examples.apps.camera.CaptureMode.Video)
        model.shutter()
        window.advance(75_000)
        model.togglePause()
        window.advance(5_000)
    }
    cameraWindow("camera-exposure") { model, hardware, _ ->
        model.toggleGrid()
        hardware.turn(4)
        model.focusAt(0.4f, 0.45f)
        model.exposeTo(1f)
    }
    // A QR code in the picture: its chip over the preview, above the zoom.
    fun cameraCode(name: String, text: String) {
        val hardware = dev.kpui.examples.apps.camera.SampleCamera(pictures = { cameraPhoto })
        val model = dev.kpui.examples.apps.camera.CameraModel(hardware)
        model.resume()
        shot(name, 390, 800, ThemeMode.Dark, { dev.kpui.examples.apps.camera.CameraView(model) }) { window ->
            hardware.showCode(text)
            window.renderFrame()
        }
    }
    // Held sideways, with the controls at the ends of the picture.
    shot("camera-sideways", 844, 390, ThemeMode.Dark, {
        dev.kpui.examples.apps.camera.CameraView(dev.kpui.examples.apps.camera.CameraModel(dev.kpui.examples.apps.camera.SampleCamera(pictures = { cameraPhoto })).also { it.resume() })
    }) {}
    cameraCode("camera-qr", "https://kpui.dev/docs/getting-started")
    cameraCode("camera-qr-wifi", "WIFI:T:WPA;S:Home network;P:secret;;")

    // The toolbox: every app on its page, two of them open, a search, and a phone's width.
    fun toolbox(name: String, width: Int, height: Int, mode: ThemeMode, act: (dev.kpui.examples.apps.toolbox.ToolboxModel, HeadlessWindow) -> Unit = { _, _ -> }) {
        lateinit var model: dev.kpui.examples.apps.toolbox.ToolboxModel
        // No windows here: an app that is asked for counts as open.
        model = dev.kpui.examples.apps.toolbox.ToolboxModel({ app -> model.opened(app.id) })
        shot(name, width, height, mode, { dev.kpui.examples.apps.toolbox.ToolboxView(model, dev.kpui.examples.apps.toolbox.toolboxThemes(it)) }) { window ->
            act(model, window)
        }
    }
    toolbox("toolbox", 1000, 700, ThemeMode.Light)
    toolbox("toolbox-dark", 1000, 700, ThemeMode.Dark) { _, window ->
        window.clickText("Photos")
        window.clickText("Notes")
    }
    toolbox("toolbox-search", 1000, 700, ThemeMode.Light) { _, window -> window.window.textInput("ph") }
    toolbox("toolbox-phone", 390, 800, ThemeMode.Dark)
    // What floats at the top is cut in the shape the user picked for all apps.
    for (shape in dev.kpui.examples.apps.AppShape.entries) {
        look.choose(shape)
        val name = shape.name.lowercase()
        files("top-shape-$name-files", 390, 800, ThemeMode.Light)
        weather("top-shape-$name-weather", ThemeMode.Dark, noon, places = true)
    }
    look.reset()
    // Each app on a phone with a status bar, scrolled, light and dark: what it shows runs on
    // under its buttons and the status bar (docs/LOOK.md, "The top is
    // the page's"). `shot` gives every "top-" picture the bar and the scrolling.
    for (mode in listOf(ThemeMode.Light, ThemeMode.Dark)) {
        val m = mode.name.lowercase()
        notes("top-notes-$m", 390, 800, mode)
        files("top-files-$m", 390, 800, mode)
        messages("top-messages-$m", mode, null)
        messages("top-messages-thread-$m", mode, 1L)
        settings("top-settings-$m", mode)
        calendar("top-calendar-list-$m", 390, 800, mode, dev.kpui.examples.apps.calendar.CalendarPage.List)
        calendar("top-calendar-month-$m", 390, 800, mode, dev.kpui.examples.apps.calendar.CalendarPage.Month)
        clock("top-clock-$m", mode, { c, _ -> c.someAlarms() })
        health("top-health-$m", mode)
        steps("top-steps-$m", mode)
        recents("top-phone-recents-$m", mode, openFirst = false)
        contactPage("top-phone-contact-$m", mode, 2)
        ownContacts("top-contacts-$m", 390, 800, mode) { _, _ -> }
        photos("top-photos-$m", 390, mode)
        shot("top-chat-$m", 390, 800, mode, { ChatView(ChatModel(), chatThemes(it)) }) {}
        pdf("top-pdf-$m", mode) { model, _ -> model.show(1) }
        // The pages behind the first screens: they have a bar of their own, over what they show.
        calendar("top-calendar-event-$m", 390, 560, mode, dev.kpui.examples.apps.calendar.CalendarPage.List) { it.openEvent("e12", null) }
        calendar("top-calendar-editor-$m", 390, 800, mode, dev.kpui.examples.apps.calendar.CalendarPage.List) { it.newEvent() }
        calendar("top-calendar-search-$m", 390, 800, mode, dev.kpui.examples.apps.calendar.CalendarPage.List) { it.openSearch(); it.query = "e" }
        clock("top-clock-edit-$m", mode, { c, _ -> c.someAlarms(); c.edit(c.alarms.first()) })
        contactEditor("top-phone-editor-$m", mode, 2)
        photoSearch("top-photos-search-$m", mode, "2026")
        photo("top-photos-trash-$m", mode = mode) { model, window ->
            repeat(30) {
                model.open(model.media.first())
                model.trashShown()
                window.advance(0)
            }
            // Past the line that says so.
            window.advance(5_000)
            model.back()
            model.openTrash()
            window.advance(0)
        }
        weather("top-weather-places-$m", mode, noon, places = true)
        notes("top-notes-open-$m", 390, 560, mode, open = "trip.md")
        notes("top-notes-read-$m", 390, 560, mode, open = "trip.md", read = true, colours = mapOf("trip.md" to dev.kpui.examples.apps.notes.NoteColor.entries[3]))
        maps("top-maps-settings-$m", mode, height = 560, safe = Edges(36f, 0f, 48f, 0f)) { model, window ->
            model.openSettings()
            window.advance(dev.kpui.Nav.SLIDE_MILLIS.toLong())
        }
        // What a bar stays below, tabs or the field for a message, fades out above it (docs/LOOK.md,
        // "The foot is the page's too").
        calendar("foot-calendar-week-$m", 390, 640, mode, dev.kpui.examples.apps.calendar.CalendarPage.Week)
        calendar("foot-calendar-month-$m", 390, 560, mode, dev.kpui.examples.apps.calendar.CalendarPage.Month)
        clock("foot-clock-$m", mode, { c, _ -> for (hour in 6..18) c.requestAlarm(hour, 30, dev.kpui.examples.apps.clock.Alarm.WEEKDAYS, "Shift", skipUi = true) })
        clock("foot-clock-laps-$m", mode, { c, time -> c.tab = dev.kpui.examples.apps.clock.ClockTab.Stopwatch; c.stopwatchToggle(); repeat(20) { time.millis += 61_300L; c.tick(); c.lap() } })
        messages("foot-messages-$m", mode, 1L, writing = true)
        photos("foot-photos-$m", 390, mode)
    }
}

/** A Skia image of the editor's pixels, as the desktop's media source makes them. */
private fun imageOf(p: dev.kpui.examples.apps.gallery.Pixels): dev.kpui.Image {
    val bytes = java.nio.ByteBuffer.allocate(p.argb.size * 4).order(java.nio.ByteOrder.LITTLE_ENDIAN)
    bytes.asIntBuffer().put(p.argb)
    val image = org.jetbrains.skia.Image.makeRaster(
        org.jetbrains.skia.ImageInfo(p.width, p.height, org.jetbrains.skia.ColorType.BGRA_8888, org.jetbrains.skia.ColorAlphaType.UNPREMUL),
        bytes.array(),
        p.width * 4,
    )
    return dev.kpui.Image(p.width, p.height, image)
}

/** A made-up photo for a sample file: sky, hills and a sun, its hue from [seed]. */
private fun fileSwatch(seed: Int, width: Int, height: Int): Image {
    val surface = org.jetbrains.skia.Surface.makeRasterN32Premul(width, height)
    val canvas = surface.canvas
    val hue = (seed * 47 % 360).toFloat()
    val sky = org.jetbrains.skia.Paint().apply { color = hsla(hue, 0.55f, 0.72f).argb }
    canvas.drawRect(org.jetbrains.skia.Rect.makeWH(width.toFloat(), height.toFloat()), sky)
    val ground = org.jetbrains.skia.Paint().apply { color = hsla((hue + 40) % 360, 0.45f, 0.38f).argb }
    canvas.drawCircle(width * 0.3f, height * 1.05f, height * 0.55f, ground)
    canvas.drawCircle(width * 0.85f, height * 1.1f, height * 0.5f, ground)
    val sun = org.jetbrains.skia.Paint().apply { color = 0xFFFFF1B8.toInt() }
    canvas.drawCircle(width * 0.72f, height * 0.28f, height * 0.12f, sun)
    return Image(width, height, surface.makeImageSnapshot())
}

/**
 * Pictures for [SampleCatalog]'s apps where kpui's stand beside the phone's own: kpui's as the
 * phone shows them, the made-up others with the same drawing on another colour, and round.
 */
private fun suiteIcons(): Map<String, Image> {
    fun picture(icon: AppIcon, radius: Float): Image {
        val side = 112
        val window = HeadlessWindow(side / 2, side / 2, scale = 2f) {
            object : View() {
                override fun render(): Element = div { sizeFull(); appIcon(icon, (side / 2).px, 0.px) }
            }
        }
        val drawn = ImageIO.read(window.renderPng().inputStream())
        window.dispose()
        // The window has no transparent corners to give, so they are cut here.
        val cut = BufferedImage(side, side, BufferedImage.TYPE_INT_ARGB)
        cut.createGraphics().apply {
            setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
            paint = TexturePaint(drawn, Rectangle(0, 0, side, side))
            fill(RoundRectangle2D.Float(0f, 0f, side.toFloat(), side.toFloat(), radius, radius))
            dispose()
        }
        return decodeImage(ByteArrayOutputStream().also { ImageIO.write(cut, "png", it) }.toByteArray())
    }
    val drawings = with(ToolboxIcons) {
        mapOf(
            "home" to Launcher, "phone" to Phone, "messages" to Messages, "clock" to Clock, "calendar" to Calendar, "camera" to Camera,
            "photos" to Photos, "maps" to Maps, "weather" to Weather, "notes" to Notes, "files" to Files, "calculator" to Calculator,
        )
    }
    val names = mapOf("home" to "old.home.screen", "photos" to "gallery")
    val icons = HashMap<String, Image>()
    drawings.entries.forEachIndexed { i, (name, icon) ->
        icons["kpui.$name"] = picture(icon, radius = 62f)
        val hue = (200f + i * 67f) % 360f
        val layers = icon.layers.map { AppIconLayer(it.path, it.stroke) }.toTypedArray()
        icons["sample.${names[name] ?: name}"] = picture(AppIcon(hsla(hue, 0.45f, 0.6f), hsla(hue, 0.5f, 0.42f), *layers), radius = 112f)
    }
    return icons
}

/** A drawn lake between hills, as somebody's photo. */
private fun lake(): ByteArray {
    val surface = org.jetbrains.skia.Surface.makeRasterN32Premul(640, 480)
    val canvas = surface.canvas
    val sky = org.jetbrains.skia.Paint().apply { color = 0xFFA9C9F5.toInt() }
    canvas.drawRect(org.jetbrains.skia.Rect.makeWH(640f, 330f), sky)
    canvas.drawCircle(520f, 90f, 40f, org.jetbrains.skia.Paint().apply { color = 0xFFFFE08A.toInt() })
    val water = org.jetbrains.skia.Paint().apply { color = 0xFF2E6F95.toInt() }
    canvas.drawRect(org.jetbrains.skia.Rect.makeXYWH(0f, 300f, 640f, 180f), water)
    val hills = org.jetbrains.skia.Paint().apply { color = 0xFF3A5A40.toInt() }
    canvas.drawCircle(160f, 360f, 150f, hills)
    canvas.drawCircle(470f, 380f, 190f, hills)
    canvas.drawRect(org.jetbrains.skia.Rect.makeXYWH(0f, 330f, 640f, 150f), water)
    return surface.makeImageSnapshot().encodeToData(org.jetbrains.skia.EncodedImageFormat.PNG)!!.bytes
}

/** The skin of [name] in docs/skins as a ZIP file. */
private fun zippedSkin(name: String): PickedFile {
    val folder = File("../../docs/skins/$name").takeIf { it.isDirectory } ?: File("docs/skins/$name")
    val bytes = java.io.ByteArrayOutputStream()
    java.util.zip.ZipOutputStream(bytes).use { zip ->
        for (file in folder.walkTopDown().filter { it.isFile }.sorted()) {
            zip.putNextEntry(java.util.zip.ZipEntry(file.relativeTo(folder).invariantSeparatorsPath))
            zip.write(file.readBytes())
            zip.closeEntry()
        }
    }
    return PickedFile("$name.zip", bytes.size().toLong()) { bytes.toByteArray() }
}

/** The files of skins for as long as a picture takes. */
private class MemorySkins : dev.kpui.skin.SkinFiles {
    private val files = HashMap<String, ByteArray>()
    override suspend fun list(): List<String> = files.keys.toList()
    override suspend fun read(name: String): ByteArray? = files[name]
    override suspend fun write(name: String, bytes: ByteArray) { files[name] = bytes }
    override suspend fun delete(name: String) { files.remove(name) }
}

/** A skin as somebody else would send it, for the pictures of what its user is shown. */
private fun harbour(app: String, more: String, ink: String = "#12303f"): PickedFile {
    val text = """{
      "format": 1, "app": "$app", "contract": 1, "id": "com.example.harbour", "name": "Harbour", "author": "Mara Lindt",
      "tokens": {
        "colors": {
          "light": { "window": "#e8eef1", "surface": "#ffffff", "text": "$ink", "textMuted": "#3f5b69", "accent": "#0b6280", "onAccent": "#ffffff" },
          "dark": { "window": "#0f1f28", "surface": "#1b313d", "text": "#e6f0f4", "textMuted": "#a5bdc9", "accent": "#ffb454", "onAccent": "#1b1204" }
        },
        "corners": "square"
      }$more
    }"""
    return PickedFile("harbour.json", text.length.toLong()) { text.encodeToByteArray() }
}

/** Its arrangement for the calculator: the tools at the bottom, and a tall "=" on the right. */
private const val HARBOUR_KEYS = """,
      "styles": { "digit": { "fill": "surface", "text": "text", "radius": 6 }, "operator": { "radius": 6 }, "clear": { "radius": 6 }, "equals": { "radius": 6 } },
      "screens": { "basic": [{ "root": { "column": [
        { "slot": "display.primary", "weight": 1 }, { "slot": "display.result" },
        { "grid": [
          ["keypad.clear", "keypad.brackets", "keypad.percent", "keypad.divide", "tools.backspace"],
          ["keypad.digit.7", "keypad.digit.8", "keypad.digit.9", "keypad.times", "keypad.equals"],
          ["keypad.digit.4", "keypad.digit.5", "keypad.digit.6", "keypad.minus", "keypad.equals"],
          ["keypad.digit.1", "keypad.digit.2", "keypad.digit.3", "keypad.plus", "keypad.equals"],
          ["keypad.sign", "keypad.digit.0", "keypad.digit.0", "keypad.point", "keypad.equals"]
        ], "gap": 6, "weight": 1.6 },
        { "row": [
          { "slot": "tools.history" }, { "slot": "tools.converter" }, { "slot": "tools.programmer" }, { "slot": "tools.scientific" },
          { "space": 1 }, { "slot": "tools.feedback" }, { "slot": "tools.look" }
        ] }
      ], "gap": 8, "pad": 16 } }] }"""
