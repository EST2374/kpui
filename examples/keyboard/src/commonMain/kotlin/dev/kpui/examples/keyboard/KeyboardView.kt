package dev.kpui.examples.keyboard

import dev.kpui.*
import kotlinx.coroutines.delay
import kotlin.math.hypot

/**
 * The keyboard's keys (W10), drawn with kpui in an input method's window (K15). Above the keys
 * is room for a key's preview and a long press's alternates, which the app below sees through:
 * only the keys are [inputMethodArea]. Each key takes its fingers with `onTouch`, so typing
 * with two thumbs works and a letter reaches the field as the finger comes down.
 *
 * While the space bar moves the caret ([KeyboardModel.caretMode]) the other keys are faded: the
 * keyboard is a touchpad then, and says so. So they are while the backspace's finger takes words
 * ([KeyboardModel.wiping]).
 *
 * A key going down changes nothing in this view: what shows of it (the cap darker, a letter's
 * preview, alternates) is a view of its own above the keys ([KeyPresses]), and the words
 * offered are another ([SuggestionStrip]). So a letter draws those two again and keeps the
 * fifty keys as they were laid out and painted, unless the shift it used up changes them.
 *
 * A key is a cell that reaches to its neighbours' cells, with the cap drawn inside it: the gaps
 * between the caps are a fifth of the keys' area, and a thumb that lands in one while typing
 * fast must still type the nearer key.
 *
 * The emoji ([Layer.Emoji]) are no keys: a grid that scrolls, in the keys' place and as tall as
 * they are, under the tabs of its parts. There a tap is a tap and a drag scrolls, as in a list.
 */
class KeyboardView(
    private val model: KeyboardModel,
    private val themes: Themes = keyboardThemes(look = model.look),
) : View() {
    private val presses = KeyPresses(model)
    private val trail = SwipeTrail()
    private val suggestions = SuggestionStrip(model)

    // The keys' measures as this view rendered last, which it does whenever they change.
    private class Sizes(val cap: Float, val gap: Float, val strip: Float)

    private var sizes = Sizes(model.rowHeight, GAP, STRIP)

    // The emoji a long press was on, for its skin tones above it.
    private var tonesAt by state<Rect?>(null)

    // The window's size as it was rendered for, for the edges a finger can rest at.
    private var window = Size(Float.MAX_VALUE, Float.MAX_VALUE)

    // Not a surface: that fills the window with its colour, and the room above the keys must
    // let the app show through.
    override fun render(): Element = themed(themes) {
        val palette = theme.palette
        window = windowSize()
        val safe = SystemAppearance.safeArea
        val gap = if (model.low) LOW_GAP else GAP
        // The row above the keys: the suggestions, the code keys, the emoji's tabs.
        val strip = if (model.low) LOW_STRIP else STRIP
        val above = if (model.hasStrip || model.emojiQuery != null) strip + gap else 0f
        // What is no key: the strip, half a gap above and below all, and the system's bar.
        sizes = Sizes(model.capHeight(above + gap + safe.bottom, gap), gap, strip)
        col(); wFull(); textColor(palette.text)
        div { h(PREVIEW.px) }
        div {
            // The cells bring half a gap on every side, so the caps stand where the padding
            // and the gaps of a row of caps would put them.
            id("keys"); col(); pt((gap / 2f).px); pb((gap / 2f + safe.bottom).px)
            // Held sideways, the camera or the system's bar may be at a side.
            pl((EDGE - gap / 2f + safe.left).px); pr((EDGE - gap / 2f + safe.right).px)
            bg(palette.window)
            inputMethodArea()
            if (model.layer == Layer.Emoji) {
                emojiPanel(palette)
                return@div
            }
            if (model.emojiQuery != null) {
                // The letters search for an emoji: what was typed and what it found, where the
                // suggestions are otherwise.
                div { py((gap / 2f).px); emojiSearch(palette) }
            } else if (model.field.corrects || model.pasteRow) {
                div { h((strip + gap).px); py((gap / 2f).px); if (model.caretMode || model.wiping) opacity(FADED); child(suggestions) }
            } else if (model.field.codeKeys) {
                // In code the suggestions' place holds Esc, Tab, Ctrl, the arrows and brackets.
                div {
                    id("code-keys"); row(); px(1.px)
                    if (model.caretMode || model.wiping) opacity(FADED)
                    for (key in codeRow) key(key, palette, strip - 4f, gapX = 4f, gapY = gap + 4f)
                }
            }
            for (row in model.rows) div {
                row()
                for (key in row) key(key, palette)
            }
        }
        child(trail)
        child(presses)
        tones(palette)
    }

    /** The emoji: the tabs of their parts, the part shown as a grid that scrolls, and a row of keys. */
    private fun ParentElement.emojiPanel(palette: Palette) {
        div {
            py((sizes.gap / 2f).px)
            div {
                id("emoji-tabs"); row(); h(sizes.strip.px); itemsCenter(); role(Role.TabList)
                for (group in EmojiGroup.entries) div {
                    id("emoji-tab-${group.name.lowercase()}"); flex1(); hFull(); col(); center()
                    if (group == model.emojiGroup) drop(palette.surface, 10f)
                    text(group.sign) { size(20.px) }
                    label(group.label); role(Role.Tab)
                    onClick { model.showEmoji(group) }
                }
            }
        }
        // As tall as the letters it stands for, so that the keyboard does not jump.
        val letters = keyRows(Layer.Letters, model.language, model.field, model.numberRow && !model.low, model.low).size
        val strip = model.hasStrip
        val least = if (model.low) 2.5f else 3f
        val height = maxOf((letters - 1) * (sizes.cap + sizes.gap) - if (strip) 0f else sizes.strip + sizes.gap, least * CELL)
        val columns = if (model.low) (window.width / LOW_CELL).toInt().coerceAtLeast(COLUMNS) else COLUMNS
        val shown = model.emojiShown
        // Read here, not as a row is built: rows come into view long after this view rendered.
        val written = shown.map { model.written(it) }
        val language = model.language
        if (shown.isEmpty()) {
            div {
                id("emoji-none"); h(height.px); col(); center()
                if (model.emoji != null) text("The emoji you use show here.") { size(14.px); textColor(palette.textMuted) }
            }
        } else {
            // An id for each part, so that each starts at its top.
            uniformList((shown.size + columns - 1) / columns, CELL.px, block = {
                id("emoji-${model.emojiGroup.name.lowercase()}"); h(height.px)
            }) { line ->
                row()
                for (column in 0 until columns) {
                    val index = line * columns + column
                    if (index < shown.size) emoji(shown[index], written[index], language, palette) else div { flex1() }
                }
            }
        }
        div {
            row()
            for (key in model.rows.last()) key(key, palette)
        }
    }

    /** One emoji of the grid: a tap writes it, a long press offers its skin tones. */
    private fun ParentElement.emoji(emoji: Emoji, written: String, language: KeyboardLanguage, palette: Palette) = div {
        id("emoji-${emoji.text}"); flex1(); h(CELL.px); col(); center(); rounded(10.px)
        active { bg(palette.surfacePressed) }
        text(written) { size(28.px) }
        label(emoji.name(language)); role(Role.Button)
        onClick { model.typeEmoji(emoji) }
        if (emoji.tones) onLongPress { event ->
            tonesAt = event.bounds
            model.offerTones(emoji)
        }
    }

    /**
     * What was typed to find an emoji and what it found, in a row that scrolls sideways; the
     * emoji used last while nothing is typed.
     */
    private fun ParentElement.emojiSearch(palette: Palette) = div {
        id("emoji-search"); row(); h(sizes.strip.px); itemsCenter(); gap(4.px)
        div {
            id("emoji-search-close"); w(40.px); hFull(); row(); center(); flexNone(); rounded(10.px)
            label("Back to the emoji"); role(Role.Button)
            active { bg(palette.surfacePressed) }
            onClick { model.endEmojiSearch() }
            icon(SettingsIcons.Back) { size(20.px); stroke(2f); color(palette.text) }
        }
        val query = model.emojiQuery.orEmpty()
        div {
            id("emoji-query"); row(); itemsCenter(); flexNone(); maxW(150.px); overflowHidden()
            label("Search emoji")
            if (query.isNotEmpty()) text(query) { size(16.px) }
            // A caret, so that the row reads as the place the letters go to.
            div { w(2.px); h(20.px); mx(1.px); flexNone(); bg(palette.accent) }
            if (query.isEmpty()) text("Search emoji") { size(16.px); textColor(palette.textMuted) }
        }
        div { w(1.px); h(20.px); mx(4.px); flexNone(); bg(palette.border) }
        val found = model.emojiFound
        val language = model.language
        div {
            id("emoji-found"); row(); flex1(); minW(0.px); hFull(); itemsCenter(); overflowXScroll()
            for (emoji in found) div {
                id("found-${emoji.text}"); w(42.px); hFull(); flexNone(); col(); center(); rounded(10.px)
                active { bg(palette.surfacePressed) }
                text(model.written(emoji)) { size(26.px) }
                label(emoji.name(language)); role(Role.Button)
                onClick { model.typeEmoji(emoji) }
            }
            if (found.isEmpty() && query.isNotBlank() && model.emoji != null) {
                text("Nothing found") { size(14.px); textColor(palette.textMuted) }
            }
        }
    }

    /** The skin tones of a long-pressed emoji in a row above it; a tap elsewhere puts them away. */
    private fun ParentElement.tones(palette: Palette) {
        val offered = model.emojiTones ?: return
        val at = tonesAt ?: return
        val width = TONE * offered.choices.size
        // Beside the camera and the system's buttons, as the keys are.
        val safe = SystemAppearance.safeArea
        val least = safe.left + 4f
        val most = (windowSize().width - safe.right - width - 4f).coerceAtLeast(least)
        val left = (at.x + at.width / 2f - width / 2f).coerceIn(least, most)
        // Within the keys: the room above them belongs to the app below, touches too.
        val top = (at.y - CELL - 8f).coerceAtLeast(PREVIEW + 2f)
        div {
            id("emoji-tones-away"); absolute(); left(0.px); top(PREVIEW.px); right(0.px); bottom(0.px)
            onClick { model.dismissTones() }
        }
        div {
            id("emoji-tones"); absolute(); left(left.px); top(top.px); h((CELL + 4f).px); w(width.px); row()
            drop(palette.surface, 12f); border(1.px, palette.border)
            offered.choices.forEachIndexed { tone, choice ->
                div {
                    id("emoji-tone-$tone"); w(TONE.px); hFull(); col(); center(); rounded(10.px)
                    active { bg(palette.surfacePressed) }
                    text(choice) { size(26.px) }
                    label(if (tone == 0) "No skin tone" else "Skin tone $tone of 5"); role(Role.Button)
                    onClick { model.typeEmoji(offered.emoji, tone) }
                }
            }
        }
    }

    /**
     * A key: its cell, [gapX] wider and [gapY] taller than the cap of [height] drawn in its
     * middle. The cell takes the fingers, so no touch falls between two keys.
     */
    private fun ParentElement.key(
        key: Key, palette: Palette, height: Float = sizes.cap, gapX: Float = sizes.gap, gapY: Float = sizes.gap,
    ) = div {
        id(key.id)
        h((height + gapY).px); flex1(); grow(key.width); col()
        px((gapX / 2f).px); py((gapY / 2f).px)
        if (model.caretMode && key.kind != KeyKind.Space || model.wiping && key.kind != KeyKind.Backspace) opacity(FADED)
        // As it is while no finger is on it: a pressed key is darkened by [KeyPresses].
        val (fill, ink) = when (key.kind) {
            KeyKind.Action -> palette.accent to palette.onAccent
            KeyKind.Char, KeyKind.Space -> palette.surface to palette.text
            KeyKind.Shift -> (if (model.shift != ShiftState.Off) palette.surfacePressed else palette.surfaceHover) to palette.text
            KeyKind.Control -> if (model.control) palette.accent to palette.onAccent else palette.surfaceHover to palette.text
            else -> palette.surfaceHover to palette.text
        }
        div {
            flex1(); col(); center()
            drop(fill, 8f)
            val glyph = glyphOf(key)
            if (glyph != null) {
                // Drawn, not typed: not every font has ⌫ and ⇪.
                // The action key's stands on a strong colour, where a thin line is hard to see.
                val action = key.kind == KeyKind.Action
                icon(glyph.first) { size(if (action) 26.px else 22.px); color(ink); if (glyph.second) stroke(if (action) 2.6f else 1.7f) }
            } else {
                val shown = shownLabel(key)
                text(shown) {
                    textColor(ink)
                    size(if (key.kind == KeyKind.Char && shown.length == 1) 22.px else 15.px)
                }
            }
            if (key.kind == KeyKind.Char && key.alternates.isNotEmpty() && model.layer == Layer.Letters) {
                // The first alternate, small in the corner, as the phone's own keyboard hints them.
                div {
                    absolute(); top(2.px); right(5.px)
                    text(key.alternates.last()) { size(10.px); textColor(palette.textMuted) }
                }
            }
        }
        label(spoken(key)); role(Role.Button)
        onTouch { event ->
            when (event.phase) {
                TouchPhase.Down -> {
                    // As the key shows now: the shift a letter uses up is gone once it is typed.
                    val label = shownLabel(key)
                    val cell = event.bounds
                    val at = event.position
                    val landing = Landing(at.x - cell.x - cell.width / 2f, at.y - cell.y - cell.height / 2f, cell.width, cell.height)
                    model.down(event.pointerId, key, at.x, event.timeMillis, at.y, landing)
                    // The cap's place, for what shows on and above it.
                    val cap = Rect(cell.x + gapX / 2f, cell.y + gapY / 2f, cell.width - gapX, cell.height - gapY)
                    presses.down(event.pointerId, key, cap, label)
                    trail.down(event.pointerId, at.x, at.y)
                }
                TouchPhase.Move -> {
                    model.move(event.pointerId, event.position.x, event.position.y, window.width, window.height)
                    trail.move(event.pointerId, event.position.x, event.position.y, model.swiping == event.pointerId)
                }
                TouchPhase.Up -> {
                    // Where the finger lifts counts, as the last move before it.
                    model.move(event.pointerId, event.position.x, event.position.y, window.width, window.height)
                    // An alternate chosen goes with the finger; a key tapped shows a moment longer.
                    val chose = model.alternates?.pointer == event.pointerId
                    // A word drawn: its first letter was no key pressed.
                    val drew = model.swiping == event.pointerId
                    model.up(event.pointerId)
                    trail.up(event.pointerId)
                    if (chose || drew) presses.cancel(event.pointerId) else presses.up(event.pointerId)
                }
                TouchPhase.Cancel -> {
                    model.cancel(event.pointerId)
                    trail.up(event.pointerId)
                    presses.cancel(event.pointerId)
                }
            }
        }
        // The mouse on the desktop, and screen readers, press a key whole.
        onClick { model.tap(key, 0L) }
    }

    /** The icon of [key], with whether it is drawn as a line, or `null` for a key with a label. */
    private fun glyphOf(key: Key): Pair<String, Boolean>? = when (key.kind) {
        KeyKind.Backspace -> BACKSPACE to true
        KeyKind.Settings -> SLIDERS to true
        KeyKind.EmojiSearch -> SEARCH to true
        // The plane of "send" is filled, the others are lines.
        KeyKind.Action -> (if (model.emojiQuery != null) ActionKey.Done else model.field.action).let { signOf(it) to (it != ActionKey.Send) }
        KeyKind.Layer -> if (key.layer == Layer.Emoji) SMILEY to true else null
        // The four ways the caret goes while the bar moves it.
        KeyKind.Space -> if (model.caretMode) CARET to true else null
        KeyKind.Shift -> when (model.shift) {
            ShiftState.Off -> SHIFT to true
            ShiftState.Once -> SHIFT to false
            ShiftState.Locked -> CAPS_LOCK to false
        }
        else -> null
    }

    /** What [key] shows: letters in capitals while shift is on, the action the field asks for. */
    private fun shownLabel(key: Key): String = when (key.kind) {
        KeyKind.Char -> if (model.shift != ShiftState.Off && key.text != "ß") key.text.uppercase() else key.text
        KeyKind.Shift -> when (model.shift) {
            ShiftState.Off -> "⇧"
            ShiftState.Once -> "⬆"
            ShiftState.Locked -> "⇪"
        }
        KeyKind.Backspace -> "⌫"
        KeyKind.Space -> if (model.layer == Layer.Letters) model.language.label else ""
        KeyKind.Action -> model.field.action.label
        KeyKind.Layer -> key.label
        KeyKind.Settings -> "Settings"
        KeyKind.Edit, KeyKind.Control -> key.label
        KeyKind.EmojiSearch -> "Search"
    }

    /** What a screen reader says for [key]. */
    private fun spoken(key: Key): String = when (key.kind) {
        KeyKind.Char -> shownLabel(key)
        KeyKind.Shift -> if (model.shift == ShiftState.Locked) "Caps lock" else "Shift"
        KeyKind.Backspace -> "Delete"
        KeyKind.Space -> "Space"
        // Among the search's letters the action key ends the search.
        KeyKind.Action -> if (model.emojiQuery != null) ActionKey.Done.label else if (model.field.action == ActionKey.Enter) "Enter" else model.field.action.label
        KeyKind.Layer -> when (key.layer) {
            Layer.Letters -> "Letters"
            Layer.Emoji -> "Emoji"
            else -> "Symbols"
        }
        KeyKind.EmojiSearch -> "Search emoji"
        KeyKind.Settings -> "Keyboard settings"
        KeyKind.Edit -> when (key.edit) {
            EditKey.Tab -> "Tab"
            EditKey.Escape -> "Escape"
            EditKey.Left -> "Left"
            EditKey.Up -> "Up"
            EditKey.Down -> "Down"
            EditKey.Right -> "Right"
            null -> key.label
        }
        KeyKind.Control -> if (model.control) "Control, on" else "Control"
    }

    internal companion object {
        /** The sign of [action], drawn: a word would be in one language, and few fonts have a good ⏎. */
        fun signOf(action: ActionKey): String = when (action) {
            ActionKey.Enter -> "M20 5V13.5H5 M10 8.5L5 13.5L10 18.5"
            ActionKey.Send -> "M3 20L21 12L3 4V10.2L14 12L3 13.8Z"
            ActionKey.Search -> SEARCH
            ActionKey.Go -> "M4.5 12H19 M13 6L19 12L13 18"
            ActionKey.Next -> "M4 12H16 M10.5 6.5L16 12L10.5 17.5 M20.5 6V18"
            ActionKey.Previous -> "M20 12H8 M13.5 6.5L8 12L13.5 17.5 M3.5 6V18"
            ActionKey.Done -> "M5 12.5L9.5 17L19 7.5"
        }

        const val PREVIEW = 56f
        const val GAP = 6f
        // From the window's edge to the first cap.
        const val EDGE = 4f
        const val STRIP = 40f
        // The same on a low screen, and about how wide an emoji's cell is there.
        const val LOW_GAP = 4f
        const val LOW_STRIP = 32f
        const val LOW_CELL = 48f
        // How much of a key shows while the space bar moves the caret.
        const val FADED = 0.3f
        // How long a key shows as pressed after its finger lifted: a quick tap is seen too.
        const val LINGER_MILLIS = 70L
        // How much of the text's colour lies over a pressed cap.
        const val PRESSED = 0.1f
        // The trail of a finger that draws a word: how wide and how long it is, in logical
        // pixels, how much of the accent shows of it, and how long it takes to go.
        const val TRAIL_WIDTH = 7f
        const val TRAIL_LENGTH = 260f
        const val TRAIL_SHOWS = 0.5f
        const val TRAIL_MILLIS = 180f
        // Which suggestion each slot shows, left to right: the best in the middle.
        val SLOTS = intArrayOf(1, 0, 2)
        const val BACKSPACE = "M9 5H21V19H9L2 12Z M12 9L18 15 M18 9L12 15"
        const val CLIPBOARD = "M9 4.5H6V20.5H18V4.5H15 M9 3H15V6.5H9Z M9 11.5H15 M9 15.5H13"
        // What stands for a password, and how much of a long text is looked at to show it.
        const val HIDDEN = "\u2022\u2022\u2022\u2022\u2022\u2022\u2022\u2022"
        const val COPIED_SHOWN = 120
        const val SHIFT = "M12 3L3 12H8V20H16V12H21Z"
        const val CAPS_LOCK = "M12 2L3 11H8V16H16V11H21Z M8 18.5H16V21H8Z"
        // How tall an emoji's cell is, how many stand in a row, and how wide a skin tone is.
        const val CELL = 44f
        const val COLUMNS = 8
        const val TONE = 44f
        const val CARET = "M4 12H20 M12 4V20 M7 9L4 12L7 15 M17 9L20 12L17 15 M9 7L12 4L15 7 M9 17L12 20L15 17"
        const val SMILEY = "M12 3C7 3 3 7 3 12S7 21 12 21S21 17 21 12S17 3 12 3Z M8 14C9 16 10.5 17 12 17S15 16 16 14 M9 9V10.5 M15 9V10.5"
        const val SEARCH = "M10.5 4.5C7.2 4.5 4.5 7.2 4.5 10.5S7.2 16.5 10.5 16.5S16.5 13.8 16.5 10.5S13.8 4.5 10.5 4.5Z M15 15L20 20"
        const val SLIDERS = "M3 7H12.5 M17.5 7H21 M12.5 7a2.5 2.5 0 1 0 5 0a2.5 2.5 0 1 0-5 0 M3 17H6.5 M11.5 17H21 M6.5 17a2.5 2.5 0 1 0 5 0a2.5 2.5 0 1 0-5 0"
    }
}

/**
 * The words offered for the one being typed, the best in the middle, as phone keyboards place
 * it. Always there in a text field, so that the keys do not jump as it fills. A view of its
 * own: the words change with every letter, the keys below do not. Its height is given it: read
 * from the model here, it would make the strip draw again with every change of the keys'.
 */
private class SuggestionStrip(private val model: KeyboardModel) : View() {
    override fun render(): Element = div {
        val palette = theme.palette
        id("suggestions"); row(); hFull(); itemsCenter()
        val shown = model.suggestionsShown
        val copied = model.copied
        if (copied != null && shown.isEmpty()) {
            pasteChip(copied, palette, model)
            return@div
        }
        val emoji = model.emojiOffered
        val corrected = shown.any { it.corrects }
        for (slot in KeyboardView.SLOTS) {
            if (slot != KeyboardView.SLOTS.first()) div { w(1.px); h(20.px); bg(palette.border) }
            if (copied != null && slot == KeyboardView.SLOTS.last()) {
                // The caret is at a word, or after one: its words are of use as well.
                pasteChip(copied, palette, model)
                break
            }
            if (emoji != null && slot == KeyboardView.SLOTS.last()) {
                div {
                    id("suggestion-emoji"); flex1(); hFull(); col(); center()
                    text(model.written(emoji)) { size(24.px) }
                    label(emoji.name(model.language)); role(Role.Button)
                    onClick { model.pickEmoji(emoji) }
                }
                break
            }
            val suggestion = shown.getOrNull(slot)
            div {
                flex1(); minW(0.px); hFull(); col(); center(); px(2.px)
                if (suggestion != null) {
                    id("suggestion-$slot")
                    val word = if (suggestion.typed && corrected) "\u201C${suggestion.word}\u201D" else suggestion.word
                    val shownAs = fitted(word)
                    text(shownAs) {
                        size(sizeOf(shownAs).px); maxLines(1); ellipsis()
                        if (suggestion.corrects) semibold() else textColor(if (suggestion.typed) palette.textMuted else palette.text)
                    }
                    label(suggestion.word); role(Role.Button)
                    onClick { model.pick(suggestion) }
                }
            }
        }
    }
}

// A third of a narrow phone's strip, and the sizes a word is written in there.
private const val PLACE = 114f
private const val LARGEST = 17f
private const val SMALLEST = 11f

/** About how wide [word] is, in font sizes: near enough to choose a size by, for any font a phone has. */
private fun widthOf(word: String): Float {
    var width = 0f
    for (c in word) width += when (c) {
        'm', 'w', 'M', 'W' -> 0.88f
        'i', 'j', 'l', 'I', '\'', '.', ' ' -> 0.27f
        'f', 'r', 't' -> 0.38f
        else -> if (c.isUpperCase()) 0.7f else 0.6f
    }
    return width
}

/** How large [word] is written: smaller where it would run into the next one. */
private fun sizeOf(word: String): Float = (PLACE / widthOf(word)).coerceIn(SMALLEST, LARGEST)

/**
 * [word] as its place shows it: of one that is too long at the smallest size too, the middle goes. Words
 * that begin alike are told apart by their ends.
 */
internal fun fitted(word: String): String {
    var shown = word
    var cut = word.length / 3
    while (widthOf(shown) * SMALLEST > PLACE && cut + 4 < word.length) shown = word.take(5) + "\u2026" + word.substring(++cut)
    return shown
}

/** What was copied, in the words' place or that of the last of them: a tap writes it. A password is there, but not to be read. */
private fun ParentElement.pasteChip(copied: Copied, palette: Palette, model: KeyboardModel) {
    val hidden = copied.secret || model.field.kind == FieldKind.Password
    div {
        id("paste"); hFull(); flex1(); minW(0.px); mx((KeyboardView.GAP / 2f).px); row(); center(); gap(8.px); px(10.px)
        drop(palette.surface, 10f)
        active { bg(palette.surfacePressed) }
        icon(KeyboardView.CLIPBOARD) { size(18.px); stroke(1.8f); color(palette.accent); flexNone() }
        // One line of it, however it was laid out where it was copied.
        val line = if (hidden) KeyboardView.HIDDEN else copied.text.take(KeyboardView.COPIED_SHOWN).trim().replace(BLANKS, " ")
        text(line) { size(15.px); maxLines(1); ellipsis(); minW(0.px) }
        label(if (hidden) "Paste what you copied, a password" else "Paste $line"); role(Role.Button)
        onClick { model.paste() }
    }
}

private val BLANKS = Regex("\\s+")

/**
 * What shows of the fingers on the keys, over the whole keyboard: each pressed cap darker, a
 * letter's preview above it, and a long press's alternates. A view of its own, so that a key
 * going down and coming up draws this again and not the keys. It takes no touch.
 *
 * A key shows as pressed for [KeyboardView.LINGER_MILLIS] after its finger lifted: a quick tap
 * is down and up within a frame or two, and would show nothing at all.
 */
private class KeyPresses(private val model: KeyboardModel) : View() {
    // A finger on a key: where the key's cap is (from the touch's own event) and what it said
    // as the finger came down.
    private data class Shown(val key: Key, val cap: Rect, val label: String, val lifted: Boolean = false)

    private var shown by state(emptyMap<Int, Shown>())

    /** Finger [pointer] came down on [key], whose cap is at [cap] and says [label]. */
    fun down(pointer: Int, key: Key, cap: Rect, label: String) {
        shown = shown + (pointer to Shown(key, cap, label))
    }

    /** Finger [pointer] lifted: its key shows a moment longer. */
    fun up(pointer: Int) {
        val lifted = shown[pointer]?.copy(lifted = true) ?: return
        shown = shown + (pointer to lifted)
        launch {
            delay(KeyboardView.LINGER_MILLIS)
            // Unless the finger is down again, on this key or another.
            if (shown[pointer] === lifted) shown = shown - pointer
        }
    }

    /** Finger [pointer] shows nothing more. */
    fun cancel(pointer: Int) {
        if (pointer in shown) shown = shown - pointer
    }

    override fun render(): Element = div {
        absolute(); left(0.px); top(0.px); right(0.px); bottom(0.px)
        val palette = theme.palette
        val alternates = model.alternates
        val held = model.held
        val caret = model.caretMode
        val swiping = model.swiping
        for ((pointer, press) in shown) {
            // The finger is on its way over the letters: [SwipeTrail] shows it.
            if (pointer == swiping) continue
            // A finger the model let go of by itself (the field changed under it) shows nothing.
            if (!press.lifted && held[pointer]?.id != press.key.id) continue
            val cap = press.cap
            div {
                absolute(); left(cap.x.px); top(cap.y.px); w(cap.width.px); h(cap.height.px)
                drop(palette.text.withAlpha(KeyboardView.PRESSED), 8f)
            }
            if (alternates != null && alternates.pointer == pointer) {
                val step = Alternates.WIDTH
                val width = step * alternates.choices.size
                // The alternate a long press chooses first (the one hinted on the key) above
                // the finger; the whole row within the keyboard.
                val centre = cap.x + cap.width / 2
                val most = (windowSize().width - width - 4f).coerceAtLeast(4f)
                val left = (centre - (alternates.choices.lastIndex + 0.5f) * step).coerceIn(4f, most)
                div {
                    id("alternates")
                    absolute(); left(left.px); top((cap.y - KeyboardView.PREVIEW + 4f).px)
                    h((KeyboardView.PREVIEW - 8f).px); w(width.px); row()
                    drop(palette.surface, 12f); border(1.px, palette.border)
                    alternates.choices.forEachIndexed { i, choice ->
                        div {
                            w(step.px); hFull(); col(); center()
                            if (i == alternates.chosen) drop(palette.accent, 10f)
                            text(choice) {
                                size(if (choice.length > 1) 16.px else 22.px)
                                textColor(if (i == alternates.chosen) palette.onAccent else palette.text)
                            }
                        }
                    }
                }
            } else if (press.key.kind == KeyKind.Char && !caret) {
                div {
                    id("preview-$pointer")
                    absolute(); left((cap.x - 6f).px); top((cap.y - KeyboardView.PREVIEW).px)
                    w((cap.width + 12f).px); h((KeyboardView.PREVIEW + 4f).px)
                    drop(palette.surfacePressed, 12f); col(); center()
                    text(press.label) { size(28.px) }
                }
            }
        }
    }
}

/**
 * The trail of the finger that draws a word over the letters: the last stretch of its way, which
 * fades once it lifts. A view of its own, so that a move paints this again and not the keys.
 */
private class SwipeTrail : View() {
    private var xs = FloatArray(256)
    private var ys = FloatArray(256)
    private var count = 0
    private var pointer = NOBODY

    // Whether there is a trail to show, and when its finger lifted, by the frame that saw it first.
    private var shown = false
    private var lifted = false
    private var liftedAt = 0L

    /** Finger [pointer] came down at [x], [y]: a trail would begin there. */
    fun down(pointer: Int, x: Float, y: Float) {
        this.pointer = pointer
        count = 0
        add(x, y)
        if (shown) {
            shown = false
            notify()
        }
    }

    /** Finger [pointer] moved to [x], [y], and [draws] a word. */
    fun move(pointer: Int, x: Float, y: Float, draws: Boolean) {
        if (pointer != this.pointer) return
        add(x, y)
        if (!draws && !shown) return
        // Taken for a word while it still moves: another finger came down.
        if (!draws) return up(pointer)
        shown = true
        lifted = false
        notify()
    }

    /** Finger [pointer] lifted. */
    fun up(pointer: Int) {
        if (pointer != this.pointer) return
        this.pointer = NOBODY
        if (!shown) return
        lifted = true
        liftedAt = 0L
        notify()
    }

    private fun add(x: Float, y: Float) {
        if (count == xs.size) {
            xs = xs.copyOf(count * 2)
            ys = ys.copyOf(count * 2)
        }
        xs[count] = x
        ys[count] = y
        count++
    }

    override fun render(): Element = div {
        absolute(); left(0.px); top(0.px); right(0.px); bottom(0.px)
        if (!shown) return@div
        val color = theme.palette.accent
        canvas({ sizeFull() }) {
            var shows = 1f
            if (lifted) {
                if (liftedAt == 0L) liftedAt = frameTimeNanos
                shows = 1f - (frameTimeNanos - liftedAt) / 1_000_000f / KeyboardView.TRAIL_MILLIS
                // It is asked for again by the next finger that draws.
                if (shows <= 0f) return@canvas
                nextFrame()
            }
            var from = count - 1
            var length = 0f
            while (from > 0 && length < KeyboardView.TRAIL_LENGTH) {
                length += hypot(xs[from] - xs[from - 1], ys[from] - ys[from - 1])
                from--
            }
            if (count - from < 2) return@canvas
            // One path and not a line for each step: where two lines meet the accent would show twice.
            val way = Path().moveTo(xs[from], ys[from])
            for (i in from + 1 until count) way.lineTo(xs[i], ys[i])
            path(way, stroke = color.withAlpha(KeyboardView.TRAIL_SHOWS * shows), strokeWidth = KeyboardView.TRAIL_WIDTH * (0.5f + 0.5f * shows))
        }
    }

    private companion object {
        const val NOBODY = Int.MIN_VALUE
    }
}
