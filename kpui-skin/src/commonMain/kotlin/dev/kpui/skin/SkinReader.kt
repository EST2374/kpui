package dev.kpui.skin

import dev.kpui.*

/** The part of a skin an issue is in: what goes back to the app's own look because of it. */
sealed interface SkinPart {
    /** Nothing of the file can be used. */
    data object Whole : SkinPart

    /** The one value the issue names; it is left out. */
    data object Value : SkinPart

    /** All colours and styles: two palettes mixed are nobody's design. */
    data object Styles : SkinPart

    /** The arrangements of one [screen]. */
    data class Screen(val screen: String) : SkinPart
}

/** Something about a manifest: where ([path], as `styles.digit.size`) and what, for its designer to read. */
data class SkinIssue(val part: SkinPart, val path: String, val message: String, val isError: Boolean = true) {
    override fun toString(): String = (if (isError) "error" else "note") + " at " + path.ifEmpty { "the manifest" } + ": " + message
}

/** What the id of a skin is made of: it is the name of its file as well ([SkinFiles]). */
internal val SKIN_ID = Regex("[a-z0-9]+([.-][a-z0-9]+)*")
private val NAME = Regex("[A-Za-z][A-Za-z0-9]{0,39}")
private val THEME_COLORS = ThemeColor.entries.mapTo(HashSet()) { it.key }
private val WALLPAPER_COLORS = WallpaperColor.entries.mapTo(HashSet()) { it.key }

/**
 * Reads a manifest against a [contract]: types, names and ranges. What is wrong is told to
 * [issues] and left out. [own] is the app's own look, `null` while that one is read itself.
 * Whether what is left can be read and used is [SkinValidator]'s to say. [pictures] are the names of
 * those that came with it, `null` while nobody knows, and then none of them is missed.
 */
internal class SkinReader(
    private val contract: SkinContract, private val own: SkinManifest?, private val issues: MutableList<SkinIssue>, private val pictures: Set<String>? = null,
) {
    private var tokens = Tokens()
    private var styles: Set<String> = emptySet()
    private val used = HashSet<String>()

    /** Whether [read] found a skin that only a newer version of the app can show. */
    var needsUpdate = false
        private set

    fun read(text: String): SkinManifest? {
        if (text.length > SkinManifest.MAX_LENGTH) return refuse("", "longer than ${SkinManifest.MAX_LENGTH} characters")
        val json = try {
            SkinJson.parse(text)
        } catch (e: IllegalArgumentException) {
            return refuse("", "no JSON: ${e.message}")
        }
        val top = Fields(json as? Map<*, *> ?: return refuse("", "a manifest is an object"), "")
        val format = top.number("format", 1f..9999f) ?: return refuse("format", "missing")
        if (format.toInt() != SkinManifest.FORMAT) {
            return if (format > SkinManifest.FORMAT) newer("format") else refuse("format", "this app reads format ${SkinManifest.FORMAT}")
        }
        val app = top.text("app") ?: return refuse("app", "the app it is for is missing")
        if (app != contract.app) return refuse("app", "this skin is for \"$app\" and not for \"${contract.app}\"")
        val made = top.number("contract", 1f..9999f) ?: return refuse("contract", "the version of the app's contract is missing")
        if (made.toInt() > contract.version) return newer("contract")
        val id = top.text("id") ?: return refuse("id", "missing")
        if (!SKIN_ID.matches(id) || own != null && id == SkinManifest.DEFAULT) return refuse("id", "small letters, digits, dots and hyphens, and not \"${SkinManifest.DEFAULT}\"")
        val name = top.text("name")?.ifBlank { null } ?: return refuse("name", "missing")

        val author = top.text("author").orEmpty()
        val version = top.number("version", 1f..9999f)?.toInt() ?: 1
        tokens = top.sub("tokens")?.let(::tokens) ?: Tokens()
        val styleFields = top.sub("styles")
        val names = styleFields?.names().orEmpty()
        styles = names.toSet() + own?.styles?.keys.orEmpty()
        val read = names.mapNotNull { key -> styleFields?.sub(key)?.let { key to style(it) } }.toMap()
        val screenFields = top.sub("screens")
        val screens = screenFields?.keys().orEmpty().mapNotNull { key -> screen(screenFields!!, key)?.let { key to it } }.toMap()
        top.finish()
        // "digits" for "digit": nothing would show what was meant.
        for (key in names) if (key !in contract.roles && key !in used) {
            issues.add(SkinIssue(SkinPart.Value, "styles.$key", "nothing has this style; the app's are ${contract.roles.joinToString()}", isError = false))
        }
        return SkinManifest(contract.app, made.toInt(), id, name, author, version, tokens, read, screens)
    }

    private fun newer(path: String): SkinManifest? {
        needsUpdate = true
        return refuse(path, "made for a newer version of the app: please update it")
    }

    private fun refuse(path: String, message: String): SkinManifest? {
        issues.add(SkinIssue(SkinPart.Whole, path, message))
        return null
    }

    // ---- tokens and styles ----------------------------------------------------------------

    private fun tokens(fields: Fields): Tokens {
        val colors = fields.sub("colors")
        val sizes = fields.sub("sizes")
        val icons = fields.sub("icons")
        return Tokens(
            light = colors?.sub("light")?.let(::colors).orEmpty(),
            dark = colors?.sub("dark")?.let(::colors).orEmpty(),
            sizes = sizes?.names().orEmpty().mapNotNull { key -> sizes?.number(key, 0f..200f)?.let { key to it } }.toMap(),
            icons = icons?.keys().orEmpty().mapNotNull { key -> icon(icons!!, key)?.let { key to it } }.toMap(),
            corners = fields.choice("corners", CORNERS),
            font = fields.choice("font", FONTS),
        ).also {
            colors?.finish()
            fields.finish()
        }
    }

    private fun colors(fields: Fields): Map<String, Color> =
        fields.names().mapNotNull { key -> fields.color(key)?.let { key to it } }.toMap()

    private fun icon(icons: Fields, slot: String): String? {
        val data = icons.text(slot, MAX_ICON) ?: return null
        val isPicture = SkinPackage.isPicture(data)
        val there = contract.slots.filterIsInstance<ActionSlot>().filter { it.icon != null }.flatMap { owner -> listOf(owner.id) + owner.icons.keys.map { "${owner.id}.$it" } }
        if (slot !in there) {
            icons.wrong(slot, "no slot of this name has an icon; there are ${there.joinToString()}")
            return null
        }
        if (isPicture) return data.takeIf { icons.has(slot, it) }
        // Read here once, so that a path nobody can draw never reaches a frame, nor one that
        // leaves its button and paints over the app.
        val isDrawn = try {
            val path = Path.svg(data)
            path.coordinateCount > 2 && (0 until path.coordinateCount).all { path.coordinate(it) in ICON_BOX }
        } catch (e: Exception) {
            false
        }
        if (!isDrawn) icons.wrong(slot, "no SVG path data on a grid of 24 × 24, and no picture")
        return data.takeIf { isDrawn }
    }

    private fun style(fields: Fields): SlotStyle = SlotStyle(
        image = fields.image()?.takeIf {
            // What is seen until the picture is there, and wherever it is not.
            val fill = fields.any("fill")
            val isSolid = fill != null && fill != SkinPaint.None.name && "alpha" !in fields
            if (!isSolid) fields.wrong("image", "a picture needs a solid fill below it, in the same style")
            isSolid
        },
        fill = fields.paint("fill", none = true), text = fields.paint("text"),
        size = fields.size("size", TEXT), weight = fields.choice("weight", WEIGHTS), font = fields.choice("font", FONTS),
        radius = fields.size("radius", RADII), corners = fields.choice("corners", CORNERS),
        border = fields.paint("border", none = true), align = fields.choice("align", ALIGNS),
        fillOn = fields.paint("fillOn"), textOn = fields.paint("textOn"), face = fields.face("face"),
        word = fields.choice("word", WORDS), stroke = fields.number("stroke", STROKES), floats = fields.flag("floats"),
        alpha = fields.alpha("alpha"),
    ).also { fields.finish() }

    // ---- arrangements ---------------------------------------------------------------------

    private fun screen(fields: Fields, id: String): List<Arrangement>? {
        val path = fields.at(id)
        val part = SkinPart.Screen(id)
        val before = issues.count { it.isError }
        fun wrong(message: String): List<Arrangement>? {
            issues.add(SkinIssue(part, path, message))
            return null
        }
        val value = fields.any(id)
        val screen = contract.screen(id) ?: return wrong("no screen of this name; there are ${contract.screens.joinToString { it.id }}")
        if (value !is List<*> || value.isEmpty()) return wrong("a list of arrangements is expected")
        if (value.size > SizeRule.entries.size + 1) return wrong("more arrangements than there are sizes")
        // What the app's own look arranges is what the app lets skins arrange.
        val sizes: Set<SizeRule?> = own?.screens?.get(id)?.mapTo(HashSet()) { it.whenSize } ?: setOf(null, *SizeRule.entries.toTypedArray())
        val out = ArrayList<Arrangement>()
        for ((at, item) in value.withIndex()) {
            val arrangement = Fields(item as? Map<*, *> ?: return wrong("an arrangement is an object"), "$path[$at]", part)
            val rule = arrangement.choice("when", SizeRule.entries.associateBy { it.key })
            val dress = arrangement.sub("styles")
            // Only what there is a style for: a name that is new here would be nobody's.
            val own = dress?.keys().orEmpty().mapNotNull { key ->
                if (key in styles || key in contract.roles) dress!!.sub(key)?.let { key to style(it) }
                else null.also { dress!!.any(key); dress.wrong(key, "there is no style \"$key\"") }
            }.toMap()
            val root = arrangement.sub("root")
            if (root == null) arrangement.wrong("root", "missing") else {
                count = 0
                val node = node(root, screen, 0)
                if (out.any { it.whenSize == rule }) arrangement.wrong("when", "there are two for the same size")
                if (node != null) {
                    complete(node, screen, rule, arrangement)
                    if (rule in sizes) out.add(Arrangement(rule, node, own))
                    else issues.add(SkinIssue(part, arrangement.at("when"), "the app keeps its own arrangement for this size; left out", isError = false))
                }
            }
            arrangement.finish()
        }
        return if (issues.count { it.isError } == before) out.ifEmpty { null } else null
    }

    private var count = 0

    private fun node(fields: Fields, screen: SkinScreen, depth: Int): Node? {
        val kinds = NODES.filter { it in fields }
        if (kinds.size != 1) {
            fields.wrong("", "one of ${NODES.joinToString()} is expected")
            return null
        }
        if (depth > MAX_NODE_DEPTH || ++count > MAX_NODES) {
            fields.wrong("", "more than $MAX_NODES parts, or more than $MAX_NODE_DEPTH inside each other")
            return null
        }
        val node: Node? = when (val kind = kinds.single()) {
            "slot" -> fields.text("slot")?.let { Place(it, fields.number("weight", WEIGHT), fields.size("width", MEASURES), fields.size("height", MEASURES), columns(fields, it)) }
            "page" -> page(fields, screen, depth)
            "space" -> fields.number("space", WEIGHT)?.let { Space(it) }
            "image" -> fields.image()?.let { Picture(it, fields.number("weight", WEIGHT), fields.size("width", MEASURES), fields.size("height", MEASURES)) }
            "grid" -> grid(fields)
            else -> {
                val children = fields.list(kind).orEmpty()
                val style = fields.text("style")
                if (style != null && style !in styles) fields.wrong("style", "there is no style \"$style\"")
                if (style != null) used.add(style)
                Box(
                    if (kind == "row") Direction.Row else Direction.Column,
                    children.mapIndexedNotNull { at, child ->
                        val path = "${fields.at(kind)}[$at]"
                        if (child is Map<*, *>) node(Fields(child, path, fields.part), screen, depth + 1)?.also {
                            // Its own size would be that of the file: nobody means that.
                            if (it is Picture && it.weight == null && (if (kind == "row") it.width else it.height) == null) {
                                issues.add(SkinIssue(fields.part, path, "a picture needs a weight or a ${if (kind == "row") "width" else "height"} here"))
                            }
                        }
                        else null.also { issues.add(SkinIssue(fields.part, path, "an object is expected")) }
                    },
                    fields.size("gap", GAPS), fields.pad("pad"), style, fields.number("weight", WEIGHT), fields.size("width", MEASURES), fields.size("height", MEASURES),
                )
            }
        }
        fields.finish()
        return node
    }

    private fun columns(fields: Fields, slot: String): Int? {
        val columns = fields.number("columns", 1f..MAX_TRACKS.toFloat())?.toInt() ?: return null
        val most = (contract.slot(slot) as? AreaSlot)?.mostColumns ?: 1
        if (columns > most) fields.wrong("columns", if (most == 1) "\"$slot\" has no columns" else "\"$slot\" has at most $most")
        return columns
    }

    private fun page(fields: Fields, screen: SkinScreen, depth: Int): Node? {
        fun over(key: String): Node? = fields.sub(key)?.let { part ->
            node(part, screen, depth + 1)?.also { if (it.height == null) part.wrong("height", "what lies over a page needs a height") }
        }
        val slot = fields.text("page") ?: return null
        if (contract.slot(slot).let { it != null && it !is AreaSlot }) fields.wrong("page", "\"$slot\" is no part that can scroll")
        return Page(slot, over("top"), over("bottom"), columns(fields, slot), fields.number("weight", WEIGHT))
    }

    private fun grid(fields: Fields): Node? {
        val rows = fields.list("grid") ?: return null
        if (rows.any { row -> row !is List<*> || row.any { it != null && it !is String } }) {
            fields.wrong("grid", "a list of rows, each a list of slots, is expected")
            return null
        }
        val grid = Grid(
            rows.map { row -> (row as List<*>).map { it as String? } }, fields.size("gap", GAPS), fields.pad("pad"),
            fields.number("weight", WEIGHT), fields.size("width", MEASURES), fields.size("height", MEASURES),
        )
        when {
            grid.rows !in 1..MAX_TRACKS || grid.columns !in 1..MAX_TRACKS -> fields.wrong("grid", "1 to $MAX_TRACKS rows and columns")
            grid.areas.any { it.size != grid.columns } -> fields.wrong("grid", "rows of different lengths; an empty cell is null")
            else -> grid.places { fields.wrong("grid", "the cells of \"$it\" are no rectangle") }
        }
        return grid
    }

    /** Every slot once, and none that is not the screen's. */
    private fun complete(root: Node, screen: SkinScreen, rule: SizeRule?, arrangement: Fields) {
        val there = root.slots()
        val known = screen.slots.associateBy { it.id }
        fun instead(slot: Slot?): String? = (slot as? ActionSlot)?.insteadOf
        // By the slots that a part of the app's own stands for, the part that does.
        val covered = there.distinct().mapNotNull { known[it] as? AreaSlot }.flatMap { area -> area.covers.map { it.id to area } }.toMap()
        for (id in there.distinct()) {
            if (id !in known) arrangement.wrong("root", "there is no slot \"$id\" on this screen")
            else if (id in covered) arrangement.wrong("root", "\"$id\" is in \"${covered[id]}\" already")
            else instead(known[id])?.let { arrangement.wrong("root", "\"$id\" comes by itself where \"$it\" is") }
        }
        for ((id, times) in there.groupingBy { it }.eachCount()) if (times > 1) arrangement.wrong("root", "\"$id\" is there $times times")
        for (slot in screen.slots) if (screen.needs(slot, rule) && slot.id !in there && slot.id !in covered && instead(slot) == null) arrangement.wrong("root", "\"${slot.id}\" (${slot.label}) is missing")
    }

    /** An object of the manifest: each value read by its type, what is wrong told with its path. */
    private inner class Fields(private val map: Map<*, *>, private val path: String, val part: SkinPart = SkinPart.Value) {
        private val read = HashSet<String>()

        fun keys(): List<String> = map.keys.map { it.toString() }

        operator fun contains(key: String): Boolean = key in map

        /** The keys a designer made up, without those that are no name. */
        fun names(): List<String> = keys().filter { key ->
            (NAME.matches(key) && key != SkinPaint.None.name).also { if (!it) { any(key); wrong(key, "a name of letters and digits is expected") } }
        }

        fun at(key: String) = if (path.isEmpty()) key else if (key.isEmpty()) path else "$path.$key"

        fun wrong(key: String, message: String) {
            issues.add(SkinIssue(part, at(key), message))
        }

        fun any(key: String): Any? = map[key].also { read.add(key) }

        fun sub(key: String): Fields? {
            val value = any(key) ?: return null
            if (value is Map<*, *>) return Fields(value, at(key), part)
            wrong(key, "an object is expected")
            return null
        }

        fun list(key: String): List<*>? = any(key).let { it as? List<*> ?: null.also { wrong(key, "a list is expected") } }

        fun text(key: String, longest: Int = MAX_NAME): String? {
            val value = any(key) ?: return null
            if (value is String && value.length <= longest && value.none { it.isISOControl() }) return value
            wrong(key, "one line of at most $longest characters is expected")
            return null
        }

        /** The `image` of a style or a part, with the `fit` beside it. */
        fun image(): SkinImage? {
            val fit = choice("fit", FITS)
            val name = text("image") ?: return null.also { if (fit != null && "image" !in this) wrong("fit", "there is no image that it is for") }
            if (!SkinPackage.isPicture(name)) return null.also { wrong("image", "the name of a picture, as \"wood.png\", is expected") }
            return SkinImage(name, fit ?: ObjectFit.Cover).takeIf { has("image", name) }
        }

        /** Whether a picture of this [name] came with the skin. */
        fun has(key: String, name: String): Boolean = (pictures == null || name in pictures).also {
            if (!it) wrong(key, if (pictures.isNullOrEmpty()) "a skin with pictures is a ZIP file that has them in a folder assets" else "there is no picture \"$name\"; there are ${pictures.joinToString()}")
        }

        fun flag(key: String): Boolean? {
            val value = any(key) ?: return null
            if (value !is Boolean) wrong(key, "true or false is expected")
            return value as? Boolean
        }

        fun number(key: String, range: ClosedFloatingPointRange<Float>): Float? {
            val value = any(key) ?: return null
            val number = (value as? Double)?.toFloat()
            if (number != null && number in range) return number
            wrong(key, "a number from ${short(range.start)} to ${short(range.endInclusive)} is expected")
            return null
        }

        fun size(key: String, range: ClosedFloatingPointRange<Float>): SkinSize? = any(key)?.let { size(key, it, range) }

        /** A size, or [SkinSize.None] for a button that is filled as a whole. */
        fun face(key: String): SkinSize? = if (map[key] == SkinPaint.None.name) SkinSize.None.also { any(key) } else size(key, FACES)

        private fun size(key: String, value: Any, range: ClosedFloatingPointRange<Float>): SkinSize? {
            val number = if (value is String) tokens.sizes[value] else (value as? Double)?.toFloat()
            if (number != null && number in range) return if (value is String) SkinSize(value) else SkinSize(fixed = number)
            wrong(key, "a number from ${short(range.start)} to ${short(range.endInclusive)}, or the name of such a size, is expected")
            return null
        }

        fun pad(key: String): List<SkinSize> {
            val value = any(key) ?: return emptyList()
            val sides = value as? List<*> ?: listOf(value)
            if (sides.size in PADS && sides.none { it == null }) return sides.mapNotNull { size(key, it!!, PADDINGS) }.takeIf { it.size == sides.size }.orEmpty()
            wrong(key, "one number, two or four are expected")
            return emptyList()
        }

        /** One number, or two: over something dark, and over something light. */
        fun alpha(key: String): SkinAlpha? {
            val value = any(key) ?: return null
            if (!contract.isOnWallpaper) return null.also { wrong(key, "only an app that lies on the wallpaper has fills that it shows through") }
            val parts = (value as? List<*> ?: listOf(value)).map { (it as? Double)?.toFloat() }
            if (parts.size in 1..2 && parts.all { it != null && it in ALPHAS }) return SkinAlpha(parts.first()!!, parts.last()!!)
            wrong(key, "a number from ${short(ALPHAS.start)} to 1, or two of them, is expected")
            return null
        }

        fun <T> choice(key: String, choices: Map<String, T>): T? {
            val value = any(key) ?: return null
            return choices[value] ?: null.also { wrong(key, "one of ${choices.keys.joinToString()} is expected") }
        }

        // Only opaque colours: what shows through one would decide on the contrast.
        fun color(key: String): Color? {
            val value = any(key) ?: return null
            return hex(value) ?: null.also { wrong(key, "a colour as \"#1b5e3f\" is expected") }
        }

        fun paint(key: String, none: Boolean = false): SkinPaint? {
            val value = any(key) ?: return null
            if (none && value == SkinPaint.None.name) return SkinPaint.None
            if (value is String && (value in THEME_COLORS || value in tokens.light || value in tokens.dark || contract.isOnWallpaper && value in WALLPAPER_COLORS)) return SkinPaint(value)
            hex(value)?.let { return SkinPaint(fixed = it) }
            wrong(key, "a colour as \"#1b5e3f\" or the name of one is expected")
            return null
        }

        /** Notes what nobody asked for: a slip of the pen, or something a newer app knows. */
        fun finish() {
            for (key in keys()) if (key !in read) issues.add(SkinIssue(part, at(key), "not known here and left out", isError = false))
        }
    }

    private companion object {
        const val MAX_NAME = 60
        const val MAX_ICON = 2000
        const val MAX_TRACKS = 10
        const val MAX_NODES = 120
        const val MAX_NODE_DEPTH = 10
        val NODES = listOf("column", "row", "grid", "slot", "page", "image", "space")
        val PADS = listOf(1, 2, 4)

        // The grid and a little more, for the control points of its curves.
        val ICON_BOX = -4f..28f
        val TEXT = 10f..96f
        val RADII = 0f..64f
        val GAPS = 0f..64f

        // A picture under the middle of a high screen is far from its edge.
        val PADDINGS = 0f..200f
        val WEIGHT = 0.01f..100f
        val MEASURES = 1f..600f
        val FACES = 24f..160f
        val STROKES = 0.5f..4f
        val ALPHAS = 0.05f..1f
    }
}

/** An opaque colour as a manifest writes it, `#1b5e3f`; `null` for anything else. */
internal fun hex(value: Any?): Color? {
    if (value !is String || value.length != 7 || value[0] != '#') return null
    if (value.drop(1).any { it !in '0'..'9' && it !in 'a'..'f' && it !in 'A'..'F' }) return null
    return rgb(value.drop(1).toInt(16))
}

internal fun short(value: Float): String = ((value * 100).toInt() / 100f).let { if (it == it.toInt().toFloat()) it.toInt().toString() else it.toString() }

/** The slots of an arrangement, each as often as it is there; one over several cells of a grid is there once. */
internal fun Node.slots(): List<String> = when (this) {
    is Box -> children.flatMap { it.slots() }
    is Grid -> areas.flatten().filterNotNull().distinct()
    is Place -> listOf(slot)
    is Page -> listOf(slot) + top?.slots().orEmpty() + bottom?.slots().orEmpty()
    is Picture, is Space -> emptyList()
}

/** The parts of this arrangement that fill a place and scroll there, with others lying over them. */
internal fun Node.pages(): List<Page> = when (this) {
    is Box -> children.flatMap { it.pages() }
    is Page -> listOf(this) + top?.pages().orEmpty() + bottom?.pages().orEmpty()
    else -> emptyList()
}
