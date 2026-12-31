package dev.kpui.examples.apps.skin

import dev.kpui.*

/**
 * What slots of one kind have in common, and what a skin restyles: "digit", "operator". The
 * colours are the app's own until a skin says otherwise, [sizes] what a skin may set.
 */
class RoleSpec(
    val id: String,
    val fill: (Palette) -> Color,
    val text: (Palette) -> Color,
    val size: Float,
    val sizes: ClosedFloatingPointRange<Float>,
    val weight: FontWeight = FontWeight.Normal,
    val radius: Float = 20f,
    /** The role on whose ground this one is written; it has none of its own then. */
    val on: RoleSpec? = null,
    /** Whether the app draws it smaller where there is little room: then it needs a small text's contrast at any size. */
    val shrinks: Boolean = false,
)

/**
 * One thing the app has to show and a skin may place: its [id] for manifests, the [role] it
 * looks like, the [sign] on it and the [label] a screen reader says. Sign and label belong to the
 * app and are in no manifest: a skin that could write "+" on the minus key would change what the
 * app does. A [required] slot must be in every layout.
 */
class SlotSpec(val id: String, val role: String, val sign: String, val label: String, val required: Boolean = true)

/** Two colours of the theme that the app writes one on the other with, and the contrast it needs. */
class ContrastPair(val name: String, val text: (Palette) -> Color, val ground: (Palette) -> Color, val least: Float = SMALL_TEXT)

/** WCAG AA for text, and for text from 24 px on. */
const val SMALL_TEXT = 4.5f
const val LARGE_TEXT = 3f

/**
 * What an [app] promises its skins and asks of them. The app's code knows its slots and what they
 * do; a skin knows their names. Raise [version] when a slot is added or taken away: a layout made
 * for an older contract then lacks the new one and falls back, while its colours stay.
 */
class SkinContract(
    val app: String,
    val version: Int,
    val roles: List<RoleSpec>,
    /** The slots of the grid. */
    val slots: List<SlotSpec>,
    /** The slots whose icon a skin may draw anew. */
    val icons: List<String>,
    val pairs: List<ContrastPair>,
    /** The app's own arrangement and gap. */
    val layout: SkinLayout,
    val gap: Float,
    /** How much of the height a skin may give the grid ([SkinLayout.share]). */
    val shares: ClosedFloatingPointRange<Float>,
    /** The app's themes as designed, without what the user picked for all apps. */
    val light: Theme,
    val dark: Theme,
    /** The width and height a grid with this share has on the smallest phone the app is made for. */
    val room: (share: Float) -> Pair<Float, Float>,
) {
    private val rolesById = roles.associateBy { it.id }
    private val slotsById = slots.associateBy { it.id }

    fun role(id: String): RoleSpec = rolesById.getValue(id)

    fun slot(id: String): SlotSpec? = slotsById[id]

    /** Whether there is a role of this name. */
    fun hasRole(id: String): Boolean = id in rolesById
}
