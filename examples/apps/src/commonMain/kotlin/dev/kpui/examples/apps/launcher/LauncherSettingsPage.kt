package dev.kpui.examples.apps.launcher

import dev.kpui.*
import dev.kpui.examples.apps.AppIcons
import dev.kpui.examples.apps.FeedbackButton
import dev.kpui.examples.apps.HEADER
import dev.kpui.examples.apps.Moving
import dev.kpui.examples.apps.cover
import dev.kpui.examples.apps.moving
import dev.kpui.examples.apps.settings.SettingsIcons
import dev.kpui.examples.apps.settings.card
import dev.kpui.examples.apps.settings.heading
import dev.kpui.examples.apps.settings.lookPage
import dev.kpui.examples.apps.settings.lookSummary
import dev.kpui.examples.apps.settings.settingsThemes
import dev.kpui.skin.SkinHost
import dev.kpui.examples.apps.whatsNew

/** The narrowest a settings row's choices get, the same in every row. */
private const val CHOICES_WIDTH = 176f

/** How wide the icon's shapes are drawn. */
private const val SHAPE_SIDE = 26f

private const val PhoneIcon = "M8 3h8a1 1 0 0 1 1 1v16a1 1 0 0 1-1 1H8a1 1 0 0 1-1-1V4a1 1 0 0 1 1-1zM11 18h2"

/** The widest the settings' cards get: across a phone on its side a label would lose its choices. */
private const val PAGE_WIDTH = 640f

/** How high a row of a pack's pictures is, and at least as wide a place in it. */
private const val PICTURE_CELL = 72f
private const val PICTURE_SIDE = 48f
private const val PICTURES_PAD = 12f

/** What is above and below the search field over a pack's pictures. */
private const val SEARCH_GAPS = 12f
private const val ROWS_WHILE_READING = 12

/** The pages of the launcher's settings, as [LauncherModel.settingsNav] stacks them. */
enum class LauncherSettingsPage {
    /** All settings in their groups. */
    List,

    /** The shape and the colour of all kpui apps. */
    Look,

    /** Which app does what: kpui's or the phone's own. */
    Apps,

    /** The icon packs that are installed. */
    IconPacks,

    /** The apps that the drawer leaves out. */
    HiddenApps,

    /** The name and the icon of one app ([LauncherModel.appLook]), opened from its menu. */
    AppLook,

    /** An icon pack's pictures, to pick that app's icon from. */
    PackPictures,
}

/**
 * The launcher's settings, a page over the whole home screen: what the user can change stands in
 * groups, and what is more than a choice (the look, the kids mode) opens a page of its own. It
 * wears the dark look of kpui Settings, whose cards and pages it shares. [glyph] draws an app's
 * icon as the home screen does.
 */
internal class LauncherSettingsView(
    private val model: LauncherModel,
    private val skins: SkinHost,
    private val glyph: ParentElement.(LauncherApp, Px) -> Unit,
) : View() {
    private val themes = settingsThemes(ThemeMode.Dark)

    // Wishes and bugs, as an issue of the project (Feedback.kt).
    private val feedback = FeedbackButton("Launcher")

    // Whether the list of search engines is open.
    private var enginesOpen by state(false)

    override fun render(): Element = themed(themes) {
        val safe = SystemAppearance.safeArea
        flex1(); minH(0.px); col()
        pt(safe.top.px); pr(safe.right.px); pb(safe.bottom.px); pl(safe.left.px)
        bg(theme.palette.window); textColor(theme.palette.text)
        navHost(model.settingsNav) { page ->
            when (page) {
                LauncherSettingsPage.List -> list()
                LauncherSettingsPage.Look -> {
                    id("launcher-look")
                    underTop(height = HEADER.px, bar = { topBar("Shape and colour", onBack = { model.closeLook() }) }) { room ->
                        div { lookPage("For the launcher and every kpui app installed with it.", top = room) }
                    }
                }
                LauncherSettingsPage.Apps -> {
                    id("launcher-apps")
                    underTop(height = HEADER.px, bar = { topBar("Your apps", onBack = { model.closeChoices() }) }) { room ->
                        appChoicesPage(model.choices, PAGE_WIDTH, room, glyph)
                    }
                }
                LauncherSettingsPage.IconPacks -> iconPacks()
                LauncherSettingsPage.HiddenApps -> hiddenApps()
                LauncherSettingsPage.AppLook -> model.appLook?.let { appLook(it) }
                LauncherSettingsPage.PackPictures -> model.appLook?.let { packPictures(it) }
            }
        }
    }

    private fun Div.list() {
        underTop(height = HEADER.px, bar = { topBar("Settings", onBack = { model.closeSettings() }) { child(feedback) } }) { room ->
            div {
                id("settings-rows"); col(); flex1(); minH(0.px); overflowYScroll(); pt(room); scrollPadding(top = room)
                div {
                    col(); flexNone(); w(100.percent); maxW(PAGE_WIDTH.px); selfCenter(); pb(24.px)
                    whatsNew { mx(16.px); mt(4.px); mb(8.px) }
                    moving { mx(16.px); mt(4.px); mb(8.px) }
                    groups()
                }
            }
        }
    }

    private fun ParentElement.groups() {
        if (model.choices.jobs.isNotEmpty()) {
            heading("Apps")
            card { linkRow("apps-open", "Your apps", appsSummary()) { model.showChoices() } }
        }
        heading("Clock")
        card { clockRows() }
        heading("Icons")
        card { iconRows() }
        heading("All apps")
        card { drawerRows() }
        heading("Lock and status bar")
        card { screenRows() }
        heading("More")
        card { moreRows() }
        if (model.commands != null) {
            heading("For developers")
            card { commandRows() }
        }
    }

    private fun appsSummary(): String {
        val kpui = model.choices.byKpuiCount
        val all = model.choices.jobs.size
        return if (kpui == 0) "Clock, camera, messages and more: keep yours or use kpui's" else "kpui does $kpui of $all, the rest is yours"
    }

    /** The installed icon packs, one of them or none to pick. */
    private fun Div.iconPacks() {
        id("icon-packs")
        underTop(height = HEADER.px, bar = { topBar("Icon pack", onBack = { model.settingsNav.pop() }) }) { room ->
            div {
                id("icon-packs-rows"); col(); flex1(); minH(0.px); overflowYScroll(); pt(room); scrollPadding(top = room)
                div {
                    col(); flexNone(); w(100.percent); maxW(PAGE_WIDTH.px); selfCenter(); pt(8.px); pb(24.px)
                    val packs = model.iconPacks.orEmpty()
                    // A pack that was removed gives no icons: the apps' own are what shows.
                    val chosen = packs.find { it.id == model.settings.iconPack }
                    card {
                        packRow("none", "The apps' own icons", null, chosen == null) { model.changeSettings { it.copy(iconPack = null) } }
                        for (pack in packs) packRow(pack.id, pack.label, pack, chosen == pack) { model.changeSettings { it.copy(iconPack = pack.id) } }
                    }
                    val palette = theme.palette
                    text(
                        if (packs.isEmpty()) "No icon pack is installed. They are apps: look for “icon pack” where you get yours. Packs for Nova, ADW and most other launchers work here."
                        else "Apps the pack has no icon for keep their own, in the pack's frame if it brings one.",
                    ) { size(13.px); color(palette.textMuted); mx(24.px); mt(12.px) }
                }
            }
        }
    }

    private fun ParentElement.packRow(key: String, label: String, pack: IconPack?, chosen: Boolean, pick: () -> Unit) = div {
        val palette = theme.palette
        id("icon-pack-$key"); selected(chosen); label(label)
        row(); itemsCenter(); gap(14.px); px(16.px); py(8.px); minH(60.px); cursorPointer(); bg(palette.surface)
        active { bg(palette.surfacePressed) }
        onClick { if (!chosen) pick() }
        val icon = pack?.icon
        if (icon != null) img(icon) { size(40.px); flexNone() }
        else div {
            size(40.px); flexNone(); row(); center(); rounded(12.px); bg(palette.track)
            icon(PhoneIcon) { size(20.px); stroke(1.8f); color(palette.textMuted) }
        }
        text(label) { size(15.px); flex1(); minW(0.px) }
        if (chosen) icon(AppIcons.Check) { size(18.px); stroke(2.2f); color(palette.accent); flexNone() }
    }

    /** Every app, to pick the ones that the drawer leaves out. */
    private fun Div.hiddenApps() {
        id("hidden-apps")
        underTop(height = HEADER.px, bar = { topBar("Hidden apps", onBack = { model.settingsNav.pop() }) }) { room ->
            div {
                id("hidden-apps-rows"); col(); flex1(); minH(0.px); overflowYScroll(); pt(room); scrollPadding(top = room)
                div {
                    col(); flexNone(); w(100.percent); maxW(PAGE_WIDTH.px); selfCenter(); pb(24.px)
                    val palette = theme.palette
                    text("The app list and its search leave them out. The home screen keeps them.") {
                        size(13.px); color(palette.textMuted); mx(24.px); mt(4.px); mb(12.px)
                    }
                    card { for (app in model.appsToHide) hiddenRow(app) }
                }
            }
        }
    }

    private fun ParentElement.hiddenRow(app: LauncherApp) = div {
        val palette = theme.palette
        val hidden = app.id in model.settings.hiddenApps
        id("hide-${app.id}"); role(Role.Checkbox); checked(hidden); label(app.label)
        row(); itemsCenter(); gap(14.px); px(16.px); py(8.px); minH(56.px); cursorPointer(); bg(palette.surface)
        active { bg(palette.surfacePressed) }
        onClick { model.setHidden(app.id, !hidden) }
        appIcon(app, 36f)
        text(app.label) { size(15.px); flex1(); minW(0.px); ellipsis() }
        div {
            size(22.px); roundedFull(); flexNone(); row(); center()
            if (hidden) bg(palette.accent) else border(2.px, palette.textMuted.withAlpha(0.6f))
            if (hidden) icon(AppIcons.Check) { size(14.px); stroke(2.6f); color(palette.onAccent) }
        }
    }

    private fun ParentElement.appIcon(app: LauncherApp, side: Float) {
        val icon = app.icon
        if (icon != null) img(icon) { size(side.px); flexNone() }
        else cover(app.label, app.hue, app.hue + 40f, side.px, sign = app.sign).rounded((side * 0.28f).px)
    }

    /** One app's name and where its icon comes from. */
    private fun Div.appLook(page: AppLookPage) {
        id("app-look")
        underTop(height = HEADER.px, bar = { topBar("Name and icon", onBack = { model.closeSettingsPage() }) }) { room ->
            val app = model.apps.firstOrNull { it.id == page.id } ?: return@underTop
            val look = model.looks[page.id] ?: AppLook()
            div {
                id("app-look-rows"); col(); flex1(); minH(0.px); overflowYScroll(); pt(room); scrollPadding(top = room)
                div {
                    col(); flexNone(); w(100.percent); maxW(PAGE_WIDTH.px); selfCenter(); pt(8.px); pb(24.px)
                    val palette = theme.palette
                    div {
                        row(); itemsCenter(); gap(16.px); mx(24.px); mb(4.px)
                        appIcon(app, 64f)
                        textField(look.name.orEmpty(), placeholder = page.ownLabel, style = { id("app-name"); flex1(); minW(0.px) }) {
                            model.renameApp(page.id, it)
                        }
                    }
                    // Where there is nothing to choose from, the name is all there is.
                    if (model.iconPacks == null && !model.takesPictures) return@div
                    heading("Icon")
                    card {
                        choiceRow("icon-own", "The usual one", look.icon == null) { model.setIcon(page.id, null) }
                        for (pack in model.iconPacks.orEmpty()) {
                            val chosen = look.icon?.pack == pack.id
                            choiceRow("icon-from-${pack.id}", pack.label, chosen, pack.icon, leads = true) { model.openPackPictures(pack) }
                        }
                        if (model.takesPictures) choiceRow("icon-picture", "Your own picture", look.icon?.let { it.pack == null } == true, leads = true) {
                            model.pickPicture(it.window)
                        }
                    }
                    val note = when {
                        page.pictureFailed -> "That file is not a picture the launcher can read."
                        model.iconPacks?.isEmpty() == true -> "Icon packs that you install are offered here too."
                        else -> null
                    }
                    if (note != null) text(note) { size(13.px); color(if (page.pictureFailed) palette.danger else palette.textMuted); mx(24.px); mt(12.px) }
                }
            }
        }
    }

    /**
     * A row that is one of several to pick, with the [icon] of its pack; one that [leads] on to a
     * choice of its own can be tapped again when it is the one chosen.
     */
    private fun ParentElement.choiceRow(
        key: String,
        label: String,
        chosen: Boolean,
        icon: Image? = null,
        leads: Boolean = false,
        pick: (ClickEvent) -> Unit,
    ) = div {
        val palette = theme.palette
        id(key); selected(chosen); label(label)
        row(); itemsCenter(); gap(14.px); px(16.px); py(8.px); minH(56.px); cursorPointer(); bg(palette.surface)
        active { bg(palette.surfacePressed) }
        onClick { if (leads || !chosen) pick(it) }
        if (icon != null) img(icon) { size(32.px); flexNone() }
        text(label) { size(15.px); flex1(); minW(0.px); ellipsis() }
        if (chosen) icon(AppIcons.Check) { size(18.px); stroke(2.2f); color(palette.accent); flexNone() }
        if (leads) icon(SettingsIcons.Chevron) { size(18.px); stroke(1.8f); color(palette.textMuted); flexNone() }
    }

    /** The pictures of the icon pack that was opened, in rows of as many as the page has room for. */
    private fun Div.packPictures(page: AppLookPage) {
        id("pack-pictures")
        val search = theme.metrics.controlHeight.value + SEARCH_GAPS
        underTop(height = (HEADER + search).px, bar = {
            topBar(page.pack?.label.orEmpty(), onBack = { model.closeSettingsPage() })
            div {
                h(search.px); w(100.percent); maxW(PAGE_WIDTH.px); selfCenter(); flexNone(); px(12.px); pt(4.px); pb(8.px)
                searchField(page.query, "Search icons", field = { includeComposition() }, style = { id("pictures-search") }) { page.query = it }
            }
        }) { room -> packGrid(page, room) }
    }

    private fun Div.packGrid(page: AppLookPage, room: Px) {
        val palette = theme.palette
        val width = minOf(contentSize().width, PAGE_WIDTH) - 2 * PICTURES_PAD
        val columns = maxOf(1, (width / PICTURE_CELL).toInt())
        // Read for its own sake: the rows below ask for pictures that are there only later.
        page.readings
        val names = page.shown()
        div {
            col(); flex1(); minH(0.px); w(100.percent); maxW(PAGE_WIDTH.px); selfCenter()
            if (names?.isEmpty() == true) {
                text(if (page.query.isBlank()) "This pack does not say what icons it has." else "No icon is called that.") {
                    size(14.px); color(palette.textMuted); mx(24.px); mt((room.value + 12f).px)
                }
                return@div
            }
            // While the pack is read, the places its icons will take.
            val rows = names?.let { (it.size + columns - 1) / columns } ?: ROWS_WHILE_READING
            uniformList(rows, PICTURE_CELL.px, block = { id("pictures"); flex1(); minH(0.px); px(PICTURES_PAD.px); pt(room); scrollPadding(top = room) }) { index ->
                row(); w((width / columns * columns).px)
                for (i in index * columns until (index + 1) * columns) picture(page, names?.getOrNull(i), width / columns, names == null)
            }
        }
    }

    private fun ParentElement.picture(page: AppLookPage, name: String?, side: Float, reading: Boolean) = div {
        val palette = theme.palette
        w(side.px); h(PICTURE_CELL.px); flexNone(); row(); center()
        val picture = name?.let(page::pictureOf)
        if (picture == null) {
            // A name without a picture leaves its place empty.
            if (reading || (name != null && !page.isMissing(name))) div { size(PICTURE_SIDE.px); rounded(14.px); bg(palette.surface) }
            return@div
        }
        val chosen = model.looks[page.id]?.icon?.let { it.pack == page.pack?.id && it.picture == name } == true
        id("picture-$name"); role(Role.Button); selected(chosen); label(pictureWords(name)); cursorPointer(); rounded(16.px)
        if (chosen) bg(palette.accent.withAlpha(0.35f))
        active { opacity(0.6f) }
        onClick {
            page.pack?.let { model.setIcon(page.id, OwnIcon(it.id, name)) }
            model.closeSettingsPage()
        }
        img(picture) { size(PICTURE_SIDE.px) }
    }

    private fun ParentElement.clockRows() {
        val settings = model.settings
        settingRow("Clock widget") {
            choice("clock-shown", "Shown", model.clockSpot != null) { model.addClock() }
            choice("clock-hidden", "Hidden", model.clockSpot == null) { model.removeClock() }
        }
        settingRow("Position") {
            choice("clock-start", "Left", settings.clockAlign == ClockAlign.Start) { model.changeSettings { it.copy(clockAlign = ClockAlign.Start) } }
            choice("clock-center", "Centred", settings.clockAlign == ClockAlign.Center) { model.changeSettings { it.copy(clockAlign = ClockAlign.Center) } }
        }
        settingRow("Size") {
            choice("clock-normal", "Normal", settings.clockSize == ClockSize.Normal) { model.changeSettings { it.copy(clockSize = ClockSize.Normal) } }
            choice("clock-large", "Large", settings.clockSize == ClockSize.Large) { model.changeSettings { it.copy(clockSize = ClockSize.Large) } }
        }
    }

    private fun ParentElement.iconRows() {
        val settings = model.settings
        settingRow("Apps on a page") {
            for (grid in HomeGrid.entries) {
                choice("grid-${grid.key}", grid.label, settings.grid == grid, "${grid.columns} columns, ${grid.rows} rows") {
                    model.changeSettings { it.copy(grid = grid) }
                }
            }
        }
        settingRow("App names") {
            choice("labels-on", "Shown", settings.homeLabels) { model.changeSettings { it.copy(homeLabels = true) } }
            choice("labels-off", "Hidden", !settings.homeLabels) { model.changeSettings { it.copy(homeLabels = false) } }
        }
        settingRow("Icon size") {
            for (size in IconSize.entries) {
                choice("icon-size-${size.name.lowercase()}", size.name, settings.iconSize == size) { model.changeSettings { it.copy(iconSize = size) } }
            }
        }
        shapeRow()
        model.iconPacks?.let { packs ->
            val chosen = packs.find { it.id == settings.iconPack }
            linkRow("icon-packs-open", "Icon pack", chosen?.label ?: "None: every app has its own icon") { model.openIconPacks() }
        }
        settingRow("Apps in the dock") {
            for (size in LauncherSettings.DOCK_SIZES) {
                choice("dock-size-$size", if (size == 0) "Off" else "$size", settings.dockSize == size, if (size == 0) "No dock" else "Up to $size") {
                    model.changeSettings { it.copy(dockSize = size) }
                }
            }
        }
        settingRow("Notification badges") {
            choice("badges-on", "Count", settings.badges && settings.badgeStyle == BadgeStyle.Count) {
                model.changeSettings { it.copy(badges = true, badgeStyle = BadgeStyle.Count) }
            }
            choice("badges-dot", "Dot", settings.badges && settings.badgeStyle == BadgeStyle.Dot) {
                model.changeSettings { it.copy(badges = true, badgeStyle = BadgeStyle.Dot) }
            }
            choice("badges-off", "Off", !settings.badges) { model.changeSettings { it.copy(badges = false) } }
        }
        if (settings.badges && !model.notificationAccess) {
            accessRow("allow-notifications", "Badges need access to notifications. Allow it…") { model.requestNotificationAccess() }
        }
    }

    private fun ParentElement.drawerRows() {
        val settings = model.settings
        settingRow("Search field") {
            choice("search-top", "Top", settings.searchBar == SearchBarPlace.Top) { model.changeSettings { it.copy(searchBar = SearchBarPlace.Top) } }
            choice("search-bottom", "Bottom", settings.searchBar == SearchBarPlace.Bottom) { model.changeSettings { it.copy(searchBar = SearchBarPlace.Bottom) } }
        }
        row("Web search") {
            select(
                SearchEngine.entries, settings.searchEngine, enginesOpen, { enginesOpen = it },
                label = { it.label }, name = "Web search",
                style = {
                    id("search-engine")
                    w(CHOICES_WIDTH.px); h(44.px); flexNone(); roundedFull(); pl(16.px); pr(12.px)
                    bg(theme.palette.track); border(0.px, Color.Transparent); textSize(13.px)
                },
            ) { engine -> model.changeSettings { it.copy(searchEngine = engine) } }
        }
        settingRow("Order") {
            choice("drawer-alphabetical", "A–Z", settings.drawerOrder == DrawerOrder.Alphabetical) {
                model.changeSettings { it.copy(drawerOrder = DrawerOrder.Alphabetical) }
            }
            choice("drawer-custom", "Custom", settings.drawerOrder == DrawerOrder.Custom) {
                model.changeSettings { it.copy(drawerOrder = DrawerOrder.Custom) }
            }
        }
        val hidden = model.hiddenCount
        linkRow("hidden-apps-open", "Hidden apps", if (hidden == 0) "None" else "$hidden") { model.openHiddenApps() }
    }

    private fun ParentElement.screenRows() {
        val settings = model.settings
        settingRow("Double tap to lock") {
            choice("double-tap-lock", "On", settings.doubleTapLock) { model.changeSettings { it.copy(doubleTapLock = true) } }
            choice("double-tap-off", "Off", !settings.doubleTapLock) { model.changeSettings { it.copy(doubleTapLock = false) } }
        }
        if (settings.doubleTapLock && !model.lockAccess) {
            // On but stopped looks the same from here: after an update Android stops the
            // service until it is turned off and on again.
            accessRow("allow-lock", "Only an accessibility service may lock the screen. Turn on kpui Launcher's, or off and on again after an update…") {
                model.requestLockAccess()
            }
        }
        settingRow("Status bar symbols") {
            for (signs in StatusBarSigns.entries) {
                choice("status-bar-signs-${signs.name.lowercase()}", signs.label, settings.statusBarSigns == signs) {
                    model.changeSettings { it.copy(statusBarSigns = signs) }
                }
            }
        }
        val statusBar = model.statusBar ?: return
        settingRow("kpui status bar") {
            choice("status-bar-on", "On", statusBar) { model.chooseStatusBar(true) }
            choice("status-bar-off", "Off", !statusBar) { model.chooseStatusBar(false) }
        }
        if (statusBar && !model.lockAccess) {
            accessRow("allow-status-bar", "Only an accessibility service may draw over the phone's bar. Turn on kpui Launcher's, or off and on again after an update…") {
                model.requestLockAccess()
            }
        }
    }

    private fun ParentElement.commandRows() {
        val on = model.settings.commands
        settingRow("Developer search") {
            choice("commands-on", "On", on) { model.changeSettings { it.copy(commands = true) } }
            choice("commands-off", "Off", !on) { model.changeSettings { it.copy(commands = false) } }
        }
        if (on) div {
            val palette = theme.palette
            px(16.px); py(12.px); bg(palette.surface)
            text("Type > and a command, such as > df -h. It may do what the launcher may. A search for IP, battery or memory shows the value.") {
                size(13.px); color(palette.textMuted); lineHeight(1.35f)
            }
        }
    }

    private fun ParentElement.moreRows() {
        linkRow("skins-open", "Look", skins.current.name) {
            // The home screen is what one wants to see in it.
            model.closeSettings()
            skins.open()
        }
        linkRow("look-open", "Shape and colour", lookSummary()) { model.openLook() }
        linkRow("kids-setup-open", "Kids mode", "Large tiles of the apps you pick, behind a PIN") { model.openKidsSetup() }
        linkRow("guide-again", "Guide", "The first steps once more") { model.startGuide() }
        // Only in the test build: its settings, and those of the other apps in it, for the apps
        // of their own (R4).
        if (Moving.exports) {
            val said = Moving.problem
                ?: if (Moving.exported) "Saved. Each new app asks for the file on its first screen, the new launcher here. Delete it once they all have it."
                else "Saves this test build's settings and notes to a file for them. It is not protected: delete it once they all have it."
            linkRow("move-export", "Move to the new apps", said) { event -> Moving.export(event.window) }
        }
    }

    // -----------------------------------------------------------------------------------------
    // Rows
    // -----------------------------------------------------------------------------------------

    private fun ParentElement.row(label: String, control: Div.() -> Unit) = div {
        row(); itemsCenter(); gap(12.px); pl(16.px); pr(12.px); py(6.px); minH(56.px); bg(theme.palette.surface)
        // A long label or a large font takes a second line instead of losing its end.
        text(label) { size(15.px); flex1(); minW(0.px) }
        control()
    }

    /**
     * A label and its choices, which are at least as wide as every other row's and split that
     * evenly, so they line up in one column down the page; with a large font they grow instead
     * of cutting their words.
     */
    private fun ParentElement.settingRow(label: String, choices: Div.() -> Unit) = row(label) {
        div {
            row(); gap(2.px); p(3.px); minW(CHOICES_WIDTH.px); flexNone(); roundedFull(); bg(theme.palette.track)
            choices()
        }
    }

    /** One of a row's choices; [spoken] is what a screen reader says instead of [label]. */
    private fun Div.choice(key: String, label: String, selected: Boolean, spoken: String? = null, pick: () -> Unit) {
        val palette = theme.palette
        val chip = Div()
        chip.apply {
            id(key); selected(selected)
            if (spoken != null) this.label(spoken)
            flex1(); minW(0.px); row(); center(); minH(38.px); px(6.px); roundedFull(); cursorPointer()
            if (selected) bg(palette.accent) else active { opacity(0.6f) }
            onClick { if (!selected) pick() }
            text(label) {
                size(13.px); color(if (selected) palette.onAccent else palette.text)
                if (selected) weight(FontWeight.Medium)
            }
        }
        add(chip)
    }

    /** The icon's shapes, each drawn as it is: their names would not fit beside each other. */
    private fun ParentElement.shapeRow() = div {
        val palette = theme.palette
        val chosen = model.settings.iconShape
        col(); gap(8.px); px(12.px); py(12.px); bg(palette.surface)
        div {
            row(); itemsCenter(); gap(12.px); px(4.px)
            text("Icon shape") { size(15.px); flex1(); minW(0.px) }
            text(chosen.title) { size(13.px); color(palette.textMuted); flexNone() }
        }
        div {
            row(); gap(2.px); p(3.px); rounded(20.px); bg(palette.track)
            for (shape in IconShape.entries) shapeChoice(shape, shape == chosen)
        }
    }

    private fun ParentElement.shapeChoice(shape: IconShape, selected: Boolean) = div {
        val palette = theme.palette
        val ink = if (selected) palette.onAccent else palette.text
        id("icon-shape-${shape.name.lowercase()}"); selected(selected); label(shape.title)
        flex1(); minW(0.px); row(); center(); h(46.px); rounded(17.px); cursorPointer()
        if (selected) bg(palette.accent) else active { opacity(0.6f) }
        onClick { if (!selected) model.changeSettings { it.copy(iconShape = shape) } }
        div {
            val corners = shape.corners(SHAPE_SIDE)
            size(SHAPE_SIDE.px); flexNone(); row(); center()
            rounded(corners.topLeft.px, corners.topRight.px, corners.bottomRight.px, corners.bottomLeft.px)
            // What the phone cuts is not known here: an outline with a phone in it.
            if (shape == IconShape.System) {
                border(1.6f.px, ink)
                icon(PhoneIcon) { size(16.px); stroke(1.8f); color(ink) }
            } else {
                bg(ink)
            }
        }
    }

    /** What a setting above it still waits for; a tap goes to where Android asks for it. */
    private fun ParentElement.accessRow(key: String, words: String, onTap: () -> Unit) = div {
        val palette = theme.palette
        id(key); row(); itemsCenter(); gap(12.px); px(16.px); py(12.px); minH(48.px); cursorPointer()
        bg(palette.surface.mix(palette.accent, 0.16f)); active { bg(palette.surface.mix(palette.accent, 0.26f)) }
        onClick { onTap() }
        text(words) { size(13.px); flex1(); minW(0.px); lineHeight(1.35f) }
        icon(SettingsIcons.Outside) { size(18.px); stroke(1.8f); color(palette.accent); flexNone() }
    }

    /** A row that leads somewhere: a [title] over [detail]. */
    private fun ParentElement.linkRow(key: String, title: String, detail: String, onTap: (ClickEvent) -> Unit) = div {
        val palette = theme.palette
        id(key); row(); itemsCenter(); gap(12.px); px(16.px); py(10.px); minH(56.px); cursorPointer(); bg(palette.surface)
        role(Role.Button); active { bg(palette.surfacePressed) }
        onClick { onTap(it) }
        div {
            col(); flex1(); minW(0.px)
            text(title) { size(15.px) }
            text(detail) { size(12.px); color(palette.textMuted) }
        }
        icon(SettingsIcons.Chevron) { size(18.px); stroke(1.8f); color(palette.textMuted); flexNone() }
    }
}
