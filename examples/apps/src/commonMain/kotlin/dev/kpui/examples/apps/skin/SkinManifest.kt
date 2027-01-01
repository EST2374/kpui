package dev.kpui.examples.apps.skin

import dev.kpui.*
import dev.kpui.examples.apps.weather.Json

/** The part of a skin an issue is in: what falls back to the app's own when it is an error. */
enum class SkinPart { Whole, Colors, Shape, Type, Icons, Layout }

/** Something about a manifest: where ([path], as `roles.digit.fill`) and what, for its designer to read. */
data class SkinIssue(val part: SkinPart, val path: String, val message: String, val isError: Boolean = true) {
    override fun toString(): String = (if (isError) "error" else "note") + " at " + path.ifEmpty { "the manifest" } + ": " + message
}

/** The names of the corners in a manifest. */
internal val CORNERS = CornerStyle.entries.associateBy { it.name.lowercase() }
internal val WEIGHTS = mapOf("light" to FontWeight.Light, "normal" to FontWeight.Normal, "medium" to FontWeight.Medium, "semibold" to FontWeight.SemiBold, "bold" to FontWeight.Bold)
internal val FONTS = mapOf("sans" to "sans-serif", "serif" to "serif", "mono" to "monospace")
private val ID = Regex("[a-z0-9]+([.-][a-z0-9]+)*")

/** The opaque colour that [text] says as `#1b5e3f`, or `null`. */
internal fun hexColor(text: String): Color? {
    if (text.length != 7 || text[0] != '#') return null
    if (text.drop(1).any { it !in '0'..'9' && it !in 'a'..'f' && it !in 'A'..'F' }) return null
    return rgb(text.drop(1).toInt(16))
}

/**
 * Reads a manifest (`docs/SKINS.md`) against a [contract]: types, names and ranges. What is wrong
 * is told to [issues] and left out of the skin. Whether what is left can be read and used is
 * [SkinValidator]'s to say, through which everybody else goes.
 */
internal class SkinManifest(private val contract: SkinContract, private val issues: MutableList<SkinIssue>) {
    /** Whether [read] found a skin that only a newer version of the app can show. */
    var needsUpdate = false
        private set

    fun read(text: String): Skin? {
        if (text.length > SkinValidator.MOST_LENGTH) return refuse("", "longer than ${SkinValidator.MOST_LENGTH} characters")
        val json = try {
            Json.parse(text)
        } catch (e: IllegalArgumentException) {
            return refuse("", "no JSON: ${e.message}")
        }
        val top = Fields(json as? Map<*, *> ?: return refuse("", "a manifest is an object"), "", SkinPart.Whole)
        val format = top.number("format")
        if (format != FORMAT) return refuse("format", "this app reads format ${FORMAT.toInt()}")
        if (top.text("app") != contract.app) return refuse("app", "this is no skin for \"${contract.app}\"")
        val made = top.number("contract") ?: return refuse("contract", "the version of the app's contract is missing")
        if (made > contract.version) {
            needsUpdate = true
            return refuse("contract", "made for a newer version of the app (${made.toInt()}, this one has ${contract.version})")
        }
        val id = top.text("id") ?: return refuse("id", "missing")
        if (!ID.matches(id) || id == Skin.DEFAULT) return refuse("id", "small letters, digits, dots and hyphens, and not \"${Skin.DEFAULT}\"")
        val name = top.text("name")?.ifBlank { null } ?: return refuse("name", "missing")

        val colors = top.sub("colors", SkinPart.Colors)
        val shape = top.sub("shape", SkinPart.Shape)
        val type = top.sub("type", SkinPart.Type)
        val icons = top.sub("icons", SkinPart.Icons)
        val roles = top.sub("roles", SkinPart.Colors)
        val skin = Skin(
            id = id, name = name, author = top.text("author").orEmpty(),
            version = top.number("version", VERSIONS)?.toInt() ?: 1,
            light = palette(colors?.sub("light", SkinPart.Colors)),
            dark = palette(colors?.sub("dark", SkinPart.Colors)),
            corners = shape?.choice("corners", CORNERS),
            radius = shape?.number("radius", RADII),
            gap = shape?.number("gap", GAPS),
            font = type?.choice("family", FONTS),
            roles = roles?.keys()?.mapNotNull { role(roles, it) }?.toMap().orEmpty(),
            icons = icons?.keys()?.mapNotNull { icon(icons, it) }?.toMap().orEmpty(),
            layout = top.sub("layout", SkinPart.Layout)?.let(::layout),
        )
        listOf(top, colors, shape, type).forEach { it?.finish() }
        return skin
    }

    private fun refuse(path: String, message: String): Skin? {
        issues.add(SkinIssue(SkinPart.Whole, path, message))
        return null
    }

    private fun palette(fields: Fields?): Map<ColorToken, Color> {
        if (fields == null) return emptyMap()
        val out = LinkedHashMap<ColorToken, Color>()
        for (token in ColorToken.entries) fields.color(token.key)?.let { out[token] = it }
        fields.finish()
        return out
    }

    private fun role(roles: Fields, id: String): Pair<String, RoleStyle>? {
        val fields = roles.sub(id, SkinPart.Colors) ?: return null
        if (!contract.hasRole(id)) {
            roles.wrong(id, "no such role; there are ${contract.roles.joinToString { it.id }}")
            return null
        }
        val ground = contract.role(id).on
        val fill = fields.paint("fill")
        if (ground != null && fill != null) fields.wrong("fill", "it lies on \"${ground.id}\" and has no ground of its own")
        val style = RoleStyle(
            fill = fill.takeIf { ground == null }, text = fields.paint("text"),
            size = fields.number("size", contract.role(id).sizes, SkinPart.Type), weight = fields.choice("weight", WEIGHTS, SkinPart.Type),
            radius = fields.number("radius", RADII, SkinPart.Shape), corners = fields.choice("corners", CORNERS, SkinPart.Shape),
        )
        fields.finish()
        return id to style
    }

    private fun icon(icons: Fields, slot: String): Pair<String, String>? {
        val data = icons.text(slot, MAX_ICON) ?: return null
        if (slot !in contract.icons) {
            icons.wrong(slot, "no icon of this name; there are ${contract.icons.joinToString()}")
            return null
        }
        // Read here once, so that a path nobody can draw never reaches a frame, nor one that
        // leaves its button and paints over the app.
        val drawn = try {
            val path = Path.svg(data)
            path.coordinateCount > 2 && (0 until path.coordinateCount).all { path.coordinate(it) in ICON_BOX }
        } catch (e: Exception) {
            false
        }
        if (!drawn) icons.wrong(slot, "no SVG path data on a grid of 24 × 24")
        return if (drawn) slot to data else null
    }

    private fun layout(fields: Fields): SkinLayout? {
        val own = contract.layout
        val before = issues.count { it.isError }
        val regions = fields.names("regions") ?: own.regions
        if (regions.sorted() != own.regions.sorted()) fields.wrong("regions", "each of ${own.regions.joinToString()} once")
        val share = fields.number("share", contract.shares) ?: own.share
        val rows = fields.rows("grid")
        fields.finish()
        if (rows == null) return if (issues.count { it.isError } == before) own.copy(regions = regions, share = share) else null

        val columns = rows.maxOfOrNull { it.size } ?: 0
        when {
            rows.size !in 1..MAX_TRACKS || columns !in 1..MAX_TRACKS -> fields.wrong("grid", "1 to $MAX_TRACKS rows and columns")
            rows.any { it.size != columns } -> fields.wrong("grid", "rows of different lengths; an empty cell is null")
        }
        val grid = SkinLayout.grid(rows) { fields.wrong("grid", "the cells of \"$it\" are no rectangle") }
        for (slot in grid) if (contract.slot(slot.slot) == null) fields.wrong("grid", "there is no slot \"${slot.slot}\"")
        val placed = grid.mapTo(HashSet()) { it.slot }
        for (slot in contract.slots) if (slot.required && slot.id !in placed) fields.wrong("grid", "\"${slot.id}\" (${slot.label}) is missing")
        return if (issues.count { it.isError } == before) SkinLayout(regions, columns, rows.size, grid, share) else null
    }

    /** An object of the manifest: each value read by its type, what is wrong told with its path. */
    private inner class Fields(private val map: Map<*, *>, private val path: String, private val part: SkinPart) {
        private val read = HashSet<String>()

        fun keys(): List<String> = map.keys.map { it.toString() }

        private fun at(key: String) = if (path.isEmpty()) key else "$path.$key"

        fun wrong(key: String, message: String, part: SkinPart = this.part) {
            issues.add(SkinIssue(part, at(key), message))
        }

        private fun value(key: String): Any? = map[key].also { read.add(key) }

        fun sub(key: String, part: SkinPart): Fields? {
            val value = value(key) ?: return null
            if (value is Map<*, *>) return Fields(value, at(key), part)
            wrong(key, "an object is expected", part)
            return null
        }

        fun text(key: String, longest: Int = MAX_NAME): String? {
            val value = value(key) ?: return null
            if (value is String && value.length <= longest && value.none { it.isISOControl() }) return value
            wrong(key, "one line of at most $longest characters is expected")
            return null
        }

        fun number(key: String): Double? {
            val value = value(key) ?: return null
            if (value is Double && value.isFinite()) return value
            wrong(key, "a number is expected")
            return null
        }

        fun number(key: String, range: ClosedFloatingPointRange<Float>, part: SkinPart = this.part): Float? {
            val value = value(key) ?: return null
            val number = (value as? Double)?.toFloat()
            if (number != null && number in range) return number
            wrong(key, "a number from ${short(range.start)} to ${short(range.endInclusive)} is expected", part)
            return null
        }

        fun <T> choice(key: String, choices: Map<String, T>, part: SkinPart = this.part): T? {
            val value = value(key) ?: return null
            return choices[value] ?: null.also { wrong(key, "one of ${choices.keys.joinToString()} is expected", part) }
        }

        // Only opaque colours: what shows through one would decide on the contrast.
        fun color(key: String): Color? {
            val value = value(key) ?: return null
            return (value as? String)?.let(::hexColor) ?: null.also { wrong(key, "a colour as \"#1b5e3f\" is expected") }
        }

        fun paint(key: String): SkinPaint? {
            val value = value(key) ?: return null
            ColorToken.entries.firstOrNull { it.key == value }?.let { return SkinPaint(it) }
            (value as? String)?.let(::hexColor)?.let { return SkinPaint(fixed = it) }
            wrong(key, "a colour as \"#1b5e3f\" or one of ${ColorToken.entries.joinToString { it.key }} is expected")
            return null
        }

        fun names(key: String): List<String>? {
            val value = value(key) ?: return null
            if (value is List<*> && value.all { it is String }) return value.map { it as String }
            wrong(key, "a list of names is expected")
            return null
        }

        fun rows(key: String): List<List<String?>>? {
            val value = value(key) ?: return null
            if (value is List<*> && value.all { row -> row is List<*> && row.all { it == null || it is String } }) {
                return value.map { row -> (row as List<*>).map { it as String? } }
            }
            wrong(key, "a list of rows, each a list of slot names, is expected")
            return emptyList()
        }

        /** Notes what nobody asked for: a slip of the pen, or something a newer app knows. */
        fun finish() {
            for (key in keys()) if (key !in read) issues.add(SkinIssue(part, at(key), "not known here and left out", isError = false))
        }
    }

    // 40 and 2.2, and not the 40.0 that a browser would write another way than the JVM.
    private fun short(value: Float): String = if (value == value.toInt().toFloat()) value.toInt().toString() else value.toString()

    companion object {
        private const val FORMAT = 1.0
        private const val MAX_NAME = 60
        private const val MAX_ICON = 2000
        private const val MAX_TRACKS = 8
        // The grid and a little more, for the control points of its curves.
        private val ICON_BOX = -4f..28f
        val RADII = 0f..40f
        private val VERSIONS = 1f..9999f
        val GAPS = 2f..16f
    }
}
