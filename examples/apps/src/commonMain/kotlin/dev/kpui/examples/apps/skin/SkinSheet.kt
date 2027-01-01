package dev.kpui.examples.apps.skin

import dev.kpui.*
import dev.kpui.examples.apps.AppIcons
import dev.kpui.examples.apps.pageHeight
import dev.kpui.examples.apps.pageWidth

/** A drop of paint, for the button that opens [skinSheet]. */
const val SkinIcon = "M12 3.5c3.6 4 6 7.2 6 10.4a6 6 0 0 1-12 0c0-3.2 2.4-6.4 6-10.4zM9 14.2a3 3 0 0 0 3 3"

private const val RemoveIcon = "M4 7h16M9 7V4h6v3M6 7l1 13h10l1-13M10 11v6M14 11v6"

/**
 * The page on which a skin is chosen: a small picture of each, drawn by [picture] in its own theme.
 * It stays open, so that one can try them all with the app behind it. A skin from a file is added
 * here too: what it looks like, or what is wrong with it, takes the place of the pictures until
 * the user has answered.
 */
fun ParentElement.skinSheet(choice: SkinChoice, themes: SkinThemes, picture: Div.(Skin) -> Unit) =
    sheet(choice.open, onClose = choice::close, style = { id("skins") }) {
        val offer = choice.offer
        when {
            offer == null -> skinList(choice, themes, picture)
            offer.check.isClean -> offeredSkin(offer, choice, themes, picture)
            else -> faultySkin(offer, choice)
        }
    }

private fun Div.skinList(choice: SkinChoice, themes: SkinThemes, picture: Div.(Skin) -> Unit) {
    div {
        row(); wrap(); itemsCenter(); flexNone()
        heading("Look")
        div { flex1() }
        button(variant = ButtonVariant.Ghost) {
            id("adjust-skin"); label("Make your own from ${choice.current.name}"); minH(TOUCH_SIZE.px)
            onClick { choice.adjust() }
            icon(AppIcons.Edit) { size(20.px); stroke(1.8f) }
            text("Adjust")
        }
        button(variant = ButtonVariant.Ghost) {
            id("add-skin"); label("Add a skin from a file"); minH(TOUCH_SIZE.px)
            onClick { choice.pick(it.window) }
            icon(AppIcons.Plus) { size(20.px); stroke(1.8f) }
            text("From a file")
        }
    }
    val danger = theme.palette.danger
    choice.problem?.let { div { id("skin-problem"); flexNone(); liveRegion(); text(it) { color(danger) } } }
    val chosen = choice.current
    val own = choice.own
    div {
        id("skin-list"); overflowYScroll(); maxH((pageHeight() * LIST_SHARE).px); minH(0.px)
        div {
            grid(); gridCols(if (pageWidth() >= WIDE) 4 else 2); gap(12.px)
            for (skin in choice.skins) {
                val outer = theme.palette
                val mine = own.any { it === skin }
                div {
                    id("skin-${skin.id}"); col(); gap(6.px); cursorPointer(); minW(0.px); focusable()
                    role(Role.RadioButton); label(skin.title()); checked(skin.id == chosen.id)
                    // The keyboard begins at what is chosen, not at the button over the list.
                    if (skin.id == chosen.id) autoFocus()
                    onClick { choice.choose(skin) }
                    skinCard(skin, themes, if (skin.id == chosen.id) outer.accent else outer.border, picture)
                    div {
                        row(); itemsCenter(); minH(if (mine) TOUCH_SIZE.px else 20.px)
                        // As wide as the button, so that the name stays in the middle.
                        if (mine) div { w(TOUCH_SIZE.px); flexNone() }
                        text(skin.name) { flex1(); minW(0.px); size(14.px); weight(FontWeight.Medium); textCenter(); maxLines(1); ellipsis() }
                        if (mine) div {
                            id("remove-${skin.id}"); size(TOUCH_SIZE.px); flexNone(); row(); center(); roundedFull(); cursorPointer(); focusable()
                            role(Role.Button); label("Remove ${skin.name}")
                            active { bg(outer.surfacePressed) }
                            onClick { choice.remove(skin) }
                            icon(RemoveIcon) { size(20.px); stroke(1.8f); color(outer.textMuted) }
                        }
                    }
                }
            }
        }
    }
    choice.removed?.let { gone ->
        snackbar("${gone.name} removed", action = "Undo", onAction = choice::undoRemove, floating = false, style = { id("skin-removed"); flexNone() })
    }
}

/** A clean skin: how it looks, whose it is, and the question whether to keep it. */
private fun Div.offeredSkin(offer: SkinOffer, choice: SkinChoice, themes: SkinThemes, picture: Div.(Skin) -> Unit) {
    val skin = offer.check.skin ?: return
    val muted = theme.palette.textMuted
    div {
        col(); gap(2.px); flexNone()
        heading(skin.name)
        if (skin.author.isNotBlank()) text("By ${skin.author}") { color(muted); maxLines(1); ellipsis() }
    }
    div {
        id("skin-offer"); col(); w(180.px); selfCenter(); role(Role.Image); label("How ${skin.title()} looks")
        skinCard(skin, themes, theme.palette.border, picture)
    }
    offer.replaces?.let { old ->
        text(
            when {
                skin.version > old.version -> "Version ${skin.version} takes the place of your version ${old.version}."
                skin.version < old.version -> "You have a newer one, version ${old.version}. This is version ${skin.version}."
                else -> "It takes the place of the ${old.name} you have."
            },
        )
    }
    answers {
        button("Cancel") { id("skin-decline"); onClick { choice.decline() } }
        button(if (offer.replaces == null) "Add" else "Replace", ButtonVariant.Primary) { id("skin-add"); autoFocus(); onClick { choice.add() } }
    }
}

/** A skin with faults: that it was not added, and the list for whoever made it. */
private fun Div.faultySkin(offer: SkinOffer, choice: SkinChoice) {
    val palette = theme.palette
    val skin = offer.check.skin
    val errors = offer.check.errors
    when {
        offer.check.needsUpdate -> {
            heading("This skin needs a newer version of the app")
            text("Update the app, then add ${offer.file} again.")
        }
        skin == null -> {
            heading("This is no skin for this app")
            text("Nothing was added from ${offer.file}.")
        }
        else -> {
            heading("${skin.name} has a fault")
            text("It was not added. Whoever made it can correct it with this list.")
        }
    }
    if (!offer.check.needsUpdate) div {
        id("skin-issues"); col(); gap(10.px); overflowYScroll(); maxH((pageHeight() * 0.4f).px); minH(0.px)
        for (issue in errors) div {
            col(); gap(2.px); flexNone()
            if (issue.path.isNotEmpty()) text(issue.path) { size(13.px); weight(FontWeight.Medium); color(palette.textMuted) }
            text(issue.message) { size(14.px) }
        }
    }
    answers {
        if (!offer.check.needsUpdate) copyButton(errors.joinToString("\n", prefix = "${offer.file}\n"), "Copy the list") { id("skin-copy") }
        button("Back", ButtonVariant.Primary) { id("skin-decline"); autoFocus(); onClick { choice.decline() } }
    }
}

private fun Div.answers(buttons: Div.() -> Unit) = div { row(); wrap(); justifyEnd(); gap(8.px); pt(4.px); flexNone(); buttons() }

private fun Div.heading(words: String) = text(words) { size(20.px); weight(FontWeight.Medium); flexNone() }

private fun Skin.title(): String = if (author.isBlank()) name else "$name, by $author"

/** [skin] in small, in its own theme. */
internal fun ParentElement.skinCard(skin: Skin, themes: SkinThemes, edge: Color, picture: Div.(Skin) -> Unit) = themed(themes.of(skin)) {
    val look = theme
    // Said for every one: a skin without a font would show in that of the skin around it.
    fontFamily(look.metrics.fontFamily ?: "sans-serif")
    col(); h(CARD_HEIGHT.px); corners(14.px); overflowHidden(); bg(look.palette.window); border(2.px, edge)
    picture(skin)
}

private const val CARD_HEIGHT = 150f
private const val TOUCH_SIZE = 44f

// How much of the page the pictures take before they scroll, and from which width four stand in a row.
private const val LIST_SHARE = 0.68f
private const val WIDE = 600f
