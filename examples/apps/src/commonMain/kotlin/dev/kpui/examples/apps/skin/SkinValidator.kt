package dev.kpui.examples.apps.skin

import kotlin.math.roundToInt

/**
 * What came of a manifest: the [skin] with every faulty part left to the app's own look, or
 * `null` when nothing of it can be used, and the [issues] that led there.
 */
class SkinCheck(
    val skin: Skin?,
    val issues: List<SkinIssue>,
    /** Whether there is no skin because it was made for a newer version of the app. */
    val needsUpdate: Boolean = false,
    /**
     * The skin as it is written: without what could not be read, but with colours nobody can read and keys
     * too small to hit. For its designer to look at while working on it, never to be used.
     */
    val written: Skin? = null,
) {
    val errors: List<SkinIssue> get() = issues.filter { it.isError }

    /** Whether it is as its designer meant it. Only such a skin may be offered to others. */
    val isClean: Boolean get() = skin != null && errors.isEmpty()
}

/**
 * Checks skins against the [contract] of an app. It measures what the view draws, with the same
 * functions ([themeOf], [look]): every text on its ground, every key on the smallest phone.
 *
 * What falls back, and how far:
 * - a manifest that is no JSON, of another app or of a newer contract: all of it, no skin;
 * - a value of the wrong type or out of its range: that value;
 * - a text that cannot be read: all colours, since a mix of two palettes is nobody's design;
 * - a slot missing, unknown or in pieces, or keys too small to hit: the arrangement.
 *
 * What is left is measured again, so a skin that comes out of here can always be used.
 */
class SkinValidator(private val contract: SkinContract) {
    /** Reads and checks a manifest. Never throws, whatever [text] is. */
    fun check(text: String): SkinCheck {
        val issues = ArrayList<SkinIssue>()
        val manifest = SkinManifest(contract, issues)
        val read = manifest.read(text) ?: return SkinCheck(null, issues, manifest.needsUpdate)
        return SkinCheck(settle(read, issues), issues, written = read)
    }

    /** Checks a skin that is there already; the app's own ones in a test. */
    fun check(skin: Skin): SkinCheck {
        val issues = ArrayList<SkinIssue>()
        return SkinCheck(settle(skin, issues), issues)
    }

    private fun settle(skin: Skin, issues: MutableList<SkinIssue>): Skin? {
        var left = skin
        // Each round takes at least one part away, and there are four that can go.
        repeat(5) {
            val found = readable(left) + usable(left)
            if (found.isEmpty()) return left
            issues.addAll(found)
            for (part in found.mapTo(LinkedHashSet()) { it.part }) left = left.without(part)
        }
        return null
    }

    private fun Skin.without(part: SkinPart): Skin = when (part) {
        SkinPart.Colors -> copy(light = emptyMap(), dark = emptyMap(), roles = roles.mapValues { it.value.copy(fill = null, text = null) })
        SkinPart.Type -> copy(font = null, roles = roles.mapValues { it.value.copy(size = null, weight = null) })
        SkinPart.Layout -> copy(layout = null, gap = null)
        SkinPart.Shape -> copy(corners = null, radius = null, gap = null, roles = roles.mapValues { it.value.copy(radius = null, corners = null) })
        SkinPart.Icons -> copy(icons = emptyMap())
        SkinPart.Whole -> this
    }

    /** Every text the app writes, on what it writes it on, in both modes. */
    private fun readable(skin: Skin): List<SkinIssue> {
        val issues = LinkedHashSet<SkinIssue>()
        for (dark in listOf(false, true)) {
            val theme = contract.themeOf(skin, dark)
            // Of a skin with one set of colours, the one it has: it holds in the other mode too.
            val mode = if (if (dark) skin.dark.isEmpty() && skin.light.isNotEmpty() else skin.light.isNotEmpty() || skin.dark.isEmpty()) "light" else "dark"
            fun measure(name: String, text: dev.kpui.Color, ground: dev.kpui.Color, least: Float) {
                val got = contrast(text, ground)
                if (got < least) issues.add(SkinIssue(SkinPart.Colors, "colors.$mode", "$name in ${if (dark) "dark" else "light"} mode: contrast ${short(got)}, at least ${short(least)} is needed"))
            }
            for (pair in contract.pairs) measure(pair.name, pair.text.of(theme.palette), pair.ground.of(theme.palette), pair.least)
            for (role in contract.roles) {
                val look = skin.look(role, theme)
                measure("the text of ${role.id}", look.text, look.fill, role.leastContrast(look.size))
            }
        }
        return issues.toList()
    }

    /** Every slot on the smallest phone: large enough for a finger and for its own sign. */
    private fun usable(skin: Skin): List<SkinIssue> {
        val layout = skin.layout ?: contract.layout
        val gap = skin.gap ?: contract.gap
        val (width, height) = contract.room(layout.share)
        val cellWidth = (width - gap * (layout.columns - 1)) / layout.columns
        val cellHeight = (height - gap * (layout.rows - 1)) / layout.rows
        val issues = ArrayList<SkinIssue>()
        if (cellWidth < TOUCH || cellHeight < TOUCH) {
            issues.add(SkinIssue(SkinPart.Layout, "layout.grid", "keys of ${cellWidth.roundToInt()} × ${cellHeight.roundToInt()} on a small phone, at least ${TOUCH.toInt()} × ${TOUCH.toInt()} is needed"))
            return issues
        }
        val light = contract.themeOf(skin, false)
        for (at in layout.grid) {
            val slot = contract.slot(at.slot) ?: continue
            val look = skin.look(contract.role(slot.role), light)
            // A sign is about 0.6 of its size wide in the widest of the families, 1.2 high.
            val fits = slot.sign.length * look.size * 0.6f <= cellWidth * at.columns + gap * (at.columns - 1) &&
                look.size * 1.2f <= cellHeight * at.rows + gap * (at.rows - 1)
            if (fits) continue
            // With the app's own size it is the key that is too small, not the sign too large.
            val message = "\"${slot.sign}\" does not fit on its key on a small phone"
            issues.add(
                if (skin.roles[slot.role]?.size != null) SkinIssue(SkinPart.Type, "roles.${slot.role}.size", message)
                else SkinIssue(SkinPart.Layout, "layout.grid", message),
            )
        }
        // Once per role: ten digits that do not fit are one mistake.
        return issues.distinctBy { it.path }
    }

    private fun short(value: Float): String = ((value * 10).toInt() / 10f).toString()

    companion object {
        /** The least width and height of what a finger hits (docs/LOOK.md). */
        const val TOUCH = 44f

        /** The most characters a manifest may have. */
        const val MOST_LENGTH = 64 * 1024
    }
}
