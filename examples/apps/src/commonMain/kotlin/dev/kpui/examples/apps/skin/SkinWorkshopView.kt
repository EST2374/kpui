package dev.kpui.examples.apps.skin

import dev.kpui.*
import dev.kpui.examples.apps.AppIcons
import dev.kpui.examples.apps.discardChanges
import dev.kpui.examples.apps.pageHeight
import dev.kpui.examples.apps.pageWidth
import kotlin.math.roundToInt

/** What the workshop shows of a skin: the app itself, upright and as large as a phone, in the themes given. */
typealias SkinPreview = (choice: SkinChoice, themes: Themes) -> View

/**
 * The page on which a skin is made ([SkinWorkshop]). It wears the app's own [themes], so that it can be read
 * whatever becomes of the skin. In a wide window the app stands beside the controls ([preview]) and can be
 * used; on a phone the small [picture] of the skin is above them.
 */
class SkinWorkshopView(
    private val shop: SkinWorkshop,
    private val choice: SkinChoice,
    private val themes: Themes,
    private val picture: Div.(Skin) -> Unit,
    private val preview: SkinPreview,
) : View() {
    private enum class Page(val label: String) { Colours("Colours"), Shape("Shape"), Keys("Keys"), Text("Text") }

    // The colour whose sliders are open: a drag keeps its hue also through grey, where a colour has none.
    private data class Picked(val key: String, val hue: Float, val strength: Float, val light: Float) {
        val color: Color get() = hsla(hue, strength, light)
    }

    private var page by state(Page.Colours)
    private var picked: Picked? by state(null)

    // What is typed into a colour's field until it is a colour.
    private var typed: Pair<String, String>? by state(null)
    private var role: String by state(shop.contract.roles.first().id)
    private var asking: Confirmation? by state(null)

    private val previewThemes = Themes(shop.contract.light, shop.contract.dark, if (themes.current.isDark) ThemeMode.Dark else ThemeMode.Light)
    private val pictureThemes = SkinThemes(shop.preview, previewThemes)
    private val app: View by lazy { preview(shop.preview, previewThemes) }

    init {
        shop.dark = themes.current.isDark
    }

    private fun leave() {
        if (shop.isChanged) asking = discardChanges { choice.leaveWorkshop() } else choice.leaveWorkshop()
    }

    override fun render(): Element = surface(themes) {
        col(); bg(theme.palette.window); onBack { leave() }
        onKeyDown { event -> if (event.key == Keys.Escape) leave() else event.propagate() }
        confirmDialog(asking, onClose = { asking = null })
        val clean = shop.check.isClean
        topBar(shop.draft.name, onBack = ::leave) {
            button("Share", ButtonVariant.Ghost, enabled = clean) { id("workshop-share"); onClick { shop.share(it.window) } }
            button("Save", ButtonVariant.Primary, enabled = clean) { id("workshop-save"); onClick { shop.save() } }
        }
        shop.problem?.let { said ->
            val danger = theme.palette.danger
            div { id("workshop-problem"); px(16.px); pb(8.px); flexNone(); liveRegion(); text(said) { color(danger) } }
        }
        // What is wrong comes and goes while a slider is dragged: where it stands, it moves nothing.
        val aside = pageWidth() >= WITH_ISSUES
        if (pageWidth() >= WIDE) {
            div {
                row(); flex1(); minH(0.px)
                // The text takes what is left, until a row of the grid fits on a line of it.
                val room = pageWidth() - PHONE_WIDTH - 32f - (if (aside) ISSUES else 0f)
                div { col(); w((if (page == Page.Text) room.coerceIn(CONTROLS, TEXT) else CONTROLS).px); flexNone(); minH(0.px); pages(); controls(issues = !aside) }
                div {
                    col(); itemsCenter(); flex1(); minW(0.px); minH(0.px); px(16.px); pb(16.px); gap(12.px)
                    div {
                        w(PHONE_WIDTH.px); flex1(); minH(0.px); maxH(PHONE_HEIGHT.px); corners(24.px); overflowHidden(); border(1.px, theme.palette.borderStrong)
                        child(app)
                    }
                    if (!aside) div { row(); itemsCenter(); gap(16.px); h(44.px); flexNone(); verdict() }
                }
                if (aside) div {
                    col(); gap(12.px); w(ISSUES.px); flexNone(); minH(0.px); pr(16.px); pb(16.px)
                    verdict()
                    if (shop.check.issues.isNotEmpty()) div { col(); overflowYScroll(); minH(0.px); list() }
                }
            }
        } else {
            div {
                row(); itemsCenter(); gap(16.px); px(16.px); pb(12.px); flexNone()
                // With the keyboard open the field needs the room.
                if (pageHeight() > 420f) div { w(140.px); flexNone(); skinCard(shop.draft, pictureThemes, theme.palette.border, picture) }
                div { col(); flex1(); minW(0.px); gap(8.px); verdict() }
            }
            pages()
            controls(issues = true)
        }
    }

    private fun Div.pages() = div {
        row(); gap(8.px); px(16.px); pb(8.px); flexNone(); overflowXScroll(); scrollbars(false)
        for (each in Page.entries) chip(each.label, selected = page == each) { id("workshop-${each.name}"); onClick { page = each; picked = null; typed = null } }
    }

    private fun Div.controls(issues: Boolean) = div {
        id("workshop-controls"); col(); gap(16.px); flex1(); minH(0.px); px(16.px); pt(4.px); pb(24.px); overflowYScroll()
        when {
            page == Page.Text -> textPage()
            !shop.canEdit -> text("The text of the skin is no JSON at the moment. Correct it under \"Text\", or go back without saving.")
            page == Page.Colours -> coloursPage()
            page == Page.Shape -> shapePage()
            else -> keysPage()
        }
        if (issues && shop.check.issues.isNotEmpty()) list()
    }

    // -----------------------------------------------------------------------------------------
    // What is wrong
    // -----------------------------------------------------------------------------------------

    private fun Div.verdict() {
        val errors = shop.check.errors.size
        div {
            id("workshop-verdict"); flexNone(); liveRegion()
            text(if (errors == 0) "Every text can be read and every key can be hit." else if (errors == 1) "One thing is not right yet." else "$errors things are not right yet.") {
                weight(FontWeight.Medium)
            }
        }
        if (shop.isHardToRead) button("Make it readable") { id("workshop-readable"); selfStart(); onClick { typed = null; picked = null; shop.makeReadable() } }
    }

    private fun Div.list() = div {
        id("workshop-issues"); col(); gap(8.px); flexNone()
        val palette = theme.palette
        for (issue in shop.check.issues) div {
            col(); flexNone()
            if (issue.path.isNotEmpty()) text(issue.path) { size(12.px); weight(FontWeight.Medium); color(palette.textMuted) }
            text(issue.message) { size(14.px); if (!issue.isError) color(palette.textMuted) }
        }
    }

    // -----------------------------------------------------------------------------------------
    // The pages
    // -----------------------------------------------------------------------------------------

    private fun Div.coloursPage() {
        if (shop.hasBothModes) choiceRow("For", listOf("Light" to false, "Dark" to true), shop.dark, "mode") {
            shop.dark = it
            previewThemes.mode = if (it) ThemeMode.Dark else ThemeMode.Light
            picked = null
            typed = null
        }
        val palette = shop.theme.palette
        div {
            col(); gap(4.px)
            for (token in ColorToken.entries) colour("color-${token.key}", LABELS.getValue(token), token.of(palette)) { shop.set(token, it) }
        }
    }

    private fun Div.shapePage() {
        val skin = shop.draft
        val metrics = shop.theme.metrics
        choiceRow("Corners", CORNERS.entries.map { (name, style) -> name.capital() to style }, metrics.cornerStyle, "corners") { shop.set("shape", "corners", value = CORNERS.entries.first { entry -> entry.value == it }.key) }
        number("Rounding", skin.radius ?: 20f, SkinManifest.RADII, "radius") { shop.set("shape", "radius", value = it) }
        number("Gap between keys", skin.gap ?: shop.contract.gap, SkinManifest.GAPS, "gap") { shop.set("shape", "gap", value = it) }
        choiceRow("Font", FONTS.entries.map { (name, family) -> name.capital() to family }, metrics.fontFamily ?: "sans-serif", "font") { shop.set("type", "family", value = FONTS.entries.first { entry -> entry.value == it }.key) }
        // The arrangements there are; one of its own is made in the text.
        val layouts = choice.skins.filter { it.isDefault || it.layout != null }
        val same = layouts.firstOrNull { (it.layout ?: shop.contract.layout).let { one -> one.grid.toSet() == (skin.layout ?: shop.contract.layout).grid.toSet() && one.regions == (skin.layout ?: shop.contract.layout).regions } }
        choiceRow("Arranged as", layouts.map { it.name to it.id }, same?.id, "layout") { id -> shop.arrangeAs(layouts.first { it.id == id }) }
        number("Height of the keys", (skin.layout ?: shop.contract.layout).share, shop.contract.shares, "share", step = 0.1f) { shop.set("layout", "share", value = it) }
        field("Name", skin.name, "name") { shop.set("name", value = it) }
        field("Made by", skin.author, "author") { shop.set("author", value = it.ifEmpty { null }) }
    }

    private fun Div.keysPage() {
        val contract = shop.contract
        choiceRow("Which", contract.roles.map { it.id.capital() to it.id }, role, "role") {
            role = it
            picked = null
            typed = null
        }
        val spec = contract.role(role)
        val look = shop.draft.look(spec, shop.theme)
        val style = shop.draft.roles[role]
        if (spec.on == null) paint("Ground", "fill", look.fill, style?.fill)
        paint("Sign", "text", look.text, style?.text)
        number("Size", look.size, spec.sizes, "size") { shop.set("roles", role, "size", value = it) }
        if (style != null) button("As at the start") { id("role-reset"); selfStart(); onClick { picked = null; typed = null; shop.set("roles", role, value = null) } }
    }

    private fun Div.textPage() {
        val muted = theme.palette.textMuted
        text("All of the skin, as it is in its file. Keys are arranged here, in \"grid\" under \"layout\".") { size(14.px); color(muted) }
        textArea(shop.manifest, minLines = 12, style = { id("workshop-manifest"); fontFamily("monospace"); textSize(12.px) }) { shop.write(it) }
        copyButton(shop.manifest, "Copy") { id("workshop-copy"); selfStart() }
    }

    // -----------------------------------------------------------------------------------------
    // The controls
    // -----------------------------------------------------------------------------------------

    /** One of a few: [options] with what each stands for, [current] the one that holds. */
    private fun <T> Div.choiceRow(title: String, options: List<Pair<String, T>>, current: T?, key: String, choose: (T) -> Unit) = div {
        col(); gap(6.px); label(title)
        caption(title)
        div {
            row(); wrap(); gap(8.px)
            for ((name, value) in options) chip(name, selected = value == current) { id("$key-$name"); onClick { choose(value) } }
        }
    }

    private fun Div.caption(title: String) {
        val muted = theme.palette.textMuted
        text(title) { size(14.px); color(muted) }
    }

    private fun Div.number(title: String, value: Float, range: ClosedFloatingPointRange<Float>, key: String, step: Float = 1f, change: (Float) -> Unit) = div {
        col(); gap(6.px)
        val shown = if (step >= 1f) value.roundToInt().toString() else ((value * 10).roundToInt() / 10f).toString()
        div { row(); justifyBetween(); caption(title); caption(shown) }
        slider(value.coerceIn(range), range, step, style = { id("number-$key"); label(title) }) { change(if (step >= 1f) it.roundToInt().toFloat() else (it * 10).roundToInt() / 10f) }
    }

    private fun Div.field(title: String, value: String, key: String, change: (String) -> Unit) = div {
        col(); gap(6.px)
        caption(title)
        textField(value, style = { id("field-$key"); label(title) }) { change(it) }
    }

    /** A colour of one role: the skin's own ones to take, which follow it from light to dark, or one of its own. */
    private fun Div.paint(title: String, part: String, now: Color, written: SkinPaint?) = div {
        col(); gap(8.px)
        caption(title)
        val palette = shop.theme.palette
        val around = theme.palette
        div {
            row(); wrap(); gap(8.px); label(title)
            for (token in ColorToken.entries) div {
                val chosen = written?.token == token
                id("$part-${token.key}"); size(44.px); row(); center(); flexNone(); roundedFull(); border(2.px, if (chosen) around.accent else Color.Transparent); cursorPointer(); focusable()
                role(Role.RadioButton); label(LABELS.getValue(token)); checked(chosen)
                onClick { picked = null; typed = null; shop.set("roles", role, part, value = token.key) }
                div { size(32.px); flexNone(); roundedFull(); bg(token.of(palette)); border(1.px, around.borderStrong) }
            }
        }
        colour("role-$part", "A colour of its own", now) { shop.set("roles", role, part, value = it.hex()) }
    }

    /** A colour: its swatch and name, which open the sliders, and its value to type. */
    private fun Div.colour(key: String, title: String, now: Color, change: (Color) -> Unit) = div {
        val palette = theme.palette
        val open = picked?.takeIf { it.key == key }
        col(); gap(8.px)
        div {
            row(); itemsCenter(); gap(12.px)
            div {
                id(key); row(); itemsCenter(); gap(12.px); flex1(); minW(0.px); minH(48.px); cursorPointer(); focusable()
                role(Role.Button); label("$title, ${now.hex()}"); expanded(open != null)
                onClick { picked = if (open != null) null else now.picked(key) }
                div { size(32.px); flexNone(); roundedFull(); bg(now); border(1.px, palette.borderStrong) }
                text(title) { flex1(); minW(0.px) }
            }
            textField(typed?.takeIf { it.first == key }?.second ?: now.hex(), style = { id("$key-hex"); w(104.px); minW(0.px); flexNone(); label("$title as a number") }) { text ->
                typed = key to text
                hexColor(text.trim().let { if (it.startsWith("#")) it else "#$it" })?.let {
                    picked = if (open != null) it.picked(key) else picked
                    change(it)
                }
            }
        }
        if (open != null) div {
            col(); gap(4.px); pb(8.px)
            fun put(new: Picked) {
                picked = new
                typed = null
                change(new.color)
            }
            shade("Hue", open.hue / 360f, "$key-hue", List(7) { it / 6f to hsla(it * 60f, 0.8f, 0.5f) }) { put(open.copy(hue = it * 360f)) }
            shade("Strength", open.strength, "$key-strength", listOf(0f, 1f).map { it to hsla(open.hue, it, open.light.coerceIn(0.25f, 0.75f)) }) { put(open.copy(strength = it)) }
            shade("Lightness", open.light, "$key-light", listOf(0f, 0.5f, 1f).map { it to hsla(open.hue, open.strength, it) }) { put(open.copy(light = it)) }
        }
    }

    private fun Div.shade(title: String, value: Float, key: String, stops: List<Pair<Float, Color>>, change: (Float) -> Unit) = div {
        row(); itemsCenter(); gap(12.px); minH(40.px)
        val muted = theme.palette.textMuted
        text(title) { w(72.px); flexNone(); size(14.px); color(muted) }
        div {
            relative(); flex1(); minW(0.px); col(); justifyCenter(); h(40.px)
            div { absolute(); left(0.px); right(0.px); top(14.px); h(12.px); roundedFull(); bg(linearGradient(0f, *stops.toTypedArray())) }
            slider(value, thumbSize = 22.px, track = Color.Transparent, fill = Color.Transparent, style = { id(key); label(title) }) { change(it) }
        }
    }

    private fun Color.picked(key: String): Picked {
        val (hue, strength, light) = hsl()
        return Picked(key, hue, strength, light)
    }

    private companion object {
        const val WIDE = 800f
        const val WITH_ISSUES = 1060f
        const val CONTROLS = 380f
        const val TEXT = 600f
        const val ISSUES = 260f
        const val PHONE_WIDTH = 360f
        const val PHONE_HEIGHT = 720f

        /** What the seven colours are called for somebody who does not know a manifest. */
        val LABELS = mapOf(
            ColorToken.Window to "Page", ColorToken.Surface to "Keys", ColorToken.Text to "Text", ColorToken.TextMuted to "Small text",
            ColorToken.Accent to "Accent", ColorToken.OnAccent to "Text on the accent", ColorToken.Danger to "Clear and errors",
        )
    }
}

private fun String.capital(): String = replaceFirstChar { it.uppercaseChar() }

/** Hue (0 to 360), saturation and lightness (0 to 1), what [hsla] takes. */
internal fun Color.hsl(): Triple<Float, Float, Float> {
    val r = red / 255f
    val g = green / 255f
    val b = blue / 255f
    val most = maxOf(r, g, b)
    val least = minOf(r, g, b)
    val light = (most + least) / 2f
    val range = most - least
    if (range == 0f) return Triple(0f, 0f, light)
    val strength = range / (1f - kotlin.math.abs(2f * light - 1f))
    val hue = when (most) {
        r -> ((g - b) / range + 6f) % 6f
        g -> (b - r) / range + 2f
        else -> (r - g) / range + 4f
    }
    return Triple(hue * 60f, strength.coerceIn(0f, 1f), light)
}
