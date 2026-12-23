package dev.kpui.examples.isle.web

import dev.kpui.*
import dev.kpui.examples.apps.asker
import dev.kpui.examples.apps.calculator.CalculatorModel
import dev.kpui.examples.apps.calculator.CalculatorView
import dev.kpui.examples.apps.chat.ChatView
import dev.kpui.examples.apps.isle.AppKinds
import dev.kpui.examples.apps.isle.IsleModel
import dev.kpui.examples.apps.isle.IsleView
import dev.kpui.examples.apps.launcher.AppCatalog
import dev.kpui.examples.apps.launcher.LauncherApp
import dev.kpui.examples.apps.launcher.LauncherClock
import dev.kpui.examples.apps.messages.MessagesModel
import dev.kpui.examples.apps.messages.MessagesView
import dev.kpui.examples.apps.music.MusicView
import dev.kpui.examples.apps.music.installMusicKeys
import dev.kpui.examples.apps.phone.PhoneModel
import dev.kpui.examples.apps.phone.PhoneView
import dev.kpui.examples.apps.settings.SamplePhoneSettings
import dev.kpui.examples.apps.settings.SettingsModel
import dev.kpui.examples.apps.settings.SettingsView
import dev.kpui.examples.apps.weather.GeoSphereWarnings
import dev.kpui.examples.apps.weather.OpenMeteo
import dev.kpui.examples.apps.weather.SampleWarnings
import dev.kpui.examples.apps.weather.SampleWeather
import dev.kpui.examples.apps.weather.WeatherModel
import dev.kpui.examples.apps.weather.WeatherView
import dev.kpui.examples.gallery.GalleryView
import kotlinx.coroutines.await
import kotlin.js.Promise

/**
 * An app Isle starts in the page: how the launcher shows it, the constellation it stands in
 * ([kind]), and what makes it when it is first opened.
 */
internal class WebApp(val app: LauncherApp, val kind: String, val start: (IslePage) -> RunningApp)

/** An app that was opened: its view, and what it wants to hear when it comes to the front or leaves. */
internal class RunningApp(val view: View, val resume: () -> Unit = {}, val pause: () -> Unit = {})

/**
 * Isle as a web page, with the example apps that run in a browser: the launcher fills the
 * canvas, an app it starts takes its place, and back (the browser's button, a phone's gesture,
 * Escape, or the bar under the app) returns to the launcher. An app stays as it was left while
 * the page is open, as an app in the background does on a phone.
 *
 * What a phone does for an app is made up here, as on the desktop: the phone's calls, messages
 * and settings are samples. The calculator counts and the weather is the real one, unless the
 * page is opened with `?sample`.
 */
internal class IslePage(
    /** The window the page is in, for the apps that ask the user through it. */
    private val window: () -> Window,
    private val sampleWeather: Boolean,
) : View() {
    private val apps = listOf(
        webApp("Calculator", "Tools", 265f) { RunningApp(CalculatorView(CalculatorModel(Kpui.settings("calculator")))) },
        webApp("Weather", "Tools", 205f) { page ->
            val service = if (page.sampleWeather) SampleWeather(::now) else OpenMeteo(::fetchText)
            val warnings = if (page.sampleWeather) SampleWarnings(::now) else GeoSphereWarnings(::fetchText)
            val model = WeatherModel(service, Kpui.settings("weather"), clock = ::now, warningService = warnings)
            RunningApp(WeatherView(model), resume = model::resume)
        },
        webApp("Settings", "Tools", 30f) { page ->
            val model = SettingsModel(SamplePhoneSettings(), page.window().asker(), { name -> Kpui.settings(name) })
            RunningApp(SettingsView(model), resume = model::resume, pause = model::pause)
        },
        webApp("Components", "Tools", 150f) { RunningApp(GalleryView()) },
        webApp("Phone", "People", 140f) { page ->
            val model = PhoneModel(page.window().asker())
            RunningApp(PhoneView(model), resume = model::resume)
        },
        webApp("Messages", "People", 48f) { page ->
            val model = MessagesModel(page.window().asker())
            RunningApp(MessagesView(model), resume = model::resume, pause = model::pause)
        },
        webApp("Chat", "People", 330f) { RunningApp(ChatView()) },
        webApp("Music", "Media", 290f) {
            installMusicKeys()
            RunningApp(MusicView())
        },
    )

    private val running = HashMap<String, RunningApp>()

    /** The app in front of the launcher, or `null` while the launcher shows. */
    private var open: WebApp? by state(null)

    private val catalog = object : AppCatalog {
        override fun apps(): List<LauncherApp> = apps.map { it.app }

        override fun launch(app: LauncherApp, from: Rect?) {
            val entry = apps.firstOrNull { it.app.id == app.id } ?: return
            running.getOrPut(app.id) { entry.start(this@IslePage) }.resume()
            open = entry
        }

        override fun defaultDock(): List<String> = listOf("Phone", "Messages", "Weather", "Calculator").map(::idOf)
    }

    val model = IsleModel(
        catalog,
        LauncherClock { clockTime() to clockDate() },
        { minuteOfDay() },
        CalendarDate(yearNow(), monthNow(), dayNow()),
        Kpui.settings("isle"),
        kinds = AppKinds { app -> apps.firstOrNull { it.app.id == app.id }?.kind },
    )

    private val isle = IsleView(model, wheel = true)

    private fun home() {
        val entry = open ?: return
        running[entry.app.id]?.pause?.invoke()
        open = null
    }

    override fun render(): Element = div {
        sizeFull()
        val entry = open
        val app = entry?.let { running[it.app.id] }
        if (app == null) {
            child(isle)
        } else {
            val box = Div()
            box.apply {
                id("app-" + entry.app.label)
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
        role(Role.Button); label("Back to Isle")
        onClick { home() }
        div {
            w(120.px); h(5.px); roundedFull(); bg(Color.White.withAlpha(0.55f))
        }
        hover { bg(rgb(0x1F1F1F)) }
    }

    private companion object {
        fun idOf(label: String) = "web." + label.lowercase()

        fun webApp(label: String, kind: String, hue: Float, start: (IslePage) -> RunningApp) =
            WebApp(LauncherApp(idOf(label), label, hue), kind, start)
    }
}

private fun now(): Long = dateNow().toLong()

/** The body of [url] as text; the apps' services take whatever goes wrong as "no answer". */
private suspend fun fetchText(url: String): String = jsFetchText(url).await<JsString>().toString()

private fun jsFetchText(url: String): Promise<JsString> =
    js("fetch(url).then(r => r.ok ? r.text() : Promise.reject(new Error('HTTP ' + r.status)))")

private fun dateNow(): Double = js("Date.now()")

private fun minuteOfDay(): Int = js("(() => { const d = new Date(); return d.getHours() * 60 + d.getMinutes(); })()")

private fun yearNow(): Int = js("new Date().getFullYear()")

private fun monthNow(): Int = js("new Date().getMonth() + 1")

private fun dayNow(): Int = js("new Date().getDate()")

// The launcher's clock is four digits wide, so the hours count to 24 whatever the user's habit;
// the date is in English, as every text of the apps is.
private fun clockTime(): String = js("new Date().toLocaleTimeString('en-GB', { hour: '2-digit', minute: '2-digit', hourCycle: 'h23' })")

private fun clockDate(): String = js(
    "(() => { const d = new Date(); return d.toLocaleDateString('en-GB', { weekday: 'long' }) + ', ' + d.toLocaleDateString('en-GB', { day: 'numeric', month: 'long' }); })()",
)
