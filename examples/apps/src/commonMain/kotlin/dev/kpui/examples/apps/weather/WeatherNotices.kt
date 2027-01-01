package dev.kpui.examples.apps.weather

import dev.kpui.Notification
import dev.kpui.NotificationChannel
import dev.kpui.NotificationImportance
import dev.kpui.SettingsStore

/**
 * Which notifications the weather sends, as the user chose on the places' page: none until one
 * is turned on there, since nobody asked for them before.
 *
 * @property summary the day's weather in two lines, once a day.
 * @property summaryAt the minute of the day, on the phone's clock, from which [summary] comes.
 * @property rain a word before rain or snow begins.
 * @property warnings a weather service's warning when it is new.
 */
data class NoticeChoices(
    val summary: Boolean = false,
    val summaryAt: Int = 7 * 60,
    val rain: Boolean = false,
    val warnings: Boolean = false,
) {
    /** Whether anything is turned on. */
    val any: Boolean get() = summary || rain || warnings

    /** Whether the weather has to be looked at through the day, not only once for [summary]. */
    val watches: Boolean get() = rain || warnings

    /** [summaryAt] as a clock shows it: "07:00". */
    val summaryClock: String get() = "${(summaryAt / 60).toString().padStart(2, '0')}:${(summaryAt % 60).toString().padStart(2, '0')}"

    /** The choices in a line for the settings, read again by [read]. */
    fun line(): String = listOf(summary, summaryAt, rain, warnings).joinToString("\t")

    companion object {
        /** The choices kept as [line]; what cannot be read is the choice nobody made. */
        fun read(line: String?): NoticeChoices {
            val parts = line?.split('\t') ?: return NoticeChoices()
            if (parts.size < 4) return NoticeChoices()
            return NoticeChoices(
                summary = parts[0] == "true",
                summaryAt = parts[1].toIntOrNull()?.takeIf { it in 0 until 24 * 60 } ?: 7 * 60,
                rain = parts[2] == "true",
                warnings = parts[3] == "true",
            )
        }
    }
}

/**
 * What the platform does for the weather's notifications: it looks at the weather while the app
 * is closed. Where there is none (a desktop, the browser) the app does not offer them.
 */
fun interface NoticePlanner {
    /**
     * Plans the looks that [choices] need from now on, or none where nothing is turned on, and
     * takes the notifications with the ids [gone] off the screen: their kind was turned off.
     */
    fun plan(choices: NoticeChoices, gone: List<String>)
}

/** What a look at the weather found to tell: notifications to [post], and ids of those to [cancel] since they are over. */
class NoticesDue(val post: List<Notification>, val cancel: List<String>) {
    override fun toString(): String = "NoticesDue(post=$post, cancel=$cancel)"
}

/**
 * The weather's notifications: what they say and when one is due. Three kinds, each a channel of
 * its own, so that Android's settings can mute or change one without the others:
 *
 * - **The day's weather**, once a day from [NoticeChoices.summaryAt] on the phone's clock: what it
 *   is like now, the day's low and high, and when rain is likely.
 * - **Rain soon**: a word when rain or snow begins within the next two hours, by the forecast's
 *   quarters of an hour. Once per rain: the next one comes after two dry hours were in sight.
 *   Not at night, when nobody is on the way.
 * - **Warnings** of a weather service, each once; a yellow one waits for the morning, an orange or
 *   red one comes at once.
 *
 * Nothing here fetches or waits: [due] reads a forecast that somebody fetched and the clock, and
 * keeps in the settings what it has told, so that a platform can ask as often as it wakes up
 * anyway (a widget that is drawn again, a planned look) and nothing is said twice.
 */
object WeatherNotices {
    /** The day's weather. */
    val summaryChannel = NotificationChannel("weather-summary", "The day's weather", NotificationImportance.Default, "Once a day: now, the low and the high, and when rain is likely")

    /** Rain or snow that begins soon. */
    val rainChannel = NotificationChannel("weather-rain", "Rain soon", NotificationImportance.Default, "Before rain or snow begins where you are")

    /** A weather service's warnings, which may come over what is on screen. */
    val warningChannel = NotificationChannel("weather-warnings", "Weather warnings", NotificationImportance.High, "A weather service's warning for your place, when it is new")

    /** The id of the day's notification; the next day's takes its place. */
    const val SUMMARY = "weather-summary"

    /** The id of the notification about rain. */
    const val RAIN = "weather-rain"

    /** What the id of a warning's notification begins with; [warningKey] follows. */
    const val WARNING = "weather-warning-"

    /** A forecast older than this says nothing about now: an hour and a half. */
    const val FRESH_MILLIS = 90 * 60_000L

    /** How long after [NoticeChoices.summaryAt] the day's weather is still news: four hours. */
    const val SUMMARY_WINDOW = 4 * 60

    /** From when in the morning, and until when at night, what can wait is told: minutes of the phone's day. */
    const val DAY_FROM = 7 * 60
    const val DAY_UNTIL = 22 * 60

    private const val CHOICES = "notices"
    private const val SUMMARY_TOLD = "notice-summary-day"
    private const val RAIN_TOLD = "notice-rain"
    private const val WARNINGS_TOLD = "notice-warnings"
    private const val PLACE = "notice-place"

    /** The choices kept in [settings]. */
    fun choices(settings: SettingsStore): NoticeChoices = NoticeChoices.read(settings[CHOICES])

    /** Keeps [choices] in [settings]. */
    fun keep(settings: SettingsStore, choices: NoticeChoices) {
        settings[CHOICES] = choices.line()
    }

    /**
     * The minute of the phone's day at [now], where its clock is [zoneOffset] seconds ahead of
     * UTC; the summary's hour and the night are the phone's, whatever place the app shows.
     */
    fun minuteOfDay(now: Long, zoneOffset: Int): Int = ((now / 1000 + zoneOffset) / 60).mod(24L * 60).toInt()

    /** Whether the day's weather is still to tell at [now]: turned on, its hour come, and not told today. */
    fun summaryOpen(choices: NoticeChoices, settings: SettingsStore, now: Long, zoneOffset: Int): Boolean {
        if (!choices.summary) return false
        val minute = minuteOfDay(now, zoneOffset)
        // An hour late in the evening has its window over midnight.
        val since = (minute - choices.summaryAt).mod(24 * 60)
        if (since >= SUMMARY_WINDOW) return false
        return settings[SUMMARY_TOLD]?.toLongOrNull() != summaryDay(choices, now, zoneOffset)
    }

    /**
     * How long from [now] until the day's weather is next to tell, in milliseconds: nothing while
     * it is [summaryOpen], else until its hour comes again, today or tomorrow.
     */
    fun untilSummary(choices: NoticeChoices, settings: SettingsStore, now: Long, zoneOffset: Int): Long {
        if (summaryOpen(choices, settings, now, zoneOffset)) return 0L
        val seconds = (now / 1000 + zoneOffset).mod(86_400L)
        val since = (seconds - choices.summaryAt * 60L).mod(86_400L)
        return (86_400L - since) * 1000
    }

    /**
     * Whether a look at the weather at [now] could find anything to tell: not at night for rain
     * alone, which waits for the day anyway. A platform asks before it fetches.
     */
    fun worthALook(choices: NoticeChoices, settings: SettingsStore, now: Long, zoneOffset: Int): Boolean {
        if (choices.warnings || summaryOpen(choices, settings, now, zoneOffset)) return true
        // A little before the day begins, so that its first look has a forecast to read.
        return choices.rain && minuteOfDay(now, zoneOffset) in DAY_FROM - 30 until DAY_UNTIL
    }

    // The day a summary belongs to: the one its hour began on, also after midnight.
    private fun summaryDay(choices: NoticeChoices, now: Long, zoneOffset: Int): Long =
        (now / 1000 + zoneOffset - choices.summaryAt * 60L).floorDiv(86_400L)

    /**
     * What is to tell at [now] about [place], from its [forecast] and the [warnings] still in
     * force or to come, and writes into [settings] that it was told. [zoneOffset] is how far the
     * phone's clock is ahead of UTC, in seconds.
     */
    fun due(
        choices: NoticeChoices,
        place: Place,
        forecast: Forecast?,
        warnings: List<WeatherWarning>,
        units: WeatherUnits,
        settings: SettingsStore,
        now: Long,
        zoneOffset: Int,
    ): NoticesDue {
        val post = ArrayList<Notification>()
        val cancel = ArrayList<String>()
        val minute = minuteOfDay(now, zoneOffset)
        val daytime = minute in DAY_FROM until DAY_UNTIL
        val fresh = forecast != null && now - forecast.fetched in 0..FRESH_MILLIS

        if (settings[PLACE] != place.id) {
            // Another place is shown: what was told of rain and warnings was about the last one.
            // The day's weather stays told, one a day is enough.
            if (settings[RAIN_TOLD] != null) cancel += RAIN
            settings.remove(RAIN_TOLD)
            for (line in settings.lines(WARNINGS_TOLD)) cancel += WARNING + line.substringBeforeLast('\t')
            settings.remove(WARNINGS_TOLD)
            settings[PLACE] = place.id
        }

        if (forecast != null && fresh && summaryOpen(choices, settings, now, zoneOffset)) {
            post += summary(place, forecast, units, now)
            settings[SUMMARY_TOLD] = summaryDay(choices, now, zoneOffset).toString()
        }

        if (choices.rain && forecast != null && fresh) {
            val steps = forecast.quarters.filter { it.time + Forecast.QUARTER > now }.take(8)
            val from = steps.indexOfFirst { it.wet }
            val told = settings[RAIN_TOLD] != null
            when {
                // Too little of the next hours is known to say they are dry.
                steps.size < 4 -> {}
                from < 0 -> if (told) {
                    settings.remove(RAIN_TOLD)
                    cancel += RAIN
                }
                // It rains already: whoever looks out of the window knows.
                from == 0 -> if (!told) settings[RAIN_TOLD] = "raining"
                !told && daytime && worthTelling(steps) -> {
                    post += rain(place, forecast, steps, now)
                    settings[RAIN_TOLD] = steps[from].time.toString()
                }
            }
        }

        // What was told and is over goes, whether warnings are still wanted or not.
        val kept = settings.lines(WARNINGS_TOLD).mapNotNull { line ->
            val end = line.substringAfterLast('\t', "").toLongOrNull() ?: return@mapNotNull null
            line.substringBeforeLast('\t') to end
        }
        val (over, still) = kept.partition { it.second <= now }
        for ((key, _) in over) cancel += WARNING + key
        val toldNow = ArrayList<Pair<String, Long>>()
        if (choices.warnings && forecast != null) {
            for (warning in warnings) {
                if (!warning.activeOrComing(now)) continue
                val key = toldKey(warning)
                if (still.any { it.first == key } || toldNow.any { it.first == key }) continue
                // A nuisance can wait for the morning; a danger cannot.
                if (warning.level == WarningLevel.Yellow && !daytime) continue
                post += warning(place, forecast, warning, key, now)
                toldNow += key to warning.end
            }
        }
        if (over.isNotEmpty() || toldNow.isNotEmpty()) {
            settings.setLines(WARNINGS_TOLD, (still + toldNow).map { "${it.first}\t${it.second}" })
        }
        return NoticesDue(post, cancel)
    }

    /**
     * Forgets what was told of the kinds that [now] turns off and [before] had on, so that they
     * begin anew when they are turned on again; returns the ids of their notifications, which
     * have no business on the screen any more.
     */
    fun turnedOff(before: NoticeChoices, now: NoticeChoices, settings: SettingsStore): List<String> {
        val gone = ArrayList<String>()
        if (before.summary && !now.summary) {
            settings.remove(SUMMARY_TOLD)
            gone += SUMMARY
        }
        if (before.rain && !now.rain) {
            settings.remove(RAIN_TOLD)
            gone += RAIN
        }
        if (before.warnings && !now.warnings) {
            for (line in settings.lines(WARNINGS_TOLD)) gone += WARNING + line.substringBeforeLast('\t')
            settings.remove(WARNINGS_TOLD)
        }
        return gone
    }

    // A single wet quarter of a tenth of a millimetre is a few drops, and the forecast is often
    // wrong about those: two wet quarters, or one that really rains.
    private fun worthTelling(steps: List<RainStep>): Boolean =
        steps.count { it.wet } >= 2 || steps.any { it.amount >= 0.3 }

    // A warning that gets worse is a new one: the level is part of what was told.
    private fun toldKey(warning: WeatherWarning): String = "${warningKey(warning)}-${warning.level}"

    /** The day's weather in [place] as its notification says it. */
    internal fun summary(place: Place, forecast: Forecast, units: WeatherUnits, now: Long): Notification {
        val current = forecast.now
        val today = forecast.today
        val title = "${place.name.ifEmpty { "Now" }}: ${units.degrees(current.temperature)}, ${current.kind.label.lowercase()}"
        val parts = ArrayList<String>()
        if (today != null) parts += "Today ${units.degrees(today.low)} to ${units.degrees(today.high)}."
        // The rest of the place's day: what the night after brings is tomorrow morning's news.
        val day = (now / 1000 + forecast.offset).floorDiv(86_400L)
        val left = forecast.hours.filter { it.time + Forecast.HOUR > now && (it.time / 1000 + forecast.offset).floorDiv(86_400L) == day }
        val likely = forecast.likelyRain(left, now)
        val chance = today?.rain ?: 0
        parts += when {
            likely != null -> "$likely."
            chance >= 30 -> "$chance% chance of rain."
            else -> "No rain in sight."
        }
        return Notification(SUMMARY, summaryChannel, title, parts.joinToString(" "), time = now, alertOnce = true)
    }

    /** Rain or snow that begins within [steps], as its notification says it. */
    internal fun rain(place: Place, forecast: Forecast, steps: List<RainStep>, now: Long): Notification {
        val from = steps.indexOfFirst { it.wet }
        val begins = steps[from].time
        val minutes = ((begins - now) / 60_000).coerceAtLeast(0)
        // To the quarter the forecast knows: "in about 45 minutes", not "in 43".
        val inAbout = when {
            minutes < 10 -> "any minute now"
            minutes < 53 -> "in about ${((minutes + 7) / 15 * 15).coerceAtLeast(15)} minutes"
            minutes < 83 -> "in about an hour"
            else -> "in about ${if (minutes < 105) "an hour and a half" else "two hours"}"
        }
        val dry = steps.drop(from).firstOrNull { !it.wet }
        val until = if (dry != null) "until around ${forecast.clock(dry.time)}" else "for an hour or more"
        val where = place.name.ifEmpty { null }?.let { "$it: " } ?: ""
        val text = "$where$inAbout, $until.".replaceFirstChar { it.uppercase() }
        return Notification(RAIN, rainChannel, forecast.rainLine(steps), text, time = now, alertOnce = true)
    }

    /** A weather service's [warning] for [place], as its notification says it. */
    internal fun warning(place: Place, forecast: Forecast, warning: WeatherWarning, key: String, now: Long): Notification {
        val title = "${warning.level.label} warning: ${warning.kind.label.lowercase()}"
        val where = place.name.ifEmpty { null }?.let { "$it. " } ?: ""
        return Notification(WARNING + key, warningChannel, title, "$where${warningTime(warning, forecast, now)}.", time = now, alertOnce = true)
    }
}
