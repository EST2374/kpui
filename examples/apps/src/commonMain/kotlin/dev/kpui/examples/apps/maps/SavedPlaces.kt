package dev.kpui.examples.apps.maps

import dev.kpui.*
import dev.kpui.examples.apps.AppIcons
import dev.kpui.examples.apps.Said
import kotlin.math.abs

/** What a place was saved as: the two most people have one of, or anything else, by a name of its own. */
enum class PlaceTag(val label: String) {
    Home("Home"),
    Work("Work"),
    Other("Other"),
}

/** A [place] the user saved, as [tag]; one that is neither home nor work under [name]. */
class SavedPlace internal constructor(val tag: PlaceTag, val name: String, private val found: MapPlace) {
    /** What the user calls it. */
    val title: String get() = if (tag == PlaceTag.Other) name else tag.label

    /** The place itself: a point on the map has no other name than the user's. */
    val place: MapPlace = if (found.kind == PlaceKind.Pin) found.copy(name = title) else found

    /** Where it is, with the place's own name where the user has another one for it. */
    val detail: String
        get() = if (place.name == title) place.detail else listOf(place.name, place.detail).filter { it.isNotEmpty() }.joinToString(", ")

    /** Whether [other] is this place: a point on the map only where it is exactly that point. */
    internal fun isAt(other: MapPlace): Boolean =
        if (place.kind == PlaceKind.Pin || other.kind == PlaceKind.Pin) place.point == other.point else place.same(other)

    /** Whether [typed] may become this place, by what the user calls it or by what it is called. */
    internal fun matches(typed: String): Boolean = place.copy(name = "$title ${place.name}").matches(typed)

    internal fun line(): String = "${tag.name}\t${name.replace('\t', ' ').replace('\n', ' ')}\t${place.line()}"

    internal companion object {
        fun ofLine(line: String): SavedPlace? {
            val parts = line.split('\t', limit = 3)
            if (parts.size < 3) return null
            val tag = PlaceTag.entries.firstOrNull { it.name == parts[0] } ?: return null
            return SavedPlace(tag, parts[1], MapPlace.ofLine(parts[2]) ?: return null)
        }
    }
}

/**
 * The places the user goes to again and again (W8 in APPS-ROADMAP.md), in the app's settings and
 * nowhere else. They come before the last places wherever a place is chosen, and stay until they
 * are taken out by hand.
 */
class SavedPlaces internal constructor(private val settings: SettingsStore) : Entity() {
    /** The places: home, work, then the others, the one saved last first. */
    var list: List<SavedPlace> by state(settings.lines(LIST).mapNotNull(SavedPlace::ofLine))
        private set

    /** What the dialog that saves a place holds; `null` while it is closed. */
    var draft: PlaceDraft? by state(null)
        private set

    /** What [place] is saved as, if it is. */
    fun of(place: MapPlace): SavedPlace? = list.firstOrNull { it.isAt(place) }

    /** The place saved as [tag], home or work. */
    fun tagged(tag: PlaceTag): SavedPlace? = list.firstOrNull { it.tag == tag }

    /** Those that [typed] may become; all of them while nothing is typed. */
    fun matching(typed: String): List<SavedPlace> = if (typed.isBlank()) list else list.filter { it.matches(typed) }

    /** Asks what to save [place] as, or what to make of it when it is saved. */
    fun edit(place: MapPlace) {
        draft = PlaceDraft(place, of(place))
    }

    /** Closes the dialog. */
    fun closeDraft() {
        draft = null
    }

    /**
     * Saves [place] as [tag], under [name] where it is neither home nor work. A home of before
     * is not forgotten when one moves: it stays as any other place.
     */
    fun save(place: MapPlace, tag: PlaceTag, name: String = place.name): SavedPlace {
        // It may be the place just taken out, or the new home in its stead: there is nothing to put back then.
        said.dismiss()
        val saved = SavedPlace(tag, if (tag == PlaceTag.Other) name.trim().ifEmpty { place.name } else "", place)
        val others = list.filter { !it.isAt(place) }.map { old ->
            if (tag == PlaceTag.Other || old.tag != tag) old else {
                SavedPlace(PlaceTag.Other, if (old.place.kind == PlaceKind.Pin) "Former ${tag.label.lowercase()}" else old.place.name, old.place)
            }
        }
        write((listOf(saved) + others).sortedBy { it.tag })
        return saved
    }

    /** Takes [saved] out; [said] offers to put it back. */
    fun remove(saved: SavedPlace) {
        val at = list.indexOf(saved)
        if (at < 0) return
        write(list - saved)
        said.tell("${saved.title} removed") { write(list.toMutableList().apply { add(at.coerceAtMost(size), saved) }) }
    }

    /** What was just taken out, and the way back. */
    val said = Said()

    override fun release() {
        said.release()
        super.release()
    }

    private fun write(places: List<SavedPlace>) {
        list = places
        settings.setLines(LIST, places.map { it.line() })
    }

    private companion object {
        const val LIST = "savedPlaces"
    }
}

/** What is chosen for [place] in the dialog that saves it, at first what it is [saved] as. */
class PlaceDraft internal constructor(val place: MapPlace, val saved: SavedPlace?) : Entity() {
    var tag: PlaceTag by state(saved?.tag ?: PlaceTag.Other)

    /** The name for one that is neither home nor work; a point on the map has none yet. */
    var name: String by state(saved?.name?.ifEmpty { null } ?: place.name.takeIf { place.kind != PlaceKind.Pin }.orEmpty())

    /** Whether there is something to call the place. */
    val complete: Boolean get() = tag != PlaceTag.Other || name.isNotBlank()
}

/** The places to choose from for what was typed, each once: the user's own, those chosen before, those found. */
internal class PlaceChoice(val saved: List<SavedPlace>, val recents: List<MapPlace>, val results: List<MapPlace>) {
    val count: Int get() = saved.size + recents.size + results.size
}

/** What is offered for [typed], with what the search [found]. */
internal fun MapsModel.choiceFor(typed: String, found: List<MapPlace>): PlaceChoice {
    val saved = savedPlaces.matching(typed)
    val known = savedPlaces.list
    val recents = (if (typed.isBlank()) recents else recentsFor(typed)).filter { place -> known.none { it.isAt(place) } }
    return PlaceChoice(saved, recents, found.filter { place -> saved.none { it.isAt(place) } && recents.none { it.same(place) } })
}

private val PlaceTag.icon: String
    get() = when (this) {
        PlaceTag.Home -> AppIcons.Home
        PlaceTag.Work -> MapsIcons.Work
        PlaceTag.Other -> AppIcons.Star
    }

/** What a row says about [saved], as [placeRow] does of any other place. */
internal fun Div.savedPlaceRow(saved: SavedPlace, here: GeoPoint?) {
    icon(saved.tag.icon) { size(20.px); stroke(1.7f); color(theme.palette.accent); flexNone() }
    rowWords(saved.title, saved.detail, saved.place.awayFrom(here))
}

/** The same for a screen reader. */
internal fun SavedPlace.spoken(here: GeoPoint?): String =
    listOfNotNull(title, detail.ifEmpty { null }, place.awayFrom(here)?.let { "$it away" }).joinToString(", ")

/**
 * The saved places on the map, placed from the box's middle: their signs on small round plates.
 * They take no press of their own, so that a finger that lands on one still moves the map: the
 * tap is [MapsModel.tapSaved]'s, and a screen reader's is given to it here.
 */
internal fun Div.savedOnMap(model: MapsModel, camera: MapCamera, width: Float, height: Float) {
    val palette = theme.palette
    for (saved in model.savedOnMap) {
        val x = camera.screenX(saved.place.point)
        val y = camera.screenY(saved.place.point)
        // The one whose card is open has the marker.
        if (abs(x) > width / 2f + PLATE || abs(y) > height / 2f + PLATE || model.place?.let(saved::isAt) == true) continue
        div {
            id("saved-sign-${saved.place.key}"); absolute(); left((x - PLATE / 2f).px); top((y - PLATE / 2f).px); size(PLATE.px); row(); center()
            roundedFull(); bg(palette.surface); border(1.5f.px, palette.accent); shadowMd(); label(saved.title)
            if (model.canOpenSaved) {
                role(Role.Button)
                onAccessibilityAction(AccessibilityAction.Default) { model.openSaved(saved) }
            } else {
                role(Role.Image)
            }
            icon(saved.tag.icon) { size(16.px); stroke(2f); color(palette.accent) }
        }
    }
}

// How wide the plate of a saved place's sign is.
private const val PLATE = 28f

/** The star on the card of [place], which saves it or says that it is saved. */
internal fun Div.placeStar(model: MapsModel, place: MapPlace) = div {
    val palette = theme.palette
    val saved = model.savedPlaces.of(place)
    id("place-star"); size(36.px); flexNone(); row(); center(); roundedFull(); cursorPointer()
    role(Role.Button); label(if (saved != null) "Saved as ${saved.title}, change" else "Save this place")
    active { bg(palette.surfacePressed) }
    onClick { model.savedPlaces.edit(place) }
    icon(saved?.tag?.icon ?: AppIcons.Star) { size(20.px); stroke(1.9f); color(if (saved != null) palette.accent else palette.textMuted) }
}

/** The dialog that saves a place, names it anew or takes it out again. */
internal fun Div.savePlaceDialog(model: MapsModel) {
    val places = model.savedPlaces
    val draft = places.draft
    dialog(draft != null, onClose = places::closeDraft, title = if (draft?.saved == null) "Save this place" else "Saved place") {
        if (draft == null) return@dialog
        val palette = theme.palette
        id("place-dialog")
        fun save() {
            if (!draft.complete) return
            places.closeDraft()
            model.savePlace(draft)
        }
        div {
            row(); gap(6.px)
            for (tag in PlaceTag.entries) {
                chip(tag.label, selected = tag == draft.tag, icon = tag.icon) { id("place-tag-${tag.name.lowercase()}"); onClick { draft.tag = tag } }
            }
        }
        if (draft.tag == PlaceTag.Other) {
            textField(draft.name, placeholder = "Name", style = {
                id("place-name"); label("Name"); includeComposition(); h(44.px); onSubmit { save() }
                // A point on the map has to be called something; the others have a name that will do.
                if (draft.name.isEmpty()) autoFocus()
            }) { draft.name = it.take(MAX_NAME) }
        }
        val before = if (draft.tag == PlaceTag.Other) null else places.tagged(draft.tag)?.takeIf { !it.isAt(draft.place) }
        if (before != null) {
            text("Instead of ${before.detail}, which stays among your other places.") { size(13.px); color(palette.textMuted) }
        }
        div {
            row(); itemsCenter(); gap(8.px)
            val saved = draft.saved
            if (saved != null) button("Remove", ButtonVariant.Ghost) {
                id("place-remove")
                onClick {
                    places.closeDraft()
                    places.remove(saved)
                }
            }
            div { flex1() }
            button("Cancel") { id("place-cancel"); onClick { places.closeDraft() } }
            button("Save", ButtonVariant.Primary, enabled = draft.complete) { id("place-save"); onClick { save() } }
        }
    }
}

private const val MAX_NAME = 80
