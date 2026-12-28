package dev.kpui.examples.apps.launcher

import dev.kpui.Entity
import dev.kpui.Image

/**
 * What the user gave an app instead of its own: a [name], an [icon] or both. `null` is the
 * app's own.
 */
data class AppLook(val name: String? = null, val icon: OwnIcon? = null)

/**
 * An icon that the user picked for one app: the [picture] of that name in the icon pack [pack],
 * or without a pack one of their own pictures, which the platform keeps ([AppCatalog.keepPicture]).
 */
data class OwnIcon(val pack: String?, val picture: String)

/**
 * The [names] of an icon pack's pictures, each once, and the [own] one it has for the app they are
 * picked for. Made off the UI thread: what a search looks through is prepared here, once for the
 * twelve thousand names of a large pack.
 */
class PackPictures(val own: String?, val names: List<String>) {
    // Between spaces, so that a whole word can be told from a part of one.
    private val words = names.map { " ${pictureWords(it).lowercase()} " }

    /**
     * All names: the pack's [own] for the app first, then those that have a word of one of the
     * [labels] in common, since the icon wanted for "Maps" is most likely one of theirs.
     */
    fun ranked(labels: List<String>): List<String> {
        // "My" or "of" say nothing about an app.
        val wanted = labels.flatMap(::wordsOf).filter { it.length > 2 }.map { " $it " }
        val near = ArrayList<String>()
        val others = ArrayList<String>(names.size)
        for ((i, name) in names.withIndex()) {
            if (name != own) (if (wanted.any { it in words[i] }) near else others).add(name)
        }
        return listOfNotNull(own) + near + others
    }

    /** The names that have all words of [query], or what is typed of them. */
    fun matching(query: String): List<String> {
        val asked = wordsOf(query)
        return names.filterIndexed { i, _ -> asked.all { it in words[i] } }
    }

    private fun wordsOf(text: String) = text.lowercase().split(' ', '-', '_').filter { it.isNotEmpty() }
}

/**
 * Collects the names of an icon pack's pictures from its files: `drawable.xml`, which is there
 * for this, and `appfilter.xml`, which has them beside the apps they were drawn for. The platform
 * hands over one element after the other ([add]), those of `drawable.xml` first.
 */
class IconPackPictures(private val app: String) {
    private val listed = LinkedHashSet<String>()
    private val forApp = IconPackFilter(setOf(app))

    /** What was found. Of a calendar the picture for every day: a picked icon does not change with the date. */
    val found: PackPictures get() = PackPictures(forApp.pictureOf(app), listed.toList())

    /** The element [tag] of either file, whose attributes [attribute] gives by name. */
    fun add(tag: String, attribute: (String) -> String?) {
        if (tag != "item") return
        attribute("drawable")?.takeIf { it.isNotBlank() }?.let { listed.add(it) }
        forApp.add(tag, attribute)
    }
}

/** A picture's name in words, as a search and a screen reader take it: `ic_google_maps` is "google maps". */
fun pictureWords(name: String): String =
    name.removePrefix("ic_").replace('_', ' ').replace('-', ' ').replace('.', ' ').trim()

/**
 * The page "Name and icon" of the app [id], while it is open: the icon pack looked through
 * ([openPack]), its pictures and those read so far. A pack has thousands, so only the ones on the
 * screen are read, the last asked for first, and the oldest are forgotten again.
 */
class AppLookPage(
    val id: String,
    /** What the app calls itself. */
    val ownLabel: String,
    private val catalog: AppCatalog,
) : Entity() {
    /** The pack whose pictures are shown, once one was opened. */
    var pack by state<IconPack?>(null)
        private set

    // `null` while they are read.
    private var found by state<PackPictures?>(null)
    private var ranked = emptyList<String>()

    // The page is drawn again for every few pictures that were read, a search only runs once.
    private var matching: Pair<String, List<String>>? = null

    /** What is looked for among them. */
    var query by state("")

    /** Whether the picture picked last could not be read. */
    var pictureFailed by state(false)
        internal set

    private var read by state(0)
    private val pictures = LinkedHashMap<String, Image?>()
    private val asked = ArrayDeque<String>()
    private var reading = false

    /** Shows the pictures of [pack]. [label] is what the app is called now. */
    fun openPack(pack: IconPack, label: String) {
        query = ""
        if (pack.id == this.pack?.id) return
        closePack()
        this.pack = pack
        launch {
            val names = catalog.picturesOf(pack.id, id)
            if (this@AppLookPage.pack != pack) return@launch
            ranked = names.ranked(listOf(ownLabel, label))
            found = names
        }
    }

    /** Lets go of the pack's pictures. */
    fun closePack() {
        pack = null
        found = null
        ranked = emptyList()
        matching = null
        pictures.clear()
        asked.clear()
    }

    /** The names of the pictures for the query, or `null` while the pack is read. */
    fun shown(): List<String>? {
        val pictures = found ?: return null
        val query = query.trim()
        if (query.isEmpty()) return ranked
        return (matching?.takeIf { it.first == query } ?: (query to pictures.matching(query)).also { matching = it }).second
    }

    /**
     * How many readings there were: a view that shows [pictureOf] reads it, to be drawn again
     * when more of them are there.
     */
    val readings: Int get() = read

    /** The picture [name], or `null` while it is not read yet and when it cannot be. */
    fun pictureOf(name: String): Image? {
        if (name in pictures) return pictures[name]
        if (name !in asked) asked.addLast(name)
        // What was scrolled past is asked for again if it comes back.
        if (asked.size > ASKED) asked.removeFirst()
        if (!reading) readOn()
        return null
    }

    /** Whether the picture [name] was read, and there is none. */
    fun isMissing(name: String): Boolean = name in pictures && pictures[name] == null

    private fun readOn() {
        reading = true
        launch {
            try {
                while (asked.isNotEmpty()) {
                    val from = pack ?: break
                    val some = List(minOf(AT_ONCE, asked.size)) { asked.removeLast() }
                    val found = some.map { it to catalog.picture(OwnIcon(from.id, it)) }
                    if (from != pack) continue
                    pictures.putAll(found)
                    while (pictures.size > KEPT) pictures.remove(pictures.keys.first())
                    read++
                }
            } finally {
                reading = false
            }
        }
    }

    private companion object {
        // About a screen of them, then two on a tablet.
        const val ASKED = 90
        const val KEPT = 180

        // As many as are drawn together: one by one the page would be laid out for each.
        const val AT_ONCE = 10
    }
}
