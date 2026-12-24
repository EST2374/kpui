package dev.kpui.examples.apps.health

import dev.kpui.*
import dev.kpui.examples.apps.steps.StepsModel
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay

/** The screens of kpui Health. */
enum class HealthScreen { Today, Steps, ScreenTime, Settings }

/** What the overview can show, one card each; the user turns off what they do not want to see. */
enum class HealthCard(val title: String, val says: String) {
    Steps("Steps", "From the phone's own step sensor"),
    ScreenTime("Screen time", "How long the phone was used, and which apps"),
    Night("Night", "How long the phone lay still, from the last use to the first"),
    Water("Water", "What you drank, a tap for each glass"),
}

/** An app as the phone names it. */
class UsedApp(val label: String, val icon: Image? = null)

/** What [HealthModel] needs from the phone, apart from the steps, which have their own. */
interface HealthPlatform {
    /** Whether the phone can tell how it was used at all. */
    val knowsUse: Boolean get() = false

    /** Whether the user lets the app read that (Android's usage access). */
    fun useAllowed(): Boolean = false

    /** Opens the system's page where the user allows it. */
    fun askForUse() {}

    /** The phone's record between [from] and [to], in its order; not on the calling thread. */
    suspend fun uses(from: Long, to: Long): List<UseEvent> = emptyList()

    /** What the apps of [ids] are called. One that is gone from the phone is left out. */
    suspend fun apps(ids: Set<String>): Map<String, UsedApp> = emptyMap()
}

/**
 * Everything kpui Health shows (APPS-ROADMAP.md, W13): the steps, which have a model of their own,
 * how the phone was used, and what was drunk. It is all kept in [settings] on this phone.
 */
class HealthModel(
    val steps: StepsModel,
    private val settings: SettingsStore = SettingsStore.inMemory(),
    private val platform: HealthPlatform = object : HealthPlatform {},
) : Entity() {
    /** The screens. */
    val nav = Nav(HealthScreen.Today)

    val time get() = steps.time

    /** Today, as an epoch day. */
    val today: Long get() = steps.today

    /** The cards of the overview, in their order. */
    var cards: Set<HealthCard> by state(settings[HIDDEN].orEmpty().split(' ').let { hidden -> HealthCard.entries.filter { it.name !in hidden }.toSet() })
        private set

    private var ticking: Job? = null

    /** Keeps the screens across Android dropping the activity (`KpuiView.keepState`). */
    fun stateSaver(): StateSaver = nav.saver(
        encode = { it.name },
        decode = { text -> HealthScreen.entries.firstOrNull { it.name == text } },
        restore = { screens -> if (!nav.canPop) nav.reset(screens) },
    )

    /** Shows [card] on the overview, or not any more; what it stands for goes on. */
    fun show(card: HealthCard, on: Boolean) {
        cards = HealthCard.entries.filter { if (it == card) on else it in cards }.toSet()
        settings[HIDDEN] = HealthCard.entries.filter { it !in cards }.joinToString(" ") { it.name }
    }

    /** A screen shows the app. */
    fun resume() {
        steps.resume()
        readUse()
        ticking?.cancel()
        // A split screen shows the app beside others for hours.
        ticking = launch {
            while (true) {
                delay(READ_MILLIS)
                readUse()
            }
        }
    }

    /** No screen shows it any more. */
    fun pause() {
        ticking?.cancel()
        ticking = null
        steps.pause()
    }

    // -----------------------------------------------------------------------------------------
    // Screen time
    // -----------------------------------------------------------------------------------------

    /** How the phone was used. Changed in place: what shows it follows this model. */
    val screen = ScreenLog(settings)

    /** Whether the phone can tell how it was used at all. */
    val knowsUse: Boolean get() = platform.knowsUse

    /** Whether the app may read it. */
    var useAllowed: Boolean by state(platform.knowsUse && platform.useAllowed())
        private set

    /** What the apps in [screen] are called, by their ids. */
    var apps: Map<String, UsedApp> by state(emptyMap())
        private set

    // The day on the screen time's page, or null for today, whichever day that is.
    private var picked: Long? by state(null)
    private var reading: Job? = null
    private val named = HashSet<String>()

    /** The day on the screen time's page. */
    val day: Long get() = picked ?: today

    /** Shows [day] there, or today for one that has not come. */
    fun show(day: Long) {
        picked = day.takeIf { it < today }
    }

    /** Leads to the system's page where the user allows it. */
    fun askForUse() = platform.askForUse()

    /** Reads what the phone recorded since the last time, off the user interface's thread. */
    fun readUse(): Job {
        useAllowed = platform.knowsUse && platform.useAllowed()
        reading?.takeIf { it.isActive }?.let { return it }
        return launch {
            if (!useAllowed) return@launch
            val now = time.now()
            val zone = time.zone
            val first = maxOf(screen.last ?: 0L, today - ASKED_DAYS)
            // A day more than wanted, for the night before the first.
            val from = (first - 1) * DAY
            val uses = platform.uses(maxOf(from - zone.getOffset(from), settings.long(SCREEN_SINCE) ?: 0L), now)
            screen.put(ScreenTime.days(uses, first, now, zone))
            val ids = screen.days.flatMapTo(HashSet()) { screen[it]!!.apps.keys }
            // One that is gone from the phone stays without a name, and is not asked for each time.
            if (named.addAll(ids)) apps = platform.apps(ids)
            notify()
        }.also { reading = it }
    }

    /** The average seconds of the last [AVERAGE_DAYS] whole days with a record, `null` without one. */
    fun averageScreenTime(): Int? {
        // The first day is known only in part.
        val first = screen.firstDay ?: return null
        val days = (maxOf(today - AVERAGE_DAYS, first + 1) until today).filter { screen[it] != null }
        return if (days.isEmpty()) null else (days.sumOf { screen.seconds(it).toLong() } / days.size).toInt()
    }

    /** Forgets how the phone was used, also what its own record still says of the time up to now. */
    fun deleteUse() {
        screen.clear()
        settings[SCREEN_SINCE] = time.now()
        notify()
    }

    // -----------------------------------------------------------------------------------------
    // Water
    // -----------------------------------------------------------------------------------------

    /** What to drink in a day, in millilitres. */
    var waterGoal: Int by state(settings.int(WATER_GOAL)?.coerceIn(WATER_GOALS) ?: 2000)
        private set

    /** What one tap adds, in millilitres. */
    var glass: Int by state(settings.int(GLASS)?.coerceIn(GLASSES) ?: 250)
        private set

    // Millilitres by epoch day.
    private var drunk: Map<Long, Int> by state(
        settings[WATER].orEmpty().split(' ').mapNotNull { entry ->
            val day = entry.substringBefore(':').toLongOrNull() ?: return@mapNotNull null
            day to (entry.substringAfter(':', "").toIntOrNull() ?: return@mapNotNull null)
        }.toMap(),
    )

    /** What was drunk on [day], in millilitres. */
    fun water(day: Long = today): Int = drunk[day] ?: 0

    /** Counts [glasses] more today, or takes them back. */
    fun drink(glasses: Int) {
        steps.tick()
        val now = (water() + glasses * glass).coerceIn(0, MOST_WATER)
        drunk = if (now == 0) drunk - today else drunk + (today to now)
        saveWater()
    }

    fun changeWaterGoal(millilitres: Int) {
        waterGoal = millilitres.coerceIn(WATER_GOALS)
        settings[WATER_GOAL] = waterGoal
    }

    fun changeGlass(millilitres: Int) {
        glass = millilitres.coerceIn(GLASSES)
        settings[GLASS] = glass
    }

    /** Forgets every glass. */
    fun deleteWater() {
        drunk = emptyMap()
        saveWater()
    }

    private fun saveWater() {
        settings[WATER] = drunk.keys.sorted().joinToString(" ") { "$it:${drunk[it]}" }
    }

    /** [millilitres] as people say it: "750 ml", "1.25 l". */
    fun litres(millilitres: Int): String {
        if (millilitres < 1000) return "$millilitres ml"
        val hundredths = (millilitres % 1000 / 10).toString().padStart(2, '0').trimEnd('0')
        return "${millilitres / 1000}${if (hundredths.isEmpty()) "" else "${steps.symbols.decimal}$hundredths"} l"
    }

    companion object {
        /** The goals for a day's water that can be set, and the sizes of a glass, in millilitres. */
        val WATER_GOALS = 1000..4000
        val GLASSES = 100..1000

        /** How many days an average is made of. */
        const val AVERAGE_DAYS = 7L

        // More than anybody should drink: a finger that stayed on the button.
        private const val MOST_WATER = 10_000

        // Android keeps its events "for a few days"; a week is more than most phones have.
        private const val ASKED_DAYS = 7L
        private const val READ_MILLIS = 60_000L
        private const val DAY = 86_400_000L

        private const val HIDDEN = "hidden"
        private const val SCREEN_SINCE = "screenSince"
        private const val WATER = "water"
        private const val WATER_GOAL = "waterGoal"
        private const val GLASS = "glass"
    }
}
