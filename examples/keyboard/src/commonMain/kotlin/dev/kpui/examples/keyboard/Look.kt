package dev.kpui.examples.keyboard

import dev.kpui.*

// The keyboard is an app of its own (it may not go online, so it is not part of the
// development APK), and these few pieces of the apps' look are copied from
// examples/apps' Common.kt and Confirm.kt rather than pulling in every app with them.

/** The apps' light and dark theme (docs/LOOK.md) with kpui's calm green, as `kpuiThemes()`. */
internal fun keyboardThemes(mode: ThemeMode = ThemeMode.System): Themes {
    val light = Theme.light().withAccent(rgb(0x246F45), Color.White)
    val dark = Theme.dark().withAccent(rgb(0x4CB87A), rgb(0x0A1F14))
    return Themes(
        light = light.copy(palette = light.palette.copy(window = rgb(0xF4F4F2), surface = Color.White, text = rgb(0x111111))),
        dark = dark.copy(palette = dark.palette.copy(window = rgb(0x111111), surface = rgb(0x1F1F1F))),
        mode = mode,
    )
}

/** kpui's drop: every corner rounded by [radius] except the nearly square top-right one. */
internal fun <S : Styled> S.drop(radius: Float = 14f): S {
    val r = radius.px
    return rounded(r, theme.metrics.dropCorner, r, r)
}

/** The [drop] shape filled with [fill]. */
internal fun Div.drop(fill: Color, radius: Float = 14f) {
    drop(radius); bg(fill)
}

/** The outlines the settings use, as SVG path data on a 24×24 grid. */
internal object SettingsIcons {
    const val Back = "M15 5l-7 7 7 7"
    const val Close = "M6 6l12 12M18 6 6 18"
}

/** "1 word" or "3 words". */
internal fun counted(count: Int, one: String, many: String = one + "s"): String = "$count ${if (count == 1) one else many}"
