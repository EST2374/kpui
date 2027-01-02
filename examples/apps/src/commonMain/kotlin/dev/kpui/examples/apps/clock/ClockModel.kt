package dev.kpui.examples.apps.clock

import dev.kpui.examples.apps.clockText
import dev.kpui.examples.apps.formatDuration
import dev.kpui.Entity
import dev.kpui.Notification
import dev.kpui.NotificationAction
import dev.kpui.NotificationChannel
import dev.kpui.NotificationHost
import dev.kpui.NotificationImportance
import dev.kpui.NotificationResponse
import dev.kpui.NotificationStyle
import dev.kpui.RecordedNotifications
import dev.kpui.SettingsStore
import dev.kpui.Nav
import dev.kpui.StateSaver
import dev.kpui.examples.apps.Said
import dev.kpui.examples.platform.name
import kotlinx.coroutines.Job
import dev.kpui.examples.platform.Zone
import dev.kpui.examples.platform.systemClock
import dev.kpui.examples.platform.utcZone
import dev.kpui.examples.platform.zoneNames
import kotlinx.coroutines.delay

/** The clock app's pages, as the bar at its bottom switches them. */
enum class ClockTab { Alarms, World, Stopwatch, Timer }

/** The ways to set an alarm's time: a hand on a clock's dial, or a wheel each for the hours and the minutes. */
enum class TimeInput(val title: String) {
    Dial("Dial"),
    Wheels("Wheels"),
}

/** The screens over a page: an alarm being edited, or the list of cities to add one from. */
sealed class ClockScreen {
    /** The four pages and their bar. */
    data object Pages : ClockScreen()

    /** The alarm in [ClockModel.draft], new or one of the list. */
    data object EditAlarm : ClockScreen()

    /** The cities of the world, to add one to the world clock. */
    data object AddCity : ClockScreen()
}

/** What rings: an alarm, or the timer that ran out. */
sealed class Ringing {
    /** [alarm] rings, as it was when it began. */
    data class AlarmRings(val alarm: Alarm) : Ringing()

    /** The timer ran out at [at]. */
    data class TimerEnds(val at: Long) : Ringing()
}

/** The phone's time: now, the time zone it is in, and whether it shows 24 hours. */
interface ClockTime {
    /** Milliseconds since 1970 (UTC). */
    fun now(): Long

    /** The zone the phone's clock shows. */
    val zone: Zone

    /** Whether times read "19:02" rather than "7:02 PM". */
    val is24Hour: Boolean
}

/** A [ClockTime] that stands where it is put: the tests and the desktop's pictures. */
class SetClockTime(
    var millis: Long,
    override val zone: Zone = utcZone,
    override val is24Hour: Boolean = true,
) : ClockTime {
    override fun now(): Long = millis
}

/**
 * What only the platform can do for the clock: wake the app at a moment however deep the
 * phone sleeps, and ring. Android sets an alarm clock in `AlarmManager` (shown in the status bar),
 * plays the alarm's sound on the alarm stream and vibrates.
 */
interface ClockPlatform {
    /**
     * Wakes the app at [at] (milliseconds since 1970), when it calls [ClockModel.fire], and
     * shows it as the next alarm in the status bar; it replaces the wake set before. `null`
     * cancels it. A moment that has passed wakes the app at once.
     */
    fun wakeForAlarm(at: Long?)

    /** Wakes the app at [at] for the end of the timer, which it hands to [ClockModel.fire]; `null` cancels it. */
    fun wakeForTimer(at: Long?)

    /**
     * Starts the sound [sound] (as [Alarm.sound] names it) and, with [vibrate], vibration, until
     * [silence]. What rang before, a timer an alarm takes over from, ends with it.
     */
    fun ring(sound: String?, vibrate: Boolean)

    /** Stops what [ring] started. */
    fun silence()

    /** The name of [sound] for the alarm editor: "Default", a ringtone's title, "Silent". */
    fun soundName(sound: String?): String = when (sound) {
        null -> "Default"
        Alarm.SILENT -> "Silent"
        else -> sound.substringAfterLast('/')
    }

    /** Lets the user choose a sound for an alarm, starting from [current]; calls [picked] with the choice. */
    fun pickSound(current: String?, picked: (String?) -> Unit) {}
}

/** A [ClockPlatform] that does nothing but remember: the tests and the desktop. */
class RecordedClockPlatform : ClockPlatform {
    /** The last wake for an alarm, `null` when none is set. */
    var alarmAt: Long? = null
        private set

    /** The last wake for the timer, `null` when none is set. */
    var timerAt: Long? = null
        private set

    /** The sound that rings, `null` when nothing does; "default" stands for the phone's alarm sound. */
    var ringing: String? = null
        private set

    override fun wakeForAlarm(at: Long?) { alarmAt = at }
    override fun wakeForTimer(at: Long?) { timerAt = at }
    override fun ring(sound: String?, vibrate: Boolean) { ringing = sound ?: "default" }
    override fun silence() { ringing = null }
}

/**
 * The clock app of APPS-ROADMAP.md (W1): alarms that repeat on weekdays and keep to the
 * clock across summer time, snooze and dismiss, a timer and a stopwatch that go on while the
 * app is gone, and the time in other cities.
 *
 * Everything that must outlast the process is in [settings]: the alarms, the timer's end and
 * the stopwatch's start are moments, not counts, so a timer that ran while Android ended the
 * app is right when it comes back. The platform wakes the app for the next alarm and the
 * timer's end ([ClockPlatform]); [fire] then finds what is due. While the app is not on screen
 * ([visible]), a running timer or stopwatch shows as a notification whose time the system
 * counts, so nothing has to run for it.
 */
class ClockModel(
    private val settings: SettingsStore = SettingsStore.inMemory(),
    val time: ClockTime = SetClockTime(systemClock.now()),
    private val platform: ClockPlatform = RecordedClockPlatform(),
    private val notifications: NotificationHost = RecordedNotifications(),
) : Entity() {
    /**
     * The moment the screen shows, moved on by [tick]: every second while the page counts
     * seconds, otherwise once the minutes on it change ([restartTicking]).
     */
    var now: Long by state(time.now())
        private set

    /** The page on screen. */
    var tab: ClockTab
        get() = tabState
        set(value) {
            tabState = value
            settings[TAB] = value.name
            // The page before may have shown minutes only.
            tick()
            restartTicking()
        }

    private var tabState: ClockTab by state(ClockTab.entries.firstOrNull { it.name == settings[TAB] } ?: ClockTab.Alarms)

    /** How an alarm's time is set, on a dial or on wheels: the way the user chose last. */
    var timeInput: TimeInput
        get() = timeInputState
        set(value) {
            timeInputState = value
            settings[TIME_INPUT] = value.name
        }

    private var timeInputState: TimeInput by state(TimeInput.entries.firstOrNull { it.name == settings[TIME_INPUT] } ?: TimeInput.Dial)

    /** The screens: the pages, and an editor or a list over them. */
    val nav = Nav<ClockScreen>(ClockScreen.Pages)

    /**
     * Keeps the screens across Android dropping the activity (`KpuiView.keepState`); the page
     * is kept in the settings already. An alarm being edited does not come back, since its
     * changes lived only here. A model that outlived the activity (the process stayed) keeps
     * its own screens, the editor among them.
     */
    fun stateSaver(): StateSaver = nav.saver(
        encode = { screen ->
            when (screen) {
                ClockScreen.Pages -> "pages"
                ClockScreen.EditAlarm -> null
                ClockScreen.AddCity -> "city"
            }
        },
        decode = { text ->
            when (text) {
                "pages" -> ClockScreen.Pages
                "city" -> ClockScreen.AddCity
                else -> null
            }
        },
        restore = { screens -> if (!nav.canPop) nav.reset(screens) },
    )

    // -----------------------------------------------------------------------------------------
    // Alarms
    // -----------------------------------------------------------------------------------------

    /** The alarms, by their time of day. */
    var alarms: List<Alarm> by state(sorted(settings.lines(ALARMS).mapNotNull { Alarm.read(it) }))
        private set

    /** The alarm being edited, or `null`. */
    var draft: Alarm? by state(null)
        private set

    /** Whether [draft] is a new alarm, not yet in the list. */
    var draftIsNew: Boolean by state(false)
        private set

    // Up to when the alarms were looked through for one that did not ring, and the zone the phone was in then: what
    // fell due after it, while the phone was off, is missed. 0 before the first look, when nothing is known of the
    // time before.
    private var looked = 0L
    private var lookedZone = ""

    // The draft as the editor opened on it.
    private var draftBefore: Alarm? = null

    /** Whether something in the [draft] was changed since the editor opened: closing it would lose that. */
    val draftChanged: Boolean get() = draft != null && draft != draftBefore

    /** What rings now, or `null`. */
    var ringing: Ringing? by state(null)
        private set

    /** The next alarm that rings and when, or `null` when none is on. */
    val nextAlarm: Pair<Alarm, Long>?
        get() = alarms.mapNotNull { alarm -> alarm.next(now, time.zone)?.let { alarm to it } }.minByOrNull { it.second }

    /** Opens the editor on a new alarm, at the next full hour. */
    fun newAlarm() {
        val next = (hourOf(now) + 1) % 24
        draft = Alarm(id = (alarms.maxOfOrNull { it.id } ?: 0) + 1, hour = next, minute = 0)
        draftBefore = draft
        draftIsNew = true
        nav.push(ClockScreen.EditAlarm)
    }

    /** Opens the editor on [alarm]. */
    fun edit(alarm: Alarm) {
        draft = alarm
        draftBefore = alarm
        draftIsNew = false
        nav.push(ClockScreen.EditAlarm)
    }

    /** Changes the [draft] with [change]. */
    fun changeDraft(change: (Alarm) -> Alarm) {
        draft = draft?.let(change)
    }

    /** Lets the user pick the [draft]'s sound. */
    fun pickSound() {
        val current = draft ?: return
        platform.pickSound(current.sound) { picked -> changeDraft { it.copy(sound = picked) } }
    }

    /** The name of the [draft]'s sound. */
    fun soundName(sound: String?): String = platform.soundName(sound)

    /** Saves the [draft] into the list, turned on, and closes the editor. */
    fun saveDraft() {
        tick()
        val saved = draft?.copy(on = true, snoozedUntil = 0L, rungAt = now) ?: return
        alarms = sorted(alarms.filter { it.id != saved.id } + saved)
        closeEditor()
        store()
    }

    /**
     * Takes over the alarms the calendar asks for, in place of those it asked for before: one
     * that is still wanted keeps what the user did with it (turned off, snoozed), one that is
     * not goes. An alarm whose time has passed is not taken again.
     */
    fun setLinked(wanted: List<LinkedAlarm>) {
        tick()
        // Before those whose time has passed go: one that did not ring is said to be missed.
        if (noteMissed()) store()
        val before = alarms.filter { it.link.isNotEmpty() }.associateBy { it.link }
        var id = alarms.maxOfOrNull { it.id } ?: 0
        val now = wanted.distinctBy { it.link }.mapNotNull { ask ->
            val old = before[ask.link]?.takeIf { it.date == ask.date && it.hour == ask.hour && it.minute == ask.minute }
            old?.copy(label = ask.label) ?: Alarm(++id, ask.hour, ask.minute, label = ask.label, date = ask.date, link = ask.link)
                .takeIf { it.next(this.now, time.zone) != null }
        }
        // One that rings or is snoozed stays until the user has seen to it, whatever became of its
        // event; and one that is due this moment, which the calendar counts as past already.
        val busy = before.values.filter { old ->
            now.none { it.id == old.id } && (dueAt(old) != null || old.snoozedUntil > this.now || (ringing as? Ringing.AlarmRings)?.alarm?.id == old.id)
        }
        val all = sorted(alarms.filter { it.link.isEmpty() } + now + busy)
        if (all == alarms) return
        alarms = all
        store()
    }

    /** The clock's own alarms, without the calendar's. */
    val ownAlarms: List<Alarm> get() = alarms.filter { it.link.isEmpty() }

    /** The calendar's alarms that are still to come, the next one first, and one for each event. */
    val linkedAlarms: List<Alarm>
        get() = alarms.filter { it.link.isNotEmpty() && (it.snoozedUntil > now || Alarm.moment(it.date!!, it.hour, it.minute, time.zone) > now) }
            .sortedWith(compareBy({ it.date }, { it.hour }, { it.minute }))
            .distinctBy { it.link.substringBefore('@') }

    /** Shows the event an alarm of the calendar rings for, by its [Alarm.link]; the host sets it where it has a calendar. */
    var openLinked: ((String) -> Unit)? = null

    /** Takes the [draft] out of the list, if it was in it, and closes the editor. */
    fun deleteDraft() {
        val gone = draft ?: return
        alarms = alarms.filter { it.id != gone.id }
        notifications.cancel(snoozedId(gone.id))
        closeEditor()
        store()
    }

    /**
     * Shows the page of [tab], over whatever was open: another app's `SHOW_ALARMS` or
     * `SHOW_TIMERS`, the launcher's tap on the time. An alarm somebody was setting stays open
     * over it: they went to the home screen and came back, and did not give it up.
     */
    fun show(tab: ClockTab) {
        if (draftChanged) {
            this.tab = tab
            return
        }
        draft = null
        cityQuery = ""
        nav.reset(listOf(ClockScreen.Pages))
        this.tab = tab
    }

    /** Closes the editor without saving. */
    fun closeEditor() {
        if (nav.top == ClockScreen.EditAlarm) nav.pop()
        draft = null
    }

    /** Turns [alarm] on or off; off also ends a snooze. */
    fun setOn(alarm: Alarm, on: Boolean) {
        tick()
        replace(alarm.copy(on = on, snoozedUntil = 0L, rungAt = if (on) now else alarm.rungAt))
        if (!on) notifications.cancel(snoozedId(alarm.id))
        store()
    }

    /**
     * An alarm another app asked for (`AlarmClock.ACTION_SET_ALARM`): [days] as [Alarm.days].
     * With [skipUi] it is saved at once, otherwise the editor opens on it. An alarm at the
     * same time on the same days is turned on instead of made twice.
     */
    fun requestAlarm(hour: Int, minute: Int, days: Int = 0, label: String = "", vibrate: Boolean = true, skipUi: Boolean = false) {
        tab = ClockTab.Alarms
        val same = ownAlarms.firstOrNull { it.hour == hour && it.minute == minute && it.days == days && it.label == label }
        if (same != null && skipUi) {
            setOn(same, true)
            return
        }
        tick()
        val alarm = same ?: Alarm((alarms.maxOfOrNull { it.id } ?: 0) + 1, hour, minute, days, label, vibrate = vibrate, rungAt = now)
        if (skipUi) {
            alarms = sorted(alarms + alarm)
            store()
        } else {
            draft = alarm
            draftBefore = alarm
            draftIsNew = same == null
            if (nav.top != ClockScreen.EditAlarm) nav.push(ClockScreen.EditAlarm)
        }
    }

    /**
     * The platform woke the app: rings the alarm or timer that is due. A wake comes a little
     * late at times, so an alarm counts as due for a few minutes after its time. Of several that
     * are due the first rings and the others wait their turn ([ring]): the next wake is for a time
     * still to come, so one left out here would not ring at all. One that is overdue for longer
     * is missed.
     */
    fun fire() {
        tick()
        noteMissed()
        // The alarms first: one that rings keeps the screen when the timer ends in the same moment.
        val due = alarms.mapNotNull { alarm -> dueAt(alarm)?.let { alarm to it } }.sortedBy { it.second }
        for ((alarm, at) in due) ring(alarm, at)
        val timerEnd = timerEndsAt
        if (timerEnd != null && timerEnd <= now + EARLY) {
            timerEnded(timerEnd)
        }
        store()
    }

    /**
     * When [alarm] should ring now, or `null` when it is not due: its time has come, was not more
     * than [LATE] ago, and it did not ring for it.
     */
    private fun dueAt(alarm: Alarm): Long? =
        alarm.next(maxOf(now - LATE, handledUntil(alarm)), time.zone)?.takeIf { it <= now + EARLY }

    // Up to when the rings of [alarm] are dealt with. A moment well ahead was written before the clock was set back,
    // and says nothing about the time until then: believed, the alarm would stay silent all that while. One a little
    // ahead counts: the network sets the clock back by seconds, and what just rang must not ring again for it.
    private fun handledUntil(alarm: Alarm): Long = alarm.rungAt.takeIf { it <= now + LATE } ?: 0L

    /**
     * Says of every alarm that fell due while the phone was off, too long ago to ring now, that it
     * was missed, and ends it as if it had rung: one for once would otherwise ring a day late.
     * Whether there was one.
     */
    private fun noteMissed(): Boolean {
        val zone = time.zone.name
        var found = false
        // In another zone the same hours are other moments: an alarm for tomorrow at 7:00 would seem to have been
        // due this morning, before the phone came here.
        if (looked > 0L && zone == lookedZone) {
            for (alarm in alarms) {
                val at = missedAt(alarm) ?: continue
                // One that repeats and is due now rings, which says enough.
                if (alarm.repeats && dueAt(alarm) != null) continue
                end(alarm)
                notifications.cancel(snoozedId(alarm.id))
                postMissed(alarm, at)
                found = true
            }
        }
        // Never back: a phone that starts with a clock from years ago, before the network sets it, would have missed
        // every alarm since.
        looked = maxOf(looked, now - LATE)
        lookedZone = zone
        return found
    }

    /** The last time [alarm] should have rung since the alarms were [looked] through, or `null` when it missed none. */
    private fun missedAt(alarm: Alarm): Long? {
        var missed: Long? = null
        var at = alarm.next(maxOf(looked, handledUntil(alarm)), time.zone)
        while (at != null && at <= now - LATE) {
            missed = at
            at = if (alarm.repeats) alarm.next(at, time.zone) else null
        }
        return missed
    }

    /** Snoozes the ringing alarm for [SNOOZE_MINUTES], or stops the ringing timer. */
    fun snooze() {
        tick()
        when (val what = ringing) {
            is Ringing.AlarmRings -> {
                val until = now + SNOOZE_MINUTES * 60_000L
                val alarm = alarms.firstOrNull { it.id == what.alarm.id } ?: what.alarm
                replace(alarm.copy(on = true, snoozedUntil = until))
                stopRinging()
                notifications.post(snoozedNotification(alarm, until))
                store()
            }
            is Ringing.TimerEnds -> dismiss()
            null -> {}
        }
    }

    /** Dismisses what rings: an alarm that does not repeat turns off. */
    fun dismiss() {
        when (val what = ringing) {
            is Ringing.AlarmRings -> alarms.firstOrNull { it.id == what.alarm.id }?.let(::end)
            is Ringing.TimerEnds -> {
                timerEndsAt = null
                timerLeft = null
            }
            null -> {}
        }
        stopRinging()
        store()
    }

    // The ring of [alarm] is over: one for once turns off. The calendar's has done its work, and the calendar asks
    // for the next one.
    private fun end(alarm: Alarm) {
        if (alarm.link.isNotEmpty()) alarms = alarms - alarm else replace(alarm.copy(on = alarm.repeats, snoozedUntil = 0L))
    }

    /** Ends a snooze of [alarm] before it rings again, from the snooze's notification. */
    fun dismissSnooze(alarm: Alarm) {
        val current = alarms.firstOrNull { it.id == alarm.id } ?: return
        end(current)
        notifications.cancel(snoozedId(alarm.id))
        store()
    }

    /** Adds a minute to the timer that rings, and starts it again. */
    fun timerAddMinute() {
        if (ringing !is Ringing.TimerEnds) return
        tick()
        stopRinging()
        timerEndsAt = now + 60_000L
        timerLeft = null
        store()
    }

    /**
     * Rings for [ringing] too long unanswered: an alarm counts as missed and is shown so, a
     * timer stops. Called by the platform after [RING_MINUTES].
     */
    fun ringTimedOut() {
        val what = ringing as? Ringing.AlarmRings
        dismiss()
        if (what != null) postMissed(what.alarm)
    }

    /** Says that [alarm] was missed; [at] is when it should have rung, 0 for just now. */
    private fun postMissed(alarm: Alarm, at: Long = 0L) {
        notifications.post(Notification(
            id = missedId(alarm.id), channel = running, title = "Missed alarm",
            text = timeText(alarm.hour, alarm.minute) + alarm.label.let { if (it.isEmpty()) "" else " · $it" },
            target = TARGET_ALARMS, time = at,
        ))
    }

    private fun ring(alarm: Alarm, at: Long) {
        when (ringing) {
            // A second alarm while one rings waits its turn: it counts as rung and snoozed, and says so.
            is Ringing.AlarmRings -> {
                val until = now + SNOOZE_MINUTES * 60_000L
                replace(alarm.copy(on = true, snoozedUntil = until, rungAt = at))
                notifications.post(snoozedNotification(alarm, until))
                return
            }
            // A timer has been heard already: the alarm takes over, and the timer has ended. One that
            // another app started since then runs on.
            is Ringing.TimerEnds -> if (timerLeft == 0L) timerLeft = null
            null -> {}
        }
        ringing = Ringing.AlarmRings(alarm)
        replace(alarm.copy(snoozedUntil = 0L, rungAt = at))
        notifications.cancel(snoozedId(alarm.id))
        platform.ring(alarm.sound, alarm.vibrate)
        ringingNotification()?.let(notifications::post)
    }

    private fun timerEnded(at: Long) {
        timerEndsAt = null
        timerLeft = 0L
        if (ringing is Ringing.AlarmRings) {
            // The alarm keeps the screen; the timer shows as ended on its page.
            timerLeft = null
            return
        }
        ringing = Ringing.TimerEnds(at)
        platform.ring(null, true)
        ringingNotification()?.let(notifications::post)
    }

    private fun stopRinging() {
        if (ringing == null) return
        ringing = null
        platform.silence()
        notifications.cancel(RING_ID)
    }

    private fun replace(alarm: Alarm) {
        alarms = sorted(alarms.map { if (it.id == alarm.id) alarm else it })
    }

    // -----------------------------------------------------------------------------------------
    // Timer
    // -----------------------------------------------------------------------------------------

    /** The timer's length as typed, up to six digits read as hours, minutes and seconds ("130" is 1:30). */
    // What is saved may be anything, after a restored backup or another version of the app: a length that is none
    // failed every time the timer's page was drawn, so the clock did not open again.
    var timerDigits: String by state(settings[TIMER_DIGITS]?.takeIf { saved -> saved.length <= 6 && saved.all { it in '0'..'9' } } ?: "")
        private set

    /** When the running timer ends, or `null` when it does not run. */
    var timerEndsAt: Long? by state(null)
        private set

    /** What is left of the paused timer, or `null` when it is not paused. */
    var timerLeft: Long? by state(null)
        private set

    /** The length [timerDigits] give, in milliseconds. */
    val timerLength: Long get() = digitsToMillis(timerDigits)

    /** Whether the timer runs or is paused: its page shows the time left instead of the keys. */
    val timerSet: Boolean get() = timerEndsAt != null || timerLeft != null

    /** What is left of the timer, in milliseconds. */
    val timerRemaining: Long get() = timerEndsAt?.let { (it - now).coerceAtLeast(0L) } ?: timerLeft ?: timerLength

    /** Types [digit] into the timer's length; "⌫" takes the last one away. */
    fun timerKey(digit: String) {
        timerDigits = when {
            digit == "⌫" -> timerDigits.dropLast(1)
            timerDigits.length >= 6 -> timerDigits
            timerDigits.isEmpty() && digit.all { it == '0' } -> timerDigits
            else -> (timerDigits + digit).take(6)
        }
        settings[TIMER_DIGITS] = timerDigits.ifEmpty { null }
    }

    /** Starts the timer for [timerLength], or goes on with a paused one. */
    fun timerStart() {
        tick()
        val left = timerLeft
        val length = left ?: timerLength
        if (length <= 0L) return
        timerEndsAt = now + length
        timerLeft = null
        store()
    }

    /**
     * Sets the timer to [seconds] and starts it: another app's `AlarmClock.ACTION_SET_TIMER`.
     * Without a length it opens the timer's page.
     */
    fun requestTimer(seconds: Int?) {
        tab = ClockTab.Timer
        if (seconds == null || seconds <= 0) return
        timerDigits = secondsToDigits(seconds)
        settings[TIMER_DIGITS] = timerDigits
        timerEndsAt = null
        timerLeft = null
        timerStart()
    }

    /** Pauses the running timer. */
    fun timerPause() {
        tick()
        val end = timerEndsAt ?: return
        timerLeft = (end - now).coerceAtLeast(0L)
        timerEndsAt = null
        store()
    }

    /** Stops the timer; the length stays typed. */
    fun timerCancel() {
        timerEndsAt = null
        timerLeft = null
        store()
    }

    // -----------------------------------------------------------------------------------------
    // Stopwatch
    // -----------------------------------------------------------------------------------------

    /** The time counted before the stopwatch last started, in milliseconds. */
    var stopwatchBase: Long by state(0L)
        private set

    /** When the stopwatch last started, or 0 while it stands. */
    var stopwatchStarted: Long by state(0L)
        private set

    /** The laps' end times, counted from the start, the first lap first. */
    var laps: List<Long> by state(emptyList())
        private set

    /** Whether the stopwatch runs. */
    val stopwatchRuns: Boolean get() = stopwatchStarted > 0L

    /** The time on the stopwatch, in milliseconds. */
    val stopwatchTime: Long get() = stopwatchBase + if (stopwatchRuns) (now - stopwatchStarted).coerceAtLeast(0L) else 0L

    /** Starts or stops the stopwatch. */
    fun stopwatchToggle() {
        tick()
        if (stopwatchRuns) {
            stopwatchBase = stopwatchTime
            stopwatchStarted = 0L
        } else {
            stopwatchStarted = now
        }
        store()
    }

    /** Takes a lap while it runs. */
    fun lap() {
        tick()
        if (!stopwatchRuns) return
        laps = laps + stopwatchTime
        store()
    }

    /** Sets the stopwatch back to nothing, with its laps. */
    fun stopwatchReset() {
        stopwatchBase = 0L
        stopwatchStarted = 0L
        laps = emptyList()
        store()
    }

    // -----------------------------------------------------------------------------------------
    // World clock
    // -----------------------------------------------------------------------------------------

    /** The cities of the world clock, as time zone ids ("Asia/Tokyo"). */
    var cities: List<String> by state(zoneNames.toSet().let { known -> settings.lines(CITIES).filter { it in known } })
        private set

    /** What is typed into the city search. */
    var cityQuery: String by state("")

    /** The cities the search finds, not yet on the world clock, by name. */
    val foundCities: List<String>
        get() {
            val query = cityQuery.trim()
            return allCities.filter { it !in cities && (query.isEmpty() || cityName(it).contains(query, ignoreCase = true) || it.contains(query, ignoreCase = true)) }
        }

    /** Opens the list of cities. */
    fun openAddCity() {
        cityQuery = ""
        nav.push(ClockScreen.AddCity)
    }

    /** Adds [zone] to the world clock and closes the list. */
    fun addCity(zone: String) {
        if (zone !in cities) cities = cities + zone
        settings.setLines(CITIES, cities)
        if (nav.top == ClockScreen.AddCity) nav.pop()
    }

    /** What was just taken off the world clock, and the way back. */
    val said = Said()

    /** Takes [zone] off the world clock; [said] offers to put it back where it was. */
    fun removeCity(zone: String) {
        val at = cities.indexOf(zone)
        if (at < 0) return
        cities = cities - zone
        settings.setLines(CITIES, cities)
        said.tell("${cityName(zone)} removed") {
            if (zone !in cities) cities = cities.toMutableList().apply { add(at.coerceAtMost(size), zone) }
            settings.setLines(CITIES, cities)
        }
    }

    override fun release() {
        said.release()
        super.release()
    }

    // -----------------------------------------------------------------------------------------
    // Time, visibility and the platform
    // -----------------------------------------------------------------------------------------

    /** Whether the app is on screen; while it is not, a running timer or stopwatch is a notification. */
    var visible: Boolean = false
        private set

    private var ticking: Job? = null

    /** Moves [now] to the platform's time. */
    fun tick() {
        now = time.now()
    }

    /** The app came on screen: its clocks tick, and the notifications for timer and stopwatch go. */
    fun resume() {
        visible = true
        tick()
        restartTicking()
        showRunning()
    }

    /** The app left the screen. */
    fun pause() {
        visible = false
        ticking?.cancel()
        ticking = null
        showRunning()
    }

    /**
     * Sets the platform's wakes and the notifications to what the model holds: after a start, a reboot or a change
     * of the clock. An alarm that fell due meanwhile rings if that is a few minutes ago at most, through a wake that
     * comes at once ([store]), and is said to be missed otherwise.
     */
    fun refresh() {
        tick()
        // A ringing notification left by a process that ended while it rang.
        if (ringing == null) notifications.cancel(RING_ID)
        noteMissed()
        store()
    }

    /** The response to a notification of the clock's channels: a button, or a tap. */
    fun respond(response: NotificationResponse) {
        when (response.action) {
            SNOOZE -> snooze()
            DISMISS -> dismiss()
            ADD_MINUTE -> timerAddMinute()
            TIMER_PAUSE -> timerPause()
            TIMER_START -> timerStart()
            TIMER_CANCEL -> timerCancel()
            STOPWATCH_TOGGLE -> stopwatchToggle()
            STOPWATCH_LAP -> lap()
            STOPWATCH_RESET -> stopwatchReset()
            SNOOZE_DISMISS -> alarms.firstOrNull { snoozedId(it.id) == response.id }?.let(::dismissSnooze)
            null -> when (response.target) {
                TARGET_TIMER -> tab = ClockTab.Timer
                TARGET_STOPWATCH -> tab = ClockTab.Stopwatch
                TARGET_ALARMS -> tab = ClockTab.Alarms
            }
        }
    }

    // Looks at the time once a second, a frame's worth for the stopwatch's hundredths, but moves
    // [now] on, and has the screen drawn, only when something on it changes with that. Waiting
    // for the next minute instead would show the old time after a laptop woke up or its clock
    // was set.
    private fun restartTicking() {
        ticking?.cancel()
        ticking = null
        if (!visible) return
        ticking = launch {
            while (true) {
                val fast = tab == ClockTab.Stopwatch && stopwatchRuns
                delay(if (fast) FAST_TICK else 1000L - time.now().mod(1000L))
                if (countsSeconds || minutesChanged()) tick()
            }
        }
    }

    // Whether seconds run on the screen: the stopwatch's, the timer's, or how long ago it ended.
    private val countsSeconds: Boolean
        get() = when (ringing) {
            is Ringing.TimerEnds -> true
            is Ringing.AlarmRings -> false
            null -> tab == ClockTab.Stopwatch && stopwatchRuns || tab == ClockTab.Timer && timerEndsAt != null
        }

    // Whether the time of day reads differently than at [now], or the time until the next alarm:
    // a snoozed one rings at any second, not at a full minute.
    private fun minutesChanged(): Boolean {
        val at = time.now()
        if (at.floorDiv(MINUTE) != now.floorDiv(MINUTE)) return true
        val next = nextAlarm?.second ?: return false
        return minutesUntil(at, next) != minutesUntil(now, next)
    }

    /** Writes everything down and tells the platform and the notifications. */
    private fun store() {
        // The clock does not tick while the app is away (a locked phone, a notification's
        // button, another app's request): what is set from here starts at the real now.
        tick()
        settings.setLines(ALARMS, alarms.map { it.line() })
        settings[TIMER] = listOf(timerEndsAt ?: 0L, timerLeft ?: -1L).joinToString("\t")
        settings[STOPWATCH] = (listOf(stopwatchBase, stopwatchStarted) + laps).joinToString("\t")
        settings[LOOKED] = if (looked > 0L) "$looked\t$lookedZone" else null
        // An alarm that is due and did not ring yet wakes the app at once and rings in [fire], like any other. After a
        // phone's start Android lets no app play a sound from the start's own broadcast, but from an alarm's.
        platform.wakeForAlarm((alarms.mapNotNull(::dueAt) + listOfNotNull(nextAlarm?.second)).minOrNull())
        platform.wakeForTimer(timerEndsAt)
        if (ringing == null) restartTicking()
        showRunning()
    }

    private fun showRunning() {
        val timer = if (!visible && timerSet && ringing !is Ringing.TimerEnds) timerNotification() else null
        if (timer != null) notifications.post(timer) else notifications.cancel(TIMER_ID)
        val watch = if (!visible && (stopwatchRuns || stopwatchBase > 0L)) stopwatchNotification() else null
        if (watch != null) notifications.post(watch) else notifications.cancel(STOPWATCH_ID)
        for (alarm in alarms) {
            if (alarm.snoozedUntil <= now) notifications.cancel(snoozedId(alarm.id))
        }
    }

    init {
        settings[TIMER]?.split('\t')?.let { parts ->
            val end = parts.getOrNull(0)?.toLongOrNull() ?: 0L
            val left = parts.getOrNull(1)?.toLongOrNull() ?: -1L
            timerEndsAt = end.takeIf { it > 0L }
            timerLeft = left.takeIf { it >= 0L && end == 0L }
        }
        settings[LOOKED]?.split('\t')?.let { parts ->
            looked = parts[0].toLongOrNull() ?: 0L
            lookedZone = parts.getOrNull(1).orEmpty()
        }
        settings[STOPWATCH]?.split('\t')?.mapNotNull { it.toLongOrNull() }?.let { values ->
            stopwatchBase = values.getOrElse(0) { 0L }
            stopwatchStarted = values.getOrElse(1) { 0L }
            laps = values.drop(2)
        }
    }

    // -----------------------------------------------------------------------------------------
    // Notifications
    // -----------------------------------------------------------------------------------------

    /**
     * The notification of what rings, full screen, with its buttons; `null` when nothing rings.
     * The ringing sound's foreground service shows it as its own.
     */
    fun ringingNotification(): Notification? = when (val what = ringing) {
        is Ringing.TimerEnds -> Notification(
            id = RING_ID, channel = ringingChannel, title = "Time's up", text = "Timer · " + durationText(timerLength),
            target = TARGET_RING, actions = listOf(NotificationAction(ADD_MINUTE, "+1 min"), NotificationAction(DISMISS, "Stop")),
            ongoing = true, fullScreen = true, time = what.at,
        )
        is Ringing.AlarmRings -> Notification(
            id = RING_ID, channel = ringingChannel, title = what.alarm.label.ifEmpty { "Alarm" },
            text = timeText(what.alarm.hour, what.alarm.minute),
            target = TARGET_RING, actions = listOf(NotificationAction(SNOOZE, "Snooze"), NotificationAction(DISMISS, "Dismiss")),
            ongoing = true, fullScreen = true,
        )
        null -> null
    }

    private fun snoozedNotification(alarm: Alarm, until: Long) = Notification(
        id = snoozedId(alarm.id), channel = running, title = alarm.label.ifEmpty { "Alarm" } + " · snoozed",
        text = "Rings again at " + timeText(hourOf(until), minuteOf(until)),
        target = TARGET_ALARMS, actions = listOf(NotificationAction(SNOOZE_DISMISS, "Dismiss")), ongoing = true,
    )

    private fun timerNotification(): Notification {
        val end = timerEndsAt
        return if (end != null) {
            Notification(
                id = TIMER_ID, channel = running, title = "Timer", text = durationText(timerLength),
                target = TARGET_TIMER, style = NotificationStyle.Chronometer(end, countDown = true),
                actions = listOf(NotificationAction(TIMER_PAUSE, "Pause"), NotificationAction(TIMER_CANCEL, "Cancel")),
                ongoing = true, alertOnce = true,
            )
        } else {
            Notification(
                id = TIMER_ID, channel = running, title = "Timer paused", text = durationText(timerRemaining),
                target = TARGET_TIMER,
                actions = listOf(NotificationAction(TIMER_START, "Resume"), NotificationAction(TIMER_CANCEL, "Cancel")),
                ongoing = true, alertOnce = true,
            )
        }
    }

    private fun stopwatchNotification(): Notification = if (stopwatchRuns) {
        Notification(
            id = STOPWATCH_ID, channel = running, title = "Stopwatch",
            text = if (laps.isEmpty()) "" else "Lap ${laps.size + 1}",
            target = TARGET_STOPWATCH, style = NotificationStyle.Chronometer(now - stopwatchTime),
            actions = listOf(NotificationAction(STOPWATCH_TOGGLE, "Pause"), NotificationAction(STOPWATCH_LAP, "Lap")),
            ongoing = true, alertOnce = true,
        )
    } else {
        Notification(
            id = STOPWATCH_ID, channel = running, title = "Stopwatch paused", text = stopwatchText(stopwatchTime, hundredths = false),
            target = TARGET_STOPWATCH,
            actions = listOf(NotificationAction(STOPWATCH_TOGGLE, "Resume"), NotificationAction(STOPWATCH_RESET, "Reset")),
            ongoing = true, alertOnce = true,
        )
    }

    // -----------------------------------------------------------------------------------------
    // Writing times
    // -----------------------------------------------------------------------------------------

    /** [hour]:[minute] as the phone writes times: "7:05" or "7:05 AM". */
    fun timeText(hour: Int, minute: Int): String = clockText(hour * 60 + minute, !time.is24Hour)

    /** The hour of [millis] in the phone's zone. */
    fun hourOf(millis: Long): Int = ((millis + time.zone.getOffset(millis)).mod(DAY) / 3_600_000L).toInt()

    /** The minute of [millis] in the phone's zone. */
    fun minuteOf(millis: Long): Int = ((millis + time.zone.getOffset(millis)).mod(3_600_000L) / 60_000L).toInt()

    companion object {
        /** How long a snooze lasts. */
        const val SNOOZE_MINUTES = 10

        /** How long an alarm rings unanswered before it counts as missed. */
        const val RING_MINUTES = 10

        /** The notification channel of what rings: alarms and the timer's end. */
        val ringingChannel = NotificationChannel(
            "clock-ringing", "Alarms and timers", NotificationImportance.High,
            description = "An alarm or the timer that rings. The clock plays the alarm's own sound.",
            sound = false, vibrate = false,
        )

        /** The channel of what runs quietly: the timer, the stopwatch, a snoozed alarm. */
        val running = NotificationChannel(
            "clock-running", "Timer and stopwatch", NotificationImportance.Low,
            description = "A timer or stopwatch that runs, and alarms that are snoozed.", sound = false, vibrate = false,
        )

        /** The target of a tap on a ringing notification: the ringing screen. */
        const val TARGET_RING = "ring"
        const val TARGET_ALARMS = "alarms"
        const val TARGET_TIMER = "timer"
        const val TARGET_STOPWATCH = "stopwatch"

        const val RING_ID = "clock-ring"
        const val TIMER_ID = "clock-timer"
        const val STOPWATCH_ID = "clock-stopwatch"

        const val SNOOZE = "snooze"
        const val DISMISS = "dismiss"
        const val ADD_MINUTE = "add-minute"
        const val TIMER_PAUSE = "timer-pause"
        const val TIMER_START = "timer-start"
        const val TIMER_CANCEL = "timer-cancel"
        const val STOPWATCH_TOGGLE = "stopwatch-toggle"
        const val STOPWATCH_LAP = "stopwatch-lap"
        const val STOPWATCH_RESET = "stopwatch-reset"
        const val SNOOZE_DISMISS = "snooze-dismiss"

        fun snoozedId(alarm: Int) = "clock-snoozed-$alarm"
        fun missedId(alarm: Int) = "clock-missed-$alarm"

        // A wake that comes this early still counts: Android may deliver a little before.
        private const val EARLY = 1_000L

        // How late a wake may come and still ring its alarm.
        private const val LATE = 5 * 60_000L

        private const val FAST_TICK = 33L
        private const val MINUTE = 60_000L
        private const val DAY = 86_400_000L

        private const val TAB = "tab"
        private const val TIME_INPUT = "time-input"
        private const val ALARMS = "alarms"
        private const val LOOKED = "alarms-looked"
        private const val TIMER = "timer"
        private const val TIMER_DIGITS = "timer-digits"
        private const val STOPWATCH = "stopwatch"
        private const val CITIES = "cities"

        private fun sorted(alarms: List<Alarm>) = alarms.sortedWith(compareBy({ it.hour }, { it.minute }, { it.id }))

        /** The time zones that name a city ("Europe/Vienna"), by the city's name. */
        val allCities: List<String> by lazy {
            zoneNames
                .filter { id -> id.count { it == '/' } >= 1 && REGIONS.any { id.startsWith("$it/") } }
                .distinctBy { cityName(it) }
                .sortedBy { cityName(it) }
        }

        private val REGIONS = listOf("Africa", "America", "Antarctica", "Asia", "Atlantic", "Australia", "Europe", "Indian", "Pacific")

        /** The city of a zone id: "Asia/Ho_Chi_Minh" is "Ho Chi Minh". */
        fun cityName(zone: String): String = zone.substringAfterLast('/').replace('_', ' ')
    }
}

/** Two digits: 5 is "05". */
internal fun two(n: Int): String = if (n < 10) "0$n" else "$n"

/** Up to six typed digits read as hours, minutes and seconds from the right: "130" is 1 min 30 s. */
fun digitsToMillis(digits: String): Long {
    // Anything else than a digit counts as 0, and of more than six the last.
    val padded = digits.takeLast(6).padStart(6, '0')
    fun number(from: Int) = (padded[from].digitToIntOrNull() ?: 0) * 10L + (padded[from + 1].digitToIntOrNull() ?: 0)
    return ((number(0) * 60 + number(2)) * 60 + number(4)) * 1000L
}

/** [seconds] as the timer's digits: 90 is "130", an hour and a half "13000". */
fun secondsToDigits(seconds: Int): String {
    val h = (seconds / 3600).coerceAtMost(99)
    val m = seconds / 60 % 60
    val s = seconds % 60
    return "${two(h)}${two(m)}${two(s)}".trimStart('0')
}

/** A length as the timer shows it: "4:05", "1:02:03". */
fun durationText(millis: Long): String {
    // A running timer shows the second it is in, so it reads 0:01 until it ends.
    return formatDuration(((millis + 999) / 1000).toInt())
}

/** The stopwatch's time: "1:05.42", "1:02:03.40"; without [hundredths] "1:05". */
fun stopwatchText(millis: Long, hundredths: Boolean = true): String {
    val total = millis / 1000
    val h = total / 3600
    val m = (total / 60 % 60).toInt()
    val s = (total % 60).toInt()
    val head = if (h > 0) "$h:${two(m)}:${two(s)}" else "${two(m)}:${two(s)}"
    return if (hundredths) "$head.${two((millis / 10 % 100).toInt())}" else head
}
