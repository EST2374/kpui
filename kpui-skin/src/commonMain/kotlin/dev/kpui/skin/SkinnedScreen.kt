package dev.kpui.skin

import dev.kpui.*
import kotlin.math.ceil
import kotlin.math.min

/** What the app says about one slot: what it shows, and what it does. */
internal class Binding {
    var text: (() -> String)? = null
    var isWrong: (() -> Boolean)? = null
    var isOn: (() -> Boolean)? = null
    var content: (Div.(SlotLook) -> Unit)? = null
    var action: (() -> Unit)? = null
    var sign: (() -> String)? = null
    var word: (() -> String)? = null
    var spoken: (() -> String)? = null
    var icon: (() -> String?)? = null
    var isEnabled: (() -> Boolean)? = null
    var isThere: (() -> Boolean)? = null
    var touch: Touch? = null
    var holds: (Div.() -> Unit)? = null
    var high: (() -> Float)? = null
}

/** What a button does that acts as the finger goes down. */
internal class Touch(val haptic: Haptic?, val onLift: () -> Unit, val action: () -> Unit)

/** Connects the slots of a screen to the app, in [SkinScreen.bind]. */
class Bindings internal constructor(private val screen: SkinScreen) {
    internal val bound = HashMap<String, Binding>()

    private fun of(slot: Slot): Binding {
        require(slot in screen.slots) { "The slot \"$slot\" is not on the screen \"${screen.id}\"" }
        return bound.getOrPut(slot.id) { Binding() }
    }

    /** The text of this slot, read whenever it is drawn. */
    infix fun ValueSlot.shows(text: () -> String) { of(this).text = text }

    /** While [condition] holds, the text of this slot says that something is wrong, and looks like it. */
    infix fun ValueSlot.isWrongWhen(condition: () -> Boolean) { of(this).isWrong = condition }

    /** What a click on this slot does. Buttons need it, other slots may have it. */
    infix fun Slot.does(action: () -> Unit) { of(this).action = action }

    /** Another sign for this button than its contract has: a decimal comma where numbers are written with one. */
    infix fun ActionSlot.reads(sign: () -> String) { of(this).sign = sign }

    /** The word on this button ([SlotWord]), where it is another than in its contract: the headphones a call is heard on. */
    infix fun ActionSlot.says(word: () -> String) { of(this).word = word }

    /** What a screen reader says for this button, where its label is not enough. */
    infix fun ActionSlot.isSpokenAs(words: () -> String) { of(this).spoken = words }

    /** Which of its other icons ([ActionSlot.icons]) this button has now, `null` for its usual one. */
    infix fun ActionSlot.looksLike(name: () -> String?) { of(this).icon = name }

    /** While [condition] does not hold, this button is pale and does nothing. */
    infix fun ActionSlot.isEnabledWhen(condition: () -> Boolean) { of(this).isEnabled = condition }

    /**
     * While [condition] does not hold, this slot is not there: its place stays empty, or goes too
     * if it [Slot.collapses]. A slot that is there instead of another ([ActionSlot.insteadOf]) needs it.
     */
    infix fun Slot.isThereWhen(condition: () -> Boolean) { of(this).isThere = condition }

    /**
     * Lets this button act as the finger goes down, as a phone's keys do, with a [haptic] tick.
     * [onLift] is called when the finger leaves, for what holding it does.
     */
    fun ActionSlot.acts(haptic: Haptic? = null, onLift: () -> Unit = {}, action: () -> Unit) { of(this).touch = Touch(haptic, onLift, action) }

    /**
     * What hangs from this button and is none of its look: the menu or the popover that it opens. The block is run
     * inside of the button, in every skin.
     */
    infix fun ActionSlot.holds(content: Div.() -> Unit) { of(this).holds = content }

    /** Whether this button is on. */
    infix fun ToggleSlot.isOnWhen(condition: () -> Boolean) { of(this).isOn = condition }

    /**
     * Draws this part into its box, which is a column that clips. The block gets the look the skin
     * gives it; the colours around it are in `theme`.
     */
    infix fun AreaSlot.draws(content: Div.(look: SlotLook) -> Unit) { of(this).content = content }

    /**
     * How high the content of this part is, where the skin gives it no height: for a part that comes and goes and
     * has others beside it that are ordered by what it leaves them ([SlotLook.box]).
     */
    infix fun AreaSlot.isAsHighAs(height: () -> Float) { of(this).high = height }

    internal fun missing(): List<String> = screen.slots.mapNotNull { slot ->
        val binding = bound[slot.id] ?: Binding()
        val what = listOfNotNull(
            "shows".takeIf { slot is ValueSlot && binding.text == null },
            "draws".takeIf { slot is AreaSlot && binding.content == null },
            "does".takeIf { slot is ActionSlot && binding.action == null && binding.touch == null },
            "isThereWhen".takeIf { (slot as? ActionSlot)?.insteadOf != null && binding.isThere == null },
            "isOnWhen".takeIf { slot is ToggleSlot && binding.isOn == null },
        )
        if (what.isEmpty()) null else "$slot ${what.joinToString(" and ")}"
    }
}

/** A screen whose slots are connected to an app: what [skinned] draws, in whatever skin. */
class BoundScreen internal constructor(val screen: SkinScreen, internal val bound: Map<String, Binding>) {
    /** Which arrangement the window asks for, with what is on this screen now. */
    fun size(): SizeRule? = if (screen.isFlowing) SizeRule.Low.takeIf { screen.typed.isNotEmpty() && SystemAppearance.keyboardHeight > 0f && contentSize().height < SizeRule.LOW_BELOW }
    else SizeRule.of(contentSize(), more = screen.slots.any { it is AreaSlot && it.collapses && bound[it.id]?.isThere?.invoke() != false })
}

/**
 * Says what each slot of this screen shows and does, once and for every skin:
 *
 * ```
 * private val basic = CalculatorContract.basic.bind {
 *     result shows { model.preview.orEmpty() }
 *     equals does { model.press("=") }
 *     history draws { look -> historyList(look) }
 * }
 * ```
 *
 * Fails when a slot was forgotten, and names it: an app that starts has them all.
 */
fun SkinScreen.bind(block: Bindings.() -> Unit): BoundScreen {
    val bindings = Bindings(this).apply(block)
    val missing = bindings.missing()
    check(missing.isEmpty()) { "The screen \"$id\" of \"${contract.app}\" does not say what these do: ${missing.joinToString()}" }
    return BoundScreen(this, bindings.bound)
}

/**
 * An app's window in the skin that [themes] wear: kpui's own `surface(themes)`, in all of which
 * [CurrentSkin] says what it is, for what the app draws outside of its slots.
 */
fun surface(themes: SkinThemes, block: Div.() -> Unit = {}): Div = provide(CurrentSkin, themes.worn) {
    col(); sizeFull()
    child(dev.kpui.surface(themes as Themes, block))
}

/**
 * A whole app screen that [skins] arrange, in [themes]: the app's themes in the skin that is
 * worn. For an app that has more to draw than its slots there is [skinned], which is what this is made of.
 */
open class SkinnedScreen(private val screen: BoundScreen, private val themes: SkinThemes) : View() {
    override fun render(): Element = surface(themes) { col(); skinned(screen, themes.worn) }
}

/**
 * Adds the [screen] as [skin] arranges it, in all the room there is in this column. Each slot keeps its place in
 * the view's memory wherever the skin puts it ([Div.movableId]), so with another skin lists are
 * still scrolled to where they were, and the focus stays. [size] is which of the skin's
 * arrangements applies, that for the window if the app does not know better. The element is empty when
 * there is none for a wide window in the app's own look either, for an app that draws its own there.
 *
 * [ground] is for a screen that the user gave a colour, as a note may have one: what the app fills it with, and
 * what every text without a ground of its own has to be read on. Of one that lies on the wallpaper
 * ([SkinScreen.behind]) it is the colour that stands for the picture.
 *
 * With the size of the [room] it has, each part that the app draws knows where it is ([SlotLook.box]).
 */
fun ParentElement.skinned(
    screen: BoundScreen,
    skin: WornSkin,
    size: SizeRule? = screen.size(),
    ground: Color? = null,
    room: Size? = null,
    block: Div.() -> Unit = {},
): Div = skinned(screen, skin, size, ground, SystemAppearance.safeArea.top, room, block)

/** The same with a [statusBar] of this height: the validator measures without one. */
internal fun ParentElement.skinned(screen: BoundScreen, skin: WornSkin, size: SizeRule?, ground: Color?, statusBar: Float, room: Size? = null, block: Div.() -> Unit = {}): Div {
    val arrangement = skin.skin.arrangement(screen.screen.id, size)
    val worn = skin.within(arrangement).behind(screen.screen, ground)
    @Suppress("NAME_SHADOWING")
    val ground = screen.screen.behind?.let { worn.look(it).fill.over(ground ?: WALLPAPER) } ?: ground
    return provide(CurrentSkin, worn) {
        col(); flex1(); minH(0.px); minW(0.px)
        arrangement?.let { SkinDrawing(screen.screen, worn, size, screen.bound, statusBar = statusBar, page = ground, room = room).run { screen(it.root) } }
        block()
    }
}

/**
 * Where [slot] is on this screen in [skin] when it has a [room] of this size: what [SlotLook.box] says while it is drawn,
 * for an app that has to know it before, or of a screen that it does not show now. `null` while it takes no room.
 */
fun BoundScreen.boxOf(slot: Slot, skin: WornSkin, room: Size, size: SizeRule? = size()): Rect? {
    val arrangement = skin.skin.arrangement(screen.id, size) ?: return null
    return SkinDrawing(screen, skin.within(arrangement), size, bound).rooms(arrangement.root, room)[slot.id]
}

// For a wallpaper that nobody knows: dark, as most are.
private val WALLPAPER = rgb(0x202020)

/** This skin with the colours that go with what [screen] lies on, if that is the [wallpaper]. */
internal fun WornSkin.behind(screen: SkinScreen, wallpaper: Color?): WornSkin {
    val role = screen.behind ?: return this
    val picture = wallpaper ?: WALLPAPER
    return over(over(picture).look(role).fill.over(picture))
}

/** A picture of [screen] in [skin], [scale] times as large: its boxes, keys and signs, without anything to click. */
fun ParentElement.skinPicture(screen: SkinScreen, skin: WornSkin, scale: Float, block: Div.() -> Unit = {}): Div = skinPicture(screen, skin, scale, null, null, block)

/** The same of the arrangement for a window of this [size], in which [parts] adds something to each part. */
internal fun ParentElement.skinPicture(screen: SkinScreen, skin: WornSkin, scale: Float, size: SizeRule?, parts: (Div.(slot: Slot) -> Unit)?, block: Div.() -> Unit = {}): Div = themed(skin.theme) {
    col(); bg(skin.theme.palette.window); overflowHidden()
    fontFamily(skin.theme.metrics.fontFamily ?: SkinFont.Sans.family)
    skin.skin.arrangement(screen.id, size)?.let { arrangement ->
        val worn = skin.within(arrangement).behind(screen, null)
        val fill = screen.behind?.let { worn.look(it).fill }
        if (screen.behind != null) skin.skin.contract.wallpaper?.let { bg(it) }
        provide(CurrentSkin, worn) {
            col(); flex1(); minH(0.px); minW(0.px)
            screen.behind?.let { bg(worn.look(it)) }
            SkinDrawing(screen, worn, size, bound = null, scale, page = screen.behind?.let { fill.over(WALLPAPER) }, parts = parts).run { screen(arrangement.root) }
        }
    }
    block()
}

/** Turns an arrangement into elements. Without [bound] it is a picture of them. */
private class SkinDrawing(
    val screen: SkinScreen, val skin: WornSkin, val size: SizeRule?, val bound: Map<String, Binding>?,
    val scale: Float = 1f, val statusBar: Float = 0f,
    /** The colour that the user gave this screen or that it lies on, see [skinned]. */
    val page: Color? = null,
    val room: Size? = null,
    /** What a picture has on each of its parts besides. */
    val parts: (Div.(slot: Slot) -> Unit)? = null,
) {
    /** What is around a part. */
    private class Around(
        val inRow: Boolean,
        /** The colour behind it. */
        val ground: Color,
        /** Whether it begins where the screen does, below the phone's status bar. */
        val isTop: Boolean = false,
        /** Whether it lies over a [Page] and nothing is between them yet. */
        val floats: Boolean = false,
        val isRoot: Boolean = false,
    )

    private val slots = screen.slots.associateBy { it.id }
    private var boxes: Map<String, Rect> = emptyMap()
    private val standsIn = skin.skin.standsIn(screen.id, size)

    private fun px(size: SkinSize): Px = (skin.skin.size(size) * scale).px

    private fun Div.take(node: Node, weight: Float? = node.weight) {
        minW(0.px); minH(0.px)
        if (weight != null) flexWeight(weight)
        // A box of a fixed size is lower where the window is, and one with a part that scrolls makes that one smaller.
        else if (node is Box && (node.width != null || node.height != null || scrolls(node)) || node is Grid && (node.width != null || node.height != null)) shrink()
        else flexNone()
        node.width?.let { w(this@SkinDrawing.px(it)) }
        node.height?.let { h(this@SkinDrawing.px(it)) }
    }

    private fun scrolls(node: Node): Boolean = when (node) {
        is Box -> node.children.any(::scrolls)
        is Place -> node.weight == null && (slots[node.slot] as? AreaSlot)?.collapses == true
        else -> false
    }

    /** What is drawn where [slot] has its place: itself, or what stands there instead for now. */
    private fun now(slot: Slot): Slot =
        if (bound == null) slot else screen.insteadOf(slot).firstOrNull { isThere(it) } ?: slot

    private fun isThere(slot: Slot): Boolean = bound?.get(slot.id)?.isThere?.invoke() != false

    /** Whether [slot] takes no room at all now. In a picture only a part that is usually there has something to show. */
    private fun isGone(slot: Slot): Boolean =
        slot.collapses && if (bound == null) slot is AreaSlot && slot.preview == null else !isThere(slot) || slot is ValueSlot && bound[slot.id]?.text?.invoke().isNullOrEmpty()

    private fun Div.pad(pad: List<SkinSize>) {
        when (pad.size) {
            1 -> p(px(pad[0]))
            2 -> { py(px(pad[0])); px(px(pad[1])) }
            4 -> { pt(px(pad[0])); pr(px(pad[1])); pb(px(pad[2])); pl(px(pad[3])) }
        }
    }

    /** Where the slots of [root] are in a [room] of this size. */
    fun rooms(root: Node, room: Size): Map<String, Rect> =
        Rooms(skin.skin::size, ::leastOf) { it is Box && isGone(it) || it is Place && slots[it.slot]?.let(::now)?.let(::isGone) != false }.of(root, room)

    fun Div.screen(root: Node) {
        if (room != null) boxes = rooms(root, room)
        part(root, Around(inRow = false, ground = page ?: skin.theme.palette.window, isTop = true, isRoot = true))
        if (bound == null || size != SizeRule.Low) return
        // What the app draws stays alive while the keyboard takes its room: a form that was opened in it is part
        // of it, and may be what is typed in.
        val there = root.slots().toSet()
        for (slot in screen.slots) if (slot is AreaSlot && slot.id !in there && slot.covers.isEmpty()) slot(slot, Around(inRow = false, ground = skin.theme.palette.window), null) {
            absolute(); w(0.px); h(0.px); overflowHidden()
        }
    }

    /** Whether nothing of this box is there now: then its ground is not there either. One with a size of its own keeps its room. */
    private fun isGone(box: Box): Boolean = bound != null && box.weight == null && box.width == null && box.height == null && box.slots().let { inside ->
        inside.isNotEmpty() && inside.all { id -> slots[id]?.let(::now).let { it == null || isGone(it) } }
    }

    private fun Div.part(node: Node, at: Around) {
        val drawing = this@SkinDrawing
        when (node) {
            is Space -> div { flexWeight(node.weight) }
            is Picture -> div { take(node); skin.skin.pictures[node.image.name]?.let { bgImage(it.image, node.image.fit) } }
            is Place -> slots[node.slot]?.let(::now)?.let { if (!isGone(it)) slot(it, at, node) { place(it, node, at.inRow) } }
            is Page -> page(node, at)
            is Box -> if (!isGone(node)) div {
                take(node, if (at.isRoot) 1f else node.weight)
                if (node.direction == Direction.Row) row() else col()
                node.gap?.let { gap(drawing.px(it)) }
                pad(node.pad)
                val look = node.style?.let(skin::look)
                if (look != null) dress(look)
                if (look?.fill != null && bound != null && screen.isFlowing) {
                    if (at.floats) occlude()
                    // A bar: a tap beside its buttons does not close the keyboard, and what comes up at the foot stays above it.
                    // Not where a field may be in it, which takes the focus.
                    if (node.slots().none { slots[it] is AreaSlot }) keepFocus()
                    if (node.height != null) keepClear()
                }
                for ((i, child) in node.children.withIndex()) part(child, Around(
                    node.direction == Direction.Row, look?.fill.over(at.ground),
                    isTop = at.isTop && node.pad.isEmpty() && (i == 0 || node.direction == Direction.Row), floats = at.floats && look?.fill == null,
                ))
            }
            is Grid -> div {
                take(node, if (at.isRoot) 1f else node.weight)
                grid(); gridCols(node.columns); gridRows(node.rows)
                node.gap?.let { gap(drawing.px(it)) }
                pad(node.pad)
                for (cell in node.places()) slots[cell.slot]?.let(::now)?.let { slot ->
                    if (!isGone(slot)) slot(slot, at, null) { minW(0.px); minH(0.px); colStart(cell.column); rowStart(cell.row); colSpan(cell.columns); rowSpan(cell.rows) }
                }
            }
        }
    }

    // As the components' underTop, with the parts where the skin has them.
    private fun Div.page(node: Page, at: Around) = div {
        col(); relative(); minW(0.px); minH(0.px); flexWeight(if (at.isRoot) 1f else node.weight ?: 1f)
        val status = if (at.isTop) statusBar else 0f
        if (status > 0f) mt((-status).px)
        fun height(part: Node?): Float = part?.height?.let { skin.skin.size(it) * scale } ?: 0f
        val above = height(node.top)
        val below = height(node.bottom)
        if (bound != null) div { absolute(); left(0.px); right(0.px); top(0.px); h((status + above).px); keepClear() }
        val slot = slots[node.slot] as? AreaSlot
        val ground = page ?: slot?.let { skin.look(it).fill }.over(at.ground)
        if (slot != null) slot(slot, at, null, Edges(status + above, 0f, below, 0f), node.columns) { flex1(); minH(0.px); minW(0.px) }
        if (bound != null) topShade(ground)
        val over = Around(inRow = false, ground = ground, floats = true)
        if (node.top != null) div {
            if (bound != null) { id("top-bar"); focusBeforeSiblings() }
            absolute(); left(0.px); right(0.px); top(status.px); h(above.px); col()
            part(node.top, over)
        }
        if (node.bottom != null) div {
            absolute(); left(0.px); right(0.px); bottom(0.px); h(below.px); col()
            // What comes up at the foot has room beside one button at the right.
            if (bound != null && !endsAtRight(node.bottom)) keepClear()
            part(node.bottom, over)
        }
    }

    /** Whether all there is of this part is one button at its right end. */
    private fun endsAtRight(node: Node): Boolean = when (node) {
        is Box -> skin.takeIf { node.style != null }?.look(node.style!!)?.fill == null && node.slots().size <= 1 &&
            if (node.direction == Direction.Row) node.children.lastOrNull()?.let { it is Place } != false && node.children.dropLast(1).all { it is Space } else node.children.all(::endsAtRight)
        else -> false
    }

    // Outside of a grid: by its weight, or as large as what it holds.
    private fun Div.place(slot: Slot, node: Place, inRow: Boolean) {
        val weight = node.weight
        take(node)
        when (slot) {
            is AreaSlot -> if (slot.collapses && weight == null && bound != null) {
                val high = bound?.get(slot.id)?.high
                if (high != null && node.height == null && !inRow) h(high().px)
                // As high as what is in it, and where there is less room, it scrolls.
                else shrink()
            } else {
                if (node.height == null) { if (inRow) minH((slot.room.height * scale).px) else if (weight == null) h((slot.room.height * scale).px) }
                if (node.width == null && inRow && weight == null) w((slot.room.width * scale).px)
            }
            is ActionSlot -> {
                if (node.height == null && (inRow || weight == null)) minH((BUTTON * scale).px)
                if (node.width == null && weight == null) minW((BUTTON * scale).px)
            }
            is ValueSlot -> {}
        }
    }

    private fun Div.dress(look: SlotLook) {
        bg(look)
        if (look.radius > 0f) corners((look.radius * scale).px, look.corners)
        if (look.floats) floatingEdge()
        else look.border?.let { border((1.5f * scale).px, it) }
    }

    // The size of a part that the app draws, where it does not depend on the window.
    private fun roomOf(slot: AreaSlot, node: Place?): Size? = if (node == null || node.weight != null) null else
        Size((node.width?.let(skin.skin::size) ?: slot.room.width) * scale, (node.height?.let(skin.skin::size) ?: slot.room.height) * scale)

    private fun Div.slot(slot: Slot, at: Around, node: Place?, inset: Edges = Edges.Zero, columns: Int? = node?.columns, place: Div.() -> Unit) = div {
        val ground = at.ground
        val look = skin.look(slot, standsIn).let { if ((standsIn || page != null && (!skin.skin.isDefault || screen.behind != null)) && (slot as? ActionSlot)?.fixed == null) it.on(ground, skin.theme.palette.text) else it }
        val binding = bound?.get(slot.id)
        if (bound != null) movableId(slot.id)
        place()
        // A button that lies over a page comes and goes softly.
        if (bound != null && at.floats && slot is ActionSlot) {
            val isThere = isThere(slot)
            animate(if (isThere) 1f else 0f, if (isThere) 150 else 100) { t ->
                if (t < 1f) opacity(t)
                if (t == 0f) hidden()
            }
        } else if (!isThere(slot)) return@div
        if (bound != null && at.floats && slot is ValueSlot && look.fill == null) scrollAway()
        // Of a button with a face only that is filled, and its word is under or beside it.
        val isFaced = slot is ActionSlot && look.face != null
        if (!isFaced) dress(look)
        // A menu that hangs from a button takes none of the button's colour along.
        if (binding?.holds != null) textColor(skin.theme.palette.text)
        else { textColor(look.text); look.font?.let { fontFamily(it) } }
        when (slot) {
            is ValueSlot -> value(slot, look, binding, look.fill.over(ground))
            is ActionSlot -> button(slot, look, binding, ground)
            is AreaSlot -> {
                col(); textSize((look.size * scale).px)
                if (slot.isClipped) overflowHidden()
                if (bound != null) binding?.content?.invoke(this, look.copy(room = roomOf(slot, node), inset = inset, columns = columns, box = boxes[slot.id]))
                else if (bound == null && slot.preview != null) {
                    pt(inset.top.px)
                    slot.preview.invoke(this, look.copy(columns = columns), scale)
                } else if (slot.sample.isNotEmpty()) {
                    justifyEnd()
                    text(slot.sample) { when (look.align) { SkinAlign.Start -> {}; SkinAlign.Center -> textCenter(); SkinAlign.End -> textEnd() }; weight(look.weight); maxLines(1) }
                }
            }
        }
        parts?.invoke(this, slot)
        if (binding != null && binding.isEnabled?.invoke() == false) { opacity(DISABLED); enabled(false); return@div }
        binding?.action?.let { action -> onClick { action() } }
        binding?.touch?.let { touch ->
            onMouseDown { event -> touch.haptic?.let(event.window::performHaptic); touch.action() }
            onMouseUp { touch.onLift() }
            // A screen reader goes down and up at once.
            onAccessibilityAction(AccessibilityAction.Default) { touch.action(); touch.onLift() }
        }
    }

    private fun Div.value(slot: ValueSlot, look: SlotLook, binding: Binding?, ground: Color) {
        row(); itemsCenter()
        when (look.align) { SkinAlign.Start -> justifyStart(); SkinAlign.Center -> justifyCenter(); SkinAlign.End -> justifyEnd() }
        if (look.fill != null || look.border != null) { px((12 * scale).px); py((4 * scale).px) }
        // As high without a text as with one, or every part around it would jump.
        val line = ceil(look.size * 1.2f) * scale
        val says = if (bound == null) slot.sample else binding?.text?.invoke().orEmpty()
        if (says.isEmpty()) {
            div { h(line.px) }
            return
        }
        val wrong = binding?.isWrong?.invoke() == true
        val danger = skin.theme.palette.danger
        if (bound != null) if (slot.isHeading) { role(Role.Heading); label(says) } else { role(Role.Text); label("${slot.label}: $says") }
        text(says) {
            size(((if (wrong) min(look.size, WRONG) else look.size) * scale).px); weight(look.weight)
            color(if (wrong && contrast(danger, ground) >= LARGE_TEXT) danger else look.text); maxLines(1); ellipsis()
            if (slot.isCounting) tabularNums()
            lines(look)
        }
    }

    /** What a place without a size of its own and without a weight takes, as far as that is known before it is laid out. */
    private fun leastOf(node: Place): Size = when (val slot = slots[node.slot]?.let(::now)) {
        null -> Size(0f, 0f)
        is AreaSlot -> Size(slot.room.width, bound?.get(slot.id)?.high?.invoke() ?: slot.room.height)
        is ActionSlot -> Size(BUTTON, BUTTON)
        is ValueSlot -> skin.look(slot).let { Size(slot.sample.length * it.size * 0.6f, ceil(it.size * 1.2f)) }
    }

    private fun Div.button(slot: ActionSlot, look: SlotLook, binding: Binding?, ground: Color) {
        val palette = skin.theme.palette
        val isOn = binding?.isOn?.invoke()
        val isFilled = look.fill != null || look.face != null
        // The skin's colours for a button that is on, or the accent where it has none.
        val lit = if (isOn == true && look.fillOn != null) look.copy(fill = look.fillOn, text = look.textOn ?: look.text, border = null, picture = null)
        else if (isOn == true && !isFilled) look.copy(text = look.textOn ?: palette.accent) else look
        if (bound != null) {
            // A click leaves the focus where it is: in a field, or on the screen that takes keys.
            role(Role.Button); label(binding?.spoken?.invoke() ?: slot.label); cursorPointer()
            if (binding?.touch == null) { focusable(); keepFocus() }
            if (isOn != null) checked(isOn)
            if (look.face == null) press(isFilled, look.text)
            focusVisible { shadow(palette.focusRing, blur = 0.px, spread = 2.px) }
        }
        val hasEdge = isOn == true && isFilled && look.fillOn == null
        if (look.face == null) {
            bg(lit)
            // The shadow that an app gives its text on a wallpaper is not for text on a ground of its own.
            if (lit.fill?.alpha == 255) textShadow(TextShadow.None)
            if (hasEdge) border((2 * scale).px, palette.accent)
            sign(slot, lit, binding)
        } else {
            val drawing = this@SkinDrawing
            div {
                w((look.face * scale).px); h((look.face * scale).px); flexNone(); row(); center()
                drawing.run { dress(lit); if (bound != null) press(true, look.text); sign(slot, lit, binding) }
                if (hasEdge) border((2 * scale).px, palette.accent)
            }
        }
        val word = slot.word?.takeIf { look.word != WordPlace.None }
        val isBeside = word != null && look.word == WordPlace.Beside
        if (isBeside) row() else col()
        center()
        if (bound != null) binding?.holds?.invoke(this)
        if (word == null) return
        if (isBeside || look.face != null) gap((WORD_GAP * scale).px)
        else if (word.lines > 1) gap((4 * scale).px)
        // A long word ends before the button's edge.
        if (look.face == null) px(((if (word.lines > 1) 0f else WORD_EDGE) * scale).px)
        val written = skin.look(word, lit, ground)
        // The height of a word that is not there stays, so that the digits are in a line.
        if (word.icon != null) icon(word.icon) { w((written.size * 1.8f * scale).px); h((written.size * 1.3f * scale).px); flexNone(); stroke(1.8f); color(written.text) }
        else text((binding?.word?.invoke() ?: word.text).ifEmpty { " " }) {
            size((written.size * scale).px); weight(written.weight); written.font?.let { fontFamily(it) }; color(written.text); maxW(100.percent); maxLines(word.lines); ellipsis(); lines(written)
            // Room for all of its lines, or the icons of the buttons beside each other would not be in a line.
            if (word.lines > 1 && !isBeside) { textCenter(); minH((ceil(written.size * 1.2f) * word.lines * scale).px) }
        }
    }

    // A font of the skin's may have higher lines than the validator measured with, a serif one above all.
    private fun Text.lines(look: SlotLook) { if (look.font != null) lineHeight(1.2f) }

    private fun Div.press(isFilled: Boolean, ink: Color) {
        val palette = skin.theme.palette
        if (isFilled) active { opacity(0.6f) }
        // The theme's surfaces are no part of a wallpaper.
        else if (screen.behind != null) { hover { bg(ink.withAlpha(0.1f)) }; active { bg(ink.withAlpha(0.18f)) } } else { hover { bg(palette.surfaceHover) }; active { bg(palette.surfacePressed) } }
    }

    private fun Div.sign(slot: ActionSlot, look: SlotLook, binding: Binding?) {
        val name = binding?.icon?.invoke()
        val icon = skin.skin.icon(slot, name)
        // Of a picture its shape, in the colour that was found to be seen here.
        val picture = skin.skin.iconPicture(slot, name)
        if (picture != null) img(picture.image) { size((look.size * scale).px); flexNone(); fit(ObjectFit.Contain); tint(look.text) }
        else if (icon != null) icon(icon) { size((look.size * scale).px); flexNone(); if (!slot.isFilled) stroke(look.stroke); color(look.text) }
        else text(binding?.sign?.invoke() ?: slot.sign) { size((look.size * scale).px); weight(look.weight); color(look.text); maxLines(1) }
    }

    private companion object {
        /** A button that is given no room takes this much. */
        const val BUTTON = 48f
        const val WRONG = 20f
        const val WORD_GAP = 8f
        const val WORD_EDGE = 6f
        const val DISABLED = 0.35f
    }
}
