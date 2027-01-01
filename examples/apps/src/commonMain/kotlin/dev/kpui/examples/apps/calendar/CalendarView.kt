package dev.kpui.examples.apps.calendar

import dev.kpui.*
import dev.kpui.examples.apps.accessRoom
import dev.kpui.examples.apps.topNotices
import dev.kpui.examples.apps.HEADER
import dev.kpui.backend.outdatedNote
import dev.kpui.examples.apps.AppIcons
import dev.kpui.examples.apps.FeedbackButton
import dev.kpui.examples.apps.accessGate
import dev.kpui.examples.apps.drop
import dev.kpui.examples.apps.kpuiThemes
import dev.kpui.examples.apps.moving
import dev.kpui.examples.apps.pageWidth
import dev.kpui.examples.apps.whatsNew
import dev.kpui.examples.apps.withAppNavigation
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay

/** The calendar's light and dark theme, starting in [mode]: the default apps' look and green. */
fun calendarThemes(mode: ThemeMode = ThemeMode.System): Themes =
    kpuiThemes(mode, snackbars = true, style = { it.withAppNavigation().withPickers() })

/** The band behind the time that is chosen as a drop, the apps' shape, seen on the editor's surface. */
private fun Theme.withPickers(): Theme = styled {
    // The bar in the editor is 44 px high for a finger; its segments do not follow by themselves.
    rule("segmented.segment") { h(42.px) }
    rule("timewheels.band") { drop(18f); bg(palette.accent.withAlpha(0.14f)) }
}

/** The paths of the calendar's own icons, on the 24-unit grid of [AppIcons]. */
object CalendarIcons {
    const val Month = "M5 5.5h14a1 1 0 0 1 1 1V19a1 1 0 0 1-1 1H5a1 1 0 0 1-1-1V6.5a1 1 0 0 1 1-1zM4 10h16M8 3v4M16 3v4"
    const val Week = "M5 5.5h14a1 1 0 0 1 1 1V19a1 1 0 0 1-1 1H5a1 1 0 0 1-1-1V6.5a1 1 0 0 1 1-1zM9.3 5.5V20M14.7 5.5V20"
    const val Day = "M5 5.5h14a1 1 0 0 1 1 1V19a1 1 0 0 1-1 1H5a1 1 0 0 1-1-1V6.5a1 1 0 0 1 1-1zM7.5 9.5h9v5h-9z"
    const val Tasks = "M3.5 7.5l2 2 3.5-4M3.5 16.5l2 2 3.5-4M12.5 8h8M12.500 17h8"
    const val List = "M9 6.5h11M9 12h11M9 17.5h11M4 6.5h1M4 12h1M4 17.5h1"
    const val Bell = "M6 16.5V11a6 6 0 0 1 12 0v5.5l1.5 1.5h-15zM10 20.5h4"
    const val Share = AppIcons.Share
    const val Alarm = "M12 7v5l3 2M12 4.5a8 8 0 1 1 0 16 8 8 0 0 1 0-16zM4 5l3-2.5M20 5l-3-2.5"
    const val Place = "M12 21c-4-4.6-6.5-8-6.5-11.2a6.5 6.5 0 0 1 13 0C18.5 13 16 16.4 12 21zM12 7.500a2.3 2.3 0 1 1 0 4.6 2.3 2.3 0 0 1 0-4.600z"
    const val Notes = "M5 6.5h14M5 11h14M5 15.500h9"
    const val Trash = AppIcons.Trash
    const val Person = "M12 4a4 4 0 1 1 0 8 4 4 0 0 1 0-8zM4.5 20a7.5 7.5 0 0 1 15 0"
    const val Minus = AppIcons.Minus
    const val Open = AppIcons.ChevronDown
    const val Closed = AppIcons.Chevron
    const val Calendars = "M4 7.500h16M4 12h16M4 16.500h16"
}

/** The colour of the calendar number [value], `0xRRGGBB`. */
internal fun eventColor(value: Int): Color = rgb(value)

/** An event's [color] as a ground that [Palette.text] is read on, in the light and the dark. */
internal fun Theme.eventGround(color: Color): Color = palette.surface.mix(color, if (isDark) 0.36f else 0.22f)

/**
 * The calendar app's screen (APPS-ROADMAP.md, W12): a month over the chosen day, the hours of a
 * week or a day, a list of what comes and the tasks, switched by the bar at the bottom; an event's page,
 * its editor, the search and the calendars over them.
 */
class CalendarView(
    val model: CalendarModel,
    val themes: Themes = calendarThemes(),
    /** The sync with kpui-backend, where the host offers it: the menu opens its account screen. */
    internal val sync: CalendarSync? = null,
) : View() {
    private val feedback = FeedbackButton("Calendar")

    // The hours of the week and the day, scrolled together; they start before the morning.
    internal val hours = ScrollHandle()
    internal var hoursPlaced = false

    // What is dragged about in them.
    internal val drag = HoursDrag(this)

    // What a delete asks before it happens.
    internal var asking: Confirmation? by state(null)

    // The question which times of a series are meant, and what to do with the answer.
    internal var askingScope: ScopeQuestion? by state(null)

    // The calendar that is being named or made, while its dialog is open.
    internal var naming: CalendarNaming? by state(null)

    // The account screen of the sync, a view of its own.
    private val account by lazy { sync?.view(onBack = { back() }) }

    init {
        sync?.let { own(it.backend.onAccountChange(model::accountChanged)) }
        own(Subscription { drag.release() })
    }

    // Whether the tasks page lists what is done.
    internal var showsDone: Boolean by state(false)

    // The country whose parts show among the public holidays, by its id: the user's own to begin with.
    internal var openCountry: String? by state(model.holidayCountries.firstOrNull(model::isHome)?.id)

    private var menuOpen by state(false)

    // The way to another day, under the month's name: whether it is open, the month it shows, and
    // whether days, months or years are to choose from.
    private var goingTo by state(false)
    private var goMonth by state(CalendarDate.ofEpochDay(model.day))
    private var goPart by state(DatePart.Days)

    // The list that is open: the editor's "repeat", "month", "end", "notify" and "notify-1", "ring", "calendar", the
    // event's "ring", and a calendar's "remind-timed" and "remind-days".
    internal var openSelect: String? by state(null)

    /** The time before an event that is being set in its dialog, or `null`. */
    internal var customLead: CustomLead? by state(null)

    /** The month under a finger that pulls it larger or smaller. */
    internal val monthDrag = MonthDrag()

    /** What the header, the cards below it and the tabs leave the month's page, once it was laid out. */
    internal var monthRoom: Size by state(Size.Zero)

    override fun render(): Element = surface(themes) {
        col(); bg(theme.palette.window)
        confirmDialog(asking, onClose = { asking = null })
        scopeDialog(askingScope) { askingScope = null }
        customLeadDialog(customLead) { customLead = null }
        namingDialog(this@CalendarView)
        subscribeDialog(model)
        navHost(model.nav, back = ::systemBack) { screen ->
            when (screen) {
                CalendarScreen.Pages -> pages()
                is CalendarScreen.Event -> eventPage(this@CalendarView)
                CalendarScreen.Edit -> model.editor?.let { eventEditor(this@CalendarView, it) }
                CalendarScreen.Search -> searchPage(this@CalendarView)
                CalendarScreen.Calendars -> calendarsPage(this@CalendarView)
                CalendarScreen.Import -> model.importing?.let { importPage(this@CalendarView, it) }
                CalendarScreen.Holidays -> holidaysPage(this@CalendarView)
                CalendarScreen.Account -> account?.let { child(it) }
            }
        }
        model.problem?.let { problem ->
            val undo = model.undo
            // It floats clear of the phone's buttons and of the keyboard by itself.
            snackbar(problem, action = if (undo != null) "Undo" else "OK", onAction = { model.problem = null; undo?.invoke() },
                style = { id("problem") })
        }
    }

    /**
     * The system's back: the picker that is open in the editor's page is no popover that the
     * window would close first, so it goes here, before the editor does. The page's own cross
     * says "Cancel" and means the event, whatever is open in it.
     */
    private fun systemBack(): Boolean =
        model.nav.top == CalendarScreen.Edit && model.editor?.closePicker() == true || back()

    /** Goes back a screen; an event that was written on is not thrown away without a question. */
    internal fun back(): Boolean {
        val editor = model.editor
        if (model.nav.top == CalendarScreen.Edit && editor != null && editor.changed) {
            asking = Confirmation(
                if (editor.isNew) "Discard this event?" else "Discard your changes?", "What you wrote is not saved.", "Discard", cancel = "Keep editing",
            ) { model.closeEditor() }
            return true
        }
        openSelect = null
        if (model.nav.top == CalendarScreen.Edit) model.closeEditor() else model.nav.pop()
        return true
    }

    private fun Div.pages() {
        // The header stays at the top, the list of what comes and the tasks run on under it and
        // the status bar (docs/LOOK.md, "The top is the page's").
        underTop(height = HEADER.px, bar = { header() }) { room -> pagesBody(room) }
        navigationBar {
            tab("tab-month", CalendarIcons.Month, CalendarPage.Month)
            tab("tab-week", CalendarIcons.Week, CalendarPage.Week)
            tab("tab-day", CalendarIcons.Day, CalendarPage.Day)
            tab("tab-list", CalendarIcons.List, CalendarPage.List)
            if (model.keepsTasks) tab("tab-tasks", CalendarIcons.Tasks, CalendarPage.Tasks)
        }
    }

    private fun Div.pagesBody(room: Px) {
        val top = topNotices(room) {
            sync?.let { outdatedNote(it.sync) { mx(16.px); mb(8.px) } }
            whatsNew { mx(16.px); mb(8.px) }
            moving { mx(16.px); mb(8.px) }
        }
        // The app's own calendars need no permission; without it only the phone's are missing.
        if (model.reads && !model.access.allowed) page(top) else accessGate(
            model.access, "Your calendar",
            "The calendar shows and changes the events that are kept on this phone. They stay on it, and with the accounts you added.",
            CalendarIcons.Month,
            // The calendars on the user's server are the app's own, and like those from the web they need no permission.
            instead = {
                if (sync != null) button("Use only my kpui server", ButtonVariant.Ghost) { id("access-sync"); onClick { model.nav.push(CalendarScreen.Account) } }
                if (model.subscribes) button("Add a calendar from the web", ButtonVariant.Ghost) { id("access-web"); onClick { model.askSubscribe() } }
            },
            top = top,
        ) { page(accessRoom(model.access, top)) }
    }

    // [room] is what the header and the status bar take at the top: the list and the tasks
    // leave it in their scrolling, the pages of days below it.
    private fun Div.page(room: Px) = div {
        val palette = theme.palette
        relative(); col(); flex1(); minH(0.px)
        val scrolls = model.page == CalendarPage.List || model.page == CalendarPage.Tasks
        if (!scrolls || model.noticesPhone) pt(room)
        val top = if (!scrolls || model.noticesPhone) 0.px else room
        // An empty day would look as if nothing were planned on the phone either.
        if (model.noticesPhone) div {
            id("phone-missing"); row(); itemsCenter(); flexNone(); mx(12.px); mb(8.px); pl(16.px); pr(4.px); minH(52.px)
            drop(palette.surface, 16f)
            text("The calendars on this phone do not show here.") { flex1(); minW(0.px); py(8.px); size(14.px) }
            allowPhone(model)
            iconButton("phone-missing-close", AppIcons.Close, "Leave it so") { model.hidePhoneNotice() }
        }
        when (model.page) {
            CalendarPage.Month -> monthPage(this@CalendarView)
            CalendarPage.Week -> hoursPage(this@CalendarView, 7)
            CalendarPage.Day -> hoursPage(this@CalendarView, 1)
            CalendarPage.List -> agendaPage(this@CalendarView, top)
            CalendarPage.Tasks -> tasksPage(this@CalendarView, top)
        }
        val tasks = model.page == CalendarPage.Tasks
        if (tasks || model.writable.isNotEmpty()) div {
            id("new-event"); absolute(); right(20.px); bottom(16.px); size(60.px); row(); center(); cursorPointer()
            drop(22f); bg(palette.accent)
            if (theme.isDark) border(1.px, Color.White.withAlpha(0.08f))
            active { opacity(0.8f) }
            label(if (tasks) "New task" else "New event")
            onClick { if (tasks) model.newTask() else model.newEvent() }
            icon(AppIcons.Plus) { size(28.px); stroke(2f); color(palette.onAccent) }
        }
    }

    private fun ParentElement.tab(key: String, path: String, page: CalendarPage) =
        navigationItem(page.label, path, selected = model.page == page, style = { id(key) }) { model.openPage(page) }

    private fun Div.header() = div {
        // The default apps' header (docs/LOOK.md): 60 px, a 24 px title in Medium.
        row(); itemsCenter(); h(60.px); px(12.px); gap(6.px); flexNone()
        if (model.page == CalendarPage.List || model.page == CalendarPage.Tasks) {
            topTitle(title())
        } else topHeading { goTo() }
        topActions {
            // Today's number on a sheet of a calendar, which takes back to it.
            iconButton("today", null, "Today, " + CalendarText.long(model.today, model.thisYear)) { model.show(model.today) }.apply {
                div {
                    size(24.px); row(); center(); rounded(4.px); border(1.8.px, theme.palette.text)
                    text(CalendarDate.ofEpochDay(model.today).day.toString()) { size(11.px); weight(FontWeight.SemiBold) }
                }
            }
            iconButton("search", AppIcons.Search, "Search") { model.openSearch() }
            child(feedback)
            iconButton("more", AppIcons.MoreVertical, "More", filled = true) { menuOpen = !menuOpen }.apply {
                menu(menuOpen, onClose = { menuOpen = false }, placement = Placement.BelowEnd) {
                    item("New reminder") { menuOpen = false; model.newEvent(reminder = true) }.id("menu-reminder")
                    item("Calendars") { menuOpen = false; model.nav.push(CalendarScreen.Calendars) }.id("menu-calendars")
                    item("Add from a file") { menuOpen = false; model.pickFile() }.id("menu-file")
                    if (model.subscribes) item("Add from the web") { menuOpen = false; model.askSubscribe() }.id("menu-web")
                    if (model.offersBirthdays) item("Add birthdays") { menuOpen = false; model.addBirthdays() }.id("menu-birthdays")
                    if (model.holidayCountries.isNotEmpty()) item("Public holidays") { menuOpen = false; model.nav.push(CalendarScreen.Holidays) }.id("menu-holidays")
                    if (sync != null) item("Sync") { menuOpen = false; model.nav.push(CalendarScreen.Account) }.id("menu-sync")
                }
            }
        }
    }

    // The month's name, which leads to any other day: swiping there takes one page at a time.
    private fun Div.goTo() = div {
        val palette = theme.palette
        val months = model.page == CalendarPage.Month
        id("go-to"); row(); itemsCenter(); gap(4.px); h(44.px); minW(0.px); px(10.px); mx((-10).px); drop(14f)
        cursorPointer(); role(Role.Button); label(title() + ", go to another " + if (months) "month" else "day")
        active { bg(palette.surfacePressed) }
        onClick {
            goMonth = CalendarDate.ofEpochDay(model.day)
            // The month's page shows days itself; there it is another month that is wanted.
            goPart = if (months) DatePart.Months else DatePart.Days
            goingTo = !goingTo
        }
        // As large as "September" may be beside four buttons on a phone.
        text(title()) { minW(0.px); size(22.px); weight(FontWeight.Medium); ellipsis() }
        icon(CalendarIcons.Open) { size(20.px); stroke(1.8f); flexNone(); color(palette.textMuted) }
        popover(goingTo, onClose = { goingTo = false }, gap = 6f) {
            id("go-to-box"); drop(18f); p(12.px); bg(palette.surface); border(1.px, palette.text.withAlpha(0.12f)); shadowLg()
            datePicker(
                CalendarDate.ofEpochDay(model.day), goMonth, onMonthChange = { goMonth = it },
                today = CalendarDate.ofEpochDay(model.today), min = CalendarGrid.FIRST, max = CalendarGrid.LAST, firstDayOfWeek = model.firstDayOfWeek,
                part = goPart,
                onPartChange = { part ->
                    if (months && part == DatePart.Days) {
                        goingTo = false
                        model.showMonth(goMonth)
                    } else goPart = part
                },
            ) {
                goingTo = false
                model.show(it.epochDay)
            }
        }.motion(theme.motion.menu)
    }

    // The month shown, with its year when it is another one: "December", "Jan 2027".
    private fun title(): String {
        if (model.page == CalendarPage.List) return "Coming up"
        if (model.page == CalendarPage.Tasks) return "Tasks"
        val date = CalendarDate.ofEpochDay(model.day)
        val name = CalendarText.month(date)
        return if (date.year == model.thisYear) name else "${name.take(3)} ${date.year}"
    }
}

/** A round button of the headers. */
internal fun ParentElement.iconButton(key: String, path: String?, label: String, filled: Boolean = false, onTap: () -> Unit) = div {
    id(key); w(44.px); h(44.px); row(); center(); roundedFull(); cursorPointer(); flexNone()
    label(label)
    active { bg(theme.palette.surfacePressed) }
    onClick { onTap() }
    if (path != null) icon(path) { size(22.px); if (!filled) stroke(1.8f) }
}

// ---------------------------------------------------------------------------------------------
// The month
// ---------------------------------------------------------------------------------------------

private const val WEEK_NUMBERS = 24f

// From this width on the chosen day stands beside the month.
private const val DAY_BESIDE = 720f

// What the day below a small month has at least, before the weeks get less than their 56 pixels.
private const val DAY_BELOW = 172f

internal fun Div.monthPage(view: CalendarView) = div {
    // Its own size and not the window's less what is known to be around it: a card that says
    // what is new pushed the last week under the tabs.
    id("month-page"); col(); flex1(); minH(0.px); onSizeChange { view.monthRoom = it }
    if (view.monthRoom != Size.Zero) monthIn(view, view.monthRoom)
}

private fun Div.monthIn(view: CalendarView, room: Size) {
    val model = view.model
    val page = room.height - WEEKDAYS
    if (room.width >= DAY_BESIDE) {
        div {
            row(); flex1(); minH(0.px)
            div { col(); flex1(); minW(0.px); pb(8.px); monthGrid(view, MonthLook(wide = true, titles = 1f, height = page - 8f)) { flex1() } }
            div { col(); w(320.px); minH(0.px); pr(4.px); chosenDay(view, 12.px) }
        }
        return
    }
    // Six weeks at 44 to 56 pixels, as much as leaves room for the day below; or all of the page.
    val small = ((page - HANDLE - DAY_BELOW) / 6f).coerceIn(44f, 56f) * 6f
    val large = (page - HANDLE).coerceAtLeast(small + 1f)
    val drag = view.monthDrag
    val rest = if (model.monthLarge) large else small
    val height = (rest + drag.pull).coerceIn(small, large)
    val glide = if (drag.held) 0 else MonthDrag.SETTLE
    val pull: (DragEvent) -> Unit = { event ->
        when (event.phase) {
            GesturePhase.Start -> drag.pull(0f)
            GesturePhase.Move -> drag.pull(event.movedY)
            GesturePhase.End -> {
                val open = when {
                    event.cancelled -> model.monthLarge
                    event.velocityY > MonthDrag.FLING -> true
                    event.velocityY < -MonthDrag.FLING -> false
                    else -> rest + event.movedY > (small + large) / 2f
                }
                drag.letGo()
                model.showLargeMonth(open)
            }
        }
    }
    div {
        // Anywhere on the page: the day's list keeps its own drags until it is at its top.
        col(); flex1(); minH(0.px); onDrag(DragAxis.Vertical, pull)
        val look = MonthLook(wide = false, titles = (height - small) / (large - small), height = large, glide = glide, moving = drag.moving, onPull = pull)
        monthGrid(view, look) { flexNone(); animate(height, glide) { h(it.px) } }
        div {
            id("month-handle"); row(); center(); h(HANDLE.px); flexNone(); cursorPointer()
            role(Role.Button); label(if (model.monthLarge) "Show the day below the month" else "Show the month on the whole page")
            onClick { drag.glide(); model.showLargeMonth(!model.monthLarge) }
            div { w(36.px); h(4.px); roundedFull(); bg(theme.palette.borderStrong) }
        }
        div { col(); flex1(); minH(0.px); overflowHidden(); if (!model.monthLarge || drag.moving) chosenDay(view, 0.px) }
    }
}

/** The month that a finger pulls larger or smaller, on a phone. */
internal class MonthDrag : Entity() {
    /** How far it is pulled from where it rests, down positive. */
    var pull: Float by state(0f)
        private set

    /** Whether a finger has it, and it follows at once. */
    var held: Boolean by state(false)
        private set

    /** Whether it is on its way, so that what it shows large and what it shows small are both seen. */
    var moving: Boolean by state(false)
        private set

    private var settling: Job? = null

    fun pull(by: Float) {
        settling?.cancel()
        moving = true
        held = true
        pull = by
    }

    fun letGo() {
        held = false
        pull = 0f
        glide()
    }

    /** Has it glide to where it rests from now on. */
    fun glide() {
        moving = true
        settling?.cancel()
        settling = launch {
            delay(SETTLE + 50L)
            moving = false
        }
    }

    companion object {
        /** How long it glides once it is let go, in milliseconds. */
        const val SETTLE = 220

        /** How fast a finger leaves, in pixels a second, for the direction to count and not the place. */
        const val FLING = 400f
    }
}

/**
 * How a month is drawn: [wide] beside the chosen day, or on a phone. [titles] goes from 0, dots
 * below the dates, to 1, the events' titles, for which there are [height] pixels; it takes [glide]
 * milliseconds to change, and while it is [moving] both are there. [onPull] gets a finger's drags up and down.
 */
private class MonthLook(
    val wide: Boolean, val titles: Float, val height: Float, val glide: Int = 0, val moving: Boolean = false,
    val onPull: ((DragEvent) -> Unit)? = null,
)

private const val WEEKDAYS = 24f
private const val HANDLE = 24f

// Where the first title stands below a week's top, and how far apart they are.
private const val TITLES_TOP = 37f
private const val TITLE = 17f

private fun ParentElement.monthGrid(view: CalendarView, look: MonthLook, height: Pager.() -> Unit) {
    val model = view.model
    val palette = theme.palette
    div {
        row(); h(WEEKDAYS.px); px(8.px); itemsCenter(); flexNone()
        div { w(WEEK_NUMBERS.px); flexNone() }
        for (column in 0..6) {
            val weekday = (model.firstDayOfWeek - 1 + column) % 7
            div {
                flex1(); row(); center(); label(DateNames.English.weekdays[weekday])
                text(DateNames.English.weekdays[weekday].take(if (look.wide) 3 else 1)) { size(12.px); weight(FontWeight.Medium); color(palette.textMuted) }
            }
        }
    }
    val shown = CalendarGrid.monthIndex(model.day)
    pager(
        count = 230 * 12, page = shown,
        onPageChange = { model.showMonth(CalendarGrid.monthOf(it)) },
        block = { id("month"); height() },
    ) { index -> month(model, CalendarGrid.monthOf(index), look) }
}

private fun Div.month(model: CalendarModel, first: CalendarDate, look: MonthLook) {
    val palette = theme.palette
    val start = model.weekStart(first.epochDay)
    val weeks = ((first.epochDay + first.lengthOfMonth - start + 6) / 7).toInt()
    val month = first.epochDay until first.epochDay + first.lengthOfMonth
    // Here too, since the pager keeps a press on its pages from what is around it.
    look.onPull?.let { onDrag(DragAxis.Vertical, it) }
    val lines = ((look.height / weeks - TITLES_TOP) / TITLE).toInt()
    // Dots where not one title fits, as on a phone that lies on its side.
    val dots = lines < 1
    val low = dots && look.height / weeks < 42f
    for (week in 0 until weeks) {
        val monday = start + week * 7
        div {
            relative(); row(); flex1(); minH(0.px); px(8.px); overflowHidden()
            if (look.wide) { borderT(1.px); borderColor(palette.border) }
            div {
                w(WEEK_NUMBERS.px); flexNone(); row(); justifyCenter(); pt(if (low) 4.px else if (look.wide) 9.px else 10.px)
                text(CalendarText.weekOfRow(monday).toString()) { size(10.px); color(palette.textMuted) }
            }
            for (column in 0..6) dayCell(model, monday + column, monday + column in month, look, dots, low)
            if (!dots && (look.titles > 0f || look.moving)) titles(model, monday, month, lines, look)
        }
    }
}

// The titles of a week's events, over its days: one that goes on for days is one bar.
private fun ParentElement.titles(model: CalendarModel, monday: Long, month: LongRange, lines: Int, look: MonthLook) = div {
    val palette = theme.palette
    val week = CalendarGrid.week(monday, lines, model::on)
    absolute(); top(TITLES_TOP.px); left((8f + WEEK_NUMBERS).px); right(8.px); col()
    // They come once the dots are gone.
    if (!look.wide) animate(look.titles, look.glide) { t -> opacity(((t - 0.4f) / 0.6f).coerceIn(0f, 1f)); if (t == 0f) hidden() }
    for (lane in 0 until lines) {
        val bars = week.bars.filter { it.lane == lane }
        val numbers = lane == lines - 1 && week.more.any { it > 0 }
        div {
            row(); h(TITLE.px); flexNone()
            var column = 0
            while (column < 7) {
                val at = column
                val bar = bars.firstOrNull { it.from == at }
                if (bar != null) title(model, bar, dim = (bar.from..bar.to).none { monday + it in month }) else div {
                    flexWeight(1f); minW(0.px); row(); justifyCenter()
                    if (numbers && week.more[at] > 0) text("+${week.more[at]}") { size(10.px); weight(FontWeight.Medium); color(palette.textMuted.pale(monday + at !in month)) }
                }
                column += if (bar != null) bar.to - bar.from + 1 else 1
            }
        }
    }
}

private fun ParentElement.title(model: CalendarModel, bar: Bar, dim: Boolean) = div {
    val event = bar.event
    flexWeight((bar.to - bar.from + 1).toFloat()); minW(0.px); h((TITLE - 2f).px)
    // Up to the edge where it goes on beside the week.
    pl(if (bar.begins) 1.5f.px else 0.px); pr(if (bar.ends) 1.5f.px else 0.px)
    div {
        row(); itemsCenter(); h((TITLE - 2f).px); px(3.px); overflowHidden()
        rounded(if (bar.begins) 5.px else 0.px, if (bar.ends) 2.px else 0.px, if (bar.ends) 5.px else 0.px, if (bar.begins) 5.px else 0.px)
        bg(theme.eventGround(eventColor(model.colorOf(event))).pale(dim))
        text(event.title.ifBlank { "Untitled" }) {
            size(10.5f.px); singleLine(); flexNone()
            if (event.isDone) lineThrough()
            color((if (event.isDone) theme.palette.textMuted else theme.palette.text).pale(dim))
        }
    }
}

private fun ParentElement.dayCell(model: CalendarModel, day: Long, inMonth: Boolean, look: MonthLook, dots: Boolean, low: Boolean) = div {
    val palette = theme.palette
    val events = model.on(day)
    val chosen = day == model.day
    val today = day == model.today
    id("day-$day"); col(); itemsCenter(); flex1(); minW(0.px); minH(0.px); cursorPointer(); overflowHidden()
    label(CalendarText.long(day, null) + count(events.count { it.task == null }, "event") + count(events.count { it.task != null }, "task"))
    selected(chosen)
    onClick { event ->
        // A second click, as on a desktop's calendars, writes an event into the day.
        if (event.clickCount == 2 && look.wide && model.writable.isNotEmpty()) model.newEvent(day * WallTime.DAY + 9 * 60) else {
            model.show(day)
            if (!look.wide) model.showLargeMonth(false)
        }
    }
    div {
        size(if (low) 24.px else 30.px); mt(if (low) 1.px else 4.px); row(); center(); flexNone()
        if (chosen) drop(palette.accent.pale(!inMonth), 12f) else if (today) { drop(12f); border(1.5.px, palette.accent.pale(!inMonth)) }
        text(CalendarDate.ofEpochDay(day).day.toString()) {
            size(15.px)
            if (today || chosen) weight(FontWeight.SemiBold)
            color((if (chosen) palette.onAccent else if (today) palette.accent else if (inMonth) palette.text else palette.textMuted).pale(!inMonth))
        }
    }
    if (events.isEmpty() || !dots && look.titles == 1f && !look.moving) return@div
    div {
        h(6.px); if (!low) mt(2.px); dots(model, events, pale = !inMonth)
        if (!dots) animate(look.titles, look.glide) { t -> opacity((1f - t / 0.4f).coerceIn(0f, 1f)) }
    }
}

/** A dot for each calendar that has something open among [events], in its colour. */
internal fun Div.dots(model: CalendarModel, events: List<CalendarEvent>, pale: Boolean = false) {
    row(); gap(3.px); center()
    for (event in events.filter { !it.isDone }.distinctBy { model.colorOf(it) }.take(4)) div { size(5.px); roundedFull(); bg(eventColor(model.colorOf(event)).pale(pale)) }
}

// How much of a day of the month before or after is left, beside the month's own.
private const val PALE = 0.55f

/**
 * This colour as a day beside the month has it when it is [pale]. A paler colour and not
 * `opacity`, which makes a layer of each such day: over a dozen of them a month, each as large
 * as what it is clipped to, flickered on a phone while the months were swiped.
 */
private fun Color.pale(pale: Boolean): Color = if (pale) withAlpha(alpha / 255f * PALE) else this

// ", 2 tasks", or nothing where there is none.
private fun count(count: Int, one: String): String = if (count == 0) "" else ", $count $one" + if (count == 1) "" else "s"

// The chosen day and what takes place on it.
private fun Div.chosenDay(view: CalendarView, top: Px) {
    val model = view.model
    val palette = theme.palette
    val events = model.on(model.day)
    text(dayHeading(model, model.day)) { px(20.px); pt(top); pb(8.px); size(14.px); weight(FontWeight.Medium); color(palette.textMuted); flexNone() }
    div {
        id("chosen-day"); col(); flex1(); minH(0.px); overflowYScroll(); fadeFoot(); px(12.px); pb(88.px)
        val late = if (model.day == model.today) model.overdue else emptyList()
        if (events.isEmpty() && late.isEmpty() && model.loaded) text("Nothing planned.") { px(8.px); py(8.px); size(15.px); color(palette.textMuted) }
        for (task in late) eventRow(model, task, model.day, taskTime(model, task))
        for (event in events) eventRow(model, event, model.day)
    }
}

/** "Today · Friday, 4 December". */
internal fun dayHeading(model: CalendarModel, day: Long): String = when (day - model.today) {
    0L -> "Today · "
    1L -> "Tomorrow · "
    -1L -> "Yesterday · "
    else -> ""
} + CalendarText.long(day, model.thisYear)

/** One event in a list of the [day]: its time, a dot in its calendar's colour, what and where. A task has a box to tick in the dot's place. */
internal fun ParentElement.eventRow(model: CalendarModel, event: CalendarEvent, day: Long, under: String? = null) = div {
    val palette = theme.palette
    val late = event.task?.dated == true && !event.isDone && event.lastDay < model.today
    id("event-${event.id}-${event.start}"); row(); itemsCenter(); mb(8.px); pr(16.px); minH(52.px); flexNone(); cursorPointer()
    if (event.task != null) { gap(2.px); pl(4.px); py(4.px) } else { gap(12.px); pl(16.px); py(12.px) }
    drop(palette.surface, 18f)
    active { bg(palette.surfacePressed) }
    onClick { model.open(event) }
    if (event.task != null) tickBox(model, event) else div { size(10.px); roundedFull(); flexNone(); bg(eventColor(model.colorOf(event))) }
    div {
        col(); flex1(); minW(0.px); gap(2.px)
        // A task is not over with its time, only when it is done.
        val over = if (event.task != null) event.isDone else event.lastDay < model.today || !event.allDay && maxOf(event.end, event.start) <= model.now
        text(event.title.ifBlank { "Untitled" }) { size(16.px); color(if (over) palette.textMuted else palette.text); ellipsis(); if (event.isDone) lineThrough() }
        val line = under ?: dayTime(event, day, model.is24Hour)
        if (line.isNotEmpty() || event.location.isNotBlank()) text(listOf(line, event.location).filter { it.isNotBlank() }.joinToString(" · ")) { size(13.px); color(if (late) palette.danger else palette.textMuted); ellipsis() }
    }
    if (event.task != null) {
        if (event.repeats) icon(AppIcons.Repeat) { size(16.px); stroke(1.8f); color(palette.textMuted); flexNone() }
    } else if (event.isReminder) icon(CalendarIcons.Bell) { size(18.px); stroke(1.8f); color(palette.textMuted); flexNone() }
}

/** The box that ticks [task] off, in its calendar's colour. */
private fun ParentElement.tickBox(model: CalendarModel, task: CalendarEvent) = div {
    val palette = theme.palette
    val tint = eventColor(model.colorOf(task))
    val writes = model.calendar(task.calendar)?.writable == true
    id("tick-${task.id}"); size(44.px); row(); center(); flexNone(); roundedFull()
    role(Role.Checkbox); checked(task.isDone); label("Done: " + task.title.ifBlank { "Untitled" })
    if (writes) {
        cursorPointer(); active { bg(palette.surfacePressed) }
        onClick { model.tick(task) }
    }
    div {
        size(24.px); row(); center(); drop(9f)
        if (task.isDone) bg(tint) else border(2.px, tint)
        if (task.isDone) icon(AppIcons.Check) { size(16.px); stroke(2.6f); color(palette.surface) }
    }
}

/** When something found or late is or was: "Fri, 4 Dec · 9:00", and of a task without a day that it has none. */
internal fun taskTime(model: CalendarModel, event: CalendarEvent): String {
    if (event.task?.dated == false) return "No date"
    val day = CalendarText.medium(event.firstDay, model.thisYear)
    return if (event.task == null) day + " · " + CalendarWords.hours(event, model.is24Hour)
    else "Due " + day + if (event.allDay) "" else ", " + CalendarWords.hours(event, model.is24Hour)
}

// The time of an event on one of its days: "9:00 – 10:30", "until 2:00", "All day · day 2 of 3".
internal fun dayTime(event: CalendarEvent, day: Long, is24Hour: Boolean): String {
    val first = event.firstDay
    val last = event.lastDay
    if (first == last) return CalendarWords.hours(event, is24Hour)
    return when {
        event.allDay || day in first + 1 until last -> "All day · day ${day - first + 1} of ${last - first + 1}"
        day == first -> "From " + CalendarWords.time(WallTime.ofDay(event.start), is24Hour)
        else -> "Until " + CalendarWords.time(WallTime.ofDay(event.end), is24Hour)
    }
}

// ---------------------------------------------------------------------------------------------
// The list
// ---------------------------------------------------------------------------------------------

private fun Div.agendaPage(view: CalendarView, top: Px) {
    val model = view.model
    val palette = theme.palette
    val days = model.agenda
    if (days.isEmpty()) {
        if (model.loaded) nothing(CalendarIcons.List, "Nothing is planned for the next year.").pt(top) else div { flex1() }
        return
    }
    list(count = days.size, key = { days[it].first }, estimatedHeight = 120.px, block = { id("agenda"); flex1(); fadeFoot(); pt(top); pb(88.px); scrollPadding(top = top) }) { index ->
        val (day, events) = days[index]
        col(); px(12.px); pt(if (index == 0) 4.px else 12.px)
        text(dayHeading(model, day)) { px(8.px); pb(8.px); size(14.px); weight(FontWeight.Medium); color(if (day == model.today) palette.accent else palette.textMuted) }
        if (day == model.today) for (task in model.overdue) eventRow(model, task, day, taskTime(model, task))
        for (event in events) eventRow(model, event, day)
    }
}

// ---------------------------------------------------------------------------------------------
// The tasks
// ---------------------------------------------------------------------------------------------

private fun Div.tasksPage(view: CalendarView, top: Px) {
    val model = view.model
    val open = model.openTasks
    val done = model.doneTasks
    if (open.isEmpty() && done.isEmpty()) {
        if (model.loaded) nothing(CalendarIcons.Tasks, "No tasks yet. Tap + to add one.").pt(top) else div { flex1() }
        return
    }
    val today = model.today
    // The groups that have something in them, in the order one has to do with them.
    val groups = open.groupBy { task ->
        when {
            task.task?.dated == false -> "No date"
            task.lastDay < today -> "Overdue"
            task.firstDay <= today -> "Today"
            task.firstDay == today + 1 -> "Tomorrow"
            task.firstDay < today + 7 -> "In the next days"
            else -> "Later"
        }
    }
    val rows = ArrayList<Any>()
    for ((name, tasks) in groups) {
        rows.add(name)
        rows.addAll(tasks)
    }
    if (open.isEmpty()) rows.add(NOTHING_OPEN)
    if (done.isNotEmpty()) {
        rows.add(DONE)
        if (view.showsDone) rows.addAll(done)
    }
    list(
        count = rows.size, key = { index -> rows[index].let { if (it is CalendarEvent) it.id else it } }, estimatedHeight = 60.px,
        block = { id("tasks"); flex1(); fadeFoot(); px(12.px); pt(top); pb(88.px); scrollPadding(top = top) },
    ) { index ->
        val palette = theme.palette
        when (val row = rows[index]) {
            is CalendarEvent -> {
                val time = if (row.allDay) null else CalendarWords.hours(row, model.is24Hour)
                val under = when {
                    row.task?.done?.let { it > 0L } == true -> "Done on " + CalendarText.medium(WallTime.day(row.task.done), model.thisYear)
                    row.isDone || row.task?.dated == false -> ""
                    // The heading says the day.
                    row.firstDay == today || row.firstDay == today + 1 -> time.orEmpty()
                    else -> taskTime(model, row)
                }
                eventRow(model, row, row.firstDay, listOf(under, model.calendar(row.calendar)?.name.orEmpty().takeIf { model.taskCalendars.size > 1 }.orEmpty()).filter { it.isNotEmpty() }.joinToString(" · "))
            }
            NOTHING_OPEN -> text("Everything is done.") { px(8.px); pt(12.px); pb(4.px); size(15.px); color(palette.textMuted) }
            DONE -> div {
                id("show-done"); row(); itemsCenter(); gap(6.px); h(48.px); px(8.px); cursorPointer(); role(Role.Button); expanded(view.showsDone)
                onClick { view.showsDone = !view.showsDone }
                text("Done · ${done.size}") { size(14.px); weight(FontWeight.Medium); color(palette.textMuted) }
                icon(if (view.showsDone) CalendarIcons.Open else CalendarIcons.Closed) { size(16.px); stroke(2f); color(palette.textMuted) }
            }
            else -> text(row.toString()) { px(8.px); pt(if (index == 0) 4.px else 12.px); pb(8.px); size(14.px); weight(FontWeight.Medium); color(if (row == "Overdue") palette.danger else if (row == "Today") palette.accent else palette.textMuted) }
        }
    }
}

private const val NOTHING_OPEN = "nothing open"
private const val DONE = "done"

internal fun ParentElement.nothing(path: String, words: String) = div {
    col(); flex1(); center(); gap(12.px); px(32.px)
    icon(path) { size(48.px); stroke(1.5f); color(theme.palette.textMuted) }
    text(words) { size(15.px); color(theme.palette.textMuted); textCenter() }
}

// ---------------------------------------------------------------------------------------------
// The hours of a day or a week
// ---------------------------------------------------------------------------------------------

internal const val HOUR = 56f

/** What an hour's label needs above its line to show whole where the hours begin. */
private const val HOUR_LABEL_ROOM = 12f
private const val TIMES = 46f

/** The hours' column, as wide as their labels need at the size the system gives small text. */
private fun timesWidth(): Float = TIMES * hourLabel()

private fun hourLabel(): Float = (SystemAppearance.fontScale.scale(11f) / 11f).coerceAtLeast(1f)

internal fun Div.hoursPage(view: CalendarView, days: Int) {
    val model = view.model
    val palette = theme.palette
    val first = if (days == 7) model.weekStart(model.day) else model.day
    if (!view.hoursPlaced) {
        view.hoursPlaced = true
        // A little above the hour's line: its label stands half over it and would be cut in two.
        view.hours.scrollToY(((WallTime.ofDay(model.now) / 60 - 2).coerceIn(0, 7) * HOUR - HOUR_LABEL_ROOM).coerceAtLeast(0f))
    }
    // The days, and what takes all of one, above the hours.
    div {
        row(); flexNone(); pr(4.px); pb(4.px); borderB(1.px); borderColor(palette.border)
        div {
            w(timesWidth().px); flexNone(); col(); itemsCenter(); pt(4.px)
            text("Week") { size(10.px); color(palette.textMuted) }
            text(CalendarText.weekOfRow(model.weekStart(first)).toString()) { size(13.px); weight(FontWeight.Medium); color(palette.textMuted) }
        }
        for (column in 0 until days) {
            val day = first + column
            val date = CalendarDate.ofEpochDay(day)
            div {
                id("head-$day"); col(); flex1(); minW(0.px); px(1.px); gap(2.px); minH(48.px)
                div {
                    val today = day == model.today
                    if (days == 1) {
                        row(); itemsCenter(); h(48.px); px(6.px)
                        text(dayHeading(model, day)) { size(15.px); weight(FontWeight.Medium); color(if (today) palette.accent else palette.text) }
                    } else {
                        id("open-$day"); col(); itemsCenter(); cursorPointer(); label(CalendarText.long(day, null))
                        onClick { model.show(day); model.openPage(CalendarPage.Day) }
                        text(CalendarText.weekday(date).take(if (pageWidth() >= 600f) 3 else 1)) { size(12.px); color(palette.textMuted) }
                        div {
                            size(30.px); row(); center()
                            if (today) drop(palette.accent, 12f)
                            text(date.day.toString()) { size(15.px); weight(FontWeight.Medium); color(if (today) palette.onAccent else palette.text) }
                        }
                    }
                }
                val above = model.on(day).filter(CalendarGrid::above)
                for (event in above.take(if (above.size > 3) 2 else 3)) {
                    val drag = if (days == 1) null else { it: DragEvent -> view.drag.wholeDays(it, event, day, first, days) }
                    block(view, event, 0, compact = days > 1, drag) { h(22.px); wFull() }
                }
                view.drag.shown?.takeIf { days > 1 && it != view.drag.held && CalendarGrid.above(it) && day in it.firstDay..it.lastDay }?.let { ghost(view, it, 0, compact = true) { h(22.px); wFull() } }
                if (above.size > 3) text("+${above.size - 2}") { size(11.px); color(palette.textMuted); px(4.px) }
            }
        }
    }
    div {
        id("hours"); flex1(); minH(0.px); overflowYScroll(); fadeFoot(); trackScroll(view.hours)
        div {
            relative(); row(); h((24 * HOUR).px); flexNone(); pr(4.px)
            div {
                relative(); w(timesWidth().px); hFull(); flexNone()
                for (hour in 1..23) text(CalendarWords.time(hour * 60, model.is24Hour).let { if (model.is24Hour) it else it.replace(":00", "") }) {
                    absolute(); right(8.px); top((hour * HOUR - 8f * hourLabel()).px); size(11.px); singleLine(); color(palette.textMuted)
                }
            }
            val page = if (days == 7) (model.weekStart(model.day) - FIRST_WEEK).floorDiv(7L).toInt() else model.day.toInt()
            // The weeks count from the first one that starts in 1970, whatever day weeks start on.
            val zero = if (days == 7) model.weekStart(model.day) - page * 7L else 0L
            pager(
                count = 230 * 365 / days, page = page.coerceAtLeast(0),
                onPageChange = { index -> model.show(zero + index * days.toLong() + if (days == 7) model.day - model.weekStart(model.day) else 0L) },
                key = { "$days-$it" },
                block = { id("days"); flex1(); minW(0.px); hFull() },
            ) { index -> hoursOf(view, zero + index * days.toLong(), days) }
        }
    }
}

private const val FIRST_WEEK = 4L

private fun Div.hoursOf(view: CalendarView, first: Long, days: Int) {
    val model = view.model
    val palette = theme.palette
    row(); relative()
    canvas({ absolute(); inset(0.px) }) {
        for (hour in 1..23) quad(Rect(0f, hour * HOUR, width, 1f), palette.border)
        if (days > 1) for (column in 1 until days) quad(Rect(width * column / days, 0f, 1f, height), palette.border)
    }
    for (column in 0 until days) {
        val day = first + column
        div {
            id("hours-$day"); relative(); flex1(); minW(0.px); hFull()
            if (model.writable.isNotEmpty()) {
                onClick { event ->
                    // The half hour that was tapped, as a new event there.
                    model.newEvent(day * WallTime.DAY + (event.localPosition.y / HOUR * 2f).toInt().coerceIn(0, 47) * 30)
                }
                onDragAfterLongPress { view.drag.fresh(it, day, first, days) }
            }
            for (slot in CalendarGrid.slots(model.on(day), day)) {
                block(view, slot.event, slot.bottom - slot.top, compact = days > 1, { view.drag.event(it, slot, day, first, days) }) {
                    absolute(); top((slot.top * HOUR / 60f + 1f).px); h(((slot.bottom - slot.top) * HOUR / 60f - 2f).px)
                    left((slot.column * 100f / slot.columns).percent); w((100f / slot.columns).percent)
                }
            }
            if (day == model.today) {
                val y = WallTime.ofDay(model.now) * HOUR / 60f
                div { id("now"); absolute(); left(0.px); right(0.px); top((y - 1f).px); h(2.px); bg(palette.danger) }
                div { absolute(); left((-4).px); top((y - 4f).px); size(8.px); roundedFull(); bg(palette.danger) }
            }
            // Over all of it, as wide as the day, what is being dragged.
            view.drag.shown?.takeIf { it != view.drag.held && day in it.firstDay..it.lastDay }?.let { event ->
                for (slot in CalendarGrid.slots(listOf(event), day)) ghost(view, event, slot.bottom - slot.top, compact = days > 1) {
                    absolute(); left(0.px); right(0.px); top((slot.top * HOUR / 60f + 1f).px); h(((slot.bottom - slot.top) * HOUR / 60f - 2f).px)
                }
            }
        }
    }
}

// An event as a block among the hours or above them; [minutes] is how much height it has, 0 for one line, and [onDrag] picks it up.
private fun ParentElement.block(view: CalendarView, event: CalendarEvent, minutes: Int, compact: Boolean, onDrag: ((DragEvent) -> Unit)?, place: Div.() -> Unit) = div {
    val model = view.model
    place(); px(1.px)
    val palette = theme.palette
    // A week on a phone has some forty pixels for a day.
    val small = compact && windowSizeClass() == SizeClass.Compact
    div {
        id("block-${event.id}-${event.start}"); col(); wFull(); hFull(); overflowHidden(); cursorPointer(); px(if (compact) 2.px else 8.px)
        py(if (minutes >= 45) 4.px else 1.px)
        if (minutes < 45) justifyCenter()
        rounded(8.px, 3.px, 8.px, 8.px); bg(theme.eventGround(eventColor(model.colorOf(event))))
        active { opacity(0.7f) }
        label(event.title + ", " + CalendarWords.hours(event, model.is24Hour) + if (event.isDone) ", done" else "")
        onClick { model.open(event) }
        val drags = onDrag != null && model.calendar(event.calendar)?.writable == true
        // On one that cannot be changed a long press must not draw a new event behind it.
        if (onDrag != null) onDragAfterLongPress { drag -> if (drags) onDrag(drag) else if (drag.phase == GesturePhase.End && drag.movedX == 0f && drag.movedY == 0f) model.open(event) }
        if (view.drag.held.let { it != null && it == event && it != view.drag.shown }) opacity(0.35f)
        if (drags && minutes > 0 && view.drag.hasEnd(event, WallTime.day(event.end - 1))) div { absolute(); left(0.px); right(0.px); bottom(0.px); h(7.px); cursor(Cursor.ResizeVertical) }
        val letters = if (small) 10f else if (compact) 12f else 14f
        fun ParentElement.title() = text(event.title.ifBlank { "Untitled" }) {
            if (event.isDone) lineThrough()
            size(letters.px); if (!small) weight(FontWeight.Medium); color(palette.text)
            if (minutes >= 45 && compact) maxLines((minutes * HOUR / 60f / 15f).toInt().coerceAtLeast(1)) else ellipsis()
        }
        if (event.task == null) title() else div {
            row(); itemsStart(); gap(3.px); minW(0.px)
            // Beside the first line, also where the title has several.
            div { h((SystemAppearance.fontScale.scale(letters) * 1.3f).px); row(); itemsCenter(); flexNone(); taskSign(event.isDone, letters) }
            title().flex1().minW(0.px)
        }
        if (!compact && minutes >= 45) {
            val time = CalendarWords.hours(event, model.is24Hour)
            text(if (event.location.isBlank()) time else "$time · ${event.location}") { size(12.px); color(palette.text.withAlpha(0.8f)); ellipsis() }
        }
    }
}

// What tells a task from an event among the hours: a ring, and a tick once it is done. Drawn, since not every font has them.
private fun ParentElement.taskSign(done: Boolean, size: Float) {
    if (done) icon(AppIcons.Check) { size(size.px); stroke(2.4f); color(theme.palette.text) }
    else div { size((size * 0.8f).px); roundedFull(); border(1.2.px, theme.palette.text) }
}

// The event that is dragged, or drawn, where it would be if it were let go now, with its new time.
private fun ParentElement.ghost(view: CalendarView, event: CalendarEvent, minutes: Int, compact: Boolean, place: Div.() -> Unit) = div {
    val model = view.model
    val palette = theme.palette
    val small = compact && windowSizeClass() == SizeClass.Compact
    val tint = if (event.id.isEmpty()) palette.accent else eventColor(model.colorOf(event))
    place(); px(1.px)
    div {
        id("dragged"); col(); wFull(); hFull(); overflowHidden(); px(if (compact) 2.px else 8.px); py(if (minutes >= 45) 4.px else 1.px)
        if (minutes < 45) justifyCenter()
        rounded(8.px, 3.px, 8.px, 8.px); bg(theme.eventGround(tint)); border(1.5.px, tint); shadow(Color.Black.withAlpha(0.25f), blur = 12.px, offsetY = 4.px)
        val from = CalendarWords.time(WallTime.ofDay(event.start), model.is24Hour)
        // A new one has no name yet, and its time is all there is to say.
        if (event.id.isNotEmpty()) text(event.title.ifBlank { "Untitled" }) { size(if (small) 10.px else if (compact) 12.px else 14.px); weight(FontWeight.Medium); color(palette.text); ellipsis() }
        if (minutes >= 45 || event.id.isEmpty()) text(if (small) from else CalendarWords.hours(event, model.is24Hour)) { size(if (small) 10.px else 12.px); color(palette.text); ellipsis() }
    }
}
