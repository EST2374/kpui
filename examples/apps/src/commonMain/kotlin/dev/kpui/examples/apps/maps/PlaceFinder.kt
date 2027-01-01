package dev.kpui.examples.apps.maps

import dev.kpui.Entity
import dev.kpui.examples.apps.noMatchWords
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay

/**
 * What a field that looks for a place has found: the map's search and each end of a route have
 * one, so that all of them answer alike.
 *
 * - **While words are typed** ([type]) what is there already is sifted at once, and
 *   [PlaceSuggestions] is asked as soon as the typing pauses for [PAUSE_MILLIS].
 * - **Sent off** ([submit], Enter) the words go to the [MapSearch], which knows more places and
 *   forgives more, but may not be asked per key.
 */
class PlaceFinder internal constructor(private val maps: MapsModel) : Entity() {
    /** The places found; `null` while there are none to show. */
    var results: List<MapPlace>? by state(null)
        private set

    /** Whether an answer is on its way. */
    var searching: Boolean by state(false)
        private set

    /** Why there are no results, in words; `null` when there is nothing to say. */
    var note: String? by state(null)
        private set

    /** Whom [results] are owed to. */
    var credit: String? by state(null)
        private set

    private var job: Job? = null

    /** The field says [text] now. */
    fun type(text: String) {
        stop()
        note = null
        val words = text.trim()
        // What was found for "steph" holds for "stephans" too, as far as it still fits: the
        // list narrows with the key instead of going away until the next answer.
        results = if (words.isEmpty()) null else results?.filter { it.matches(words) }?.ifEmpty { null }
        val source = maps.suggestions ?: return
        // Coordinates are a place already, once they are sent off.
        if (!PlaceSuggestions.worthAsking(words) || GeoLink.parse("geo:$words")?.point != null) return
        searching = true
        job = launch {
            delay(PAUSE_MILLIS)
            try {
                val found = source.suggest(words, maps.searchNear).distinctBy { it.key }
                results = found.ifEmpty { null }
                credit = source.credit
                note = if (found.isEmpty()) "No suggestions. Press Enter to search." else null
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // What is left of the last answer is better than a complaint while typing.
                if (results == null) note = "No suggestions right now. Press Enter to search."
            }
            searching = false
        }
    }

    /** Sends [words] off to the search. */
    fun submit(words: String) {
        stop()
        val search = maps.placeSearch
        if (search == null) {
            results = null
            note = "The search is switched off in the settings."
            return
        }
        searching = true
        note = null
        job = launch {
            try {
                val found = search.search(words).distinctBy { it.key }
                // Suggestions that fit are not taken away for an answer that has none.
                if (found.isNotEmpty() || results == null) {
                    results = found.ifEmpty { null }
                    credit = search.credit
                    note = if (found.isEmpty()) noMatchWords("place") else null
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (results == null) note = "The search did not answer."
            }
            searching = false
        }
    }

    /** Calls off what is on its way; what was found stays. */
    fun stop() {
        job?.cancel()
        job = null
        searching = false
    }

    /** Forgets what was found. */
    fun clear() {
        stop()
        results = null
        note = null
    }

    companion object {
        /** How long the typing pauses before the words are asked for: longer than from one key to the next. */
        const val PAUSE_MILLIS = 300L
    }
}
