package dev.kpui.examples.apps.skin

import dev.kpui.*
import dev.kpui.examples.apps.weather.Json

/**
 * [skin] as the manifest that says it, the other way round of [SkinManifest]: checked, it gives the same
 * skin again. It is what somebody starts from who changes one that came without its text.
 */
internal fun SkinContract.manifestOf(skin: Skin): Map<String, Any?> = entries(
    "format" to 1, "app" to app, "contract" to version,
    "id" to skin.id, "name" to skin.name, "author" to skin.author.ifEmpty { null }, "version" to skin.version,
    "colors" to entries("light" to colors(skin.light), "dark" to colors(skin.dark)),
    "shape" to entries("corners" to CORNERS.nameOf(skin.corners), "radius" to skin.radius, "gap" to skin.gap),
    "type" to entries("family" to FONTS.nameOf(skin.font)),
    "roles" to skin.roles.mapValues { (_, style) ->
        entries(
            "fill" to style.fill?.written(), "text" to style.text?.written(), "size" to style.size,
            "weight" to WEIGHTS.nameOf(style.weight), "radius" to style.radius, "corners" to CORNERS.nameOf(style.corners),
        )
    }.filterValues { it.isNotEmpty() },
    "icons" to skin.icons,
    "layout" to skin.layout?.let { entries("regions" to it.regions, "share" to it.share, "grid" to rowsOf(it)) },
)

/** [pairs] as an object, without what has nothing in it. */
private fun entries(vararg pairs: Pair<String, Any?>): Map<String, Any?> =
    pairs.toMap().filterValues { it != null && (it !is Map<*, *> || it.isNotEmpty()) }

private fun colors(set: Map<ColorToken, Color>) = set.entries.associate { (token, color) -> token.key to color.hex() }

private fun <T> Map<String, T>.nameOf(value: T?): String? = if (value == null) null else entries.firstOrNull { it.value == value }?.key

/** The rows of slot names that [SkinLayout.grid] reads. */
internal fun rowsOf(layout: SkinLayout): List<List<String?>> = List(layout.rows) { y ->
    List(layout.columns) { x ->
        layout.grid.firstOrNull { x + 1 in it.column until it.column + it.columns && y + 1 in it.row until it.row + it.rows }?.slot
    }
}

/** An opaque colour as a manifest writes it, `#1b5e3f`. */
internal fun Color.hex(): String = "#" + (argb and 0xFFFFFF).toString(16).padStart(6, '0')

internal fun SkinPaint.written(): String = token?.key ?: fixed.hex()

/**
 * The value at [path] of this object set to [value], or taken out where it is `null`; an object that
 * has nothing left in it goes too. Everything else stays, also what this app does not know.
 */
internal fun Map<*, *>.with(path: List<String>, value: Any?): Map<String, Any?> {
    val out = LinkedHashMap<String, Any?>()
    for ((key, old) in this) out[key.toString()] = old
    val key = path.first()
    val new = if (path.size == 1) value else ((out[key] as? Map<*, *>) ?: emptyMap<String, Any?>()).with(path.drop(1), value).ifEmpty { null }
    if (new == null) out.remove(key) else out[key] = new
    return out
}

/** [value] as JSON that a person edits: an object on a line of its own where it is short, a row of the grid always. */
internal fun readableJson(value: Any?, indent: String = ""): String {
    val inner = "$indent  "
    return when (value) {
        is Map<*, *> -> {
            val line = value.entries.joinToString(prefix = "{ ", postfix = " }") { (key, item) -> Json.write(key.toString()) + ": " + scalar(item) }
            when {
                value.isEmpty() -> "{}"
                value.values.none { it is Map<*, *> || it is List<*> } && indent.length + line.length <= LINE -> line
                else -> value.entries.joinToString(",\n", "{\n", "\n$indent}") { (key, item) -> inner + Json.write(key.toString()) + ": " + readableJson(item, inner) }
            }
        }
        is List<*> ->
            if (value.none { it is Map<*, *> || it is List<*> }) value.joinToString(prefix = "[", postfix = "]") { scalar(it) }
            else value.joinToString(",\n", "[\n", "\n$indent]") { inner + readableJson(it, inner) }
        else -> scalar(value)
    }
}

// 8 and not 8.0, as a person writes it; a size's own 7.9 comes as a Float, which a Double would write as 7.900000095367432.
private fun scalar(value: Any?): String = when (value) {
    is Float -> if (value == value.toInt().toFloat()) value.toInt().toString() else value.toString()
    is Double -> if (value == value.toInt().toDouble()) value.toInt().toString() else value.toString()
    else -> Json.write(value)
}

private const val LINE = 100
