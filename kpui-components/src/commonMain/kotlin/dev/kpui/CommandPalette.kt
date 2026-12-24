package dev.kpui

// ---------------------------------------------------------------------------------------------
// Command palette
// ---------------------------------------------------------------------------------------------

/**
 * The action that apps bind to open and close their [commandPalette], e.g.
 * `Kpui.keymap.bind("primary-shift-p", ToggleCommandPalette)`, and handle where the palette
 * lives: `onAction<ToggleCommandPalette> { paletteOpen = !paletteOpen }`. The palette does not
 * list it.
 */
object ToggleCommandPalette : Action {
    override val label: String get() = "Command palette"
}

/**
 * A command palette, as editors have: a search field over the actions that the element focused
 * before it opened can handle, each with its key. Typing filters them with a fuzzy match on
 * their [Action.label] ("gtl" finds "Go to line"); Enter runs the best match, which is shown
 * marked, Down moves into
 * the list, and Enter or a click there runs that entry. The letters that matched are
 * highlighted in each label. Running one closes the palette and
 * sends the action as [MenuScope.action] does.
 *
 * ```
 * var paletteOpen by state(false)
 * var paletteQuery by state("")
 * ...
 * div {
 *     onAction<ToggleCommandPalette> { paletteOpen = !paletteOpen; paletteQuery = "" }
 *     commandPalette(paletteOpen, onClose = { paletteOpen = false }, paletteQuery, { paletteQuery = it })
 * }
 * ```
 *
 * Which actions it offers: an action is a value, and a type that elements handle does not say
 * which values to send, so the palette takes them from the keymaps ([Kpui.keymap] and the
 * window's), and from [commands] for actions that have no key. Of these it lists those that
 * a handler would take now ([Window.isActionAvailable]), each once.
 *
 * Controlled like an input: [query] is the text in the field, [onQueryChange] asks to change
 * it, [onClose] to close the palette (Escape, a press outside, a command that ran).
 *
 * On a phone (a [SizeClass.Compact] window) it fills the window above the soft keyboard, as a
 * phone's search does.
 *
 * Style rules: `palette` for the box, `palette.item` for an entry.
 */
fun commandPalette(
    open: Boolean,
    onClose: () -> Unit,
    query: String,
    onQueryChange: (String) -> Unit,
    commands: List<Action> = emptyList(),
    placeholder: String = "Type a command",
    style: Div.() -> Unit = {},
): Popover = popover(open, onClose, Placement.Top) {
    val current = theme
    val palette = current.palette
    val metrics = current.metrics
    val window = Kpui.currentWindow()
    val from = window?.focusBehindPopovers
    val matches = if (window == null) emptyList() else paletteMatches(window, from, commands, query)
    val matched = palette.accent.withAlpha(if (current.isDark) 0.38f else 0.22f)
    val run = { action: Action ->
        onClose()
        window?.dispatch(action, window.focusBehindPopovers)
        Unit
    }
    // 520 wide, or the window's width on a phone; the window keeps a margin of 8 on each side.
    val size = windowSize()
    val phone = windowSizeClass() == SizeClass.Compact
    col(); gap(4.px); p(6.px); w(minOf(520f, size.width - 16f).coerceAtLeast(0f).px)
    if (phone) h((size.height - SystemAppearance.safeArea.vertical - 16f).coerceAtLeast(0f).px)
    raised(current.metrics.radius.value + 2f)
    role(Role.Dialog)
    label("Command palette")
    onKeyDown { event ->
        when (event.key) {
            Keys.Down -> event.window.focusNext()
            Keys.Up -> event.window.focusPrevious()
            else -> event.propagate()
        }
    }
    textField(query, placeholder, style = { includeComposition(); onSubmit { matches.firstOrNull()?.let(run) } }) { onQueryChange(it) }
    val list = Div()
    list.apply {
        col(); overflowYScroll()
        if (phone) { flex1(); minH(0.px) } else maxH(360.px)
        if (matches.isEmpty()) {
            text("No matching command") {
                px(10.px); py(8.px)
                textColor(palette.textMuted)
            }
        }
        for ((index, action) in matches.withIndex()) {
            val keys = window?.keyBindingsFor(action, from)?.firstOrNull()?.label()
            div {
                id(action)
                row(); itemsCenter(); gap(24.px)
                h(metrics.controlHeight); px(10.px)
                corners((metrics.radius.value - 2f).coerceAtLeast(0f).px)
                cursorPointer()
                focusable()
                role(Role.MenuItem)
                // Enter in the field runs the first entry: it looks chosen.
                if (index == 0) bg(palette.surfaceHover)
                hover { bg(palette.surfaceHover) }
                focusVisible { bg(palette.surfaceHover) }
                active { bg(palette.surfacePressed) }
                text(action.label) {
                    flex1()
                    // The letters the query found, so that it shows why an entry is listed.
                    val found = fuzzyPositions(query, action.label)
                    var k = 0
                    while (found != null && k < found.size) {
                        var end = k
                        while (end + 1 < found.size && found[end + 1] == found[end] + 1) end++
                        highlight(found[k], found[end] + 1, matched)
                        k = end + 1
                    }
                }
                if (keys != null) text(keys) { textColor(palette.textMuted); textSize((metrics.fontSize.value - 1f).px) }
                current.styles.apply(this, "palette.item")
                onClick { run(action) }
            }
        }
    }
    add(list)
    current.styles.apply(this, "palette")
    style()
}.motion(theme.motion.dialog)

/** Adds a [commandPalette] to this element; where only decides which elements keys go on to. */
fun ParentElement.commandPalette(
    open: Boolean,
    onClose: () -> Unit,
    query: String,
    onQueryChange: (String) -> Unit,
    commands: List<Action> = emptyList(),
    placeholder: String = "Type a command",
    style: Div.() -> Unit = {},
): Popover = add(dev.kpui.commandPalette(open, onClose, query, onQueryChange, commands, placeholder, style))

/**
 * The actions the palette offers for [query] with focus on [from]: from [commands] and the
 * keymaps, available there, each once, the best match first, or by label for an empty query.
 */
internal fun paletteMatches(window: Window, from: ElementId?, commands: List<Action>, query: String): List<Action> {
    val candidates = LinkedHashSet<Action>()
    candidates.addAll(commands)
    for (keymap in arrayOf(Kpui.keymap, window.keymap)) {
        for (binding in keymap.bindings) binding.action?.let { candidates.add(it) }
    }
    candidates.remove(ToggleCommandPalette)
    val scored = ArrayList<Pair<Action, Int>>()
    for (action in candidates) {
        if (!window.isActionAvailable(action, from)) continue
        val score = fuzzyScore(query, action.label) ?: continue
        scored.add(action to score)
    }
    if (query.isBlank()) return scored.map { it.first }.sortedBy { it.label.lowercase() }
    // Stable, so equal scores keep the order above.
    return scored.sortedByDescending { it.second }.map { it.first }
}

/**
 * How well [query] matches [text], or `null` when its letters do not all appear there in
 * order (ignoring case and spaces in the query). Higher is better: letters at the start of a
 * word and letters that follow each other count more, and an earlier first letter breaks ties.
 */
internal fun fuzzyScore(query: String, text: String): Int? = fuzzyMatch(query, text, null)

/**
 * Where in [text] the letters of [query] were found by [fuzzyScore], one offset per letter in
 * rising order, or `null` when it does not match; empty for an empty query.
 */
internal fun fuzzyPositions(query: String, text: String): IntArray? {
    val positions = IntArray(query.count { !it.isWhitespace() })
    return if (fuzzyMatch(query, text, positions) == null) null else positions
}

private fun fuzzyMatch(query: String, text: String, positions: IntArray?): Int? {
    val letters = query.filterNot { it.isWhitespace() }.lowercase()
    if (!fitsFrom(letters, 0, text, 0)) return null
    var score = 0
    var at = 0
    var previous = -2
    for (k in letters.indices) {
        val c = letters[k]
        // The first place that fits, unless a later one follows the previous letter or starts
        // a word and the rest of the query still fits after it.
        var found = -1
        var i = at
        while (i < text.length) {
            if (text[i].lowercaseChar() == c && fitsFrom(letters, k + 1, text, i + 1)) {
                if (found < 0) found = i
                if (i == previous + 1 || isWordStart(text, i)) {
                    found = i
                    break
                }
            }
            i++
        }
        score += 1
        if (found == previous + 1) score += 4
        if (isWordStart(text, found)) score += 6
        if (positions != null) positions[k] = found
        previous = found
        at = found + 1
    }
    return score * 100 - firstLetter(letters, text)
}

/** Whether [letters] from [k] on appear in [text] from [from] on, in order, ignoring case. */
private fun fitsFrom(letters: String, k: Int, text: String, from: Int): Boolean {
    var i = from
    for (j in k until letters.length) {
        while (i < text.length && text[i].lowercaseChar() != letters[j]) i++
        if (i == text.length) return false
        i++
    }
    return true
}

private fun isWordStart(text: String, i: Int): Boolean =
    i == 0 || (!text[i - 1].isLetterOrDigit() && text[i].isLetterOrDigit()) ||
        (text[i].isUpperCase() && text[i - 1].isLowerCase())

/** Where the first of [letters] first appears in [text], for ties; 0 when there are none. */
private fun firstLetter(letters: String, text: String): Int {
    val first = letters.firstOrNull() ?: return 0
    return text.indexOfFirst { it.lowercaseChar() == first }.coerceIn(0, 99)
}
