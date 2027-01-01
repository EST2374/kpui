package dev.kpui.examples.apps.skin

import dev.kpui.*

/** A drop of paint, for the button that opens [skinSheet]. */
const val SkinIcon = "M12 3.5c3.6 4 6 7.2 6 10.4a6 6 0 0 1-12 0c0-3.2 2.4-6.4 6-10.4zM9 14.2a3 3 0 0 0 3 3"

/**
 * The page on which a skin is chosen: a small picture of each, drawn by [picture] in its own theme.
 * It stays open, so that one can try them all with the app behind it.
 */
fun ParentElement.skinSheet(open: Boolean, onClose: () -> Unit, choice: SkinChoice, themes: SkinThemes, picture: Div.(Skin) -> Unit) =
    sheet(open, onClose, style = { id("skins") }) {
        text("Look") { size(20.px); weight(FontWeight.Medium) }
        val chosen = choice.current
        div {
            grid(); gridCols(2); gap(12.px)
            for (skin in choice.skins) {
                val outer = theme.palette
                div {
                    id("skin-${skin.id}"); col(); gap(6.px); cursorPointer(); minW(0.px); focusable()
                    role(Role.RadioButton); label(if (skin.author.isEmpty()) skin.name else "${skin.name}, by ${skin.author}"); checked(skin.id == chosen.id)
                    onClick { choice.choose(skin) }
                    themed(themes.of(skin)) {
                        val look = theme
                        // Said for every one: a skin without a font would show in that of the skin around it.
                        fontFamily(look.metrics.fontFamily ?: "sans-serif")
                        col(); h(150.px); corners(14.px); overflowHidden(); bg(look.palette.window)
                        border(2.px, if (skin.id == chosen.id) outer.accent else outer.border)
                        picture(skin)
                    }
                    text(skin.name) { size(14.px); weight(FontWeight.Medium); textCenter() }
                }
            }
        }
    }
