package dev.kpui.skin

import dev.kpui.*

/**
 * One thing an app shows and a skin may place, by its [id], `keypad.equals`. What it does and says
 * belongs to the app and is in no manifest: a skin that could write "+" on the minus key would
 * change what the app does.
 */
sealed class Slot(
    val id: String,
    /** The style it has: what a manifest writes under `styles`. */
    val role: String,
    /**
     * What a screen reader says, in every skin, and what this is called where a skin is made. In an
     * [AreaSlot] the screen reader reads what the app draws there instead.
     */
    val label: String,
    /** Whether every arrangement of a screen it is on needs it. */
    val isRequired: Boolean,
    /**
     * Whether it gives up its room while there is nothing to show: the second call that is seldom
     * there. Any other slot keeps its place empty, so that nothing around it moves.
     */
    val collapses: Boolean = false,
) {
    override fun toString(): String = id
}

/** A line of text the app gives: the result of a calculation, the name of a caller. */
class ValueSlot internal constructor(
    id: String, role: String, label: String, isRequired: Boolean, collapses: Boolean,
    /** Text of a usual length, for the skin's picture and to measure with. */
    val sample: String,
    /** Whether it counts, as the length of a call does: its digits are all as wide then. */
    val isCounting: Boolean,
    /** Whether it is the title of its page, which a screen reader can go to. */
    val isHeading: Boolean,
) : Slot(id, role, label, isRequired, collapses)

/** A button with one action. */
open class ActionSlot internal constructor(
    id: String, role: String, label: String, isRequired: Boolean, collapses: Boolean,
    /** What is written on it, where it has no [icon]. */
    val sign: String,
    /** SVG path data on a grid of 24 × 24; a skin may draw it anew. */
    val icon: String?,
    /** Colours that mean something and that no skin changes: an answer key is green. */
    val fixed: FixedColors?,
    /** The id of a slot it must not be hit instead of: at least [SkinValidator.APART] pixels are between them. */
    val apartFrom: String?,
    /** What it has besides its sign, if anything. */
    val word: SlotWord?,
    /** Whether its icons are filled shapes and not lines. */
    val isFilled: Boolean,
    /** Other icons it has at times, by a name ([Bindings.looksLike]). A skin calls them `id.name`. */
    val icons: Map<String, String>,
    /**
     * The id of a slot whose place it takes while it is there: two calls are joined where one more
     * is added otherwise. No arrangement names it, so none can forget it.
     */
    val insteadOf: String?,
) : Slot(id, role, label, isRequired, collapses)

/** A button that is on or off. */
class ToggleSlot internal constructor(
    id: String, role: String, label: String, isRequired: Boolean, collapses: Boolean, sign: String, icon: String?,
    word: SlotWord?, isFilled: Boolean, icons: Map<String, String>, insteadOf: String?,
) : ActionSlot(id, role, label, isRequired, collapses, sign, icon, null, null, word, isFilled, icons, insteadOf)

/**
 * The second thing on a button: its name under the icon, the letters on a dial pad's digit. Where it goes is
 * the skin's to say ([WordPlace]).
 */
class SlotWord(
    val text: String,
    /** The style it has. */
    val role: String,
    /** A sign instead of the [text]. */
    val icon: String? = null,
    /** How many lines it may take: on one of six buttons beside each other a long word goes on below. */
    val lines: Int = 1,
)

/** A part that the app draws itself, in the look it is given: a history, a camera's picture. */
class AreaSlot internal constructor(
    id: String, role: String, label: String, isRequired: Boolean, collapses: Boolean,
    /** The least room its content needs, and what it gets where a skin gives it no `weight`. */
    val room: Size,
    /** The least height on a window higher than wide, where its content is ordered in another way than on its side. */
    val upright: Float,
    /** What stands for the content in a skin's picture. */
    val sample: String,
    /** Whether what is drawn ends at its box. A light around a picture goes beyond it. */
    val isClipped: Boolean,
    /**
     * Slots it stands for: many keys that take turns in one row. An arrangement has either this part or
     * each of them, in places of its own.
     */
    val covers: List<Slot>,
    /**
     * The roles of what the app draws in it, each with the one whose fill is behind it: the words on a card
     * with the card's. Without one (`null`) it stands on the ground of this part itself.
     */
    val inside: Map<String, String?>,
    /** How many columns a skin may order its content in ([SlotLook.columns]). */
    val mostColumns: Int,
    /** Draws what stands for the content in a skin's picture, where the [sample] says too little. */
    val preview: (Div.(look: SlotLook, scale: Float) -> Unit)?,
) : Slot(id, role, label, isRequired, collapses)

/** See [ActionSlot.fixed]. */
class FixedColors(val fill: Color, val text: Color)

/** A screen of the app that skins may arrange, and the [slots] there are for it. */
class SkinScreen internal constructor(
    val contract: SkinContract,
    val id: String,
    val slots: List<Slot>,
    /** How much of the height the app keeps for itself, for a bar at the foot. */
    val kept: Float,
    /** Those of its slots that an arrangement may leave out here: keys that do nothing on this screen. */
    val optional: Set<Slot>,
    /** Whether it is only ever seen on a window wider than high. Its usual arrangement is for that one then. */
    val isWide: Boolean,
    /**
     * Whether its content scrolls, so that its usual arrangement holds on a window of any shape: a list, a
     * page that is written on.
     */
    val isFlowing: Boolean,
    /**
     * What is still needed of it while the keyboard leaves it next to no height ([SizeRule.Low]), if it is typed on:
     * the field and what it finds.
     */
    val typed: Set<Slot>,
    /**
     * The role of what this screen lies on, where that is a picture the app does not know: the user's wallpaper. Without
     * a fill the picture shows, and the colours of a skin follow it ([WallpaperColor]).
     */
    val behind: String?,
) {
    /** What stands where [slot] has its place at times. */
    internal fun insteadOf(slot: Slot): List<Slot> = slots.filter { (it as? ActionSlot)?.insteadOf == slot.id }

    /** Whether an arrangement for this [size] has to have [slot]. Above an open keyboard that is only what is typed with. */
    internal fun needs(slot: Slot, size: SizeRule?): Boolean = if (size == SizeRule.Low) slot in typed else slot.isRequired && slot !in optional
}

/**
 * What an [app] promises its skins: its slots, by names that stay. An app writes its own as an
 * object, and that is all it has to do with skins besides saying what each slot does
 * ([SkinScreen.bind]):
 *
 * ```
 * object CalculatorContract : SkinContract("calculator", version = 1, DEFAULT) {
 *     val result = value("display.result", role = "result", label = "Result")
 *     val equals = action("keypad.equals", role = "equals", sign = "=", label = "Equals")
 *     val basic = screen("basic", slots)
 * }
 * ```
 *
 * [default] is the manifest of the app's own look. It names every role and arranges every screen;
 * whatever a skin leaves out, and whatever is wrong in one, comes from there.
 *
 * Raise [version] with every slot or role that is added or taken away. An older skin still goes: an
 * arrangement that lacks a new slot falls back, its colours stay.
 */
abstract class SkinContract(val app: String, val version: Int, private val default: String) {
    private val all = LinkedHashMap<String, Slot>()
    private val allScreens = LinkedHashMap<String, SkinScreen>()

    /** Every slot there is so far, in the order they were written. */
    val slots: List<Slot> get() = all.values.toList()

    /** The screens skins may arrange. */
    val screens: List<SkinScreen> get() = allScreens.values.toList()

    /** Whether it has a screen that lies on the wallpaper. */
    internal val isOnWallpaper: Boolean get() = allScreens.values.any { it.behind != null }

    /** What stands for the wallpaper in a skin's picture. */
    open val wallpaper: LinearGradient? get() = null

    /** The names of the styles slots have. */
    val roles: Set<String> get() = all.values.flatMapTo(LinkedHashSet()) { listOfNotNull(it.role, (it as? ActionSlot)?.word?.role) + (it as? AreaSlot)?.inside?.keys.orEmpty() } + allScreens.values.mapNotNull { it.behind } + ownRoles

    /** Roles of what the app draws itself outside of any slot, which a skin restyles as well. */
    protected open val ownRoles: List<String> get() = emptyList()

    /**
     * The app's themes as they were designed. A skin is measured and drawn on these, without what
     * the user may have picked for all apps: only so is what was checked also what is seen.
     */
    open val light: Theme = Theme.light()
    open val dark: Theme = Theme.dark()

    /** The slot with this [id], if there is one. */
    fun slot(id: String): Slot? = all[id]

    /** The screen with this [id], if there is one. */
    fun screen(id: String): SkinScreen? = allScreens[id]

    /** The app's own look. Fails when its manifest has the slightest fault: a test should ask for it. */
    val defaultSkin: ResolvedSkin by lazy {
        val issues = ArrayList<SkinIssue>()
        val manifest = SkinReader(this, null, issues).read(default)
        check(manifest != null && issues.isEmpty()) { "The own look of \"$app\": ${issues.joinToString("\n")}" }
        for (role in roles) check(role in manifest.styles) { "The own look of \"$app\" has no style \"$role\"" }
        for (screen in allScreens.keys) check(screen in manifest.screens) { "The own look of \"$app\" has no arrangement of \"$screen\"" }
        ResolvedSkin(this, manifest)
    }

    /** A line of text the app gives, see [ValueSlot] and [Slot.collapses]. */
    protected fun value(
        id: String, role: String, label: String, sample: String = "0", required: Boolean = true, collapses: Boolean = false, counting: Boolean = false, heading: Boolean = false,
    ): ValueSlot = slot(ValueSlot(id, role, label, required, collapses, sample, counting, heading))

    /** A button, with a [sign] or an [icon] on it; see [ActionSlot] for the rest. */
    protected fun action(
        id: String, role: String, label: String, sign: String = "", icon: String? = null,
        required: Boolean = true, fixed: FixedColors? = null, apartFrom: String? = null,
        word: SlotWord? = null, filled: Boolean = false, icons: Map<String, String> = emptyMap(), insteadOf: String? = null,
        collapses: Boolean = false,
    ): ActionSlot = slot(ActionSlot(id, role, label, required, collapses, sign, icon, fixed, apartFrom, word, filled, icons, insteadOf))

    /** A button that is on or off. */
    protected fun toggle(
        id: String, role: String, label: String, sign: String = "", icon: String? = null, required: Boolean = true,
        word: SlotWord? = null, filled: Boolean = false, icons: Map<String, String> = emptyMap(), insteadOf: String? = null,
        collapses: Boolean = false,
    ): ToggleSlot = slot(ToggleSlot(id, role, label, required, collapses, sign, icon, word, filled, icons, insteadOf))

    /** A part the app draws itself, see [AreaSlot] and [Slot.collapses]. */
    protected fun area(
        id: String, role: String, label: String, room: Size, sample: String = "", required: Boolean = true, collapses: Boolean = false, clipped: Boolean = true,
        covers: List<Slot> = emptyList(), inside: Map<String, String?> = emptyMap(), mostColumns: Int = 1, upright: Float = room.height,
        preview: (Div.(look: SlotLook, scale: Float) -> Unit)? = null,
    ): AreaSlot = slot(AreaSlot(id, role, label, required, collapses, room, upright, sample, clipped, covers, inside, mostColumns, preview))

    /** A screen made of [slots]; a slot may be on several. See [SkinScreen] for the rest. */
    protected fun screen(
        id: String, slots: List<Slot>, kept: Float = 0f, optional: Collection<Slot> = emptyList(), wide: Boolean = false,
        flowing: Boolean = false, typed: Collection<Slot> = emptyList(), behind: String? = null,
    ): SkinScreen = SkinScreen(this, id, slots, kept, optional.toSet(), wide, flowing, typed.toSet(), behind).also {
        require(allScreens.put(id, it) == null) { "The screen \"$id\" is there twice" }
    }

    private fun <S : Slot> slot(slot: S): S {
        require(all.put(slot.id, slot) == null) { "The slot \"${slot.id}\" is there twice" }
        return slot
    }
}
