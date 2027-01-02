package dev.kpui.examples.apps.weather

import dev.kpui.Entity
import dev.kpui.PermissionRequest
import dev.kpui.PermissionState
import dev.kpui.SettingsStore
import dev.kpui.Nav
import dev.kpui.StateSaver
import dev.kpui.examples.apps.PlatformAsker
import dev.kpui.examples.apps.Said
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import dev.kpui.examples.platform.systemClock

/** The weather app's screens: a place's weather, and the list of places with the search. */
sealed class WeatherScreen {
    /** The weather of [WeatherModel.place]. */
    data object Home : WeatherScreen()

    /** The places, the search for more, and the phone's own place. */
    data object Places : WeatherScreen()

    /** The rain radar around [WeatherModel.place]. */
    data object Radar : WeatherScreen()
}

/** What only the platform can tell the weather app: where the phone is. */
fun interface WeatherPlatform {
    /**
     * Where the phone is, roughly (a few kilometres do), named after the town when the platform
     * can tell it; `null` when it cannot say. Called only once the location may be read.
     */
    suspend fun locate(): Place?
}

/**
 * The weather app of APPS-ROADMAP.md (W5): the weather now, by the hour and by the day, for the
 * place where the phone is and for places the user adds by name.
 *
 * Every forecast is kept in [settings] as the service sent it, with the moment it came, so the
 * app opens at once, also without a connection, and says how old what it shows is. [resume]
 * fetches anew what is older than [STALE_MILLIS]. Where the phone is needs the coarse location
 * ([LOCATION]), which the app asks for only when the user taps "Use my location"; without an
 * [asker] (the desktop) it is not offered.
 *
 * Warnings come from [warningService], for the places it covers, fetched and kept with the
 * forecasts; [warningsFor] gives those not over yet.
 *
 * With a [planner] the app offers notifications ([notices], [WeatherNotices]): the day's weather
 * once a day, a word before rain, and new warnings, each turned on by the user.
 */
/**
 * The weather the scene behind the page shows: the place's own ([Auto]) or one picked to see
 * its effects (clouds, rain on the glass) whatever the sky does.
 */
enum class SceneEffect(val label: String, val kind: WeatherKind?) {
    Auto("Auto", null),
    Clear("Clear", WeatherKind.Clear),
    Cloudy("Cloudy", WeatherKind.Overcast),
    Rain("Rain", WeatherKind.Rain),
    HeavyRain("Heavy rain", WeatherKind.HeavyRain),
    Snow("Snow", WeatherKind.Snow),
}

class WeatherModel(
    val service: WeatherService,
    private val settings: SettingsStore = SettingsStore.inMemory(),
    private val platform: WeatherPlatform = WeatherPlatform { null },
    private val asker: PlatformAsker? = null,
    private val clock: () -> Long = systemClock::now,
    /** Where the warnings come from; Open-Meteo has none. */
    val warningService: WarningService = WarningService.None,
    /** The rain radar, offered for the places it covers; `null` for none. */
    val radar: WeatherRadar? = null,
    /** Looks at the weather while the app is closed, for its notifications; `null` where nothing can. */
    private val planner: NoticePlanner? = null,
) : Entity() {
    /** The screens, [WeatherScreen.Home] at the bottom. */
    val nav = Nav<WeatherScreen>(WeatherScreen.Home)

    /**
     * Keeps the screens across Android dropping the activity (`KpuiView.keepState`); the place
     * shown is kept in the settings already.
     */
    fun stateSaver(): StateSaver = nav.saver(
        encode = { screen ->
            when (screen) {
                WeatherScreen.Home -> "home"
                WeatherScreen.Places -> "places"
                WeatherScreen.Radar -> "radar"
            }
        },
        decode = { text ->
            when (text) {
                "home" -> WeatherScreen.Home
                "places" -> WeatherScreen.Places
                "radar" -> if (radar != null) WeatherScreen.Radar else null
                else -> null
            }
        },
    )

    /** The places the user added, in their order. */
    var places: List<Place> by state(settings.lines(PLACES).mapNotNull { Place.read(it) })
        private set

    /** Where the phone was last found, `null` before that or without the location. */
    var here: Place? by state(settings[HERE]?.let { Place.read(it) }?.copy(here = true))
        private set

    /** Whether the location may be read: `null` before the first look, or where nobody can ask. */
    var location: PermissionState? by state(null)
        private set

    /** Whether the app is finding where the phone is. */
    var locating: Boolean by state(false)
        private set

    /** Whether the phone's place could not be found the last time, although the app may look for it. */
    var locateFailed: Boolean by state(false)
        private set

    /** The [Place.id] of the place on [WeatherScreen.Home]. */
    var selected: String by state(settings[SELECTED] ?: Place.HERE)
        private set

    /** The weather the scene shows, see [SceneEffect]; not kept between starts. */
    var sceneEffect: SceneEffect by state(SceneEffect.Auto)

    /** Who is in the scene of every place, or `null` when each place has somebody of its own ([personAt]). */
    var scenePerson: ScenePerson? by state(settings[SCENE_PERSON]?.let { kept -> ScenePerson.entries.find { it.name == kept } })
        private set

    /** Shows [person] in the scene of every place from now on, or with `null` each place its own. */
    fun usePerson(person: ScenePerson?) {
        scenePerson = person
        if (person == null) settings.remove(SCENE_PERSON) else settings[SCENE_PERSON] = person.name
    }

    /** Who is in the scene of the place [placeId]: the one picked, or the places' people in their order. */
    fun personAt(placeId: String): ScenePerson =
        scenePerson ?: ScenePerson.entries[shown.indexOfFirst { it.id == placeId }.coerceAtLeast(0) % ScenePerson.entries.size]

    /** The forecasts by [Place.id], fresh or kept. */
    var forecasts: Map<String, Forecast> by state(emptyMap())
        private set

    /** The warnings by [Place.id], fresh or kept, also those that are over by now. */
    var warnings: Map<String, List<WeatherWarning>> by state(emptyMap())
        private set

    /** The places whose forecast is on its way. */
    var loading: Set<String> by state(emptySet())
        private set

    /** Whether the last attempt to fetch failed (no connection, or the service): the app says so. */
    var offline: Boolean by state(false)
        private set

    /** The moment the ages ("Updated 5 min ago") count to, set by [resume], [refresh] and [minutePassed]. */
    var now: Long by state(clock())
        private set

    /**
     * Another minute went by with the app on screen: the age of the forecast goes on. It stood
     * still before, and a page left open said "2 min ago" for as long as it was.
     */
    fun minutePassed() {
        now = clock()
    }

    /** The time now, from the model's clock, for what follows it by the minute (the day's scene). */
    fun clockNow(): Long = clock()

    /** The units the weather is written in, which the user picks on [WeatherScreen.Places]. */
    var units: WeatherUnits by state(WeatherUnits.read(settings[UNITS]))
        private set

    /** Writes the weather in [units] from now on, here and on the widgets. */
    fun useUnits(units: WeatherUnits) {
        this.units = units
        settings[UNITS] = units.line()
    }

    /** Which notifications the user turned on ([WeatherNotices]); none before that. */
    var notices: NoticeChoices by state(WeatherNotices.choices(settings))
        private set

    /** Whether the app can send notifications here: a platform that looks at the weather while the app is closed. */
    val canNotify: Boolean get() = planner != null

    /**
     * Sends the notifications of [choices] from now on. What is turned off goes from the screen
     * too, and is told anew when it is turned on again.
     */
    fun useNotices(choices: NoticeChoices) {
        val gone = WeatherNotices.turnedOff(notices, choices, settings)
        notices = choices
        WeatherNotices.keep(settings, choices)
        planner?.plan(choices, gone)
    }

    /**
     * What is to tell now about the place the app shows ([WeatherNotices.due]), from the forecast
     * kept; [zoneOffset] is how far the phone's clock is ahead of UTC, in seconds. It is told
     * once: the platform posts what this returns.
     */
    fun noticesDue(zoneOffset: Int): NoticesDue {
        val place = place ?: return NoticesDue(emptyList(), emptyList())
        now = clock()
        return WeatherNotices.due(notices, place, forecasts[place.id], warningsFor(place), units, settings, now, zoneOffset)
    }

    /** The search on [WeatherScreen.Places]. */
    var query: String by state("")
        private set

    /** What the search found; `null` while there is no search, or before it answered. */
    var results: List<Place>? by state(null)
        private set

    /** Whether the search could not reach the service. */
    var searchFailed: Boolean by state(false)
        private set

    private var searchJob: Job? = null

    init {
        val kept = HashMap<String, Forecast>()
        for (place in listOfNotNull(here) + places) {
            readKept(place)?.let { kept[place.id] = it }
        }
        forecasts = kept
        val keptWarnings = HashMap<String, List<WeatherWarning>>()
        for (place in listOfNotNull(here) + places) {
            readKeptWarnings(place)?.let { keptWarnings[place.id] = it }
        }
        warnings = keptWarnings
    }

    /**
     * The warnings for [place] that are in force or still to come at [now], the most severe
     * first, then the soonest.
     */
    fun warningsFor(place: Place): List<WeatherWarning> =
        warnings[place.id].orEmpty()
            .filter { it.activeOrComing(now) }
            .sortedWith(compareByDescending<WeatherWarning> { it.level }.thenBy { it.start })

    /** The phone's place (when known) and then the added places: what the app shows. */
    val shown: List<Place> get() = listOfNotNull(here) + places

    /** The place on [WeatherScreen.Home]: the one picked, else the first; `null` when there is none. */
    val place: Place? get() = shown.firstOrNull { it.id == selected } ?: shown.firstOrNull()

    /** Whether the app can find where the phone is (a platform that can ask for it). */
    val canLocate: Boolean get() = asker != null

    /**
     * The app is back on screen: looks whether the location may be read, finds the phone's
     * place when it may, and fetches what is older than [STALE_MILLIS].
     */
    fun resume() {
        now = clock()
        // The radar was open when Android dropped the activity, or is open for longer than it is good for.
        if (nav.top == WeatherScreen.Radar) openRadar()
        val asker = asker
        if (asker == null) {
            refresh(force = false)
            return
        }
        launch {
            val state = asker.ask(PermissionRequest(listOf(LOCATION), ask = false))[LOCATION]
            // A look cannot tell a refusal for good; keep what the last request found.
            if (!(state == PermissionState.Denied && location == PermissionState.DeniedForGood)) location = state
            if (state == PermissionState.Granted) locate() else refresh(force = false)
        }
    }

    /** Asks for the location (or, refused for good, opens the app's settings) and then finds the phone's place. */
    fun useLocation() {
        val asker = asker ?: return
        launch {
            if (location == PermissionState.DeniedForGood) {
                asker.openSettings()
                location = asker.ask(PermissionRequest(listOf(LOCATION), ask = false))[LOCATION]
            } else {
                location = asker.ask(PermissionRequest(listOf(LOCATION)))[LOCATION]
            }
            if (location == PermissionState.Granted) {
                locate()
                // Not found, and never before: the page with the button stays and says why.
                if (here == null) return@launch
                selected = Place.HERE
                settings[SELECTED] = Place.HERE
                nav.popTo { it == WeatherScreen.Home }
            }
        }
    }

    private suspend fun locate() {
        locating = true
        val found = try {
            platform.locate()
        } catch (e: Exception) {
            null
        }
        locating = false
        locateFailed = found == null
        if (found != null) {
            val place = found.copy(here = true)
            here = place
            settings[HERE] = place.line()
        }
        refresh(force = false)
    }

    /**
     * Fetches the forecasts of all places shown, or, without [force], only those older than
     * [STALE_MILLIS]. A place whose fetch fails keeps what it had, and [offline] says so.
     * With [only], that place alone: a look in the background asks for no more than it tells.
     */
    fun refresh(force: Boolean = true, only: Place? = null) {
        now = clock()
        val due = shown.filter { place ->
            if (only != null && place.id != only.id) return@filter false
            val forecast = forecasts[place.id]
            place.id !in loading && (force || forecast == null || now - forecast.fetched > STALE_MILLIS)
        }
        if (due.isEmpty()) return
        loading = loading + due.map { it.id }
        for (place in due) {
            launch {
                try {
                    val text = service.fetch(place)
                    val fetched = clock()
                    val forecast = OpenMeteo.read(text, fetched)
                    // The phone's place moves: keep its forecast under its own id, not where it was.
                    settings[KEPT + place.id] = "$fetched\n$text"
                    forecasts = forecasts + (place.id to forecast)
                    offline = false
                    fetchWarnings(place)
                } catch (e: Exception) {
                    if (e is kotlinx.coroutines.CancellationException) throw e
                    offline = true
                } finally {
                    loading = loading - place.id
                    now = clock()
                }
            }
        }
    }

    // The warnings come after the forecast: a place without a forecast has nowhere to show
    // them, and a failure keeps the ones kept, which say until when they hold.
    private suspend fun fetchWarnings(place: Place) {
        if (!warningService.covers(place)) return
        try {
            val text = warningService.fetch(place)
            val read = warningService.read(text)
            settings[KEPT_WARNINGS + place.id] = text
            warnings = warnings + (place.id to read)
        } catch (e: Exception) {
            if (e is kotlinx.coroutines.CancellationException) throw e
        }
    }

    /**
     * Shows the weather of the place chosen, whatever page the app was left on: a notification
     * about it was tapped.
     */
    fun showWeather() {
        nav.popTo { it == WeatherScreen.Home }
    }

    /** Shows [place] on [WeatherScreen.Home]. */
    fun select(place: Place) {
        selected = place.id
        settings[SELECTED] = place.id
        nav.popTo { it == WeatherScreen.Home }
    }

    /** Shows the place before or after the one on screen ([by] -1 or 1), as a swipe does. */
    fun step(by: Int) {
        val list = shown
        val at = list.indexOfFirst { it.id == place?.id }
        val next = list.getOrNull(at + by) ?: return
        selected = next.id
        settings[SELECTED] = next.id
    }

    /** Opens the list of places. */
    fun openPlaces() {
        nav.push(WeatherScreen.Places)
    }

    /** Whether there is a rain radar for the place on [WeatherScreen.Home]. */
    val hasRadar: Boolean get() = place?.let { radar?.covers(it) } ?: false

    /** Opens the rain radar around the place on [WeatherScreen.Home]. */
    fun openRadar() {
        val place = place ?: return
        val radar = radar?.takeIf { it.covers(place) } ?: return
        radar.open(place)
        if (nav.top != WeatherScreen.Radar) nav.push(WeatherScreen.Radar)
    }

    /** The app leaves the screen: nothing runs on behind it. */
    fun pause() {
        radar?.stop()
    }

    /** Back: closes the radar or the places (and their search), else leaves the app. */
    fun back(): Boolean {
        radar?.stop()
        if (query.isNotEmpty()) {
            search("")
            return true
        }
        return nav.pop()
    }

    /** Searches places named [text], a moment after the last keystroke. */
    fun search(text: String) {
        query = text
        searchJob?.cancel()
        searchFailed = false
        if (text.isBlank()) {
            results = null
            return
        }
        searchJob = launch {
            delay(SEARCH_DELAY_MILLIS)
            results = try {
                service.search(text)
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                searchFailed = true
                emptyList()
            }
        }
    }

    /** Adds [place] from the search (or picks it, when it is there already) and shows its weather. */
    fun add(place: Place) {
        if (places.none { it.id == place.id }) {
            places = places + place
            settings.setLines(PLACES, places.map { it.line() })
        }
        search("")
        select(place)
        refresh(force = false)
    }

    /** What was just taken off the list, and the way back. */
    val said = Said()

    /** Removes [place] from the list, with its kept forecast; [said] offers to put it back. */
    fun remove(place: Place) {
        val at = places.indexOfFirst { it.id == place.id }
        if (at < 0) return
        val keptForecast = settings[KEPT + place.id]
        val keptWarnings = settings[KEPT_WARNINGS + place.id]
        val forecast = forecasts[place.id]
        val warned = warnings[place.id]
        val wasSelected = selected == place.id
        places = places.filter { it.id != place.id }
        settings.setLines(PLACES, places.map { it.line() })
        settings.remove(KEPT + place.id)
        settings.remove(KEPT_WARNINGS + place.id)
        forecasts = forecasts - place.id
        warnings = warnings - place.id
        if (wasSelected) {
            selected = shown.firstOrNull()?.id ?: Place.HERE
            settings[SELECTED] = selected
        }
        val next = selected
        said.tell("${place.name} removed") {
            // Found and added again meanwhile, it is there already.
            if (places.any { it.id == place.id }) return@tell
            places = places.toMutableList().apply { add(at.coerceAtMost(size), place) }
            settings.setLines(PLACES, places.map { it.line() })
            settings[KEPT + place.id] = keptForecast
            settings[KEPT_WARNINGS + place.id] = keptWarnings
            if (forecast != null) forecasts = forecasts + (place.id to forecast)
            if (warned != null) warnings = warnings + (place.id to warned)
            // Shown again as well, unless another one was chosen since.
            if (wasSelected && selected == next) {
                selected = place.id
                settings[SELECTED] = selected
            }
            refresh(force = false)
        }
    }

    override fun release() {
        said.release()
        super.release()
    }

    /** How old [forecast] is, as the app says it: "Updated just now", "Updated 25 min ago". */
    fun age(forecast: Forecast): String {
        val minutes = ((now - forecast.fetched) / 60_000).coerceAtLeast(0)
        val ago = when {
            minutes < 2 -> return "Updated just now"
            minutes < 60 -> "$minutes min"
            minutes < 48 * 60 -> "${minutes / 60} h"
            else -> "${minutes / (24 * 60)} days"
        }
        return "Updated $ago ago"
    }

    private fun readKept(place: Place): Forecast? {
        val kept = settings[KEPT + place.id] ?: return null
        val fetched = kept.substringBefore('\n').toLongOrNull() ?: return null
        return try {
            OpenMeteo.read(kept.substringAfter('\n'), fetched)
        } catch (e: Exception) {
            null
        }
    }

    private fun readKeptWarnings(place: Place): List<WeatherWarning>? {
        if (!warningService.covers(place)) return null
        val kept = settings[KEPT_WARNINGS + place.id] ?: return null
        return try {
            warningService.read(kept)
        } catch (e: Exception) {
            null
        }
    }

    companion object {
        /** Android's coarse location: a few kilometres are enough for the weather. */
        const val LOCATION = "android.permission.ACCESS_COARSE_LOCATION"

        /** A forecast older than this is fetched again when the app comes back: half an hour. */
        const val STALE_MILLIS = 30 * 60_000L

        /** How long the search waits after a keystroke. */
        const val SEARCH_DELAY_MILLIS = 350L

        private const val PLACES = "places"
        private const val HERE = "here"
        private const val SELECTED = "selected"
        private const val UNITS = "units"
        private const val SCENE_PERSON = "scene-person"
        private const val KEPT = "forecast-"
        private const val KEPT_WARNINGS = "warnings-"
    }
}
