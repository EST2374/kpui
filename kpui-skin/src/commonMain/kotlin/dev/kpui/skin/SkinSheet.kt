package dev.kpui.skin

import dev.kpui.*

/** A drop of paint, for the button that opens [skinSheet]. */
const val SkinIcon: String = "M12 3.5c3.6 4 6 7.2 6 10.4a6 6 0 0 1-12 0c0-3.2 2.4-6.4 6-10.4zM9 14.2a3 3 0 0 0 3 3"

/**
 * The page on which a skin is chosen: a small picture of [screen] in each of them. It stays open,
 * so that one can try them all with the app behind it.
 */
fun ParentElement.skinSheet(open: Boolean, onClose: () -> Unit, themes: SkinThemes, screen: SkinScreen, title: String = "Look"): Popover =
    sheet(open, onClose, style = { id("skins") }) {
        text(title) { size(20.px); weight(FontWeight.Medium) }
        val host = themes.host
        val chosen = host.current
        div {
            grid(); gridCols(2); gap(12.px)
            for (skin in host.skins) {
                val outer = theme.palette
                div {
                    id("skin-${skin.id}"); col(); gap(6.px); cursorPointer(); minW(0.px); focusable()
                    role(Role.RadioButton); label(if (skin.author.isEmpty()) skin.name else "${skin.name}, by ${skin.author}"); checked(skin.id == chosen.id)
                    onClick { host.choose(skin) }
                    skinPicture(screen, themes.of(skin), scale = 0.36f) {
                        h(230.px); corners(14.px); border(2.px, if (skin.id == chosen.id) outer.accent else outer.border)
                    }
                    text(skin.name) { size(14.px); weight(FontWeight.Medium); textCenter() }
                }
            }
        }
    }
