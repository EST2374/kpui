package dev.kpui.examples.apps.music

import dev.kpui.*
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay

/** A song. Nothing is played: [seconds] is only what the player counts towards. */
data class Track(val id: Int, val title: String, val artist: String, val album: String, val seconds: Int)

/** A list of songs with a drawn cover in two hues. */
data class Playlist(
    val id: Int,
    val name: String,
    val owner: String,
    val description: String,
    val hueA: Float,
    val hueB: Float,
    val tracks: List<Track>,
) {
    val totalSeconds: Int get() = tracks.sumOf { it.seconds }
}

/** Where the main area is. */
sealed interface Page {
    data object Home : Page
    data object Search : Page
    data object Library : Page
    data class OfPlaylist(val id: Int) : Page
}

/**
 * The library and the player. While something plays, a coroutine of the model moves the
 * position on with `delay`, a quarter of a second at a time, and on to the next track at the
 * end of one. That is real time in the app; tests and screenshots run the model on a
 * [dev.kpui.VirtualClock], which moves only when they say so.
 */
class MusicModel : Entity() {
    val playlists: List<Playlist> = samplePlaylists()

    var page by state<Page>(Page.Home)
        private set
    private val history = ArrayList<Page>()

    var search by state("")

    /** The playlist the player plays from, and its index there. */
    var queueId by state(playlists.first().id)
        private set
    var index by state(0)
        private set

    var playing by state(false)
        private set

    /** Seconds into the current track. */
    var position by state(0f)
        private set

    var volume by state(0.7f)
    var shuffle by state(false)
    var repeat by state(false)

    var liked by state(setOf(3, 8, 14))
        private set

    private var ticker: Job? = null
    private var shuffleSeed = 7

    val queue: Playlist get() = playlists.first { it.id == queueId }
    val current: Track get() = queue.tracks[index]

    fun playlist(id: Int): Playlist = playlists.first { it.id == id }

    fun open(target: Page) {
        if (target == page) return
        history += page
        page = target
    }

    fun back() {
        page = history.removeLastOrNull() ?: Page.Home
    }

    val canGoBack: Boolean get() = history.isNotEmpty()

    /**
     * The tab [page] belongs to: itself, or for a playlist the tab it was opened from, so that a
     * card tapped on Home leaves Home lit and Back leads where the bar says.
     */
    val tab: Page get() = if (page is Page.OfPlaylist) history.lastOrNull { it !is Page.OfPlaylist } ?: Page.Home else page

    /** Tracks of every playlist whose title, artist or album matches [search]. */
    val searchResults: List<Pair<Playlist, Track>>
        get() {
            val query = search.trim()
            if (query.isEmpty()) return emptyList()
            return playlists.flatMap { list -> list.tracks.map { list to it } }
                .filter { (_, t) ->
                    t.title.contains(query, true) || t.artist.contains(query, true) || t.album.contains(query, true)
                }
                .distinctBy { it.second.id }
        }

    /** Starts [playlistId] at [trackIndex]; on the track already playing it pauses or resumes. */
    fun play(playlistId: Int, trackIndex: Int = 0) {
        if (playlistId == queueId && trackIndex == index) {
            togglePlay()
            return
        }
        queueId = playlistId
        index = trackIndex
        position = 0f
        changePlaying(true)
    }

    fun togglePlay() = changePlaying(!playing)

    fun next() {
        val size = queue.tracks.size
        index = if (shuffle) {
            shuffleSeed = (shuffleSeed * 1103515245 + 12345) and 0x7fffffff
            (index + 1 + shuffleSeed % (size - 1)) % size
        } else {
            (index + 1) % size
        }
        position = 0f
    }

    /** Back to the start of the track, or to the one before when it has just begun. */
    fun previous() {
        if (position > 3f) {
            position = 0f
            return
        }
        index = (index - 1 + queue.tracks.size) % queue.tracks.size
        position = 0f
    }

    fun seek(seconds: Float) {
        position = seconds.coerceIn(0f, current.seconds.toFloat())
    }

    fun toggleLike(trackId: Int) {
        liked = if (trackId in liked) liked - trackId else liked + trackId
    }

    /** Moves the player on by [seconds]; at the end of a track it goes on to the next, or stops after the last. */
    private fun moveOn(seconds: Float) {
        var left = position + seconds
        while (left >= current.seconds) {
            left -= current.seconds
            val last = index == queue.tracks.size - 1
            if (last && !repeat && !shuffle) {
                index = 0
                position = 0f
                changePlaying(false)
                return
            }
            next()
        }
        position = left
    }

    private fun changePlaying(value: Boolean) {
        playing = value
        if (!value) {
            // Pausing stops the count at once, also from inside it at the end of the queue.
            ticker?.cancel()
            ticker = null
        } else if (ticker == null) {
            ticker = launch {
                while (true) {
                    delay(TICK_MILLIS)
                    moveOn(TICK_MILLIS / 1000f)
                }
            }
        }
    }

    private companion object {
        // A power of two in seconds, so that the position adds up without rounding.
        const val TICK_MILLIS = 250L
    }
}

private fun samplePlaylists(): List<Playlist> {
    var id = 1
    fun t(title: String, artist: String, album: String, duration: String): Track {
        val (m, s) = duration.split(':').map { it.toInt() }
        return Track(id++, title, artist, album, m * 60 + s)
    }
    return listOf(
        Playlist(
            1, "Morning Coffee", "kpui", "Slow starts and warm sounds for the first cup.", 28f, 350f,
            listOf(
                t("Steam Rising", "Lena Hart", "Kitchen Light", "3:24"),
                t("Window Seat", "The Paper Boats", "Window Seat", "4:02"),
                t("Half Past Seven", "Lena Hart", "Kitchen Light", "2:51"),
                t("Oat Milk", "Sunday Club", "Oat Milk EP", "3:37"),
                t("Soft Focus", "Marlow & Finch", "Soft Focus", "4:15"),
                t("Low Sun", "The Paper Boats", "Window Seat", "3:08"),
                t("Crossword", "Iris Vale", "Small Hours", "2:46"),
            ),
        ),
        Playlist(
            2, "Deep Focus", "kpui", "Keep calm and concentrate.", 200f, 250f,
            listOf(
                t("Tidal", "Nordlys", "Fjord", "5:12"),
                t("Grid", "Halcyon Array", "Lattice", "4:40"),
                t("Glass Rain", "Nordlys", "Fjord", "6:03"),
                t("Slow Orbit", "Kepler Drift", "Apogee", "5:27"),
                t("White Room", "Halcyon Array", "Lattice", "4:18"),
                t("Undertow", "Kepler Drift", "Apogee", "5:55"),
            ),
        ),
        Playlist(
            3, "Night Drive", "kpui", "Neon lights and empty highways.", 280f, 320f,
            listOf(
                t("Exit 42", "Velvet Static", "Overpass", "3:58"),
                t("Chrome Hearts", "NOVA/NOVA", "Afterglow", "4:21"),
                t("Tail Lights", "Velvet Static", "Overpass", "3:33"),
                t("Midnight Diner", "The Late Shift", "Open 24h", "3:46"),
                t("Afterglow", "NOVA/NOVA", "Afterglow", "4:49"),
            ),
        ),
        Playlist(
            4, "Workout Mix", "kpui", "Fast tempo, no breaks.", 0f, 30f,
            listOf(
                t("Sprint", "Pulse Theory", "Redline", "2:58"),
                t("Heavy Lifting", "Ironside", "Reps", "3:12"),
                t("Second Wind", "Pulse Theory", "Redline", "3:05"),
                t("Finish Line", "Ironside", "Reps", "2:44"),
            ),
        ),
        Playlist(
            5, "Indie Discoveries", "kpui", "New voices worth a listen.", 150f, 90f,
            listOf(
                t("Paper Planes Again", "Juniper Lane", "Driftwood", "3:29"),
                t("Lighthouse", "The Wrens", "Coastline", "4:06"),
                t("Small Town Radio", "Juniper Lane", "Driftwood", "3:17"),
                t("Postcards", "Ada & the Owls", "Postcards", "2:59"),
            ),
        ),
        Playlist(
            6, "Rainy Day Jazz", "kpui", "Brushes on snare and rain on the window.", 220f, 180f,
            listOf(
                t("Umbrella Waltz", "Theo Brandt Trio", "Grey Skies", "5:41"),
                t("Puddles", "Nina Okafor", "Wet Pavement", "4:33"),
                t("Late Tram", "Theo Brandt Trio", "Grey Skies", "6:12"),
            ),
        ),
    )
}
