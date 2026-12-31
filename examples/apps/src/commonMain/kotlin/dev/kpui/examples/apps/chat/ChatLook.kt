package dev.kpui.examples.apps.chat

import dev.kpui.*
import dev.kpui.examples.apps.AppIcons
import dev.kpui.examples.apps.AppLook
import dev.kpui.examples.apps.AppShape
import dev.kpui.examples.apps.drop
import dev.kpui.examples.apps.kpuiThemes
import dev.kpui.examples.apps.withAppNavigation

/**
 * The messenger's light and dark theme, starting in [mode]: the suite's off-white or near-black
 * pages and its green (docs/LOOK.md), with buttons, chips, fields and menus cut as the user
 * wants them in every app ([AppLook]), which is a drop until they pick something else.
 */
fun chatThemes(mode: ThemeMode = ThemeMode.System): Themes = kpuiThemes(mode, snackbars = true) { it.withAppNavigation().withChatControls() }

/** Whether the components bring Material's colours and small corners, which stay as they are. */
private val isMaterial: Boolean get() = AppLook.shape == AppShape.Material

private fun Theme.withChatControls(): Theme = copy(
    // Everything a finger presses is as tall as it needs; a switch that is off is a grey that shows.
    metrics = metrics.copy(controlHeight = CONTROL.px),
    palette = palette.copy(track = if (isDark) rgb(0x6A6A6A) else rgb(0x8A8D88)),
    // Sizes hold for every look; what follows an `if (!isMaterial)` is the suite's own.
    styles = styles.extend {
        rule("button") {
            px(18.px); control(16f); border(0.px, Color.Transparent); textSize(15.px)
            if (!isMaterial) {
                val quiet = ChatColors.of(theme).quiet
                bg(quiet); hover { bg(quiet.towardsText()) }; active { bg(quiet.towardsText(0.12f)) }
            }
        }
        rule("button.primary") {
            if (!isMaterial) {
                val accent = theme.palette.accent
                bg(accent); hover { bg(accent.towardsText()) }; active { bg(accent.towardsText(0.16f)) }
            }
            whenDisabled { bg(ChatColors.of(theme).quiet); textColor(theme.palette.textMuted) }
        }
        rule("button.danger") {
            if (!isMaterial) {
                val danger = theme.palette.danger
                bg(danger); hover { bg(danger.towardsText()) }; active { bg(danger.towardsText(0.16f)) }
            }
        }
        rule("button.ghost") {
            bg(Color.Transparent); textColor(theme.palette.accent)
            hover { bg(theme.palette.accent.withAlpha(0.08f)) }; active { bg(theme.palette.accent.withAlpha(0.16f)) }
        }
        rule("chip") {
            h(40.px); px(16.px); textSize(14.px); medium()
            if (!isMaterial) {
                val quiet = ChatColors.of(theme).quiet
                control(14f); border(0.px, Color.Transparent)
                bg(quiet); textColor(theme.palette.text); hover { bg(quiet.towardsText()) }
            }
        }
        // The chosen one in the text's colour, not the accent: green is for what is sent and new.
        rule("chip.selected") {
            if (!isMaterial) {
                bg(theme.palette.text); textColor(theme.palette.window); hover { bg(theme.palette.text) }
            }
        }
        rule("textfield") {
            textSize(15.px)
            if (!isMaterial) { control(16f); borderColor(Color.Transparent) }
        }
        rule("searchfield.input") {
            pl(48.px); control(16f); borderColor(Color.Transparent)
            if (!isMaterial) bg(theme.palette.surface)
        }
        rule("iconbutton") {
            hover { bg(theme.palette.text.withAlpha(0.05f)) }; active { bg(theme.palette.text.withAlpha(0.10f)) }
        }
        rule("navigationitem") { hover { bg(theme.palette.text.withAlpha(0.04f)) } }
        rule("navigationitem.selected") { hover { bg(theme.palette.surface) } }
        rule("menu") {
            p(8.px); minW(200.px); shadowNone(); border(1.px, theme.palette.text.withAlpha(0.12f))
            if (!isMaterial) drop(18f)
        }
        rule("menu.item") {
            hover { bg(theme.palette.text.withAlpha(0.05f)) }; focusVisible { bg(theme.palette.text.withAlpha(0.05f)) }
            px(14.px); inside(12f); textSize(15.px)
        }
        rule("dialog") {
            p(24.px); shadowNone(); border(0.px, Color.Transparent)
            if (!isMaterial) drop(22f)
        }
        rule("switch") { w(48.px); h(28.px) }
        rule("switch.thumb") { size(24.px) }
    },
)

/**
 * The corners of what is pressed or written in: the apps' [drop], and round at both ends where
 * the user wants pills. At most half of [CONTROL], so that a field that grows to several lines
 * keeps its corners.
 */
internal fun <S : Styled> S.control(radius: Float): S =
    if (AppLook.shape.corners == CornerStyle.Pill) rounded((CONTROL / 2).px) else drop(radius)

/** The corners of what lies in a rounded box, a menu's row or a chosen emoji: never a drop in a drop. */
internal fun <S : Styled> S.inside(radius: Float): S =
    corners(radius.px, if (AppLook.shape.corners == CornerStyle.Square) CornerStyle.Square else CornerStyle.Round)

/**
 * The corners of a bubble, or of what lies in one with [inset] of it around: round by [radius],
 * and cut in the user's shape towards who wrote it. As designed that is a drop whose square
 * corner is at the top on the writer's side, on the [first] of a run only.
 */
internal fun <S : Styled> S.bubbleCorners(mine: Boolean, first: Boolean, radius: Float, inset: Float = 0f): S {
    val round = (radius - inset).px
    val sharp = maxOf(2f, theme.metrics.dropCorner.value - inset).px
    return when (AppLook.shape.corners) {
        CornerStyle.Round -> rounded(round)
        CornerStyle.Pill -> rounded((radius * 1.25f - inset).px)
        CornerStyle.Square -> rounded(3.px)
        CornerStyle.Drop -> when {
            !first -> rounded(round)
            mine -> rounded(round, sharp, round, round)
            else -> rounded(sharp, round, round, round)
        }
        // The leaf points at its writer at the top and away from them at the bottom.
        CornerStyle.Leaf -> if (mine) rounded(round, sharp, round, sharp) else rounded(sharp, round, sharp, round)
    }
}

/** A little closer to the text's colour, which is how a control answers the pointer in light and dark. */
private fun Color.towardsText(amount: Float = 0.06f): Color = mix(theme.palette.text, amount)

/** The height of what a finger presses. */
internal const val CONTROL = 48

/** The colours of the messenger that the [theme] has no name for. */
internal class ChatColors(
    /** A control that is there and not in the foreground: a chip, a second button. */
    val quiet: Color,
    /** The user's own messages. */
    val mine: Color,
    /** The message quoted in one of the user's own. */
    val mineQuote: Color,
    /** The time and the ticks on [mine], at 4.5:1 or more. */
    val mineMeta: Color,
    /** The part of a voice message on [mine] that has not played. */
    val mineWave: Color,
    /** The message quoted in one of the others'. */
    val theirsQuote: Color,
    val theirsWave: Color,
    val dark: Boolean,
) {
    /** A name in a group in its person's colour, dark or light enough to read on a bubble. */
    fun name(hue: Float): Color = hsla(hue, 0.50f, if (dark) 0.76f else 0.28f)

    companion object {
        /**
         * The colours that go with [theme]. The green of the user's own bubbles is mixed from the
         * accent, so that a messenger with another accent has bubbles to match.
         */
        fun of(theme: Theme): ChatColors {
            val palette = theme.palette
            // Material's greys carry a little of its colour, and so do the ones beside them.
            if (isMaterial) {
                return ChatColors(
                    quiet = palette.surfacePressed,
                    mine = palette.window.mix(palette.accent, if (theme.isDark) 0.28f else 0.17f),
                    mineQuote = palette.window.mix(palette.accent, if (theme.isDark) 0.40f else 0.27f),
                    mineMeta = palette.text.mix(palette.accent, 0.45f), mineWave = palette.window.mix(palette.accent, 0.55f),
                    theirsQuote = palette.surfacePressed, theirsWave = palette.borderStrong, dark = theme.isDark,
                )
            }
            return if (theme.isDark) {
                ChatColors(
                    quiet = rgb(0x2B2B2B),
                    mine = palette.window.mix(palette.accent, 0.28f), mineQuote = palette.window.mix(palette.accent, 0.40f),
                    mineMeta = Color.White.mix(palette.accent, 0.45f), mineWave = palette.window.mix(palette.accent, 0.62f),
                    theirsQuote = rgb(0x2E2E2E), theirsWave = rgb(0x6A6A6A), dark = true,
                )
            } else {
                ChatColors(
                    quiet = rgb(0xE8E8E4),
                    mine = Color.White.mix(palette.accent, 0.17f), mineQuote = Color.White.mix(palette.accent, 0.27f),
                    mineMeta = palette.text.mix(palette.accent, 0.62f), mineWave = Color.White.mix(palette.accent, 0.52f),
                    theirsQuote = rgb(0xEFEFEC), theirsWave = rgb(0xB9BCB8), dark = false,
                )
            }
        }
    }
}

/** The glyphs only the messenger uses, as outlines on a 24-unit grid like [AppIcons]. */
internal object ChatIcons {
    const val Save = "M12 4v11M7.5 10.5 12 15l4.5-4.5M5 19.5h14"
    const val File = "M6 3.5h8l4 4v13H6zM14 3.5v4h4"
    const val People = "M9 5a3.2 3.2 0 1 1 0 6.4A3.2 3.2 0 0 1 9 5zM3 19.5a6 6 0 0 1 12 0M15.5 5.3a3.2 3.2 0 0 1 0 5.8M17.5 14a6 6 0 0 1 3.5 5.5"
    const val Bell = "M6 16.5V11a6 6 0 0 1 12 0v5.5l1.5 1.5h-15zM10 20.5h4"
    const val BellOff = "M6 16.5V11a6 6 0 0 1 9.5-4.9M18 11v5.5l1.5 1.5h-11M10 20.5h4M4 4l16 16"
    const val Reply = "M9 6 4 11l5 5M4 11h9a7 7 0 0 1 7 7"
    const val NotSent = "M12 3a9 9 0 1 1 0 18 9 9 0 0 1 0-18zM12 7.5v5.5M12 16.2v.1"
    const val Forward = "M15 6l5 5-5 5M20 11h-9a7 7 0 0 0-7 7"
    const val Trash = "M5 7h14M9.5 7V4.5h5V7M7 7l.8 12.5h8.4L17 7"
    const val Key = "M15 4a5 5 0 1 1-3.6 8.5L5 19v1.5h3V18h2v-2h2l1-1.6M16 8.2v.1"
    const val Phone = "M8 3.5h8v17H8zM11 17.5h2"
    const val Computer = "M4 5h16v11H4zM9 20h6M12 16v4"
    const val Server = "M4 5h16v6H4zM4 13h16v6H4zM7.5 8v.1M7.5 16v.1"
    const val Leave = "M10 5h9v14h-9M4 12h10M10.5 8.5 14 12l-3.5 3.5"
    const val Poll = "M5 19v-7M12 19V5M19 19v-4"
    const val Up = "M6 15l6-6 6 6"
    const val Down = "M6 9l6 6 6-6"
    const val Forth = "M9 5l7 7-7 7"
    const val Import = "M12 4v10M8 10.5l4 4 4-4M5 19.5h14"
    const val Link = "M10 13.5a4.5 4.5 0 0 0 6.8.5l2.7-2.7a4.5 4.5 0 0 0-6.4-6.4L11.6 6.4M14 10.5a4.5 4.5 0 0 0-6.8-.5l-2.7 2.7a4.5 4.5 0 0 0 6.4 6.4l1.5-1.5"
}

/** A small heading over a group of rows. */
internal fun ParentElement.section(title: String) = div {
    px(20.px); pt(18.px); pb(8.px); flexNone()
    text(title) { size(14.px); weight(FontWeight.Medium); color(theme.palette.textMuted); role(Role.Heading) }
}

/** White paper in the drop shape that holds a few rows. */
internal fun ParentElement.sheetOfRows(block: Div.() -> Unit) = div {
    col(); mx(12.px); py(4.px); flexNone(); drop(18f); bg(theme.palette.surface); overflowHidden()
    block()
}

/**
 * A row of a settings page: what it is about, one line that says how things stand, and at its
 * end what [end] adds. With [onClick] the whole row takes a click.
 */
internal fun ParentElement.settingRow(
    icon: String, title: String, line: String, key: Any, danger: Boolean = false, onClick: (() -> Unit)? = null, end: Div.() -> Unit = {},
) = div {
    id(key)
    row(); itemsCenter(); gap(14.px); minH(60.px); px(16.px); py(8.px); flexNone()
    val color = if (danger) theme.palette.danger else theme.palette.text
    if (onClick != null) {
        role(Role.Button); cursorPointer(); focusable()
        hover { bg(theme.palette.text.withAlpha(0.04f)) }
        active { bg(theme.palette.text.withAlpha(0.08f)) }
        onClick { onClick() }
    }
    icon(icon) { size(22.px); stroke(1.8f); flexNone(); color(if (danger) color else theme.palette.textMuted) }
    div {
        col(); flex1(); minW(0.px); gap(2.px)
        text(title) { size(16.px); color(color); ellipsis() }
        if (line.isNotEmpty()) text(line) { size(13.px); color(theme.palette.textMuted) }
    }
    end()
}

/** The arrow at the end of a row that opens a page. */
internal fun Div.forth() = icon(ChatIcons.Forth) { size(18.px); stroke(1.8f); flexNone(); color(theme.palette.textMuted) }

/**
 * An icon button of the size a finger needs, in the text's colour as in every app's bars. A [quiet]
 * one is muted: beside the words one is writing, where grey does not read as switched off.
 */
internal fun ParentElement.tool(path: String, label: String, key: String, filled: Boolean = false, quiet: Boolean = false, action: (ClickEvent) -> Unit): Div =
    iconButton(path, label, filled = filled) {
        id(key)
        size(44.px); p(11.px); keepFocus(); textColor(if (quiet) theme.palette.textMuted else theme.palette.text)
        onClick { action(it) }
    }

/** A page that comes in from the side it lies on: a short way, and it fades. */
internal fun Div.comesIn() {
    // Motion ends at once when the system asks for none, as popups do.
    if (SystemAppearance.motion == MotionPreference.Full) animate(1f, 200, Easing.EaseOut, from = 0f) { t -> opacity(t); translate(((1f - t) * 28f).px, 0.px) }
}
