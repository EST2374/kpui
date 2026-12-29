package dev.kpui.examples.apps.installer

import dev.kpui.*
import dev.kpui.examples.apps.reasonOf
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext

/** What an app is doing while it is being put on the phone. */
data class AppWork(val fetching: Boolean, val share: Float)

/** How the last install of an app ended, shown in its row until the next one. */
sealed class AppNews {
    data class Installed(val versionName: String) : AppNews()

    data class Failed(val words: String) : AppNews()
}

/** Where an app stands against the phone, which decides its row's button. */
enum class AppStanding { NotInstalled, Older, Current, Newer }

/**
 * The installer of roadmap R12 (`docs/UPDATES-ROADMAP.md`): it puts the kpui apps onto a phone
 * over the cable, with `adb` or, in a browser, speaking `adb`'s protocol itself, which Google's
 * developer verification leaves open, and updates them the same way. It watches which phones are plugged in, says what is missing before one can take
 * an install (USB debugging, allowing this computer, a udev rule), and installs over what is
 * there, never after an uninstall and never a lower version.
 */
class InstallerModel(
    val shelf: AppShelf,
    private val bridge: PhoneBridge,
    private val work: CoroutineDispatcher = Dispatchers.IO,
) : Entity() {
    /** Why no phone can be reached at all (no `adb`), or `null`. */
    var bridgeProblem: String? by state(null)
        private set

    /** The phones `adb` sees, in its order. */
    var phones: List<Phone> by state(emptyList())
        private set

    private var chosenSerial: String? by state(null)

    /** The phone the apps go to: the one picked, else the first. */
    val chosen: Phone? get() = phones.firstOrNull { it.serial == chosenSerial } ?: phones.firstOrNull()

    /** The maker and Android version of [chosen], once it is ready. */
    var info: PhoneInfo? by state(null)
        private set

    /** The version codes on [chosen], by package; empty while it is not ready. */
    var installed: Map<String, Long> by state(emptyMap())
        private set

    var apps: List<OfferedApp> by state(emptyList())
        private set

    /** Whether the apps on offer are still being read. */
    var loadingApps: Boolean by state(true)
        private set

    /** Why the apps could not be read, or `null`. */
    var shelfProblem: String? by state(null)
        private set

    /** The apps being fetched or installed, by package; one at a time. */
    var working: Map<String, AppWork> by state(emptyMap())
        private set

    /** How each app's last install ended, by package. */
    var news: Map<String, AppNews> by state(emptyMap())
        private set

    /** Whether something was installed since the program started: then the page reminds of USB debugging. */
    var installedSome: Boolean by state(false)
        private set

    private var watcher: Job? = null

    // The phone whose apps were last read; another one, or the same one allowed only now, reads them again.
    private var readFor: String? = null

    /** What has to be said before an install starts, or `null`: the page asks it. */
    var asking: Confirmation? by state(null)
        private set

    /** Why the phone's page for the home app did not open, or `null`. */
    var homeProblem: String? by state(null)
        private set

    /** Whether the launcher is on [chosen]: then the page leads to the phone's choice of the home app. */
    val hasLauncher: Boolean get() = installed.keys.any(::isLauncher)

    /** Whether the page runs in a browser, where the user [pick]s the phone first and `adb` is not needed. */
    val inBrowser: Boolean get() = bridge.inBrowser

    val ready: Boolean get() = chosen?.state == PhoneState.Ready

    /** Reads the apps on offer and watches the cable until [release]. */
    fun start() {
        loadApps()
        if (watcher == null) watcher = launch {
            while (isActive) {
                lookForPhones()
                delay(WATCH_MILLIS)
            }
        }
    }

    /** Reads the apps on offer again, for the page's "Try again". */
    fun loadApps() {
        loadingApps = true
        shelfProblem = null
        launch {
            try {
                apps = withContext(work) { shelf.apps() }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                shelfProblem = "The apps could not be read: ${reasonOf(e)}"
            }
            loadingApps = false
        }
    }

    /** Looks once which phones are there, as the watch does every [WATCH_MILLIS]. */
    fun refresh() {
        launch { lookForPhones() }
    }

    /** Opens the browser's own list of phones; the one picked there is looked at from then on. */
    fun pick() {
        launch {
            try {
                bridge.pick()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                bridgeProblem = reasonOf(e)
                return@launch
            }
            lookForPhones()
        }
    }

    /** Makes [phone] the one the apps go to, where several are plugged in. */
    fun choose(phone: Phone) {
        if (phone.serial == chosen?.serial) return
        chosenSerial = phone.serial
        refresh()
    }

    private suspend fun lookForPhones() {
        val seen = try {
            withContext(work) { bridge.phones() }.also { bridgeProblem = null }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            bridgeProblem = reasonOf(e)
            emptyList()
        }
        if (seen != phones) phones = seen
        val phone = chosen
        if (phone?.state != PhoneState.Ready) {
            readFor = null
            if (info != null) info = null
            if (installed.isNotEmpty()) installed = emptyMap()
        } else if (readFor != phone.serial) {
            readFor = phone.serial
            readPhone(phone.serial)
        }
    }

    private suspend fun readPhone(serial: String) {
        try {
            val (about, versions) = withContext(work) { bridge.about(serial) to bridge.installedVersions(serial) }
            if (chosen?.serial != serial) return
            info = about
            installed = versions
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // The phone went away while it was asked; the next look tries again.
            readFor = null
        }
    }

    /** Where [app] stands against the phone's version of it. */
    fun standing(app: OfferedApp): AppStanding {
        val there = installed[app.id] ?: return AppStanding.NotInstalled
        return when {
            there < app.versionCode -> AppStanding.Older
            there == app.versionCode -> AppStanding.Current
            else -> AppStanding.Newer
        }
    }

    /** The version on the phone, as its name. */
    fun installedName(app: OfferedApp): String? = installed[app.id]?.let(::versionNameOf)

    /** The apps whose newer version is here: the page's "Update all". */
    val updates: List<OfferedApp> get() = apps.filter { standing(it) == AppStanding.Older }

    /** Whether [app] can be installed now: a phone is ready and nothing else is being installed. */
    fun canInstall(app: OfferedApp): Boolean =
        ready && working.isEmpty() && standing(app).let { it == AppStanding.NotInstalled || it == AppStanding.Older }

    /** Fetches [app] and installs it on [chosen], over what is there. */
    fun install(app: OfferedApp) = installAll(listOf(app))

    /**
     * Installs [some] one after the other, stopping at none of the failures. The launcher comes
     * last, and one that is there is replaced only after the user agreed (rule 2 of the updates
     * roadmap): Android ends the running one, and with it the home screen, for a moment.
     */
    fun installAll(some: List<OfferedApp>) {
        val serial = chosen?.serial ?: return
        val todo = some.filter(::canInstall).sortedBy { isLauncher(it.id) }
        val launcher = todo.lastOrNull()?.takeIf { isLauncher(it.id) && standing(it) == AppStanding.Older }
        if (launcher == null) return begin(serial, todo)
        asking = Confirmation(
            title = "Update the home screen now?",
            detail = "The phone's home screen goes away for a few seconds while ${launcher.name} is replaced, and comes back by itself. Its layout stays.",
            action = if (todo.size > 1) "Update all" else "Update",
            danger = false,
        ) { begin(serial, todo) }
    }

    /** Takes the question of [asking] away. */
    fun answered() {
        asking = null
    }

    /** Opens the phone's page where the user chooses the home app. */
    fun openHomeSettings() {
        val serial = chosen?.serial ?: return
        homeProblem = null
        launch {
            try {
                withContext(work) { bridge.openHomeSettings(serial) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                homeProblem = reasonOf(e)
            }
        }
    }

    private fun begin(serial: String, todo: List<OfferedApp>) {
        // Asked meanwhile, the phone can be gone or another one: then nothing goes to it.
        if (todo.isEmpty() || !ready || chosen?.serial != serial || working.isNotEmpty()) return
        working = todo.associate { it.id to AppWork(fetching = true, share = 0f) }
        news = news - todo.map { it.id }.toSet()
        launch {
            for (app in todo) {
                news = news + (app.id to installOne(serial, app))
                working = working - app.id
            }
            readPhone(serial)
        }
    }

    private suspend fun installOne(serial: String, app: OfferedApp): AppNews = try {
        // Nothing is replaced during a call (rule 2): the dialer and the messages could be the ones.
        if (withContext(work) { bridge.inCall(serial) }) {
            AppNews.Failed("A call is going on. Install after it.")
        } else {
            val apk = withContext(work) {
                shelf.apk(app) { share -> working = working + (app.id to AppWork(fetching = true, share = share)) }
            }
            working = working + (app.id to AppWork(fetching = false, share = 1f))
            when (val outcome = withContext(work) { bridge.install(serial, apk) }) {
                InstallOutcome.Installed -> {
                    installedSome = true
                    AppNews.Installed(app.versionName)
                }
                is InstallOutcome.Failed -> AppNews.Failed(outcome.words)
            }
        }
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        AppNews.Failed("${app.name} was not installed: ${reasonOf(e)}")
    }

    override fun release() {
        watcher = null
        super.release()
        bridge.close()
    }

    companion object {
        /** How often the cable is looked at: often enough that a phone plugged in shows up at once. */
        const val WATCH_MILLIS = 1500L

        /** Whether [id] is the launcher's package, a development build's included. */
        fun isLauncher(id: String): Boolean = id == "dev.kpui.launcher" || id == "dev.kpui.launcher.dev"
    }
}
