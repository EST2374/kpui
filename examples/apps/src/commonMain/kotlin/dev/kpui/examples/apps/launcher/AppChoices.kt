package dev.kpui.examples.apps.launcher

import dev.kpui.*
import dev.kpui.examples.apps.PlatformAsker

/** Who has the say in which app does an [AppJob]. */
enum class JobDecider {
    /** Android keeps one app for it and asks the user before it changes. */
    System,

    /** Android has no such choice: it is the home screen that opens one app or another. */
    Launcher,
}

/**
 * One thing a phone does for its user, which one app at a time does: kpui's or the one that was
 * there before (ROADMAP.md, X2). [about] says what the choice changes, [note] what the user
 * should know before kpui's app takes over; both are shown before anything is switched.
 *
 * [role] is Android's name for a job it hands out to the app that asks for it.
 */
enum class AppJob(
    val title: String,
    val decider: JobDecider,
    val about: String,
    val note: String,
    val role: String? = null,
) {
    Home(
        "Home screen", JobDecider.System, "What the home button opens.",
        "Your old home screen stays as it is, for the day you want it back.", "android.app.role.HOME",
    ),
    Phone(
        "Phone", JobDecider.System, "Rings, and shows the call you are on.",
        "Your contacts and the list of calls are the phone's own, so they are there at once.", "android.app.role.DIALER",
    ),
    Messages(
        "Messages", JobDecider.System, "Gets and sends your text messages.",
        "Texts you have are there at once. RCS chats stay in the app you have now.", "android.app.role.SMS",
    ),
    Keyboard(
        "Keyboard", JobDecider.System, "What you type with, in every app.",
        "It has no access to the internet. The words your old keyboard learned stay there.",
    ),
    Clock(
        "Clock", JobDecider.Launcher, "Opens when you tap the time.",
        "Alarms you set in the old app keep ringing there until you turn them off.",
    ),
    Calendar(
        "Calendar", JobDecider.Launcher, "Opens when you tap the date.",
        "It shows the calendars that are on this phone, so your events are there at once.",
    ),
    Camera(
        "Camera", JobDecider.Launcher, "Its icon on your home screen.",
        "The camera that came with the phone knows its lenses better: expect plainer pictures.",
    ),
    Photos(
        "Photos", JobDecider.Launcher, "Its icon on your home screen.",
        "It shows the pictures on this phone. What is only in a cloud stays in that cloud's app.",
    ),
    Maps(
        "Maps", JobDecider.Launcher, "Its icon on your home screen.",
        "The map is OpenStreetMap's. Places you saved elsewhere do not come along.",
    ),
    Weather(
        "Weather", JobDecider.Launcher, "Its icon on your home screen.",
        "The forecast is Open-Meteo's. A widget of the old app stays where it is.",
    ),
    Notes(
        "Notes", JobDecider.Launcher, "Its icon on your home screen.",
        "Notes you wrote in the old app stay there.",
    ),
    Files(
        "Files", JobDecider.Launcher, "Its icon on your home screen.",
        "It shows the same folders once you allow it to.",
    ),
    Calculator(
        "Calculator", JobDecider.Launcher, "Its icon on your home screen.",
        "Nothing to move: it is ready at once.",
    ),
}

/**
 * Which app does each [AppJob], and the page where the user changes it: on the first start, from
 * the guide, and later from the launcher's settings.
 *
 * Nothing changes until the user picks. What the launcher decides ([JobDecider.Launcher])
 * changes at once: the new app is opened from then on and takes the old one's place on the home
 * screen, and the two change places again when the user goes back. What Android decides is asked
 * for in its own dialog, or on its own page where an app cannot ask; the icons follow when the
 * launcher sees that Android has changed it ([look]). No app is ever uninstalled.
 *
 * [exchange] puts one app where another is on the home screen. [placed] says whether an app is
 * there, [shown] whether the page is, and [save] keeps what was chosen.
 */
class AppChoices internal constructor(
    private val catalog: AppCatalog,
    private val asker: PlatformAsker?,
    chosen: Map<String, String>,
    before: Map<String, String>,
    newUser: Boolean,
    private val placed: (String) -> Boolean,
    private val shown: () -> Boolean,
    private val exchange: (String, String) -> Unit,
    private val save: () -> Unit,
) : Entity() {
    /** The ids chosen for what the launcher decides, by [AppJob.name]. */
    internal var chosen: Map<String, String> by state(chosen)
        private set

    /** The app that each job had before kpui's took it, by [AppJob.name]: what the user goes back to. */
    internal var before: Map<String, String> by state(before)
        private set

    /** What can do each job, as last read ([look]). */
    private var able: Map<AppJob, List<LauncherApp>> by state(emptyMap())

    /** What Android has for each job that it decides, as last read. */
    private var held: Map<AppJob, String?> by state(emptyMap())

    /** The job whose apps are listed over the page, if one is. */
    var picking: AppJob? by state(null)
        private set

    /** The job listed last, whose list still shows while it goes. */
    var listed: AppJob? by state(null)
        private set

    // Whether [able] is what the phone has now.
    private var known = false

    /** Whether Android's questions are being asked, one after the other. */
    var asking: Boolean by state(false)
        private set

    /**
     * Whether the user is on a page of Android's that this one sent them to: the launcher is out
     * of sight then, and still shows this page when they come back.
     */
    internal var away = false
        private set

    // Asked of Android and not answered yet: the app to put in place of the other.
    private val waiting = HashMap<AppJob, Pair<String?, String>>()

    // What Android was asked by its dialog. After two refusals it answers no without showing
    // anything, so the next tap goes to its settings.
    private val asked = HashSet<AppJob>()

    /** The jobs kpui has an app for on this phone, or could have: what the page lists. */
    val jobs: List<AppJob> get() = AppJob.entries.filter { kpui(it) != null || catalog.canGet(it) }

    /** The apps that can do [job], kpui's first. */
    fun apps(job: AppJob): List<LauncherApp> = able[job].orEmpty()

    /** kpui's app for [job], or `null` while it is not installed. */
    fun kpui(job: AppJob): LauncherApp? = apps(job).firstOrNull { catalog.isKpui(it) }

    /** Whether [app] is one of kpui's. */
    fun isKpui(app: LauncherApp): Boolean = catalog.isKpui(app)

    /** The app that does [job] now, or `null` where nothing does or Android does not say. */
    fun current(job: AppJob): LauncherApp? {
        val apps = apps(job)
        if (job.decider == JobDecider.System) return apps.firstOrNull { it.id == held[job] }
        apps.firstOrNull { it.id == chosen[job.name] }?.let { return it }
        // Never chosen: a launcher from before there was a choice. It opened kpui's own app where
        // there was one, and goes on doing so unless the home screen shows only the other.
        val theirs = apps.firstOrNull { !catalog.isKpui(it) }
        val ours = kpui(job)
        return if (theirs != null && placed(theirs.id) && (ours == null || !placed(ours.id))) theirs else ours ?: theirs
    }

    /** The user's own app for [job], beside kpui's: the one it had before, else the first there is. */
    fun own(job: AppJob): LauncherApp? {
        current(job)?.let { if (!catalog.isKpui(it)) return it }
        val others = apps(job).filter { !catalog.isKpui(it) }
        return others.firstOrNull { it.id == before[job.name] } ?: others.firstOrNull()
    }

    /** Whether kpui does [job] now. */
    fun byKpui(job: AppJob): Boolean = current(job)?.let { catalog.isKpui(it) } == true

    /** How many of the [jobs] kpui does. */
    val byKpuiCount: Int get() = jobs.count { byKpui(it) }

    /** Lists the apps for [job]. */
    fun pick(job: AppJob) {
        listed = job
        picking = job
    }

    fun stopPicking() {
        picking = null
    }

    /**
     * The app a tap on the home screen opens for [job]. Read on the first tap, not when the
     * launcher starts: the question goes to the system once per job.
     */
    fun toOpen(job: AppJob): LauncherApp? {
        lookOnce()
        return current(job)
    }

    /** Reads what is installed, unless that is known already. */
    internal fun lookOnce() {
        if (!known) look()
    }

    /** Apps were installed or removed. */
    internal fun appsChanged() {
        known = false
        if (shown()) look()
    }

    /** The launcher is in front again, perhaps from a page of Android's where the user chose. */
    internal fun cameBack() {
        away = false
        if (shown() || waiting.isNotEmpty()) look()
    }

    /** Reads what is installed and what Android has now, and lets the icons follow it. */
    fun look() {
        known = true
        able = AppJob.entries.associateWith { job -> catalog.appsFor(job).sortedByDescending { catalog.isKpui(it) } }
        held = AppJob.entries.filter { it.decider == JobDecider.System }.associateWith { catalog.systemChoice(it) }
        for ((job, change) in waiting.toMap()) {
            if (held[job] != change.second) continue
            waiting.remove(job)
            settle(job, change.first, change.second)
        }
    }

    /** Lets [app] do [job]: at once, or after Android asked the user. */
    fun choose(job: AppJob, app: LauncherApp) {
        picking = null
        val now = current(job)
        if (now?.id == app.id) return
        if (job.decider == JobDecider.Launcher) {
            chosen = chosen + (job.name to app.id)
            settle(job, now?.id, app.id)
            return
        }
        waiting[job] = now?.id to app.id
        if (canAsk(job, app)) launch { ask(job) } else { away = shown(); catalog.openSystemChoice(job) }
    }

    /**
     * Lets kpui do everything it has an app for. What the launcher decides changes at once; then
     * Android asks about its own, one after the other, and each may be refused by itself. When
     * only what it no longer asks about is left, its page for the first of those opens. The
     * keyboard, which has no question, is left to its own row.
     */
    fun chooseKpui() {
        if (asking) return
        val change = jobs.filter { kpui(it) != null && !byKpui(it) }
        for (job in change) if (job.decider == JobDecider.Launcher) choose(job, kpui(job) ?: continue)
        val questions = change.filter { job -> kpui(job)?.let { canAsk(job, it) } == true }
        if (questions.isEmpty()) {
            val refused = change.firstOrNull { it.decider == JobDecider.System && it != AppJob.Keyboard } ?: return
            choose(refused, kpui(refused) ?: return)
            return
        }
        asking = true
        launch {
            try {
                for (job in questions) {
                    waiting[job] = current(job)?.id to (kpui(job) ?: continue).id
                    ask(job)
                }
            } finally {
                asking = false
            }
        }
    }

    /**
     * Goes back to the user's own apps wherever kpui took over. Android lets no app hand its job
     * on, so what Android decides stays until the user changes it in its row.
     */
    fun chooseOwn() {
        for (job in jobs) {
            if (job.decider == JobDecider.Launcher && byKpui(job)) choose(job, own(job) ?: continue)
        }
    }

    /** Leads to where kpui's app for [job] can be installed. */
    fun get(job: AppJob) {
        away = shown()
        catalog.get(job)
    }

    /** Whether kpui's app for [job] is missing here and can be installed. */
    fun canGet(job: AppJob): Boolean = kpui(job) == null && catalog.canGet(job)

    private fun canAsk(job: AppJob, app: LauncherApp): Boolean =
        job.role != null && asker != null && job !in asked && catalog.canAskFor(job, app)

    private suspend fun ask(job: AppJob) {
        asked.add(job)
        val yes = asker?.ask(RoleRequest(job.role ?: return)) ?: return
        // Refused: nothing is on its way any more, and a later change made elsewhere is not ours.
        if (!yes) waiting.remove(job)
        look()
    }

    /** After a change: remembers the user's own app and gives the new one the old one's place. */
    private fun settle(job: AppJob, from: String?, to: String) {
        val was = apps(job).firstOrNull { it.id == from }
        if (was != null && !catalog.isKpui(was)) before = before + (job.name to was.id)
        if (from != null) exchange(from, to)
        catalog.chose(chosen)
        save()
    }

    init {
        // Someone new keeps what the phone came with until they say otherwise, also when kpui's
        // apps are all there already.
        if (newUser) {
            look()
            val theirs = AppJob.entries.filter { it.decider == JobDecider.Launcher }
                .mapNotNull { job -> apps(job).firstOrNull { !catalog.isKpui(it) }?.let { job.name to it.id } }
            this.chosen = theirs.toMap() + chosen
        }
        catalog.chose(this.chosen)
    }
}

/**
 * What another of kpui's launchers has to say to an app: the phone may hold more than one, each in
 * a package with a page "Your apps" of its own. [others] are the answers of those beside the app's
 * own package [self], whose launcher keeps [own], and [home] is the package of the home screen.
 *
 * The home screen in use counts, also when nothing was chosen on it. With another maker's home
 * screen the app's own launcher comes first, then whichever knows a choice. Returns that one's
 * choices, or `null` where the app's own count.
 */
fun choicesThatCount(own: Map<String, String>, self: String, others: Map<String, Map<String, String>>, home: String?): Map<String, String>? = when {
    home == self -> null
    home != null && home in others -> others[home]
    own.isNotEmpty() -> null
    else -> others.values.firstOrNull { it.isNotEmpty() }
}
