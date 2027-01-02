package dev.kpui.examples.apps.calendar

import dev.kpui.CalendarDate
import dev.kpui.Entity
import dev.kpui.Kpui
import dev.kpui.Nav
import dev.kpui.PermissionRequest
import dev.kpui.PickFilesRequest
import dev.kpui.SettingsStore
import dev.kpui.SharedFile
import dev.kpui.ShareFilesRequest
import dev.kpui.StateSaver
import dev.kpui.Subscription
import dev.kpui.examples.apps.Access
import dev.kpui.examples.apps.AccessModel
import dev.kpui.examples.apps.Need
import dev.kpui.examples.apps.PlatformAsker
import dev.kpui.examples.apps.SavedFormat
import dev.kpui.examples.apps.clock.ClockTime
import dev.kpui.examples.apps.clock.LinkedAlarm
import dev.kpui.examples.platform.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/** The calendar's pages, switched by the bar at the bottom. */
enum class CalendarPage(val label: String) { Month("Month"), Week("Week"), Day("Day"), List("List"), Tasks("Tasks") }

/** The screens of the calendar: its pages, and what opens over them. */
sealed interface CalendarScreen {
    data object Pages : CalendarScreen

    /** One event, at the time that starts at [start]. */
    data class Event(val id: String, val start: Long) : CalendarScreen
    data object Edit : CalendarScreen
    data object Search : CalendarScreen
    data object Calendars : CalendarScreen

    /** The events of a file, and which calendar they go to. */
    data object Import : CalendarScreen

    /** The countries whose public holidays there are to choose. */
    data object Holidays : CalendarScreen

    /** The account the calendars sync with. */
    data object Account : CalendarScreen
}

/** What only the platform can do for the calendar. */
interface CalendarPlatform {
    /** Whether there is a clock app that rings for events ([ring]). */
    val canRing: Boolean

    /** Hands the clock the alarms it is to ring, in place of the ones before. */
    fun ring(alarms: List<LinkedAlarm>)

    /**
     * Whether the platform wakes the app for the notifications of events: Android does, for
     * every calendar app at once.
     */
    val canNotify: Boolean get() = false

    /** Whether the app reminds of the events in its own calendars and in those from the web ([CalendarReminders]). */
    val reminds: Boolean get() = canNotify

    /** Whether it does so while it is closed, too. */
    val remindsClosed: Boolean get() = reminds

    /** The name of another calendar app that reminds of the same events, or `null`. */
    val otherReminder: String? get() = null

    /** Shows [place] on a map; `null` where there is none. */
    val openPlace: ((String) -> Unit)? get() = null

    /** Shows the person of a birthday ([Birthday.person]) in the contacts; `null` where that cannot be asked for. */
    val openPerson: ((String) -> Unit)? get() = null
}

/** A [CalendarPlatform] that remembers what the clock was asked for: the tests and the screenshots. */
class RecordedCalendarPlatform(
    override val canNotify: Boolean = true,
    override val otherReminder: String? = null,
    override val reminds: Boolean = canNotify,
    override val remindsClosed: Boolean = reminds,
) : CalendarPlatform {
    override val canRing: Boolean get() = true

    /** What [ring] was given last. */
    var rings: List<LinkedAlarm> = emptyList()
        private set

    /** The places [openPlace] was asked to show. */
    val places = ArrayList<String>()

    override fun ring(alarms: List<LinkedAlarm>) { rings = alarms }
    override val openPlace: (String) -> Unit = { places += it }

    /** The people [openPerson] was asked to show. */
    val people = ArrayList<String>()
    override val openPerson: (String) -> Unit = { people += it }
}

/**
 * The calendar app of APPS-ROADMAP.md (W12): a month, a week, a day and a list of what comes,
 * from every calendar of the [source], with an editor for events and reminders that repeat. Times
 * are the wall clock's minutes ([WallTime]) throughout; [time] says what the clock shows now.
 *
 * Only the months around the day shown are loaded, and again when the source says that
 * something changed. An event can ring like an alarm, which the clock app does ([rings]).
 */
class CalendarModel(
    private val source: CalendarSource,
    private val asker: PlatformAsker,
    val time: ClockTime,
    private val settings: SettingsStore = SettingsStore.inMemory(),
    val platform: CalendarPlatform = RecordedCalendarPlatform(),
    /** The column weeks start in, 1 for Monday to 7 for Sunday. */
    val firstDayOfWeek: Int = 1,
    /** Whether the source has calendars that need no permission: the ones the app keeps itself. */
    private val hasOwn: () -> Boolean = { false },
    /** The calendars from the web, which are part of [source] too ([JoinedCalendars.withSubscriptions]); `null` where there are none. */
    private val subscriptions: CalendarSubscriptions? = null,
    /** The birthdays of the contacts, part of [source] too ([JoinedCalendars.withBirthdays]); `null` where there are no contacts. */
    private val birthdays: BirthdayCalendar? = null,
    /** The public holidays, part of [source] too ([JoinedCalendars.withHolidays]); `null` where they are not offered. */
    private val holidays: HolidayCalendar? = null,
) : Entity() {
    // Before anything below reads them.
    init { SavedFormat.open(settings, SavedFormat.CALENDAR) }

    /** Reading and writing the calendars, which Android asks for as one. */
    val access = AccessModel(Need(listOf(CalendarPermissions.Read, CalendarPermissions.Write)), asker)

    /** Whether there is anything to show: the calendars may be read, or some are the app's own. */
    val reads: Boolean get() = access.allowed || hasOwn() || subscriptions?.any == true || birthdays?.on == true || holidays?.on == true

    /** Whether only the app's own calendars show, since the phone's may not be read. */
    val lacksPhone: Boolean get() = reads && !access.allowed && access.access != Access.Unknown

    private var noticeHidden: Boolean by state(settings.boolean(NOTICE_HIDDEN) == true)

    /** Whether the calendar says so above its pages: [lacksPhone], until the user has closed the notice. */
    val noticesPhone: Boolean get() = lacksPhone && !noticeHidden

    /** Closes the notice for good, for a user who wants it that way; the list of calendars still says it. */
    fun hidePhoneNotice() = hideNotice(true)

    private fun hideNotice(hide: Boolean) {
        if (hide == noticeHidden) return
        noticeHidden = hide
        settings[NOTICE_HIDDEN] = hide
    }

    /** The minute the clock shows, moved on while the app is on screen. */
    var now: Long by state(WallTime.of(time.now(), time.zone))
        private set

    /** Today, as an epoch day. */
    val today: Long get() = WallTime.day(now)

    /** The year times leave out. */
    val thisYear: Int get() = CalendarText.year(today)

    val is24Hour: Boolean get() = time.is24Hour

    /** The page shown; the app opens on the one shown last. */
    var page: CalendarPage by state(CalendarPage.entries.firstOrNull { it.name == settings[PAGE] } ?: CalendarPage.Month)
        private set

    /** Whether the month fills a phone's page, with the events' titles in it, instead of standing over the chosen day; kept as well. */
    var monthLarge: Boolean by state(settings[MONTH_LARGE] == "1")
        private set

    /** Lets the month fill the page, or stand over the chosen day. */
    fun showLargeMonth(on: Boolean) {
        if (monthLarge == on) return
        monthLarge = on
        settings[MONTH_LARGE] = if (on) "1" else null
    }

    /** The day chosen: the month and the week shown are the ones it is in. */
    var day: Long by state(WallTime.day(WallTime.of(time.now(), time.zone)))
        private set

    val nav = Nav<CalendarScreen>(CalendarScreen.Pages)

    /** Keeps the screens across Android dropping the activity (`KpuiView.keepState`); an unsaved event does not come back. */
    fun stateSaver(): StateSaver = nav.saver(
        encode = { screen ->
            when (screen) {
                CalendarScreen.Pages -> "pages"
                is CalendarScreen.Event -> "event " + CalendarRings.link(screen.id, screen.start)
                CalendarScreen.Edit, CalendarScreen.Import -> null
                CalendarScreen.Search -> "search"
                CalendarScreen.Calendars -> "calendars"
                CalendarScreen.Holidays -> "holidays"
                CalendarScreen.Account -> "account"
            }
        },
        decode = { text ->
            when {
                text == "pages" -> CalendarScreen.Pages
                text == "search" -> CalendarScreen.Search
                text == "calendars" -> CalendarScreen.Calendars
                text == "holidays" && holidays != null -> CalendarScreen.Holidays
                text == "account" -> CalendarScreen.Account
                text.startsWith("event ") -> CalendarRings.event(text.removePrefix("event "))?.let { CalendarScreen.Event(it.first, it.second) }
                else -> null
            }
        },
        restore = { screens ->
            if (!nav.canPop) {
                nav.reset(screens)
                loadOpened()
            }
        },
    )

    // -----------------------------------------------------------------------------------------
    // The calendars
    // -----------------------------------------------------------------------------------------

    /** Every calendar of the source. */
    var calendars: List<CalendarInfo> by state(emptyList())
        private set

    // What the user switched here, over what the source says: "+id" on, "-id" off.
    private var switched: Set<String> by state(settings.lines(SWITCHED).toSet())

    /** Whether the events of [calendar] show. */
    fun shows(calendar: CalendarInfo): Boolean = shows(calendar, switched)

    /** Shows the events of [calendar], or hides them in this app. */
    fun show(calendar: CalendarInfo, on: Boolean) {
        switched = switched - "+${calendar.id}" - "-${calendar.id}" + ((if (on) "+" else "-") + calendar.id)
        settings.setLines(SWITCHED, switched)
        sortIn()
    }

    /** Whether calendars can be made here ([saveCalendar]). */
    val makesCalendars: Boolean get() = source.makesCalendars && hasOwn()

    /** Whether there are tasks here: a calendar that holds them, or can be made for the first one. */
    val keepsTasks: Boolean get() = source.keepsTasks

    /** Whether calendars from the web can be added ([subscribe]). */
    val subscribes: Boolean get() = subscriptions != null

    /** What the dialog holds that asks for the address of a calendar on the web, while it is open. */
    var subscribing: CalendarSubscribing? by state(null)
        private set

    /** Asks for the address of a calendar to subscribe to, with [address] filled in: a link that another app opened. */
    fun askSubscribe(address: String = "") {
        closeSubscribe()
        subscribing = CalendarSubscribing(address)
    }

    /** Closes the dialog; a calendar that is still being fetched is not added. */
    fun closeSubscribe() {
        adding?.cancel()
        subscribing = null
    }

    private var adding: Job? = null

    /** Subscribes to the calendar at the address in the dialog, and closes it when that is one. */
    fun subscribe() {
        val asked = subscribing ?: return
        val web = subscriptions ?: return
        if (asked.busy || asked.address.isBlank()) return
        asked.busy = true
        asked.problem = null
        adding = launch {
            try {
                val id = web.subscribe(asked.address)
                if (subscribing == asked) subscribing = null
                source.calendars().firstOrNull { it.id == JoinedCalendars.subscribed(id) }?.let { say("“${it.name}” was added.") }
                load()
            } catch (e: IOException) {
                asked.problem = e.message
            } finally {
                asked.busy = false
            }
        }
    }

    /** Names and colours the calendar [id], or makes a new one without it. */
    fun saveCalendar(id: String?, name: String, color: Int) {
        launch {
            if (source.saveCalendar(id, name.trim(), color) == null) problem = "The calendar could not be saved."
            load()
        }
    }

    // -----------------------------------------------------------------------------------------
    // Birthdays
    // -----------------------------------------------------------------------------------------

    /** Reading the contacts, for their birthdays; `null` where nobody asks for it. */
    private val contacts: AccessModel? = birthdays?.permissions?.ifEmpty { null }?.let { AccessModel(Need(it), asker) }

    // Kept beside the settings, which no view hears of.
    private var hasBirthdays: Boolean by state(birthdays?.on == true)

    /** Whether the birthdays of the contacts can be added and are not there yet ([addBirthdays]). */
    val offersBirthdays: Boolean get() = birthdays != null && !hasBirthdays

    /** Shows the birthdays of the contacts, once the app may read those. */
    fun addBirthdays() {
        val calendar = birthdays ?: return
        val asking = contacts
        if (asking == null) {
            showBirthdays(calendar)
            return
        }
        wantsBirthdays = true
        asking.request()
    }

    private var wantsBirthdays = false

    private fun showBirthdays(calendar: BirthdayCalendar) {
        launch {
            val count = calendar.count()
            if (count == null) {
                problem = "The contacts could not be read."
                return@launch
            }
            // Hidden before it was taken away, it would come back hidden.
            switched = switched.filterTo(HashSet()) { !JoinedCalendars.isBirthdays(it.drop(1)) }
            settings.setLines(SWITCHED, switched)
            calendar.add()
            hasBirthdays = true
            if (platform.reminds) allowNotifications()
            say(
                when (count) {
                    0 -> "None of your contacts has a birthday yet. One that gets one shows here by itself."
                    1 -> "1 birthday was added."
                    else -> "$count birthdays were added."
                },
            )
            load()
        }
    }

    /** Whether the birthdays show nothing, since the user took back that the app may read the contacts. */
    val lacksContacts: Boolean get() = hasBirthdays && contacts?.access.let { it == Access.Denied || it == Access.DeniedForGood }

    init {
        var was: Access? = null
        contacts?.observe {
            val now = contacts.access
            if (now == was || now == Access.Asking) return@observe
            val before = was
            was = now
            if (wantsBirthdays && now != Access.Unknown) {
                wantsBirthdays = false
                if (contacts.allowed) birthdays?.let(::showBirthdays) else problem = "Without the contacts the calendar knows no birthdays."
            } else if (before != null && hasBirthdays) {
                load()
            }
        }?.let { own(it) }
    }

    // -----------------------------------------------------------------------------------------
    // Public holidays
    // -----------------------------------------------------------------------------------------

    /** The places whose public holidays show. */
    var holidayPlaces: Set<String> by state(holidays?.chosen.orEmpty())
        private set

    /** The countries whose public holidays can be chosen, the user's own first; empty where they are not offered. */
    val holidayCountries: List<HolidayPlace> = holidays?.countries.orEmpty()

    /** Whether [place] is the country this device is set to. */
    fun isHome(place: HolidayPlace): Boolean = holidays?.isHome(place) == true

    /** Shows the public holidays of [place], or takes them out again. */
    fun showHolidays(place: HolidayPlace, on: Boolean) {
        val calendar = holidays ?: return
        // Hidden before it was taken out, it would come back hidden.
        switched = switched.filterTo(HashSet()) { JoinedCalendars.holidays(it.drop(1)) != place.id }
        settings.setLines(SWITCHED, switched)
        if (on) calendar.add(place) else calendar.remove(place)
        holidayPlaces = calendar.chosen
        load()
    }

    /** Reminds of the events of the calendar [id], one from the web, the birthdays or public holidays, as [leads] says. */
    fun remindOf(id: String, leads: CalendarLeads) {
        val place = JoinedCalendars.holidays(id)
        if (place != null) {
            launch {
                if (leads.any) allowNotifications()
                holidays?.remind(place, leads.wholeDays)
                load()
            }
            return
        }
        if (JoinedCalendars.isBirthdays(id)) {
            launch {
                if (leads.any) allowNotifications()
                birthdays?.remind(leads.wholeDays)
                load()
            }
            return
        }
        val web = subscriptions ?: return
        val subscription = JoinedCalendars.subscription(id) ?: return
        launch {
            if (leads.any) allowNotifications()
            if (!web.remind(subscription, leads)) problem = "The calendar could not be saved."
            load()
        }
    }

    /** Deletes the calendar [id] with every event in it. */
    fun deleteCalendar(id: String) {
        launch {
            if (!source.deleteCalendar(id)) problem = "The calendar could not be deleted."
            hasBirthdays = birthdays?.on == true
            holidayPlaces = holidays?.chosen.orEmpty()
            load()
        }
    }

    /** An account was signed in or out: new events go to the first calendar again, the account's. */
    fun accountChanged(signedIn: Boolean) {
        if (signedIn) settings[CALENDAR] = null
        if (reads) load()
    }

    /** The calendar [id], while there is one. */
    fun calendar(id: String): CalendarInfo? = calendars.firstOrNull { it.id == id }

    /** The colour [event] shows in, `0xRRGGBB`. */
    fun colorOf(event: CalendarEvent): Int = event.color ?: calendar(event.calendar)?.color ?: 0x7A7A7A

    // -----------------------------------------------------------------------------------------
    // The events
    // -----------------------------------------------------------------------------------------

    /** Whether the first load has come back, to tell "nothing" from "not yet". */
    var loaded: Boolean by state(false)
        private set

    // Everything loaded, and what of it shows, by the days it touches.
    private var all: List<CalendarEvent> = emptyList()
    private var byDay: Map<Long, List<CalendarEvent>> by state(emptyMap())
    private var loadedFrom = 0L
    private var loadedTo = -1L
    private var loading = 0

    /** What takes place on [day]: whole days first, then by time. */
    fun on(day: Long): List<CalendarEvent> = byDay[day].orEmpty()

    /** What comes from today on, by day, for a year: days without anything are left out. */
    var agenda: List<Pair<Long, List<CalendarEvent>>> by state(emptyList())
        private set

    // Every task, and what of them shows.
    private var allTasks: List<CalendarEvent> = emptyList()

    /** The tasks that are to be done, what is due first and what is due on no day last. */
    var openTasks: List<CalendarEvent> by state(emptyList())
        private set

    /** The tasks that were done, the latest first. */
    var doneTasks: List<CalendarEvent> by state(emptyList())
        private set

    /** The tasks that were due before today and are not done. They stand with today's, or nobody would see them again. */
    val overdue: List<CalendarEvent> get() = openTasks.filter { it.task?.dated == true && it.lastDay < today }

    private var watching: Subscription? = null

    /** The app came to the front: looks whether it may read, loads, and follows the clock. */
    fun resume() {
        access.check()
        if (hasBirthdays) contacts?.check()
        tick()
        ticking?.cancel()
        ticking = launch {
            while (true) {
                delay(60_000L - time.now().mod(60_000L))
                tick()
            }
        }
        if (reads) load()
        val web = subscriptions ?: return
        fetching?.cancel()
        fetching = launch {
            while (true) {
                web.refresh(QUARTER)
                delay(QUARTER)
            }
        }
    }

    /** The app left the screen. */
    fun pause() {
        ticking?.cancel()
        ticking = null
        fetching?.cancel()
        fetching = null
    }

    private var ticking: Job? = null
    private var fetching: Job? = null

    private fun tick() {
        val before = today
        now = WallTime.of(time.now(), time.zone)
        if (today == before) return
        // Past midnight, a calendar left on "today" goes along.
        if (day == before) day = today
        if (reads) load()
    }

    init {
        // What may be read is loaded as soon as it may be.
        var was = false
        own(access.observe {
            val may = access.allowed
            if (may && !was) {
                // Refused again later, it is worth a word again.
                hideNotice(false)
                // The phone's calendars could not be followed before they might be read.
                watching?.cancel()
                watching = null
                load()
            }
            was = may
        })
    }

    /** Loads the calendars and the events around [day]. */
    fun load() {
        reading()
    }

    private fun reading(): Job {
        if (watching == null) watching = own(source.observe { load() })
        val shown = CalendarDate.ofEpochDay(day).firstOfMonth
        // A month's page and its neighbours, and a margin so that not every swipe loads.
        val from = minOf(shown.plusMonths(-3), reached?.plusMonths(-1) ?: shown).epochDay - 7
        val to = maxOf(shown.plusMonths(5), reached?.plusMonths(3) ?: shown).epochDay + 7
        val round = ++loading
        val job = launch {
            val infos = source.calendars()
            val events = source.events(from, to)
            val tasks = source.tasks()
            val coming = if (page == CalendarPage.List || searchable != null) source.events(today, today + YEAR) else null
            if (round != loading) return@launch
            calendars = infos
            all = events
            allTasks = tasks
            loadedFrom = from
            loadedTo = to
            if (coming != null) ahead = coming
            sortIn()
            loaded = true
            val then = waiting
            waiting = null
            then?.invoke()
        }
        if (nav.top == CalendarScreen.Search) loadSearch()
        loadOpened()
        planRings()
        return job
    }

    // What another app asked for before the calendars were read, or could be.
    private var waiting: (() -> Unit)? = null

    /** Runs [then] once the calendars are there: now, or after the first load. */
    fun whenLoaded(then: () -> Unit) {
        if (loaded) then() else waiting = then
    }

    // What the list shows, loaded with it.
    private var ahead: List<CalendarEvent> = emptyList()

    private fun sortIn() {
        val visible = calendars.filter(::shows).mapTo(HashSet()) { it.id }
        val out = HashMap<Long, MutableList<CalendarEvent>>()
        for (event in all) {
            if (event.calendar !in visible) continue
            for (day in maxOf(event.firstDay, loadedFrom)..minOf(event.lastDay, loadedTo)) out.getOrPut(day) { ArrayList() } += event
        }
        for (events in out.values) events.sortWith(order)
        byDay = out
        val (done, open) = allTasks.filter { it.calendar in visible }.partition { it.isDone }
        openTasks = open.sortedWith(compareBy<CalendarEvent>({ it.task?.dated == false }, { it.firstDay }).then(order))
        doneTasks = done.sortedWith(compareBy({ -(it.task?.done ?: 0L) }, { it.title }))
        val days = HashMap<Long, MutableList<CalendarEvent>>()
        for (event in ahead) if (event.calendar in visible && !event.isDone) days.getOrPut(maxOf(event.firstDay, today)) { ArrayList() } += event
        if (overdue.isNotEmpty()) days.getOrPut(today) { ArrayList() }
        agenda = days.map { it.key to it.value.sortedWith(order) }.sortedBy { it.first }
        found()
    }

    // -----------------------------------------------------------------------------------------
    // Moving around
    // -----------------------------------------------------------------------------------------

    /** Shows [page]; a tap on the one shown goes back to today. */
    fun openPage(page: CalendarPage) {
        if (page == this.page) {
            show(today)
            return
        }
        this.page = page
        settings[PAGE] = page.name
        if (page == CalendarPage.List && reads) load()
    }

    /** Shows the month of [date]: in this month it is today that matters, in another one the first. */
    fun showMonth(date: CalendarDate) {
        val today = CalendarDate.ofEpochDay(today)
        show((if (date.sameMonth(today)) today else date.firstOfMonth).epochDay)
    }

    /** Chooses [day] and shows the month and the week it is in. */
    fun show(day: Long) {
        this.day = day
        val month = CalendarDate.ofEpochDay(day).firstOfMonth
        if (reads && (month.plusMonths(-1).epochDay - 7 < loadedFrom || month.plusMonths(2).epochDay + 7 > loadedTo)) {
            reached = null
            load()
        }
    }

    // The month a day is being chosen in, where the pages do not reach by themselves.
    private var reached: CalendarDate? = null

    /** Has the events of [month] there too, for a calendar in which a day is chosen. */
    fun reach(month: CalendarDate) {
        val first = month.firstOfMonth
        if (!reads || (first.epochDay >= loadedFrom && first.plusMonths(1).epochDay <= loadedTo)) return
        reached = first
        load()
    }

    /** Shows [day] over whatever was open: the launcher's tap on the date, another app's "show this day". */
    fun showDay(day: Long) {
        nav.reset(listOf(CalendarScreen.Pages))
        editor = null
        show(day)
    }

    /** The first day of the week [day] is in. */
    fun weekStart(day: Long): Long = day - (CalendarDate.ofEpochDay(day).dayOfWeek - firstDayOfWeek).mod(7)

    // -----------------------------------------------------------------------------------------
    // One event
    // -----------------------------------------------------------------------------------------

    /** The event whose page is open, read whole, or `null` while it is read. */
    var opened: EventDraft? by state(null)
        private set

    /** Whether the event whose page is open rings, and how many minutes before. */
    var openedRing: Int? by state(null)
        private set

    /** Opens the page of [event]. */
    fun open(event: CalendarEvent) = open(event.id, event.start)

    /** Opens the page of the event [id] at the time that starts at [start]. */
    fun open(id: String, start: Long) {
        opened = null
        nav.push(CalendarScreen.Event(id, start))
        loadOpened()
    }

    /** Opens the event a [link] names ([CalendarRings.link]) over its day: a notification, the clock's alarm. */
    fun openLink(link: String) {
        val (id, start) = CalendarRings.event(link) ?: return
        whenLoaded {
            showDay(WallTime.day(start))
            open(id, start)
        }
    }

    /** Opens the event [id] at [start], or, without one, at the next time it takes place: another app's "show this event". */
    fun openEvent(id: String, start: Long?) = whenLoaded {
        launch {
            // One that is over has no next time and opens where it was.
            val at = start ?: source.next(id, today, 1).firstOrNull()?.start ?: source.events(today - 10 * YEAR, today).lastOrNull { it.id == id }?.start
            if (at != null) openLink(CalendarRings.link(id, at))
        }
    }

    private fun loadOpened() {
        val screen = nav.stack.filterIsInstance<CalendarScreen.Event>().lastOrNull() ?: return
        if (!reads) return
        launch {
            val draft = source.draft(screen.id, screen.start)
            if (nav.stack.none { it == screen }) return@launch
            opened = draft
            openedRing = rings.of(screen.id)
            // Deleted meanwhile, here or on another device.
            if (draft == null && nav.top == screen) nav.pop()
        }
    }

    // -----------------------------------------------------------------------------------------
    // Writing
    // -----------------------------------------------------------------------------------------

    /** What rings like an alarm. */
    val rings = CalendarRings(settings)

    /** The editor while it is open. */
    var editor: EventEditorModel? by state(null)
        private set

    /** The calendars events can be written to. */
    val writable: List<CalendarInfo> get() = calendars.filter { it.writable }

    // Where a new event goes: the calendar used last, else the first that may be written and was not made for tasks.
    private fun usual(): String =
        settings[CALENDAR]?.takeIf { id -> writable.any { it.id == id } } ?: (writable.firstOrNull { it.id != settings[MADE] } ?: writable.firstOrNull())?.id.orEmpty()

    /** The calendars tasks can be written to. */
    val taskCalendars: List<CalendarInfo> get() = writable.filter { it.tasks }

    /** The calendar something new of a [kind] goes to, unless the user chooses another; none while there is none for tasks. */
    internal fun usual(kind: EventKind): String = if (kind != EventKind.Task) usual() else
        settings[TASKS]?.takeIf { id -> taskCalendars.any { it.id == id } } ?: taskCalendars.firstOrNull()?.id.orEmpty()

    /**
     * Opens the editor on a new event: at [start], or on the chosen day at the next full hour. A
     * [reminder] is a moment without a length.
     */
    fun newEvent(start: Long? = null, reminder: Boolean = false) {
        val hour = WallTime.ofDay(now) / 60 + 1
        val at = start ?: if (day == today) today * WallTime.DAY + hour * 60 else day * WallTime.DAY + 9 * 60
        create(EventDraft(start = at, end = if (reminder) at else at + 60, notify = listOf(if (reminder) 0 else 15)))
    }

    /** Opens the editor on a new task, due on no day until the user says when. */
    fun newTask() {
        edit(EventDraft(calendar = usual(EventKind.Task), start = 0L, end = WallTime.DAY, allDay = true, task = TaskState(dated = false)), null)
    }

    /** Opens the editor on [draft], a new event that another app may have filled in. */
    fun create(draft: EventDraft) {
        edit(draft.copy(id = null, calendar = draft.calendar.ifEmpty { usual() }), null)
    }

    /** Opens the editor on the event whose page is open. */
    fun editOpened() {
        val draft = opened ?: return
        edit(draft, openedRing)
    }

    /** Whether the event whose page is open can be copied: there is a calendar for the copy, and it is nobody's birthday. */
    val canCopyOpened: Boolean get() = opened?.let { (if (it.task != null) taskCalendars else writable).isNotEmpty() && it.id?.let(JoinedCalendars::person) == null } == true

    /**
     * Opens the editor on a new event that is as the one whose page is open, for the day to be
     * changed. A public holiday goes into one's own calendar; a repeat this app cannot show is left out.
     */
    fun copyOpened() {
        val event = opened ?: return
        val calendar = if (canEditOpened) event.calendar else usual(if (event.task != null) EventKind.Task else EventKind.Event)
        edit(event.copy(id = null, calendar = calendar, occurrence = null, otherRule = null, task = event.task?.copy(done = null)), openedRing)
    }

    /** Whether the event whose page is open can be changed. */
    val canEditOpened: Boolean get() = opened?.let { calendar(it.calendar)?.writable } == true

    /** Whether the event whose page is open can get an alarm there: one that cannot be changed has no editor to set it in. */
    val canRingOpened: Boolean get() = platform.canRing && opened != null && !canEditOpened

    /** Lets the event whose page is open ring [minutes] before its start, or not at all. The calendar it is in never hears of it. */
    fun ringOpened(minutes: Int?) {
        val id = opened?.id ?: return
        rings.set(id, minutes)
        openedRing = minutes
        launch {
            if (minutes != null) allowNotifications()
            planRings()
        }
    }

    private fun edit(draft: EventDraft, ring: Int?) {
        editor?.release()
        editor = EventEditorModel(draft, ring, this)
        if (nav.top != CalendarScreen.Edit) nav.push(CalendarScreen.Edit)
    }

    /** Leaves the editor without saving. */
    fun closeEditor() {
        // The model stays: its screen still slides out.
        if (nav.top == CalendarScreen.Edit) nav.pop()
    }

    /**
     * Writes [draft] for the times [scope] names, with an alarm [ring] minutes before; answers
     * whether it was written. The editor calls it, and closes.
     */
    internal suspend fun save(draft: EventDraft, ring: Int?, scope: EditScope): Boolean {
        if (draft.notify.isNotEmpty() && (notifies || platform.canNotify && calendar(draft.calendar)?.own == true)) allowNotifications()
        if (ring != null) allowNotifications()
        val calendar = draft.calendar.ifEmpty {
            // A phone without an account has no calendar that holds tasks before the first one.
            if (draft.task == null) return false
            source.saveCalendar(null, "Tasks", TASKS_COLOR)?.also { settings[MADE] = it } ?: return false
        }
        val id = source.save(draft.copy(calendar = calendar), scope) ?: return false
        rings.set(id, ring)
        settings[if (draft.task != null) TASKS else CALENDAR] = calendar
        // The page below shows what was saved: another event when only some of the times changed.
        val whole = draft.id != null && id == draft.id
        val screen = CalendarScreen.Event(id, draft.start)
        closeEditor()
        if (nav.top is CalendarScreen.Event) {
            nav.replace(screen)
            if (!whole) opened = null
        }
        if (draft.task?.dated != false) show(WallTime.day(draft.start))
        load()
        return true
    }

    /** [event] whole, as it is kept, or `null` when it is gone. */
    internal suspend fun draftOf(event: CalendarEvent): EventDraft? = source.draft(event.id, event.start)

    /**
     * Moves [draft] to the time from [start] to [end], for the times [scope] names, and says so
     * with a way back. Returns once the calendar shows it.
     */
    internal suspend fun move(draft: EventDraft, start: Long, end: Long, scope: EditScope) {
        val id = source.save(EventEditorModel.moved(draft, start, end), scope)
        if (id == null) {
            problem = "The event could not be moved. The calendar may not be written to."
            return
        }
        // The rest of a series is an event of its own, and rings as it did.
        val ring = draft.id?.let(rings::of)
        if (id != draft.id && ring != null) rings.set(id, ring)
        val what = CalendarEvent(id, draft.calendar, draft.title, start, end, draft.allDay, color = draft.color)
        val day = CalendarText.medium(what.firstDay, thisYear)
        say(
            when {
                start == draft.start -> "Ends at ${CalendarWords.time(WallTime.ofDay(end), is24Hour)} now."
                draft.allDay -> "Moved to $day."
                else -> "Moved to $day, ${CalendarWords.time(WallTime.ofDay(start), is24Hour)}."
            },
        ) {
            launch {
                val now = source.draft(id, start)
                if (now != null) {
                    // All of a series gets its own repeat back; of a part only the times are known.
                    val back = if (scope == EditScope.All) draft.copy(id = id, occurrence = now.occurrence) else EventEditorModel.moved(now, draft.start, draft.end)
                    source.save(back, if (scope == EditScope.One && now.repeats) EditScope.One else EditScope.All)
                }
                load()
            }
        }
        reading().join()
    }

    /**
     * Ticks [task] off, or takes its tick back, and says so with a way back. One that repeats is
     * due again instead.
     */
    fun tick(task: CalendarEvent) = tick(task.id, !task.isDone)

    /** Ticks off the task whose page is open, or takes its tick back. */
    fun tickOpened() {
        val task = opened ?: return
        tick(task.id ?: return, task.task?.done == null)
    }

    /** Ticks off the task that a notification reminded of ([CalendarNotes.done]): the button on it was pressed. */
    fun doneLink(link: String) {
        launch { if (CalendarNotes.done(source, link)) load() }
    }

    private fun tick(id: String, done: Boolean) {
        val reminded = allTasks.firstOrNull { it.id == id }
        launch {
            val ticked = source.tick(id, done)
            if (ticked == null) {
                problem = "The task could not be saved."
                return@launch
            }
            if (done) {
                if (reminded != null) Kpui.notifications.cancel(CalendarNotes.id(reminded))
                say(ticked.next?.let { "Done. Due again on ${CalendarText.medium(WallTime.day(it), thisYear)}." } ?: "Done.") {
                    launch {
                        ticked.undo()
                        load()
                    }
                }
            } else {
                problem = null
            }
            load()
        }
    }

    // -----------------------------------------------------------------------------------------
    // Calendar files
    // -----------------------------------------------------------------------------------------

    /** The file whose events are to be added, while its screen is open. */
    var importing: CalendarImport? by state(null)
        private set

    /** Asks for a calendar file and opens it. */
    fun pickFile() {
        launch {
            val file = asker.ask(PickFilesRequest(listOf(CalendarFile.TYPE))).files.firstOrNull() ?: return@launch
            if ((file.size ?: 0L) > CalendarFile.MOST_BYTES) problem = "${file.name} is too large for a calendar." else importFile(file.name, file::read)
        }
    }

    /** Opens the calendar file [name], which [read] reads, as another app hands it on or the user chose it: only the user adds what is in it. */
    fun importFile(name: String, read: suspend () -> ByteArray) = whenLoaded {
        launch {
            val events = try {
                val bytes = read()
                withContext(Dispatchers.Default) { CalendarFile.read(CalendarFile.text(bytes), time.zone) }
            } catch (e: IOException) {
                problem = "$name could not be read."
                return@launch
            }
            if (events.isNullOrEmpty()) {
                problem = if (events == null) "$name is not a calendar file." else "There are no events in $name."
                return@launch
            }
            importing?.release()
            importing = CalendarImport(name, events, usual())
            if (nav.top != CalendarScreen.Import) nav.push(CalendarScreen.Import)
            lookThere()
        }
    }

    /** Chooses the calendar [id] for the events of the file. */
    fun importTo(id: String) {
        importing?.calendar = id
        lookThere()
    }

    // Which of the file's events are in the calendar already: the same words at the same time.
    private fun lookThere() {
        val file = importing ?: return
        val calendar = file.calendar
        file.there = null
        launch {
            val from = file.events.minOf { WallTime.day(it.event.start) }
            val to = file.events.maxOf { WallTime.day(it.event.start) }
            val known = source.events(from, to).filter { it.calendar == calendar }.mapTo(HashSet()) { Triple(it.title, it.start, it.end) }
            if (file.calendar == calendar) file.there = file.events.filterTo(HashSet()) { Triple(it.event.title, it.event.start, it.event.end) in known }
        }
    }

    /** Writes the events of the file that are not there yet into the calendar chosen, and shows the first. */
    fun importAll() {
        val file = importing ?: return
        val new = file.new
        if (new.isEmpty() || file.adding) return
        file.adding = true
        launch {
            if (new.any { it.event.notify.isNotEmpty() } && (notifies || platform.canNotify && calendar(file.calendar)?.own == true)) allowNotifications()
            val added = new.count { source.add(it, file.calendar) != null }
            file.adding = false
            if (added == 0) {
                problem = "The events could not be saved."
                return@launch
            }
            settings[CALENDAR] = file.calendar
            val of = if (new.size == 1) "The event was" else if (added < new.size) "$added of ${new.size} events were" else "$added events were"
            val done = "$of added to ${calendar(file.calendar)?.name}."
            if (added == new.size) say(done) else problem = done
            // A timetable began long ago: what comes next is what one looks for.
            val first = new.map { WallTime.day(it.event.start) }.let { days -> days.filter { it >= today }.minOrNull() ?: days.max() }
            // The model stays: its screen still slides out.
            showDay(first)
            load()
        }
    }

    /**
     * Hands the event whose page is open to another app as a calendar file, which every calendar
     * reads: the time that is open, or with [EditScope.All] the whole series.
     */
    fun shareOpened(scope: EditScope) {
        val draft = opened ?: return
        val id = draft.id ?: return
        launch {
            val text = source.file(id, draft.occurrence ?: draft.start, scope)
            if (text == null) {
                problem = "The event could not be shared."
                return@launch
            }
            asker.ask(ShareFilesRequest(listOf(SharedFile(CalendarFile.fileName(draft.title), CalendarFile.TYPE, text.encodeToByteArray())), draft.title.ifBlank { null }))
        }
    }

    // Android 13 shows no notification before the user allows them, and an alarm rings with one.
    private suspend fun allowNotifications() {
        val needed = Kpui.notifications.permissions
        if (needed.isNotEmpty()) asker.ask(PermissionRequest(needed))
    }

    /** Deletes the event whose page is open, for the times [scope] names. */
    fun deleteOpened(scope: EditScope) {
        val draft = opened ?: return
        val id = draft.id ?: return
        launch {
            if (!source.delete(id, draft.occurrence ?: draft.start, scope)) {
                problem = "The event could not be deleted."
                return@launch
            }
            if (scope == EditScope.All) rings.set(id, null)
            if (nav.top is CalendarScreen.Event) nav.pop()
            load()
        }
    }

    /** What went wrong, or what came of adding a file, in words, until it was read. */
    var problem: String?
        get() = said
        set(value) {
            said = value
            undo = null
        }

    private var said: String? by state(null)

    /** What takes back what [problem] tells of, where that can be. */
    var undo: (() -> Unit)? by state(null)
        private set

    // Good news goes by itself.
    private fun say(done: String, undo: (() -> Unit)? = null) {
        problem = done
        this.undo = undo
        launch {
            delay(5_000L)
            if (problem == done && this@CalendarModel.undo === undo) problem = null
        }
    }

    /** Hands the clock what is to ring next. */
    private fun planRings() {
        if (!platform.canRing || !reads) return
        launch { platform.ring(rings.plan(source, now)) }
    }

    // -----------------------------------------------------------------------------------------
    // Notifications
    // -----------------------------------------------------------------------------------------

    private var notifiesHere: Boolean? by state(settings.boolean(NOTIFIES))

    /**
     * Whether this app shows the notifications of events. Until the user decides, only when
     * no other calendar app does, since every one of them reminds of the same events.
     */
    var notifies: Boolean
        get() = (platform.canNotify || platform.reminds) && (notifiesHere ?: (platform.otherReminder == null))
        set(on) {
            notifiesHere = on
            settings[NOTIFIES] = on
            if (on) launch { allowNotifications() }
        }

    // -----------------------------------------------------------------------------------------
    // Searching
    // -----------------------------------------------------------------------------------------

    /** What the search field holds. */
    var query: String
        get() = queryState
        set(value) {
            queryState = value
            found()
        }

    private var queryState: String by state("")

    // The events the search looks through: a year back and two ahead, loaded when it opens.
    private var searchable: List<CalendarEvent>? = null

    /**
     * What the search finds, what comes first and then what was, the latest first; of an event
     * that repeats only the next time, or the last.
     */
    var hits: List<CalendarEvent> by state(emptyList())
        private set

    fun openSearch() {
        query = ""
        nav.push(CalendarScreen.Search)
        loadSearch()
    }

    private fun loadSearch() {
        if (!reads) return
        launch {
            // A task without a day is on none of them.
            searchable = source.events(today - YEAR, today + 2 * YEAR) + source.tasks().filter { it.task?.dated == false }
            found()
        }
    }

    private fun found() {
        val words = query.lowercase().split(' ').filter { it.isNotBlank() }
        val events = searchable
        if (words.isEmpty() || events == null) {
            hits = emptyList()
            return
        }
        val visible = calendars.filter(::shows).mapTo(HashSet()) { it.id }
        val matching = events.filter { event ->
            event.calendar in visible && words.all { it in event.title.lowercase() || it in event.location.lowercase() }
        }
        val coming = matching.filter { it.lastDay >= today }.sortedWith(order).distinctBy { it.id }
        val ids = coming.mapTo(HashSet()) { it.id }
        val (some, never) = matching.filter { it.lastDay < today && it.id !in ids }.partition { it.task?.dated != false }
        hits = coming + never.sortedWith(compareBy({ it.isDone }, { it.title })) + some.sortedByDescending { it.start }.distinctBy { it.id }
    }

    companion object {
        private const val PAGE = "page"
        private const val MONTH_LARGE = "month-large"
        /** The setting with the calendars the user switched on and off, `+` or `-` and the id in each line. */
        const val SWITCHED = "calendars"
        private const val CALENDAR = "calendar"
        // The calendar of the last task, and the one that was made for the first.
        private const val TASKS = "task-calendar"
        private const val MADE = "task-calendar-made"
        private const val TASKS_COLOR = 0x8E44AD
        /** The setting of [CalendarModel.notifies]. */
        const val NOTIFIES = "notifies"
        private const val NOTICE_HIDDEN = "without-phone"
        private const val YEAR = 366L
        private const val QUARTER = 900_000L

        // Whole days first, then by time; what goes on longer before what ends sooner.
        private val order: Comparator<CalendarEvent> =
            compareBy({ if (it.allDay) 0 else 1 }, { it.start }, { -it.end }, { it.title })

        /** Those of [calendars] whose events show, by what the user switched in the app's [settings]. */
        fun shown(settings: SettingsStore, calendars: List<CalendarInfo>): List<CalendarInfo> {
            val switched = settings.lines(SWITCHED).toSet()
            return calendars.filter { shows(it, switched) }
        }

        private fun shows(calendar: CalendarInfo, switched: Set<String>): Boolean = when {
            "+${calendar.id}" in switched -> true
            "-${calendar.id}" in switched -> false
            else -> calendar.shown
        }
    }
}
