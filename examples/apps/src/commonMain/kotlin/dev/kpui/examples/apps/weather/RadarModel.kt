package dev.kpui.examples.apps.weather

import dev.kpui.Entity
import dev.kpui.Image
import dev.kpui.View
import dev.kpui.examples.apps.maps.GeoPoint
import dev.kpui.examples.apps.maps.MapCamera
import dev.kpui.examples.apps.maps.MapDefaults
import dev.kpui.examples.apps.maps.MapHttp
import dev.kpui.examples.apps.maps.MapTiles
import dev.kpui.examples.apps.maps.TileNames
import dev.kpui.examples.apps.maps.TilePicture
import dev.kpui.examples.apps.maps.TileStore
import dev.kpui.examples.apps.maps.VectorTiles
import dev.kpui.examples.platform.systemClock
import dev.kpui.examples.platform.systemLanguage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay

/**
 * The rain radar of the weather app: the [rain] around a place, the moment of it that is shown
 * ([step]), and where on the map one looks ([camera]).
 *
 * An answer of a service can be a megabyte, so the radar is fetched when its page opens
 * ([open]) and not with the forecasts, and again only when it is older than [STALE_MILLIS].
 */
class RadarModel(
    /** Where the rain comes from, a service for each part of the world; see [RadarService.of]. */
    private val services: List<RadarService>,
    private val clock: () -> Long = systemClock::now,
    /** The map under the rain; told what to call when it has new names to show. `null` for no map. */
    tiles: ((onNews: () -> Unit) -> MapTiles)? = null,
    /** Where answers are read, which takes a phone some tenths of a second. */
    private val worker: CoroutineDispatcher = Dispatchers.Default,
) : Entity(), WeatherRadar {
    /** A radar with one [service]. */
    constructor(
        service: RadarService,
        clock: () -> Long = systemClock::now,
        tiles: ((onNews: () -> Unit) -> MapTiles)? = null,
        worker: CoroutineDispatcher = Dispatchers.Default,
    ) : this(listOf(service), clock, tiles, worker)

    /** Counts what the map's tiles had to tell: names to write over them, a credit. */
    var news: Int by state(0)
        private set

    /** The map under the rain. */
    val tiles: MapTiles? = tiles?.invoke { news++ }

    /** Whom the map is owed to. */
    val mapCredit: String?
        get() = tiles?.let { it.credit ?: MapDefaults.CREDIT }

    /** The place the page is about; `null` before it was opened. */
    override var place: Place? by state(null)
        private set

    /** The rain around [place]; `null` until it is there. */
    var rain: RadarMap? by state(null)
        private set

    /** Whether the rain is on its way. */
    var loading: Boolean by state(false)
        private set

    /** Whether the last attempt to fetch it failed. */
    var failed: Boolean by state(false)
        private set

    /** Which moment of [rain] is shown. */
    var step: Int by state(0)
        private set

    /** Whether the moments run by themselves, up to the last one. */
    var playing: Boolean by state(false)
        private set

    /** Where on the map one looks. */
    var camera: MapCamera by state(MapCamera(0.5, 0.5, ZOOM))
        private set

    /** Whether the map was moved away from the place. */
    val moved: Boolean get() = place?.let { camera != home(it) } ?: false

    /** The place on the map. */
    val point: GeoPoint? get() = place?.let { GeoPoint(it.latitude, it.longitude) }

    private var fetched = 0L
    private var fetching: Job? = null
    private var running: Job? = null

    /** The service that knows the rain around [place]; `null` before the page was opened. */
    val service: RadarService? get() = place?.let { RadarService.of(services, it) }

    /** Whether the radar has anything to show for [place]. */
    override fun covers(place: Place): Boolean = RadarService.of(services, place) != null

    /** Shows the rain around [place], fetching it unless what is there is of this place and fresh. */
    override fun open(place: Place) {
        // The phone's own place keeps its name while it moves.
        val same = this.place?.let { it.latitude == place.latitude && it.longitude == place.longitude } == true
        if (same && loading) return
        this.place = place
        if (!same) {
            rain = null
            camera = home(place)
        }
        if (same && rain != null && clock() - fetched < STALE_MILLIS) return
        fetch(place)
    }

    /** Fetches the rain once more, after it could not be had. */
    fun retry() {
        place?.let(::fetch)
    }

    private fun fetch(place: Place) {
        stop()
        fetching?.cancel()
        val service = RadarService.of(services, place) ?: return
        loading = true
        failed = false
        fetching = launch {
            try {
                val read = service.rain(place, worker)
                fetched = clock()
                rain = read
                step = 0
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // Rain of an hour ago says nothing about now.
                rain = null
                failed = true
            }
            loading = false
        }
    }

    /** Shows the moment [step] and stops the run. */
    fun show(step: Int) {
        stop()
        this.step = step.coerceIn(0, last)
    }

    /** Lets the moments run from the one shown to the last, or from the first when it is there already. */
    fun play() {
        if (playing || rain == null) return
        if (step == last) step = 0
        playing = true
        // Moments five minutes apart go by faster than quarters of an hour: the same weather in the same time.
        val times = rain?.times
        val apart = if (times != null && times.size > 1) times[1] - times[0] else Forecast.QUARTER
        val each = (STEP_MILLIS * apart / Forecast.QUARTER).coerceIn(LEAST_STEP_MILLIS, STEP_MILLIS)
        running = launch {
            while (step < last) {
                delay(each)
                step++
            }
            playing = false
        }
    }

    /** Stops the run where it is. */
    override fun stop() {
        running?.cancel()
        playing = false
    }

    override fun view(forecast: () -> Forecast?): View = RadarView(this, forecast)

    private val last: Int get() = (rain?.times?.size ?: 1) - 1

    /** Moves the map by [dx] and [dy] pixels, as far as there is rain to see. */
    fun panBy(dx: Float, dy: Float) {
        camera = kept(camera.moved(dx, dy))
    }

    /** Zooms by [levels], the point [focusX], [focusY] pixels from the map's middle staying where it is. */
    fun zoomBy(levels: Float, focusX: Float, focusY: Float) {
        camera = kept(camera.zoomed((camera.zoom + levels).coerceIn(LEAST_ZOOM, MOST_ZOOM), focusX, focusY))
    }

    /** Back to the place. */
    fun center() {
        place?.let { camera = home(it) }
    }

    private fun home(place: Place) = MapCamera(GeoPoint(place.latitude, place.longitude), ZOOM)

    // The middle of the view stays on the radar's map: past it there is nothing to see.
    private fun kept(camera: MapCamera): MapCamera {
        val rain = rain ?: return camera
        return camera.copy(
            x = camera.x.coerceIn(rain.left, rain.left + rain.columns * rain.cell),
            y = camera.y.coerceIn(rain.top, rain.top + rain.rows * rain.cell),
        )
    }

    /**
     * What the radar says about the place itself, on the clock of its [forecast]: "Rain here
     * from 14:45", "Rain here until 15:15", "No rain here until 17:00". `null` without rain
     * to go by.
     */
    fun line(forecast: Forecast): String? {
        val rain = rain ?: return null
        val point = point ?: return null
        val wet = BooleanArray(rain.times.size) { rain.at(point, it) >= RainBand.Trace.least }
        val end = forecast.clock(rain.times.last())
        if (!wet[0]) {
            val from = wet.indexOf(true)
            // What fell up to a time began to fall a step before it.
            return if (from < 0) "No rain here until $end" else "Rain here from ${forecast.clock(rain.times[from - 1])}"
        }
        val dry = wet.indexOf(false)
        return if (dry < 0) "Rain here until $end or longer" else "Rain here until ${forecast.clock(rain.times[dry - 1])}"
    }

    companion object {
        /**
         * The map under the rain, as the maps app draws it: OpenFreeMap's vector tiles through
         * [http], kept in [store] (the maps app's, where it has one) and drawn by [draw].
         */
        fun ground(
            http: MapHttp,
            store: TileStore?,
            draw: (TilePicture) -> Image?,
            language: String = systemLanguage,
        ): (onNews: () -> Unit) -> MapTiles = { onNews ->
            VectorTiles(
                MapDefaults.VECTOR_TILES, http, store, draw, language = language, onNames = onNews,
                known = TileNames.of(MapDefaults.VECTOR_TILES, language),
            )
        }

        /** Radar older than this is fetched again when its page opens: the service has a new one every quarter of an hour. */
        const val STALE_MILLIS = 10 * 60_000L

        /** How long a moment shows while they run, when they are a quarter of an hour apart. */
        const val STEP_MILLIS = 600L

        // And when they are less apart, at least.
        private const val LEAST_STEP_MILLIS = 200L

        /** How near the map is at first: some 80 km across a phone. */
        const val ZOOM = 9f

        private const val LEAST_ZOOM = 8f
        private const val MOST_ZOOM = 13f
    }
}
