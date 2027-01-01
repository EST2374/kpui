package dev.kpui

import dev.kpui.desktop.HeadlessWindow
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.io.ByteArrayInputStream
import java.io.File
import javax.imageio.ImageIO
import kotlin.io.encoding.Base64
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

// The code samples of the guides and component pages on the project's site (site/docs and
// site/components). They are compiled here, and the tests below drive some of them, so that a
// page cannot show code that no longer builds. Change a sample here and on its page together.

// --- Getting started (site/docs/getting-started.html) ---------------------------------------

class Counter : View() {
    private var count by state(0)

    override fun render() = surface {
        col(); center(); gap(12.px)
        text("Count: $count") { textSize(20.px) }
        button("+1", ButtonVariant.Primary) { onClick { count++ } }
    }
}

// --- Views and state (site/docs/state.html) -------------------------------------------------

data class Added(val item: String)

class TodoModel : Entity() {
    var items by state(listOf<String>())

    fun add(item: String) {
        items = items + item
        emit(Added(item))
    }
}

class TodoView(private val model: TodoModel) : View() {
    private var draft by state("")

    override fun render() = surface {
        col(); gap(2); p(4)
        div {
            row(); gap(2)
            textField(draft, placeholder = "New item", style = { flex1() }) { draft = it }
            button("Add", ButtonVariant.Primary) {
                onClick { if (draft.isNotBlank()) { model.add(draft); draft = "" } }
            }
        }
        for (item in model.items) child(item, ::ItemRow) { it.label = item }
    }
}

class ItemRow : View() {
    var label by state("")
    private var done by state(false)

    override fun render() = checkbox(done, label) { done = it }
}

class LastAdded(model: TodoModel) : View() {
    private var last by state("nothing yet")

    init {
        subscribe<Added>(model) { last = it.item }
    }

    override fun render() = text("Last added: $last")
}

class Stopwatch : View() {
    private var seconds by state(0)

    init {
        launch {
            while (true) {
                delay(1000)
                seconds++
            }
        }
    }

    override fun render() = text("$seconds s")
}

class Notes(private val read: () -> List<String>) : Entity() {
    var titles by state(emptyList<String>())

    init {
        launch { titles = withContext(Dispatchers.Default) { read() } }
    }
}

class NoteList(private val notes: Notes) : View() {
    override fun render() = div {
        col()
        for (title in notes.titles) text(title)
    }
}

class Adaptive : View() {
    override fun render() = div {
        if (windowSizeClass() == SizeClass.Compact) col() else row()
        gap(2)
        text("Sidebar")
        text("Content")
    }
}

class Tiles(private val names: List<String>) : View() {
    private var room by state(Size.Zero)

    override fun render() = div {
        row(); wrap(); wFull()
        onSizeChange { room = it }
        // As many columns as fit, each at least 160 wide.
        val columns = (room.width / 160).toInt().coerceAtLeast(1)
        for (name in names) div { w((room.width / columns).px); p(2); text(name) }
    }
}

// --- Layout and styling (site/docs/layout.html) ---------------------------------------------

class Toolbar : View() {
    private var open by state(false)

    override fun render() = div {
        row(); itemsCenter(); gap(2); px(4); h(48.px)
        borderB(1.px); borderColor(theme.palette.border)
        text("Inbox") { semibold() }
        spacer()
        div {
            p(2); rounded(6.px); cursorPointer()
            hover { bg(theme.palette.surfaceHover) }
            active { bg(theme.palette.surfacePressed) }
            animate(if (open) 1f else 0.6f) { t -> opacity(t) }
            onClick { open = !open }
            text(if (open) "Close" else "Open")
        }
    }
}

fun toolbarAsChain(open: Boolean, toggle: () -> Unit): Div =
    div().row().itemsCenter().gap(2).px(4).h(48.px)
        .child(text("Inbox").semibold())
        .child(spacer())
        .child(button(if (open) "Close" else "Open").onClick { toggle() })

class Address : View() {
    private var name by state("")
    private var street by state("")
    private var city by state("")

    override fun render() = surface {
        gridCols(auto, 1.fr); gap(3); itemsCenter(); p(4)
        heading("Delivery address") { colSpanFull() }
        text("Name"); textField(name) { name = it }
        text("Street"); textField(street) { street = it }
        text("City"); textField(city) { city = it }
    }
}

class Names(private val names: List<String>) : View() {
    override fun render() = div {
        col(); h(320.px)
        uniformList(count = names.size, itemHeight = 32.px, block = { flex1() }) { index ->
            px(3); itemsCenter()
            text(names[index])
        }
    }
}

class Notice(private val saved: Int, private val files: Int, private val openGuide: () -> Unit) : View() {
    override fun render() = div {
        col(); gap(2); p(4)
        text {
            append("Read ")
            span("the guide") { id("guide"); textColor(theme.palette.accent); underline(); onClick { openGuide() } }
            append(" or ask in ")
            span("#help") { bold(); bg(theme.palette.surfaceHover) }
            append(".")
        }
        // Or by position, in a text that is already there.
        val count = saved.toString()
        text("Saved $count of $files files").span(6, 6 + count.length) { bold() }
    }
}

class Figure(file: ByteArray) : View() {
    private val model = Model3D.gltf(file)
    private val pose = model.pose()
    private val walk = model.animation("Walk")
    private val place = Transform3D()

    override fun render() = canvas({ size(240.px) }) {
        if (walk != null) {
            pose.rest().animate(walk, frameTimeNanos / 1e9f)
            nextFrame()
        }
        val camera = Camera(Point3D(0f, 1.2f, 5f), target = Point3D(0f, 0.9f, 0f))
        scene3d(camera, Lighting()) {
            model(pose, place.reset().rotateY(30f), castsShadow = true)
        }
    }
}

class Sticker(file: ByteArray) : View() {
    private val animation = AnimatedImage.gif(file)
    private var playing by state(true)

    override fun render() = div {
        img(animation, playing) {
            size(96.px)
            onClick { playing = !playing }
        }
    }
}

class Attachment(val picture: ImageRequest, val thumbnail: ImageRequest) : View() {
    override fun render() = div {
        img(picture) {
            size(240.px)
            placeholder(thumbnail)
            play()
        }
    }
}

class PhotoLook(val photo: Image) : View() {
    private var light by state(0f)

    override fun render() = div {
        col(); gap(2)
        img(photo) { colorFilter(ColorMatrix.Sepia.fade(0.6f).then(ColorMatrix.brightness(light))) }
        slider(light, -0.5f..0.5f) { light = it }
    }
}

// --- Colour, type, spacing and shape (site/docs/styles.html) ------------------------------------

class OrderCard : View() {
    override fun render() = surface {
        col(); gap(3); p(4)
        heading("Order 4711", level = 2)
        div {
            col(); gap(1); p(4)
            bg(theme.palette.surface); border(theme.metrics.borderWidth, theme.palette.border)
            rounded(16.px, theme.metrics.dropCorner, 16.px, 16.px)
            text("Ships today") { medium() }
            caption("Two parcels, from Vienna")
        }
    }
}

// --- Components and theming (site/docs/theming.html) ----------------------------------------

class Settings : View() {
    private var name by state("")
    private var notify by state(true)
    private var volume by state(0.5f)

    override fun render() = surface {
        col(); gap(3); p(4)
        card {
            col(); gap(3)
            heading("Profile")
            textField(name, placeholder = "Name") { name = it }
            checkbox(notify, "Notifications") { notify = it }
            slider(volume, style = { w(200.px) }) { volume = it }
            button("Save", ButtonVariant.Primary) { onClick { } }
        }
    }
}

fun brandThemes(): Themes {
    val brand = Theme.light().withAccent(rgb(0x7C3AED)).styled {
        button { roundedFull() }
        button(ButtonVariant.Primary) { shadowMd() }
        rule("card") { rounded(18.px) }
    }
    return Themes(light = brand)
}

fun leafThemes() = Themes(
    light = Theme.light().withCorners(CornerStyle.Leaf, radius = 10.px),
    dark = Theme.dark().withCorners(CornerStyle.Leaf, radius = 10.px),
)

fun materialThemes(color: Color) = Themes(
    light = material3Theme(seed = color),
    dark = material3Theme(seed = color, dark = true),
)

fun calmThemes(): Themes {
    val light = Theme.light()
    return Themes(light = light.copy(motion = light.motion.scaled(1.5f)))
}

class DarkPanel : View() {
    override fun render() = surface {
        col(); gap(2); p(4)
        text("Light around")
        themed(Theme.dark()) {
            p(4); bg(theme.palette.window)
            button("Inside a dark panel") { }
        }
    }
}

// --- Input (site/docs/input.html) -----------------------------------------------------------

class Editor : View() {
    private var saved by state(0)
    private var menuOpen by state(false)

    override fun render() = surface {
        col(); gap(2); p(4)
        keyContext("Editor")
        onAction<Save> { saved++ }
        onKey("escape") { menuOpen = false }
        text("Saved $saved times")
        button("File") {
            id("file")
            onClick { menuOpen = !menuOpen }
            menu(menuOpen, onClose = { menuOpen = false }) {
                item("Save", shortcut = "Ctrl+S") { saved++ }
                item("Delete", danger = true) { }
            }
        }
    }
}

class Swipe : View() {
    private var pull by state(0f)
    private var gone by state(false)

    override fun render() = surface {
        if (gone) return@surface
        div {
            id("card"); relative(); left(pull.px); w(200.px); p(4)
            onDrag(DragAxis.Horizontal) { drag ->
                val ends = drag.phase == GesturePhase.End
                // Let go far enough away, or fast enough, it stays away.
                if (ends) gone = !drag.cancelled && (drag.movedX > 100f || drag.velocityX > 800f)
                pull = if (ends) 0f else drag.movedX
            }
            text("Swipe me away")
        }
    }
}

class Finder : View() {
    private val field = FocusHandle()
    private var query by state("")

    override fun render() = surface {
        row(); gap(2); p(4)
        textField(query, "Find", style = { trackFocus(field) }) { query = it }
        button("Clear") { onClick { query = ""; field.focus() } }
    }
}

class RenameField : View() {
    private var name by state("Untitled")
    private var saved by state("")

    override fun render() = surface {
        col(); gap(2); p(4)
        textField(name, style = { autoFocus(); selectAllOnFocus(); onSubmit { saved = name } }) { name = it }
        caption(if (saved.isEmpty()) "Enter renames" else "Renamed to $saved")
    }
}

class QuickOpen : View() {
    private val matches = FocusHandle()
    private var query by state("")
    private var opened by state("")

    override fun render() = surface {
        col(); gap(2); p(4)
        textField(query, "File name", style = {
            onKeyDown { event -> if (event.key == Keys.Down) matches.focus() else event.propagate() }
        }) { query = it }
        button("App.kt") { trackFocus(matches); onClick { opened = "App.kt" } }
        button("Util.kt") { onClick { opened = "Util.kt" } }
        caption(if (opened.isEmpty()) "Down goes to the files" else "Opened $opened")
    }
}

object Save : Action
object OpenMenu : Action

val editorKeys = Keymap {
    bind("ctrl-s", Save, context = "Editor")
    bind("ctrl-k ctrl-m", OpenMenu)
}

sealed interface MailScreen {
    data object Inbox : MailScreen
    data class Mail(val subject: String) : MailScreen
}

class MailModel : Entity() {
    val nav = Nav<MailScreen>(MailScreen.Inbox)
}

class MailView(private val model: MailModel) : View() {
    override fun render() = surface {
        col()
        navHost(model.nav) { screen ->
            p(4); gap(2)
            when (screen) {
                MailScreen.Inbox -> button("Hello") {
                    onClick { model.nav.push(MailScreen.Mail("Hello")) }
                }
                is MailScreen.Mail -> text("Subject: ${screen.subject}")
            }
        }
    }
}

fun mailSaver(model: MailModel): StateSaver = model.nav.saver(
    encode = { screen ->
        when (screen) {
            MailScreen.Inbox -> "inbox"
            is MailScreen.Mail -> "mail:${screen.subject}"
        }
    },
    decode = { text ->
        when {
            text == "inbox" -> MailScreen.Inbox
            text.startsWith("mail:") -> MailScreen.Mail(text.substringAfter(':'))
            else -> null
        }
    },
)

// --- Settings, files and the system (site/docs/system.html) ---------------------------------

class ReaderSettings : View() {
    private var size by saved("reader.size", 16)
    private var night by saved("reader.night", false)

    override fun render() = surface {
        col(); gap(3); p(4); itemsStart()
        segmentedButton(listOf(14, 16, 20), size, label = { "$it px" }) { size = it }
        checkbox(night, "Dark pages at night") { night = it }
        text("The quick brown fox") { textSize(size.px) }
    }
}

class SignIn(private val connect: suspend (token: String) -> Unit) : View() {
    private var token by state("")
    private var status by state("")

    init {
        launch { Kpui.secrets.read("token")?.let { connect(it); status = "Signed in" } }
    }

    private fun signIn() = launch {
        connect(token)
        status = try {
            Kpui.secrets.write("token", token)
            "Signed in"
        } catch (e: SecretsUnavailableException) {
            "Signed in until you close the app"
        }
    }

    override fun render() = surface {
        col(); gap(2); p(4)
        textField(token, placeholder = "Access token") { token = it }
        button("Sign in", ButtonVariant.Primary) { onClick { signIn() } }
        caption(status)
    }
}

class NoteFile : View() {
    private var name by state("Nothing open")
    private var content by state("")

    private fun open(window: Window) = launch {
        val file = window.pickFiles(types = listOf("text/plain")).firstOrNull() ?: return@launch
        content = file.read().decodeToString()
        name = file.name
    }

    private fun share(window: Window) = launch {
        window.shareFiles(listOf(SharedFile(name, "text/plain", content.encodeToByteArray())))
    }

    override fun render() = surface {
        col(); gap(2); p(4)
        heading(name, level = 2)
        text(content)
        div {
            row(); gap(2)
            button("Open…") { onClick { open(it.window) } }
            button("Share", enabled = content.isNotEmpty()) { onClick { share(it.window) } }
        }
    }
}

class BirthdayList(private val loadNames: suspend () -> List<String>) : View() {
    private var names by state(listOf<String>())
    private var refused by state(false)

    private fun ask(window: Window) = launch {
        val answer = window.ask(PermissionRequest(listOf("android.permission.READ_CONTACTS")))
        refused = !answer.allGranted
        if (answer.allGranted) names = loadNames()
    }

    override fun render() = surface {
        col(); gap(2); p(4)
        for (name in names) text(name)
        if (names.isEmpty()) button("Show birthdays from my contacts") { onClick { ask(it.window) } }
        if (refused) caption("Without your contacts there are no birthdays to show. You can allow them in the phone's settings.")
    }
}

val teaChannel = NotificationChannel("tea", "Tea timer", NotificationImportance.High)

fun teaIsReady() = Kpui.notifications.post(
    Notification(
        id = "tea", channel = teaChannel, title = "Your tea is ready", text = "Steeped for four minutes",
        actions = listOf(NotificationAction("again", "Another cup")),
    ),
)

fun listenForTea(brewAgain: () -> Unit) = Kpui.notifications.onResponse(teaChannel.id) { response ->
    if (response.action == "again") brewAgain()
}

class Rating : View() {
    private var stars by state(3)

    override fun render() = surface {
        col(); gap(2); p(4)
        div {
            row(); gap(1); focusable()
            role(Role.Slider); label("Rating"); valueText("$stars of 5 stars")
            onAccessibilityAction(AccessibilityAction.Increment) { stars = minOf(5, stars + 1) }
            onAccessibilityAction(AccessibilityAction.Decrement) { stars = maxOf(1, stars - 1) }
            for (star in 1..5) div {
                size(32.px); roundedFull(); cursorPointer()
                bg(if (star <= stars) theme.palette.accent else theme.palette.track)
                onMouseDown { stars = star }
            }
        }
        div { liveRegion(); caption(if (stars == 5) "Thank you!" else "Tell us what is missing") }
    }
}

// --- Buttons (site/components/buttons.html) --------------------------------------------------------

class ButtonsSample : View() {
    private var saved by state(0)

    override fun render() = surface {
        row(); gap(2); p(4)
        button("Save", ButtonVariant.Primary) { onClick { saved++ } }
        button("Cancel") { onClick { } }
        button("More", ButtonVariant.Ghost) { tooltip("More actions") }
        button("Delete", ButtonVariant.Danger, enabled = saved > 0) { onClick { saved = 0 } }
    }
}

class CopyButtonSample : View() {
    override fun render() = surface {
        row(); itemsCenter(); gap(2); p(4)
        text("kpui.example/invite")
        copyButton("https://kpui.example/invite", "Copy link")
    }
}

class IconButtonSample : View() {
    private var starred by state(false)

    override fun render() = surface {
        row(); gap(2); p(4)
        iconButton("M15 5l-7 7 7 7", "Back") { onClick { } }
        iconButton(STAR, "Star", selected = starred, filled = true) {
            onClick { starred = !starred }
        }
    }

    private companion object {
        const val STAR = "M12 3.5l2.6 5.3 5.9.9-4.3 4.1 1 5.8L12 16.9l-5.2 2.7 1-5.8-4.3-4.1 5.9-.9z"
    }
}

// --- Choices and the main pages (site/components/selection.html, chips.html, navigation-bar.html) ---

class SelectionSample : View() {
    private var subscribed by state(true)
    private var size by state("M")
    private var dark by state(false)

    override fun render() = surface {
        col(); gap(2); p(4)
        checkbox(subscribed, "Newsletter") { subscribed = it }
        for (option in listOf("S", "M", "L")) radio(size == option, option) { size = option }
        switch(dark, style = { label("Dark mode") }) { dark = it }
    }
}

class ChipsSample : View() {
    private var unit by state("Metres")

    override fun render() = surface {
        row(); gap(2); p(4)
        for (choice in listOf("Metres", "Feet", "Miles")) {
            chip(choice, selected = choice == unit) { onClick { unit = choice } }
        }
    }
}

class SegmentedSample : View() {
    private var range by state("Week")

    override fun render() = surface {
        col(); gap(3); p(4); itemsStart()
        segmentedButton(listOf("Day", "Week", "Month"), range) { range = it }
        caption("Showing a $range".lowercase())
    }
}

class SelectSample : View() {
    private var language by state("English")
    private var open by state(false)

    override fun render() = surface {
        col(); gap(3); p(4); itemsStart()
        select(listOf("English", "German", "Italian"), language, open, onOpenChange = { open = it }, name = "Language") {
            language = it
        }
        caption("Writing in $language")
    }
}

class NavigationBarSample : View() {
    private var page by state("Alarms")

    override fun render() = surface {
        col()
        div { col(); flex1(); center(); text("The $page page") }
        navigationBar {
            navigationItem("Alarms", BELL, selected = page == "Alarms") { page = "Alarms" }
            navigationItem("Timer", HOURGLASS, selected = page == "Timer") { page = "Timer" }
        }
    }
}

class RailSample : View() {
    private var page by state("Inbox")
    private var expanded by state(false)

    private fun Div.pages() {
        navigationHeading("Mail")
        navigationItem("Inbox", BELL, selected = page == "Inbox", badge = 24) { page = "Inbox" }
        navigationItem("Later", HOURGLASS, selected = page == "Later") { page = "Later" }
    }

    override fun render() = surface {
        val phone = windowSizeClass() == SizeClass.Compact
        if (phone) col() else row()
        if (!phone) {
            navigationRail(expanded, onExpandedChange = { expanded = it }, header = {
                navigationAction("Write", Icons.Plus) { page = "New mail" }
            }) { pages() }
        }
        div { col(); flex1(); minW(0.px); center(); text("The $page page") }
        if (phone) navigationBar { pages() }
    }
}

class NavigationDrawerSample : View() {
    private var page by state("Inbox")
    private var open by state(false)

    override fun render() = surface {
        col()
        topBar(page, leading = { iconButton(Icons.Menu, "Folders") { onClick { open = true } } })
        navigationDrawer(open, onClose = { open = false }) {
            navigationHeading("Mail")
            navigationItem("Inbox", BELL, selected = page == "Inbox", badge = 24) { page = "Inbox" }
            navigationItem("Later", HOURGLASS, selected = page == "Later") { page = "Later" }
        }
    }
}

class BadgeSample : View() {
    private var unread by state(3)

    override fun render() = surface {
        col()
        div { col(); flex1(); center(); text("$unread unread") }
        navigationBar {
            navigationItem("Inbox", BELL, selected = true, style = {
                badge(unread, label = "$unread unread") { absolute(); top(6.px); left(50.percent); ml(4.px) }
            }) { unread = 0 }
            navigationItem("Timer", HOURGLASS, selected = false) {}
        }
    }
}

private const val BELL = "M6 9a6 6 0 0 1 12 0c0 6 2 7 2 7H4s2-1 2-7zM10 20h4"
private const val TRASH = "M5 7h14M10 7V4.5h4V7M7 7l1 13h8l1-13"
private const val HOURGLASS = "M7 3.5h10M7 20.5h10M8 3.5c0 5 8 5 8 17M16 3.5c0 5-8 5-8 17"

// --- List items (site/components/lists.html) ----------------------------------------------------

class ListSample : View() {
    private var vibrates by state(true)
    private var opened by state("nothing yet")

    override fun render() = surface {
        col(); gap(4); p(4)
        listGroup("Sound") {
            listItem("Ringtone", detail = "Rain on the window", icon = BELL, onClick = { opened = "Ringtone" })
            switchItem("Vibrate", vibrates, detail = "Also while it rings") { vibrates = it }
        }
        caption("Opened: $opened")
    }
}

class SwipeSample : View() {
    private var mails by state(listOf("Anna", "Ben", "Clara"))
    private var deleted by state<String?>(null)

    override fun render() = surface {
        col()
        list(count = mails.size, key = { mails[it] }, block = { flex1() }) { index ->
            val mail = mails[index]
            swipeActions(end = SwipeAction("Delete", TRASH, danger = true) { mails = mails - mail; deleted = mail }) {
                listItem(mail, detail = "See you tomorrow", onClick = {})
            }
        }
        deleted?.let { mail -> snackbar("Mail from $mail deleted", action = "Undo", onAction = { mails = mails + mail; deleted = null }) }
    }
}

// --- Values and progress (site/components/sliders.html, pickers.html, charts.html) -----------------

class SlidersSample : View() {
    private var volume by state(0.4f)
    private var rating by state(3f)

    override fun render() = surface {
        col(); gap(3); p(4); w(280.px)
        slider(volume, style = { label("Volume") }) { volume = it }
        slider(rating, range = 1f..5f, step = 1f, style = { label("Rating") }) { rating = it }
        progressBar(volume)
    }
}

class QrCodeSample : View() {
    private val invite = QrCode.of("https://example.org/join/7Q4X")

    override fun render() = surface {
        col(); gap(2); p(4); itemsCenter()
        invite?.let { qrCode(it, "Invitation as a QR code") }
        caption("Point another phone's camera at it")
    }
}

class BarChartSample : View() {
    private val days = listOf("Mon", "Tue", "Wed", "Thu", "Fri", "Sat", "Sun")
    private val steps = listOf(6204f, 9120f, 4310f, 11020f, 7600f, 2980f, 0f)
    private var day by state(3)

    override fun render() = surface {
        col(); gap(3); p(4)
        text("${days[day]}: ${steps[day].toInt()} steps")
        barChart(
            steps, days, selected = day, goal = 8000f,
            describe = { "${days[it]}, ${steps[it].toInt()} steps" },
        ) { day = it }
    }
}

class ProgressCircleSample : View() {
    private var loading by state(true)

    override fun render() = surface {
        row(); gap(3); p(4); itemsCenter()
        if (loading) progressCircle() else progressCircle(1f)
        button(if (loading) "Stop" else "Load again") { onClick { loading = !loading } }
    }
}

class TimePickerSample : View() {
    private var hour by state(7)
    private var minute by state(30)
    private var part by state(TimePart.Hours)

    override fun render() = surface {
        col(); gap(3); p(4)
        timePicker(hour, minute, part, onPartChange = { part = it }) { h, m -> hour = h; minute = m }
        caption("Rings at $hour:${minute.toString().padStart(2, '0')}")
    }
}

class TimeWheelsSample : View() {
    private var hour by state(7)
    private var minute by state(30)

    override fun render() = surface {
        col(); gap(3); p(4)
        timeWheels(hour, minute) { h, m -> hour = h; minute = m }
        caption("Rings at $hour:${minute.toString().padStart(2, '0')}")
    }
}

class DatePickerSample : View() {
    private var day by state(CalendarDate(2026, 12, 20))
    private var shown by state(day)
    private var part by state(DatePart.Days)

    override fun render() = surface {
        col(); gap(3); p(4)
        datePicker(day, shown, onMonthChange = { shown = it }, part = part, onPartChange = { part = it }) { day = it }
        caption("Booked for ${DateNames.English.spoken(day)}")
    }
}

// --- Text field (site/components/text-field.html) --------------------------------------------------

class TextFieldSample : View() {
    private var query by state("")

    override fun render() = surface {
        col(); gap(2); p(4); w(280.px)
        textField(query, placeholder = "Search") { query = it }
        caption(if (query.isEmpty()) "Type to search" else "Searching for $query")
    }
}

class ComposerSample : View() {
    private var draft by state("")

    override fun render() = surface {
        p(4); w(320.px)
        div {
            row(); itemsCenter(); px(2); rounded(24.px)
            border(1.px, theme.palette.border)
            focusWithin { borderColor(theme.palette.accent) }
            textField(draft, placeholder = "Message", style = { bare(); flex1() }) { draft = it }
            iconButton(Icons.Close, "Clear") { onClick { draft = "" } }
        }
    }
}

class SearchFieldSample : View() {
    private var query by state("")
    private var searched by state("")

    override fun render() = surface {
        col(); gap(2); p(4)
        searchField(query, placeholder = "Search apps", onSubmit = { searched = query }, style = { w(280.px) }) {
            query = it
        }
        caption(if (searched.isEmpty()) "Enter searches" else "Searched for $searched")
    }
}

class NotesSample : View() {
    private var notes by state("")

    override fun render() = surface {
        col(); gap(2); p(4); w(320.px)
        textArea(notes, placeholder = "Notes", minLines = 3, style = { maxH(160.px) }) { notes = it }
        selectableText("Order 4711 ships today") { semibold() }
    }
}

class ToolbarSample : View() {
    private var copied by state(0)

    override fun render() = surface {
        col(); gap(2); p(4)
        text("Copied $copied times")
        textToolbar(listOf(TextAction("copy", "Copy") { copied++ }, TextAction("selectAll", "Select all") { }))
    }
}

// --- Surface, card and type (site/components/containers.html) --------------------------------------

class ContainersSample : View() {
    override fun render() = surface {
        p(4)
        card {
            col(); gap(2)
            heading("Storage", level = 2)
            caption("38 of 64 GB used")
            divider()
            text("Photos take most of the space.")
        }
    }
}

// --- Dialog and sheet (site/components/dialogs.html) -----------------------------------------------

class DialogSample : View() {
    private var open by state(false)

    override fun render() = surface {
        p(4)
        button("Delete…", ButtonVariant.Danger) {
            onClick { open = true }
            dialog(open, onClose = { open = false }, title = "Delete the file?") {
                caption("It cannot be restored.")
                div {
                    row(); gap(2); justifyEnd()
                    button("Cancel") { onClick { open = false } }
                    button("Delete", ButtonVariant.Danger) { onClick { open = false } }
                }
            }
        }
    }
}

class ConfirmSample : View() {
    private var notes by state(listOf("Garden", "Soup"))
    private var asking by state<Confirmation?>(null)

    override fun render() = surface {
        col(); gap(2); p(4)
        for (note in notes) button("Delete $note", ButtonVariant.Danger) {
            onClick {
                asking = Confirmation("Delete $note?", "It cannot be brought back.", "Delete") { notes = notes - note }
            }
        }
        confirmDialog(asking, onClose = { asking = null })
    }
}

class PageSample : View() {
    private var settingsOpen by state(false)
    private var sounds by state(true)

    override fun render() = surface {
        p(4)
        button("Settings") {
            onClick { settingsOpen = true }
            page(settingsOpen, onClose = { settingsOpen = false }) {
                topBar("Settings", onBack = { settingsOpen = false })
                div {
                    row(); itemsCenter(); justifyBetween(); px(5)
                    text("Sounds")
                    switch(sounds, style = { label("Sounds") }) { sounds = it }
                }
            }
        }
    }
}

class SnackbarSample : View() {
    private var trashed by state<String?>(null)

    override fun render() = surface {
        col(); p(4)
        button("Move to trash") { onClick { trashed = "Shopping list" } }
        trashed?.let { name ->
            snackbar("$name moved to trash", action = "Undo", onAction = { trashed = null })
        }
    }
}

// --- Menus and tooltips (site/components/menus.html) -----------------------------------------------

class MenuSample : View() {
    private var open by state(false)
    private var last by state("")

    override fun render() = surface {
        col(); gap(2); p(4)
        button("Edit") {
            onClick { open = !open }
            menu(open, onClose = { open = false }) {
                item("Copy", shortcut = "Ctrl+C", mnemonic = 'c') { last = "Copy" }
                item("Paste", shortcut = "Ctrl+V", mnemonic = 'p') { last = "Paste" }
                submenu("Paste as", mnemonic = 'a') {
                    item("Plain text") { last = "Plain text" }
                    item("A quote") { last = "A quote" }
                }
                separator()
                item("Delete", danger = true) { last = "Delete" }
            }
        }
        button("?", ButtonVariant.Ghost) { tooltip("Help") }
        caption(last)
    }
}

// --- Command palette (site/components/command-palette.html) ----------------------------------------

object Refresh : Action

class PaletteSample : View() {
    private var open by state(false)
    private var query by state("")
    private var refreshed by state(0)

    override fun render() = surface {
        col(); gap(2); p(4)
        onAction<Refresh> { refreshed++ }
        button("Commands…") { onClick { open = true } }
        caption("Refreshed $refreshed times")
        commandPalette(open, onClose = { open = false }, query, { query = it }, commands = listOf(Refresh))
    }
}

// --- Tabs, split pane and tree (site/components/panes.html) ----------------------------------------

class FilesSample : View() {
    private var sidebar by state(160f)
    private var unfolded by state(true)
    private var selected by state<Any?>(null)
    private var open by state(listOf("Main.kt"))
    private var active by state("Main.kt")

    override fun render() = surface {
        col()
        splitPane(sidebar, { sidebar = it }, style = { flex1() }, first = {
            val rows = buildList {
                add(TreeRow("src", "src", depth = 0, expandable = true, expanded = unfolded))
                if (unfolded) for (file in listOf("Main.kt", "View.kt")) add(TreeRow(file, file, depth = 1))
            }
            tree(rows, selected, onSelect = { selected = it.key }, onToggle = { unfolded = !unfolded }, onOpen = {
                if (it.label !in open) open = open + it.label
                active = it.label
            })
        }, second = {
            tabBar {
                for (name in open) tab(name, selected = name == active) { active = name }
            }
            text("Editing $active") { p(4) }
        })
    }
}

// --- Screens, top bar and drawer (site/components/navigation.html) ---------------------------------

class FoldersSample : View() {
    private val nav = Nav("Inbox")
    private var drawerOpen by state(false)

    override fun render() = surface {
        col(); relative()
        button("Folders") { onClick { drawerOpen = true } }
        navHost(nav) { folder -> p(4); text("The $folder folder") }
        edgeSwipe { drawerOpen = true }
        drawer(drawerOpen, onClose = { drawerOpen = false }) {
            for (folder in listOf("Inbox", "Archive")) {
                button(folder, ButtonVariant.Ghost) {
                    onClick { nav.reset(listOf(folder)); drawerOpen = false }
                }
            }
        }
    }
}

class TopBarSample : View() {
    private val nav = Nav("Settings")

    override fun render() = surface {
        col()
        navHost(nav) { page ->
            if (page == "Settings") {
                topBar("Settings") {
                    iconButton(Icons.Search, "Search") { onClick { nav.push("Search") } }
                }
                button("Display", ButtonVariant.Ghost) { onClick { nav.push("Display") } }
            } else {
                topBar(page, onBack = { nav.pop() })
                text("The $page page") { px(20.px) }
            }
        }
    }
}

class UnderTopSample : View() {
    private val days = List(40) { "Day ${it + 1}" }

    override fun render() = surface {
        col()
        underTop(bar = { topBar("Diary") }) { room ->
            list(count = days.size, block = { flex1(); pt(room); scrollPadding(top = room) }) { i ->
                text(days[i]) { px(20.px); py(12.px) }
            }
        }
    }
}

val componentSamples: List<() -> View> = listOf(
    { ButtonsSample() },
    { SelectionSample() },
    { SlidersSample() },
    { TextFieldSample() },
    { NotesSample() },
    { ToolbarSample() },
    { ContainersSample() },
    { DialogSample() },
    { ConfirmSample() },
    { PageSample() },
    { MenuSample() },
    { PaletteSample() },
    { FilesSample() },
    { FoldersSample() },
    { TopBarSample() },
    { UnderTopSample() },
)

class GuideSamplesTest {
    @AfterTest
    fun tearDown() {
        Kpui.staleReadCheck = null
    }

    @Test
    fun theCounterCounts() {
        val window = HeadlessWindow(360, 240) { Counter() }
        window.clickText("+1")
        assertTrue(window.shows("Count: 1"))
        window.dispose()
    }

    @Test
    fun theFigureFromAFileWalks() {
        // A triangle that an animation called "Walk" moves one to the right in a second.
        val file = """{"asset":{"version":"2.0"},"nodes":[{"mesh":0}],"meshes":[{"primitives":[{"attributes":{"POSITION":0}}]}],""" +
            """"animations":[{"name":"Walk","channels":[{"sampler":0,"target":{"node":0,"path":"translation"}}],"samplers":[{"input":1,"output":2}]}],""" +
            """"accessors":[{"bufferView":0,"componentType":5126,"count":3,"type":"VEC3","min":[0,0,0],"max":[1,1,0]},""" +
            """{"bufferView":1,"componentType":5126,"count":2,"type":"SCALAR"},{"bufferView":2,"componentType":5126,"count":2,"type":"VEC3"}],""" +
            """"bufferViews":[{"buffer":0,"byteLength":36},{"buffer":0,"byteOffset":36,"byteLength":8},{"buffer":0,"byteOffset":44,"byteLength":24}],""" +
            """"buffers":[{"byteLength":68,"uri":"data:application/octet-stream;base64,AAAAAAAAAAAAAAAAAACAPwAAAAAAAAAAAAAAAAAAgD8AAAAAAAAAAAAAgD8AAAAAAAAAAAAAAAAAAIA/AAAAAAAAAAA="}]}"""
        val window = HeadlessWindow(240, 240) { Figure(file.encodeToByteArray()) }
        val standing = window.renderPng(maxFrames = 1)
        assertTrue(window.frameRequested, "a figure with a walk asks for the next frame")
        window.advance(500)
        val stepped = window.renderPng(maxFrames = 1)
        assertTrue(!standing.contentEquals(stepped), "half a second on, it is somewhere else")
        window.dispose()
    }

    @Test
    fun theStickerPlaysUntilItIsClicked() {
        // Eight pixels a side, red for a tenth of a second, then blue, and round again.
        val file = Base64.decode(
            "R0lGODlhCAAIAIEAAOY8PAAAAAAAAAAAACH/C05FVFNDQVBFMi4wAwEAAAAh+QQACgAAACwAAAAACAAIAAAIDwABCBxIsKDBgwgTKkwYEAAh" +
                "+QQBCgABACwAAAAACAAIAIFGbvAAAAAAAAAAAAAIDwABCBxIsKDBgwgTKkwYEAA7",
        )
        val window = HeadlessWindow(96, 96) { Sticker(file) }
        fun colour(): Int = ImageIO.read(ByteArrayInputStream(window.renderPng(maxFrames = 1))).getRGB(48, 48) and 0xFFFFFF
        assertEquals(0xE63C3C, colour())
        window.advance(100)
        assertEquals(0x466EF0, colour(), "a tenth of a second on, the second frame")
        window.click(48f, 48f)
        window.advance(100)
        assertEquals(0x466EF0, colour(), "clicked, it holds still")
        window.click(48f, 48f)
        window.advance(100)
        assertEquals(0xE63C3C, colour(), "and clicked again, it goes on from there")
        window.dispose()
    }

    @Test
    fun thePhotoIsBrownedAndTheSliderLightensIt() {
        val surface = org.jetbrains.skia.Surface.makeRasterN32Premul(96, 96)
        surface.canvas.clear(0xFF808080.toInt())
        val window = HeadlessWindow(96, 140) { PhotoLook(Image(96, 96, surface.makeImageSnapshot())) }
        fun colour() = Color(ImageIO.read(ByteArrayInputStream(window.renderPng())).getRGB(48, 48))
        val look = ColorMatrix.Sepia.fade(0.6f)
        assertEquals(look.apply(rgb(0x808080)), colour())
        val slider = window.find { it.key != null && it.bounds.y >= 96f }.first().bounds
        window.click(slider.x + slider.width - 1f, slider.y + slider.height / 2f)
        assertTrue(colour().red > look.apply(rgb(0x808080)).red + 60, "${colour()}")
        window.dispose()
    }

    @Test
    fun theAttachmentShowsItsThumbnailAndThenThePicture() {
        class Plain(override val key: String, val color: Int) : ImageRequest() {
            override suspend fun load(width: Int, height: Int): Image {
                if (key == "picture") delay(50)
                val surface = org.jetbrains.skia.Surface.makeRasterN32Premul(width, height)
                surface.canvas.clear(color)
                return Image(width, height, surface.makeImageSnapshot())
            }
        }
        val window = HeadlessWindow(240, 240, clock = VirtualClock()) {
            Attachment(Plain("picture", 0xFF466EF0.toInt()), Plain("thumbnail", 0xFFE63C3C.toInt()))
        }
        fun colour(): Int = ImageIO.read(ByteArrayInputStream(window.renderPng(maxFrames = 1))).getRGB(120, 120) and 0xFFFFFF
        colour()
        window.advance(0)
        assertEquals(0xE63C3C, colour())
        window.advance(50)
        assertEquals(0x466EF0, colour())
        window.dispose()
        Kpui.images.clear()
    }

    @Test
    fun theMailScreensGoForwardAndBack() {
        val model = MailModel()
        val window = HeadlessWindow(360, 480, clock = VirtualClock()) { MailView(model) }
        window.advance(0)
        window.clickText("Hello")
        window.advance(Nav.SLIDE_MILLIS.toLong())
        assertTrue(window.shows("Subject: Hello"))
        assertTrue(window.window.back())
        window.advance(Nav.SLIDE_MILLIS.toLong())
        assertTrue(window.shows("Hello"))
        assertEquals(listOf<MailScreen>(MailScreen.Inbox), model.nav.stack)
        window.dispose()
    }

    @Test
    fun theSnackbarComesAndItsUndoTakesItAway() {
        val window = HeadlessWindow(360, 480, clock = VirtualClock()) { SnackbarSample() }
        window.advance(0)
        window.clickText("Move to trash")
        window.advance(200)
        assertTrue(window.shows("Shopping list moved to trash"))
        window.clickText("Undo")
        window.advance(0)
        assertTrue(!window.shows("Shopping list moved to trash"))
        window.dispose()
    }

    @Test
    fun theMailScreensComeBackInAWindowMadeAgain() {
        val model = MailModel()
        val window = HeadlessWindow(360, 480, clock = VirtualClock()) { MailView(model) }
        window.window.keepState("mail", mailSaver(model))
        model.nav.push(MailScreen.Mail("Hello"))
        val saved = window.window.saveState().encode()
        window.dispose()

        val again = MailModel()
        val restored = HeadlessWindow(360, 480, clock = VirtualClock()) { MailView(again) }
        restored.window.keepState("mail", mailSaver(again))
        restored.window.restoreState(SavedState.decode(saved)!!)
        restored.advance(0)
        assertTrue(restored.shows("Subject: Hello"))
        restored.dispose()
    }

    @Test
    fun theTodoListAddsAndTellsSubscribers() {
        val reads = ArrayList<Any>()
        Kpui.staleReadCheck = { reads.add(it) }
        val model = TodoModel()
        val last = LastAdded(model)
        val window = HeadlessWindow(480, 400) { TodoView(model) }
        val status = HeadlessWindow(480, 100) { last }
        model.add("Milk")
        window.renderFrame()
        status.renderFrame()
        assertTrue(window.shows("Milk"))
        assertTrue(status.shows("Last added: Milk"))
        assertEquals(emptyList(), reads)
        window.dispose()
        status.dispose()
    }

    @Test
    fun theEditorsMenuSavesAndTheKeymapToo() {
        val window = HeadlessWindow(480, 400) { Editor() }
        window.click("file")
        window.clickText("Save")
        assertTrue(window.shows("Saved 1 times"))
        window.dispose()
    }

    @Test
    fun aNoteIsDeletedOnlyAfterAYes() {
        val window = HeadlessWindow(480, 360) { ConfirmSample() }
        window.clickText("Delete Garden")
        window.click("confirm-cancel")
        assertTrue(window.shows("Delete Garden"))
        window.clickText("Delete Garden")
        window.click("confirm-action")
        assertTrue(!window.shows("Delete Garden") && window.shows("Delete Soup"))
        window.dispose()
    }

    @Test
    fun theStopwatchRunsOnAVirtualClock() {
        val clock = VirtualClock()
        val window = HeadlessWindow(360, 240, clock = clock) { Stopwatch() }
        window.advance(3000)
        assertTrue(window.shows("3 s"))
        window.dispose()
    }

    @Test
    fun theNotesAreRead() = kpuiTest {
        val notes = Notes { listOf("Groceries", "Garden") }
        val window = HeadlessWindow(360, 240) { NoteList(notes) }
        window.settle()
        assertTrue(window.shows("Groceries"))
        window.dispose()
    }

    @Test
    fun theNavigationBarSwitchesThePage() {
        val window = HeadlessWindow(360, 480) { NavigationBarSample() }
        window.renderFrame()
        assertTrue(window.shows("The Alarms page"))
        window.clickText("Timer")
        window.renderFrame()
        assertTrue(window.shows("The Timer page"))
        window.dispose()
    }

    @Test
    fun theTimeWheelsTurnToTheNumberTapped() {
        val window = HeadlessWindow(400, 520) { TimeWheelsSample() }
        window.renderFrame()
        window.clickText("08")
        window.clickText("29")
        window.renderFrame()
        assertTrue(window.shows("Rings at 8:29"))
        window.dispose()
    }

    @Test
    fun theTimePickerSetsTheHourThenTheMinutes() {
        val window = HeadlessWindow(400, 520) { TimePickerSample() }
        window.renderFrame()
        assertTrue(window.shows("Rings at 7:30"))
        window.clickText("9")
        window.renderFrame()
        window.clickText("45")
        window.renderFrame()
        assertTrue(window.shows("Rings at 9:45"))
        window.dispose()
    }

    @Test
    fun theCardIsSwipedAwayByDistanceOrByAFlick() {
        for (far in listOf(true, false)) {
            val window = HeadlessWindow(400, 200) { Swipe() }
            window.drag("card", 60f, 0f, holdMillis = 200)
            assertTrue(window.shows("Swipe me away"), "neither far nor fast")
            if (far) window.drag("card", 150f, 0f, holdMillis = 200) else window.drag("card", 60f, 0f, millis = 40)
            assertTrue(!window.shows("Swipe me away"))
            window.dispose()
        }
    }

    @Test
    fun theFindersButtonClearsAndGivesTheFocusBack() {
        val window = HeadlessWindow(400, 200) { Finder() }
        window.renderFrame()
        window.clickText("Find")
        window.window.textInput("mail")
        window.renderFrame()
        assertTrue(window.shows("mail"))
        // The button takes focus as it is clicked, and hands it to the field again.
        window.clickText("Clear")
        window.renderFrame()
        assertTrue(window.shows("Find"), "the placeholder is back")
        window.window.textInput("x")
        window.renderFrame()
        assertTrue(window.shows("x"), "typing goes on in the field")
        window.dispose()
    }

    @Test
    fun theRenameFieldOpensSelectedAndTypingReplacesTheName() {
        val window = HeadlessWindow(400, 200) { RenameField() }
        window.renderFrame()
        window.window.textInput("Notes")
        window.window.keyDown(Keys.Enter)
        window.renderFrame()
        assertTrue(window.shows("Renamed to Notes"))
        window.dispose()
    }

    @Test
    fun quickOpensFieldKeepsItsKeysAndDownGoesToTheFiles() {
        val window = HeadlessWindow(400, 240) { QuickOpen() }
        window.renderFrame()
        window.clickText("File name")
        window.window.textInput("apt")
        window.window.keyDown(Keys.Backspace)
        window.renderFrame()
        assertTrue(window.find { it.text == "ap" }.isNotEmpty(), "Backspace is still the field's")
        window.window.keyDown(Keys.Down)
        window.window.keyDown(Keys.Enter)
        window.renderFrame()
        assertTrue(window.shows("Opened App.kt"))
        window.dispose()
    }

    @Test
    fun theCopyButtonSampleCopiesTheLink() {
        val window = HeadlessWindow(400, 100) { CopyButtonSample() }
        window.clickText("Copy link")
        assertEquals("https://kpui.example/invite", window.clipboardText)
        assertTrue(window.shows("Copied"))
        window.screenshot(File("build/samples/copy-button.png"))
        window.dispose()
    }

    @Test
    fun theComposerSampleTakesTextAndClearsIt() {
        val window = HeadlessWindow(400, 120) { ComposerSample() }
        window.screenshot(File("build/samples/composer.png"))
        window.clickText("Message")
        window.window.textInput("Hello")
        window.screenshot(File("build/samples/composer-focused.png"))
        window.click(window.find { it.key == 1 && it.text == null }.last().bounds.let { it.x + it.width / 2f }, 40f)
        assertTrue(window.shows("Message"))
        window.dispose()
    }

    @Test
    fun theSearchFieldSampleSearchesOnEnter() {
        val window = HeadlessWindow(400, 200) { SearchFieldSample() }
        window.renderFrame()
        window.clickText("Search apps")
        window.renderFrame()
        window.window.textInput("mail")
        window.window.keyDown(Keys.Enter)
        window.renderFrame()
        assertTrue(window.shows("Searched for mail"))
        window.dispose()
    }

    @Test
    fun theFilesOpenInTabs() {
        val window = HeadlessWindow(480, 300) { FilesSample() }
        window.renderFrame()
        assertTrue(window.shows("Editing Main.kt"))
        val file = window.find { it.text == "View.kt" }.single().bounds.center
        window.window.mouseDown(file.x, file.y, clickCount = 2)
        window.window.mouseUp(file.x, file.y, clickCount = 2)
        window.renderFrame()
        assertTrue(window.shows("Editing View.kt"))
        // The tab, not the file of the same name in the tree on its left.
        window.click(window.find { it.text == "Main.kt" }.maxBy { it.bounds.x })
        window.renderFrame()
        assertTrue(window.shows("Editing Main.kt"))
        window.dispose()
    }

    @Test
    fun theBadgeSampleGoesAwayWhenTheInboxIsRead() {
        val window = HeadlessWindow(400, 300) { BadgeSample() }
        window.renderFrame()
        assertTrue(window.shows("3"))
        window.clickText("Inbox")
        window.renderFrame()
        assertTrue(window.shows("0 unread"))
        assertTrue(window.find { it.text == "3" }.isEmpty(), "the badge is gone")
        window.dispose()
    }

    @Test
    fun theDrawerSwitchesTheFolder() {
        val window = HeadlessWindow(400, 480, clock = VirtualClock()) { FoldersSample() }
        window.advance(0)
        assertTrue(window.shows("The Inbox folder"))
        window.clickText("Folders")
        window.advance(400)
        window.clickText("Archive")
        window.advance(400)
        assertTrue(window.shows("The Archive folder"))
        window.dispose()
    }

    @Test
    fun theTopBarGoesBack() {
        val window = HeadlessWindow(400, 480, clock = VirtualClock()) { TopBarSample() }
        window.advance(0)
        window.clickText("Display")
        window.advance(Nav.SLIDE_MILLIS.toLong())
        assertTrue(window.shows("The Display page"))
        window.click("back")
        window.advance(Nav.SLIDE_MILLIS.toLong())
        assertTrue(window.shows("Settings") && !window.shows("The Display page"))
        window.dispose()
    }

    @Test
    fun theQrCodeSampleShowsItsCode() {
        val window = HeadlessWindow(400, 300) { QrCodeSample() }
        assertTrue(window.semantics().nodes.any { it.role == Role.Image && it.label == "Invitation as a QR code" })
        window.dispose()
    }

    @Test
    fun theBarChartSampleShowsTheDayThatIsTapped() {
        val window = HeadlessWindow(400, 240) { BarChartSample() }
        assertTrue(window.shows("Thu: 11020 steps"))
        window.click(1)
        assertTrue(window.shows("Tue: 9120 steps"))
        window.dispose()
    }

    @Test
    fun theProgressCircleSampleStops() {
        val window = HeadlessWindow(400, 200, clock = VirtualClock()) { ProgressCircleSample() }
        window.renderFrame()
        window.clickText("Stop")
        window.renderFrame()
        assertTrue(window.shows("Load again"))
        window.dispose()
    }

    @Test
    fun theToolbarRunsItsActions() {
        val window = HeadlessWindow(400, 200) { ToolbarSample() }
        window.clickText("Copy")
        assertTrue(window.shows("Copied 1 times"))
        window.dispose()
    }

    @Test
    fun theSelectSampleChoosesALanguage() {
        val window = HeadlessWindow(400, 300) { SelectSample() }
        window.renderFrame()
        assertTrue(window.shows("Writing in English"))
        window.clickText("English")
        window.renderFrame()
        window.renderFrame()
        window.clickText("Italian")
        window.renderFrame()
        assertTrue(window.shows("Writing in Italian"))
        window.dispose()
    }

    @Test
    fun theSegmentedSampleChoosesARange() {
        val window = HeadlessWindow(400, 200) { SegmentedSample() }
        window.renderFrame()
        assertTrue(window.shows("showing a week"))
        window.clickText("Month")
        window.renderFrame()
        assertTrue(window.shows("showing a month"))
        window.dispose()
    }

    @Test
    fun theDatePickerSampleBooksADay() {
        val window = HeadlessWindow(400, 520) { DatePickerSample() }
        window.renderFrame()
        assertTrue(window.shows("Booked for Sunday, 20 December 2026"))
        window.click("next-month")
        window.renderFrame()
        window.clickText("8")
        window.renderFrame()
        assertTrue(window.shows("Booked for Friday, 8 January 2027"))
        window.dispose()
    }

    @Test
    fun theComponentPagesSamplesDraw() {
        for (root in componentSamples) {
            val window = HeadlessWindow(400, 300, root = root)
            window.renderFrame()
            window.dispose()
        }
        val window = HeadlessWindow(400, 300) { PaletteSample() }
        window.clickText("Commands…")
        window.clickText("Refresh")
        assertTrue(window.shows("Refreshed 1 times"))
        window.dispose()
    }

    @Test
    fun theNoticeIsTwoTextsWithStretchesInTheirOwnLook() {
        var opened = 0
        val window = HeadlessWindow(400, 200) { Notice(saved = 12, files = 40) { opened++ } }
        window.renderFrame()
        // The link takes the click; the words beside it do not.
        window.click("guide")
        assertEquals(1, opened)
        window.click(window.boundsOf("guide").x - 12f, window.boundsOf("guide").center.y)
        assertEquals(1, opened)
        // One text each, whatever its stretches look like.
        val guide = window.find { it.text == "Read the guide or ask in #help." }.single().bounds
        val saved = window.find { it.text == "Saved 12 of 40 files" }.single().bounds
        assertTrue(saved.y > guide.y)
        // The bold word takes more room than the same text in one look.
        val plain = HeadlessWindow(400, 200) {
            object : View() {
                override fun render() = div { col(); gap(2); p(4); text("Read the guide or ask in #help.") }
            }
        }
        plain.renderFrame()
        assertTrue(guide.width > plain.find { it.text == "Read the guide or ask in #help." }.single().bounds.width)
        plain.dispose()
        window.dispose()
    }

    @Test
    fun theAddressFormLinesUpItsFields() {
        val window = HeadlessWindow(400, 300) { Address() }
        window.renderFrame()
        val fields = window.find { it.text == null }.map { it.bounds }
        assertEquals(3, fields.size)
        val street = window.find { it.text == "Street" }.single().bounds
        // One column of labels as wide as the widest, one of fields taking the rest, 16 px padding.
        for (field in fields) {
            assertEquals(fields[0].x, field.x)
            assertEquals(fields[0].width, field.width)
            assertTrue(field.x > street.x + street.width)
        }
        assertEquals(400f - 16f, fields[0].x + fields[0].width)
        assertTrue(fields[0].y > window.find { it.text == "Delivery address" }.single().bounds.y)
        window.dispose()
    }

    @Test
    fun theTilesFillTheirRoom() {
        for ((width, columns) in listOf(400 to 2, 500 to 3, 1000 to 6, 100 to 1)) {
            val window = HeadlessWindow(width, 400) { Tiles(List(12) { "Tile $it" }) }
            window.renderFrame()
            val firstRow = window.boundsOfText("Tile 0").y
            assertEquals(columns, (0 until 12).count { window.boundsOfText("Tile $it").y == firstRow }, "columns at $width")
            window.dispose()
        }
    }

    private fun HeadlessWindow.boundsOfText(text: String) = find { it.text == text }.single().bounds

    @OptIn(ExperimentalKpuiApi::class)
    @Test
    fun theReadersSettingsAreThereNextTime() {
        val before = Kpui.settingsHost
        Kpui.settingsHost = MemorySettingsHost()
        try {
            val first = HeadlessWindow(360, 240) { ReaderSettings() }
            first.clickText("20 px")
            first.dispose()
            assertEquals(20, Kpui.settings.int("reader.size"))
            val second = HeadlessWindow(360, 240) { ReaderSettings() }
            second.clickText("Dark pages at night")
            assertEquals(true, Kpui.settings.boolean("reader.night"))
            Kpui.settings["reader.size"] = 14
            second.renderFrame()
            assertTrue(second.window.semantics().dump().contains("\"14 px\" checked"), second.window.semantics().dump())
            second.dispose()
        } finally {
            Kpui.settingsHost = before
        }
    }

    @OptIn(ExperimentalKpuiApi::class)
    @Test
    fun theTokenIsKeptOrTheUserHearsThatItIsNot() {
        val before = Kpui.secrets.host
        val dispatcher = Kpui.uiDispatcher
        try {
            for ((host, says) in listOf(MemorySecrets() to "Signed in", Secrets.None to "Signed in until you close the app")) {
                Kpui.secrets.host = host
                val connected = ArrayList<String>()
                val window = HeadlessWindow(360, 240, clock = VirtualClock()) { SignIn { connected += it } }
                window.advance(0)
                window.clickText("Access token")
                window.window.textInput("t0k3n")
                window.clickText("Sign in")
                window.advance(0)
                assertTrue(window.shows(says))
                assertEquals(listOf("t0k3n"), connected)
                window.dispose()
            }
            Kpui.secrets.host = MemorySecrets(mapOf("token" to "kept"))
            val connected = ArrayList<String>()
            val window = HeadlessWindow(360, 240, clock = VirtualClock()) { SignIn { connected += it } }
            window.advance(0)
            assertEquals(listOf("kept"), connected, "the next start signs in by itself")
            window.dispose()
        } finally {
            Kpui.secrets.host = before
            Kpui.uiDispatcher = dispatcher
        }
    }

    @Test
    fun theNoteOpensAFileAndSharesIt() {
        val dispatcher = Kpui.uiDispatcher
        val window = HeadlessWindow(360, 240, clock = VirtualClock()) { NoteFile() }
        try {
            window.clickText("Open…")
            window.advance(0)
            assertTrue(window.shows("Nothing open"), "nothing was picked")
            window.answerRequests = { request ->
                if (request is PickFilesRequest) PickFilesAnswer(listOf(PickedFile("list.txt", 4) { "Milk".encodeToByteArray() })) else request.fallback
            }
            window.clickText("Open…")
            window.advance(0)
            assertTrue(window.shows("list.txt") && window.shows("Milk"))
            window.clickText("Share")
            window.advance(0)
            assertEquals("list.txt", (window.requests.last() as ShareFilesRequest).files.single().name)
        } finally {
            window.dispose()
            Kpui.uiDispatcher = dispatcher
        }
    }

    @Test
    fun theBirthdaysSayWhyTheyAreMissing() {
        val dispatcher = Kpui.uiDispatcher
        val window = HeadlessWindow(500, 240, clock = VirtualClock()) { BirthdayList { listOf("Ada") } }
        try {
            window.answerRequests = {
                if (it is PermissionRequest) PermissionAnswer(it.permissions.associateWith { PermissionState.Denied }) else it.fallback
            }
            window.clickText("Show birthdays from my contacts")
            window.advance(0)
            assertTrue(window.window.semantics().dump().contains("Without your contacts"))
            window.answerRequests = { it.fallback }
            window.clickText("Show birthdays from my contacts")
            window.advance(0)
            assertTrue(window.shows("Ada"))
        } finally {
            window.dispose()
            Kpui.uiDispatcher = dispatcher
        }
    }

    @OptIn(ExperimentalKpuiApi::class)
    @Test
    fun theTeaIsAnnouncedAndBrewedAgain() {
        val before = Kpui.notifications.host
        val shown = RecordedNotifications()
        Kpui.notifications.host = shown
        try {
            var cups = 1
            listenForTea { cups++ }
            teaIsReady()
            assertEquals("Your tea is ready", shown["tea"]?.title)
            Kpui.notifications.respond(NotificationResponse("tea", "tea", action = "again"))
            assertEquals(2, cups)
        } finally {
            Kpui.notifications.onResponse(teaChannel.id, null)
            Kpui.notifications.host = before
        }
    }

    @Test
    fun aScreenReaderReadsAndChangesTheRating() {
        val window = HeadlessWindow(360, 240) { Rating() }
        window.renderFrame()
        val slider = window.window.semantics().nodes.single { it.role == Role.Slider }
        assertEquals("Rating" to "3 of 5 stars", slider.label to slider.value)
        window.window.performAccessibilityAction(slider.id, AccessibilityAction.Increment)
        window.renderFrame()
        assertEquals("4 of 5 stars", window.window.semantics().nodes.single { it.role == Role.Slider }.value)
        window.dispose()
    }

    @Test
    fun theOtherSamplesDraw() {
        for (root in listOf<() -> View>(
            { Toolbar() }, { Names(List(1000) { "Name $it" }) }, { Settings() }, { DarkPanel() },
            { Adaptive() }, { OrderCard() },
        )) {
            val window = HeadlessWindow(400, 400, root = root)
            window.renderFrame()
            window.dispose()
        }
        toolbarAsChain(open = false) { }
        brandThemes()
        assertEquals(CornerStyle.Leaf, leafThemes().dark.metrics.cornerStyle)
        assertTrue(materialThemes(rgb(0x1DAA61)).dark.isDark)
        assertEquals(PopoverMotion.grow(300, 225, 0.96f), calmThemes().light.motion.dialog)
        assertEquals(2, editorKeys.bindings.size)
    }
}
