package dev.kpui.examples.apps.launcher

import dev.kpui.Image

/** An installed icon pack: an app that brings icons for other apps, in the format most launchers read. */
class IconPack(
    /** Its package, which the settings keep. */
    val id: String,
    val label: String,
    val icon: Image? = null,
)

/**
 * What an icon pack's `appfilter.xml` says: which of its pictures belongs to which app, and how to
 * frame the apps it has none for. The platform reads the file and hands over one element after the
 * other ([add]). Packs list ten thousand apps and more, so only the [wanted] ones are kept.
 */
class IconPackFilter(private val wanted: Set<String>) {
    private val pictures = HashMap<String, String>()
    private val calendars = HashMap<String, String>()

    /** What lies behind an app's own icon, what is cut out of it and what lies over it; one of each is used. */
    val backs = ArrayList<String>()
    val masks = ArrayList<String>()
    val covers = ArrayList<String>()

    /** How large an app's own icon stands in the frame, in parts of it. */
    var scale = 1f
        private set

    /** Whether the pack has a frame for the apps it does not know. */
    val hasFrame: Boolean get() = backs.isNotEmpty() || masks.isNotEmpty() || covers.isNotEmpty()

    /** The apps whose icon shows the day of the month, and is old the next day. */
    val dated: Set<String> get() = calendars.keys

    /** The element [tag] of the file, whose attributes [attribute] gives by name. */
    fun add(tag: String, attribute: (String) -> String?) {
        when (tag) {
            "item" -> {
                val id = idOf(attribute("component"))?.takeIf { it in wanted } ?: return
                attribute("drawable")?.takeIf { it.isNotBlank() }?.let { pictures[id] = it }
            }
            "calendar" -> {
                val id = idOf(attribute("component"))?.takeIf { it in wanted } ?: return
                attribute("prefix")?.takeIf { it.isNotBlank() }?.let { calendars[id] = it }
            }
            "iconback" -> images(attribute, backs)
            "iconmask" -> images(attribute, masks)
            "iconupon" -> images(attribute, covers)
            // A frame around a speck, or around nothing, is no icon.
            "scale" -> attribute("factor")?.toFloatOrNull()?.takeIf { it > 0f }?.let { scale = it.coerceIn(0.3f, 1.5f) }
        }
    }

    /**
     * The names of the pictures for the app [id], the best first: a calendar's for the [day] of
     * the month, then the one for every day. Empty for an app the pack does not know.
     */
    fun picturesOf(id: String, day: Int): List<String> = listOfNotNull(calendars[id]?.let { "$it$day" }, pictures[id])

    /** The picture for the app [id] that is the same every day. */
    fun pictureOf(id: String): String? = pictures[id]

    private fun images(attribute: (String) -> String?, into: MutableList<String>) {
        attribute("img")?.takeIf { it.isNotBlank() }?.let { into.add(it) }
        // Counted from 1 without a gap, in every pack there is.
        var i = 1
        while (true) into.add(attribute("img${i++}")?.takeIf { it.isNotBlank() } ?: return)
    }

    companion object {
        /**
         * The [LauncherApp.id] of a component as the file writes it, `ComponentInfo{package/class}`
         * with the class whole or from its dot on; `null` for what names no app, such as `:SMS`.
         */
        fun idOf(component: String?): String? {
            val inner = component?.substringAfter('{', "")?.substringBefore('}')?.trim().orEmpty()
            val app = inner.substringBefore('/')
            val name = inner.substringAfter('/', "")
            if (app.isEmpty() || name.isEmpty()) return null
            return if (name.startsWith('.')) "$app/$app$name" else "$app/$name"
        }
    }
}
