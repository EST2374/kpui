package dev.kpui.examples.apps.settings

import dev.kpui.*
import dev.kpui.examples.apps.AppIcons
import dev.kpui.examples.apps.FeedbackButton

/** The settings' accent: a slate blue. */
private val settingsAccent = rgb(0x4A6FA5)

/** The settings app's light and dark theme, starting in [mode]. */
fun settingsThemes(mode: ThemeMode = ThemeMode.System): Themes = Themes(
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
    const val Tiles = "M4 4h7v7H4zM13 4h7v7h-7zM4 13h7v7H4zM13 13h7v7h-7z"
    const val Bell = "M6 16.5V11a6 6 0 0 1 12 0v5.5l1.5 1.5h-15zM10 20.5a2.2 2.2 0 0 0 4 0"
    const val Rows = "M4 6h.5M8 6h12M4 12h.5M8 12h12M4 18h.5M8 18h12"
    const val Sliders = "M4 7h10M18 7h2M4 17h2M10 17h10M16 5v4M8 15v4"
    const val Chevron = "M9 5l7 7-7 7"
    const val Calculator = "M6 3h12v18H6zM9 7h6M9 12h.5M12 12h.5M15 12h.5M9 16h.5M12 16h.5M15 16h.5"
    const val Camera = "M4 7h3.5l1.5-2h6l1.5 2H20v12H4zM12 10a3.5 3.5 0 1 1 0 7 3.5 3.5 0 0 1 0-7z"
    const val Folder = "M3 6.5A1.5 1.5 0 0 1 4.5 5H9l2 2.5h8.5A1.5 1.5 0 0 1 21 9v9.5a1.5 1.5 0 0 1-1.5 1.5h-15A1.5 1.5 0 0 1 3 18.5z"
    const val Note = "M6 3h12v18H6zM9 8h6M9 12h6M9 16h3"
}

private val blue = rgb(0x3F8FD8)
private val violet = rgb(0x9C5BD6)
private val green = rgb(0x2E8B57)
private val grey = rgb(0x7D8590)

/** The drop shape of kpui's apps: round but for the top-right corner. */
private fun <S : Styled> S.drop(radius: Float): S = rounded(radius.px, 4.px, radius.px, radius.px)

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
    PhoneSetting.DateAndTime -> AppIcons.Clock
    PhoneSetting.About -> SettingsIcons.Info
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

/**
 * The settings app (APPS-ROADMAP.md, W9): a search, the system's settings people change most
 * under their headings, each with its state and a tap away from the system's page, then the
 * roles the kpui apps can hold and the apps' own switches.
 */
class SettingsView(val model: SettingsModel, val themes: Themes = settingsThemes()) : View() {
    // Wishes and bugs, as an issue of the project (Feedback.kt).
    private val feedback = FeedbackButton("Settings")

    override fun render(): Element = surface(themes) {
        col(); bg(theme.palette.window)
        val palette = theme.palette
        div {
            row(); itemsCenter(); h(64.px); pl(20.px); pr(12.px); flexNone()
            text("Settings") { flex1(); size(26.px); weight(FontWeight.Normal) }
            child(feedback)
        }
        div {
            px(16.px); pb(8.px); flexNone()
            textField(model.query, placeholder = "Search settings", style = {
                includeComposition(); id("settings-search"); h(44.px); px(16.px); minW(0.px); drop(20f)
                border(0.px, Color.Transparent)
            }) { model.query = it }
        }
        val missing = model.missing
        if (missing != null) {
            div {
                id("missing"); row(); itemsCenter(); gap(12.px); mx(16.px); mb(8.px); pl(16.px); pr(8.px); py(8.px); flexNone()
                drop(16f); bg(palette.surface)
                text("This phone has no page for ${missing.title}.") { flex1(); size(13.px); color(palette.textMuted) }
                if (missing != PhoneSetting.Everything) {
                    button("All settings", ButtonVariant.Ghost) { id("missing-all"); onClick { model.open(PhoneSetting.Everything) } }
                }
            }
        }
        div {
            id("settings-page"); col(); flex1(); minH(0.px); overflowYScroll(); pb(24.px)
            val matches = model.matches
            if (matches != null) results(matches) else everything()
        }
    }

    private fun Div.everything() {
        val palette = theme.palette
        text("What Android lets an app see. A tap opens the system's page to change it.") {
            px(24.px); pt(4.px); size(13.px); color(palette.textMuted)
        }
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
                text("Nothing here is called like that.") { color(palette.textMuted); textCenter() }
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
            for (switch in matches.switches) switchRow(switch)
        }
    }

    private fun ParentElement.heading(title: String) = text(title) {
        px(24.px); pt(20.px); pb(8.px); size(13.px); weight(FontWeight.Medium); color(theme.palette.textMuted)
    }

    // Rows share a card; lines between them come from the gap, through which the window shows.
    private fun ParentElement.card(rows: Div.() -> Unit) = div {
        col(); gap(1.px); mx(16.px); flexNone(); overflowHidden(); drop(20f)
        rows()
    }

    private fun ParentElement.settingRow(setting: PhoneSetting) {
        val state = model.phone
        entry(
            key = "setting-${setting.name}",
            icon = iconOf(setting),
            tint = tintOf(setting.group),
            on = state.isOn(setting),
            title = setting.title,
            detail = state.describe(setting),
            onTap = { model.open(setting) },
        ) { icon(SettingsIcons.Chevron) { size(18.px); stroke(1.8f); color(theme.palette.textMuted) } }
    }

    private fun ParentElement.roleRow(role: AppRole) {
        val held = role.model.held
        entry(
            key = "role-${role.role.substringAfterLast('.')}",
            icon = iconOf(role),
            tint = settingsAccent,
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
     * is no switch), [title] over [detail], and what [trailing] adds at its end.
     */
    private fun ParentElement.entry(
        key: String,
        icon: String,
        tint: Color,
        on: Boolean?,
        title: String,
        detail: String?,
        onTap: () -> Unit,
        trailing: Div.() -> Unit,
    ) = div {
        val palette = theme.palette
        id(key); row(); itemsCenter(); gap(14.px); px(16.px); py(10.px); minH(60.px); cursorPointer(); bg(palette.surface)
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
