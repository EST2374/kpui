package dev.kpui.examples.desktop

import dev.kpui.examples.apps.calculator.CalculatorModel
import dev.kpui.examples.apps.calculator.CalculatorView
import dev.kpui.examples.apps.camera.CameraModel
import dev.kpui.examples.apps.camera.CameraView
import dev.kpui.examples.apps.camera.SampleCamera
import dev.kpui.*
import dev.kpui.desktop.DesktopStorage
import dev.kpui.desktop.FileImage
import dev.kpui.desktop.application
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
import dev.kpui.examples.apps.music.MusicView
import dev.kpui.examples.apps.music.installMusicKeys
import dev.kpui.examples.apps.notes.FolderNoteStore
import dev.kpui.examples.apps.notes.NotesModel
import dev.kpui.examples.apps.notes.NotesPlatform
import dev.kpui.examples.apps.notes.NotesView
import dev.kpui.examples.apps.weather.OpenMeteo
import dev.kpui.examples.apps.weather.SampleWeather
import dev.kpui.examples.apps.weather.WeatherModel
import dev.kpui.examples.apps.weather.WeatherView
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import dev.kpui.examples.gallery.FirstFrameProbe
import dev.kpui.examples.gallery.GalleryView
import java.io.File
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import kotlin.system.exitProcess

/**
 * The gallery in a window, or with `--app=chat`, `--app=music`, `--app=photos` (the pictures in
 * `~/Pictures`), `--app=calculator`, `--app=camera` (a made-up camera), `--app=notes` (made-up notes, or the Markdown files of `--folder=...`),
 * `--app=weather` (Open-Meteo, or made-up weather with `--sample`), `--app=settings` (a made-up phone),
 * `--app=pdf` (a made-up document), `--app=maps` (OpenStreetMap, or a made-up island with `--sample`) or
 * `--app=launcher` one of the example apps, `--app=isle` the showcase launcher in 3D; `--app=logs` and `--app=database` the tools, on
 * the file of `--file=...` (a log followed as it grows, an SQLite database) or made-up ones,
 * and each opens another file with its Open button (a log read once, a database as a copy);
 * Ctrl+Shift+I shows the inspector in any of them. With
 * `--startup` the program ends after its first frame and prints the memory it held then, for
 * comparing its start with the native program's (roadmap M6).
 */
fun main(args: Array<String>) {
    // The inspector (roadmap D5), in every window of the examples.
    Kpui.keymap.bind("ctrl-shift-i", ToggleInspector)
    // Each app keeps its settings in its own file there: photos.properties, calculator.properties, ...
    DesktopStorage.install("kpui-examples")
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
    when (args.firstOrNull { it.startsWith("--app=") }?.substringAfter('=')) {
        "chat" -> {
            application { window(title = "Chat", width = 1200, height = 780) { ChatView() } }
        }
        "music" -> {
            installMusicKeys()
            application { window(title = "Music", width = 1280, height = 800) { MusicView() } }
        }
        "photos" -> application {
            // The user's pictures folder, or the folder given with `--folder=...`.
            val folder = args.firstOrNull { it.startsWith("--folder=") }?.substringAfter('=')
                ?: File(System.getProperty("user.home"), "Pictures").path
            lateinit var asker: PlatformAsker
            val model = GalleryModel(object : PlatformAsker {
                override suspend fun <A> ask(request: PlatformRequest<A>): A = asker.ask(request)
                override suspend fun openSettings() {}
            }, FolderMedia(File(folder)), SystemDates, settings = Kpui.settings("photos"))
            window(title = "Photos", width = 900, height = 800) { PhotosView(model) }.also { asker = it.window.asker() }
            model.resume()
        }
        "calculator" -> application {
            val model = CalculatorModel(Kpui.settings("calculator"))
            window(title = "Calculator", width = 400, height = 720) { CalculatorView(model) }
        }
        "camera" -> application {
            val model = CameraModel(SampleCamera(), Kpui.settings("camera"))
            window(title = "Camera", width = 400, height = 820) { CameraView(model) }
            model.resume()
        }
        "notes" -> application {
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
                    val chooser = javax.swing.JFileChooser().apply {
                        fileSelectionMode = javax.swing.JFileChooser.DIRECTORIES_ONLY
                        dialogTitle = "Export the notes to a folder"
                    }
                    if (chooser.showOpenDialog(null) != javax.swing.JFileChooser.APPROVE_OPTION) return null
                    val dir = chooser.selectedFile
                    return object : dev.kpui.examples.apps.notes.NotesFolder {
                        override fun write(name: String, text: String) = File(dir, name).writeText(text)
                    }
                }
            }
            val model = if (folder != null) NotesModel(FolderNoteStore(File(folder)), Kpui.settings("notes"), SystemDates, platform)
            else NotesModel(platform = platform)
            // A folder of the user's can sync with their kpui-backend (its roadmap B4); the
            // made-up notes never leave this program.
            val sync = folder?.let {
                val backend = dev.kpui.backend.Backend(Kpui.settings("kpui-backend"), dev.kpui.backend.DeviceInfo(computerName(), desktopPlatform()))
                dev.kpui.examples.apps.notes.NotesSync(model, backend, dev.kpui.backend.FileSyncStore(File(it, ".kpui-sync.json")))
            }
            window(title = "Notes", width = 420, height = 780) { NotesView(model, sync = sync) }
            model.start()
        }
        "files" -> application {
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
            window(title = "Files", width = 420, height = 800) { dev.kpui.examples.apps.files.FilesView(model) }
            model.start()
        }
        "logs" -> application {
            // A log file followed as it grows (`--file=...`), or a made-up service log.
            val file = args.firstOrNull { it.startsWith("--file=") }?.substringAfter('=')?.let(::File)
            val model = dev.kpui.examples.apps.logs.LogModel(file?.name ?: "service.log (made-up)")
            if (file != null) {
                // Read where it lies and followed as it grows; another file opened from the viewer replaces it.
                model.openFile(file.name, follow = true) {
                    dev.kpui.examples.apps.logs.LogFile.Seekable(java.nio.channels.FileChannel.open(file.toPath()))
                }
            } else {
                model.append(dev.kpui.examples.apps.logs.SampleLogs.text(20_000))
            }
            window(title = "Logs", width = 1200, height = 780) { dev.kpui.examples.apps.logs.LogsView(model) }
        }
        "database" -> application {
            // An SQLite file (`--file=...`), or one made with the sample tables.
            val file = args.firstOrNull { it.startsWith("--file=") }?.substringAfter('=')?.let(::File)
            val model = dev.kpui.examples.apps.db.DbModel(JdbcDatabase(file), now = System::currentTimeMillis, opener = JdbcDatabase::copyOf)
            window(title = "Database", width = 1200, height = 780) { dev.kpui.examples.apps.db.DbView(model) }
            model.start()
        }
        "weather" -> application {
            // Open-Meteo for real, or made-up weather with `--sample`; the desktop cannot tell where it is.
            val sample = "--sample" in args
            val get: suspend (String) -> String = { url -> withContext(Dispatchers.IO) { java.net.URI(url).toURL().readText() } }
            val service = if (sample) SampleWeather(System::currentTimeMillis) else OpenMeteo(get)
            val warnings = if (sample) {
                dev.kpui.examples.apps.weather.SampleWarnings(System::currentTimeMillis)
            } else {
                dev.kpui.examples.apps.weather.GeoSphereWarnings(get)
            }
            val model = WeatherModel(service, Kpui.settings("weather"), warningService = warnings)
            window(title = "Weather", width = 420, height = 820) { WeatherView(model) }
            model.resume()
        }
        "settings" -> application {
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
            window(title = "Settings", width = 420, height = 820) { dev.kpui.examples.apps.settings.SettingsView(model) }.also { asker = it.window.asker() }
            model.resume()
        }
        "pdf" -> application {
            // A made-up document, drawn by the desktop itself: there is no PDF renderer here.
            val sample = dev.kpui.examples.apps.pdf.SamplePdf(pictures = ::samplePdfPicture)
            val model = dev.kpui.examples.apps.pdf.PdfModel(
                dev.kpui.examples.apps.pdf.PdfSource { dev.kpui.examples.apps.pdf.PdfOpening.Opened(sample) },
                Kpui.settings("pdf"),
                openAddress = { address -> runCatching { java.awt.Desktop.getDesktop().browse(java.net.URI(address)) } },
            )
            window(title = "PDF reader", width = 520, height = 820) { dev.kpui.examples.apps.pdf.PdfView(model) }
            model.start()
        }
        "maps" -> application {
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
            window(title = "Maps", width = 1000, height = 760) { dev.kpui.examples.apps.maps.MapsView(model) }
            model.resume()
        }
        "launcher" -> application {
            // Made-up apps: the desktop has none a phone launcher could show.
            val model = LauncherModel(SampleCatalog(), systemClock, store = PreferencesStore)
            window(title = "Launcher", width = 400, height = 820) { LauncherView(model) }
            model.startClock()
        }
        "isle" -> application {
            // The showcase launcher, with the same made-up apps; settings of its own.
            val today = LocalDateTime.now()
            val model = dev.kpui.examples.apps.isle.IsleModel(
                SampleCatalog(), systemClock, { LocalDateTime.now().let { it.hour * 60 + it.minute } },
                dev.kpui.CalendarDate(today.year, today.monthValue, today.dayOfMonth), Kpui.settings("isle"),
                kinds = dev.kpui.examples.apps.isle.SampleKinds,
            )
            window(title = "Isle", width = 430, height = 880) { dev.kpui.examples.apps.isle.IsleView(model, wheel = true) }
        }
        else -> application {
            val startup = "--startup" in args
            window(title = "kpui Gallery", width = 1100, height = 760) {
                if (startup) FirstFrameProbe(GalleryView()) { reportAndExit() } else GalleryView()
            }
        }
    }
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
