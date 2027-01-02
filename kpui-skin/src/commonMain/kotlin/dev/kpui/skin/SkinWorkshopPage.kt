package dev.kpui.skin

import dev.kpui.*
import kotlin.math.roundToInt

private const val UNDO = "M9 7L4 12l5 5M4 12h10a6 6 0 0 1 6 6"
private const val LESS = "M5 12h14"
private const val MORE = "M12 5v14M5 12h14"
private const val UP = "M12 19V5M6 11l6-6 6 6"
private const val DOWN = "M12 5v14M6 13l6 6 6-6"
private const val REDO = "M15 7l5 5-5 5M20 12H10a6 6 0 0 0-6 6"

/**
 * The page of the [shop], in the place of the skins: a picture of the skin whose parts are dragged, and the same as text.
 * In a wide window they are beside each other, and what is done to the one is seen in the other at once.
 */
internal fun Div.workshopPage(shop: SkinWorkshop, host: SkinHost, themes: SkinThemes) {
    val room = contentSize()
    val isWide = room.width >= WIDE
    // With a keyboard open all there is goes to what is typed in.
    val isLow = SystemAppearance.keyboardHeight > 0f
    div {
        row(); itemsCenter(); gap(4.px); flexNone()
        // On a phone the picture needs the height of another row more than the page needs a title.
        if (!isWide && shop.page == SkinWorkshop.Page.Arrange && shop.arrangements.size > 1) div { col(); flex1(); minW(0.px); screens(shop) }
        else heading(shop.shown.name).apply { flex1(); minW(0.px); maxLines(1); ellipsis() }
        iconButton(UNDO, "Undo", enabled = shop.canUndo) { id("workshop-undo"); target(); onClick { shop.typedName = null; shop.undo() } }
        iconButton(REDO, "Do it again", enabled = shop.canRedo) { id("workshop-redo"); target(); onClick { shop.typedName = null; shop.redo() } }
    }
    val danger = theme.palette.danger
    host.problem?.let { div { id("workshop-problem"); flexNone(); liveRegion(); text(it) { color(danger) } } }
    val high = (room.height - if (isLow) CHROME_LOW else CHROME).coerceIn(LEAST, MOST)
    if (isWide) div {
        row(); gap(24.px); h(high.px); flexNone()
        // The arrangement has its picture there already.
        div {
            col(); gap(8.px); flex1(); minW(0.px); minH(0.px)
            screens(shop)
            arranging(shop, themes, Size((room.width - 56f) / 2f, high - TOUCH - 8f))
        }
        div { col(); gap(8.px); flex1(); minW(0.px); minH(0.px); pages(shop, SkinWorkshop.Page.entries - SkinWorkshop.Page.Arrange); verdict(shop); controls(shop, themes, null) }
    } else div {
        col(); gap(8.px); h(high.px); flexNone()
        if (!isLow) pages(shop, SkinWorkshop.Page.entries)
        if (!isLow) verdict(shop)
        if (shop.page == SkinWorkshop.Page.Arrange) arranging(shop, themes, Size(room.width - 32f, high - 2 * (TOUCH + 8f)))
        else controls(shop, themes, if (isLow) null else room)
    }
    if (!isLow) answers {
        if (host.unfinished == null) button("Back", ButtonVariant.Ghost) { id("workshop-back"); onClick { host.leaveWorkshop() } }
        else button("Throw away", ButtonVariant.Ghost) { id("workshop-discard"); onClick { host.discardWorkshop() } }
        if (host.hand != null) button("Share", enabled = shop.isReady) { id("workshop-share"); label("Share it as a file"); onClick { host.share(it.window) } }
        button("Keep", ButtonVariant.Primary, enabled = shop.isReady) { id("workshop-keep"); onClick { host.finishWorkshop() } }
    }
}

private fun Div.target() { size(TOUCH.px); p(11.px); flexNone() }

private fun Div.pages(shop: SkinWorkshop, pages: List<SkinWorkshop.Page>) = div {
    col(); flexNone()
    segmentedButton(pages, if (shop.page in pages) shop.page else pages.first(), label = { it.title }, style = { id("workshop-pages"); label("What to change"); h(TOUCH.px) }) { shop.page = it }
}

/** Whether the skin is as it should be, and if not, the first thing that is wrong. The text has them all. */
private fun Div.verdict(shop: SkinWorkshop) = div {
    val muted = theme.palette.textMuted
    val danger = theme.palette.danger
    val errors = shop.check.errors
    id("workshop-verdict"); col(); justifyCenter(); h(TOUCH.px); flexNone(); liveRegion()
    val words = when (errors.size) {
        0 -> "Everything fits and can be read. The app wears it already."
        1 -> "Not right yet: ${errors[0].message}"
        else -> "${errors.size} things are not right yet. The first: ${errors[0].message}"
    }
    label(words)
    if (errors.isNotEmpty()) { cursorPointer(); role(Role.Button); focusable(); onClick { shop.page = SkinWorkshop.Page.Text } }
    text(words) { size(14.px); maxLines(2); ellipsis(); color(if (errors.isEmpty()) muted else danger) }
}

private fun Div.controls(shop: SkinWorkshop, themes: SkinThemes, room: Size?) {
    when (shop.page) {
        SkinWorkshop.Page.Text -> manifest(shop)
        SkinWorkshop.Page.Name -> naming(shop)
        else -> colours(shop, themes, room)
    }
}

// ---- the picture that is arranged -----------------------------------------------------------------

/** The choice of what the picture shows. */
private fun Div.screens(shop: SkinWorkshop) {
    if (shop.arrangements.size > 1) select(
        shop.arrangements, shop.screen to shop.size, shop.isChoosing, onOpenChange = { shop.isChoosing = it }, label = { (screen, size) -> nameOf(screen, size) },
        name = "Screen", style = { id("workshop-screen"); h(TOUCH.px) },
    ) { (screen, size) -> shop.open(screen, size) }
}

private fun Div.arranging(shop: SkinWorkshop, themes: SkinThemes, room: Size) {
    val outer = theme.palette
    val rule = shop.size
    val phone = phone(shop)
    val scale = minOf(room.width / phone.width, (room.height - PANEL - 8f) / phone.height, 1f).coerceAtLeast(0.1f)
    div {
        row(); center(); flex1(); minH(0.px)
        div {
            id("workshop-picture"); relative(); w((phone.width * scale).px); h((phone.height * scale).px); flexNone()
            // A click beside all parts lets go of the one that was picked.
            onClick { shop.select(null) }
            val isDark = themes.modeOf(shop.shown).isDark
            val worn = shop.shown.wear(if (isDark) shop.screen.contract.dark else shop.screen.contract.light)
            skinPicture(shop.screen, worn, scale, rule, parts = { part(shop, it) }) { sizeFull(); corners(12.px); border(1.px, outer.borderStrong) }
            shop.drag?.let { drag ->
                // Above the finger, which is on the part itself.
                div {
                    absolute(); left(drag.x.px); top((drag.y - LIFTED).px); px(12.px); py(6.px); rounded(8.px); bg(PICKED)
                    text(shop.nameOf(drag.slot)) { size(14.px); color(Color.White); maxLines(1) }
                }
            }
        }
    }
    div { id("workshop-part"); col(); gap(8.px); h(PANEL.px); flexNone(); panel(shop) }
}

private fun SkinWorkshop.nameOf(slot: String): String = screen.slots.find { it.id == slot }?.label ?: slot

/** What one part of the picture has on it: it is picked by a click and dragged onto another. */
private fun Div.part(shop: SkinWorkshop, slot: Slot) {
    val drag = shop.drag
    val isPicked = shop.selected == slot.id
    id("$PART${slot.id}"); role(Role.Button); label(slot.label); selected(isPicked); cursor(Cursor.Grab); focusable()
    onClick { shop.select(slot.id) }
    onDrag { event ->
        when (event.phase) {
            GesturePhase.Start, GesturePhase.Move -> shop.drag = shop.dragged(slot, event)
            GesturePhase.End -> {
                val over = shop.dragged(slot, event)?.over
                shop.drag = null
                if (over != null && !event.cancelled) shop.swap(slot.id, over)
            }
        }
    }
    relative()
    if (drag?.slot == slot.id) opacity(0.4f)
    val isOver = drag?.over == slot.id
    val isAsked = shop.isSwapping && !isPicked && shop.selected?.let { shop.canSwap(it, slot.id) } == true
    // Two lines, one of which is seen on any ground.
    div {
        absolute(); inset(0.px); col()
        if (isPicked || isOver) { border(3.px, PICKED); div { flex1(); border(1.px, Color.White); if (isOver) bg(PICKED.withAlpha(0.35f)) } }
        else if (shop.isFaulty(slot)) border(2.px, FAULTY)
        else border(1.px, PICKED.withAlpha(if (isAsked) 1f else 0.45f))
    }
}

/** Where the finger is on the picture, and which part is under it that [slot] could change places with. */
private fun SkinWorkshop.dragged(slot: Slot, event: DragEvent): SkinWorkshop.Dragged? {
    val picture = event.window.find { it.key == "workshop-picture" }.firstOrNull()?.bounds ?: return null
    // Of parts over each other, a bar on a page, the smaller one is meant.
    val over = event.window.find { (it.key as? String)?.startsWith(PART) == true && it.visibleBounds.contains(event.position) }
        .minByOrNull { it.bounds.width * it.bounds.height }?.let { (it.key as String).removePrefix(PART) }
    return SkinWorkshop.Dragged(slot.id, event.position.x - picture.x, event.position.y - picture.y, over?.takeIf { canSwap(slot.id, it) })
}

/** What can be done to the part that was picked, or what there is to pick. */
private fun Div.panel(shop: SkinWorkshop) {
    val muted = theme.palette.textMuted
    val picked = shop.selected
    if (!shop.isReadable) {
        text("The text of this skin has a mistake in it. Once it is mended there, its parts can be moved again.") { size(14.px); color(muted) }
        button("Show the text") { id("workshop-to-text"); selfStart(); minH(TOUCH.px); onClick { shop.page = SkinWorkshop.Page.Text } }
        return
    }
    if (picked == null) {
        text("Drag a part onto another, and they change places. Pick one to make it larger or smaller.") { size(14.px); color(muted); maxLines(2); ellipsis() }
        val out = shop.leftOut
        if (out.isNotEmpty()) div {
            id("workshop-left-out"); row(); itemsCenter(); gap(8.px); overflowXScroll(); flexNone(); label("Left out")
            text("Left out:") { size(14.px); color(muted); flexNone() }
            for (slot in out) button(slot.label) { id("add-${slot.id}"); label("Add ${slot.label}"); h(TOUCH.px); flexNone(); onClick { shop.add(slot) } }
        }
        return
    }
    div {
        row(); itemsCenter(); gap(8.px); flexNone()
        text(if (shop.isSwapping) "Now pick what ${shop.nameOf(picked)} changes places with." else shop.nameOf(picked)) { flex1(); minW(0.px); maxLines(1); ellipsis(); weight(FontWeight.Medium) }
    }
    div {
        row(); gap(6.px); overflowXScroll(); flexNone()
        fun tool(words: String, key: String, act: (() -> Unit)?) = button(words, enabled = act != null) { id("part-tool-$key"); h(TOUCH.px); flexNone(); onClick { act?.invoke() } }
        fun sign(icon: String, words: String, key: String, act: (() -> Unit)?) = iconButton(icon, words, enabled = act != null) { id("part-tool-$key"); target(); tooltip(words); onClick { act?.invoke() } }
        sign(LESS, "Smaller", "smaller", shop.resized(false))
        sign(MORE, "Larger", "larger", shop.resized(true))
        sign(UP, "Up", "up", shop.moved(true))
        sign(DOWN, "Down", "down", shop.moved(false))
        // Without dragging: for the keyboard, and for whoever cannot hold a finger down.
        tool(if (shop.isSwapping) "Cancel" else "Swap", "swap") { shop.isSwapping = !shop.isSwapping }
        tool("Leave out", "remove", shop.removed())
    }
}

/** How large the screen is that the picture is of: the phone that the arrangement is checked on. */
private fun phone(shop: SkinWorkshop): Size {
    val screen = shop.screen
    val size = when {
        screen.isWide || shop.size == SizeRule.Wide -> SkinValidator.WIDE
        shop.size == SizeRule.Low -> SkinValidator.LOW
        shop.size == SizeRule.Beside -> SkinValidator.HALF
        shop.size == null && !screen.isFlowing && shop.arrangements.any { it.first == screen && it.second == SizeRule.Short } -> SkinValidator.TALL
        else -> SkinValidator.UPRIGHT
    }
    return Size(size.width, size.height - screen.kept)
}

private fun nameOf(screen: SkinScreen, size: SizeRule?): String = nameOf(screen.id) + when (size) {
    null -> ""
    SizeRule.Wide -> ", phone on its side"
    SizeRule.Short -> ", small phone"
    SizeRule.Low -> ", with the keyboard open"
    SizeRule.Beside -> ", half of a tablet"
}

// ---- its colours, its text, its name ---------------------------------------------------------------

private fun Div.colours(shop: SkinWorkshop, themes: SkinThemes, room: Size?) {
    if (!shop.isReadable) return panel(shop)
    val work = shop.adjustment()
    val isDark = work.inDark ?: themes.modeOf(work.skin).isDark
    if (work.isHardToRead) button("Make it readable") { id("adjust-mend"); selfStart(); minH(TOUCH.px); flexNone(); onClick { work.shut(); work.mend() } }
    val screen = shop.screen.contract.screens.first()
    if (room != null && room.height > PICTURE_FROM) div {
        row(); justifyCenter(); flexNone(); role(Role.Image); label("How it looks")
        div { w(104.px); col(); skinPicture(screen, shop.shown.wear(if (isDark) screen.contract.dark else screen.contract.light), 0.27f) { h(150.px); corners(12.px); border(1.px, themes.current.palette.borderStrong) } }
    }
    div { id("workshop-colours"); col(); gap(4.px); pr(12.px); overflowYScroll(); flex1(); minH(0.px); adjustControls(work, isDark) }
}

private fun Div.manifest(shop: SkinWorkshop) {
    val muted = theme.palette.textMuted
    val danger = theme.palette.danger
    textArea(shop.text, minLines = 4, style = { id("workshop-text"); label("The skin as text"); flex1(); minH(0.px); fontFamily(SkinFont.Mono.family); textSize(12.px) }) { shop.write(it) }
    val issues = shop.check.issues
    if (issues.isNotEmpty()) div {
        id("workshop-issues"); col(); gap(8.px); maxH(ISSUES.px); overflowYScroll(); flexShrinks()
        for (issue in issues) div {
            col(); flexNone()
            if (issue.path.isNotEmpty()) text(issue.path) { size(12.px); weight(FontWeight.Medium); color(muted) }
            text(issue.message) { size(14.px); color(if (issue.isError) danger else muted) }
        }
    }
    copyButton(shop.text, "Copy the text") { id("workshop-copy"); selfStart(); minH(TOUCH.px); flexNone() }
}

private fun Div.flexShrinks() { shrink(); minH(0.px) }

private fun Div.naming(shop: SkinWorkshop) {
    if (!shop.isReadable) return panel(shop)
    val muted = theme.palette.textMuted
    val manifest = shop.shown.manifest
    fun field(title: String, key: String, value: String, change: (String) -> Unit) = div {
        col(); gap(4.px); flexNone()
        text(title) { size(14.px); color(muted) }
        textField(value, style = { id("workshop-$key"); label(title) }) { change(it.take(MOST_LETTERS)) }
    }
    field("Name", "name", shop.typedName ?: manifest.name) { shop.typedName = it; shop.rename(it) }
    field("Made by", "author", manifest.author) { shop.sign(it) }
    text("Both are shown to everybody you give this skin to. Leave the second one empty if you would rather not say.") { size(14.px); color(muted) }
}

private const val PART = "part-"
private val PICKED = rgb(0x2563EB)
private val FAULTY = rgb(0xDC2626)

private const val TOUCH = 44f
private const val WIDE = 760f
private const val PANEL = 92f
private const val ISSUES = 160f
private const val LIFTED = 56f
private const val MOST_LETTERS = 40
private const val PICTURE_FROM = 700f

// What is above and below the picture or the text, and what is left of it beside an open keyboard.
private const val CHROME = 230f
private const val CHROME_LOW = 110f
private const val LEAST = 200f
private const val MOST = 760f
