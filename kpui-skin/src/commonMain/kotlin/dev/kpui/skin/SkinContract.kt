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
) {
    override fun toString(): String = id
}

/** A line of text the app gives: the result of a calculation, the name of a caller. */
class ValueSlot internal constructor(
    id: String, role: String, label: String, isRequired: Boolean,
    /** Text of a usual length, for the skin's picture and to measure with. */
    val sample: String,
) : Slot(id, role, label, isRequired)

/** A button with one action. */
open class ActionSlot internal constructor(
    id: String, role: String, label: String, isRequired: Boolean,
    /** What is written on it, where it has no [icon]. */
    val sign: String,
    /** SVG path data on a grid of 24 × 24; a skin may draw it anew. */
    val icon: String?,
    /** Colours that mean something and that no skin changes: an answer key is green. */
    val fixed: FixedColors?,
    /** The id of a slot it must not be hit instead of: at least [SkinValidator.APART] pixels are between them. */
    val apartFrom: String?,
) : Slot(id, role, label, isRequired)

/** A button that is on or off. */
class ToggleSlot internal constructor(id: String, role: String, label: String, isRequired: Boolean, sign: String, icon: String?) :
    ActionSlot(id, role, label, isRequired, sign, icon, null, null)

/** A part that the app draws itself, in the look it is given: a history, a camera's picture. */
class AreaSlot internal constructor(
    id: String, role: String, label: String, isRequired: Boolean,
    /** The least room its content needs, and what it gets where a skin gives it no `weight`. */
    val room: Size,
    /** What stands for the content in a skin's picture. */
    val sample: String,
) : Slot(id, role, label, isRequired)

/** See [ActionSlot.fixed]. */
class FixedColors(val fill: Color, val text: Color)

/** A screen of the app that skins may arrange, and the [slots] there are for it. */
class SkinScreen internal constructor(val contract: SkinContract, val id: String, val slots: List<Slot>)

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

    /** The names of the styles slots have. */
    val roles: Set<String> get() = all.values.mapTo(LinkedHashSet()) { it.role } + ownRoles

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

    /** A line of text the app gives, see [ValueSlot]. */
    protected fun value(id: String, role: String, label: String, sample: String = "0", required: Boolean = true): ValueSlot =
        slot(ValueSlot(id, role, label, required, sample))

    /** A button, with a [sign] or an [icon] on it; see [ActionSlot] for [fixed] and [apartFrom]. */
    protected fun action(
        id: String, role: String, label: String, sign: String = "", icon: String? = null,
        required: Boolean = true, fixed: FixedColors? = null, apartFrom: String? = null,
    ): ActionSlot = slot(ActionSlot(id, role, label, required, sign, icon, fixed, apartFrom))

    /** A button that is on or off. */
    protected fun toggle(id: String, role: String, label: String, sign: String = "", icon: String? = null, required: Boolean = true): ToggleSlot =
        slot(ToggleSlot(id, role, label, required, sign, icon))

    /** A part the app draws itself, see [AreaSlot]. */
    protected fun area(id: String, role: String, label: String, room: Size, sample: String = "", required: Boolean = true): AreaSlot =
        slot(AreaSlot(id, role, label, required, room, sample))

    /** A screen made of [slots]. */
    protected fun screen(id: String, slots: List<Slot>): SkinScreen = SkinScreen(this, id, slots).also {
        require(allScreens.put(id, it) == null) { "The screen \"$id\" is there twice" }
    }

    private fun <S : Slot> slot(slot: S): S {
        require(all.put(slot.id, slot) == null) { "The slot \"${slot.id}\" is there twice" }
        return slot
    }
}
