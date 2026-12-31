package dev.kpui.examples.apps.maps

import dev.kpui.examples.apps.weather.Json

/**
 * A journey as the settings keep it while the app is closed (W8 in APPS-ROADMAP.md): the
 * [route] travelled, the name of where it ends, the [question] it answered, to ask for its
 * live data again, and the two ends of the directions it was started from, so that "End"
 * returns to the route's details as it does without a restart. A route saved to be looked at
 * without a connection ([SavedRoutes]) is kept the same way.
 *
 * The route is written as MOTIS sends one ([Transitous.write]), so that there is one reader
 * for a route, the server's or a kept one. How far the traveller is along it is kept apart
 * ([Journey]): it changes at every stop, the route once a minute at most.
 */
internal class SavedJourney(
    val route: Itinerary,
    val destination: String,
    val question: RouteRequest?,
    val from: MapPlace?,
    val to: MapPlace?,
) {
    /** The journey as one line of JSON, its way to [thin] metres. */
    fun write(thin: Double = 0.0): String = Json.write(
        mapOf(
            "version" to VERSION,
            "destination" to destination,
            "question" to question?.let {
                mapOf(
                    "from" to listOf(it.from.latitude, it.from.longitude),
                    "to" to listOf(it.to.latitude, it.to.longitude),
                    "time" to it.time,
                    "timeMode" to it.timeMode.name,
                    "travel" to it.travel.name,
                )
            },
            "from" to from?.let(::write),
            "to" to to?.let(::write),
            "itinerary" to Transitous.write(route, thin),
        ),
    )

    private fun write(place: MapPlace): Map<String, Any?> =
        mapOf("line" to place.line(), "kind" to place.kind.name)

    companion object {
        // Raised when what is written changes its meaning. [read] has to know the versions before it
        // then: the saved routes are written this way too, and nobody wants to lose those.
        private const val VERSION = 1

        /** Reads what [write] wrote; `null` for anything else, an older version's journey included. */
        fun read(text: String): SavedJourney? {
            val saved = try {
                Json.parse(text) as? Map<*, *>
            } catch (e: IllegalArgumentException) {
                null
            } catch (e: IndexOutOfBoundsException) {
                // The reader runs off the end of text that was cut short.
                null
            } ?: return null
            if ((saved["version"] as? Double)?.toInt() != VERSION) return null
            val route = Transitous.itinerary(saved["itinerary"]) ?: return null
            return SavedJourney(
                route,
                saved["destination"] as? String ?: return null,
                question(saved["question"]),
                place(saved["from"]),
                place(saved["to"]),
            )
        }

        private fun question(value: Any?): RouteRequest? {
            val question = value as? Map<*, *> ?: return null
            return RouteRequest(
                point(question["from"]) ?: return null,
                point(question["to"]) ?: return null,
                (question["time"] as? Double)?.toLong() ?: return null,
                TimeMode.entries.firstOrNull { it.name == question["timeMode"] } ?: return null,
                TravelMode.entries.firstOrNull { it.name == question["travel"] } ?: return null,
            )
        }

        private fun point(value: Any?): GeoPoint? {
            val pair = value as? List<*> ?: return null
            return GeoPoint(pair.getOrNull(0) as? Double ?: return null, pair.getOrNull(1) as? Double ?: return null)
        }

        private fun place(value: Any?): MapPlace? {
            val place = value as? Map<*, *> ?: return null
            val kind = PlaceKind.entries.firstOrNull { it.name == place["kind"] } ?: return null
            if (kind == PlaceKind.Here) return Directions.HERE
            return MapPlace.ofLine(place["line"] as? String ?: return null)?.copy(kind = kind)
        }
    }
}
