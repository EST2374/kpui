package dev.kpui.skin

import dev.kpui.*

/** A drop of paint, for the button that opens [skinSheet]. */
const val SkinIcon: String = "M12 3.5c3.6 4 6 7.2 6 10.4a6 6 0 0 1-12 0c0-3.2 2.4-6.4 6-10.4zM9 14.2a3 3 0 0 0 3 3"

private const val PLUS = "M12 5v14M5 12h14"
private const val BIN = "M4 7h16M9 7V4h6v3M6 7l1 13h10l1-13M10 11v6M14 11v6"

/**
 * The page on which a skin is chosen and adjusted, while the host of [themes] says that it is open: a small
 * picture of the first of [screens] in each of them. It stays open, so that one can try them all
 * with the app behind it. A skin from a file is added here too: how all of the [screens] look in
 * it, or what is wrong with it, takes the place of the pictures until the user has answered. What is
 * worn can be adjusted ([SkinHost.adjust]): the colours and sizes that its designer gave names.
 */
fun ParentElement.skinSheet(themes: SkinThemes, vararg screens: SkinScreen, title: String = "Look"): Popover {
    val host = themes.host
    return sheet(host.isOpen, onClose = host::close, style = { id("skins") }) {
        val offer = host.offer
        val adjustment = host.adjustment
        val workshop = host.workshop
        when {
            workshop != null -> workshopPage(workshop, host, themes)
            adjustment != null -> adjustedSkin(adjustment, host, screens.first(), themes)
            offer == null -> skinList(host, themes, screens.first(), title)
            offer.check.isClean -> offeredSkin(offer, host, themes, screens)
            else -> faultySkin(offer, host)
        }
    }
}

private fun Div.skinList(host: SkinHost, themes: SkinThemes, screen: SkinScreen, title: String) {
    div {
        row(); itemsCenter(); justifyBetween(); flexNone()
        heading(title)
        button(variant = ButtonVariant.Ghost) {
            id("add-skin"); label("Add a skin from a file"); minH(TOUCH.px)
            onClick { host.pick(it.window) }
            icon(PLUS) { size(20.px); stroke(1.8f) }
            text("From a file")
        }
    }
    val danger = theme.palette.danger
    host.problem?.let { div { id("skin-problem"); flexNone(); liveRegion(); text(it) { color(danger) } } }
    val chosen = host.current
    val own = host.own
    val room = contentSize()
    div {
        id("skin-list"); overflowYScroll(); maxH((room.height * LIST_SHARE).px); minH(0.px)
        div {
            grid(); gridCols(if (room.width >= WIDE) 4 else 2); gap(12.px)
            for (skin in host.skins) {
                val outer = theme.palette
                val isOwn = own.any { it === skin }
                div {
                    id("skin-${skin.id}"); col(); gap(6.px); cursorPointer(); minW(0.px); focusable()
                    role(Role.RadioButton); label(skin.title()); checked(skin.id == chosen.id)
                    // The keyboard begins at what is chosen, not at the button over the list.
                    if (skin.id == chosen.id) autoFocus()
                    onClick { host.choose(skin) }
                    skinCard(screen, skin, themes, if (skin.id == chosen.id) outer.accent else outer.border)
                    div {
                        row(); itemsCenter(); minH(if (own.isEmpty()) 20.px else TOUCH.px)
                        // As wide as the button, so that the name stays in the middle.
                        if (isOwn) div { w(TOUCH.px); flexNone() }
                        text(skin.name) { flex1(); minW(0.px); size(14.px); weight(FontWeight.Medium); textCenter(); maxLines(1); ellipsis() }
                        if (isOwn) div {
                            id("remove-${skin.id}"); size(TOUCH.px); flexNone(); row(); center(); roundedFull(); cursorPointer(); focusable()
                            role(Role.Button); label("Remove ${skin.name}")
                            active { bg(outer.surfacePressed) }
                            onClick { host.remove(skin) }
                            icon(BIN) { size(20.px); stroke(1.8f); color(outer.textMuted) }
                        }
                    }
                }
            }
        }
    }
    val unfinished = host.unfinished
    div {
        row(); wrap(); gap(8.px); flexNone()
        // What is being made has its colours in the workshop.
        if (!chosen.isDefault && host.skins.any { it === chosen }) button("Adjust ${chosen.name}") { id("adjust-skin"); minH(TOUCH.px); grow(); onClick { host.adjust() } }
        val words = if (unfinished != null) "Go on with $unfinished" else if (host.isMade(chosen)) "Change ${chosen.name}" else "Make your own"
        button(words) { id("make-skin"); minH(TOUCH.px); grow(); onClick { host.make() } }
    }
    host.discarded?.let { gone ->
        snackbar("$gone thrown away", action = "Undo", onAction = host::undoDiscard, floating = false, style = { id("skin-discarded"); flexNone() })
    }
    host.removed?.let { gone ->
        snackbar("${gone.name} removed", action = "Undo", onAction = host::undoRemove, floating = false, style = { id("skin-removed"); flexNone() })
    }
}

/** A clean skin: how it looks, whose it is, and the question whether to keep it. */
private fun Div.offeredSkin(offer: SkinOffer, host: SkinHost, themes: SkinThemes, screens: Array<out SkinScreen>) {
    val skin = offer.check.skin
    val outer = theme.palette
    div {
        col(); gap(2.px); flexNone()
        heading(skin.name)
        if (skin.author.isNotBlank()) text("By ${skin.author}") { color(outer.textMuted); maxLines(1); ellipsis() }
    }
    div {
        id("skin-offer"); row(); justifyCenter(); gap(12.px); flexNone(); role(Role.Image); label("How ${skin.title()} looks")
        // As high as a phone is beside its width: a call has to fit in without its arrangement for short screens.
        val height = minOf(OFFER_HEIGHT, contentSize().height * ISSUES_SHARE)
        for (screen in screens) div { col(); w((height * PHONE_WIDTH / PHONE_HEIGHT).px); skinCard(screen, skin, themes, outer.border, height, height / PHONE_HEIGHT) }
    }
    offer.replaces?.let { old ->
        val (its, there) = skin.manifest.version to old.manifest.version
        text(
            when {
                its > there -> "Version $its takes the place of your version $there."
                its < there -> "You have a newer one, version $there. This is version $its."
                else -> "It takes the place of the ${old.name} you have."
            },
        )
    }
    answers {
        button("Cancel") { id("skin-decline"); onClick { host.decline() } }
        button(if (offer.replaces == null) "Add" else "Replace", ButtonVariant.Primary) { id("skin-add"); autoFocus(); onClick { host.add() } }
    }
}

/** A skin with faults: that it was not added, and the list for whoever made it. */
private fun Div.faultySkin(offer: SkinOffer, host: SkinHost) {
    val palette = theme.palette
    val check = offer.check
    when {
        check.needsUpdate -> {
            heading("This skin needs a newer version of the app")
            text("Update the app, then add ${offer.file} again.")
        }
        check.isRefused -> {
            heading("This is no skin for this app")
            text("Nothing was added from ${offer.file}.")
        }
        else -> {
            heading("${check.skin.name} has a fault")
            text("It was not added. Whoever made it can correct it with this list.")
        }
    }
    if (!check.needsUpdate) div {
        id("skin-issues"); col(); gap(10.px); overflowYScroll(); maxH((contentSize().height * ISSUES_SHARE).px); minH(0.px)
        for (issue in check.errors) div {
            col(); gap(2.px); flexNone()
            if (issue.path.isNotEmpty()) text(issue.path) { size(13.px); weight(FontWeight.Medium); color(palette.textMuted) }
            text(issue.message) { size(14.px) }
        }
    }
    answers {
        if (!check.needsUpdate) copyButton(check.errors.joinToString("\n", prefix = "${offer.file}\n"), "Copy the list") { id("skin-copy") }
        button("Back", ButtonVariant.Primary) { id("skin-decline"); autoFocus(); onClick { host.decline() } }
    }
}

internal fun Div.answers(buttons: Div.() -> Unit) = div { row(); wrap(); justifyEnd(); gap(8.px); pt(4.px); flexNone(); buttons() }

internal fun Div.heading(words: String) = text(words) { size(20.px); weight(FontWeight.Medium); flexNone() }

private fun ResolvedSkin.title(): String = if (author.isBlank()) name else "$name, by $author"

private fun Div.skinCard(screen: SkinScreen, skin: ResolvedSkin, themes: SkinThemes, edge: Color, height: Float = 230f, scale: Float = 0.36f) =
    skinPicture(screen, themes.of(skin), scale) { h(height.px); corners(14.px); border(2.px, edge) }

private const val TOUCH = 44f

// How much of the page the pictures, or a list of faults or the picture of an offer, take before they scroll, and from which width four stand in a row.
private const val LIST_SHARE = 0.68f
private const val ISSUES_SHARE = 0.4f
private const val WIDE = 600f

private const val OFFER_HEIGHT = 300f
private const val PHONE_WIDTH = 400f
private const val PHONE_HEIGHT = 820f
