package dev.kpui.examples.keyboard

import dev.kpui.*

/**
 * The keyboard's settings (W10): how tall its keys are, with the keys shown at that height, and
 * the words it learned on this phone, each to forget or all at once. Opened by a long press on
 * the keyboard's globe, from kpui Settings and from Android's list of keyboards; [onClose] is
 * the header's way back.
 */
class KeyboardSettingsView(
    private val model: KeyboardModel,
    private val themes: Themes = keyboardThemes(),
    private val onClose: () -> Unit = {},
) : View() {
    private var askingToForget by state(false)

    override fun render(): Element = surface(themes) {
        val palette = theme.palette
        col(); bg(palette.window)
        div {
            row(); itemsCenter(); h(60.px); px(8.px); gap(4.px); flexNone()
            div {
                id("keyboard-settings-back"); w(48.px); h(48.px); row(); center(); roundedFull(); cursorPointer()
                label("Back")
                active { bg(palette.surfacePressed) }
                onClick { onClose() }
                icon(SettingsIcons.Back) { size(22.px); stroke(2f) }
            }
            text("Keyboard") { flex1(); size(22.px); weight(FontWeight.Medium) }
        }
        div {
            id("keyboard-settings"); col(); flex1(); minH(0.px); overflowYScroll(); pb(24.px)
            heading("Height of the keys")
            div {
                col(); gap(12.px); mx(16.px); px(16.px); py(14.px); flexNone(); drop(20f); bg(palette.surface)
                div {
                    row(); itemsCenter(); gap(12.px)
                    text("Lower") { size(13.px); color(palette.textMuted) }
                    slider(model.rowHeight, MIN_ROW..MAX_ROW, step = 2f, style = { id("keyboard-height"); flex1() }) {
                        model.rowHeight = it
                    }
                    text("Taller") { size(13.px); color(palette.textMuted) }
                }
                preview(palette)
            }
            heading("Learned words")
            learned(palette)
        }
        // Asked first, as every app asks before it deletes, so that a stray tap loses nothing.
        dialog(askingToForget, onClose = { askingToForget = false }, title = "Forget everything learned?") {
            text("The keyboard offers only its own word lists again, and no next words until you type more.") {
                color(theme.palette.textMuted)
            }
            div {
                row(); gap(8.px); justifyEnd()
                button("Cancel") { id("confirm-cancel"); onClick { askingToForget = false } }
                button("Forget", ButtonVariant.Danger) {
                    id("confirm-delete")
                    onClick {
                        askingToForget = false
                        model.forgetAll()
                    }
                }
            }
        }
    }

    /** The letters as the keyboard shows them, at the height chosen, so the change is seen at once. */
    private fun ParentElement.preview(palette: Palette) = div {
        id("keyboard-preview"); col(); gap(6.px); p(4.px); drop(12f); bg(palette.window)
        label("Preview of the keys")
        for (row in keyRows(Layer.Letters, model.language, KeyboardField()).drop(1)) div {
            row(); gap(6.px)
            for (key in row) div {
                h(model.rowHeight.px); flex1(); grow(key.width); col(); center()
                drop(if (key.kind == KeyKind.Action) palette.accent else if (key.kind == KeyKind.Char || key.kind == KeyKind.Space) palette.surface else palette.surfaceHover, 8f)
                val ink = if (key.kind == KeyKind.Action) palette.onAccent else palette.text
                // The same drawn icons as the keyboard: not every font has ⌫, and 🌐 comes in colour.
                val glyph = when (key.kind) {
                    KeyKind.Shift -> KeyboardView.SHIFT
                    KeyKind.Backspace -> KeyboardView.BACKSPACE
                    KeyKind.Language -> KeyboardView.GLOBE
                    else -> null
                }
                if (glyph != null) icon(glyph) { size(18.px); color(ink); stroke(1.7f) }
                else {
                    val shown = when (key.kind) {
                        KeyKind.Char -> key.text
                        KeyKind.Space -> model.language.label
                        KeyKind.Action -> "⏎"
                        else -> key.label
                    }
                    text(shown) { size(if (shown.length == 1) 18.px else 13.px); color(ink) }
                }
            }
        }
    }

    /** The words the keyboard learned, each with a way to forget it, and one to forget all. */
    private fun ParentElement.learned(palette: Palette) {
        val words = model.learnedWords
        val pairs = model.learnedPairs
        text(
            "Words the keyboard did not know and you typed, and which word you typed after which. " +
                "They stay on this phone; fields that ask for privacy teach nothing.",
        ) { mx(24.px); mb(8.px); size(13.px); color(palette.textMuted) }
        if (words.isEmpty() && pairs == 0) {
            text("Nothing learned yet.") { mx(24.px); size(15.px) }
            return
        }
        div {
            col(); gap(1.px); mx(16.px); flexNone(); overflowHidden(); drop(20f)
            for (word in words) div {
                id("learned-$word"); row(); itemsCenter(); h(52.px); pl(16.px); pr(4.px); bg(palette.surface)
                text(word) { flex1(); size(16.px) }
                div {
                    id("forget-$word"); w(44.px); h(44.px); row(); center(); roundedFull(); cursorPointer()
                    label("Forget $word"); role(Role.Button)
                    active { bg(palette.surfacePressed) }
                    onClick { model.forget(word) }
                    icon(SettingsIcons.Close) { size(18.px); stroke(1.8f); color(palette.textMuted) }
                }
            }
        }
        div {
            row(); itemsCenter(); gap(12.px); mx(24.px); mt(12.px)
            text(listOfNotNull(counted(words.size, "word"), counted(pairs, "pair").takeIf { pairs > 0 }).joinToString(" · ")) {
                flex1(); size(13.px); color(palette.textMuted)
            }
            button("Forget all", ButtonVariant.Danger) {
                id("forget-all")
                onClick {
                    askingToForget = true
                }
            }
        }
    }

    private fun ParentElement.heading(title: String) = text(title) {
        px(24.px); pt(20.px); pb(8.px); size(13.px); weight(FontWeight.Medium); color(theme.palette.textMuted)
    }

    private companion object {
        const val MIN_ROW = 40f
        const val MAX_ROW = 64f
    }
}
