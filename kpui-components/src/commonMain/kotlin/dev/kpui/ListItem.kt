package dev.kpui

/**
 * One row of a list or of a settings page: what it is about ([title]), a line that says more
 * ([detail]), an [icon] or whatever [start] builds before them, and at its end what [end] adds, such as
 * a value, a [switch] or an icon button:
 *
 * ```
 * listItem("Ringtone", detail = model.ringtone, icon = BELL, onClick = { model.pickRingtone() })
 * listItem(contact.name, start = { avatar(contact) }, onClick = { model.open(contact) }) {
 *     iconButton(CALL, "Call ${contact.name}") { onClick { model.call(contact) } }
 * }
 * ```
 *
 * With [onClick] the whole row takes the click and Enter, and a screen reader hears a button with both
 * lines. A click that something at the end takes is not one on the row. For an option that is on or off
 * there is [switchItem], whose switch goes with the row.
 *
 * [selected] marks the row whose page is open beside the list. The title is one line and shortened when
 * there is no room for it, the detail wraps. The row grows with the user's text size. Put rows that
 * belong together into a [listGroup], and a row that a finger pushes aside into [swipeActions].
 *
 * Style rules: `listitem`, then `listitem.selected`; `listitem.title` and `listitem.detail` for the two
 * lines. [style] comes last.
 */
fun listItem(
    title: String,
    detail: String? = null,
    icon: String? = null,
    selected: Boolean = false,
    enabled: Boolean = true,
    start: (Div.() -> Unit)? = null,
    style: Div.() -> Unit = {},
    onClick: (() -> Unit)? = null,
    end: Div.() -> Unit = {},
): Div = buildListItem(title, detail, icon, selected, enabled, start, style, onClick, end)

/** Adds a [listItem] to this element. */
fun ParentElement.listItem(
    title: String,
    detail: String? = null,
    icon: String? = null,
    selected: Boolean = false,
    enabled: Boolean = true,
    start: (Div.() -> Unit)? = null,
    style: Div.() -> Unit = {},
    onClick: (() -> Unit)? = null,
    end: Div.() -> Unit = {},
): Div = add(buildListItem(title, detail, icon, selected, enabled, start, style, onClick, end))

private fun buildListItem(
    title: String,
    detail: String?,
    svgPath: String?,
    selected: Boolean,
    enabled: Boolean,
    start: (Div.() -> Unit)?,
    style: Div.() -> Unit,
    onClick: (() -> Unit)?,
    end: Div.() -> Unit,
): Div {
    val item = Div()
    item.itemBase(selected, enabled, pressable = onClick != null)
    if (onClick != null) item.apply {
        focusable()
        role(Role.Button)
        label(if (detail.isNullOrEmpty()) title else "$title, $detail")
        if (selected) selected(true)
        // A halo around it would be cut off by the group it is in and lie under the next row.
        val ring = theme.palette.focusRing
        focusVisible { bg(ring) }
        this.onClick { onClick() }
    }
    item.itemContent(title, detail, svgPath, start)
    item.end()
    item.itemRules(selected)
    item.style()
    return item
}

/**
 * A [listItem] for an option that is on or off, with a [switch] at its end. A click anywhere on the row
 * turns it; the keyboard and a screen reader find one switch with the title as its name.
 * [onChange] gets the new value. Style rules: those of [listItem] and of [switch].
 *
 * ```
 * switchItem("Vibrate", model.vibrates, detail = "Also while it rings", icon = VIBRATE) { model.vibrates = it }
 * ```
 */
fun switchItem(
    title: String,
    checked: Boolean,
    detail: String? = null,
    icon: String? = null,
    enabled: Boolean = true,
    start: (Div.() -> Unit)? = null,
    style: Div.() -> Unit = {},
    onChange: (Boolean) -> Unit,
): Div = buildSwitchItem(title, checked, detail, icon, enabled, start, style, onChange)

/** Adds a [switchItem] to this element. */
fun ParentElement.switchItem(
    title: String,
    checked: Boolean,
    detail: String? = null,
    icon: String? = null,
    enabled: Boolean = true,
    start: (Div.() -> Unit)? = null,
    style: Div.() -> Unit = {},
    onChange: (Boolean) -> Unit,
): Div = add(buildSwitchItem(title, checked, detail, icon, enabled, start, style, onChange))

private fun buildSwitchItem(
    title: String,
    checked: Boolean,
    detail: String?,
    svgPath: String?,
    enabled: Boolean,
    start: (Div.() -> Unit)?,
    style: Div.() -> Unit,
    onChange: (Boolean) -> Unit,
): Div {
    val item = Div()
    item.itemBase(selected = false, enabled, pressable = true)
    item.itemContent(title, detail, svgPath, start)
    item.apply {
        // The row takes the pointer, the switch the keyboard and the screen reader; a click the
        // switch takes does not reach the row, so nothing turns twice.
        onClick { onChange(!checked) }
        switch(checked, enabled, style = { id("switch"); label(title) }, onChange = onChange)
    }
    item.itemRules(selected = false)
    item.style()
    return item
}

private fun Div.itemBase(selected: Boolean, enabled: Boolean, pressable: Boolean) {
    val current = theme
    val palette = current.palette
    row(); itemsCenter(); gap(14.px)
    minH(current.metrics.controlHeight + 18.px); px(16.px); py(8.px); flexNone()
    enabled(enabled)
    whenDisabled { opacity(0.5f) }
    if (selected) bg(palette.accent.withAlpha(0.14f))
    if (pressable) {
        cursorPointer()
        val ground = if (selected) palette.accent else palette.text
        hover { bg(ground.withAlpha(if (selected) 0.18f else 0.05f)) }
        active { bg(ground.withAlpha(if (selected) 0.24f else 0.10f)) }
    }
}

private fun Div.itemContent(title: String, detail: String?, svgPath: String?, start: (Div.() -> Unit)?) {
    val current = theme
    val palette = current.palette
    if (start != null) start()
    if (svgPath != null) icon(svgPath) { size(22.px); flexNone(); stroke(1.8f); color(palette.textMuted) }
    div {
        col(); flex1(); minW(0.px); gap(2.px)
        div {
            textSize(current.metrics.fontSize)
            current.styles.apply(this, "listitem.title")
            text(title) { ellipsis() }
        }
        if (!detail.isNullOrEmpty()) div {
            textSize((current.metrics.fontSize.value - 2f).px); textColor(palette.textMuted)
            current.styles.apply(this, "listitem.detail")
            text(detail)
        }
    }
}

private fun Div.itemRules(selected: Boolean) {
    val current = theme
    current.styles.apply(this, "listitem")
    if (selected) current.styles.apply(this, "listitem.selected")
}

/**
 * Rows that belong together, as on a settings page: a small heading, unless [title] is `null`, over a
 * raised box with the theme's corners in which [content] puts them, mostly [listItem]s and [switchItem]s.
 * Style rules: `listgroup` for the box, `listgroup.title` for the heading. [style] styles the whole.
 *
 * ```
 * listGroup("Sound") {
 *     listItem("Ringtone", detail = model.ringtone, onClick = { model.pickRingtone() })
 *     switchItem("Vibrate", model.vibrates) { model.vibrates = it }
 * }
 * ```
 */
fun listGroup(title: String? = null, style: Div.() -> Unit = {}, content: Div.() -> Unit): Div {
    val current = theme
    val group = Div()
    group.apply {
        col(); flexNone(); gap(8.px)
        if (title != null) div {
            px(16.px); role(Role.Heading); label(title)
            textSize((current.metrics.fontSize.value - 1f).px); medium(); textColor(current.palette.textMuted)
            current.styles.apply(this, "listgroup.title")
            text(title)
        }
        div {
            col(); overflowHidden()
            corners((current.metrics.radius.value * 1.5f).px); bg(current.palette.surface)
            current.styles.apply(this, "listgroup")
            content()
        }
        style()
    }
    return group
}

/** Adds a [listGroup] to this element. */
fun ParentElement.listGroup(title: String? = null, style: Div.() -> Unit = {}, content: Div.() -> Unit): Div =
    add(dev.kpui.listGroup(title, style, content))

/**
 * What pushing a row aside does, for [swipeActions]: its name and its icon, the colour behind the row
 * (the accent colour unless [color] says another, or the danger colour with [danger]) and what it runs.
 * With [leaves] the row goes out of the list and its place closes before [run], which removes it; without,
 * it comes back, as for "Mark as read".
 */
class SwipeAction(
    val label: String,
    val icon: String,
    val danger: Boolean = false,
    val leaves: Boolean = true,
    val color: Color? = null,
    val onColor: Color? = null,
    val run: () -> Unit,
)

/**
 * A row of a list that is pushed aside to do one of two things with it: [start] when it is pushed the way
 * a line of text runs, [end] when it is pushed against it. Behind the row the action shows with its
 * colour, its icon and its name, faint until letting go would do it.
 *
 * ```
 * swipeActions(
 *     start = SwipeAction("Read", Icons.Check, leaves = false) { model.markRead(mail) },
 *     end = SwipeAction("Delete", TRASH, danger = true) { model.trash(mail) },
 * ) { listItem(mail.from, detail = mail.subject, onClick = { model.open(mail) }) }
 * ```
 *
 * Offer to take back what takes a row out, with a [snackbar]'s action. No keyboard and no screen reader can
 * swipe, so both actions have to be in the row's menu or on its page as well. How far is far enough and
 * what a list has to do for its rows is with [swipeRow], which this is built on. Style rules: `swipeaction`
 * for the ground behind, `swipeactions` for the row, whose background is the window's.
 */
fun swipeActions(
    start: SwipeAction? = null,
    end: SwipeAction? = null,
    style: Div.() -> Unit = {},
    content: Div.() -> Unit,
): SwipeRow {
    val current = theme
    return swipeRow(start?.side(current, atStart = true), end?.side(current, atStart = false), style = { flexNone() }) {
        bg(current.palette.window)
        current.styles.apply(this, "swipeactions")
        style()
        content()
    }
}

/** Adds [swipeActions] to this element. */
fun ParentElement.swipeActions(
    start: SwipeAction? = null,
    end: SwipeAction? = null,
    style: Div.() -> Unit = {},
    content: Div.() -> Unit,
): SwipeRow = add(dev.kpui.swipeActions(start, end, style, content))

private fun SwipeAction.side(current: Theme, atStart: Boolean): SwipeSide {
    val action = this
    val palette = current.palette
    return SwipeSide(
        leaves,
        behind = {
            row(); itemsCenter(); gap(10.px); px(20.px)
            if (!atStart) justifyEnd()
            bg(action.color ?: if (action.danger) palette.danger else palette.accent)
            textColor(action.onColor ?: if (action.danger) palette.onDanger else palette.onAccent)
            textSize(current.metrics.fontSize); medium()
            current.styles.apply(this, "swipeaction")
            // The icon at the outer edge, which is free first.
            if (atStart) icon(action.icon) { size(22.px); flexNone(); stroke(1.8f) }
            text(action.label) { ellipsis() }
            if (!atStart) icon(action.icon) { size(22.px); flexNone(); stroke(1.8f) }
        },
        onSwipe = run,
    )
}
