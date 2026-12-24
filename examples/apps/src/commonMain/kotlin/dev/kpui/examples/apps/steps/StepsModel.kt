package dev.kpui.examples.apps.steps

import dev.kpui.CalendarDate
import dev.kpui.Entity
import dev.kpui.Nav
import dev.kpui.Notification
import dev.kpui.NotificationChannel
import dev.kpui.NotificationImportance
import dev.kpui.SettingsStore
import dev.kpui.StateSaver
import dev.kpui.examples.apps.calculator.NumberSymbols
import dev.kpui.examples.apps.clock.ClockTime
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.roundToLong

/** The step counter's screens. */
enum class StepsScreen { Day, Settings }

/**
 * What only the platform can do for the step counter: listen to the phone's sensor, and go on
 * while the app is closed. It hands what the sensor says to [StepsModel.read].
 */
interface StepsPlatform {
    /** Whether this phone has a step sensor at all. */
    val hasSensor: Boolean

    /**
     * Listens as told, replacing what it was told before: not at all unless [on]; with [allDay]
     * also while the app is closed, for which Android wants a notification to be shown; and with
     * [live] each step at once, for the screen, instead of a few minutes' steps together, which
     * lets the phone sleep.
     */
    fun count(on: Boolean, allDay: Boolean, live: Boolean)

    /** Shows [notification] in place of the one before, while [count] runs all day. */
    fun show(notification: Notification) {}

    /**
     * The day, its steps or a setting may have changed, and no screen of the app shows it: what
     * the platform shows outside of the app, a widget, is out of date.
     */
    fun changed() {}
}

/** A [StepsPlatform] that does nothing but remember: the tests and the desktop. */
class RecordedStepsPlatform(override val hasSensor: Boolean = true) : StepsPlatform {
    var on = false
        private set
    var allDay = false
        private set
    var live = false
        private set

    /** What the notification says. */
    var shown: Notification? = null
        private set

    /** How often [changed] was called. */
    var changes = 0
        private set

    override fun count(on: Boolean, allDay: Boolean, live: Boolean) {
        this.on = on
        this.allDay = allDay
        this.live = live
    }

    override fun show(notification: Notification) { shown = notification }

    override fun changed() { changes++ }
}

/**
 * The step counter of APPS-ROADMAP.md (W13): the steps of each day and hour, from the phone's own
 * sensor, with a goal, the distance and the weeks before. Nothing leaves the phone, and no
 * service of Google's or Samsung's is asked.
 *
 * The model outlives the screen: the platform hands it readings ([read]) while the app is
 * closed, and [resume] and [pause] say when a screen shows it.
 */
class StepsModel(
    private val settings: SettingsStore = SettingsStore.inMemory(),
    val time: ClockTime,
    private val platform: StepsPlatform = RecordedStepsPlatform(),
    val symbols: NumberSymbols = NumberSymbols.English,
    /** The day a week begins with, from 1 (Monday) to 7 (Sunday). */
    private val firstDayOfWeek: Int = 1,
) : Entity() {
    /** The steps. Changed in place: what shows them follows this model. */
    val log = StepLog(settings)

    /** The screens. */
    val nav = Nav(StepsScreen.Day)

    val hasSensor: Boolean get() = platform.hasSensor

    /** Today, as an epoch day. */
    var today: Long by state(StepLog.dayOf(time.now(), time.zone))
        private set

    // The day on screen, or null for today, whichever day that is.
    private var picked: Long? by state(null)

    /** The day on screen. */
    val day: Long get() = picked ?: today

    /** The steps to take each day. */
    var goal: Int by state(settings.int(GOAL)?.coerceIn(GOALS) ?: 8000)
        private set

    /** The length of a step in centimetres, for the distance. */
    var stepLength: Int by state(settings.int(STEP_LENGTH)?.coerceIn(STEP_LENGTHS) ?: 70)
        private set

    /** Whether steps are counted; off until the app was allowed to for the first time. */
    var counting: Boolean by state(settings.boolean(COUNTING) ?: false)
        private set

    /** Whether steps count while the app is closed, with a notification that shows them. */
    var allDay: Boolean by state(settings.boolean(ALL_DAY) ?: true)
        private set

    private var visible = false
    private var saving: Job? = null
    private var ticking: Job? = null

    /** Keeps the screens across Android dropping the activity (`KpuiView.keepState`). */
    fun stateSaver(): StateSaver = nav.saver(
        encode = { it.name },
        decode = { text -> StepsScreen.entries.firstOrNull { it.name == text } },
        restore = { screens -> if (!nav.canPop) nav.reset(screens) },
    )

    // -----------------------------------------------------------------------------------------
    // Counting
    // -----------------------------------------------------------------------------------------

    /**
     * The phone allows the app to count, or does not. The first time it does, counting begins by
     * itself: that is what the user just allowed it for.
     */
    fun allowed(allowed: Boolean) {
        if (allowed && COUNTING !in settings) count(true) else tell()
    }

    /** Counts from now on, or not any more; what is walked meanwhile is not made up for. */
    fun count(on: Boolean) {
        if (!on) {
            log.pause()
            log.save()
        }
        counting = on
        settings[COUNTING] = on
        tell()
    }

    /** Counts while the app is closed too, or only while something of it runs. */
    fun countAllDay(on: Boolean) {
        allDay = on
        settings[ALL_DAY] = on
        tell()
    }

    /** Sets the platform counting as the settings say: after a restart of the phone or the app. */
    fun tell() = platform.count(counting, allDay, visible)

    /** A screen shows the steps: they count one by one. */
    fun resume() {
        visible = true
        tick()
        tell()
        ticking?.cancel()
        // The day changes while the app is open, with or without a step.
        ticking = launch {
            while (true) {
                delay(TICK_MILLIS)
                tick()
            }
        }
    }

    /** No screen shows them any more. */
    fun pause() {
        visible = false
        ticking?.cancel()
        ticking = null
        saveNow()
        tell()
    }

    /** The sensor said [reading]. */
    fun read(reading: StepReading) {
        if (!counting) return
        tick()
        if (log.add(reading, time.zone)) counted()
    }

    /** The phone's motion is watched for steps from now on, beside its counter. */
    fun watch() = log.watch()

    /**
     * A [StepFinder] saw [steps] between [from] and [to], in milliseconds since 1970. Returns
     * whether that is a walk, as far as the phone's counter told by now; see [StepLog.find].
     */
    fun find(steps: Int, from: Long, to: Long): Boolean {
        // The day a counter's first reading begins has to be there: without one nothing counts yet.
        if (!counting || log.last == null) return false
        tick()
        val walk = log.find(steps, from, to, time.zone)
        if (walk) counted()
        return walk
    }

    private fun counted() {
        notify()
        // A walk brings two readings a second and a phone that wakes brings hundreds at once: they
        // are written together. One that is lost is no loss, the counter's next one has it.
        if (saving == null) saving = launch {
            delay(SAVE_MILLIS)
            saveNow()
        }
    }

    private fun saveNow() {
        saving?.cancel()
        saving = null
        log.save()
        changed()
    }

    private fun changed() {
        if (counting && allDay) platform.show(notification())
        if (!visible) platform.changed()
    }

    /** Looks at the clock: a new day may have begun. */
    fun tick() {
        val now = StepLog.dayOf(time.now(), time.zone)
        if (now == today) return
        today = now
        if ((picked ?: now) >= now) picked = null
        changed()
    }

    /** What the phone shows while it counts all day: today's steps, without a sound. */
    fun notification(): Notification {
        val steps = log.total(today)
        val left = goal - steps
        return Notification(
            id = NOTIFICATION_ID, channel = channel,
            title = if (steps == 1) "1 step" else "${number(steps)} steps",
            text = (if (left > 0) "${number(left)} to your goal" else "Goal reached") + " · " + distance(steps),
            ongoing = true, alertOnce = true,
        )
    }

    // -----------------------------------------------------------------------------------------
    // Settings
    // -----------------------------------------------------------------------------------------

    fun changeGoal(steps: Int) {
        goal = steps.coerceIn(GOALS)
        settings[GOAL] = goal
        if (counting && allDay) platform.show(notification())
    }

    fun changeStepLength(centimetres: Int) {
        stepLength = centimetres.coerceIn(STEP_LENGTHS)
        settings[STEP_LENGTH] = stepLength
    }

    /** Forgets every step; the goal and the other choices stay, and counting goes on from here. */
    fun deleteAll() {
        saving?.cancel()
        saving = null
        log.clear()
        picked = null
        notify()
        // The sensor answers anew only to one who asks anew.
        platform.count(on = false, allDay = false, live = false)
        tell()
    }

    // -----------------------------------------------------------------------------------------
    // Days
    // -----------------------------------------------------------------------------------------

    /** Shows [day], or today for one that has not come. */
    fun show(day: Long) {
        picked = day.takeIf { it < today }
    }

    /** The first day of the week [day] is in. */
    fun weekStart(day: Long): Long = day - (CalendarDate.ofEpochDay(day).dayOfWeek - firstDayOfWeek).mod(7)

    /** Whether there is anything to see before [day]. */
    fun hasBefore(day: Long): Boolean = (log.firstDay ?: Long.MAX_VALUE) < day

    /**
     * The average of the last [AVERAGE_DAYS] days before today, or `null` without one. The day
     * the counting began is left out while there are others: it was counted only in part.
     */
    fun average(): Int? {
        val first = log.firstDay ?: return null
        val from = maxOf(today - AVERAGE_DAYS, first)
        val whole = (from until today).filter { it != first }.ifEmpty { (from until today).toList() }
        return if (whole.isEmpty()) null else whole.sumOf { log.total(it).toLong() }.toDouble().div(whole.size).roundToInt()
    }

    /** The day with the most steps, `null` before the first one. */
    fun best(): StepDay? = log.days.maxWithOrNull(compareBy<Long> { log.total(it) }.thenBy { it })?.let { log[it] }?.takeIf { it.total > 0 }

    /**
     * How many days in a row reached the goal, up to today. Today counts once it did, and does
     * not end the row while it can still make it.
     */
    fun streak(): Int {
        var day = if (log.total(today) >= goal) today else today - 1
        var days = 0
        while (log.total(day) >= goal) {
            days++
            day--
        }
        return days
    }

    // -----------------------------------------------------------------------------------------
    // Words
    // -----------------------------------------------------------------------------------------

    /** [value] with a sign between the thousands, as the phone's language writes it: "6,482". */
    fun number(value: Int): String {
        val digits = abs(value).toString()
        return buildString {
            if (value < 0) append('−')
            for ((i, digit) in digits.withIndex()) {
                if (i > 0 && (digits.length - i) % 3 == 0) append(symbols.group)
                append(digit)
            }
        }
    }

    /** How far [steps] steps are: "640 m", "4.5 km". */
    fun distance(steps: Int): String {
        val metres = steps * stepLength.toLong() / 100.0
        if (metres < 995) return "${(metres / 10).roundToInt() * 10} m"
        val tenths = (metres / 100).roundToLong()
        return "${number((tenths / 10).toInt())}${symbols.decimal}${tenths % 10} km"
    }

    companion object {
        /** The goals that can be set, and what the slider moves by. */
        val GOALS = 1000..30_000
        const val GOAL_STEP = 500

        /** The lengths of a step that can be set, in centimetres. */
        val STEP_LENGTHS = 40..110

        const val AVERAGE_DAYS = 30L

        /** The id of [notification]. */
        const val NOTIFICATION_ID = "steps"

        /** In the shade only, without a sound: it is there all day. */
        val channel = NotificationChannel(
            "steps", "Today's steps", NotificationImportance.Low, "Shown while steps are counted all day", sound = false, vibrate = false,
        )

        /** How long readings are gathered before they are written. */
        const val SAVE_MILLIS = 1000L
        private const val TICK_MILLIS = 20_000L

        private const val GOAL = "goal"
        private const val STEP_LENGTH = "stepLength"
        private const val COUNTING = "counting"
        private const val ALL_DAY = "allDay"
    }
}
