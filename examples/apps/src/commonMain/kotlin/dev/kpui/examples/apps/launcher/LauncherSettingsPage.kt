package dev.kpui.examples.apps.launcher

import dev.kpui.*
import dev.kpui.examples.apps.AppIcons
import dev.kpui.examples.apps.FeedbackButton
import dev.kpui.examples.apps.Moving
import dev.kpui.examples.apps.cover
import dev.kpui.examples.apps.moving
import dev.kpui.examples.apps.settings.SettingsIcons
import dev.kpui.examples.apps.settings.card
import dev.kpui.examples.apps.settings.heading
import dev.kpui.examples.apps.settings.lookPage
import dev.kpui.examples.apps.settings.lookSummary
import dev.kpui.examples.apps.settings.settingsThemes
import dev.kpui.examples.apps.whatsNew

/** The narrowest a settings row's choices get, the same in every row. */
private const val CHOICES_WIDTH = 176f

/** How wide the icon's shapes are drawn. */
private const val SHAPE_SIDE = 26f

private const val PhoneIcon = "M8 3h8a1 1 0 0 1 1 1v16a1 1 0 0 1-1 1H8a1 1 0 0 1-1-1V4a1 1 0 0 1 1-1zM11 18h2"

/** The widest the settings' cards get: across a phone on its side a label would lose its choices. */
private const val PAGE_WIDTH = 640f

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
}

/**
 * The launcher's settings, a page over the whole home screen: what the user can change stands in
 * groups, and what is more than a choice (the look, the kids mode) opens a page of its own. It
 * wears the dark look of kpui Settings, whose cards and pages it shares. [glyph] draws an app's
 * icon as the home screen does.
 */
internal class LauncherSettingsView(
    private val model: LauncherModel,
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
                    topBar("Shape and colour", onBack = { model.closeLook() })
                    div { lookPage("For the launcher and every kpui app installed with it. Open apps change right away.") }
                }
                LauncherSettingsPage.Apps -> {
                    id("launcher-apps")
                    topBar("Your apps", onBack = { model.closeChoices() })
                    appChoicesPage(model.choices, PAGE_WIDTH, glyph)
                }
                LauncherSettingsPage.IconPacks -> iconPacks()
                LauncherSettingsPage.HiddenApps -> hiddenApps()
            }
        }
    }

    private fun Div.list() {
        topBar("Settings", onBack = { model.closeSettings() }) { child(feedback) }
        div {
            id("settings-rows"); col(); flex1(); minH(0.px); overflowYScroll()
            div {
                col(); flexNone(); w(100.percent); maxW(PAGE_WIDTH.px); selfCenter(); pb(24.px)
                whatsNew { mx(16.px); mt(4.px); mb(8.px) }
                moving { mx(16.px); mt(4.px); mb(8.px) }
                groups()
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
    }

    private fun appsSummary(): String {
        val kpui = model.choices.byKpuiCount
        val all = model.choices.jobs.size
        return if (kpui == 0) "Clock, camera, messages and more: keep yours or use kpui's" else "kpui does $kpui of $all, the rest is yours"
    }

    /** The installed icon packs, one of them or none to pick. */
    private fun Div.iconPacks() {
        id("icon-packs")
        topBar("Icon pack", onBack = { model.settingsNav.pop() })
        div {
            id("icon-packs-rows"); col(); flex1(); minH(0.px); overflowYScroll()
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
        topBar("Hidden apps", onBack = { model.settingsNav.pop() })
        div {
            id("hidden-apps-rows"); col(); flex1(); minH(0.px); overflowYScroll()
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

    private fun ParentElement.hiddenRow(app: LauncherApp) = div {
        val palette = theme.palette
        val hidden = app.id in model.settings.hiddenApps
        id("hide-${app.id}"); role(Role.Checkbox); checked(hidden); label(app.label)
        row(); itemsCenter(); gap(14.px); px(16.px); py(8.px); minH(56.px); cursorPointer(); bg(palette.surface)
        active { bg(palette.surfacePressed) }
        onClick { model.setHidden(app.id, !hidden) }
        val icon = app.icon
        if (icon != null) img(icon) { size(36.px); flexNone() } else cover(app.label, app.hue, app.hue + 40f, 36.px).rounded(10.px)
        text(app.label) { size(15.px); flex1(); minW(0.px); ellipsis() }
        div {
            size(22.px); roundedFull(); flexNone(); row(); center()
            if (hidden) bg(palette.accent) else border(2.px, palette.textMuted.withAlpha(0.6f))
            if (hidden) icon(AppIcons.Check) { size(14.px); stroke(2.6f); color(palette.onAccent) }
        }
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

    private fun ParentElement.moreRows() {
        linkRow("look-open", "Shape and colour", lookSummary()) { model.openLook() }
        linkRow("kids-setup-open", "Kids mode", "Large tiles of the apps you pick, behind a PIN") { model.openKidsSetup() }
        linkRow("guide-again", "Guide", "The first steps once more") { model.startGuide() }
        // Only in the test build: its settings, and those of the other apps in it, for the apps
        // of their own (R4).
        if (Moving.exports) {
            val said = Moving.problem
                ?: if (Moving.exported) "Saved. Each new app asks for the file on its first screen, the new launcher here."
                else "Saves this test build's settings to a file for them"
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
