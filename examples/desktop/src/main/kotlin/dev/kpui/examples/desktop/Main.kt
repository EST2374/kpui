package dev.kpui.examples.desktop

import dev.kpui.examples.apps.calculator.CalculatorModel
import dev.kpui.examples.apps.calculator.CalculatorView
import dev.kpui.examples.apps.calculator.calculatorSkins
import dev.kpui.skin.SkinHost
import dev.kpui.examples.apps.camera.CameraModel
import dev.kpui.examples.apps.camera.CameraView
import dev.kpui.examples.apps.camera.SampleCamera
import dev.kpui.*
import dev.kpui.desktop.ApplicationScope
import dev.kpui.desktop.DesktopStorage
import dev.kpui.desktop.DesktopWindow
import dev.kpui.desktop.FileImage
import dev.kpui.desktop.application
import dev.kpui.desktop.fitScreen
import dev.kpui.desktop.sizedForScreen
import dev.kpui.examples.apps.PlatformAsker
import dev.kpui.examples.apps.asker
import dev.kpui.examples.apps.chat.ChatView
import dev.kpui.examples.apps.gallery.GalleryModel
import dev.kpui.examples.apps.gallery.GalleryView as PhotosView
import dev.kpui.examples.apps.launcher.LauncherClock
import dev.kpui.examples.apps.launcher.LauncherModel
import dev.kpui.examples.apps.launcher.LauncherStore
import dev.kpui.examples.apps.launcher.LauncherView
import dev.kpui.examples.apps.launcher.SampleCatalog
import dev.kpui.examples.apps.launcher.ShellRunner
import dev.kpui.examples.apps.notes.FolderNoteStore
import dev.kpui.examples.apps.notes.NotesModel
import dev.kpui.examples.apps.notes.NotesPlatform
import dev.kpui.examples.apps.notes.NotesView
import dev.kpui.examples.apps.weather.DwdRadar
import dev.kpui.examples.apps.weather.GeoSphereRadar
import dev.kpui.examples.apps.weather.OpenMeteo
import dev.kpui.examples.apps.weather.RadarModel
import dev.kpui.examples.apps.weather.SampleRadar
import dev.kpui.examples.apps.weather.SampleWeather
import dev.kpui.examples.apps.weather.WeatherModel
import dev.kpui.examples.apps.weather.WEATHER_AGENT
import dev.kpui.examples.apps.weather.WeatherView
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import dev.kpui.examples.gallery.FirstFrameProbe
import dev.kpui.examples.gallery.GalleryView
import dev.kpui.examples.platform.JavaFolder
import dev.kpui.examples.platform.httpGet
import java.io.File
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import kotlin.system.exitProcess

/**
 * The gallery in a window, or with `--app=chat`, `--app=photos` (the pictures in
 * `~/Pictures`), `--app=calculator` (in the skin of `--skin=...`, a manifest it follows while it is edited), `--app=camera` (a made-up camera), `--app=notes` (made-up notes, or the Markdown files of `--folder=...`),
 * `--app=calendar` (made-up events, or the calendars in `--folder=...`, which sync with kpui-backend and remind
 * of their events, for which a timer starts it with `--remind`),
 * `--app=contacts` (an address book in `--folder=...`, which syncs with kpui-backend too),
 * `--app=weather` (Open-Meteo, or made-up weather with `--sample`), `--app=settings` (a made-up phone),
 * `--app=pdf` (a made-up document), `--app=maps` (OpenStreetMap, or a made-up island with `--sample`) or
 * `--app=launcher` one of the example apps, `--app=isle` the showcase launcher in 3D, as are `--app=clock` (alarms ring while it runs),
 * `--app=health` (a made-up day), `--app=phone` (with `--skin=...` as the calculator) and `--app=messages` (a made-up phone's); `--app=logs` and `--app=database` the tools, on
 * the file of `--file=...` (a log followed as it grows, an SQLite database) or made-up ones,
 * and each opens another file with its Open button (a log read once, a database as a copy);
 * `--app=viewer` the animation viewer, on the files and folders named after it or its samples;
 * `--app=installer` puts the kpui apps onto a phone over the cable (R12): this checkout's debug build of
 * the released apps, or with `--repo=... --fingerprint=...` an F-Droid repository's;
 * `--app=editor` the code editor of examples/editor on the folder of `--folder=...`;
 * `--app=toolbox` shows them all on one page and opens each in a window of its own (Toolbox.kt);
 * Ctrl+Shift+I shows the inspector in any of them. With
 * `--startup` the program ends after its first frame and prints the memory it held then, for
 * comparing its start with the native program's (roadmap M6).
 */
fun main(args: Array<String>) {
    // The inspector (roadmap D5), in every window of the examples.
    Kpui.keymap.bind("ctrl-shift-i", ToggleInspector)
    // Each app keeps its settings in its own file there: photos.properties, calculator.properties, ...
    DesktopStorage.install("kpui-examples")
    dev.kpui.examples.apps.AppLook.keepIn(Kpui.settings(dev.kpui.examples.apps.AppLook.STORE))
    // Times with twelve hours where the system's language writes them so.
    dev.kpui.examples.apps.TimeStyle.twelveHours = { dev.kpui.examples.platform.systemClock.twelveHours }
    ShellLook.start()
    // The apps' feedback buttons: a report goes to the feedback service where one is named
    // (-Dkpui.feedbackServer=... or KPUI_FEEDBACK_SERVER), else into a mail, or an issue in the browser.
    dev.kpui.examples.apps.Feedback.platform = System.getProperty("os.name") + " " + System.getProperty("os.version") + ", Java " + System.getProperty("java.version")
    System.getProperty("kpui.version")?.let { dev.kpui.examples.apps.Feedback.version = it }
    dev.kpui.examples.apps.Feedback.server = System.getProperty("kpui.feedbackServer") ?: System.getenv("KPUI_FEEDBACK_SERVER")
    dev.kpui.examples.apps.Feedback.open = { address ->
        runCatching { java.awt.Desktop.getDesktop().browse(java.net.URI(address)) }
    }
    dev.kpui.examples.apps.Feedback.openMail = { address ->
        // The desktop's own word for "write a mail"; a desktop without it tries the address as a link.
        runCatching {
            val desktop = java.awt.Desktop.getDesktop()
            if (desktop.isSupported(java.awt.Desktop.Action.MAIL)) desktop.mail(java.net.URI(address)) else desktop.browse(java.net.URI(address))
        }.isSuccess
    }
    val app = args.firstOrNull { it.startsWith("--app=") }?.substringAfter('=')
    val calendars = if (app == "calendar") args.firstOrNull { it.startsWith("--folder=") }?.substringAfter('=')?.let(::File) else null
    if (calendars != null && "--remind" in args) {
        remindOfEvents(calendars.absoluteFile, backend())
        exitProcess(0)
    }
    // One toolbox for the session, one calendar for a folder and one chat for its store: started again, it tells the one that runs and ends here.
    val instance = when {
        app == "toolbox" -> ToolboxInstance.claim() ?: exitProcess(0)
        app == "chat" && "--matrix" in args -> ToolboxInstance.claim(ToolboxInstance.socketPath("kpui-chat")) ?: exitProcess(0)
        calendars != null -> ToolboxInstance.claim(DesktopCalendars.socket(calendars), calendarAsked(args)) ?: exitProcess(0)
        else -> null
    }
    // The calendar that is open would have done it itself.
    val done = args.firstOrNull { it.startsWith("--done=") }
    if (calendars != null && done != null) {
        tickOff(calendars.absoluteFile, backend(), done.substringAfter('='))
        exitProcess(0)
    }
    val later = args.firstOrNull { it.startsWith("--later=") }
    if (calendars != null && later != null) {
        remindLater(calendars.absoluteFile, backend(), later.substringAfter('='))
        exitProcess(0)
    }
    application {
        if (app == "toolbox") openToolbox(args, instance) else openApp(app, args, instance)
    }
}

/**
 * Opens the window of the example app [app] in this application and returns it; the gallery's
 * for a name it does not know. The toolbox (`--app=toolbox`, Toolbox.kt) opens every app this
 * way, so each must do with being one window among others: what it sets up, it sets up here.
 */
internal fun ApplicationScope.openApp(app: String?, args: Array<String>, instance: ToolboxInstance? = null): DesktopWindow {
    return when (app) {
        "chat" -> run {
            // The made-up chats, or with `--matrix` the user's own on a server. Nothing on the screen offers
            // those yet: too much of an app for people to write in is still missing (MESSENGER-ROADMAP).
            val account = backend()
            if ("--matrix" in args) {
                val chats = DesktopChats(
                    this,
                    dev.kpui.examples.messenger.MatrixChats(
                        SystemDates, account, dev.kpui.examples.messenger.LoopbackBrowser { java.awt.Desktop.getDesktop().browse(java.net.URI(it)) },
                        store = dev.kpui.examples.messenger.FileChatStore(File(System.getProperty("user.home"), ".local/share/kpui-examples/chats")),
                    ),
                    account,
                )
                instance?.onStartedAgain = { javax.swing.SwingUtilities.invokeLater { chats.open() } }
                return@run chats.open()!!
            }
            val model = dev.kpui.examples.apps.chat.ChatModel(place = account.savePlace)
            window(title = "Chat", width = 1200, height = 780) { ChatView(model) }.whenClosed { model.release() }
        }
        "photos" -> run {
            // The user's pictures folder, or the folder given with `--folder=...`.
            val folder = args.firstOrNull { it.startsWith("--folder=") }?.substringAfter('=')
                ?: File(System.getProperty("user.home"), "Pictures").path
            lateinit var asker: PlatformAsker
            val model = GalleryModel(object : PlatformAsker {
                override suspend fun <A> ask(request: PlatformRequest<A>): A = asker.ask(request)
                override suspend fun openSettings() {}
            }, FolderMedia(File(folder)), SystemDates, settings = Kpui.settings("photos"))
            window(title = "Photos", width = 900, height = 800) { PhotosView(model) }.also {
                asker = it.window.asker()
                model.resume()
            }.whenClosed { model.release() }
        }
        "calculator" -> run {
            val model = CalculatorModel(Kpui.settings("calculator"))
            val skins = calculatorSkins(Kpui.settings("calculator"), skinFolder("calculator"))
            skins.followFile(args)
            skins.saveShared()
            window(title = "Calculator", width = 400, height = 720) { CalculatorView(model, skins = skins) }.whenClosed {
                skins.release()
                model.release()
            }
        }
        "camera" -> run {
            val model = CameraModel(SampleCamera(), Kpui.settings("camera"))
            window(title = "Camera", width = 400, height = 820) { CameraView(model) }.also { model.resume() }.whenClosed {
                model.pause()
                model.release()
            }
        }
        "notes" -> run {
            val folder = args.firstOrNull { it.startsWith("--folder=") }?.substringAfter('=')
            // A folder of the user's has its pins in the user's settings; the made-up notes keep theirs in memory.
            val platform = object : NotesPlatform {
                override fun openLink(url: String) {
                    if (url.startsWith("http://") || url.startsWith("https://") || url.startsWith("mailto:")) {
                        runCatching { java.awt.Desktop.getDesktop().browse(java.net.URI(url)) }
                    }
                }

                // A picture of the folder's own, by its path from there.
                override fun image(source: String): ImageRequest? {
                    if (folder == null || "://" in source) return null
                    val root = File(folder).canonicalFile
                    val file = File(root, source).canonicalFile
                    return if (file.path.startsWith(root.path + File.separator) && file.isFile) FileImage(file) else null
                }

                // On the UI thread, which is AWT's here: the modal chooser runs the events while
                // it waits, as any dialog does.
                override suspend fun pickExportFolder(): dev.kpui.examples.apps.notes.NotesFolder? {
                    // As large as the window beside it, where Swing's own size is half of that.
                    val dir = sizedForScreen(null) { units ->
                        val chooser = javax.swing.JFileChooser().apply {
                            fileSelectionMode = javax.swing.JFileChooser.DIRECTORIES_ONLY
                            dialogTitle = "Export the notes to a folder"
                            fitScreen(units)
                        }
                        if (chooser.showOpenDialog(null) == javax.swing.JFileChooser.APPROVE_OPTION) chooser.selectedFile else null
                    } ?: return null
                    return object : dev.kpui.examples.apps.notes.NotesFolder {
                        override fun write(name: String, text: String) = File(dir, name).writeText(text)
                        override fun write(name: String, bytes: ByteArray) = File(dir, name).writeBytes(bytes)
                    }
                }
            }
            val store = folder?.let { FolderNoteStore(JavaFolder(File(it))) }
            val model = if (store != null) NotesModel(store, Kpui.settings("notes"), SystemDates, platform)
            else NotesModel(platform = platform)
            // A folder of the user's can sync with their kpui-backend (its roadmap B4); the
            // made-up notes never leave this program.
            val sync = folder?.let {
                dev.kpui.examples.apps.notes.NotesSync(model, backend(), dev.kpui.backend.FileSyncStore(File(it, ".kpui-sync.json")))
            }
            val skins = dev.kpui.examples.apps.notes.notesSkins(Kpui.settings("notes"), skinFolder("notes"))
            skins.followFile(args)
            skins.saveShared()
            window(title = "Notes", width = 420, height = 780) { NotesView(model, sync = sync, skins = skins) }.also { model.start() }.whenClosed {
                skins.release()
                // The note being written is saved by it, and is on the disk before the program ends.
                model.release()
                sync?.release()
                store?.flush()
            }
        }
        "files" -> run {
            // A folder of the user's (`--folder=`), or a made-up phone storage in a temporary folder.
            val folder = args.firstOrNull { it.startsWith("--folder=") }?.substringAfter('=')?.let(::File)
                ?: java.nio.file.Files.createTempDirectory("kpui-files").toFile().also {
                    it.deleteOnExit()
                    dev.kpui.examples.apps.files.SampleFiles.create(it, System.currentTimeMillis())
                }
            val platform = object : dev.kpui.examples.apps.files.FilesPlatform {
                // The system shows a file in its program; what it would start instead stays shut.
                override fun open(item: dev.kpui.examples.apps.files.FileItem): Boolean {
                    val file = File(folder, item.path)
                    if (dev.kpui.examples.apps.files.startsWhenOpened(file)) return false
                    return runCatching { java.awt.Desktop.getDesktop().open(file) }.isSuccess
                }
            }
            val model = dev.kpui.examples.apps.files.FilesModel(
                dev.kpui.examples.apps.files.DiskFiles(folder, folder.name, madeUp = args.none { it.startsWith("--folder=") }, pictures = { file, kind ->
                    if (kind == dev.kpui.examples.apps.files.FileKind.Image) dev.kpui.desktop.FileImage(file) else null
                }), Kpui.settings("files"), SystemDates, platform,
            )
            window(title = "Files", width = 420, height = 800) { dev.kpui.examples.apps.files.FilesView(model) }.also { model.start() }.whenClosed { model.release() }
        }
        "logs" -> run {
            // A log file followed as it grows (`--file=...`), or a made-up service log.
            val file = args.firstOrNull { it.startsWith("--file=") }?.substringAfter('=')?.let(::File)
            val model = dev.kpui.examples.apps.logs.LogModel(file?.name ?: "service.log (made-up)")
            if (file != null) {
                // Read where it lies and followed as it grows; another file opened from the viewer replaces it.
                model.openFile(file.name, follow = true) {
                    dev.kpui.examples.apps.logs.logFile(java.nio.channels.FileChannel.open(file.toPath()))
                }
            } else {
                model.append(dev.kpui.examples.apps.logs.SampleLogs.text(20_000))
            }
            window(title = "Logs", width = 1200, height = 780) { dev.kpui.examples.apps.logs.LogsView(model) }.whenClosed { model.release() }
        }
        "database" -> run {
            // An SQLite file (`--file=...`), or one made with the sample tables.
            val file = args.firstOrNull { it.startsWith("--file=") }?.substringAfter('=')?.let(::File)
            val model = dev.kpui.examples.apps.db.DbModel(JdbcDatabase(file), now = System::currentTimeMillis, opener = JdbcDatabase::copyOf)
            window(title = "Database", width = 1200, height = 780) { dev.kpui.examples.apps.db.DbView(model) }.also { model.start() }.whenClosed {
                model.release()
                runCatching { model.database.close() }
            }
        }
        "weather" -> run {
            // Open-Meteo for real, or made-up weather with `--sample`; the desktop cannot tell where it is.
            val sample = "--sample" in args
            val get: suspend (String) -> String = { url -> httpGet(url, WEATHER_AGENT).textOrThrow() }
            val service = if (sample) SampleWeather(System::currentTimeMillis) else OpenMeteo(get)
            val warnings = if (sample) {
                dev.kpui.examples.apps.weather.SampleWarnings(System::currentTimeMillis)
            } else {
                dev.kpui.examples.apps.weather.GeoSphereWarnings(get)
            }
            val radar = if (sample) {
                RadarModel(SampleRadar(System::currentTimeMillis))
            } else {
                val store = dev.kpui.examples.apps.maps.TileStore(File(System.getProperty("user.home"), ".cache/kpui-maps/tiles"))
                RadarModel(
                    listOf(
                        DwdRadar(get, System::currentTimeMillis),
                        GeoSphereRadar({ url -> withContext(Dispatchers.IO) { java.net.URI(url).toURL().readBytes() } }),
                    ),
                    tiles = RadarModel.ground(dev.kpui.examples.apps.maps.UrlHttp(), store, ::drawTile),
                )
            }
            val model = WeatherModel(service, Kpui.settings("weather"), warningService = warnings, radar = radar)
            window(title = "Weather", width = 420, height = 820) { WeatherView(model) }.also { model.resume() }.whenClosed { model.release() }
        }
        "settings" -> run {
            // A made-up phone: the desktop has no such settings, and no roles to hold. The
            // apps' switches are the real ones, in the files the desktop's apps read.
            lateinit var asker: PlatformAsker
            val model = dev.kpui.examples.apps.settings.SettingsModel(
                dev.kpui.examples.apps.settings.SamplePhoneSettings(),
                object : PlatformAsker {
                    override suspend fun <A> ask(request: PlatformRequest<A>): A = asker.ask(request)
                    override suspend fun openSettings() {}
                },
                { name -> Kpui.settings(name) },
            )
            window(title = "Settings", width = 420, height = 820) { dev.kpui.examples.apps.settings.SettingsView(model, shell = ShellLook.look) }.also {
                asker = it.window.asker()
                model.resume()
            }.whenClosed {
                model.pause()
                model.release()
            }
        }
        "pdf" -> run {
            // A made-up document, drawn by the desktop itself: there is no PDF renderer here.
            val sample = dev.kpui.examples.apps.pdf.SamplePdf(pictures = ::samplePdfPicture)
            val model = dev.kpui.examples.apps.pdf.PdfModel(
                dev.kpui.examples.apps.pdf.PdfSource { dev.kpui.examples.apps.pdf.PdfOpening.Opened(sample) },
                Kpui.settings("pdf"),
                openAddress = { address -> runCatching { java.awt.Desktop.getDesktop().browse(java.net.URI(address)) } },
            )
            window(title = "PDF reader", width = 520, height = 820) { dev.kpui.examples.apps.pdf.PdfView(model) }.also { model.start() }.whenClosed { model.release() }
        }
        "maps" -> run {
            // OpenStreetMap's tiles and search for real, kept under the user's cache folder as
            // the tile server's policy asks; or, with `--sample`, an island drawn here that
            // asks nobody. The desktop cannot tell where it is, so there is no button for that.
            val sample = "--sample" in args
            val http = if (sample) dev.kpui.examples.apps.maps.SampleMapServer(::sampleMapTile) else dev.kpui.examples.apps.maps.UrlHttp()
            val store = if (sample) null else dev.kpui.examples.apps.maps.TileStore(File(System.getProperty("user.home"), ".cache/kpui-maps/tiles"))
            val settings = if (sample) SettingsStore.inMemory(mapOf("camera" to "0.5\t0.5\t15.0"), "maps-sample") else Kpui.settings("maps")
            val platform = object : dev.kpui.examples.apps.maps.MapsPlatform {
                override fun follow(onFix: (dev.kpui.examples.apps.maps.MapFix) -> Unit) = AutoCloseable { }

                override fun open(link: String): Boolean = runCatching {
                    // A browser takes web pages; nothing here takes a geo: link.
                    if (!link.startsWith("https://")) return false
                    java.awt.Desktop.getDesktop().browse(java.net.URI(link))
                    true
                }.getOrDefault(false)

                override val drawTiles: (dev.kpui.examples.apps.maps.TilePicture) -> dev.kpui.Image? = ::drawTile
                override val darkTiles: (ByteArray) -> dev.kpui.Image? = ::darkTile
            }
            val model = dev.kpui.examples.apps.maps.MapsModel(http, store, settings, platform)
            if (store != null) Thread({ store.trim() }, "kpui-maps-trim").apply { isDaemon = true }.start()
            window(title = "Maps", width = 1000, height = 760) { dev.kpui.examples.apps.maps.MapsView(model) }.also { model.resume() }.whenClosed {
                model.pause()
                model.release()
            }
        }
        "launcher" -> run {
            // Made-up apps: the desktop has none a phone launcher could show.
            val model = LauncherModel(
                SampleCatalog(suite = true), systemClock, store = PreferencesStore, guideNewUsers = true,
                // Windows has no such shell, and so no commands.
                commandRunner = if (File("/bin/sh").canExecute()) ShellRunner("/bin/sh", File(System.getProperty("user.home"))) else null,
            )
            val skins = dev.kpui.examples.apps.launcher.launcherSkins(Kpui.settings("launcher"), skinFolder("launcher"))
            skins.followFile(args)
            skins.saveShared()
            window(title = "Launcher", width = 400, height = 820) { LauncherView(model, skins = skins) }.also { model.startClock() }.whenClosed {
                model.release()
                skins.release()
            }
        }
        "isle" -> run {
            // The showcase launcher, with the same made-up apps; settings of its own.
            val today = LocalDateTime.now()
            val model = dev.kpui.examples.apps.isle.IsleModel(
                SampleCatalog(), systemClock, { LocalDateTime.now().let { it.hour * 60 + it.minute } },
                dev.kpui.CalendarDate(today.year, today.monthValue, today.dayOfMonth), Kpui.settings("isle"),
                kinds = dev.kpui.examples.apps.isle.SampleKinds,
            )
            window(title = "Isle", width = 430, height = 880) { dev.kpui.examples.apps.isle.IsleView(model, wheel = true) }
        }
        "clock" -> run {
            // The computer's time; alarms and the timer ring while the program runs (Toolbox.kt).
            val platform = DesktopClockPlatform()
            val model = dev.kpui.examples.apps.clock.ClockModel(Kpui.settings("clock"), SystemClockTime, platform)
            platform.model = model
            // What rings for the calendar's events, while both are open.
            val linked = CalendarLink.observe { model.setLinked(it) }
            window(title = "Clock", width = 420, height = 820) { dev.kpui.examples.apps.clock.ClockView(model) }.also { opened ->
                model.refresh()
                model.resume()
            }.whenClosed {
                linked.cancel()
                model.pause()
                platform.close()
                model.release()
            }
        }
        "calendar" -> run {
            // The user's calendars in a folder (`--folder=`), one that other calendar programs read as well and that
            // syncs with their kpui-backend (its roadmap B14), or made-up ones around today. The user's remind of their
            // events (DesktopReminders.kt). What is named beside the folder (calendarAsked) opens over them.
            val time = SystemClockTime
            val today = dev.kpui.examples.apps.calendar.WallTime.day(dev.kpui.examples.apps.calendar.WallTime.of(time.now(), time.zone))
            val folder = args.firstOrNull { it.startsWith("--folder=") }?.substringAfter('=')?.let { File(it).absoluteFile }
            val calendars = folder?.let { DesktopCalendars(it, backend()) }
            val sync = calendars?.sync()
            val settings = Kpui.settings(if (folder == null) "calendar" else OWN_CALENDAR_SETTINGS)
            val reminders = if (calendars != null && DesktopNotifications.available) DesktopReminders(calendars, settings) else null
            var opened: DesktopWindow? = null
            val holidays = calendars?.holidays ?: dev.kpui.examples.apps.calendar.HolidayCalendar(settings)
            val model = dev.kpui.examples.apps.calendar.CalendarModel(
                calendars?.all ?: dev.kpui.examples.apps.calendar.JoinedCalendars.withHolidays(dev.kpui.examples.apps.calendar.MemoryCalendars.sample(today), holidays), ThisComputer { opened!! }, time, settings,
                if (calendars != null) DesktopCalendarPlatform(reminders) else CalendarLink, hasOwn = { calendars != null }, subscriptions = calendars?.web, birthdays = calendars?.birthdays, holidays = holidays,
            )
            fun open(asked: String) {
                when {
                    asked == "show" -> {}
                    asked.startsWith("--event=") -> model.openLink(asked.substringAfter('='))
                    asked.startsWith("--done=") -> model.doneLink(asked.substringAfter('='))
                    asked.startsWith("--later=") -> laterAsked(asked.substringAfter('='))?.let { (link, minutes) -> reminders?.later(link, minutes) }
                    asked.startsWith("webcal", ignoreCase = true) -> if (calendars != null) model.askSubscribe(asked)
                    else -> {
                        val file = File(asked)
                        model.importFile(file.name) {
                            withContext(Dispatchers.IO) {
                                if (file.length() > dev.kpui.examples.apps.calendar.CalendarFile.MOST_BYTES) throw java.io.IOException("too large for a calendar")
                                file.readBytes()
                            }
                        }
                    }
                }
            }
            var reminding: Subscription? = null
            window(title = "Calendar", width = 1000, height = 760) { dev.kpui.examples.apps.calendar.CalendarView(model, sync = sync) }.also {
                opened = it
                model.resume()
                sync?.start()
                reminding = reminders?.start()
                open(calendarAsked(args))
                instance?.onStartedAgain = { asked ->
                    javax.swing.SwingUtilities.invokeLater {
                        // A tick needs no window, and neither does a reminder that is put off.
                        if (!asked.startsWith("--done=") && !asked.startsWith("--later=")) raise(it)
                        open(asked)
                    }
                }
            }.whenClosed {
                reminding?.cancel()
                model.pause()
                sync?.release()
                model.release()
            }
        }
        "health" -> run {
            // A computer has no step sensor and keeps no record of its use: a made-up person's.
            val model = dev.kpui.examples.apps.health.SampleUse.model(SystemClockTime)
            window(title = "Health", width = 420, height = 820) { dev.kpui.examples.apps.health.HealthView(model) }.also { model.resume() }.whenClosed {
                model.pause()
                model.release()
            }
        }
        "phone" -> run {
            // A made-up phone: its contacts and calls, which are of today, and a line whose calls
            // are made up too, timed by the computer's clock.
            val dates = SystemDates
            val log = dev.kpui.examples.apps.phone.SampleCalls(dates.now())
            lateinit var model: dev.kpui.examples.apps.phone.PhoneModel
            val line = dev.kpui.examples.apps.phone.MadeUpCalls(dates, log) { model.contacts.contacts }
            model = dev.kpui.examples.apps.phone.PhoneModel(MadeUpPhone, line = line, callLog = log, dates = dates, settings = Kpui.settings("phone"))
            val skins = dev.kpui.examples.apps.phone.phoneSkins(Kpui.settings("phone"), skinFolder("phone"))
            skins.followFile(args)
            skins.saveShared()
            window(title = "Phone", width = 420, height = 820) {
                dev.kpui.examples.apps.phone.PhoneWithCalls(dev.kpui.examples.apps.phone.PhoneView(model, skins = skins), line)
            }.also { model.resume() }.whenClosed { skins.release() }
        }
        "contacts" -> run {
            // The user's contacts in a folder (`--folder=`), as the calendar's: vCards that khard and
            // vdirsyncer read too, in step with kpui-backend (its roadmap B13). Without one they are
            // kept in the examples' own folder, since a computer has no contacts to show instead.
            val folder = File(
                args.firstOrNull { it.startsWith("--folder=") }?.substringAfter('=')
                    ?: (System.getProperty("user.home") + "/.local/share/kpui-examples/contacts"),
            )
            val backend = backend()
            val stored = dev.kpui.examples.apps.contacts.stored.StoredContacts(
                JavaFolder(folder), starting = true, place = { dev.kpui.examples.apps.contacts.stored.ContactsSync.place(backend, "This computer") },
            )
            val sync = dev.kpui.examples.apps.contacts.stored.ContactsSync(stored, backend, dev.kpui.backend.FileSyncStore(File(folder, ".kpui-sync.json")))
            val model = dev.kpui.examples.apps.phone.PhoneModel(MadeUpPhone, stored, settings = Kpui.settings("contacts"), contactsOnly = true)
            window(title = "Contacts", width = 460, height = 760) { dev.kpui.examples.apps.phone.PhoneView(model, account = sync.account()) }.also { model.resume() }
                .whenClosed { sync.release() }
        }
        "messages" -> run {
            // Made-up conversations, on a phone whose messages app this is.
            val model = dev.kpui.examples.apps.messages.MessagesModel(
                MadeUpPhone,
                links = dev.kpui.examples.apps.links.WebLinks(
                    dev.kpui.examples.apps.links.UrlLinkHttp(),
                    // A picture of a sensible size only: Skia reads the size before the pixels.
                    decode = { bytes -> dev.kpui.decodeImage(bytes).takeIf { it.width.toLong() * it.height <= 40_000_000L } },
                    opener = { target ->
                        val desktop = java.awt.Desktop.getDesktop()
                        runCatching {
                            when (target) {
                                is dev.kpui.examples.apps.messages.TextTarget.Web -> desktop.browse(java.net.URI(target.address))
                                is dev.kpui.examples.apps.messages.TextTarget.Email -> desktop.mail(java.net.URI("mailto", target.address, null))
                                // No dial pad, map or calendar that every computer has takes the rest.
                                else -> {}
                            }
                        }
                    },
                ),
            )
            window(title = "Messages", width = 420, height = 820) { dev.kpui.examples.apps.messages.MessagesView(model) }.also { model.resume() }.whenClosed {
                model.pause()
                model.release()
            }
        }
        "installer" -> run {
            // The apps of an F-Droid repository whose key is given; in a checkout the debug build
            // of the released apps, to try a change before it is released; elsewhere (the toolbox
            // from the application menu) the project's repository, whose key is built in.
            val repo = args.firstOrNull { it.startsWith("--repo=") }?.substringAfter('=')
            val key = args.firstOrNull { it.startsWith("--fingerprint=") }?.substringAfter('=') ?: dev.kpui.examples.apps.installer.PROJECT_REPOSITORY_KEY
            val checkout = dev.kpui.examples.apps.installer.BuildShelf.checkoutAbove(File("."))
            val shelf = when {
                repo != null -> dev.kpui.examples.apps.installer.FdroidShelf(repo, key)
                checkout != null -> dev.kpui.examples.apps.installer.BuildShelf(checkout)
                else -> dev.kpui.examples.apps.installer.FdroidShelf(dev.kpui.examples.apps.installer.PROJECT_REPOSITORY, key)
            }
            val model = dev.kpui.examples.apps.installer.InstallerModel(shelf, dev.kpui.examples.apps.installer.AdbBridge())
            window(title = "kpui apps for your phone", width = 1040, height = 720) { dev.kpui.examples.apps.installer.InstallerView(model) }
                .also { model.start() }.whenClosed { model.release() }
        }
        "viewer" -> run {
            // The files and folders named on the command line, as a file manager's "Open with"
            // does, or the samples; more are opened with its button or dropped onto the window.
            val files = args.filter { !it.startsWith("--") }.map { File(it).absoluteFile }
            val model = dev.kpui.examples.apps.viewer.ViewerModel(viewerSamples())
            window(title = "Animation viewer", width = 1180, height = 800) { dev.kpui.examples.apps.viewer.ViewerView(model) }.also {
                if (files.isEmpty()) model.start() else model.open(dev.kpui.examples.apps.viewer.viewerFiles(files))
            }.whenClosed { model.release() }
        }
        "editor" -> run {
            // The code editor of examples/editor on the folder of `--folder=...`, or the one the
            // program was started in, with the language servers that are installed. Its own
            // program (`:examples:editor:desktop:run`) also opens single files and remote projects.
            val folder = File(args.firstOrNull { it.startsWith("--folder=") }?.substringAfter('=') ?: ".").absoluteFile.normalize()
            val ide = dev.kpui.editor.ui.IdeView(dev.kpui.editor.model.NioProjectFs, folder.path, dev.kpui.editor.model.lsp.ProcessLspTransport.defaults())
            window(title = "kpui Editor — ${folder.name}", width = 1200, height = 800) { ide }
        }
        else -> run {
            val startup = "--startup" in args
            window(title = "kpui Gallery", width = 1100, height = 760) {
                if (startup) FirstFrameProbe(GalleryView()) { reportAndExit() } else GalleryView()
            }
        }
    }
}

/**
 * Runs [block] once this window is closed, and returns the window. In a program of several
 * windows (Toolbox.kt) an app's model outlives its window, and so does what it started: every
 * app ends that here, so that nothing of a closed app loads, ticks or rings on.
 */
internal fun DesktopWindow.whenClosed(block: () -> Unit): DesktopWindow {
    frame.addWindowListener(object : java.awt.event.WindowAdapter() {
        override fun windowClosed(event: java.awt.event.WindowEvent) = block()
    })
    return this
}

/** What the animation viewer shows without a file: the pictures of `viewer-samples`, in this program's resources. */
private fun viewerSamples(): List<dev.kpui.examples.apps.viewer.ViewerFile> =
    dev.kpui.examples.apps.viewer.VIEWER_SAMPLES.map { name ->
        dev.kpui.examples.apps.viewer.ViewerFile(name) {
            withContext(Dispatchers.IO) {
                ToolboxInstance::class.java.getResourceAsStream("/viewer-samples/$name")!!.use { it.readBytes() }
            }
        }
    }

/** The phone behind the made-up phone app and messages: it allows what they ask for. */
internal object MadeUpPhone : PlatformAsker {
    @Suppress("UNCHECKED_CAST")
    override suspend fun <A> ask(request: PlatformRequest<A>): A = when (request) {
        is PermissionRequest -> PermissionAnswer(request.permissions.associateWith { PermissionState.Granted }) as A
        is RoleRequest -> true as A
        else -> request.fallback
    }

    override suspend fun openSettings() {}
}

/** Where the skins of [app] that have pictures are kept, beside its settings. */
private fun skinFolder(app: String) =
    dev.kpui.examples.apps.skins.SkinFolder(dev.kpui.examples.platform.JavaFolder(File(DesktopStorage.configFolder("kpui-examples"), "skins/$app")))

/** A computer has no app to hand a skin to that was made here, so it is saved where the user says. */
private fun SkinHost.saveShared() {
    hand = { _, file -> saveFile(java.awt.KeyboardFocusManager.getCurrentKeyboardFocusManager().activeWindow, file) }
}

/** `--skin=my-skin.json` shows a designer's skin, a manifest or a ZIP file, and follows it as it is saved (docs/SKINS.md). */
private fun SkinHost.followFile(args: Array<String>) {
    val path = args.firstOrNull { it.startsWith("--skin=") }?.substringAfter('=') ?: return
    val file = File(path).absoluteFile
    val skin = dev.kpui.examples.apps.skins.DesignedSkin(dev.kpui.examples.platform.JavaFolder(file.parentFile), file.name)
    follow(skin::read) { check ->
        println(if (check.isClean) "$path: ${check.skin.name} is fine" else "$path:")
        check.issues.forEach { println("  $it") }
    }
}

/**
 * What a start of the calendar asks it to open: a calendar file by its path or the `file:` address the
 * desktop hands one over with, to be added; a `webcal:` link, to subscribe to; an event, `--event=...`, as
 * its reminder names it; a task to tick off, `--done=...`; a reminder to show again, `--later=...`; or nothing but the calendar, "show". The one that
 * runs is told so too.
 */
private fun calendarAsked(args: Array<String>): String {
    args.firstOrNull { it.startsWith("--event=") || it.startsWith("--done=") || it.startsWith("--later=") }?.let { return it }
    val named = args.firstOrNull { !it.startsWith("--") } ?: return "show"
    return when {
        named.startsWith("webcal", ignoreCase = true) && "://" in named -> named
        named.startsWith("file:") -> File(java.net.URI(named)).path
        else -> File(named).absolutePath
    }
}

/** What the calendar asks of a computer: files come from the system's dialog, and one to share is saved, since there is no app to hand it to. */
private class ThisComputer(private val window: () -> DesktopWindow) : PlatformAsker {
    @Suppress("UNCHECKED_CAST")
    override suspend fun <A> ask(request: PlatformRequest<A>): A = when (request) {
        is PickFilesRequest -> window().window.ask(request)
        is ShareFilesRequest -> request.files.forEach { saveFile(window().frame, it) } as A
        else -> MadeUpPhone.ask(request)
    }

    override suspend fun openSettings() {}
}

/** The launcher's layout in the user's Java preferences, so a changed dock is there on the next run. */
private object PreferencesStore : LauncherStore {
    private val node = java.util.prefs.Preferences.userRoot().node("dev/kpui/examples/launcher")

    override fun load(): String? = node.get("layout", null)

    override fun save(text: String) {
        node.put("layout", text)
        node.flush()
    }

    override fun keep(name: String, text: String) {
        val key = "layout.$name"
        if (node.get(key, null) == null) {
            node.put(key, text)
            node.flush()
        }
    }
}

/** The launcher's clock, in the system's time zone. */
private val systemClock = LauncherClock {
    val now = LocalDateTime.now()
    now.format(DateTimeFormatter.ofPattern("HH:mm")) to now.format(DateTimeFormatter.ofPattern("EEEE, d MMMM"))
}

/** Prints the resident memory now and at most so far (Linux), and ends the program. */
private fun reportAndExit() {
    val status = File("/proc/self/status").takeIf { it.exists() }?.readLines().orEmpty()
    val memory = status.filter { it.startsWith("VmRSS") || it.startsWith("VmHWM") }.joinToString(", ") { it.replace(Regex("\\s+"), " ") }
    println("first frame: $memory")
    exitProcess(0)
}

/** This computer's account on kpui-backend, one for the notes, the calendar and the contacts, which may be programs of their own. */
private fun backend(): dev.kpui.backend.Backend =
    dev.kpui.backend.Backend.shared(app = dev.kpui.backend.AppInfo("examples", System.getProperty("kpui.version") ?: "0", desktopPlatform()) {
        // The desktop's programs are built from the repository.
        dev.kpui.examples.apps.Feedback.open("https://github.com/EST2374/kpui")
    }) { dev.kpui.backend.DeviceInfo(computerName(), desktopPlatform()) }
        .also {
            it.turns = File(DesktopStorage.configFolder("kpui-examples"), "kpui-backend.lock")
            if (it.savePlace == null) it.savePlace = dev.kpui.backend.FileSavePlace { name -> placeFor(java.awt.KeyboardFocusManager.getCurrentKeyboardFocusManager().activeWindow, name) }
        }

/** What this computer is called, for the list of devices on kpui-backend. */
private fun computerName(): String =
    (System.getenv("HOSTNAME") ?: System.getenv("COMPUTERNAME") ?: runCatching { java.net.InetAddress.getLocalHost().hostName }.getOrNull())
        ?.takeIf { it.isNotBlank() }?.take(64) ?: "Computer"

/** The contract's name of this computer's system. */
private fun desktopPlatform(): String {
    val os = System.getProperty("os.name").orEmpty().lowercase()
    return when {
        "linux" in os -> "linux"
        "windows" in os -> "windows"
        "mac" in os -> "macos"
        else -> "other"
    }
}
