package dev.kpui.examples.apps.installer

import dev.kpui.*
import dev.kpui.examples.apps.drop
import dev.kpui.examples.apps.files.formatSize
import dev.kpui.examples.apps.kpuiThemes

/** The installer's light and dark theme: the apps' own look, so that it feels like one of them. */
fun installerThemes(mode: ThemeMode = ThemeMode.System): Themes = kpuiThemes(mode)

/**
 * The installer's page: the phone on the left, with what it still needs before it takes an
 * install, and the apps on the right, each with its button. On a narrow window the two stand
 * one above the other.
 */
class InstallerView(val model: InstallerModel, val themes: Themes = installerThemes()) : View() {
    // Decoded once: a row is built again whenever the phone or an install changes.
    private val icons = HashMap<String, Image?>()

    private val compact: Boolean get() = windowSizeClass() == SizeClass.Compact

    override fun render(): Element = surface(themes) {
        val palette = theme.palette
        col(); bg(palette.window); textColor(palette.text)
        div {
            row(); itemsCenter(); h(64.px); px(24.px); gap(12.px); flexNone()
            text("kpui apps for your phone") { flex1(); size(22.px); weight(FontWeight.Medium); ellipsis() }
            if (!compact) text("From ${model.shelf.title}") { size(13.px); color(palette.textMuted); ellipsis() }
        }
        div {
            if (compact) col() else row()
            flex1(); minH(0.px); gap(12.px); px(12.px); pb(12.px)
            if (compact) overflowYScroll()
            phonePanel()
            appsPanel()
        }
        confirmDialog(model.asking, onClose = { model.answered() })
    }

    // --- The phone ---------------------------------------------------------------------------

    private fun Div.phonePanel() = div {
        val palette = theme.palette
        id("phone")
        col(); gap(14.px); p(22.px); flexNone(); drop(palette.surface, 18f)
        if (!compact) { w(360.px); overflowYScroll() }
        val problem = model.bridgeProblem
        val phone = model.chosen
        when {
            problem != null -> if (model.inBrowser) noWebUsb(problem) else noAdb(problem)
            phone == null -> plugIn()
            else -> {
                if (model.phones.size > 1) choice()
                phoneState(phone)
            }
        }
        if (model.ready && model.hasLauncher) {
            div {
                col(); gap(8.px); p(14.px); drop(palette.window, 12f)
                text("kpui as the home screen") { weight(FontWeight.Medium) }
                text("Android lets only you choose it. This opens the page on the phone.") {
                    size(13.px); color(palette.textMuted); lineHeight(1.4f)
                }
                button("Open on the phone") { id("open-home"); selfStart(); onClick { model.openHomeSettings() } }
                model.homeProblem?.let { text(it) { size(13.px); color(palette.danger); lineHeight(1.4f) } }
            }
        }
        if (model.installedSome) {
            div {
                col(); gap(6.px); p(14.px); mt(4.px); drop(palette.accent.mix(palette.surface, 0.88f), 12f)
                text("Done for now?") { weight(FontWeight.Medium) }
                text("USB debugging can be turned off again in the developer options. The next update asks for it again.") {
                    size(13.px); color(palette.textMuted); lineHeight(1.4f)
                }
            }
        }
    }

    private fun Div.heading(words: String, note: String? = null) {
        text(words) { size(19.px); weight(FontWeight.Medium) }
        if (note != null) text(note) { size(14.px); color(theme.palette.textMuted); lineHeight(1.4f) }
    }

    private fun Div.steps(vararg steps: String) = div {
        val palette = theme.palette
        col(); gap(12.px)
        steps.forEachIndexed { index, step ->
            div {
                row(); gap(12.px)
                div {
                    size(26.px); flexNone(); center(); roundedFull(); bg(palette.accent.mix(palette.surface, 0.85f))
                    text("${index + 1}") { size(13.px); weight(FontWeight.Medium); color(palette.accent) }
                }
                text(step) { flex1(); size(14.px); lineHeight(1.45f) }
            }
        }
    }

    private fun Div.noAdb(problem: String) {
        heading("This computer cannot reach phones yet", problem)
        steps(
            "Install the Android platform tools: \"android-tools\" on Arch and Fedora, \"adb\" on Debian and Ubuntu, or Google's platform tools on Windows and macOS.",
            "Start this program again, or press the button below.",
        )
        button("Look again") { id("look-again"); onClick { model.refresh() } }
    }

    /** A browser that does not let a page speak to a phone: another one is the only way. */
    private fun Div.noWebUsb(problem: String) {
        heading("This browser cannot reach phones", problem)
        steps(
            "Open this page on a computer in Chrome, Edge or another browser made from Chromium. Firefox and Safari do not let a page speak to a phone.",
            "Plug in the phone there. Nothing has to be installed on the computer.",
        )
    }

    private fun Div.plugIn() {
        heading("Plug in your phone", "It takes a few steps, once. Your phone keeps everything it has.")
        steps(
            "On the phone, open Settings, then About phone, and tap Build number seven times. On Samsung phones it is under Software information.",
            "Open the developer options (in System, or at the end of Settings on Samsung phones) and turn on USB debugging.",
            "Plug the phone into this computer with a cable that carries data, not only power.",
        )
        if (model.inBrowser) {
            button("Choose the phone", ButtonVariant.Primary) { id("pick"); selfStart(); onClick { model.pick() } }
            text("The browser shows a list; pick your phone in it. It is empty while USB debugging is off.") {
                size(13.px); color(theme.palette.textMuted); lineHeight(1.4f)
            }
        }
        div {
            col(); gap(4.px); p(12.px); drop(theme.palette.window, 12f)
            text("Samsung phones") { size(13.px); weight(FontWeight.Medium) }
            text("Auto Blocker blocks the cable: turn it off in Settings, Security and privacy, while you install.") {
                size(13.px); color(theme.palette.textMuted); lineHeight(1.4f)
            }
        }
    }

    private fun Div.choice() = div {
        val palette = theme.palette
        id("phones")
        row(); wrap(); gap(8.px)
        for (phone in model.phones) {
            val on = phone.serial == model.chosen?.serial
            div {
                id("phone-${phone.serial}")
                row(); itemsCenter(); h(34.px); px(12.px); cursorPointer(); flexNone()
                role(Role.Button); label("Install on ${phone.title}")
                drop(if (on) palette.accent.mix(palette.surface, 0.85f) else palette.window, 10f)
                onClick { model.choose(phone) }
                text(phone.title) { size(13.px); weight(if (on) FontWeight.Medium else FontWeight.Normal) }
            }
        }
    }

    private fun Div.phoneState(phone: Phone) {
        val palette = theme.palette
        when (phone.state) {
            PhoneState.Ready -> {
                val info = model.info
                div {
                    row(); itemsCenter(); gap(8.px)
                    div { size(10.px); roundedFull(); bg(palette.accent) }
                    text(if (phone.wireless) "Connected over Wi-Fi" else "Connected") { size(13.px); color(palette.accent); weight(FontWeight.Medium) }
                }
                text(phone.title) { size(24.px); weight(FontWeight.Medium) }
                if (info != null) text("${info.maker} · Android ${info.android}") { size(14.px); color(palette.textMuted) }
                text("Pick the apps ${if (compact) "below" else "on the right"}. What the phone has stays; an app that is already there is updated in place.") {
                    size(14.px); lineHeight(1.45f)
                }
            }
            PhoneState.NotAllowed -> {
                heading("Allow this computer on the phone", "The phone asks whether to allow USB debugging from this computer.")
                steps(
                    "Unlock the phone and look for the question.",
                    "Tap Allow. With \"Always allow from this computer\" ticked, it asks only once.",
                    "No question there? Unplug the phone and plug it in again.",
                )
            }
            PhoneState.Offline -> heading(
                "The phone does not answer",
                "Unlock it, or plug it in again. A cable that only charges is not enough.",
            )
            PhoneState.NoPermission -> {
                heading("Linux does not let this ${if (model.inBrowser) "browser" else "program"} reach the phone", "It needs the rules for Android phones that most distributions have as a package.")
                steps(
                    "Install \"android-udev\" on Arch, \"android-sdk-platform-tools-common\" on Debian and Ubuntu, or \"android-tools\" on Fedora.",
                    "Unplug the phone and plug it in again.",
                )
            }
            PhoneState.InUse -> {
                heading("Another program has the phone", "Only one program on a computer can speak to it at a time.")
                steps(
                    "Close Android Studio and other programs for Android phones, and other tabs with this page.",
                    "The program they use, adb, goes on after them. If you know it, run \"adb kill-server\" in a terminal; restarting the computer ends it too.",
                )
                button("Try again") { id("look-again"); selfStart(); onClick { model.refresh() } }
            }
            PhoneState.Other -> heading(
                "The phone is in a mode for repairs",
                "Start it as usual, then plug it in again.",
            )
        }
    }

    // --- The apps ----------------------------------------------------------------------------

    private fun Div.appsPanel() = div {
        val palette = theme.palette
        id("apps")
        col(); minW(0.px); drop(palette.surface, 18f)
        // On a narrow window the page scrolls as one: the panel is as tall as its apps, or fills it.
        if (compact) { grow(); shrink0() } else { flex1(); minH(0.px) }
        div {
            row(); itemsCenter(); gap(12.px); px(22.px); pt(18.px); pb(10.px); flexNone()
            text("Apps") { flex1(); size(19.px); weight(FontWeight.Medium) }
            val updates = model.updates
            if (updates.size > 1) {
                button("Update all (${updates.size})", ButtonVariant.Primary, enabled = model.ready && model.working.isEmpty()) {
                    id("update-all"); onClick { model.installAll(updates) }
                }
            }
        }
        if (!model.ready && model.apps.isNotEmpty()) {
            text("The buttons work once a phone is plugged in and allowed.") { px(22.px); pb(8.px); size(13.px); color(palette.textMuted) }
        }
        val problem = model.shelfProblem
        when {
            problem != null -> div {
                col(); gap(12.px); p(22.px)
                text(problem) { size(14.px); color(palette.danger); lineHeight(1.4f) }
                button("Try again") { id("apps-again"); onClick { model.loadApps() } }
            }
            model.loadingApps -> div { p(22.px); text("Reading the apps") { color(palette.textMuted) } }
            model.apps.isEmpty() -> div {
                col(); gap(6.px); p(22.px)
                text("No apps released yet") { weight(FontWeight.Medium) }
                text("When the first kpui app is released, it shows up here.") { size(14.px); color(palette.textMuted) }
            }
            else -> div {
                col(); pb(10.px)
                if (!compact) { flex1(); minH(0.px); overflowYScroll() }
                for (app in model.apps) appRow(app)
            }
        }
    }

    private fun Div.appRow(app: OfferedApp) = div {
        val palette = theme.palette
        id(app.id)
        col(); gap(6.px); px(22.px); py(12.px)
        div {
            row(); itemsCenter(); gap(14.px)
            appIcon(app)
            div {
                col(); flex1(); minW(0.px); gap(2.px)
                text(app.name) { weight(FontWeight.Medium) }
                text(app.summary) { size(13.px); color(palette.textMuted); ellipsis() }
                text(versionLine(app)) { size(12.px); color(palette.textMuted) }
            }
            action(app)
        }
        when (val news = model.news[app.id]) {
            is AppNews.Failed -> text(news.words) { size(13.px); color(palette.danger); lineHeight(1.4f); pl(62.px) }
            is AppNews.Installed, null -> {}
        }
    }

    private fun versionLine(app: OfferedApp): String {
        val size = app.size?.let { " · ${formatSize(it)}" } ?: ""
        return when (model.standing(app)) {
            AppStanding.NotInstalled -> "${app.versionName}$size"
            AppStanding.Older -> "${model.installedName(app)} on the phone, ${app.versionName} here$size"
            AppStanding.Current -> "${app.versionName} on the phone"
            AppStanding.Newer -> "${model.installedName(app)} on the phone, newer than ${app.versionName}"
        }
    }

    private fun Div.appIcon(app: OfferedApp) {
        val image = icons.getOrPut(app.id) { app.icon?.let { runCatching { decodeImage(it) }.getOrNull() } }
        if (image != null) {
            img(image) { size(48.px); flexNone(); drop(12f) }
        } else {
            div {
                size(48.px); flexNone(); center(); drop(theme.palette.accent.mix(theme.palette.surface, 0.8f), 12f)
                text(app.name.removePrefix("kpui ").take(1)) { size(20.px); weight(FontWeight.Medium); color(theme.palette.accent) }
            }
        }
    }

    private fun Div.action(app: OfferedApp) {
        val palette = theme.palette
        val work = model.working[app.id]
        if (work != null) {
            div {
                col(); itemsEnd(); gap(6.px); w(130.px); flexNone()
                text(if (work.fetching) "Downloading ${(work.share * 100).toInt()} %" else "Installing") { size(13.px); color(palette.textMuted) }
                progressBar(if (work.fetching) work.share * 0.8f else 0.9f) { w(130.px) }
            }
            return
        }
        when (model.standing(app)) {
            AppStanding.NotInstalled -> button("Install", ButtonVariant.Primary, enabled = model.canInstall(app)) {
                id("install-${app.id}"); flexNone(); onClick { model.install(app) }
            }
            AppStanding.Older -> button("Update", ButtonVariant.Primary, enabled = model.canInstall(app)) {
                id("install-${app.id}"); flexNone(); onClick { model.install(app) }
            }
            AppStanding.Current -> text("Installed") { size(13.px); color(palette.accent); weight(FontWeight.Medium); flexNone() }
            AppStanding.Newer -> text("Newer on the phone") { size(13.px); color(palette.textMuted); flexNone() }
        }
    }
}
