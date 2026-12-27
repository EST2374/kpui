package dev.kpui.examples.keyboard

import dev.kpui.*
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * The keyboard's settings (W10): its language, the shape, the colour and the height of its keys,
 * with the keys shown as they will be, what it does by itself while typing (corrections, the point two spaces make, the row
 * of digits, the keys' tick), and the words it learned on this phone, each to forget or all at
 * once. Opened by the key among the keyboard's last signs, from kpui Settings and from Android's
 * list of keyboards; [onTick] plays the strength of the keys' tick just chosen, [onSound] a key's sound, [onClose] is the
 * header's way back.
 */
class KeyboardSettingsView(
    private val model: KeyboardModel,
    private val themes: Themes = keyboardThemes(look = model.look),
    private val onTick: (KeyTick) -> Unit = {},
    private val onSound: () -> Unit = {},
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
            heading("Language")
            div {
                col(); gap(10.px); mx(16.px); px(16.px); py(14.px); flexNone(); drop(20f); bg(palette.surface)
                text("The letters, and the words offered and corrected.") { size(13.px); color(palette.textMuted) }
                segmentedButton(KeyboardLanguage.entries, model.language, label = { it.label }, style = { id("keyboard-language"); wFull() }) {
                    model.language = it
                }
            }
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
            heading("Shape and colour")
            look(palette)
            heading("Typing")
            div {
                col(); gap(1.px); mx(16.px); flexNone(); overflowHidden(); drop(20f)
                toggle("correct", "Correct words", "A space puts the word meant in place of a mistyped one.", model.autoCorrect) {
                    model.autoCorrect = it
                }
                val other = KeyboardLanguage.entries.first { it != model.language }.name
                toggle("both-languages", "$other words too", "They stay as you type them, and are offered while you write $other.", model.bothLanguages) {
                    model.bothLanguages = it
                }
                toggle("swipes", "Swipe words", "Go over a word's letters without lifting the finger.", model.swipes) {
                    model.swipes = it
                }
                toggle("slips", "Learn from my slips", "What you put right twice, a space puts right from then on.", model.learnsSlips) {
                    model.learnsSlips = it
                }
                toggle("point", "Point after two spaces", "Two spaces after a word end the sentence.", model.pointAfterSpaces) {
                    model.pointAfterSpaces = it
                }
                toggle("copied", "Offer what you copied", "Above the keys for three minutes, to paste with a tap. It is not kept.", model.offersCopied) {
                    model.offersCopied = it
                }
                toggle("emoji-words", "Offer emoji for words", "\"Pizza\" brings its slice, to write after the word with a tap.", model.offersEmoji) {
                    model.offersEmoji = it
                }
                toggle("digits", "Row of digits", "Above the letters; without it, hold a key of the first row.", model.numberRow) {
                    model.numberRow = it
                }
                div {
                    id("keyboard-tick"); col(); gap(10.px); px(16.px); py(12.px); bg(palette.surface)
                    div {
                        col(); gap(2.px)
                        text("Tick on every key") { size(16.px) }
                        text("Felt only where the phone's own touch feedback is on.") { size(13.px); color(palette.textMuted) }
                    }
                    segmentedButton(KeyTick.entries, model.keyTick, label = { it.name }, style = { wFull() }) {
                        model.keyTick = it
                        // Felt at once, to choose by.
                        if (it != KeyTick.Off) onTick(it)
                    }
                }
                toggle("sound", "Sound on every key", "Silent while the phone is.", model.keySounds) {
                    model.keySounds = it
                    // Heard at once, as the tick is felt.
                    if (it) onSound()
                }
            }
            heading("Learned words")
            learned(palette)
            if (model.learnsSlips) {
                heading("Your slips")
                slips(palette)
            }
        }
        // Asked first, as every app asks before it deletes, so that a stray tap loses nothing.
        dialog(askingToForget, onClose = { askingToForget = false }, title = "Forget everything learned?") {
            text("The keyboard offers only its own word lists again, no next words until you type more, none of your slips, and no emoji as used last.") {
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
        for (row in keyRows(Layer.Letters, model.language, KeyboardField(), numberRow = false)) div {
            row(); gap(6.px)
            for (key in row) div {
                h(model.rowHeight.px); flex1(); grow(key.width); col(); center()
                drop(if (key.kind == KeyKind.Action) palette.accent else if (key.kind == KeyKind.Char || key.kind == KeyKind.Space) palette.surface else palette.surfaceHover, 8f)
                val ink = if (key.kind == KeyKind.Action) palette.onAccent else palette.text
                // The same drawn icons as the keyboard: not every font has ⌫.
                val glyph = when (key.kind) {
                    KeyKind.Shift -> KeyboardView.SHIFT
                    KeyKind.Backspace -> KeyboardView.BACKSPACE
                    KeyKind.Action -> KeyboardView.signOf(ActionKey.Enter)
                    KeyKind.Layer -> if (key.layer == Layer.Emoji) KeyboardView.SMILEY else null
                    else -> null
                }
                if (glyph != null) icon(glyph) { size(if (key.kind == KeyKind.Action) 22.px else 18.px); color(ink); stroke(if (key.kind == KeyKind.Action) 2.6f else 1.7f) }
                else {
                    val shown = when (key.kind) {
                        KeyKind.Char -> key.text
                        KeyKind.Space -> model.language.label
                        else -> key.label
                    }
                    text(shown) { size(if (shown.length == 1) 18.px else 13.px); color(ink) }
                }
            }
        }
    }

    /** The shape and the colour of the keys: those of kpui's apps, or some of their own. */
    private fun ParentElement.look(palette: Palette) {
        val look = model.look
        div {
            col(); gap(1.px); mx(16.px); flexNone(); overflowHidden(); drop(20f)
            toggle("look-apps", "As in kpui's apps", "What is picked in kpui Settings under \"Shape and colour\".", look.asInTheApps) {
                look.follow(it)
            }
        }
        // To pick from only where a tap changes something the user asked for.
        if (look.asInTheApps) return
        div {
            gridCols(3); gap(8.px); mx(16.px); mt(8.px); flexNone()
            for (shape in KeyShape.entries) shapeTile(shape, palette)
        }
        div {
            gridCols(5); gapY(12.px); justifyItemsCenter(); mx(16.px); mt(8.px); p(16.px); flexNone(); drop(20f); bg(palette.surface)
            for ((name, color) in KeyColor.named) swatch(name, color, palette)
        }
    }

    /** One shape to pick: a key cut with it over its name. */
    private fun ParentElement.shapeTile(shape: KeyShape, palette: Palette) = div {
        val on = model.look.shape == shape
        id("shape-${shape.name}"); col(); itemsCenter(); gap(8.px); px(8.px); pt(14.px); pb(10.px)
        corners(16.px, shape.corners); bg(palette.surface); border(2.px, if (on) palette.accent else Color.Transparent)
        role(Role.RadioButton); label(shape.title); checked(on); focusable()
        cursorPointer(); active { bg(palette.surfacePressed) }
        focusVisible { shadow(palette.focusRing, blur = 0.px, spread = 2.px) }
        onClick { model.look.choose(shape) }
        div {
            w(36.px); h(44.px); row(); center(); corners(12.px, shape.corners)
            // Material's usual button is a tint, which sets it apart from the plain pill.
            val material = shape == KeyShape.Material
            bg(if (material) palette.accent.withAlpha(0.24f) else palette.accent)
            text("a") { size(18.px); color(if (material) palette.text else palette.onAccent) }
        }
        text(shape.title) { size(13.px); if (on) weight(FontWeight.Medium) else color(palette.textMuted) }
    }

    private fun ParentElement.swatch(name: String, color: KeyColor, palette: Palette) = div {
        val on = model.look.color == color
        val shown = if (theme.isDark) color.dark else color.light
        id("color-$name"); size(44.px); roundedFull(); row(); center(); cursorPointer()
        border(2.px, if (on) shown else Color.Transparent)
        role(Role.RadioButton); label(name); checked(on); focusable()
        focusVisible { shadow(palette.focusRing, blur = 0.px, spread = 2.px) }
        active { opacity(0.7f) }
        onClick { model.look.choose(color) }
        div {
            size(34.px); roundedFull(); row(); center(); bg(shown)
            if (on) icon(SettingsIcons.Check) { size(18.px); stroke(2.4f); color(if (theme.isDark) color.onDark else Color.White) }
        }
    }

    /** The words the keyboard learned, each with a way to forget it, and one to forget all. */
    private fun ParentElement.learned(palette: Palette) {
        val words = model.learnedWords
        val pairs = model.learnedPairs
        val emoji = model.recentEmojiCount
        text(
            "Words the keyboard did not know and you typed, how often you write the others, which word you typed after which or began with, and the emoji " +
                "you used last. They stay on this phone; fields that ask for privacy teach nothing.",
        ) { mx(24.px); mb(8.px); size(13.px); color(palette.textMuted) }
        val often = model.ownFrequencies
        if (words.isEmpty() && often == 0 && pairs == 0 && emoji == 0 && model.ownSlips.isEmpty() && model.thumbPlaces.letters == 0) {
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
            val kept = listOfNotNull(
                counted(words.size, "word"), counted(often, "word you use often", "words you use often").takeIf { often > 0 }, counted(pairs, "pair").takeIf { pairs > 0 }, counted(emoji, "emoji", "emoji").takeIf { emoji > 0 },
                counted(model.ownSlips.size, "slip").takeIf { model.ownSlips.isNotEmpty() },
            )
            text(kept.joinToString(" · ")) {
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

    /** The slips the user put right, each with a way to forget it, and where the thumbs land. */
    private fun ParentElement.slips(palette: Palette) {
        val slips = model.ownSlips
        text(
            "Words you typed wrong and put right, by hand or with a word above the keys. After the first time the " +
                "right one is offered, after the second a space puts it in.",
        ) { mx(24.px); mb(8.px); size(13.px); color(palette.textMuted) }
        if (slips.isEmpty()) text("No slips yet.") { mx(24.px); size(15.px) }
        else div {
            col(); gap(1.px); mx(16.px); flexNone(); overflowHidden(); drop(20f)
            for (slip in slips) div {
                id("slip-${slip.typed}"); row(); itemsCenter(); h(52.px); pl(16.px); pr(4.px); bg(palette.surface)
                text("${slip.typed} \u2192 ${slip.meant}") { flex1(); size(16.px) }
                text(if (slip.sure) "put right" else "offered") { size(13.px); color(palette.textMuted) }
                div {
                    id("forget-slip-${slip.typed}"); w(44.px); h(44.px); row(); center(); roundedFull(); cursorPointer()
                    label("Forget ${slip.typed}"); role(Role.Button)
                    active { bg(palette.surfacePressed) }
                    onClick { model.forget(slip) }
                    icon(SettingsIcons.Close) { size(18.px); stroke(1.8f); color(palette.textMuted) }
                }
            }
        }
        text(landing(model.thumbPlaces)) { mx(24.px); mt(12.px); size(13.px); color(palette.textMuted) }
    }

    /** Where the thumbs land, in words: "Your thumbs land 12 % of a key right of the middle ...". */
    private fun landing(thumbs: ThumbPlaces): String {
        if (thumbs.letters < ENOUGH) return "The keyboard also learns where your thumbs land on the keys, and judges slips by it."
        val right = (thumbs.right * 100).roundToInt()
        val below = (thumbs.below * 100).roundToInt()
        val beside = listOfNotNull(
            "${abs(right)} % of a key to the ${if (right > 0) "right" else "left"}".takeIf { right != 0 },
            "${abs(below)} % ${if (below > 0) "below" else "above"}".takeIf { below != 0 },
        )
        val where = if (beside.isEmpty()) "in the middle of the keys" else beside.joinToString(" and ") + " of the middle"
        return "Your thumbs land $where, as ${thumbs.letters} letters say. Slips are judged by it."
    }

    /** A row with a switch: the whole row turns it, as the phone's own settings have it. */
    private fun ParentElement.toggle(id: String, title: String, about: String, on: Boolean, change: (Boolean) -> Unit) = div {
        id("keyboard-$id"); row(); itemsCenter(); gap(12.px); minH(64.px); px(16.px); py(10.px); bg(theme.palette.surface)
        cursorPointer()
        active { bg(theme.palette.surfacePressed) }
        onClick { change(!on) }
        div {
            col(); flex1(); gap(2.px)
            text(title) { size(16.px) }
            text(about) { size(13.px); color(theme.palette.textMuted) }
        }
        switch(on, style = { id("keyboard-$id-switch"); label(title) }, onChange = change)
    }

    private fun ParentElement.heading(title: String) = text(title) {
        px(24.px); pt(20.px); pb(8.px); size(13.px); weight(FontWeight.Medium); color(theme.palette.textMuted)
    }

    private companion object {
        const val MIN_ROW = 40f
        const val MAX_ROW = 64f
        // How many letters say something about a thumb.
        const val ENOUGH = 100
    }
}
