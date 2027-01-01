package dev.kpui.examples.apps.settings

import dev.kpui.*
import dev.kpui.examples.apps.HEADER
import dev.kpui.examples.apps.groupTitle
import dev.kpui.examples.apps.groupHeading
import dev.kpui.examples.apps.deleteButton
import dev.kpui.examples.apps.topNotices
import dev.kpui.examples.apps.titleHeight
import dev.kpui.examples.apps.searchPill
import dev.kpui.examples.apps.AppLook
import dev.kpui.examples.apps.AppThemes
import dev.kpui.examples.apps.awayWhileTyping
import dev.kpui.examples.apps.drop
import dev.kpui.examples.apps.AppIcons
import dev.kpui.examples.apps.discardChanges
import dev.kpui.examples.apps.FeedbackButton
import dev.kpui.examples.apps.FollowedLook
import dev.kpui.examples.apps.headGlow
import dev.kpui.examples.apps.shadeOnceScrolled
import dev.kpui.examples.apps.files.formatSize
import dev.kpui.examples.apps.besideWidth
import dev.kpui.examples.apps.listHalf
import dev.kpui.examples.apps.nothingOpen
import dev.kpui.examples.apps.openRow
import dev.kpui.examples.apps.pageColumn
import dev.kpui.examples.apps.sideBySide
import dev.kpui.examples.apps.noMatchWords

// The search field's row under the list's title: the 44 px field and 8 px under it.
private const val SEARCH_ROW = 52f

/** The settings' accent: a slate blue. */
private val settingsAccent = rgb(0x4A6FA5)

/** The settings app's light and dark theme, starting in [mode]. */
fun settingsThemes(mode: ThemeMode = ThemeMode.System): Themes = AppThemes(
    light = Theme.light().withAccent(settingsAccent, onAccent = Color.White).let {
        it.copy(palette = it.palette.copy(window = rgb(0xF4F4F2), surface = Color.White, text = rgb(0x111111)))
    },
    dark = Theme.dark().withAccent(rgb(0x7FA3D9), onAccent = rgb(0x0E1622)).let {
        it.copy(palette = it.palette.copy(window = rgb(0x111111), surface = rgb(0x1F1F1F)))
    },
    mode = mode,
)

/** The settings' own icons, outlines on the 24 unit grid of [AppIcons]. */
internal object SettingsIcons {
    const val Wifi = "M2.5 9a14 14 0 0 1 19 0M5.5 12.5a9.5 9.5 0 0 1 13 0M8.5 16a5 5 0 0 1 7 0M11.5 19.5a.5.5 0 1 0 1 0 .5.5 0 1 0-1 0z"
    const val Bluetooth = "M7 7.5l10 9-5 4.5V3l5 4.5-10 9"
    const val MobileData = "M8 20V5M4.5 8.5 8 5l3.5 3.5M16 4v15M12.5 15.5 16 19l3.5-3.5"
    const val Airplane = "M12 3c.8 0 1.5 1 1.5 2.5V9l7 4.5v2l-7-2.2v4.2l2 1.5V20.5L12 19.5l-3.5 1V19l2-1.5v-4.2l-7 2.2v-2l7-4.5V5.5C10.5 4 11.2 3 12 3z"
    const val Nfc = "M5 5h14v14H5zM9 15V9l6 6V9"
    const val Location = "M12 21s-6.5-6.2-6.5-11a6.5 6.5 0 0 1 13 0c0 4.8-6.5 11-6.5 11zM12 7.5a2.5 2.5 0 1 1 0 5 2.5 2.5 0 0 1 0-5z"
    const val Vibration = "M8 4h8v16H8zM4.5 9v6M19.5 9v6"
    const val DoNotDisturb = "M12 3a9 9 0 1 1 0 18 9 9 0 0 1 0-18zM8 12h8"
    const val Brightness = "M12 8a4 4 0 1 1 0 8 4 4 0 0 1 0-8zM12 2.5V5M12 19v2.5M2.5 12H5M19 12h2.5M5.3 5.3l1.8 1.8M16.9 16.9l1.8 1.8M5.3 18.7l1.8-1.8M16.9 7.1l1.8-1.8"
    const val Moon = "M20 14.5A8.5 8.5 0 0 1 9.5 4 8.5 8.5 0 1 0 20 14.5z"
    const val Battery = "M3 8h15v8H3zM18 10.5h2.5v3H18M6.5 11v2M9.5 11v2"
    const val Storage = "M4 6h16v5H4zM4 13h16v5H4zM7 8.5h.5M7 15.5h.5"
    const val Globe = "M12 3a9 9 0 1 1 0 18 9 9 0 0 1 0-18zM3 12h18M12 3c2.5 2.6 3.8 5.6 3.8 9s-1.3 6.4-3.8 9c-2.5-2.6-3.8-5.6-3.8-9S9.5 5.6 12 3z"
    const val Info = "M12 3a9 9 0 1 1 0 18 9 9 0 0 1 0-18zM12 11v6M12 7.5V8"
    /** A keyboard: its outline, two rows of keys and the space bar. */
    const val Keyboard = "M3 6h18v12H3zM6.5 9.5h1M10 9.5h1M13.5 9.5h1M17 9.5h.5M8 12.5h1M11.5 12.5h1M15 12.5h1M8 15.5h8"
    const val Tiles = "M4 4h7v7H4zM13 4h7v7h-7zM4 13h7v7H4zM13 13h7v7h-7z"
    const val Bell = "M6 16.5V11a6 6 0 0 1 12 0v5.5l1.5 1.5h-15zM10 20.5a2.2 2.2 0 0 0 4 0"
    const val Rows = "M4 6h.5M8 6h12M4 12h.5M8 12h12M4 18h.5M8 18h12"
    const val Sliders = "M4 7h10M18 7h2M4 17h2M10 17h10M16 5v4M8 15v4"
    const val Chevron = "M9 5l7 7-7 7"
    /** A SIM card: its cut corner and the chip. */
    const val Sim = "M7 3h7l4 4v14H7zM10 11h5v6h-5zM12.5 11v6"
    /** A figure with open arms. */
    const val Accessibility = "M12 3.5a1.5 1.5 0 1 1 0 3 1.5 1.5 0 0 1 0-3zM5 8.5l7 1.5 7-1.5M12 10v4.5M8.5 20.5l3.5-6 3.5 6"
    /** A shield. */
    const val Shield = "M12 3l7 3v5c0 4.5-3 8.2-7 10-4-1.8-7-5.5-7-10V6z"
    /** An eye. */
    const val Eye = "M2.5 12s3.5-6.5 9.5-6.5 9.5 6.5 9.5 6.5-3.5 6.5-9.5 6.5S2.5 12 2.5 12zM12 9.5a2.5 2.5 0 1 1 0 5 2.5 2.5 0 0 1 0-5z"
    /** An arrow coming round: an update. */
    const val Update = "M19.5 12a7.5 7.5 0 1 1-2.2-5.3M19.5 4v4.5H15"
    const val Plus = "M12 5v14M5 12h14"
    /** An arrow out of a box: this opens Android's settings. */
    const val Outside = "M14 4h6v6M20 4l-9 9M18 14v5a1 1 0 0 1-1 1H5a1 1 0 0 1-1-1V7a1 1 0 0 1 1-1h5"
    const val Key = "M8 14a4 4 0 1 1 3.5-6h8.5v3h-2v3h-3v-3h-3.5A4 4 0 0 1 8 14zM7 10.5v.5"
    const val Calculator = "M6 3h12v18H6zM9 7h6M9 12h.5M12 12h.5M15 12h.5M9 16h.5M12 16h.5M15 16h.5"
    const val Camera = "M4 7h3.5l1.5-2h6l1.5 2H20v12H4zM12 10a3.5 3.5 0 1 1 0 7 3.5 3.5 0 0 1 0-7z"
    const val Folder = "M3 6.5A1.5 1.5 0 0 1 4.5 5H9l2 2.5h8.5A1.5 1.5 0 0 1 21 9v9.5a1.5 1.5 0 0 1-1.5 1.5h-15A1.5 1.5 0 0 1 3 18.5z"
    const val Note = "M6 3h12v18H6zM9 8h6M9 12h6M9 16h3"
    /** A drop of paint. */
    const val Look = "M12 3.5c3.5 4 6 7 6 10.5a6 6 0 0 1-12 0c0-3.5 2.5-6.5 6-10.5zM9 14.5a3 3 0 0 0 3 3"
}

private val blue = rgb(0x3F8FD8)
private val violet = rgb(0x9C5BD6)
private val green = rgb(0x2E8B57)
private val grey = rgb(0x7D8590)
private val amber = rgb(0xD08A2E)

// Amber and green as words: dark or light enough to read on a card.
private val Theme.sharedText: Color get() = if (isDark) rgb(0xE5AE5C) else rgb(0x8F5A10)
private val Theme.closedText: Color get() = if (isDark) rgb(0x7CC79A) else rgb(0x23704A)

// The pages whose list of apps follows their facts.
private val appListsLast = setOf(PhoneSetting.Storage, PhoneSetting.MobileData, PhoneSetting.Battery)

// The storage's parts, in the order of [StorageParts.named]: apps, pictures, videos, audio,
// other files, the system.
private val partColours = listOf(rgb(0x3F8FD8), rgb(0x2E8B57), rgb(0x9C5BD6), rgb(0xD08A2E), rgb(0x4FA3A0), grey)


private fun iconOf(setting: PhoneSetting): String = when (setting) {
    PhoneSetting.Wifi -> SettingsIcons.Wifi
    PhoneSetting.Bluetooth -> SettingsIcons.Bluetooth
    PhoneSetting.MobileData -> SettingsIcons.MobileData
    PhoneSetting.AirplaneMode -> SettingsIcons.Airplane
    PhoneSetting.Nfc -> SettingsIcons.Nfc
    PhoneSetting.Location -> SettingsIcons.Location
    PhoneSetting.Volume -> AppIcons.Volume
    PhoneSetting.Sound -> SettingsIcons.Vibration
    PhoneSetting.DoNotDisturb -> SettingsIcons.DoNotDisturb
    PhoneSetting.Brightness -> SettingsIcons.Brightness
    PhoneSetting.DarkMode -> SettingsIcons.Moon
    PhoneSetting.Battery -> SettingsIcons.Battery
    PhoneSetting.Storage -> SettingsIcons.Storage
    PhoneSetting.Language -> SettingsIcons.Globe
    PhoneSetting.Keyboard -> SettingsIcons.Keyboard
    PhoneSetting.DateAndTime -> AppIcons.Clock
    PhoneSetting.About -> SettingsIcons.Info
    PhoneSetting.Sim -> SettingsIcons.Sim
    PhoneSetting.Accessibility -> SettingsIcons.Accessibility
    PhoneSetting.SoftwareUpdate -> SettingsIcons.Update
    PhoneSetting.LockScreen -> SettingsIcons.Shield
    PhoneSetting.Privacy -> SettingsIcons.Eye
    PhoneSetting.Accounts -> AppIcons.Contacts
    PhoneSetting.DefaultApps -> SettingsIcons.Tiles
    PhoneSetting.Notifications -> SettingsIcons.Bell
    PhoneSetting.Permissions -> AppIcons.Lock
    PhoneSetting.AllApps -> SettingsIcons.Rows
    PhoneSetting.Everything -> SettingsIcons.Sliders
}

private fun tintOf(group: SettingsGroup): Color = when (group) {
    SettingsGroup.Connections -> blue
    SettingsGroup.SoundAndDisplay -> violet
    SettingsGroup.Phone -> green
    SettingsGroup.Security -> amber
    SettingsGroup.Apps -> grey
}

private fun iconOf(role: AppRole): String = when (role.role) {
    AppRole.HOME -> AppIcons.Home
    AppRole.DIALER -> AppIcons.Call
    else -> AppIcons.Chat
}

private fun iconOf(switch: AppSwitch): String = when (switch.store) {
    "calculator" -> SettingsIcons.Calculator
    "camera" -> SettingsIcons.Camera
    "files" -> SettingsIcons.Folder
    else -> SettingsIcons.Note
}

/** The name of a group of settings, over its [card]. */
internal fun ParentElement.heading(title: String) = groupHeading(title)

/** Rows that share a card; the lines between them come from the gap, through which the window shows. */
internal fun ParentElement.card(rows: Div.() -> Unit) = div {
    col(); gap(1.px); mx(16.px); flexNone(); overflowHidden(); drop(20f)
    rows()
}

/**
 * The settings app (APPS-ROADMAP.md, W9): a search, the system's settings people change most
 * under their headings, each with its state, then the roles the kpui apps can hold and the
 * apps' own switches. A tap on a setting opens kpui's own page for it where there is one
 * (SETTINGS-ROADMAP.md), with what can be changed there, and otherwise the system's page,
 * which the row's arrow announces. With [shell], on a desktop with kpui's shell, the page of the
 * apps' look says that they have the shell's, and can turn that off.
 */
class SettingsView(val model: SettingsModel, val themes: Themes = settingsThemes(), private val shell: FollowedLook? = null) : View() {
    // Wishes and bugs, as an issue of the project (Feedback.kt).
    private val feedback = FeedbackButton("Settings")

    private val appScroll = ScrollHandle()

    // What is asked before a schedule is removed, or left with something changed.
    private var asking: Confirmation? by state(null)

    /** Leaves the schedule's page; one with something changed asks first. */
    private fun leaveSchedule() = leaving { model.closeSchedule() }

    // The list is beside the schedule on a tablet: what is chosen there leaves it too.
    private fun leaving(go: () -> Unit) {
        if (model.nav.top !is SettingsScreen.Schedule || !model.draftChanged) go()
        else asking = discardChanges(if (model.draft?.id.isNullOrEmpty()) "The new schedule is not saved yet." else "What you changed is not saved yet.", go)
    }

    override fun render(): Element = surface(themes) {
        val beside = sideBySide()
        bg(theme.palette.window)
        if (beside) {
            row()
            listHalf { list() }
        } else {
            col(); pageColumn()
        }
        confirmDialog(asking, onClose = { asking = null })
        navHost(
            model.nav, style = { minW(0.px) },
            back = { if (model.nav.top is SettingsScreen.Schedule) leaveSchedule() else model.nav.pop(); true },
        ) { screen ->
            col(); bg(theme.palette.window)
            if (beside) pageColumn(within = besideWidth())
            when (screen) {
                SettingsScreen.List -> if (beside) nothingOpen(SettingsIcons.Sliders, "Choose a setting.") else list()
                is SettingsScreen.Page -> page(screen.setting)
                is SettingsScreen.Unlock -> unlock(screen.grant)
                is SettingsScreen.App -> appPage(screen.id)
                is SettingsScreen.Tones -> tonesPage(screen.kind)
                is SettingsScreen.Schedule -> schedulePage()
                is SettingsScreen.Check -> screen(bar = { header(screen.check.title) }) { room -> checkBody(screen.check, room) }
                is SettingsScreen.Access -> screen(bar = { header(screen.kind.title) }) { room -> accessBody(screen.kind, room) }
                SettingsScreen.Look -> screen(bar = { header("Shape and colour", first = true) }) { room ->
                    val top = topNotices(room) { shell?.let { followSwitch(it, "Like the desktop", "The shape and the colour picked in the settings of kpui's shell.") } }
                    if (shell == null || shell.picksItself) div { col(); flex1(); minH(0.px); lookPage(top = top) }
                }
            }
        }
    }

    private fun Div.list() {
        // The title and the search stay at the top, the settings run on under them and the
        // status bar (docs/LOOK.md, "The top is the page's").
        val title = titleHeight()
        underTop(height = (title + SEARCH_ROW).px, bar = {
            div {
                // The default apps' header (docs/LOOK.md): 60 px, a 24 px title in Medium.
                row(); itemsCenter(); h(title.px); px(12.px); gap(6.px); flexNone(); awayWhileTyping()
                topTitle("Settings")
                topActions { child(feedback) }
            }
            div {
                px(12.px); pb(8.px); flexNone()
                searchPill(model.query, "Search settings", "settings-search") { model.query = it }
            }
        }) { room -> listBody(room) }
    }

    private fun Div.listBody(room: Px) {
        val top = topNotices(room) { missingNote() }
        div {
            id("settings-page"); col(); flex1(); minH(0.px); overflowYScroll(); pt(top); pb(24.px); scrollPadding(top = top)
            val matches = model.matches
            if (matches != null) results(matches) else everything()
        }
    }

    private fun Div.missingNote() {
        val palette = theme.palette
        val missing = model.missing ?: return
        div {
            id("missing"); row(); itemsCenter(); gap(12.px); mx(16.px); mb(8.px); pl(16.px); pr(8.px); py(8.px); flexNone()
            drop(16f); bg(palette.surface)
            text("This phone has no page for ${missing.title}.") { flex1(); size(13.px); color(palette.textMuted) }
            if (missing != PhoneSetting.Everything) {
                button("All settings", ButtonVariant.Ghost) { id("missing-all"); onClick { model.open(PhoneSetting.Everything) } }
            }
        }
    }

    // A screen's header with a way back; one opened [first], right from the list, needs none
    // while the list is beside it.
    private fun Div.header(title: String, first: Boolean = false) {
        topBar(title, onBack = if (first && sideBySide()) null else ({ model.nav.pop() }))
    }

    /**
     * A page under its [bar]: what [content] shows runs on under it and the status bar
     * (docs/LOOK.md, "The top is the page's"); its scroll container leaves the room it gets.
     */
    private fun Div.screen(bar: Div.() -> Unit, shade: Color? = null, content: Div.(room: Px) -> Unit) =
        underTop(height = titleHeight().px, shade = shade, bar = bar, content = content)

    /** A [note] alone on a page, below its bar. */
    private fun Div.noteBelow(room: Px, key: String, words: String) = div { col(); flexNone(); pt(room); note(key, words) }

    /** [setting]'s own page: its knobs, what they wait for, its facts, and the system's page. */
    private fun Div.page(setting: PhoneSetting) {
        // The apps are looked through by their names: that field stays at the top, as the settings' own does.
        val searches = setting == PhoneSetting.AllApps
        underTop(height = (titleHeight() + if (searches) SEARCH_ROW else 0f).px, bar = {
            header(setting.title, first = true)
            if (searches) div {
                px(12.px); pb(8.px); flexNone()
                searchPill(model.appQuery, "Search apps", "apps-search") { model.appQuery = it }
            }
        }) { room -> pageBody(setting, room) }
    }

    private fun Div.pageBody(setting: PhoneSetting, room: Px) {
        val palette = theme.palette
        val state = model.phone
        // Beside the list it stands there.
        val top = topNotices(room) { if (!sideBySide()) missingNote() }
        div {
            id("page-${setting.name}"); col(); flex1(); minH(0.px); overflowYScroll(); pb(24.px); pt((top.value + 4f).px); scrollPadding(top = top)
            val knobs = model.knobs(setting)
            // One note per grant the page waits for, above what it unlocks.
            val waiting = knobs.mapNotNull { (model.control(it) as? Control.After)?.grant }.distinct()
            for (grant in waiting) {
                div {
                    id("needs-${grant.name}"); row(); itemsCenter(); gap(14.px); mx(16.px); mb(12.px); px(16.px); py(12.px)
                    flexNone(); cursorPointer(); drop(20f); bg(theme.palette.accent.withAlpha(0.12f))
                    active { bg(theme.palette.accent.withAlpha(0.2f)) }
                    onClick { model.nav.push(SettingsScreen.Unlock(grant)) }
                    icon(SettingsIcons.Key) { size(20.px); stroke(1.8f); color(theme.palette.accent) }
                    div {
                        col(); flex1(); minW(0.px)
                        text("Change this here") { size(15.px) }
                        // Shizuku keeps its name and is gone after a restart, so no "once" there.
                        text(if (grant == Grant.Shell) "Needs Shizuku, running" else "Needs ${grant.title.lowercase()}, once") { size(12.px); color(palette.textMuted) }
                    }
                    icon(SettingsIcons.Chevron) { size(18.px); stroke(1.8f); color(palette.textMuted) }
                }
            }
            val refused = model.refused
            if (refused != null && refused.page == setting) {
                text("Android did not take the change to ${refused.title.lowercase()}.") {
                    px(24.px); pb(8.px); size(13.px); color(palette.danger)
                }
            }
            val choices = knobs.filter { it.kind == KnobKind.Choice }
            val rest = knobs - choices.toSet()
            if (rest.isNotEmpty()) card { for (knob in rest) knobRow(knob, state) }
            for (knob in choices) {
                heading(knob.title)
                card { choiceRows(knob, state) }
            }
            if (setting == PhoneSetting.LockScreen) {
                state.lockEditor?.let { editor -> lockShortcuts(editor) }
                state.sideKeyStartsKpui?.let { starts -> sideKey(starts) }
            }
            // The lists of apps (the biggest, the busiest, those using data) follow the page's
            // facts; the other lists lead.
            if (model.hasList(setting) && setting !in appListsLast) lists(setting)
            val facts = state.facts(setting)
            if (facts.isNotEmpty()) {
                if (knobs.isNotEmpty()) heading("About it")
                card {
                    for ((name, value) in facts) {
                        div {
                            id("fact-$name"); row(); itemsCenter(); gap(12.px); px(16.px); py(12.px); minH(48.px); bg(palette.surface)
                            text(name) { flex1(); size(15.px) }
                            text(value) { size(14.px); color(palette.textMuted) }
                        }
                    }
                }
            }
            if (setting == PhoneSetting.Storage && model.hasList(setting)) {
                model.storageParts?.let { storageParts(it, state.storageTotal, state.storageFree) }
                caches()
                biggestApps()
            }
            if (setting == PhoneSetting.MobileData && model.hasList(setting)) {
                usedApps(
                    "data", "Mobile data, last $DATA_DAYS days", model.dataApps,
                    "With usage access, this page shows which apps used the most mobile data.",
                    "No app used mobile data in that time.",
                ) { formatSize(it.mobileBytes) }
            }
            if (setting == PhoneSetting.Battery && model.hasList(setting)) {
                usedApps(
                    "busy", "Used the longest today", model.busiestApps,
                    "With usage access, this page shows which apps were used the longest today.",
                    "No app was on the screen today yet.",
                ) { formatUse(it.todayMillis) }
                if (!model.needsUsageAccess) {
                    text("Android tells only itself how much battery each app drew; the time on screen is the nearest an app may read.") {
                        px(24.px); pt(8.px); size(12.px); color(palette.textMuted); lineHeight(1.35f)
                    }
                }
            }
            div { h(16.px); flexNone() }
            card { outsideRow(setting) }
        }
    }

    private fun ParentElement.knobRow(knob: Knob, state: PhoneState) {
        val palette = theme.palette
        val here = model.control(knob) == Control.Here
        val value = state.value(knob)
        when (knob.kind) {
            KnobKind.Switch -> div {
                id("knob-${knob.name}"); row(); itemsCenter(); gap(14.px); px(16.px); py(10.px); minH(56.px); bg(palette.surface)
                if (here) {
                    cursorPointer()
                    active { bg(palette.surfacePressed) }
                    onClick { model.change(knob, if (value == 1) 0 else 1) }
                }
                text(knob.title) { flex1(); size(15.px); if (!here) color(palette.textMuted) }
                switch(value == 1, enabled = here, style = { id("toggle-${knob.name}") }) { model.change(knob, if (it) 1 else 0) }
            }
            KnobKind.Level -> div {
                id("knob-${knob.name}"); col(); gap(4.px); px(16.px); pt(12.px); pb(8.px); bg(palette.surface)
                div {
                    row(); itemsCenter()
                    text(knob.title) { flex1(); size(15.px); if (!here) color(palette.textMuted) }
                    if (value != null) text("$value%") { size(13.px); color(palette.textMuted) }
                }
                slider((value ?: 0).toFloat(), 0f..100f, step = 1f, enabled = here, style = { id("slider-${knob.name}") }) {
                    model.change(knob, it.toInt())
                }
            }
            KnobKind.Choice -> {}
        }
    }

    private fun ParentElement.choiceRows(knob: Knob, state: PhoneState) {
        val palette = theme.palette
        val here = model.control(knob) == Control.Here
        val value = state.value(knob)
        knob.choices.forEachIndexed { index, choice ->
            div {
                id("choice-${knob.name}-$index"); row(); itemsCenter(); gap(14.px); px(16.px); py(10.px); minH(52.px); bg(palette.surface)
                if (here) {
                    cursorPointer()
                    active { bg(palette.surfacePressed) }
                    onClick { model.change(knob, index) }
                }
                text(choice) { flex1(); size(15.px); if (!here) color(palette.textMuted) }
                radio(value == index, enabled = here) { model.change(knob, index) }
            }
        }
    }

    /**
     * The way to the shortcuts at the bottom of the lock screen. Only the maker's editor changes
     * them, and only it knows what they are, so this says how and not what.
     */
    private fun ParentElement.lockShortcuts(editor: LockEditor) {
        heading("Shortcuts at the bottom")
        if (editor.on) {
            makersPage(
                "lock-editor", "Choose them on Samsung's page",
                "Tap Edit lock screen at its end, then a shortcut, and choose kpui Phone or kpui Camera. " +
                    "Unlike Samsung's camera, they open only once the phone is unlocked.",
            ) { model.openLockEditor() }
        } else {
            makersPage(
                "lock-editor", "Samsung's editor is turned off",
                "The shortcuts can only be changed with Samsung's app \"${editor.name}\". Turn it on there, then come back here.",
            ) { model.openLockEditor() }
        }
    }

    /** A tinted row that leads to a page of the phone's maker, and says what to do there. */
    private fun ParentElement.makersPage(key: String, title: String, what: String, open: () -> Unit) {
        val palette = theme.palette
        div {
            id(key); row(); itemsCenter(); gap(14.px); mx(16.px); mb(12.px); px(16.px); py(12.px)
            flexNone(); cursorPointer(); drop(20f); bg(palette.accent.withAlpha(0.12f))
            active { bg(palette.accent.withAlpha(0.2f)) }
            onClick { open() }
            div {
                col(); flex1(); minW(0.px)
                text(title) { size(15.px) }
                text(what) { size(12.px); color(palette.textMuted); lineHeight(1.35f) }
            }
            outsideIcon()
        }
    }

    /**
     * What the side key opens pressed twice: an app of kpui's, through the launcher, once the
     * maker's page has the key start it ([SideKeyApp]).
     */
    private fun ParentElement.sideKey(startsKpui: Boolean) {
        val palette = theme.palette
        heading("Side key, pressed twice")
        if (!startsKpui) {
            makersPage("sidekey-setup", "Let it start kpui", "On Samsung's page choose Apps, then kpui Launcher. It opens what is chosen here.") {
                model.openSideKey()
            }
        }
        card {
            for (app in SideKeyApp.entries) {
                div {
                    id("sidekey-${app.name}"); row(); itemsCenter(); gap(14.px); px(16.px); py(10.px); minH(52.px); bg(palette.surface)
                    cursorPointer()
                    active { bg(palette.surfacePressed) }
                    onClick { model.choose(app) }
                    text(app.title) { flex1(); size(15.px) }
                    radio(model.sideKey == app) { model.choose(app) }
                }
            }
        }
    }

    // The way out to the system's page, said as such.
    private fun ParentElement.outsideRow(setting: PhoneSetting) {
        val palette = theme.palette
        div {
            id("outside-${setting.name}"); row(); itemsCenter(); gap(14.px); px(16.px); py(10.px); minH(56.px)
            cursorPointer(); bg(palette.surface)
            active { bg(palette.surfacePressed) }
            onClick { model.open(setting) }
            text("More in Android's settings") { flex1(); size(15.px) }
            icon(SettingsIcons.Outside) { size(18.px); stroke(1.8f); color(palette.textMuted) }
        }
    }

    // A line of explanation over a list, with an action where there is one.
    private fun ParentElement.note(key: String, words: String, action: String? = null, onAction: () -> Unit = {}) {
        val palette = theme.palette
        div {
            id(key); col(); gap(8.px); mx(16.px); mb(12.px); px(16.px); py(12.px); flexNone(); drop(20f); bg(palette.surface)
            text(words) { size(14.px); color(palette.textMuted); lineHeight(1.35f) }
            if (action != null) button(action) { id("$key-action"); onClick { onAction() } }
        }
    }

    // A row of a list: [title] over [detail], tapped for [onTap], with [trailing] at its end; [danger] is for one that deletes.
    private fun ParentElement.listRow(key: String, title: String, detail: String?, onTap: (() -> Unit)?, danger: Boolean = false, trailing: Div.() -> Unit = {}) {
        val palette = theme.palette
        div {
            id(key); row(); itemsCenter(); gap(14.px); px(16.px); py(10.px); minH(56.px); bg(palette.surface)
            if (onTap != null) {
                cursorPointer()
                active { bg(palette.surfacePressed) }
                onClick { onTap() }
            }
            div {
                col(); flex1(); minW(0.px)
                text(title) { size(15.px); ellipsis(); if (danger) color(palette.danger) }
                if (detail != null) text(detail) { size(12.px); color(palette.textMuted) }
            }
            trailing()
        }
    }

    private fun Div.outsideIcon() = icon(SettingsIcons.Outside) { size(18.px); stroke(1.8f); color(theme.palette.textMuted) }

    /** What [setting]'s page lists: networks, devices, kinds of notification, permissions, apps. */
    private fun Div.lists(setting: PhoneSetting) {
        when (setting) {
            PhoneSetting.Wifi -> wifiList()
            PhoneSetting.Bluetooth -> deviceList()
            PhoneSetting.Notifications -> notificationList()
            PhoneSetting.Permissions -> permissionList()
            PhoneSetting.AllApps -> appList()
            PhoneSetting.Sound -> toneRows()
            PhoneSetting.DoNotDisturb -> scheduleList()
            PhoneSetting.Privacy -> privacyList()
            else -> {}
        }
    }

    // What the phone shares and which apps may know what, each leading to a page of its own.
    private fun Div.privacyList() {
        val palette = theme.palette
        val readings = model.privacy
        if (readings == null) {
            note("privacy-reading", "Reading what the phone shares.")
            return
        }
        if (readings.isNotEmpty()) {
            text(privacySummary(readings)) { px(24.px); size(20.px); weight(FontWeight.Medium); flexNone() }
            text("kpui looks only while this page is open. It keeps nothing of it and sends it nowhere.") {
                px(24.px); pt(4.px); size(13.px); color(palette.textMuted); lineHeight(1.35f)
            }
            heading("What the phone shares")
            card {
                for (reading in readings) {
                    listRow("check-${reading.check.name}", reading.check.title, null, onTap = { model.nav.push(SettingsScreen.Check(reading.check)) }) {
                        verdict(reading)
                        chevron()
                    }
                }
            }
        }
        val access = model.access ?: return
        heading("Which apps may use")
        card {
            for (kind in AccessKind.entries) {
                val count = access[kind].orEmpty().size
                val words = if (count == 0) "No app" else if (count == 1) "1 app" else "$count apps"
                listRow("access-${kind.name}", kind.title, null, onTap = { model.nav.push(SettingsScreen.Access(kind)) }) {
                    text(words) { size(13.px); color(palette.textMuted); flexNone() }
                    chevron()
                }
            }
        }
        text("Apps without an icon, such as Google Play services, are not counted: Android hides them from kpui.") {
            px(24.px); pt(8.px); size(12.px); color(palette.textMuted); lineHeight(1.35f)
        }
    }

    private fun privacySummary(readings: List<PrivacyReading>): String {
        val open = readings.count { it.verdict == PrivacyVerdict.Open }
        return if (open == 0) "Nothing found that is shared" else "$open of ${readings.size} share something"
    }

    private fun Div.verdict(reading: PrivacyReading) = text(reading.says) {
        // As wide as it needs, but a server's long name leaves the title its room.
        maxW(170.px); size(13.px); ellipsis()
        color(when (reading.verdict) {
            PrivacyVerdict.Open -> theme.sharedText
            PrivacyVerdict.Closed -> theme.closedText
            PrivacyVerdict.Unsaid -> theme.palette.textMuted
        })
    }

    private fun Div.chevron() = icon(SettingsIcons.Chevron) { size(18.px); stroke(1.8f); color(theme.palette.textMuted) }

    /** What [check] shares, what changes without it, and the way to its switch. */
    private fun Div.checkBody(check: PrivacyCheck, room: Px) {
        val palette = theme.palette
        val reading = model.privacy?.firstOrNull { it.check == check }
        div {
            id("check-page"); col(); flex1(); minH(0.px); overflowYScroll(); pt((room.value + 4f).px); pb(24.px); scrollPadding(top = room)
            text(check.what) { px(24.px); pb(16.px); size(15.px); lineHeight(1.4f) }
            if (reading != null) card { listRow("check-state", "Now", null, onTap = null) { verdict(reading) } }
            if (reading?.verdict == PrivacyVerdict.Unsaid) {
                text("Android tells this only to apps with more rights. kpui does not ask for them just to look; the page below shows it.") {
                    px(24.px); pt(8.px); size(12.px); color(palette.textMuted); lineHeight(1.35f)
                }
            }
            heading(if (check == PrivacyCheck.PrivateDns) "With one of your choice" else "Without it")
            text(check.without) { px(24.px); size(15.px); lineHeight(1.4f) }
            heading("On Android's page")
            text(check.where) { px(24.px); pb(16.px); size(15.px); lineHeight(1.4f) }
            if (check == PrivacyCheck.PrivateDns) {
                card {
                    for (provider in DnsProvider.european) {
                        listRow("dns-${provider.host}", provider.name, "${provider.host}\n${provider.detail}", onTap = null) {
                            button("Copy", ButtonVariant.Ghost) { id("copy-${provider.host}"); onClick { it.window.clipboardText = provider.host } }
                        }
                    }
                }
                div { h(16.px); flexNone() }
            }
            card { listRow("check-open", "Open Android's page", null, onTap = { model.openCheck(check) }) { outsideIcon() } }
        }
    }

    /** The apps that are allowed [kind], each leading to its page in Android, where it is taken back. */
    private fun Div.accessBody(kind: AccessKind, room: Px) {
        val palette = theme.palette
        val apps = model.access?.get(kind)
        if (apps.isNullOrEmpty()) {
            noteBelow(room, "access-none", if (apps == null) "Reading what the apps may use." else "No app with an icon may use this.")
            return
        }
        div {
            id("access-page"); col(); flex1(); minH(0.px); overflowYScroll(); pt((room.value + 4f).px); pb(24.px); scrollPadding(top = room)
            text("Tap an app, then Permissions, to take it back.") { px(24.px); pb(12.px); size(13.px); color(palette.textMuted) }
            card {
                // Those that may always come first: they are the ones to think about.
                for ((app, always) in apps.sortedByDescending { it.always }) {
                    div {
                        id("access-app-${app.id}"); row(); itemsCenter(); gap(14.px); px(16.px); py(8.px); minH(56.px); cursorPointer(); bg(palette.surface)
                        active { bg(palette.surfacePressed) }
                        onClick { model.openApp(app) }
                        appIcon(app, 36)
                        div {
                            col(); flex1(); minW(0.px)
                            text(app.label) { size(15.px); ellipsis() }
                            if (always) text("Also while it is closed") { size(12.px); color(theme.sharedText) }
                        }
                        outsideIcon()
                    }
                }
            }
        }
    }

    // The sound page's three sounds, each with the one set, leading to its list.
    private fun Div.toneRows() {
        val palette = theme.palette
        heading("Sounds")
        card {
            for (kind in ToneKind.entries) {
                div {
                    id("tone-${kind.name}"); row(); itemsCenter(); gap(14.px); px(16.px); py(10.px); minH(56.px)
                    cursorPointer(); bg(palette.surface)
                    active { bg(palette.surfacePressed) }
                    onClick { model.openTones(kind) }
                    div {
                        col(); flex1(); minW(0.px)
                        text(kind.title) { size(15.px) }
                        val set = model.tonesSet[kind]
                        if (set != null) text(toneTitle(set)) { size(12.px); color(palette.textMuted); ellipsis() }
                    }
                    icon(SettingsIcons.Chevron) { size(18.px); stroke(1.8f); color(palette.textMuted) }
                }
            }
        }
    }

    // kpui's own Do not disturb schedules, each switched on and off in place, and a new one.
    private fun Div.scheduleList() {
        val palette = theme.palette
        heading("Schedules")
        val schedules = model.schedules
        if (schedules == null) {
            if (Grant.DoNotDisturb !in model.grants) {
                note(
                    "schedules-needs",
                    "With Do not disturb access, kpui keeps schedules of its own: quiet nights, quiet mornings at work.",
                    "Allow it",
                ) { model.nav.push(SettingsScreen.Unlock(Grant.DoNotDisturb)) }
            }
            return
        }
        if (model.scheduleRefused) {
            text("Android did not take the change to the schedule.") { px(24.px); pb(8.px); size(13.px); color(palette.danger) }
        }
        card {
            for (schedule in schedules) {
                listRow("schedule-${schedule.id}", schedule.name, "${schedule.summary} · ${schedule.quiet.title}", onTap = { model.openSchedule(schedule) }) {
                    switch(schedule.enabled, style = { id("schedule-switch-${schedule.id}") }) { on -> model.switchSchedule(schedule, on) }
                }
            }
            listRow("schedule-new", "Add a schedule", null, onTap = { model.openSchedule(null) }) {
                icon(SettingsIcons.Plus) { size(18.px); stroke(1.8f); color(palette.textMuted) }
            }
        }
        text("kpui switches them on and off at their times; Android lists them among its own modes, as kpui's.") {
            px(24.px); pt(8.px); size(12.px); color(palette.textMuted); lineHeight(1.35f)
        }
    }

    /** One schedule to change: its name, days, start and end on a dial, and what it lets through. */
    private fun Div.schedulePage() {
        val draft = model.draft
        val new = draft == null || draft.id.isEmpty()
        screen(bar = {
            div {
                row(); itemsCenter(); h(HEADER.px); px(12.px); gap(6.px); flexNone()
                topHeading(back = {
                    iconButton(AppIcons.Back, "Back") { id("back"); size(44.px); p(10.px); onClick { leaveSchedule() } }
                }) { text(if (new) "New schedule" else "Schedule") { size(20.px); weight(FontWeight.Medium); ellipsis(); role(Role.Heading) } }
                // The page's one way on, where every editor has it.
                button("Save", ButtonVariant.Primary, enabled = draft != null && draft.days != 0) { id("schedule-save"); onClick { model.saveSchedule() } }
            }
        }) { room -> scheduleBody(room) }
    }

    private fun Div.scheduleBody(room: Px) {
        val palette = theme.palette
        val draft = model.draft
        val new = draft == null || draft.id.isEmpty()
        if (draft == null) {
            noteBelow(room, "schedule-reading", "Reading the schedule.")
            return
        }
        div {
            id("schedule"); col(); flex1(); minH(0.px); overflowYScroll(); pb(24.px); pt((room.value + 4f).px); scrollPadding(top = room)
            if (model.scheduleRefused) {
                text("Android did not take this schedule.") { px(24.px); pb(8.px); size(13.px); color(palette.danger) }
            }
            card {
                div {
                    px(16.px); py(10.px); bg(palette.surface)
                    textField(draft.name, placeholder = "Name", style = { id("schedule-name") }) { name ->
                        model.changeDraft { it.copy(name = name.replace('\n', ' ')) }
                    }
                }
            }
            heading("Days")
            div {
                id("schedule-days"); row(); justifyBetween(); px(24.px); flexNone()
                for (day in 0..6) {
                    val on = draft.on(day)
                    div {
                        id("schedule-day-$day"); w(40.px); h(40.px); row(); center(); roundedFull(); cursorPointer(); flexNone()
                        label(QuietSchedule.WEEKDAY_NAMES[day])
                        if (on) bg(palette.accent) else border(1.px, palette.border)
                        onClick { model.changeDraft { it.copy(days = it.days xor (1 shl day)) } }
                        text(QuietSchedule.WEEKDAY_LETTERS[day]) {
                            size(14.px); weight(FontWeight.Medium); color(if (on) palette.onAccent else palette.text)
                        }
                    }
                }
            }
            if (draft.days == 0) {
                text("Pick a day at least: a schedule on no day is not kept.") { px(24.px); pt(8.px); size(12.px); color(palette.textMuted) }
            }
            heading("Time")
            div {
                row(); gap(8.px); px(16.px); flexNone()
                chip("Starts ${QuietSchedule.clockTime(draft.start)}", selected = !model.draftEnd) {
                    id("schedule-start"); cursorPointer(); onClick { model.pickDraftTime(end = false) }
                }
                val next = if (draft.overnight) " next day" else ""
                chip("Ends ${QuietSchedule.clockTime(draft.end)}$next", selected = model.draftEnd) {
                    id("schedule-end"); cursorPointer(); onClick { model.pickDraftTime(end = true) }
                }
            }
            val minutes = if (model.draftEnd) draft.end else draft.start
            timePicker(
                minutes / 60, minutes % 60, model.draftPart, onPartChange = { model.draftPart = it },
                dialSize = 260.px, style = { selfCenter(); mt(16.px) },
            ) { hour, minute -> model.setDraftTime(hour, minute) }
            heading("Lets through")
            card {
                for (quiet in Quiet.entries.drop(1)) {
                    div {
                        id("schedule-quiet-${quiet.name}"); row(); itemsCenter(); gap(14.px); px(16.px); py(10.px); minH(52.px)
                        cursorPointer(); bg(palette.surface)
                        active { bg(palette.surfacePressed) }
                        onClick { model.changeDraft { it.copy(quiet = quiet) } }
                        text(quiet.title) { flex1(); size(15.px) }
                        radio(draft.quiet == quiet) { model.changeDraft { it.copy(quiet = quiet) } }
                    }
                }
            }
            if (!new) deleteButton("Remove schedule", "schedule-remove", style = { mx(16.px); mt(20.px) }) {
                asking = Confirmation("Remove this schedule?", "Do not disturb no longer goes on by itself at its times.", "Remove") { model.removeSchedule() }
            }
        }
    }

    private fun toneTitle(tone: Tone): String = if (tone.id == Tone.SILENT) "Silent" else tone.title

    /** The sounds for [kind]: a tap plays one and sets it, as the system's own list does. */
    private fun Div.tonesPage(kind: ToneKind) = screen(bar = { topBar(kind.title, onBack = { model.closeTones() }) }) { room -> tonesBody(kind, room) }

    private fun Div.tonesBody(kind: ToneKind, room: Px) {
        val palette = theme.palette
        div {
            id("tones-${kind.name}"); col(); flex1(); minH(0.px); overflowYScroll(); pb(24.px); pt((room.value + 4f).px); scrollPadding(top = room)
            val change = model.toneChange
            if (change is Change.Needs) {
                note("tones-needs", "The sound played, but Android lets kpui set it only with ${change.grant.title.lowercase()}.", "Allow it") {
                    model.nav.push(SettingsScreen.Unlock(change.grant))
                }
            } else if (change != null) {
                text("Android did not take this sound.") { px(24.px); pb(8.px); size(13.px); color(palette.danger) }
            }
            val tones = model.tones
            if (tones.isEmpty()) {
                note("tones-none", "Reading the sounds this phone offers.")
                return@div
            }
            val set = model.tonePicked?.takeIf { model.toneChange == null } ?: model.tonesSet[kind]
            card {
                for (tone in listOf(Tone(Tone.SILENT, "Silent")) + tones) {
                    div {
                        id("tone-pick-${tone.title}"); row(); itemsCenter(); gap(14.px); px(16.px); py(10.px); minH(52.px)
                        // The list is long (a hundred sounds on a Pixel): it opens on the one set,
                        // as the system's own list does.
                        revealOnShow(set?.id == tone.id)
                        cursorPointer(); bg(palette.surface)
                        active { bg(palette.surfacePressed) }
                        onClick { model.pickTone(kind, tone) }
                        text(tone.title) { flex1(); minW(0.px); size(15.px); ellipsis() }
                        radio(set?.id == tone.id) { model.pickTone(kind, tone) }
                    }
                }
            }
        }
    }

    private fun Div.wifiList() {
        val palette = theme.palette
        model.wifiDetails?.let { details ->
            heading("This network")
            card {
                for ((name, value) in details.facts) {
                    div {
                        id("wifi-$name"); row(); itemsCenter(); gap(12.px); px(16.px); py(12.px); minH(48.px); bg(palette.surface)
                        text(name) { flex1(); size(15.px) }
                        text(value) { size(14.px); color(palette.textMuted); ellipsis() }
                    }
                }
            }
            div { h(12.px); flexNone() }
        }
        when (val wifi = model.wifi) {
            WifiScan.Unknown -> {}
            WifiScan.Off -> note("wifi-off", "The Wi-Fi is off. Android lets only its own panel turn it on: \"More in Android's settings\" below.")
            WifiScan.NeedsLocation -> note(
                "wifi-location",
                "Android shows the networks around only to an app that may use the location.",
                "Allow location",
            ) { model.allow(PermissionGroup.Location) }
            WifiScan.LocationOff -> if (model.control(Knob.LocationOn) == Control.Here) {
                note("wifi-location-off", "Android shows the networks around only while location is on.", "Turn location on") {
                    model.change(Knob.LocationOn, 1)
                }
            } else {
                note("wifi-location-off", "Android shows the networks around only while location is on.")
            }
            is WifiScan.Found -> {
                div {
                    row(); itemsCenter(); pl(24.px); pr(16.px); pt(4.px); flexNone()
                    groupTitle("Networks here").flex1()
                    button("Scan again", ButtonVariant.Ghost) { id("wifi-scan"); onClick { model.scanWifi() } }
                }
                if (wifi.networks.isEmpty()) {
                    note("wifi-none", "No networks in reach.")
                } else {
                    card {
                        for (network in wifi.networks) {
                            val detail = listOfNotNull(
                                "Connected".takeIf { network.connected },
                                if (network.secured) "Secured" else "Open",
                            ).joinToString(" · ")
                            listRow("network-${network.name}", network.name, detail, onTap = { model.open(PhoneSetting.Wifi) }) {
                                icon(SettingsIcons.Wifi) {
                                    size(20.px); stroke(1.8f)
                                    color(if (network.connected) theme.palette.accent else theme.palette.text.withAlpha(0.35f + 0.65f * network.level / 4f))
                                }
                            }
                        }
                    }
                    text("Joining a network opens Android's Wi-Fi panel: an app may not connect the phone itself.") {
                        px(24.px); pt(8.px); size(12.px); color(theme.palette.textMuted)
                    }
                }
            }
        }
    }

    private fun Div.deviceList() {
        when (val devices = model.devices) {
            Devices.Unknown -> {}
            Devices.NeedsPermission -> {
                // Apart from the switch above it, as the cards are from each other.
                if (model.knobs(PhoneSetting.Bluetooth).isNotEmpty()) div { h(16.px); flexNone() }
                note(
                    "devices-permission",
                    "Android shows the Bluetooth devices only to an app allowed to see devices nearby.",
                    "Allow nearby devices",
                ) { model.allow(PermissionGroup.Nearby) }
            }
            is Devices.Found -> {
                heading("Paired devices")
                if (devices.paired.isEmpty()) {
                    note("devices-none", "Nothing paired yet.")
                } else {
                    card {
                        for (device in devices.paired) {
                            listRow("device-${device.address}", device.name, kindTitle(device.kind), onTap = { model.open(PhoneSetting.Bluetooth) }) { outsideIcon() }
                        }
                    }
                }
                div {
                    row(); itemsCenter(); pl(24.px); pr(16.px); pt(12.px); flexNone()
                    groupTitle("Nearby").flex1()
                    if (model.phone.bluetooth == true) {
                        if (model.searching) button("Stop", ButtonVariant.Ghost) { id("devices-stop"); onClick { model.stopSearch() } }
                        else button("Search", ButtonVariant.Ghost) { id("devices-search"); onClick { model.search() } }
                    }
                }
                when {
                    model.phone.bluetooth != true -> note("devices-off", "Turn Bluetooth on to search for devices.")
                    devices.nearby.isEmpty() -> note("devices-nearby-none", if (model.searching) "Searching…" else "Search to find devices to pair with.")
                    else -> card {
                        for (device in devices.nearby) {
                            listRow("found-${device.address}", device.name, "Tap to pair", onTap = { model.pair(device) })
                        }
                    }
                }
            }
        }
    }

    private fun kindTitle(kind: DeviceKind): String = when (kind) {
        DeviceKind.Headphones -> "Headphones"
        DeviceKind.Speaker -> "Speaker"
        DeviceKind.Watch -> "Watch"
        DeviceKind.Phone -> "Phone"
        DeviceKind.Computer -> "Computer"
        DeviceKind.Car -> "Car"
        DeviceKind.Other -> "Device"
    }

    private fun Div.notificationList() {
        val state = model.notifications ?: return
        when (state.allowed) {
            false -> note("notifications-off", "The kpui apps may not show notifications.", "Allow notifications") {
                model.allow(PermissionGroup.Notifications)
            }
            // Allowed is the rule and needs no sentence; each kind's row leads to Android's page for it.
            true -> {}
            null -> {}
        }
        if (state.channels.isEmpty()) return
        heading("Kinds")
        card {
            for (channel in state.channels) {
                val detail = listOfNotNull(channel.group, channel.state.title).joinToString(" · ")
                listRow("channel-${channel.id}", channel.name, detail, onTap = { model.openChannel(channel) }) { outsideIcon() }
            }
        }
    }

    private fun Div.permissionList() {
        val palette = theme.palette
        text("Giving one back takes effect when kpui next starts: Android allows no sooner.") {
            px(24.px); pb(8.px); size(13.px); color(palette.textMuted)
        }
        card {
            for ((group, state) in model.permissions) {
                val back = group in model.givenBack
                // Allowed is the rule, and "Give back" says it: only what is not allowed gets the words.
                val detail = when {
                    back -> "Given back at the next start"
                    state == PermissionState.Granted -> group.detail
                    else -> "Not allowed · ${group.detail}"
                }
                listRow("permission-${group.name}", group.title, detail, onTap = null) {
                    when {
                        back -> {}
                        state == PermissionState.Granted ->
                            button("Give back", ButtonVariant.Ghost) { id("give-back-${group.name}"); onClick { model.giveBack(group) } }
                        state == PermissionState.DeniedForGood -> div {
                            id("allow-${group.name}"); row(); itemsCenter(); gap(6.px); px(8.px); h(36.px); cursorPointer()
                            onClick { model.allow(group) }
                            text("Allow") { size(14.px) }
                            outsideIcon()
                        }
                        else -> button("Allow", ButtonVariant.Ghost) { id("allow-${group.name}"); onClick { model.allow(group) } }
                    }
                }
            }
        }
    }

    private fun Div.appList() {
        if (model.needsUsageAccess) {
            usageNote("apps-usage", "With usage access, the apps can be ordered by their size and by how long they were used.")
        } else if (model.usage.isNotEmpty()) {
            div {
                px(16.px); pb(12.px); flexNone()
                segmentedButton(AppOrder.entries, model.appOrder, label = { it.title }, style = { id("apps-order") }) { model.appOrder = it }
            }
        }
        val shown = model.shownApps
        if (shown.isEmpty()) {
            if (model.apps.isNotEmpty()) note("apps-none", noMatchWords("app"))
            return
        }
        card {
            for (app in shown) {
                val palette = theme.palette
                div {
                    id("app-${app.id}"); row(); itemsCenter(); gap(14.px); px(16.px); py(8.px); minH(56.px); cursorPointer(); bg(palette.surface)
                    active { bg(palette.surfacePressed) }
                    onClick { model.show(app) }
                    appIcon(app, 36)
                    div {
                        col(); flex1(); minW(0.px)
                        text(app.label) { size(15.px); ellipsis() }
                        val use = model.usage[app.id]
                        val detail = when {
                            use != null && model.appOrder == AppOrder.Size -> formatSize(use.totalBytes)
                            use != null && model.appOrder == AppOrder.ScreenTime -> "${formatUse(use.todayMillis)} today"
                            else -> app.version?.let { "Version $it" }
                        }
                        detail?.let { text(it) { size(12.px); color(palette.textMuted) } }
                    }
                    icon(SettingsIcons.Chevron) { size(18.px); stroke(1.8f); color(palette.textMuted) }
                }
            }
        }
    }

    // A note that the sizes and the screen time wait for usage access, leading to its page.
    private fun ParentElement.usageNote(key: String, words: String) =
        note(key, words, "Allow usage access") { model.nav.push(SettingsScreen.Unlock(Grant.UsageAccess)) }

    // What [app] takes and how long it was used, or the note that this waits for usage access.
    private fun Div.appUsage(app: InstalledApp) {
        val palette = theme.palette
        if (model.needsUsageAccess) {
            div { h(16.px); flexNone() }
            usageNote("app-usage", "With usage access, this page shows what the app takes and how long it was used.")
            return
        }
        val use = model.usage[app.id] ?: return
        fun rows(key: String, title: String, values: List<Pair<String, String>>) {
            heading(title)
            card {
                for ((name, value) in values) {
                    div {
                        id("$key-$name"); row(); itemsCenter(); gap(12.px); px(16.px); py(12.px); minH(48.px); bg(palette.surface)
                        text(name) { flex1(); size(15.px) }
                        text(value) { size(14.px); color(palette.textMuted) }
                    }
                }
            }
        }
        rows(
            "size", "Storage",
            listOf(
                "App" to formatSize(use.appBytes),
                "Data" to formatSize(use.dataBytes),
                "Cache" to formatSize(use.cacheBytes),
                "In all" to formatSize(use.totalBytes),
            ),
        )
        rows("use", "Screen time", listOf("Today" to formatUse(use.todayMillis), "Last 7 days" to formatUse(use.weekMillis)))
        rows("data", "Data, last $DATA_DAYS days", listOf("Mobile data" to formatSize(use.mobileBytes), "Wi-Fi" to formatSize(use.wifiBytes)))
    }

    /**
     * What the storage holds by kind: a bar of its parts with the free space after them, and a
     * row for each part with its colour.
     */
    private fun Div.storageParts(parts: StorageParts, total: Long?, free: Long?) {
        val palette = theme.palette
        val named = parts.named
        val whole = (total ?: (named.sumOf { it.second } + (free ?: 0L))).coerceAtLeast(1L)
        heading("What takes the space")
        div {
            id("storage-bar"); row(); h(12.px); mx(24.px); mb(12.px); flexNone(); overflowHidden(); drop(6f); bg(palette.surface)
            named.forEachIndexed { index, (_, bytes) ->
                if (bytes > 0) div { h(12.px); flexNone(); w(0.px); grow(bytes.toFloat() / whole); bg(partColours[index]) }
            }
            div { h(12.px); flexNone(); w(0.px); grow(((free ?: 0L).toFloat() / whole).coerceAtLeast(0f)) }
        }
        card {
            named.forEachIndexed { index, (name, bytes) ->
                div {
                    id("part-$name"); row(); itemsCenter(); gap(12.px); px(16.px); py(12.px); minH(48.px); bg(palette.surface)
                    div { size(10.px); flexNone(); drop(5f); bg(partColours[index]) }
                    text(name) { flex1(); size(15.px) }
                    text(formatSize(bytes)) { size(14.px); color(palette.textMuted) }
                }
            }
        }
    }

    /**
     * Apps with what [value] says of them (data used, time on screen), each leading to its page,
     * under [title]; the note [words] in their place without usage access.
     */
    private fun Div.usedApps(
        key: String,
        title: String,
        apps: List<Pair<InstalledApp, AppUsage>>,
        words: String,
        none: String,
        value: (AppUsage) -> String,
    ) {
        val palette = theme.palette
        if (model.needsUsageAccess) {
            div { h(16.px); flexNone() }
            usageNote("$key-usage", words)
            return
        }
        heading(title)
        // Read, and none: said, so that the page does not look as if it failed.
        if (apps.isEmpty()) {
            if (model.usage.isNotEmpty()) note("$key-none", none)
            return
        }
        card {
            for ((app, use) in apps) {
                div {
                    id("$key-${app.id}"); row(); itemsCenter(); gap(14.px); px(16.px); py(8.px); minH(56.px); cursorPointer(); bg(palette.surface)
                    active { bg(palette.surfacePressed) }
                    onClick { model.show(app) }
                    appIcon(app, 36)
                    text(app.label) { flex1(); minW(0.px); size(15.px); ellipsis() }
                    text(value(use)) { size(14.px); color(palette.textMuted) }
                }
            }
        }
    }

    // What the caches take, and the way to the system's dialog that empties them.
    private fun Div.caches() {
        val palette = theme.palette
        val bytes = model.sharedCacheBytes ?: return
        div { h(16.px); flexNone() }
        card {
            div {
                id("caches"); row(); itemsCenter(); gap(14.px); px(16.px); py(10.px); minH(56.px); cursorPointer(); bg(palette.surface)
                active { bg(palette.surfacePressed) }
                onClick { model.clearCaches() }
                div {
                    col(); flex1(); minW(0.px)
                    text("Empty the apps' caches") { size(15.px) }
                    val words = when {
                        model.cachesAsked -> "Android asked about it"
                        bytes == 0L -> "Nothing in shared storage to empty"
                        else -> "${formatSize(bytes)} in shared storage"
                    }
                    text(words) { size(12.px); color(palette.textMuted) }
                }
                icon(SettingsIcons.Chevron) { size(18.px); stroke(1.8f); color(palette.textMuted) }
            }
        }
    }

    /** The storage page's apps that take the most, each leading to its page. */
    private fun Div.biggestApps() {
        val palette = theme.palette
        if (model.needsUsageAccess) {
            div { h(16.px); flexNone() }
            usageNote("storage-usage", "With usage access, this page shows which apps take the most space.")
            return
        }
        val biggest = model.biggestApps
        if (biggest.isEmpty()) return
        heading("Biggest apps")
        card {
            for ((app, use) in biggest) {
                div {
                    id("big-${app.id}"); row(); itemsCenter(); gap(14.px); px(16.px); py(8.px); minH(56.px); cursorPointer(); bg(palette.surface)
                    active { bg(palette.surfacePressed) }
                    onClick { model.show(app) }
                    appIcon(app, 36)
                    text(app.label) { flex1(); minW(0.px); size(15.px); ellipsis() }
                    text(formatSize(use.totalBytes)) { size(14.px); color(palette.textMuted) }
                }
            }
        }
    }

    // An app's icon, or a tile with its initial where there is none.
    private fun ParentElement.appIcon(app: InstalledApp, side: Int) {
        val icon = app.icon
        if (icon != null) {
            img(icon) { size(side.px); flexNone() }
        } else {
            div {
                size(side.px); flexNone(); row(); center(); drop(side * 0.3f); bg(grey.withAlpha(0.18f))
                text(app.label.take(1).uppercase()) { size((side * 0.45f).px); weight(FontWeight.Medium); color(grey) }
            }
        }
    }

    /** One app of the all-apps page: what can be read about it, and what can be done with it. */
    private fun Div.appPage(id: String) {
        val app = model.app(id)
        screen(bar = { header(app?.label ?: "App") }, shade = Color.Transparent) { room ->
            appBody(id, room)
            shadeOnceScrolled { appScroll.scrollY }
        }
    }

    private fun Div.appBody(id: String, room: Px) {
        val palette = theme.palette
        val app = model.app(id)
        // Behind the app's icon, which now begins under the bar, and goes up under it as the page does.
        headGlow(app?.icon?.mainColor, size = 64f, middle = room.value + 4f + 32f) { appScroll.scrollY }
        if (app == null) {
            noteBelow(room, "app-gone", "This app is no longer on the phone.")
            return
        }
        div {
            id("app-page"); col(); flex1(); minH(0.px); overflowYScroll(); trackScroll(appScroll); pb(24.px); pt((room.value + 4f).px); scrollPadding(top = room)
            div {
                col(); itemsCenter(); gap(8.px); pb(16.px); flexNone()
                appIcon(app, 64)
            }
            val facts = listOfNotNull(
                app.version?.let { "Version" to it },
                app.installed?.let { "Installed" to it },
                app.updated?.let { "Updated" to it },
                "Package" to app.id,
            )
            card {
                for ((name, value) in facts) {
                    div {
                        row(); itemsCenter(); gap(12.px); px(16.px); py(12.px); minH(48.px); bg(palette.surface)
                        text(name) { size(15.px) }
                        text(value) { flex1(); minW(0.px); textEnd(); size(14.px); color(palette.textMuted); ellipsis() }
                    }
                }
            }
            appUsage(app)
            div { h(16.px); flexNone() }
            card {
                listRow("app-open", "Open", null, onTap = { model.launchApp(app) })
                if (!app.system) {
                    listRow("app-uninstall", "Uninstall", "Android asks before it removes the app", danger = true, onTap = { model.uninstall(app) })
                }
            }
            div { h(16.px); flexNone() }
            card {
                listRow("app-outside", "More in Android's settings", "Storage, permissions, turning it off", onTap = { model.openApp(app) }) { outsideIcon() }
            }
        }
    }

    /** What [grant] allows, and the page (or the command) that gives it. */
    private fun Div.unlock(grant: Grant) = screen(bar = { header(grant.title) }) { room -> unlockBody(grant, room) }

    private fun Div.unlockBody(grant: Grant, room: Px) {
        val palette = theme.palette
        div {
            id("unlock-${grant.name}"); col(); flex1(); minH(0.px); overflowYScroll(); gap(16.px); px(24.px); pt((room.value + 8f).px); pb(24.px); scrollPadding(top = room)
            text(grant.why) { size(15.px); lineHeight(1.4f) }
            if (grant in model.grants) {
                text("Granted. What it allows works here now.") { size(15.px); color(green) }
                button("Back") { id("unlock-back"); onClick { model.nav.pop() } }
                return@div
            }
            if (grant == Grant.SecureSettings) {
                val command = SECURE_SETTINGS_COMMAND
                div {
                    id("unlock-command"); px(16.px); py(12.px); drop(16f); bg(palette.surface)
                    text(command) { fontFamily("monospace"); size(13.px); lineHeight(1.4f) }
                }
                button("Copy the command", ButtonVariant.Ghost) {
                    id("copy-command"); onClick { it.window.clipboardText = command }
                }
                text("Then come back here; kpui Settings looks again each time it comes to the front.") {
                    size(13.px); color(palette.textMuted)
                }
                if (Grant.Shell in model.grants) {
                    text("Shizuku runs, so it goes without a computer too:") { size(15.px); lineHeight(1.4f) }
                    button("Unlock with Shizuku") { id("unlock-shell"); onClick { model.unlockSecureSettings() } }
                    if (model.unlockFailed) text("Shizuku did not take it.") { size(13.px); color(palette.danger) }
                }
            } else if (grant == Grant.Shell) {
                button("Continue with Shizuku") { id("unlock-open"); onClick { model.unlock(grant) } }
            } else {
                button("Open Android's page") { id("unlock-open"); onClick { model.unlock(grant) } }
            }
        }
    }

    private fun Div.everything() {
        for (group in SettingsGroup.entries) {
            if (group == SettingsGroup.Apps) continue
            heading(group.title)
            card { for (setting in PhoneSetting.entries) if (setting.group == group) settingRow(setting) }
        }
        heading("Default apps")
        card {
            for (role in model.roles) roleRow(role)
            settingRow(PhoneSetting.DefaultApps)
        }
        // The look is every app's, the switches are one app's each: a card of its own says so.
        heading("Appearance")
        card { lookRow() }
        heading("kpui apps")
        card { for (switch in model.switches) switchRow(switch) }
        heading(SettingsGroup.Apps.title)
        card {
            for (setting in PhoneSetting.entries) {
                if (setting.group == SettingsGroup.Apps && setting != PhoneSetting.DefaultApps) settingRow(setting)
            }
        }
    }

    private fun Div.results(matches: SettingsMatches) {
        val palette = theme.palette
        if (matches.isEmpty) {
            div {
                id("no-results"); col(); itemsCenter(); gap(12.px); px(32.px); pt(48.px)
                text(noMatchWords("setting")) { color(palette.textMuted); textCenter() }
                button("Search Android's settings", ButtonVariant.Ghost) {
                    id("search-system"); onClick { model.open(PhoneSetting.Everything) }
                }
            }
            return
        }
        card {
            mt(4.px)
            for (setting in matches.settings) settingRow(setting)
            for (role in matches.roles) roleRow(role)
            if (matches.look) lookRow()
            for (switch in matches.switches) switchRow(switch)
        }
    }

    // Whether [screen], or what was opened from it, is beside the list.
    private fun isOpen(screen: SettingsScreen): Boolean = sideBySide() && model.nav.stack.getOrNull(1) == screen

    private fun ParentElement.settingRow(setting: PhoneSetting) {
        val state = model.phone
        val main = setting.main?.takeIf { model.control(it) == Control.Here }
        val inside = model.hasPage(setting)
        entry(
            key = "setting-${setting.name}",
            icon = iconOf(setting),
            tint = tintOf(setting.group),
            on = state.isOn(setting),
            title = setting.title,
            detail = state.describe(setting),
            onTap = { if (model.hasPage(setting)) leaving { model.tap(setting) } else model.tap(setting) },
            open = isOpen(SettingsScreen.Page(setting)),
        ) {
            val muted = theme.palette.textMuted
            if (main != null) {
                // Do not disturb's switch turns on its usual kind, priority only.
                val on = (state.value(main) ?: 0) != 0
                val onValue = if (main == Knob.DoNotDisturb) Quiet.Priority.ordinal else 1
                switch(on, style = { id("row-toggle-${setting.name}") }) { model.change(main, if (it) onValue else 0) }
            } else if (inside) {
                icon(SettingsIcons.Chevron) { size(18.px); stroke(1.8f); color(muted) }
            } else {
                icon(SettingsIcons.Outside) { size(18.px); stroke(1.8f); color(muted) }
            }
        }
    }

    private fun ParentElement.roleRow(role: AppRole) {
        val held = role.model.held
        entry(
            key = "role-${role.role.substringAfterLast('.')}",
            icon = iconOf(role),
            tint = AppLook.color?.light ?: settingsAccent,
            on = held,
            title = role.title,
            detail = when (held) {
                null -> null
                true -> role.app
                false -> "Another app. Tap to use ${role.app}"
            },
            onTap = { model.tap(role) },
        ) { icon(SettingsIcons.Chevron) { size(18.px); stroke(1.8f); color(theme.palette.textMuted) } }
    }

    private fun ParentElement.lookRow() = entry(
        key = "look",
        icon = SettingsIcons.Look,
        // The sign wears the colour it sets.
        tint = theme.palette.accent,
        on = null,
        title = "Shape and colour",
        detail = lookSummary(),
        onTap = { leaving { model.showFromList(SettingsScreen.Look) } },
        open = isOpen(SettingsScreen.Look),
    ) { icon(SettingsIcons.Chevron) { size(18.px); stroke(1.8f); color(theme.palette.textMuted) } }

    private fun ParentElement.switchRow(switch: AppSwitch) {
        val on = model.isOn(switch)
        entry(
            key = "switch-${switch.store}-${switch.key}",
            icon = iconOf(switch),
            tint = green,
            on = null,
            title = switch.title,
            detail = "${switch.app} · ${switch.detail}",
            onTap = { model.set(switch, !on) },
        ) { switch(on, style = { id("toggle-${switch.store}-${switch.key}") }) { model.set(switch, it) } }
    }

    /**
     * One row: a tile with [icon] (filled with [tint] when [on], grey when off, tinted when it
     * is no switch), [title] over [detail], and what [trailing] adds at its end. The row of the
     * page that is [open] beside the list shows it.
     */
    private fun ParentElement.entry(
        key: String,
        icon: String,
        tint: Color,
        on: Boolean?,
        title: String,
        detail: String?,
        onTap: () -> Unit,
        open: Boolean = false,
        trailing: Div.() -> Unit,
    ) = div {
        val palette = theme.palette
        id(key); row(); itemsCenter(); gap(14.px); px(16.px); py(10.px); minH(60.px); cursorPointer()
        bg(if (open) openRow() else palette.surface)
        active { bg(palette.surfacePressed) }
        onClick { onTap() }
        div {
            size(36.px); flexNone(); row(); center(); drop(11f)
            bg(when (on) {
                true -> tint
                false -> grey.withAlpha(0.16f)
                null -> tint.withAlpha(0.16f)
            })
            icon(icon) {
                size(20.px); stroke(1.8f)
                color(when (on) {
                    true -> Color.White
                    false -> grey
                    null -> tint
                })
            }
        }
        div {
            col(); flex1(); minW(0.px)
            text(title) { size(15.px) }
            if (detail != null) text(detail) { size(12.px); color(palette.textMuted) }
        }
        trailing()
    }
}

/** The one command that gives kpui [Grant.SecureSettings], run on a computer the phone is plugged into. */
const val SECURE_SETTINGS_COMMAND = "adb shell pm grant dev.kpui.examples.gallery android.permission.WRITE_SECURE_SETTINGS"
