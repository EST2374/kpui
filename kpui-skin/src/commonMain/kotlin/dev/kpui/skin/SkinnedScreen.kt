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
}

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

    /** Whether this button is on. */
    infix fun ToggleSlot.isOnWhen(condition: () -> Boolean) { of(this).isOn = condition }

    /**
     * Draws this part into its box, which is a column that clips. The block gets the look the skin
     * gives it; the colours around it are in `theme`.
     */
    infix fun AreaSlot.draws(content: Div.(look: SlotLook) -> Unit) { of(this).content = content }

    internal fun missing(): List<String> = screen.slots.mapNotNull { slot ->
        val binding = bound[slot.id] ?: Binding()
        val what = listOfNotNull(
            "shows".takeIf { slot is ValueSlot && binding.text == null },
            "draws".takeIf { slot is AreaSlot && binding.content == null },
            "does".takeIf { slot is ActionSlot && binding.action == null },
            "isOnWhen".takeIf { slot is ToggleSlot && binding.isOn == null },
        )
        if (what.isEmpty()) null else "$slot ${what.joinToString(" and ")}"
    }
}

/** A screen whose slots are connected to an app: what [skinned] draws, in whatever skin. */
class BoundScreen internal constructor(val screen: SkinScreen, internal val bound: Map<String, Binding>)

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
 * A whole app screen that [skins] arrange, in [themes]: the app's themes in the skin that is
 * worn. For an app that has more to draw than its slots there is [skinned], which is what this is made of.
 */
open class SkinnedScreen(private val screen: BoundScreen, private val themes: SkinThemes) : View() {
    override fun render(): Element = surface(themes) { col(); skinned(screen, themes.worn) }
}

/**
 * Adds the [screen] as [skin] arranges it, in all the room there is in this column. Each slot keeps its place in
 * the view's memory wherever the skin puts it ([Div.movableId]), so with another skin lists are
 * still scrolled to where they were, and the focus stays. On a [wide] window the skin's
 * arrangement for it applies. The element is empty when there is none at all
 * ([WornSkin.arranges]), for an app that draws its own there.
 */
fun ParentElement.skinned(
    screen: BoundScreen,
    skin: WornSkin,
    wide: Boolean = contentSize().let { it.width > it.height },
    block: Div.() -> Unit = {},
): Div = provide(CurrentSkin, skin) {
    col(); flex1(); minH(0.px); minW(0.px)
    skin.skin.arrangement(screen.screen.id, wide)?.let { SkinDrawing(screen.screen, skin, wide, screen.bound).run { part(it, inRow = false, isRoot = true, ground = skin.theme.palette.window) } }
    block()
}

/** A picture of [screen] in [skin], [scale] times as large: its boxes, keys and signs, without anything to click. */
fun ParentElement.skinPicture(screen: SkinScreen, skin: WornSkin, scale: Float, block: Div.() -> Unit = {}): Div = themed(skin.theme) {
    col(); bg(skin.theme.palette.window); overflowHidden()
    fontFamily(skin.theme.metrics.fontFamily ?: SkinFont.Sans.family)
    skin.skin.arrangement(screen.id, wide = false)?.let { SkinDrawing(screen, skin, wide = false, bound = null, scale).run { part(it, inRow = false, isRoot = true, ground = skin.theme.palette.window) } }
    block()
}

/** Turns an arrangement into elements. Without [bound] it is a picture of them. */
private class SkinDrawing(screen: SkinScreen, val skin: WornSkin, wide: Boolean, val bound: Map<String, Binding>?, val scale: Float = 1f) {
    private val slots = screen.slots.associateBy { it.id }
    private val standsIn = skin.skin.standsIn(screen.id, wide)

    private fun px(size: SkinSize): Px = (skin.skin.size(size) * scale).px

    private fun Div.take(weight: Float?) {
        minW(0.px); minH(0.px)
        if (weight != null) flexWeight(weight) else flexNone()
    }

    private fun Div.pad(pad: List<SkinSize>) {
        when (pad.size) {
            1 -> p(px(pad[0]))
            2 -> { py(px(pad[0])); px(px(pad[1])) }
            4 -> { pt(px(pad[0])); pr(px(pad[1])); pb(px(pad[2])); pl(px(pad[3])) }
        }
    }

    fun Div.part(node: Node, inRow: Boolean, isRoot: Boolean, ground: Color) {
        val drawing = this@SkinDrawing
        when (node) {
            is Space -> div { flexWeight(node.weight) }
            is Place -> slots[node.slot]?.let { slot(it, ground) { place(it, node.weight, inRow) } }
            is Box -> div {
                take(if (isRoot) 1f else node.weight)
                if (node.direction == Direction.Row) row() else col()
                node.gap?.let { gap(drawing.px(it)) }
                pad(node.pad)
                val look = node.style?.let(skin::look)
                if (look != null) dress(look)
                for (child in node.children) part(child, node.direction == Direction.Row, false, look?.fill ?: ground)
            }
            is Grid -> div {
                take(if (isRoot) 1f else node.weight)
                grid(); gridCols(node.columns); gridRows(node.rows)
                node.gap?.let { gap(drawing.px(it)) }
                pad(node.pad)
                for (at in node.places()) slots[at.slot]?.let { slot ->
                    slot(slot, ground) { minW(0.px); minH(0.px); colStart(at.column); rowStart(at.row); colSpan(at.columns); rowSpan(at.rows) }
                }
            }
        }
    }

    // Outside of a grid: by its weight, or as large as what it holds.
    private fun Div.place(slot: Slot, weight: Float?, inRow: Boolean) {
        take(weight)
        when (slot) {
            is AreaSlot -> {
                if (inRow) minH((slot.room.height * scale).px) else if (weight == null) h((slot.room.height * scale).px)
                if (inRow && weight == null) w((slot.room.width * scale).px)
            }
            is ActionSlot -> {
                if (inRow || weight == null) minH((BUTTON * scale).px)
                if (weight == null) minW((BUTTON * scale).px)
            }
            is ValueSlot -> {}
        }
    }

    private fun Div.dress(look: SlotLook) {
        look.fill?.let { bg(it) }
        if (look.radius > 0f) corners((look.radius * scale).px, look.corners)
        look.border?.let { border((1.5f * scale).px, it) }
    }

    private fun Div.slot(slot: Slot, ground: Color, place: Div.() -> Unit) = div {
        val look = skin.look(slot).let { if (standsIn) it.on(ground, skin.theme.palette.text) else it }
        val binding = bound?.get(slot.id)
        if (bound != null) movableId(slot.id)
        place(); dress(look)
        textColor(look.text); look.font?.let { fontFamily(it) }
        when (slot) {
            is ValueSlot -> value(slot, look, binding, look.fill ?: ground)
            is ActionSlot -> button(slot, look, binding)
            is AreaSlot -> {
                col(); overflowHidden(); textSize((look.size * scale).px)
                if (bound != null) binding?.content?.invoke(this, look)
                else if (slot.sample.isNotEmpty()) {
                    justifyEnd()
                    text(slot.sample) { when (look.align) { SkinAlign.Start -> {}; SkinAlign.Center -> textCenter(); SkinAlign.End -> textEnd() }; weight(look.weight); maxLines(1) }
                }
            }
        }
        binding?.action?.let { action -> onClick { action() } }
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
        if (bound != null) { role(Role.Text); label("${slot.label}: $says") }
        text(says) {
            size(((if (wrong) min(look.size, WRONG) else look.size) * scale).px); weight(look.weight)
            color(if (wrong && contrast(danger, ground) >= LARGE_TEXT) danger else look.text); maxLines(1); ellipsis()
        }
    }

    private fun Div.button(slot: ActionSlot, look: SlotLook, binding: Binding?) {
        row(); center()
        val palette = skin.theme.palette
        val isOn = binding?.isOn?.invoke()
        val color = if (isOn == true && look.fill == null) palette.accent else look.text
        if (bound != null) {
            // A click leaves the focus where it is: in a field, or on the screen that takes keys.
            role(Role.Button); label(slot.label); cursorPointer(); focusable(); keepFocus()
            if (isOn != null) checked(isOn)
            if (look.fill != null) active { opacity(0.6f) } else { hover { bg(palette.surfaceHover) }; active { bg(palette.surfacePressed) } }
            focusVisible { shadow(palette.focusRing, blur = 0.px, spread = 2.px) }
        }
        if (isOn == true && look.fill != null) border((2 * scale).px, palette.accent)
        val icon = skin.skin.icon(slot)
        if (icon != null) icon(icon) { size((look.size * scale).px); flexNone(); stroke(1.8f); color(color) }
        else text(binding?.sign?.invoke() ?: slot.sign) { size((look.size * scale).px); weight(look.weight); color(color); maxLines(1) }
    }

    private companion object {
        /** A button that is given no room takes this much. */
        const val BUTTON = 48f
        const val WRONG = 20f
    }
}
