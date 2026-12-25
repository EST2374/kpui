package dev.kpui

/** A part of a picture of a window that a tap does something with: its element's key ([Div.id]), what is said for it, and its box. */
internal class PicturePart(val key: Any, val says: String, val bounds: Rect)

/**
 * What a picture of a window cannot do by itself, for a host that puts it where there are no
 * views of kpui's, a phone's home screen: [parts], the elements that take a click and have an
 * `id`, and [says], what a screen reader has to say for all the rest, in reading order.
 */
internal class PictureParts(val says: String, val parts: List<PicturePart>)

/** The [PictureParts] of the frame drawn last; an element for whose key [takesTaps] says no is only read. */
internal fun Window.pictureParts(takesTaps: (key: Any) -> Boolean): PictureParts {
    val tree = semantics()
    val picture = Rect(0f, 0f, width, height)
    val parts = ArrayList<PicturePart>()
    val says = StringBuilder()
    fun visit(id: Int) {
        val node = tree.node(id) ?: return
        val box = node.visibleBounds.intersect(picture)
        val shows = box.width > 0f && box.height > 0f
        val key = if (AccessibilityAction.Default in node.actions) elementIdOf(node)?.key else null
        if (shows && key != null && takesTaps(key)) {
            parts += PicturePart(key, tree.spokenText(id), box)
        } else {
            if (shows) for (text in arrayOf(node.label, node.value)) {
                if (text.isNullOrBlank()) continue
                if (says.isNotEmpty()) says.append(", ")
                says.append(text.trim())
            }
            for (child in node.children) visit(child)
        }
    }
    for (root in tree.roots) visit(root)
    return PictureParts(says.toString(), parts)
}
