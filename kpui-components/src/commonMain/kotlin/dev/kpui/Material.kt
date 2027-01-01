package dev.kpui

/**
 * The component set in the style of Google's Material 3: its colour roles made out of one
 * [seed] colour, its corner sizes, tonal buttons without borders and outlined fields.
 *
 * ```
 * ThemeManager.light = material3Theme(seed = rgb(0x6750A4))
 * ThemeManager.dark = material3Theme(seed = rgb(0x6750A4), dark = true)
 * ```
 *
 * It is a theme like any other, made of palette, metrics and style rules, so the components
 * keep kpui's behaviour and cost, and an app's own rules and `withAccent` go on top. It is not
 * Google's component library, which runs on Jetpack Compose only: what is taken over is what
 * Material publishes as values. The tones come from CIE L* ([withTone]) instead of Material's
 * HCT, which moves some hues by a shade, and controls keep kpui's sizes where they are smaller
 * than Material's (a switch, a text field).
 */
fun material3Theme(seed: Color = MATERIAL_SEED, dark: Boolean = false): Theme {
    fun primary(tone: Float) = seed.withTone(tone, 48f)
    fun secondary(tone: Float) = seed.withTone(tone, 16f)
    fun neutral(tone: Float) = seed.withTone(tone, 3.5f)
    fun neutralVariant(tone: Float) = seed.withTone(tone, 7f)

    val accent = primary(if (dark) 80f else 40f)
    val outline = neutralVariant(if (dark) 60f else 50f)
    val tonal = secondary(if (dark) 30f else 90f)
    val onTonal = secondary(if (dark) 90f else 10f)
    val container = neutral(if (dark) 12f else 94f)
    val highest = neutral(if (dark) 22f else 90f)
    val palette = Palette(
        window = neutral(if (dark) 6f else 98f),
        surface = container,
        surfaceHover = neutral(if (dark) 17f else 92f),
        surfacePressed = highest,
        text = neutral(if (dark) 90f else 10f),
        textMuted = neutralVariant(if (dark) 80f else 30f),
        border = neutralVariant(if (dark) 30f else 80f),
        borderStrong = outline,
        accent = accent,
        onAccent = primary(if (dark) 20f else 100f),
        danger = if (dark) rgb(0xF2B8B5) else rgb(0xB3261E),
        onDanger = if (dark) rgb(0x601410) else Color.White,
        focusRing = accent.withAlpha(if (dark) 0.45f else 0.35f),
        selection = accent.withAlpha(if (dark) 0.35f else 0.28f),
        track = highest,
    )
    return Theme(
        name = if (dark) "Material 3 dark" else "Material 3",
        isDark = dark,
        palette = palette,
        metrics = Metrics(radius = 12.px, controlHeight = 40.px, cornerStyle = CornerStyle.Pill),
    ).styled {
        // The accent of the theme in effect, not of this one: `withAccent` may have changed it.
        button {
            px(20.px); borderColor(Color.Transparent)
            bg(tonal); textColor(onTonal)
            hover { bg(tonal.mix(onTonal, 0.08f)); borderColor(Color.Transparent) }
            active { bg(tonal.mix(onTonal, 0.12f)) }
        }
        button(ButtonVariant.Primary) {
            val fill = theme.palette.accent
            val on = theme.palette.onAccent
            bg(fill); textColor(on)
            hover { bg(fill.mix(on, 0.08f)) }
            active { bg(fill.mix(on, 0.12f)) }
        }
        button(ButtonVariant.Danger) {
            val fill = theme.palette.danger
            val on = theme.palette.onDanger
            bg(fill); textColor(on)
            hover { bg(fill.mix(on, 0.08f)) }
            active { bg(fill.mix(on, 0.12f)) }
        }
        button(ButtonVariant.Ghost) {
            val ink = theme.palette.accent
            px(12.px); bg(Color.Transparent); textColor(ink)
            hover { bg(ink.withAlpha(0.08f)) }
            active { bg(ink.withAlpha(0.12f)) }
        }
        // Outlined, and filled as a surface all the same: a field may lie over a picture, and an
        // app may take its border away.
        textField { rounded(4.px); borderColor(theme.palette.borderStrong); px(14.px) }
        rule("select") { rounded(4.px); borderColor(theme.palette.borderStrong) }
        rule("searchfield.input") { bg(theme.palette.surfacePressed); borderColor(Color.Transparent) }
        rule("checkbox.indicator") { size(18.px); rounded(2.px); border(2.px) }
        rule("radio.indicator") { size(20.px); border(2.px); bg(Color.Transparent) }
        rule("switch.thumb") { bg(theme.palette.borderStrong); shadowNone() }
        rule("switch.thumb.on") { bg(theme.palette.onAccent) }
        rule("slider.thumb") { bg(theme.palette.accent); border(0.px, Color.Transparent); shadowNone() }
        rule("slider.track") { bg(tonal) }
        rule("progress") { h(4.px); bg(tonal) }
        card { rounded(12.px); borderColor(Color.Transparent) }
        menu { rounded(4.px); borderColor(Color.Transparent) }
        menuItem { rounded(0.px); px(12.px) }
        tooltip { rounded(4.px) }
        dialog { rounded(28.px); p(24.px); borderColor(Color.Transparent); bg(theme.palette.surfaceHover) }
        sheet { roundedT(28.px); borderColor(Color.Transparent) }
        rule("chip") { rounded(8.px); bg(Color.Transparent); textColor(theme.palette.textMuted) }
        rule("chip.selected") {
            bg(tonal); textColor(onTonal); borderColor(tonal)
            hover { bg(tonal.mix(onTonal, 0.08f)); borderColor(Color.Transparent) }
            active { bg(tonal.mix(onTonal, 0.12f)) }
        }
        rule("segmented") { borderColor(theme.palette.borderStrong); bg(Color.Transparent) }
        rule("segmented.segment") { borderColor(theme.palette.borderStrong) }
        rule("segmented.segment.selected") { bg(tonal); textColor(onTonal) }
        rule("snackbar") { rounded(4.px) }
        rule("snackbar.action") { textColor(theme.palette.accent.withTone(if (dark) 40f else 80f, 48f)) }
        rule("navigationbar") { bg(theme.palette.surface); borderT(0.px) }
        rule("navigationrail") { borderR(0.px) }
        rule("navigationitem.selected") { bg(tonal); textColor(onTonal); hover { bg(tonal.mix(onTonal, 0.08f)) } }
    }
}

/** The purple Material uses where a theme names no colour of its own. */
private val MATERIAL_SEED = rgb(0x6750A4)
