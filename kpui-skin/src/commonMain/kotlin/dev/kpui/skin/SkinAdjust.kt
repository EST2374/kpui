package dev.kpui.skin

import dev.kpui.*
import kotlin.math.roundToInt

/**
 * The page on which the worn skin is adjusted, in the place of the others: a picture of it with all that was
 * changed, and a control for everything its designer gave a name. The app behind it follows as long as it can be used.
 */
internal fun Div.adjustedSkin(work: SkinAdjustment, host: SkinHost, screen: SkinScreen, themes: SkinThemes) {
    val outer = theme.palette
    val isDark = work.inDark ?: themes.modeOf(work.skin).isDark
    val room = contentSize()
    // With a keyboard open the field needs the room.
    val isLow = room.height < LOW || SystemAppearance.keyboardHeight > 0f
    div {
        row(); gap(16.px); flexNone()
        if (!isLow) div {
            id("adjust-picture"); w(104.px); flexNone(); col(); role(Role.Image); label("How ${work.skin.name} looks")
            skinPicture(screen, work.shown.wear(if (isDark) screen.contract.dark else screen.contract.light), PICTURE / PHONE) { h(PICTURE.px); corners(12.px); border(1.px, outer.borderStrong) }
        }
        div {
            col(); gap(10.px); flex1(); minW(0.px)
            heading("Adjust ${work.skin.name}")
            div {
                id("adjust-verdict"); col(); gap(10.px); liveRegion()
                val words = when {
                    work.isHardToRead -> "Some of the text would be hard to read like this. The app keeps the last colours that worked."
                    work.isTooTight -> "Something has too little room like this. The app keeps the last size that fitted."
                    else -> "The app follows each change, and it is kept. When ${work.skin.name} is updated, your changes stay."
                }
                text(words) { size(14.px); if (!work.isHardToRead && !work.isTooTight) color(outer.textMuted) }
                if (work.isHardToRead || work.isTooTight) button(if (work.isHardToRead) "Make it readable" else "Make it fit", ButtonVariant.Primary) {
                    id("adjust-mend"); selfStart(); minH(TOUCH.px)
                    onClick { work.shut(); work.mend() }
                }
            }
        }
    }
    div {
        id("adjust-list"); col(); gap(4.px); pr(12.px); overflowYScroll(); maxH((room.height * SHARE).px); minH(0.px)
        adjustControls(work, isDark)
    }
    answers {
        if (work.canUndoReset) button("Undo", ButtonVariant.Ghost) { id("adjust-undo"); onClick { work.undoReset() } }
        else button("Reset", ButtonVariant.Ghost, enabled = !work.changes.isEmpty) { id("adjust-reset"); label("Take back all changes"); onClick { work.shut(); work.reset() } }
        button("Done", ButtonVariant.Primary) { id("adjust-done"); onClick { host.endAdjustment() } }
    }
}

/** Forgets which colour is open, for when all of them become others. */
internal fun SkinAdjustment.shut() {
    picked = null
    typed = null
}

/** A control for every colour and size that the skin in [work] has a name for, and its corners and font. */
internal fun Div.adjustControls(work: SkinAdjustment, isDark: Boolean) {
    val outer = theme.palette
    val tokens = work.shown.manifest.tokens
    val colors = work.colors(isDark)
    if (colors.isNotEmpty()) {
        title("Colours")
        if (work.hasBothModes) div {
            pb(4.px); flexNone()
            segmentedButton(listOf(false, true), isDark, label = { if (it) "Dark mode" else "Light mode" }, style = { id("adjust-mode"); label("Colours for") }) {
                work.inDark = it
                work.shut()
            }
        }
        for ((name, color) in colors) colour(work, name, color, isDark)
    }
    if (tokens.sizes.isNotEmpty()) title("Sizes")
    for ((name, size) in tokens.sizes) {
        val words = nameOf(name)
        div {
            col(); gap(2.px); py(4.px); flexNone()
            div { row(); justifyBetween(); text(words); text(size.roundToInt().toString()) { color(outer.textMuted) } }
            slider(size, work.rangeOf(name), 1f, thumbSize = THUMB.px, style = { id("adjust-size-$name"); label(words); h(TOUCH.px) }) { work.setSize(name, it.roundToInt().toFloat()) }
        }
    }
    val metrics = (work.shown.wear(work.skin.contract.light)).theme.metrics
    choice("Corners", CornerStyle.entries, metrics.cornerStyle, "corners", { it.name }, work::setCorners)
    choice("Font", SkinFont.entries, SkinFont.entries.find { it.family == metrics.fontFamily } ?: SkinFont.Sans, "font", { FONT_NAMES.getValue(it) }, work::setFont)
}

private fun Div.title(words: String) {
    val muted = theme.palette.textMuted
    text(words) { role(Role.Heading); pt(10.px); pb(4.px); size(14.px); weight(FontWeight.Medium); color(muted); flexNone() }
}

private fun <T> Div.choice(title: String, options: List<T>, current: T, key: String, name: (T) -> String, choose: (T) -> Unit) = div {
    col(); flexNone()
    title(title)
    div {
        row(); wrap(); gap(8.px); label(title)
        for (option in options) chip(name(option), selected = option == current) { id("adjust-$key-${name(option)}"); onClick { choose(option) } }
    }
}

/** A colour: its swatch and name, which open the sliders for it. */
private fun Div.colour(work: SkinAdjustment, name: String, now: Color, isDark: Boolean) = div {
    val palette = theme.palette
    val open = work.picked?.takeIf { it.name == name }
    val words = nameOf(name)
    col(); flexNone()
    div {
        id("adjust-color-$name"); row(); itemsCenter(); gap(12.px); minH(48.px); cursorPointer(); focusable(); rounded(8.px)
        role(Role.Button); label("$words, ${hex(now)}"); expanded(open != null)
        active { bg(palette.surfacePressed) }
        onClick { if (open != null) work.picked = null else work.pick(name, now) }
        div { size(32.px); flexNone(); roundedFull(); bg(now); border(1.px, palette.borderStrong) }
        text(words) { flex1(); minW(0.px); maxLines(1); ellipsis() }
        text(hex(now)) { size(14.px); color(palette.textMuted); flexNone() }
    }
    if (open == null) return@div
    div {
        // The last of the list would open below its edge.
        id("adjust-open"); col(); pb(8.px); revealOnShow()
        fun put(new: SkinAdjustment.Picked) {
            work.picked = new
            work.typed = null
            work.setColor(name, new.color, isDark)
        }
        shade("Hue", open.hue / 360f, "$words, hue", "adjust-hue", List(7) { it / 6f to hsla(it * 60f, 0.8f, 0.5f) }) { put(open.copy(hue = it * 360f)) }
        shade("Strength", open.strength, "$words, strength", "adjust-strength", listOf(0f, 1f).map { it to hsla(open.hue, it, open.light.coerceIn(0.25f, 0.75f)) }) { put(open.copy(strength = it)) }
        shade("Lightness", open.light, "$words, lightness", "adjust-light", listOf(0f, 0.5f, 1f).map { it to hsla(open.hue, open.strength, it) }) { put(open.copy(light = it)) }
        div {
            row(); itemsCenter(); gap(12.px); minH(TOUCH.px)
            text("Code") { w(LABELS.px); flexNone(); size(14.px); color(palette.textMuted) }
            textField(work.typed ?: hex(now), style = { id("adjust-code"); w(120.px); minW(0.px); flexNone(); label("$words as a code") }) { typed ->
                hex(typed.trim().let { if (it.startsWith("#")) it else "#$it" })?.let { color ->
                    work.pick(name, color)
                    work.setColor(name, color, isDark)
                }
                work.typed = typed
            }
        }
    }
}

private fun Div.shade(title: String, value: Float, label: String, key: String, stops: List<Pair<Float, Color>>, change: (Float) -> Unit) = div {
    row(); itemsCenter(); gap(12.px); h(TOUCH.px); flexNone()
    val muted = theme.palette.textMuted
    text(title) { w(LABELS.px); flexNone(); size(14.px); color(muted) }
    div {
        relative(); flex1(); minW(0.px); col(); justifyCenter(); h(TOUCH.px)
        div { absolute(); left(0.px); right(0.px); top(((TOUCH - BAR) / 2f).px); h(BAR.px); roundedFull(); bg(linearGradient(0f, *stops.toTypedArray())) }
        slider(value, thumbSize = THUMB.px, track = Color.Transparent, fill = Color.Transparent, style = { id(key); label(label); h(TOUCH.px) }) { change(it) }
    }
}

/** What the user reads for a name in a manifest: those of the theme as people call them, and "Key corners" for `keyCorners`. */
internal fun nameOf(token: String): String = THEME_NAMES[token] ?: buildString {
    for ((i, letter) in token.withIndex()) when {
        i == 0 -> append(letter.uppercaseChar())
        letter == '-' || letter == '_' -> append(' ')
        letter.isUpperCase() && !token[i - 1].isUpperCase() -> append(' ').append(letter.lowercaseChar())
        else -> append(letter)
    }
}

private val THEME_NAMES = mapOf(
    ThemeColor.Window.key to "Background", ThemeColor.Surface.key to "Surfaces", ThemeColor.Text.key to "Text", ThemeColor.TextMuted.key to "Small text",
    ThemeColor.Accent.key to "Accent", ThemeColor.OnAccent.key to "Text on the accent", ThemeColor.Danger.key to "Warnings",
)
private val FONT_NAMES = mapOf(SkinFont.Sans to "Sans", SkinFont.Serif to "Serif", SkinFont.Mono to "Typewriter")

private const val TOUCH = 44f
private const val THUMB = 22f
private const val BAR = 12f
private const val LABELS = 76f

// Below this height there is no room for the picture.
private const val LOW = 460f
private const val PICTURE = 150f
private const val PHONE = 560f

// How much of the page the controls take before they scroll.
private const val SHARE = 0.44f
