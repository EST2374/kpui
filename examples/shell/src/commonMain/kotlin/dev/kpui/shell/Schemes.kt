package dev.kpui.shell

import dev.kpui.*
import kotlin.math.pow

/** The colours a scheme gives; what lies between them, such as a surface under the pointer, is mixed from these. */
class SchemeColors(
    val window: Color, val surface: Color, val text: Color, val muted: Color,
    val accent: Color, val onAccent: Color, val danger: Color,
)

/** A set of colours for the whole shell, dark and light. */
class Scheme(val name: String, val dark: SchemeColors, val light: SchemeColors)

/** These colours on the way to those of [other], [part] of it from 0 to 1. */
private fun SchemeColors.mix(other: SchemeColors, part: Float) = SchemeColors(
    window.mix(other.window, part), surface.mix(other.surface, part), text.mix(other.text, part), muted.mix(other.muted, part),
    accent.mix(other.accent, part), onAccent.mix(other.onAccent, part), danger.mix(other.danger, part),
)

fun Scheme.mix(other: Scheme, part: Float) = Scheme(other.name, dark.mix(other.dark, part), light.mix(other.light, part))

private fun colors(window: Int, surface: Int, text: Int, muted: Int, accent: Int, onAccent: Int, danger: Int) =
    SchemeColors(rgb(window), rgb(surface), rgb(text), rgb(muted), rgb(accent), rgb(onAccent), rgb(danger))

/**
 * kpui's own first, then those many programs have. A scheme's `danger` is written small, "There
 * is no such folder", so it keeps 4.5 to 1 against the window and against a surface: Nord's own
 * red and Gruvbox's are lighter here than in their palettes, which have them for larger things.
 */
val SCHEMES: List<Scheme> = listOf(
    Scheme("kpui", colors(0x111111, 0x1F1F1F, 0xECEDEE, 0xA0A3A8, 0x4CB87A, 0x0A1F14, 0xF0625D), colors(0xF4F4F2, 0xFFFFFF, 0x111111, 0x5F6368, 0x246F45, 0xFFFFFF, 0xC62F2B)),
    Scheme("Nord", colors(0x2E3440, 0x3B4252, 0xECEFF4, 0xB1BACB, 0x88C0D0, 0x2E3440, 0xEE9FA6), colors(0xECEFF4, 0xFFFFFF, 0x2E3440, 0x56617A, 0x4C6E99, 0xFFFFFF, 0xB3404B)),
    Scheme("Catppuccin", colors(0x1E1E2E, 0x313244, 0xCDD6F4, 0xA6ADC8, 0xCBA6F7, 0x1E1E2E, 0xF38BA8), colors(0xEFF1F5, 0xFFFFFF, 0x4C4F69, 0x5F6279, 0x8839EF, 0xFFFFFF, 0xD20F39)),
    Scheme("Gruvbox", colors(0x282828, 0x3C3836, 0xEBDBB2, 0xBDAE93, 0xB8BB26, 0x282828, 0xFC8270), colors(0xFBF1C7, 0xFFFBEB, 0x3C3836, 0x665C54, 0x6B670B, 0xFFFFFF, 0x9D0006)),
    Scheme("Tokyo Night", colors(0x1A1B26, 0x24283B, 0xC0CAF5, 0x9AA5CE, 0x7AA2F7, 0x1A1B26, 0xF7768E), colors(0xE6E7ED, 0xFAFAFC, 0x343B58, 0x555A6E, 0x2E5AA8, 0xFFFFFF, 0xB02A3E)),
    Scheme("Rosé Pine", colors(0x191724, 0x26233A, 0xE0DEF4, 0xA09CBA, 0xEBBCBA, 0x191724, 0xEB6F92), colors(0xFAF4ED, 0xFFFAF3, 0x4A4568, 0x676283, 0x286983, 0xFFFFFF, 0xA8405F)),
    Scheme("Monochrome", colors(0x121212, 0x202020, 0xF2F2F2, 0xA8A8A8, 0xF2F2F2, 0x121212, 0xF0625D), colors(0xF4F4F4, 0xFFFFFF, 0x111111, 0x5E5E5E, 0x1A1A1A, 0xFFFFFF, 0xC62F2B)),
)

/** Colours to have in place of a scheme's accent. */
val ACCENTS: List<Pair<String, Color>> = listOf(
    "Red" to rgb(0xE5484D), "Orange" to rgb(0xF0803C), "Yellow" to rgb(0xF2C335), "Green" to rgb(0x4CB87A), "Teal" to rgb(0x2FB5A8),
    "Blue" to rgb(0x4C8DF5), "Purple" to rgb(0x9A6CF0), "Pink" to rgb(0xE86AA6),
)

/** The colour "#4C8DF5" or "4c8df5" names, null for anything else. */
fun colorOf(hex: String): Color? = hex.trim().removePrefix("#").takeIf { it.length == 6 }?.toIntOrNull(16)?.takeIf { it >= 0 }?.let { rgb(it) }

fun Color.hex(): String = "#" + (argb and 0xFFFFFF).toString(16).padStart(6, '0').uppercase()

/** How well two colours can be told apart, from 1 to 21, as WCAG counts it. */
fun contrast(a: Color, b: Color): Double {
    fun light(color: Color): Double {
        fun part(value: Int) = (value / 255.0).let { if (it <= 0.04045) it / 12.92 else ((it + 0.055) / 1.055).pow(2.4) }
        return 0.2126 * part(color.red) + 0.7152 * part(color.green) + 0.0722 * part(color.blue)
    }
    val first = light(a) + 0.05
    val second = light(b) + 0.05
    return if (first > second) first / second else second / first
}

/**
 * These colours with another accent. Yellow on white or navy on black could not be seen, so it is
 * mixed with the text's colour as far as that takes, and what is written on it is black or white.
 * That far is 3 to 1, what a filled button, an icon or a mark needs; where the accent colours
 * words, take [accentText].
 */
fun SchemeColors.withAccent(color: Color): SchemeColors {
    val shown = color.seenOn(window, surface, text)
    return SchemeColors(window, surface, text, muted, shown, inkOn(shown), danger)
}

/**
 * This colour, mixed with [text]'s as far as it takes to be seen on [window] and [surface]: at
 * [least] to 1, which is 3 for a shape and 4.5 for words ([readOn]).
 */
fun Color.seenOn(window: Color, surface: Color, text: Color, least: Double = 3.0): Color {
    var shown = this
    var share = 0f
    while (share < 1f && minOf(contrast(shown, window), contrast(shown, surface)) < least) {
        share += 0.04f
        shown = mix(text, share)
    }
    return shown
}

/** This colour as words can be read in it on [window] and [surface], at 4.5 to 1: itself where it is, else nearer to [text]. */
fun Color.readOn(window: Color, surface: Color, text: Color): Color = seenOn(window, surface, text, least = 4.5)

/**
 * The accent for words. A chosen accent is only as far from the ground as a shape needs
 * ([SchemeColors.withAccent]): a red or a blue of 3 to 1 fills a button well and is hard to read
 * as small text.
 */
val Palette.accentText: Color get() = accent.readOn(window, surface, text)

/** White or black, whichever can be read on [ground]. */
fun inkOn(ground: Color): Color = rgb(0xFFFFFF).let { if (contrast(ground, it) >= 4.5) it else rgb(0x000000) }

/** How the corners of the shell's surfaces and controls are cut; [Drop] is kpui's own. */
enum class ShellShape(val title: String, val corners: CornerStyle) {
    Drop("Drop", CornerStyle.Drop),
    Round("Round", CornerStyle.Round),
    Pill("Pill", CornerStyle.Pill),
    Square("Square", CornerStyle.Square),
    Leaf("Leaf", CornerStyle.Leaf),

    /** Not only a shape: the controls in the style of Google's Material 3, in the scheme's colours. */
    Material("Material 3", CornerStyle.Pill),
}

private fun SchemeColors.theme(plain: Theme, shape: ShellShape): Theme {
    // The controls keep their height: the shell's panels are made for it, and Material's are for fingers.
    val shaped = if (shape == ShellShape.Material) plain.copy(styles = material3Theme(accent, plain.isDark).styles) else plain
    // A drop needs a corner that can be seen to be round beside the square one.
    val base = shaped.withCorners(shape.corners, radius = maxOf(plain.metrics.radius.value, 10f).px)
    val accented = base.withAccent(accent, onAccent)
    return accented.copy(
        palette = accented.palette.copy(
            window = window, surface = surface, surfaceHover = surface.mix(text, 0.07f), surfacePressed = surface.mix(text, 0.14f),
            text = text, textMuted = muted, border = window.mix(text, 0.17f),
            // Material draws the thumb of a switch that is off with it, which has to be seen.
            borderStrong = window.mix(text, if (shape == ShellShape.Material) 0.55f else 0.32f),
            danger = danger, track = surface.mix(text, 0.14f),
        ),
    )
}

/** Gives everything drawn with these themes the colours of [scheme], with [accent] in place of its own if there is one, and [shape]. */
fun Themes.use(scheme: Scheme, accent: Color? = null, shape: ShellShape = ShellShape.Drop) {
    light = (if (accent == null) scheme.light else scheme.light.withAccent(accent)).theme(Theme.light(), shape)
    dark = (if (accent == null) scheme.dark else scheme.dark.withAccent(accent)).theme(Theme.dark(), shape)
}

/** kpui's look (docs/LOOK.md), neutral surfaces and one calm green, or that of another [scheme]. */
fun shellThemes(mode: ThemeMode = ThemeMode.System, scheme: Scheme = SCHEMES.first()): Themes = Themes(mode = mode).apply { use(scheme) }
