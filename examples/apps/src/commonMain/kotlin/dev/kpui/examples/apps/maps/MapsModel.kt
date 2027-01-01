package dev.kpui.examples.apps.maps

import dev.kpui.Entity
import dev.kpui.Image
import dev.kpui.Kpui
import dev.kpui.MotionPreference
import dev.kpui.Nav
import dev.kpui.PermissionRequest
import dev.kpui.PermissionState
import dev.kpui.SettingsStore
import dev.kpui.SystemAppearance
import dev.kpui.examples.apps.PlatformAsker
import dev.kpui.examples.apps.SavedFormat
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import java.time.ZoneId
import java.util.Locale
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max

/** The maps app's screens. */
enum class MapsScreen {
    /** The map, with the search over it. */
    Map,

    /** Where the tiles and the search come from, and whom the map is owed to. */
    Settings,
}

/**
 * Where the phone is, to how many metres the phone is sure of it (0 when it does not say), the
 * way it is moving in degrees clockwise from north, where it says ([bearing], `null` while it
 * stands still or does not know), and how fast, in metres a second ([speed], `null` when
 * unknown).
 */
class MapFix(val point: GeoPoint, val accuracy: Float = 0f, val bearing: Float? = null, val speed: Float? = null) {
    /** The place [share] (0 to 1) of the way from here to [to], as sure as that much of the way makes it. */
    fun towards(to: MapFix, share: Float): MapFix = MapFix(
        GeoPoint(
            point.latitude + (to.point.latitude - point.latitude) * share,
            point.longitude + (to.point.longitude - point.longitude) * share,
        ),
        accuracy + (to.accuracy - accuracy) * share,
        to.bearing,
        to.speed,
    )
}

/** What only the platform can do for the maps app. */
interface MapsPlatform {
    /**
     * Starts telling where the phone is, [onFix] on the UI thread for every new place, until
     * what it returns is closed. Called only once the location may be read.
     */
    fun follow(onFix: (MapFix) -> Unit): AutoCloseable

    /**
     * Starts telling which way the phone points ([Compass.heading], from true north), [onHeading]
     * on the UI thread with each reading and its time in milliseconds of any steady clock, some
     * ten times a second, until what it returns is closed; `null` (the default) where there is
     * no compass. The readings may tremble: [MapsModel] smooths them. It asks only while the
     * phone's place shows and its direction is not already known from how it moves.
     */
    fun compass(onHeading: (degrees: Float, atMillis: Long) -> Unit): AutoCloseable? = null

    /**
     * Shows [glance], where a journey stands, outside the app (a notification that stays), and
     * keeps the app running for it with nobody looking; `null` takes it away. Called whenever
     * the words change, for the first time while the app is on screen and may read the location.
     * Returns whether the app keeps running; `false` (the default) where there is no such thing,
     * and the journey then rests while the app is not on screen.
     */
    fun accompany(glance: JourneyGlance?): Boolean = false

    /** What the user has to allow for [accompany] to be seen; `null` for nothing. Asked for at a journey's start. */
    val accompanyPermission: String? get() = null

    /**
     * [follow] while [accompany] keeps the app running and nobody sees the map: a new place
     * every [everyMillis] or so is enough, and the phone may save what it can.
     */
    fun followUnseen(everyMillis: Long, onFix: (MapFix) -> Unit): AutoCloseable = follow(onFix)

    /**
     * Calls [onWake] at [atMillis] by the clock, also when the phone sleeps by then: underground
     * no new place wakes it. `null` where that cannot be; closing it calls it off.
     */
    fun wakeAt(atMillis: Long, onWake: () -> Unit): AutoCloseable? = null

    /** Opens [link] (a `geo:` link or a web page) in whatever app the system has for it; `false` when none took it. */
    fun open(link: String): Boolean

    /**
     * Decodes a tile's bytes into its picture for the dark map, drawn through [DarkMap.matrix]
     * with the platform's colour filter; `null` (the default) where the platform has none, and
     * the map dims its light tiles instead. Called off the UI thread.
     */
    val darkTiles: ((ByteArray) -> Image?)? get() = null

    /**
     * Draws a tile of the vector map: [TilePicture]'s shapes and names, in their order, into a
     * picture of its size. `null` (the default) where the platform cannot; the map then takes
     * pictures from a server instead ([MapDefaults.TILES]). Called off the UI thread.
     */
    val drawTiles: ((TilePicture) -> Image?)? get() = null
}

/**
 * One thing that changes many times a second. A view renders again when anything changed of an
 * entity it read, so what moves is kept apart from [MapsModel]: a map that glides under its
 * buttons does not render them.
 */
private class Shown<T>(first: T) : Entity() {
    var value: T by state(first)
}

/**
 * The maps app of APPS-ROADMAP.md (W8): a map of OpenStreetMap's tiles that a finger drags and
 * two fingers zoom, a search by name, the phone's own place, and places other apps send as
 * `geo:` links.
 *
 * The model holds the [camera] and moves it: [panBy] and [zoomBy] under the fingers, [fling]
 * and [zoomTo] on their own afterwards, a frame at a time. Tiles and search come from the
 * servers named in the settings ([tileServer], [searchServer]) through [http]; either can be
 * changed or emptied there, which is how the servers' operators ask apps to be built. What
 * their usage policies ask beyond that is kept in [WebTiles], [Nominatim] and
 * [PlaceSuggestions]; here it is that Nominatim is asked only when [submit] sends the words
 * off, while the suggestions for what is being typed ([type]) come from the route server.
 */
class MapsModel(
    private val http: MapHttp,
    private val store: TileStore? = null,
    private val settings: SettingsStore = SettingsStore.inMemory(),
    private val platform: MapsPlatform? = null,
    private val asker: PlatformAsker? = null,
    private val clock: () -> Long = System::currentTimeMillis,
    private val language: String = Locale.getDefault().language,
    zone: ZoneId = ZoneId.systemDefault(),
) : Entity() {
    // Before anything below reads them.
    init { SavedFormat.open(settings, SavedFormat.MAPS) }

    /** The screens, [MapsScreen.Map] at the bottom. */
    val nav = Nav(MapsScreen.Map)

    /** What the map shows. */
    var camera: MapCamera
        get() = shownCamera.value
        private set(value) {
            shownCamera.value = value
            val away = value.bearing != 0f
            if (away != turned) {
                turned = away
                // A turned map's tiles are other pictures, without their streets' names: the
                // ones of before lie under them until they have had the time to be drawn.
                changing = true
                changed?.cancel()
                changed = launch {
                    delay(SWAP_MILLIS)
                    changing = false
                }
            }
        }

    private val shownCamera = Shown(savedCamera())

    /**
     * Whether another way than north is up. Apart from [camera], so that the buttons over the
     * map, which show a compass then, are not rendered at every step of a drag.
     */
    var turned: Boolean by state(false)
        private set

    /**
     * Whether [turned] has just changed. A turned map's tiles are other pictures than the ones
     * with north up ([MapTiles.picture]), and the ones of before then lie under the new ones
     * until those have had the time to be drawn, instead of the bare ground.
     */
    var changing: Boolean by state(false)
        private set

    private var changed: Job? = null

    /**
     * Whether a journey turns the map so that the way the phone goes is up. The compass turns
     * it off ([north]), the crosshair on again ([locate]).
     */
    var turning: Boolean by state(true)
        private set

    /**
     * Whether the map turns with the phone outside a journey: the crosshair pressed once more
     * while the map already follows the phone. The compass, the crosshair and a finger that
     * moves the map away end it.
     */
    var headingUp: Boolean by state(false)
        private set

    /**
     * Which way the phone points, or goes where it moves too fast to be carried by a walker
     * ([RIDE_SPEED]): in a tram a phone points anywhere, and steel is around it. Degrees
     * clockwise from north; `null` while nothing says.
     */
    var facing: Float?
        get() = shownFacing.value
        private set(value) {
            shownFacing.value = value
        }

    private val shownFacing = Shown<Float?>(null)

    /** Whether the phone has ever said which way it points: the map can turn with it then. */
    var canTurn: Boolean by state(false)
        private set

    /**
     * Where the map comes from unless the settings say otherwise: OpenFreeMap's vector tiles,
     * drawn here, where the platform can draw them, else OpenStreetMap's own pictures.
     */
    val defaultTiles: String get() = if (platform?.drawTiles != null) MapDefaults.VECTOR_TILES else MapDefaults.TILES

    /**
     * The tile server's address: with `{z}`, `{x}` and `{y}` in it for the tiles themselves, or
     * a TileJSON's that names vector tiles; empty for none.
     */
    var tileServer: String by state(savedTiles())
        private set

    /** The search server's address; empty for none. */
    var searchServer: String by state(settings[SEARCH] ?: MapDefaults.SEARCH)
        private set

    /** The route server's address (MOTIS, as Transitous runs it); empty for none. */
    var routeServer: String by state(settings[ROUTES] ?: MapDefaults.ROUTES)
        private set

    /** Where routes come from; `null` when the settings name no server. */
    var routes: RouteSource? by state(null)
        private set

    /** Where the pictures come from; `null` when the settings name no usable server. */
    var tiles: MapTiles? by state(null)
        private set

    /** What is wrong with the tiles, in words for the map's edge; `null` while all is well. */
    var trouble: String? by state(null)
        private set

    /**
     * The level whose tiles stay under the map after zooming in from it: until the closer
     * tiles have come, the map is soft instead of empty. They were on screen a moment ago, so
     * showing them asks the server for nothing; a drag or a jump elsewhere takes them away.
     */
    var backdrop: Int? by state(null)
        private set

    /** The search the map's field and the directions' fields send words to; `null` when the settings name none. */
    internal var placeSearch: MapSearch? = null
        private set

    /** Who suggests places while words are typed; `null` when that is switched off, or no server can. */
    internal var suggestions: PlaceSuggestions? = null
        private set

    /** Counts the times failed tiles were given another try; the map reads it to ask for them again. */
    var retries: Int by state(0)
        private set

    /** Counts the times the tiles brought new names to write over them ([MapTiles.names]); the map reads it to write them. */
    var names: Int by state(0)
        private set

    // Whom the tiles are owed to in their server's own words, once it said so.
    private var tileCredit: String? by state(null)

    // The map's box, as the view last laid it out: what a place's box is fitted into.
    private var width = 390f
    private var height = 700f

    // What the directions' panels cover of the map's box, from its left, top and bottom edges.
    private var coverLeft = 0f
    private var coverTop = 0f
    private var coverBottom = 0f
    private var coverRight = 0f

    // The route the map was last fitted to, until the user moves the map themselves: the panels
    // may be laid out only after the route came, and it is fitted again then.
    private var fitted: GeoBox? = null
    private var fittedZoom = MapCamera.MAX_ZOOM

    // Where the map was before a line's way was shown on it.
    private var beforeWay: MapCamera? = null

    // ---- search ----

    /** The words in the search field. */
    var query: String by state("")
        private set

    /** Whether the search's panel is open under its field. */
    var searchOpen: Boolean by state(false)
        private set

    // What was found for them.
    private val finder = PlaceFinder(this)

    /** Whether an answer is on its way. */
    val searching: Boolean get() = finder.searching

    /** The places found for the words in the field; `null` while there are none. */
    val results: List<MapPlace>? get() = finder.results

    /** Why there are no results, in words; `null` when there is nothing to say. */
    val searchNote: String? get() = finder.note

    /**
     * Whether places are suggested while words are typed, which sends them to the route server.
     * Until the user decides, only with the map's own search: who put in a server of their own
     * is asked before another one learns what they look for.
     */
    var suggesting: Boolean by state(suggestsBy(searchServer))
        private set

    private fun suggestsBy(server: String): Boolean = settings.boolean(SUGGEST) ?: (server == MapDefaults.SEARCH)

    /** The places chosen from earlier searches, the last one first. */
    var recents: List<MapPlace> by state(settings.lines(RECENTS).mapNotNull(MapPlace::ofLine))
        private set

    /** Whom [results] are owed to. */
    val searchCredit: String? get() = finder.credit

    /** Where places are looked for first: the map's middle, once it shows less than a country. */
    internal val searchNear: GeoPoint? get() = if (camera.zoom >= NEAR_ZOOM) camera.center else null

    /** The places chosen before that [typed] may mean, the last one first. */
    fun recentsFor(typed: String): List<MapPlace> = recents.filter { it.matches(typed) }.take(MAX_MATCHING)

    // ---- the place shown ----

    /** The place with the marker and the card; `null` for none. */
    var place: MapPlace? by state(null)
        private set

    // ---- where the phone is ----

    /** Whether the location may be read; `null` until [resume] or [locate] looked. */
    var location: PermissionState? by state(null)
        private set

    /** Where the phone is, by its last word. */
    var fix: MapFix? by state(null)
        private set

    /**
     * Where the phone's dot is drawn. The phone says where it is every second or two; the dot
     * glides from one place to the next in that time instead of jumping ([glideTo]), and so
     * does the map that follows it. Whatever reckons with where the phone is reads [fix].
     */
    var here: MapFix?
        get() = shownHere.value
        private set(value) {
            shownHere.value = value
        }

    private val shownHere = Shown<MapFix?>(null)

    /** Whether the phone is being asked where it is. */
    var locating: Boolean by state(false)
        private set

    /** Whether the map keeps the phone's place in its middle; a drag ends that. */
    var following: Boolean by state(false)
        private set

    /** Whether this platform can say where the phone is at all. */
    val canLocate: Boolean get() = platform != null && asker != null

    /** Whether places can be handed to other apps. */
    val canOpenElsewhere: Boolean get() = platform != null

    /** The way from one place to another; open with [Directions.start]. */
    val directions = Directions(this, clock, zone)

    /** A route being travelled; started from a route's details with [Journey.start]. */
    val journey = Journey(this, clock, settings)

    /** What leaves the stop on the card. */
    val departures = Departures(this, clock, zone)

    /** The places the user saved: home, work and any other. */
    val savedPlaces = SavedPlaces(settings)

    /** The routes saved for where there is no connection. */
    val savedRoutes = SavedRoutes(settings, clock)

    /** The map along the route shown in detail, saved for where there is no connection. */
    val offline = OfflineMap(this)

    /** Whether there is a place on the disk for the map's tiles. */
    internal val keepsTiles: Boolean get() = store != null

    private var wanted = settings.boolean(LOCATING) ?: false
    private var updates: AutoCloseable? = null

    // Whether anybody sees the map, and whether the platform keeps a journey going without.
    internal var seen = true
        private set
    private var accompanied = false

    // How often the phone is asked where it is while nobody looks; 0 while somebody does.
    private var unseenPace = 0L

    // The alarm for the exit of a ride nobody looks at, and when it goes off; 0 without one.
    private var alarm: AutoCloseable? = null
    private var alarmAt = 0L

    // The compass, while it is listened to, and what it says made steady.
    private var compass: AutoCloseable? = null
    private val headings = HeadingFilter()

    // On a ride: from the first fix at a ride's speed until [RIDE_REST] after the last.
    private var ride: Job? = null
    private var motion: Job? = null
    private var turn: Job? = null

    // The dot on its way to [fix], and when that came by [clock].
    private var gliding: Job? = null
    private var fixedAt = 0L

    // Whether the phone was not asked for a while: the dot has no way from where it was then.
    private var lost = false

    // Where [turn] ends.
    private var aim = 0f
    private var restJob: Job? = null
    private var lastRetry = 0L

    init {
        connect()
        journey.restore()
    }

    // -----------------------------------------------------------------------------------------
    // The camera
    // -----------------------------------------------------------------------------------------

    /** The map's box is [width] × [height] pixels; the view says so when it lays the map out. */
    fun viewport(width: Float, height: Float) {
        if (width > 0f && height > 0f) {
            this.width = width
            this.height = height
        }
    }

    /** A finger or the mouse went down on the map: whatever moved on its own stops. */
    fun press() {
        motion?.cancel()
        motion = null
        fitted = null
        twisted = 0f
        twisting = false
    }

    /** The map is dragged by [dx] and [dy] pixels. */
    fun panBy(dx: Float, dy: Float) {
        if (dx == 0f && dy == 0f) return
        letGo()
        backdrop = null
        camera = camera.moved(dx, dy)
    }

    /** Zooms by [levels] (1 doubles the size) about the point [focusX], [focusY] pixels from the box's middle. */
    fun zoomBy(levels: Float, focusX: Float = 0f, focusY: Float = 0f) {
        if (levels == 0f) return
        // Zooming about another point than the middle moves the middle away from the phone's place.
        if (focusX != 0f || focusY != 0f) letGo()
        zoom(camera.zoomed(camera.zoom + levels, focusX, focusY))
    }

    // How far the two fingers on the map have turned, in degrees, and whether the map turns with them.
    private var twisted = 0f
    private var twisting = false

    /**
     * Two fingers moved the map by [dx] and [dy] pixels, zoomed it by [levels] and turned by
     * [degrees], clockwise, about the point between them. The map turns with them once they
     * turned by [TWIST_SLOP] in all: two fingers that only zoom never keep quite level.
     */
    fun pinchBy(dx: Float, dy: Float, levels: Float, focusX: Float, focusY: Float, degrees: Float = 0f) {
        letGo()
        var next = camera.moved(dx, dy).zoomed(camera.zoom + levels, focusX, focusY)
        twisted += degrees
        if (twisting) {
            next = next.turned(next.bearing - degrees, focusX, focusY)
        } else if (abs(twisted) >= TWIST_SLOP) {
            // From here on, without a jump by what was turned so far.
            twisting = true
            turn?.cancel()
            turn = null
        }
        zoom(next)
    }

    /** The two fingers lifted: a map turned to almost north goes all the way. */
    fun pinchEnded() {
        if (twisting) turnEnded() else settle()
        twisting = false
    }

    /** The mouse turned the map by [degrees], clockwise, around its middle. */
    fun turnBy(degrees: Float) {
        if (degrees == 0f) return
        letGo()
        turn?.cancel()
        turn = null
        camera = camera.turned(camera.bearing - degrees)
    }

    /** The mouse let go of the map it turned: one turned to almost north goes all the way. */
    fun turnEnded() {
        if (abs(Compass.turn(camera.bearing, 0f)) < NORTH_SNAP) turnTo(0f)
        settle()
    }

    // The map is moved away from the phone's place, and no longer goes or turns with it.
    private fun letGo() {
        following = false
        headingUp = false
    }

    // Takes a camera that differs in its zoom, and keeps or drops the tiles of the level left.
    private fun zoom(next: MapCamera) {
        val before = Math.round(camera.zoom)
        val after = Math.round(next.zoom)
        if (after > before) backdrop = before else if (after < before) backdrop = null
        camera = next
    }

    /** The finger lifted at [velocityX] and [velocityY] pixels a second: the map glides on and slows down. */
    fun fling(velocityX: Float, velocityY: Float) {
        press()
        if (hypot(velocityX, velocityY) < MIN_FLING) {
            settle()
            return
        }
        motion = launch {
            var vx = velocityX
            var vy = velocityY
            while (hypot(vx, vy) >= END_FLING) {
                delay(FRAME_MILLIS)
                camera = camera.moved(vx * FRAME_MILLIS / 1000f, vy * FRAME_MILLIS / 1000f)
                vx *= FRICTION
                vy *= FRICTION
            }
            motion = null
            settle()
        }
    }

    /** Glides to the zoom [target] about the point [focusX], [focusY] pixels from the box's middle. */
    fun zoomTo(target: Float, focusX: Float = 0f, focusY: Float = 0f) {
        press()
        if (focusX != 0f || focusY != 0f) letGo()
        val from = camera
        val to = target.coerceIn(MapCamera.MIN_ZOOM, MapCamera.MAX_ZOOM)
        if (to == from.zoom) return
        motion = launch {
            var elapsed = 0L
            while (elapsed < ZOOM_MILLIS) {
                delay(FRAME_MILLIS)
                elapsed += FRAME_MILLIS
                val t = (elapsed.toFloat() / ZOOM_MILLIS).coerceAtMost(1f)
                // Fast at first, slowing into place.
                val eased = 1f - (1f - t) * (1f - t)
                zoom(from.zoomed(from.zoom + (to - from.zoom) * eased, focusX, focusY))
                // The dot may be gliding meanwhile, and lies off the middle under a panel.
                here?.let { if (following) centreOn(it.point, camera.zoom) }
            }
            motion = null
            settle()
        }
    }

    /** One level closer or, with [by] below 0, further away. */
    fun zoomStep(by: Int) = zoomTo(Math.round(camera.zoom).toFloat() + by)

    /**
     * The map came to rest: remembers where, and gives tiles that failed another try (a
     * connection that was gone may be back), not more often than every [RETRY_MILLIS].
     */
    fun settle() {
        settings[CAMERA] = "${camera.x}\t${camera.y}\t${camera.zoom}"
        retry(force = false)
    }

    /** Like [settle], a moment after the last call: a wheel turns in many small steps. */
    fun rest() {
        restJob?.cancel()
        restJob = launch {
            delay(REST_MILLIS)
            settle()
        }
    }

    private fun retry(force: Boolean) {
        val tiles = tiles ?: return
        val now = clock()
        if (!force && now - lastRetry < RETRY_MILLIS) return
        var any = false
        for (placed in camera.tiles(camera.coveredWidth(width, height), camera.coveredHeight(width, height), tiles.maxLevel)) {
            // The light picture and the dark one are two.
            for (dark in BOTH) {
                val key = tiles.picture(placed.tile, dark, 0f, turned).key
                if (Kpui.images.hasFailed(key)) {
                    Kpui.images.forget(key)
                    any = true
                }
            }
        }
        if (any) {
            lastRetry = now
            retries++
        }
    }

    private fun savedCamera(): MapCamera {
        val parts = settings[CAMERA]?.split('\t')
        val x = parts?.getOrNull(0)?.toDoubleOrNull()
        val y = parts?.getOrNull(1)?.toDoubleOrNull()
        val zoom = parts?.getOrNull(2)?.toFloatOrNull()
        // The first start shows the world.
        return if (x == null || y == null || zoom == null) MapCamera(GeoPoint(30.0, 10.0), 2f) else MapCamera.at(x, y, zoom)
    }

    // -----------------------------------------------------------------------------------------
    // Places
    // -----------------------------------------------------------------------------------------

    /** Shows [shown] with a marker and a card, the map on it; at [zoom] when given, else as large as the place is. */
    fun show(shown: MapPlace, zoom: Float? = null) {
        press()
        turn?.cancel()
        turn = null
        letGo()
        backdrop = null
        place = shown
        val box = shown.box
        camera = when {
            zoom != null -> MapCamera(shown.point, zoom)
            box != null -> MapCamera.fitting(box, width, height)
            else -> MapCamera(shown.point, max(camera.zoom, MapCamera.PLACE_ZOOM))
        }
        settle()
    }

    /**
     * The station or stop drawn on the map within a fingertip of [dx] and [dy], pixels from the
     * box's middle, or whose name lies there; `null` for none, and on tiles that are pictures,
     * whose names nobody knows.
     */
    fun stopAt(dx: Float, dy: Float): MapPlace? {
        val tiles = tiles ?: return null
        val world = Mercator.worldSize(camera.zoom)
        var best: MapLabel? = null
        var nearest = Float.MAX_VALUE
        for (label in tiles.names(camera, camera.coveredWidth(width, height), camera.coveredHeight(width, height))) {
            if (label.transit == null) continue
            val east = ((label.x - camera.x) * world).toFloat()
            val south = ((label.y - camera.y) * world).toFloat()
            val x = dx - camera.screenX(east, south)
            val y = dy - camera.screenY(east, south)
            // To the right of the mark stands the name; how wide it is only the view knows, and
            // half its size a letter is near enough for a finger.
            val name = if (label.named) label.beside + label.text.length * label.size * 0.5f else label.marksEnd - label.mark / 2f
            val beside = if (x > 0f) (x - name).coerceAtLeast(0f) else x
            val away = hypot(beside, y)
            if (away <= TAP_REACH && away < nearest) {
                nearest = away
                best = label
            }
        }
        return best?.place()
    }

    /**
     * A tap on the map at [dx] and [dy], pixels from the box's middle: on a stop, its card opens
     * with what leaves it, and the map glides up when the card would cover the stop. Whether
     * there was one.
     */
    fun tapStop(dx: Float, dy: Float): Boolean {
        if (!canOpenStops) return false
        openStop(stopAt(dx, dy) ?: return false)
        return true
    }

    /** Whether a tap on a stop opens its card: not while a way is chosen or travelled, and only with a server that knows what leaves it. */
    val canOpenStops: Boolean get() = !directions.open && !journey.active && routes != null

    /** Opens the card of [stop], one drawn on the map: what [tapStop] does with the stop it finds. */
    internal fun openStop(stop: MapPlace) {
        place = stop
        departures.open(stop)
        uncover(stop.point, stopCard(height))
    }

    // Moves the map when a card would lie, [card] pixels tall or in a column beside it, over [point].
    private fun uncover(point: GeoPoint, card: Float) {
        if (DirectionsPanels.beside(width, height)) {
            val under = DirectionsPanels.column(width) + 12f + STOP_ROOM - width / 2f - camera.screenX(point)
            if (under > 0f) glide(under, 0f)
        } else {
            val under = camera.screenY(point) - (height / 2f - card - STOP_ROOM)
            if (under > 0f) glide(0f, -under)
        }
    }

    /** The saved places whose signs the map shows: from a town's size on, or home and work would lie on each other. */
    internal val savedOnMap: List<SavedPlace> get() = if (camera.zoom >= SAVED_ZOOM) savedPlaces.list else emptyList()

    /** Whether a tap on the sign of a saved place opens its card: not while a way is chosen or travelled. */
    internal val canOpenSaved: Boolean get() = !directions.open && !journey.active

    /** A tap on the map at [dx] and [dy], as [tapStop] takes it, on the sign of a saved place: its card opens. */
    fun tapSaved(dx: Float, dy: Float): Boolean {
        if (!canOpenSaved) return false
        fun away(saved: SavedPlace) = hypot(dx - camera.screenX(saved.place.point), dy - camera.screenY(saved.place.point))
        openSaved(savedOnMap.minByOrNull(::away)?.takeIf { away(it) <= TAP_REACH } ?: return false)
        return true
    }

    /** Opens the card of [saved], whose sign is on the map. */
    internal fun openSaved(saved: SavedPlace) {
        if (saved.place.kind == PlaceKind.Stop && routes != null) return openStop(saved.place)
        place = saved.place
        uncover(saved.place.point, PLACE_CARD)
    }

    // Moves the map by [dx] and [dy] pixels, fast at first and slowing into place.
    private fun glide(dx: Float, dy: Float) {
        press()
        letGo()
        val from = camera
        motion = launch {
            var elapsed = 0L
            while (elapsed < ZOOM_MILLIS) {
                delay(FRAME_MILLIS)
                elapsed += FRAME_MILLIS
                val t = (elapsed.toFloat() / ZOOM_MILLIS).coerceAtMost(1f)
                val way = 1f - (1f - t) * (1f - t)
                camera = from.moved(dx * way, dy * way)
            }
            motion = null
            settle()
        }
    }

    /**
     * Puts a pin where the user pressed, [dx] and [dy] pixels from the box's middle; with the
     * directions open, the point is the end being typed, or the destination.
     */
    fun dropPin(dx: Float, dy: Float) {
        val point = camera.pointAt(dx, dy)
        if (directions.open) {
            directions.pickOnMap(point)
            return
        }
        place = MapPlace("Dropped pin", point.label(), point, kind = PlaceKind.Pin)
    }

    /** Opens the directions to the place on the card, or with no end chosen when there is none. */
    fun directionsTo(destination: MapPlace? = place) {
        nav.popTo { it == MapsScreen.Map }
        closeSearch()
        place = null
        directions.start(destination)
    }

    /**
     * The directions' panels and the map's buttons cover [left], [top], [bottom] and [right]
     * pixels of the map's box: a route is fitted into what is left. The view says so when it
     * lays them out.
     */
    fun cover(left: Float, top: Float, bottom: Float, right: Float = 0f) {
        if (left == coverLeft && top == coverTop && bottom == coverBottom && right == coverRight) return
        coverLeft = left
        coverTop = top
        coverBottom = bottom
        coverRight = right
        val known = here
        if (journey.active && following && known != null) {
            centreOn(known.point, camera.zoom)
        } else {
            fitted?.let { box ->
                // Fitting again is the panels' doing, not a choice to stop following.
                val keep = following
                fitRoute(box, fittedZoom)
                following = keep
            }
        }
    }

    /** Shows all of [box], a route, in the part of the map the directions' panels leave free. */
    internal fun fitRoute(box: GeoBox, maxZoom: Float = MapCamera.MAX_ZOOM) {
        press()
        // A route is shown whole with north up, as its list of steps reads.
        turn?.cancel()
        turn = null
        letGo()
        backdrop = null
        val fitting = MapCamera.fitting(box, (width - coverLeft - coverRight).coerceAtLeast(64f), (height - coverTop - coverBottom).coerceAtLeast(64f))
        val free = if (fitting.zoom > maxZoom) MapCamera(fitting.center, maxZoom) else fitting
        // The route's middle goes to the middle of the free part, not of the whole box.
        camera = free.moved((coverLeft - coverRight) / 2f, (coverTop - coverBottom) / 2f)
        settle()
        fitted = box
        fittedZoom = maxZoom
    }

    /**
     * Shows [box], the way of a line ahead of the stop on the card, in what the search bar, the
     * card and the buttons leave free. Unlike a route it is not fitted again: the card stands already.
     */
    internal fun showWay(box: GeoBox) {
        beforeWay = camera
        fitted = null
        if (DirectionsPanels.beside(width, height)) {
            cover(DirectionsPanels.column(width) + 24f, SEARCH_BAR, 0f, DirectionsPanels.BUTTONS)
        } else {
            cover(0f, SEARCH_BAR, stopCard(height), DirectionsPanels.BUTTONS)
        }
        fitRoute(box, WAY_ZOOM)
        fitted = null
    }

    /** The way is gone from the map: it goes back to the stop, as it was before. */
    internal fun leaveWay() {
        val before = beforeWay ?: return
        press()
        letGo()
        backdrop = null
        camera = before
        beforeWay = null
        settle()
    }

    // [point] in the middle of the part of the map the panels leave free. The buttons along
    // the right edge are no panel to move away from: on a phone the dot stays in the middle.
    private fun centreOn(point: GeoPoint, zoom: Float) {
        val dx = if (coverLeft > 0f) (coverLeft - coverRight) / 2f else 0f
        camera = MapCamera(point, zoom).turned(camera.bearing).moved(dx, (coverTop - coverBottom) / 2f)
    }

    // -----------------------------------------------------------------------------------------
    // Which way is up
    // -----------------------------------------------------------------------------------------

    /**
     * North up again, and for the rest of a journey: the compass's button. The crosshair
     * ([locate]) lets the phone turn the map again.
     */
    fun north() {
        turning = false
        headingUp = false
        turnTo(0f)
    }

    // The phone points or goes [way] now: the wedge on its dot shows it, and the map turns
    // where it turns with the phone.
    private fun face(way: Float) {
        facing = way
        canTurn = true
        if (following && (if (journey.active) turning else headingUp)) turnTo(way)
    }

    // Glides to [target] at the top, the shorter way round. While the map follows the phone,
    // it turns around the phone's dot, which stays where it is; else around its middle.
    private fun turnTo(target: Float) {
        // A phone's sense of direction trembles; the map does not tremble with it.
        val off = Compass.turn(if (turn != null) aim else camera.bearing, target)
        if (abs(off) < MIN_TURN && target != 0f) return
        val from = camera.bearing
        val by = Compass.turn(from, target)
        if (by == 0f && turn == null) return
        turn?.cancel()
        aim = target
        turn = launch {
            var elapsed = 0L
            while (elapsed < TURN_MILLIS) {
                delay(FRAME_MILLIS)
                elapsed += FRAME_MILLIS
                val t = (elapsed.toFloat() / TURN_MILLIS).coerceAtMost(1f)
                // Fast at first, slowing into place.
                val eased = 1f - (1f - t) * (1f - t)
                lookTo(if (t == 1f) target else from + by * eased)
            }
            turn = null
        }
    }

    private fun lookTo(bearing: Float) {
        val known = here
        if (following && known != null) {
            camera = camera.turned(bearing)
            centreOn(known.point, camera.zoom)
        } else {
            camera = camera.turned(bearing)
        }
    }

    // Straight to north, without the glide: for a map that is about to show something whole.
    private fun upright() {
        turn?.cancel()
        turn = null
        if (camera.bearing != 0f) camera = camera.turned(0f)
    }

    // ---- the journey ----

    /** A journey began: the map follows the phone, close in, or shows the first leg. */
    internal fun journeyStarted() {
        press()
        place = null
        turning = true
        headingUp = false
        val known = here
        if (locating && known != null) {
            following = true
            backdrop = null
            centreOn(known.point, JOURNEY_ZOOM)
            facing?.let(::turnTo)
            settle()
        } else {
            showLeg()
        }
        val asker = asker ?: return
        val platform = platform ?: return
        launch {
            // Asks for the location as the crosshair does, and the map follows once it is
            // there; a refusal for good is left alone instead of opening the settings.
            if ((!locating || here == null) && location != PermissionState.DeniedForGood) {
                location = look(asker, ask = true)
                if (location == PermissionState.Granted) located()
            }
            // One question after the other: Android drops one that comes while another is open.
            platform.accompanyPermission?.let { asker.ask(PermissionRequest(listOf(it), ask = true)) }
            accompany()
        }
    }

    /**
     * Shows where the journey stands outside the app, or takes that away. The platform starts
     * with it only while somebody looks, as Android demands, and once the location may be read.
     */
    internal fun accompany() {
        val platform = platform ?: return
        val glance = journey.glance?.takeIf { !(seen && it.arrived) }
        if (glance == null) {
            if (accompanied) platform.accompany(null)
            accompanied = false
        } else if (accompanied || (seen && location == PermissionState.Granted)) {
            accompanied = platform.accompany(glance)
        }
        // Over, or no longer kept running, with nobody looking: the phone has its rest.
        if (!seen && (!accompanied || glance == null || glance.arrived)) fallAsleep() else pace()
    }

    /** The platform no longer keeps the app running for the journey: it rests until somebody looks. */
    fun accompanyLost() {
        accompanied = false
        if (!seen) fallAsleep()
    }

    // The journey goes on unseen: the phone tells where it is only as often as that needs.
    internal fun pace() {
        if (seen || !accompanied) return
        setAlarm(journey.wakeAt ?: 0L)
        val pace = journey.pace
        if (pace == unseenPace && updates != null) return
        unseenPace = pace
        updates?.close()
        updates = platform?.followUnseen(pace) { found ->
            fix = found
            journey.moved(found)
            journey.beat()
        }
    }

    /**
     * A journey from before the app was closed is on again: the map shows its leg until the
     * phone says where it is, and follows it then, if it did before. Unlike [journeyStarted]
     * this asks for nothing: nobody pressed anything yet.
     */
    internal fun journeyRestored() {
        place = null
        turning = true
        following = wanted
        showLeg()
    }

    /** The journey moved on to another leg: without the phone's place, the map shows that leg. */
    internal fun journeyMoved() {
        if (!following || fix == null) showLeg()
    }

    /** The journey ended: the route's details show. */
    internal fun journeyEnded() {
        upright()
        directions.shown?.box?.let(::fitRoute)
    }

    private fun showLeg() {
        val leg = journey.current ?: return
        val points = leg.path + listOf(leg.from.point, leg.to.point)
        val keep = following
        fitRoute(
            GeoBox(points.minOf { it.latitude }, points.maxOf { it.latitude }, points.minOf { it.longitude }, points.maxOf { it.longitude }),
            maxZoom = JOURNEY_ZOOM,
        )
        // The map follows the phone again as soon as it says where it is.
        following = keep
    }

    /** Keeps [chosen], a place found by name, among the last places. */
    internal fun remember(chosen: MapPlace) {
        // A saved place is offered before these anyway, and would only push another one out.
        if (savedPlaces.of(chosen) != null) return
        recents = (listOf(chosen) + recents.filter { it.point != chosen.point }).take(MAX_RECENTS)
        settings.setLines(RECENTS, recents.map { it.line() })
    }

    /** Saves the place of [draft] as it says. The card of a point on the map takes the name it has now. */
    internal fun savePlace(draft: PlaceDraft) {
        val saved = savedPlaces.save(draft.place, draft.tag, draft.name)
        if (place == draft.place) place = saved.place
    }

    /** Opens a web page in the system's browser. */
    internal fun openPage(link: String) {
        platform?.open(link)
    }

    /** Takes the marker and the card away. */
    fun closePlace() {
        place = null
        directions.unpark()
    }

    /** Hands the place shown to another app, as a `geo:` link: a navigation app takes it from there. */
    fun openElsewhere() {
        val shown = place ?: return
        platform?.open(GeoLink.of(shown))
    }

    /**
     * Shows what [link] asks for: a `geo:` link from another app. A point gets a pin; words
     * are searched for, once, as if the user had sent them off. `false` for any other link.
     */
    fun open(link: String): Boolean {
        val geo = GeoLink.parse(link) ?: return false
        nav.popTo { it == MapsScreen.Map }
        val point = geo.point
        val words = geo.query
        when {
            point != null -> {
                closeSearch()
                show(MapPlace(geo.label ?: "Shared place", point.label(), point, kind = PlaceKind.Pin), geo.zoom ?: MapCamera.PLACE_ZOOM)
            }
            words != null -> {
                type(words)
                submit()
            }
            else -> return false
        }
        return true
    }

    // -----------------------------------------------------------------------------------------
    // Search
    // -----------------------------------------------------------------------------------------

    /** The search field took the focus: its panel opens, with the last places while there is nothing typed. */
    fun openSearch() {
        // Another place is looked for: the route behind the card is not what back means then.
        if (directions.parked) directions.close()
        searchOpen = true
    }

    /** The words changed to [text]: the places that fit show as they are typed ([PlaceFinder.type]). */
    fun type(text: String) {
        if (text == query) return
        query = text
        searchOpen = true
        finder.type(text)
    }

    /** Sends the words off to the search. Coordinates ("47.07, 15.44") are a place without asking anyone. */
    fun submit() {
        val words = query.trim()
        if (words.isEmpty()) return
        searchOpen = true
        GeoLink.parse("geo:$words")?.point?.let { point ->
            choose(MapPlace("Coordinates", point.label(), point, kind = PlaceKind.Pin), remember = false)
            return
        }
        finder.submit(words)
    }

    /** Shows [chosen], one of the results or of the last places, and closes the panel. */
    fun choose(chosen: MapPlace, remember: Boolean = true) {
        if (remember) remember(chosen)
        finder.stop()
        searchOpen = false
        show(chosen)
        if (chosen.kind == PlaceKind.Stop && routes != null) board(chosen)
    }

    /** Shows [stop] and what leaves it from [time] on. */
    internal fun showStop(stop: MapPlace, time: Long) {
        show(stop)
        board(stop, time)
    }

    private fun board(stop: MapPlace, time: Long = 0L) {
        departures.open(stop, time)
        // Into the middle of what the card leaves free.
        camera = if (DirectionsPanels.beside(width, height)) {
            camera.moved(DirectionsPanels.column(width) / 2f, 0f)
        } else {
            camera.moved(0f, -stopCard(height) / 2f)
        }
    }

    /** Forgets the last places. */
    fun clearRecents() {
        recents = emptyList()
        settings.remove(RECENTS)
    }

    /** Empties the field and what it found. */
    fun clearSearch() {
        type("")
    }

    /** Closes the search's panel; the words stay. */
    fun closeSearch() {
        searchOpen = false
    }

    /** Closes the search's panel and empties its field. */
    private fun leaveSearch() {
        clearSearch()
        searchOpen = false
    }

    // -----------------------------------------------------------------------------------------
    // Where the phone is
    // -----------------------------------------------------------------------------------------

    /**
     * The button with the crosshair: asks for the location when it may not be read yet (or,
     * refused for good, opens the app's settings, unless [openSettings] says that the user did
     * not ask for that), then shows the phone's place and keeps the
     * map on it until the user drags the map away. Pressed while the map is on it already, it
     * turns the map with the phone ([headingUp]), and pressed once more it turns it north.
     */
    fun locate(openSettings: Boolean = true) {
        val asker = asker ?: return
        if (platform == null) return
        val known = here
        // On a journey the crosshair also gives the map back to the way the phone goes.
        if (journey.active) turning = true
        if (locating && known != null) {
            if (!journey.active && following && canTurn) {
                if (headingUp) {
                    north()
                } else {
                    headingUp = true
                    facing?.let(::turnTo)
                }
                return
            }
            following = true
            backdrop = null
            centreOn(known.point, max(camera.zoom, if (journey.active) JOURNEY_ZOOM else FIX_ZOOM))
            if (journey.active) facing?.let(::turnTo)
            settle()
            return
        }
        launch {
            location = if (location == PermissionState.DeniedForGood) {
                if (openSettings) asker.openSettings()
                look(asker, ask = false)
            } else {
                look(asker, ask = true)
            }
            if (location == PermissionState.Granted) located() else directions.placeDenied()
        }
    }

    private fun located() {
        wanted = true
        settings[LOCATING] = true
        following = true
        listen()
    }

    private suspend fun look(asker: PlatformAsker, ask: Boolean): PermissionState {
        val answer = asker.ask(PermissionRequest(PERMISSIONS, ask))
        return when {
            // The rough place is enough for a dot on a map.
            PERMISSIONS.any { answer[it] == PermissionState.Granted } -> PermissionState.Granted
            answer.anyDeniedForGood -> PermissionState.DeniedForGood
            // A look without asking cannot tell a refusal for good; keep what asking found.
            !ask && location == PermissionState.DeniedForGood -> PermissionState.DeniedForGood
            else -> PermissionState.Denied
        }
    }

    private fun listen() {
        val platform = platform ?: return
        if (updates != null) return
        locating = true
        updates = platform.follow { found ->
            val first = fix == null
            fix = found
            directions.placeKnown()
            journey.moved(found)
            if (following) backdrop = null
            if (first) {
                fixedAt = clock()
                lost = false
                place(found, max(camera.zoom, if (journey.active) JOURNEY_ZOOM else FIX_ZOOM))
                if (following) settle()
            } else {
                glideTo(found)
            }
            headed(found)
        }
        hearCompass()
    }

    // Draws the dot at [at], and brings the map along that follows it.
    private fun place(at: MapFix, zoom: Float = camera.zoom) {
        here = at
        if (following) centreOn(at.point, zoom)
    }

    // Brings the dot to [found] in about the time until the phone's next word, at an even pace,
    // so that somebody who walks or rides is seen to move and not to hop. The dot is that much
    // behind the phone; what is said about the journey is not. It takes no more steps than are
    // seen: a walker's few pixels a second cost few frames, a tram's more. There is no way to
    // see where the dot comes from outside the map, or for one who asked for less motion.
    private fun glideTo(found: MapFix) {
        val now = clock()
        val since = now - fixedAt
        fixedAt = now
        gliding?.cancel()
        gliding = null
        val from = if (lost) null else here
        lost = false
        val away = if (from == null) 0f else hypot(camera.screenX(found.point) - camera.screenX(from.point), camera.screenY(found.point) - camera.screenY(from.point))
        if (from == null || away < GLIDE_STEP || away > max(width, height) || SystemAppearance.motion != MotionPreference.Full) {
            place(found)
            return
        }
        val whole = since.coerceIn(MIN_GLIDE, MAX_GLIDE)
        val step = max(GLIDE_FRAME, (whole * GLIDE_STEP / away).toLong())
        gliding = launch {
            var elapsed = 0L
            while (elapsed + step < whole) {
                delay(step)
                elapsed += step
                place(from.towards(found, elapsed.toFloat() / whole))
            }
            delay(whole - elapsed)
            gliding = null
            place(found)
        }
    }

    // What a fix says about the phone's direction. On a ride, the way it goes; the compass is
    // let go meanwhile, and a stop at a light does not bring it back at once. On foot the
    // compass knows better and says so while standing, too; without one, the way the phone
    // goes has to do, and standing still the last one stands.
    private fun headed(found: MapFix) {
        if ((found.speed ?: 0f) >= RIDE_SPEED && found.bearing != null) {
            hushCompass()
            ride?.cancel()
            ride = launch {
                delay(RIDE_REST)
                ride = null
                if (updates != null) hearCompass()
            }
        }
        if (compass == null) found.bearing?.let(::face)
    }

    private fun hearCompass() {
        if (compass != null || ride != null) return
        headings.reset()
        compass = platform?.compass { degrees, at -> headings.add(degrees, at)?.let(::face) }
    }

    private fun hushCompass() {
        compass?.close()
        compass = null
    }

    /** The app is on screen: shows the phone's place again if it did when the app was left. */
    fun resume() {
        seen = true
        setAlarm(0L)
        if (unseenPace > 0L) {
            // It was asked seldom; now it is looked at.
            unseenPace = 0L
            updates?.close()
            updates = null
        }
        retry(force = true)
        journey.resume()
        departures.resume()
        val asker = asker ?: return
        if (!wanted || platform == null) return
        launch {
            location = look(asker, ask = false)
            if (location == PermissionState.Granted) {
                listen()
                accompany()
            }
        }
    }

    /**
     * The app left the screen: the phone is not asked where it is or points while nobody looks.
     * Only a journey the platform accompanies goes on, without the map: its steps move on, its
     * delays stay current, and what it says shows outside the app.
     */
    fun pause() {
        seen = false
        // What comes after a while away is where the phone is now, not a way it went.
        gliding?.cancel()
        gliding = null
        lost = true
        departures.pause()
        hushCompass()
        ride?.cancel()
        ride = null
        facing = null
        settle()
        if (journey.active && !journey.arrived && accompanied) pace() else fallAsleep()
    }

    private fun setAlarm(at: Long) {
        if (at == alarmAt) return
        alarm?.close()
        alarmAt = at
        alarm = if (at == 0L) null else platform?.wakeAt(at) {
            alarm = null
            alarmAt = 0L
            journey.wake()
        }
    }

    // Nothing goes on while nobody looks.
    private fun fallAsleep() {
        updates?.close()
        updates = null
        unseenPace = 0L
        setAlarm(0L)
        journey.pause()
        locating = false
    }

    // -----------------------------------------------------------------------------------------
    // Settings
    // -----------------------------------------------------------------------------------------

    /**
     * Whether [template] can name tiles: an address with all three of `{z}`, `{x}` and `{y}`,
     * or, where the platform draws vector tiles, one with none of them, which is a TileJSON's.
     */
    fun usableTiles(template: String): Boolean {
        val address = template.trim()
        if (!address.startsWith("https://") && !address.startsWith("http://")) return false
        if (listOf("{z}", "{x}", "{y}").all { it in address }) return true
        return platform?.drawTiles != null && '{' !in address && address.substringAfter("://").isNotEmpty()
    }

    // Whether [address] names vector tiles: a TileJSON, or tiles that end in .pbf or .mvt.
    private fun vectorTiles(address: String): Boolean {
        if ("{z}" !in address) return true
        val path = address.substringBefore('?').lowercase(Locale.US)
        return path.endsWith(".pbf") || path.endsWith(".mvt")
    }

    // The tiles' address as the settings have it. Until the map was drawn here, the settings
    // kept OpenStreetMap's own address whenever any server was changed; that one address is
    // taken for "the default", once, so that the map does not stay the old one by accident.
    private fun savedTiles(): String {
        val saved = settings[TILES]
        if (platform?.drawTiles != null && settings[LOOK] == null) {
            settings[LOOK] = "vector"
            if (saved == MapDefaults.TILES) {
                settings.remove(TILES)
                return defaultTiles
            }
        }
        return saved ?: defaultTiles
    }

    /**
     * Takes the tiles from [tileServer], the search from [searchServer] and the routes from
     * [routeServer] from now on; an empty one switches its part off.
     */
    fun setServers(tileServer: String, searchServer: String, routeServer: String = this.routeServer) {
        this.tileServer = tileServer.trim()
        this.searchServer = searchServer.trim()
        this.routeServer = routeServer.trim()
        settings[TILES] = this.tileServer
        settings[SEARCH] = this.searchServer
        settings[ROUTES] = this.routeServer
        suggesting = suggestsBy(this.searchServer)
        connect()
    }

    /** Suggests places while words are typed, or waits for Enter. */
    fun suggest(on: Boolean) {
        suggesting = on
        settings[SUGGEST] = on
        connect()
    }

    /** Back to the map's own servers ([defaultTiles], OpenStreetMap's search), and Transitous for the routes. */
    fun resetServers() = setServers(defaultTiles, MapDefaults.SEARCH, MapDefaults.ROUTES)

    private fun connect() {
        trouble = null
        backdrop = null
        tileCredit = null
        offline.forget()
        val drawn = platform?.drawTiles
        tiles = when {
            !usableTiles(tileServer) -> null
            drawn != null && vectorTiles(tileServer) -> {
                var made: VectorTiles? = null
                made = VectorTiles(
                    tileServer, http, store, drawn, clock, language,
                    onTrouble = { trouble = it },
                    onNames = {
                        names++
                        tileCredit = made?.credit
                    },
                    known = TileNames.of(tileServer, language),
                )
                tileCredit = made.credit
                made
            }
            "{z}" in tileServer -> WebTiles(tileServer, http, store, clock, onTrouble = { trouble = it }, darken = platform?.darkTiles)
            else -> null
        }
        placeSearch = if (searchServer.startsWith("https://") || searchServer.startsWith("http://")) {
            Nominatim(searchServer, http, language, clock)
        } else {
            null
        }
        routes = if (routeServer.startsWith("https://") || routeServer.startsWith("http://")) {
            Transitous(routeServer, http, language, clock)
        } else {
            null
        }
        // Without a search, nothing that is typed leaves the app.
        suggestions = if (suggesting && placeSearch != null && routes != null) PlaceSuggestions(routeServer, http, language, clock) else null
        finder.clear()
    }

    /**
     * The line that says whose map this is: what the tiles' server asks to be said where it
     * says so (a TileJSON's `attribution`), else OpenStreetMap's credit, and the server when
     * it is not theirs.
     */
    val credit: String
        get() {
            tileCredit?.let { return it }
            if (tileServer == MapDefaults.VECTOR_TILES) return MapDefaults.VECTOR_CREDIT
            val host = tileServer.substringAfter("://", "").substringBefore('/')
            return if (host.isEmpty() || host.endsWith("openstreetmap.org")) MapDefaults.CREDIT else "${MapDefaults.CREDIT}, tiles by $host"
        }

    /**
     * [credit] where there is little room: without the tile server's own name where its terms
     * leave that out to the app (OpenFreeMap's do), so that the data's makers stay in view.
     */
    val shortCredit: String get() = credit.removePrefix("OpenFreeMap ").ifEmpty { credit }

    fun openSettings() {
        if (nav.top != MapsScreen.Settings) nav.push(MapsScreen.Settings)
    }

    /** OpenStreetMap's page on its licence. */
    fun openLicence() {
        platform?.open("https://www.openstreetmap.org/copyright")
    }

    /** OpenStreetMap's page for telling its mappers what is wrong where the map stands. */
    fun reportMapIssue() {
        val at = camera.center
        platform?.open(
            String.format(Locale.US, "https://www.openstreetmap.org/fixthemap?lat=%.5f&lon=%.5f&zoom=%d", at.latitude, at.longitude, Math.round(camera.zoom)),
        )
    }

    /**
     * Whether [back] has something to close on the map itself. A `navHost` takes the system's
     * back only while a screen lies below the one shown, and below the map there is none: the
     * map takes back on its own as long as this is true, or Android would leave the app.
     */
    val closesOnBack: Boolean
        get() = nav.top == MapsScreen.Map && (journey.active || directions.open || searchOpen || place != null || query.isNotEmpty())

    /**
     * One step back: from a journey to the choice of routes, the directions' steps, the search with
     * its words, then the place's card, then the words that led to it, then the screen; `false` at the map itself.
     */
    fun back(): Boolean {
        if (nav.top == MapsScreen.Map) {
            if (journey.active) {
                journey.leave()
                return true
            }
            if (directions.back()) return true
            if (searchOpen) {
                leaveSearch()
                return true
            }
            if (departures.unfollow()) return true
            if (place != null) {
                closePlace()
                return true
            }
            if (query.isNotEmpty()) {
                leaveSearch()
                return true
            }
        }
        return nav.pop()
    }

    override fun release() {
        finder.release()
        journey.release()
        directions.release()
        departures.release()
        savedRoutes.release()
        savedPlaces.release()
        updates?.close()
        updates = null
        setAlarm(0L)
        hushCompass()
        super.release()
    }

    companion object {
        /** The fine and the rough location: Android asks for both at once and the user chooses. */
        const val FINE_LOCATION = "android.permission.ACCESS_FINE_LOCATION"
        const val COARSE_LOCATION = "android.permission.ACCESS_COARSE_LOCATION"
        val PERMISSIONS = listOf(FINE_LOCATION, COARSE_LOCATION)

        /** How long one step of a glide lasts. */
        const val FRAME_MILLIS = 16L

        /** How long a zoom by a button or a double tap takes. */
        const val ZOOM_MILLIS = 208L

        /** The shortest and the longest time the phone's dot takes to its next place; the phone is asked every two seconds. */
        const val MIN_GLIDE = 300L
        const val MAX_GLIDE = 2_200L

        // How far the dot goes at least in one step, in pixels, and how long a step lasts at least.
        private const val GLIDE_STEP = 0.5f
        private const val GLIDE_FRAME = 32L

        /** How close the map shows the phone's place when it was further out. */
        const val FIX_ZOOM = 16f

        /** How long the map takes to turn to another way up. */
        const val TURN_MILLIS = 320L

        /** How long the tiles of before lie under a turned map's, or under the ones of a map that is north up again. */
        const val SWAP_MILLIS = 700L

        /** How far two fingers turn, in degrees, before the map turns with them. */
        const val TWIST_SLOP = 12f

        /** How close to north, in degrees, a map that fingers turned goes there by itself. */
        const val NORTH_SNAP = 8f

        /** The least change of the phone's direction, in degrees, that the map turns for. */
        const val MIN_TURN = 4f

        /** From how many metres a second on the phone is on a ride, and the way it goes counts instead of the way it points. */
        const val RIDE_SPEED = 4f

        /** How long after the last fix at a ride's speed the phone still counts as riding: a tram stops for that long. */
        const val RIDE_REST = 20_000L

        /** How close the map follows the phone on a journey. */
        const val JOURNEY_ZOOM = 17f

        /** How long failed tiles wait for their next try while the map is moved. */
        const val RETRY_MILLIS = 5_000L

        /** What the search bar takes of the map's top, with its room. */
        internal const val SEARCH_BAR = 68f

        /** The nearest the map comes to a line's way: a single stop further on is still a walk away. */
        private const val WAY_ZOOM = 16f

        /** How high the card of a stop is on a map [mapHeight] pixels high: room for a few departures, and for the map above. */
        internal fun stopCard(mapHeight: Float): Float = (mapHeight * 0.55f).coerceIn(200f, 380f)

        /** The same where the card stands beside the map: on a phone held sideways, all below the search bar. */
        internal fun stopCardBeside(mapHeight: Float): Float = maxOf(stopCard(mapHeight), minOf(mapHeight - SEARCH_BAR, 380f))

        // How far beside a stop's mark or its name a finger still means it.
        private const val TAP_REACH = 22f

        // From which zoom on the saved places have their signs on the map.
        private const val SAVED_ZOOM = 10f

        /** How tall the card of a place is that is no stop. */
        internal const val PLACE_CARD = 144f

        // The room a tapped stop keeps above its card.
        private const val STOP_ROOM = 56f

        private const val REST_MILLIS = 300L
        private const val MIN_FLING = 120f
        private const val END_FLING = 24f
        private const val FRICTION = 0.92f
        private const val MAX_RECENTS = 8

        // How many of them show over the suggestions.
        private const val MAX_MATCHING = 3

        // From where on the map shows a part of a country.
        private const val NEAR_ZOOM = 8f

        private const val CAMERA = "camera"
        private const val TILES = "tiles"
        private const val SEARCH = "search"
        private const val SUGGEST = "suggest"
        private const val ROUTES = "routes"
        private const val RECENTS = "recents"
        private const val LOCATING = "locating"

        // Says that the settings were written since the map is drawn here ([savedTiles]).
        private const val LOOK = "map-look"
        private val BOTH = booleanArrayOf(false, true)
    }
}
