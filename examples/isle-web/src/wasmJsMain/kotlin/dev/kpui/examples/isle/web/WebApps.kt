package dev.kpui.examples.isle.web

import dev.kpui.*
import dev.kpui.examples.apps.PlatformAsker
import dev.kpui.examples.apps.calculator.CalculatorModel
import dev.kpui.examples.apps.calculator.CalculatorView
import dev.kpui.examples.apps.calculator.calculatorSkins
import dev.kpui.examples.apps.calendar.BirthdayCalendar
import dev.kpui.examples.apps.calendar.CalendarModel
import dev.kpui.examples.apps.calendar.CalendarView
import dev.kpui.examples.apps.calendar.HolidayCalendar
import dev.kpui.examples.apps.calendar.JoinedCalendars
import dev.kpui.examples.apps.calendar.WallTime
import dev.kpui.examples.apps.chat.ChatView
import dev.kpui.examples.apps.clock.ClockModel
import dev.kpui.examples.apps.clock.ClockView
import dev.kpui.examples.apps.db.DbModel
import dev.kpui.examples.apps.db.DbView
import dev.kpui.examples.apps.db.SampleDatabase
import dev.kpui.examples.apps.gallery.MediaItem
import dev.kpui.examples.apps.health.HealthView
import dev.kpui.examples.apps.health.SampleUse
import dev.kpui.examples.apps.logs.LogModel
import dev.kpui.examples.apps.logs.LogsView
import dev.kpui.examples.apps.logs.SampleLogs
import dev.kpui.examples.apps.maps.MapsView
import dev.kpui.examples.apps.messages.MessagesModel
import dev.kpui.examples.apps.messages.MessagesView
import dev.kpui.examples.apps.music.MusicView
import dev.kpui.examples.apps.music.installMusicKeys
import dev.kpui.examples.apps.notes.NotesModel
import dev.kpui.examples.apps.notes.NotesPlatform
import dev.kpui.examples.apps.notes.NotesView
import dev.kpui.examples.apps.pdf.PdfModel
import dev.kpui.examples.apps.pdf.PdfOpening
import dev.kpui.examples.apps.pdf.PdfSource
import dev.kpui.examples.apps.pdf.PdfView
import dev.kpui.examples.apps.pdf.SamplePdf
import dev.kpui.examples.apps.phone.MadeUpCalls
import dev.kpui.examples.apps.phone.PhoneModel
import dev.kpui.examples.apps.phone.PhoneView
import dev.kpui.examples.apps.phone.PhoneWithCalls
import dev.kpui.examples.apps.phone.phoneSkins
import dev.kpui.examples.apps.phone.SampleCalls
import dev.kpui.examples.apps.settings.SamplePhoneSettings
import dev.kpui.examples.apps.settings.SettingsModel
import dev.kpui.examples.apps.settings.SettingsView
import dev.kpui.examples.apps.toolbox.AppIcon
import dev.kpui.examples.apps.toolbox.AppIconLayer
import dev.kpui.examples.apps.toolbox.ToolboxApp
import dev.kpui.examples.apps.toolbox.ToolboxGroup
import dev.kpui.examples.apps.toolbox.ToolboxIcons
import dev.kpui.examples.apps.viewer.ViewerFile
import dev.kpui.examples.apps.viewer.ViewerModel
import dev.kpui.examples.apps.viewer.ViewerView
import dev.kpui.examples.apps.weather.DwdRadar
import dev.kpui.examples.apps.weather.GeoSphereRadar
import dev.kpui.examples.apps.weather.GeoSphereWarnings
import dev.kpui.examples.apps.weather.OpenMeteo
import dev.kpui.examples.apps.weather.RadarModel
import dev.kpui.examples.apps.weather.SampleRadar
import dev.kpui.examples.apps.weather.SampleWarnings
import dev.kpui.examples.apps.weather.SampleWeather
import dev.kpui.examples.apps.weather.WeatherModel
import dev.kpui.examples.apps.weather.WeatherView
import dev.kpui.examples.gallery.GalleryView
import dev.kpui.web.BrowserWindow

/** What an app is started with in the page. */
internal class WebHost(
    /** The folder the page's files are in, ending in a slash. */
    val files: String,
    /** Whether the weather and the map are made up too, instead of asked of their servers. */
    val sample: Boolean,
    /** The window the apps are in, which is there once the first of them is made. */
    val window: () -> BrowserWindow,
) {
    /**
     * The phone the apps ask: it is made up, so it allows them their made-up contacts, photos
     * and messages without a question. What else they ask for goes to the browser.
     */
    val asker = object : PlatformAsker {
        @Suppress("UNCHECKED_CAST")
        override suspend fun <A> ask(request: PlatformRequest<A>): A = when (request) {
            is PermissionRequest -> PermissionAnswer(request.permissions.associateWith { PermissionState.Granted }) as A
            is RoleRequest -> true as A
            else -> window().window.ask(request)
        }

        override suspend fun openSettings() {}
    }
}

/** An app that was opened: its view, and what it wants to hear when it comes to the front or leaves. */
internal class RunningApp(val view: View, val resume: () -> Unit = {}, val pause: () -> Unit = {})

/**
 * An example app that runs in the page, in a launcher or on its own: how the list of all apps
 * shows it ([entry]), the constellation Isle puts it in ([kind]) and the colour ([hue]) of its
 * icon in the launchers, whether it is made for a computer's window rather than a phone's
 * ([wide]), and what makes it when it is first opened.
 */
internal class WebApp(
    val entry: ToolboxApp,
    val kind: String,
    val hue: Float,
    val wide: Boolean = false,
    val start: (WebHost) -> RunningApp,
)

/**
 * The example apps that run in a browser. What a phone or a computer does for an app is made up
 * here, as in the desktop's examples: calls, messages, photos, files and settings are samples,
 * and gone when the page is loaded again. The notes, the calendar and the contacts begin with
 * samples too, and keep what is written into them in the browser ([KeptFiles]). The files app opens
 * a folder of the user's own beside its samples ([FilesPage]), and so does the photos app
 * ([PhotosPage]); the PDF reader opens the user's own documents beside its sample ([WebPdfs]). The calculator counts, the clock and
 * the calendar go by the browser's time, and the weather and the map are the real ones unless the
 * page is opened with `?sample`.
 *
 * Not here: the code editor, which is a page of its own ([editorEntry]), and what needs a phone (the
 * status bar, the keyboard).
 */
internal val webApps: List<WebApp> = listOf(
    WebApp(entry("calculator", "Calculator", "Basic, scientific and programmer keys, units", ToolboxIcons.Calculator, "converter", "math"), "Tools", 265f) {
        Kpui.settings("calculator").let { RunningApp(CalculatorView(CalculatorModel(it), skins = calculatorSkins(it))) }
    },
    WebApp(entry("weather", "Weather", "The forecast of Open-Meteo, with warnings", ToolboxIcons.Weather, "forecast", "rain"), "Tools", 205f) { host ->
        val service = if (host.sample) SampleWeather(::now) else OpenMeteo(::fetchText)
        val warnings = if (host.sample) SampleWarnings(::now) else GeoSphereWarnings(::fetchText)
        val radar = if (host.sample) {
            RadarModel(SampleRadar(::now), ::now)
        } else {
            RadarModel(listOf(DwdRadar(::fetchText, ::now), GeoSphereRadar(::fetchBytes)), ::now, RadarModel.ground(BrowserHttp, null, ::drawTile))
        }
        val model = WeatherModel(service, Kpui.settings("weather"), clock = ::now, warningService = warnings, radar = radar)
        RunningApp(WeatherView(model), resume = model::resume, pause = model::pause)
    },
    WebApp(entry("clock", "Clock", "Alarms, world clock, stopwatch and timer", ToolboxIcons.Clock, "alarm", "time"), "Tools", 225f) {
        val platform = BrowserClock()
        val model = ClockModel(Kpui.settings("clock"), BrowserTime, platform)
        platform.model = model
        CalendarLink.observe { model.setLinked(it) }
        RunningApp(ClockView(model), resume = { model.refresh(); model.resume() }, pause = model::pause)
    },
    WebApp(entry("calendar", "Calendar", "Month, week, day and list, kept in this browser", ToolboxIcons.Calendar, "events", "dates"), "Tools", 5f, wide = true) { host ->
        val today = WallTime.day(WallTime.of(BrowserTime.now(), BrowserTime.zone))
        val settings = Kpui.settings("calendar")
        val holidays = HolidayCalendar(settings)
        val birthdays = BirthdayCalendar(KeptBirthdays, settings)
        val calendars = JoinedCalendars.withBirthdays(JoinedCalendars.withHolidays(keptCalendars(today), holidays), birthdays)
        val model = CalendarModel(calendars, host.asker, BrowserTime, settings, CalendarLink, birthdays = birthdays, holidays = holidays)
        RunningApp(CalendarView(model), resume = model::resume, pause = model::pause)
    },
    WebApp(entry("maps", "Maps", "OpenStreetMap with search and public transport", ToolboxIcons.Maps, "osm", "route", "navigation"), "Tools", 155f, wide = true) { host ->
        val model = mapsModel(Kpui.settings("maps"), host.sample, host.asker)
        RunningApp(MapsView(model), resume = model::resume, pause = model::pause)
    },
    WebApp(entry("health", "Health", "Steps, screen time and water of a made-up day", ToolboxIcons.Health, "steps", "pedometer", "screen time"), "Tools", 120f) {
        val model = SampleUse.model(BrowserTime)
        RunningApp(HealthView(model), resume = model::resume, pause = model::pause)
    },
    WebApp(entry("notes", "Notes", "Notes in Markdown, kept in this browser", ToolboxIcons.Notes, "markdown", "tasks"), "Tools", 45f) {
        val settings = Kpui.settings("notes")
        val platform = object : NotesPlatform {
            override fun openLink(url: String) = openAddress(url)

            // The page has no file picker to offer.
            override val picksPictures: Boolean get() = false
        }
        val model = NotesModel(keptNotes(settings), settings, BrowserDates, platform)
        // What another page of the site wrote meanwhile is read when this one is looked at again.
        onPage(shown = model::start, hidden = model::saveNow)
        RunningApp(NotesView(model), resume = model::start, pause = model::saveNow)
    },
    WebApp(entry("phone", "Phone", "Dial pad and calls, made up here", ToolboxIcons.Phone, "calls", "dialer"), "People", 140f) { host ->
        // A call placed here is made up too: it is answered, goes on until it is hung up, and is in the log then.
        val log = SampleCalls(now())
        lateinit var model: PhoneModel
        val line = MadeUpCalls(BrowserDates, log) { model.contacts.contacts }
        model = PhoneModel(host.asker, pageContacts, line, NamedCalls(log, pageContacts), BrowserDates, Kpui.settings("phone"))
        RunningApp(PhoneWithCalls(PhoneView(model, skins = phoneSkins(Kpui.settings("phone"))), line), resume = model::resume)
    },
    WebApp(entry("contacts", "Contacts", "An address book, kept in this browser", ContactsIcon, "people", "address book"), "People", 185f) { host ->
        val model = PhoneModel(host.asker, pageContacts, dates = BrowserDates, settings = Kpui.settings("contacts"), contactsOnly = true)
        RunningApp(PhoneView(model), resume = model::resume)
    },
    WebApp(entry("messages", "Messages", "SMS and chats, made up here", ToolboxIcons.Messages, "sms", "texts"), "People", 48f) { host ->
        val model = MessagesModel(host.asker, NamedMessages(DeliveredMessages(pageMessages()), pageContacts), BrowserDates)
        RunningApp(MessagesView(model), resume = model::resume, pause = model::pause)
    },
    WebApp(entry("chat", "Chat", "A messenger, with made-up conversations", ToolboxIcons.Chat, "messenger"), "People", 330f, wide = true) { RunningApp(ChatView()) },
    WebApp(entry("music", "Music", "A player with a made-up library", ToolboxIcons.Music, "player", "songs"), "Media", 290f, wide = true) {
        installMusicKeys()
        RunningApp(MusicView())
    },
    WebApp(entry("photos", "Photos", "Albums, search and an editor, for made-up pictures or a folder of yours", ToolboxIcons.Photos, "pictures", "images", "album"), "Media", 340f) { host ->
        val page = PhotosPage(host.asker, window = host.window)
        RunningApp(page, resume = page::resume, pause = page::pause)
    },
    WebApp(entry("camera", "Camera", "Photo and video, with a made-up camera", ToolboxIcons.Camera, "video"), "Media", 250f) {
        val page = CameraPage(::LandscapeRequest)
        RunningApp(page, resume = page.model::resume, pause = page.model::pause)
    },
    WebApp(entry("files", "Files", "A file manager, on a made-up storage or a folder of yours", ToolboxIcons.Files, "folders", "explorer"), "Tools", 215f) { host ->
        val page = FilesPage(pdfs = WebPdfs(host.files))
        RunningApp(page, resume = page::start)
    },
    WebApp(entry("pdf", "PDF reader", "Pages, zoom and search, in a made-up document or a PDF of yours", ToolboxIcons.Pdf, "document", "reader"), "Tools", 0f) { host ->
        val sample = SamplePdf(pictures = ::pdfPicture)
        val pdfs = WebPdfs(host.files)
        val model = PdfModel(PdfSource { PdfOpening.Opened(sample) }, Kpui.settings("pdf"), pdfs.picker { host.window().window }, ::openAddress, pdfs::source)
        RunningApp(PdfView(model), resume = model::start)
    },
    WebApp(entry("settings", "Settings", "The settings of a made-up phone", ToolboxIcons.Settings, "preferences"), "Tools", 30f) { host ->
        val model = SettingsModel(SamplePhoneSettings(), host.asker, { name -> Kpui.settings(name) })
        RunningApp(SettingsView(model), resume = model::resume, pause = model::pause)
    },
    WebApp(entry("logs", "Logs", "A log viewer, on a made-up service log or a file of yours", ToolboxIcons.Logs, "logcat", tool = true), "Tools", 100f, wide = true) {
        val model = LogModel("service.log (made-up)")
        model.append(SampleLogs.text(20_000))
        RunningApp(LogsView(model))
    },
    WebApp(entry("database", "Database", "A database client, on made-up tables", ToolboxIcons.Database, "sqlite", "sql", "tables", tool = true), "Tools", 170f, wide = true) {
        val model = DbModel(SampleDatabase(), now = ::now)
        RunningApp(DbView(model), resume = model::start)
    },
    WebApp(entry("viewer", "Animation viewer", "Models from Blender, Lottie and GIF", ToolboxIcons.Viewer, "gltf", "glb", "3d", "lottie", "blender", tool = true), "Media", 275f, wide = true) { host ->
        val model = ViewerModel(viewerSamples.map { path -> ViewerFile(path.substringAfter('/')) { fetchBytes(host.files + path) } })
        RunningApp(ViewerView(model), resume = model::start)
    },
    WebApp(entry("gallery", "Components", "Every component of kpui on one page", ToolboxIcons.Gallery, "gallery", "demo", "widgets", tool = true), "Tools", 150f, wide = true) {
        RunningApp(GalleryView())
    },
)

/**
 * Saves what the apps keep as a file and brings it back. Not one of [webApps], since it is a page
 * alone: an app that runs beside it in a launcher would go on with what was there before.
 */
internal val backupApp = WebApp(entry("backup", "Backup", "What you wrote here, as a file to keep", BackupIcon, "save", "export", "import", "restore"), "Tools", 160f) {
    val model = BackupModel(Kpui.settings(Backup.OWN_SETTINGS))
    onPage(shown = model::refresh, hidden = {})
    RunningApp(BackupView(model))
}

/**
 * Puts the kpui apps onto a phone over the cable. Alone on its page too: only one program can hold a
 * phone, and in a launcher it would go on holding it behind the others.
 */
internal val installerApp = WebApp(entry("installer", "Apps to your phone", "Puts the kpui apps onto an Android phone over the cable", ToolboxIcons.Installer, "install", "android", "usb", "adb", "update"), "Tools", 190f, wide = true) {
    installerPage()
}

/** The apps that are pages of their own and in no launcher. */
internal val pagesAlone = listOf(installerApp, backupApp)

/** The code editor in the list of all apps. It is the site's page beside this one (`examples/editor/web`), where it has the whole window. */
internal val editorEntry = entry("editor", "Editor", "A code editor, for a folder or a public repository", ToolboxIcons.Editor, "ide", "code", "github", tool = true)

/** What the animation viewer shows without a file, by its path in the page's folder. */
internal val viewerSamples = listOf("planet.glb", "jelly.glb", "walker.glb", "camp.glb", "stage.glb", "sunset.json", "heart.json", "dots.gif").map { "viewer-samples/$it" }

private fun entry(id: String, name: String, about: String, icon: AppIcon, vararg keywords: String, tool: Boolean = false) =
    ToolboxApp(id, name, about, if (tool) ToolboxGroup.Tools else ToolboxGroup.Apps, icon, keywords.toList())

/** The phone app's page of contacts as an app of its own has no drawing among the desktop's icons. */
private val ContactsIcon get() = AppIcon(
    rgb(0x5EC8E5), rgb(0x2B7FB8),
    AppIconLayer("M54,30 a11,11 0 0 1 0,22 a11,11 0 0 1 0,-22 z"),
    AppIconLayer("M32,76 a22,18 0 0 1 44,0 z"),
)

/** A box with an arrow into it. */
private val BackupIcon get() = AppIcon(
    rgb(0x7BC8A4), rgb(0x2F8F68),
    AppIconLayer("M54,30 v26 M43,46 l11,11 l11,-11", stroke = 5f),
    AppIconLayer("M34,58 v14 h40 v-14", stroke = 5f),
)

/** The picture of the [taken]th photo of the made-up camera. */
private class LandscapeRequest(private val taken: Int) : ImageRequest() {
    override val key: Any = "camera-$taken"
    override suspend fun load(width: Int, height: Int): Image = landscape(MediaItem(taken + 1L, 0), width, height)
}
