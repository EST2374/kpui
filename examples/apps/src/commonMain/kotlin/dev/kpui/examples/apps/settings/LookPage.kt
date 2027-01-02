package dev.kpui.examples.apps.settings

import dev.kpui.*
import dev.kpui.examples.apps.AppColor
import dev.kpui.examples.apps.AppIcons
import dev.kpui.examples.apps.CARD_EDGE
import dev.kpui.examples.apps.CARD_GAP
import dev.kpui.examples.apps.AppLook
import dev.kpui.examples.apps.AppShape
import dev.kpui.examples.apps.drop

/**
 * The page where the shape and the colour of all kpui apps are picked ([AppLook]). It wears the
 * look itself, so a tap shows at once what it does; the shapes are drawn each as they are.
 * [reaches] says for which apps the choice counts, [unpicked] and [unpickedAbout] what they wear
 * without a colour picked.
 */
internal fun Div.lookPage(
    reaches: String = "For all kpui apps and the launcher.",
    unpicked: String = "Each app its own",
    unpickedAbout: String = "As designed, mostly kpui's green",
    top: Px = 0.px,
) {
    val palette = theme.palette
    // [top] is the room of the bar the page runs under ([underTop]).
    id("look-page"); col(); flex1(); minH(0.px); overflowYScroll(); pt((top.value + 4f).px); pb(24.px); scrollPadding(top = top)
    text(reaches) {
        px(24.px); size(13.px); color(palette.textMuted); lineHeight(1.35f)
    }
    heading("Shape")
    div {
        gridCols(3); gap(CARD_GAP.px); mx(CARD_EDGE.px); flexNone()
        for (shape in AppShape.entries) shapeTile(shape)
    }
    heading("Colour")
    div {
        col(); gap(16.px); mx(CARD_EDGE.px); p(16.px); flexNone(); drop(20f); bg(palette.surface)
        div {
            id("color-own"); row(); itemsCenter(); gap(12.px); minH(44.px); cursorPointer()
            onClick { AppLook.choose(null) }
            div {
                col(); flex1(); minW(0.px)
                text(unpicked) { size(15.px) }
                text(unpickedAbout) { size(12.px); color(palette.textMuted) }
            }
            radio(AppLook.color == null) { AppLook.choose(null) }
        }
        div {
            gridCols(5); gapY(12.px); justifyItemsCenter()
            for ((name, color) in AppColor.named) swatch(name, color)
        }
        div {
            col(); gap(10.px)
            text("Any other") { size(15.px) }
            // The hues the slider under it runs through, in the shades the apps would show.
            div {
                h(12.px); roundedFull()
                val dark = theme.isDark
                bg(linearGradient(0f, *Array(HUE_STOPS + 1) { stop ->
                    val shades = AppColor.ofHue(360f * stop / HUE_STOPS)
                    stop.toFloat() / HUE_STOPS to if (dark) shades.dark else shades.light
                }))
            }
            slider(AppLook.color?.hue ?: 210f, 0f..359f, step = 1f, style = { id("color-hue"); label("Hue") }) {
                AppLook.choose(AppColor.ofHue(it))
            }
        }
    }
    heading("How it looks")
    div {
        id("look-sample"); col(); gap(14.px); mx(CARD_EDGE.px); p(16.px); flexNone(); drop(20f); bg(palette.surface)
        div {
            row(); gap(10.px)
            button("Save", ButtonVariant.Primary) { id("sample-save") }
            button("Cancel") { id("sample-cancel") }
            button("More", ButtonVariant.Ghost) { id("sample-more") }
        }
        div {
            row(); gap(8.px); itemsCenter()
            chip("Today", selected = true); chip("Tomorrow")
            div { flex1() }
            switch(true) {}
        }
        progressBar(0.6f)
    }
    if (AppLook.isChanged) {
        div {
            row(); justifyCenter(); pt(16.px); flexNone()
            button("Back to kpui's own look", ButtonVariant.Ghost) { id("look-reset"); onClick { AppLook.reset() } }
        }
    }
}

// Enough of them that the blend between two is still the hue between them.
private const val HUE_STOPS = 24

/** What the user picked on the [lookPage], for the row that leads there. */
internal fun lookSummary(): String = "${AppLook.shape.title} · " + when (val color = AppLook.color) {
    null -> "Each app its own colour"
    else -> AppColor.named.firstOrNull { it.second == color }?.first ?: "A colour of your own"
}

/** One shape to pick: a surface cut with it, in the theme's colour, over its name. */
private fun ParentElement.shapeTile(shape: AppShape) = div {
    val palette = theme.palette
    val on = AppLook.shape == shape
    id("shape-${shape.name}"); col(); itemsCenter(); gap(10.px); px(8.px); pt(16.px); pb(12.px)
    corners(16.px, shape.corners); bg(palette.surface); border(2.px, if (on) palette.accent else Color.Transparent)
    role(Role.RadioButton); label(shape.title); checked(on); focusable()
    cursorPointer(); active { bg(palette.surfacePressed) }
    focusVisible { shadow(palette.focusRing, blur = 0.px, spread = 2.px) }
    onClick { AppLook.choose(shape) }
    div {
        w(64.px); h(32.px); row(); center()
        if (shape.corners == CornerStyle.Pill) roundedFull() else corners(14.px, shape.corners)
        // Material's usual button is a tint, which is what sets it apart from the plain pill.
        val material = shape == AppShape.Material
        bg(if (material) palette.accent.withAlpha(0.24f) else palette.accent)
        text("Aa") { size(14.px); weight(FontWeight.Medium); color(if (material) palette.text else palette.onAccent) }
    }
    text(shape.title) { size(13.px); if (on) weight(FontWeight.Medium) else color(palette.textMuted) }
}

private fun ParentElement.swatch(name: String, color: AppColor) = div {
    val on = AppLook.color == color
    val dark = theme.isDark
    val shown = if (dark) color.dark else color.light
    id("color-$name"); size(44.px); roundedFull(); row(); center(); cursorPointer()
    border(2.px, if (on) shown else Color.Transparent)
    role(Role.RadioButton); label(name); checked(on); focusable()
    focusVisible { shadow(theme.palette.focusRing, blur = 0.px, spread = 2.px) }
    active { opacity(0.7f) }
    onClick { AppLook.choose(color) }
    div {
        size(34.px); roundedFull(); row(); center(); bg(shown)
        if (on) icon(AppIcons.Check) { size(18.px); stroke(2.4f); color(if (dark) color.onDark else Color.White) }
    }
}
