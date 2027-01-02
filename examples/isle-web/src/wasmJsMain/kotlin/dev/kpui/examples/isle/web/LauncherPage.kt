package dev.kpui.examples.isle.web

import dev.kpui.*
import dev.kpui.examples.apps.isle.AppKinds
import dev.kpui.examples.apps.isle.IsleModel
import dev.kpui.examples.apps.isle.IsleView
import dev.kpui.examples.apps.launcher.AppCatalog
import dev.kpui.examples.apps.launcher.LauncherApp
import dev.kpui.examples.apps.launcher.LauncherClock
import dev.kpui.examples.apps.launcher.LauncherModel
import dev.kpui.examples.apps.launcher.LauncherView
import dev.kpui.examples.apps.launcher.launcherSkins

/**
 * A launcher as a web page, with the example apps that run in a browser ([webApps]): the
 * launcher fills the canvas, an app it starts takes its place, and back (the browser's button,
 * a phone's gesture, Escape, or the bar under the app) returns to the launcher. An app stays as
 * it was left while the page is open, as an app in the background does on a phone.
 */
internal class LauncherPage(
    private val name: String,
    private val host: WebHost,
    /** The icon of an app; without one the launcher draws its own. */
    icon: (WebApp) -> Image? = { null },
    launcher: (AppCatalog) -> View,
) : View() {
    private val running = HashMap<String, RunningApp>()

    /** The app in front of the launcher, or `null` while the launcher shows. */
    private var open: WebApp? by state(null)

    private val launcher = launcher(
        object : AppCatalog {
            override fun apps(): List<LauncherApp> = webApps.map { LauncherApp(idOf(it.entry.id), it.entry.name, it.hue, icon(it)) }

            override fun launch(app: LauncherApp, from: Rect?) {
                val entry = webApps.firstOrNull { idOf(it.entry.id) == app.id } ?: return
                running.getOrPut(entry.entry.id) { entry.start(host) }.resume()
                open = entry
            }

            override fun defaultDock(): List<String> = listOf("phone", "messages", "weather", "calculator").map(::idOf)
        },
    )

    private fun home() {
        val entry = open ?: return
        running[entry.entry.id]?.pause?.invoke()
        open = null
    }

    override fun render(): Element = div {
        sizeFull()
        val entry = open
        val app = entry?.let { running[it.entry.id] }
        if (app == null) {
            child(launcher)
        } else {
            val box = Div()
            box.apply {
                id("app-" + entry.entry.id)
                sizeFull(); col()
                // The app's own pages take back first: theirs are painted after this one.
                onBack { home() }
                animate(1f, 200, Easing.EaseOut, from = 0f) { t -> opacity(t); translate(0.px, (12f * (1f - t)).px) }
                div { flex1(); minH(0.px); child(app.view) }
                homeBar()
            }
            child(box)
        }
    }

    /** The bar under an app, where a phone has its gesture bar: a click on it is the way home with a mouse. */
    private fun Div.homeBar() = div {
        id("home"); h(22.px); flexNone(); row(); itemsCenter(); justifyCenter(); bg(rgb(0x111111)); cursorPointer()
        role(Role.Button); label("Back to $name")
        onClick { home() }
        div {
            w(120.px); h(5.px); roundedFull(); bg(Color.White.withAlpha(0.55f))
        }
        hover { bg(rgb(0x1F1F1F)) }
    }

    companion object {
        private fun idOf(id: String) = "web.$id"

        private val clock get() = LauncherClock { clockTime() to clockDate() }

        /** Isle, the showcase launcher. */
        fun isle(host: WebHost) = LauncherPage("Isle", host) { catalog ->
            val model = IsleModel(
                catalog, clock, { minuteOfDay() }, CalendarDate(yearNow(), monthNow(), dayNow()), Kpui.settings("isle"),
                kinds = AppKinds { app -> webApps.firstOrNull { idOf(it.entry.id) == app.id }?.kind },
            )
            IsleView(model, wheel = true)
        }

        /** The kpui launcher. */
        fun launcher(host: WebHost) = LauncherPage("the launcher", host, { pictureOf(it.entry.icon, 192) }) { catalog ->
            val settings = Kpui.settings("launcher")
            val model = LauncherModel(catalog, clock, store = SettingsLauncherStore(settings), guideNewUsers = true)
            model.startClock()
            LauncherView(model, skins = launcherSkins(settings, keptSkins("launcher")))
        }
    }
}

private fun minuteOfDay(): Int = js("(() => { const d = new Date(); return d.getHours() * 60 + d.getMinutes(); })()")

private fun yearNow(): Int = js("new Date().getFullYear()")

private fun monthNow(): Int = js("new Date().getMonth() + 1")

private fun dayNow(): Int = js("new Date().getDate()")

// The launchers' clock is four digits wide, so the hours count to 24 whatever the user's habit;
// the date is in English, as every text of the apps is.
private fun clockTime(): String = js("new Date().toLocaleTimeString('en-GB', { hour: '2-digit', minute: '2-digit', hourCycle: 'h23' })")

private fun clockDate(): String = js(
    "(() => { const d = new Date(); return d.toLocaleDateString('en-GB', { weekday: 'long' }) + ', ' + d.toLocaleDateString('en-GB', { day: 'numeric', month: 'long' }); })()",
)
