package dev.kpui.examples.apps.settings

import dev.kpui.Entity
import dev.kpui.Nav
import dev.kpui.PermissionRequest
import dev.kpui.PermissionState
import dev.kpui.SettingsStore
import dev.kpui.StateSaver
import dev.kpui.TimePart
import dev.kpui.examples.apps.PlatformAsker
import dev.kpui.examples.apps.RoleModel
import dev.kpui.examples.apps.messages.MessagePermissions
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay

/**
 * A switch one of the kpui apps keeps in its own settings (U2), shown here beside the others:
 * the value under [key] of the app's store [store], [default] while nothing is saved. The app
 * reads the same key, and follows it while it is open, so a switch here takes effect at once.
 */
data class AppSwitch(
    val app: String,
    val store: String,
    val key: String,
    val title: String,
    val detail: String,
    val default: Boolean,
) {
    companion object {
        /** The switches of the apps that have one, in the order they are listed. */
        val all = listOf(
            AppSwitch("Calculator", "calculator", "degrees", "Angles in degrees", "for sin, cos and tan", false),
            AppSwitch("Calculator", "calculator", "scientific", "Scientific keys upright", "not only on its side", false),
            AppSwitch("Camera", "camera", "grid", "Grid lines", "thirds over the picture", false),
            AppSwitch("Camera", "camera", "sound", "Shutter sound", "unless the law wants it", true),
            AppSwitch("Camera", "camera", "scan", "Read QR codes", "in what it sees", true),
            AppSwitch("Files", "files", "hidden", "Show hidden files", "names that start with a dot", false),
            AppSwitch("Notes", "notes", "reading", "Open notes to read", "formatted; Edit switches to writing", false),
        )
    }
}

/**
 * A system role one of the kpui apps can hold (U1): the home screen, the messages, the phone.
 * [app] is the kpui app that fills it.
 */
class AppRole(val role: String, val title: String, val app: String, val words: String, asker: PlatformAsker) {
    /** Whether kpui holds the role, looked at on each [SettingsModel.resume]. */
    val model = RoleModel(role, asker)

    companion object {
        const val HOME = "android.app.role.HOME"
        const val DIALER = "android.app.role.DIALER"
    }
}

/** The screens of the settings app. */
sealed interface SettingsScreen {
    /** The list of everything, with the search. */
    data object List : SettingsScreen

    /** A setting's own page: its knobs and facts. */
    data class Page(val setting: PhoneSetting) : SettingsScreen

    /** What [grant] allows and how to give it. */
    data class Unlock(val grant: Grant) : SettingsScreen

    /** One app of the all-apps page, by its [InstalledApp.id]. */
    data class App(val id: String) : SettingsScreen

    /** The sounds to choose from for [kind]. */
    data class Tones(val kind: ToneKind) : SettingsScreen

    /** One of kpui's Do not disturb schedules, by its [QuietSchedule.id]; empty for a new one. */
    data class Schedule(val id: String) : SettingsScreen

    /** What [check] shares, and the way to switch it off. */
    data class Check(val check: PrivacyCheck) : SettingsScreen

    /** The apps that are allowed [kind]. */
    data class Access(val kind: AccessKind) : SettingsScreen

    /** The shape and the colour of the kpui apps ([dev.kpui.examples.apps.AppLook]). */
    data object Look : SettingsScreen
}

/** What a search found: the system's settings, the roles, the apps' switches and their [look] that match. */
class SettingsMatches(val settings: List<PhoneSetting>, val roles: List<AppRole>, val switches: List<AppSwitch>, val look: Boolean = false) {
    val isEmpty: Boolean get() = !look && settings.isEmpty() && roles.isEmpty() && switches.isEmpty()
}

/**
 * The settings app of APPS-ROADMAP.md (W9). It is not Android's settings and cannot be all of
 * them, but it changes what Android lets an app change (SETTINGS-ROADMAP.md): it lists the
 * settings people change most with their state ([phone]), opens a page of kpui's own for those
 * it can show more of ([tap], [nav]), changes their knobs there ([change]) or after a grant
 * ([control], [unlock]), and opens the system's page for the rest ([open]). It is also the one
 * place for what the kpui apps decide themselves: which of them hold a system role ([roles],
 * asked for through [asker]) and their own switches ([switches], kept in the apps' stores that
 * [stores] finds by name).
 *
 * Call [resume] when the app comes to the front and [pause] when it goes: everything here may
 * have changed elsewhere, and while it is shown, changes made elsewhere arrive by themselves.
 */
class SettingsModel(
    private val platform: PhoneSettings,
    private val asker: PlatformAsker,
    private val stores: (String) -> SettingsStore = memoryStores(),
    val switches: List<AppSwitch> = AppSwitch.all,
) : Entity() {
    /** What the phone let us read when the app last came to the front. */
    var phone: PhoneState by state(PhoneState())
        private set

    /** What is typed into the search. */
    var query: String by state("")

    /** The page asked for last, when this phone has none; the view says so until the next tap. */
    var missing: PhoneSetting? by state(null)
        private set

    /** What the user has granted kpui so far, read again on each [resume]. */
    var grants: Set<Grant> by state(emptySet())
        private set

    /** A change the system refused, said on the page until the next change. */
    var refused: Knob? by state(null)
        private set

    /** The screens: the list, a setting's page, a grant's explanation. */
    val nav = Nav<SettingsScreen>(SettingsScreen.List)

    /** The Wi-Fi networks around, as the Wi-Fi page last found them. */
    var wifi: WifiScan by state(WifiScan.Unknown)
        private set

    /** The Bluetooth devices, paired and found. */
    var devices: Devices by state(Devices.Unknown)
        private set

    /** Whether a search for Bluetooth devices runs. */
    var searching: Boolean by state(false)
        private set

    /** The kpui apps' notifications, as the system has them. */
    var notifications: NotificationsState? by state(null)
        private set

    /** Where each permission group stands; those the package does not declare are left out. */
    var permissions: Map<PermissionGroup, PermissionState> by state(emptyMap())
        private set

    /** The groups given back in this run: Android takes them only when kpui next starts. */
    var givenBack: Set<PermissionGroup> by state(emptySet())
        private set

    /** The apps on the phone. */
    var apps: List<InstalledApp> by state(emptyList())
        private set

    /** What is typed into the all-apps page's search. */
    var appQuery: String by state("")

    /** How each thing the phone may share stands, `null` until read. */
    var privacy: List<PrivacyReading>? by state(null)
        private set

    /** Which apps are allowed what, `null` until read. */
    var access: Map<AccessKind, List<AppAccess>>? by state(null)
        private set

    /** What each app takes and how long it was used, by its id; empty without usage access. */
    var usage: Map<String, AppUsage> by state(emptyMap())
        private set

    /** How the all-apps page orders the apps. */
    var appOrder: AppOrder by state(AppOrder.Name)

    /**
     * The apps whose label has a word starting with each word of [appQuery], in [appOrder]; an
     * app whose usage is unknown goes last when the order needs it.
     */
    val shownApps: List<InstalledApp> get() {
        val typed = wordsOf(appQuery)
        val found = if (typed.isEmpty()) apps else apps.filter { app ->
            val words = wordsOf(app.label)
            typed.all { start -> words.any { it.startsWith(start) } }
        }
        val known = usage
        return when (appOrder) {
            AppOrder.Name -> found
            AppOrder.Size -> found.sortedByDescending { known[it.id]?.totalBytes ?: -1L }
            AppOrder.ScreenTime -> found.sortedByDescending { known[it.id]?.todayMillis ?: -1L }
        }
    }

    /** The apps that take the most space, for the storage page: none without usage access. */
    val biggestApps: List<Pair<InstalledApp, AppUsage>> get() {
        val known = usage
        return apps.mapNotNull { app -> known[app.id]?.let { app to it } }
            .sortedByDescending { it.second.totalBytes }
            .take(BIGGEST_APPS)
    }

    /** The sound set for each kind, as last read; a kind missing is not known (yet). */
    var tonesSet: Map<ToneKind, Tone> by state(emptyMap())
        private set

    /** The sounds offered for the kind on the screen, empty until read. */
    var tones: List<Tone> by state(emptyList())
        private set

    /** The sound picked last on the tones screen: it played, and is the one set unless that failed. */
    var tonePicked: Tone? by state(null)
        private set

    /** What became of setting the last tone picked, `null` while nothing failed. */
    var toneChange: Change? by state(null)
        private set

    /** kpui's own Do not disturb schedules, `null` until read or without Do not disturb access. */
    var schedules: List<QuietSchedule>? by state(null)
        private set

    /** The schedule on the schedule screen, as changed there and not yet kept. */
    var draft: QuietSchedule? by state(null)
        private set

    /** Whether the schedule screen's dial sets the end rather than the start. */
    var draftEnd: Boolean by state(false)

    /** What the schedule screen's dial shows, the hours or the minutes. */
    var draftPart: TimePart by state(TimePart.Hours)

    /** Whether Android refused the last schedule kept or removed; said until the next try. */
    var scheduleRefused: Boolean by state(false)
        private set

    /** What the storage holds by kind, `null` until read or without usage access. */
    var storageParts: StorageParts? by state(null)
        private set

    /** The apps that used the most mobile data in the last [DATA_DAYS] days, for its page. */
    val dataApps: List<Pair<InstalledApp, AppUsage>> get() = topApps { it.mobileBytes }

    /**
     * The apps used the longest today, for the battery page: Android tells only itself what
     * each app drew, so screen time is the nearest an app may show.
     */
    val busiestApps: List<Pair<InstalledApp, AppUsage>> get() = topApps { it.todayMillis }

    private fun topApps(measure: (AppUsage) -> Long): List<Pair<InstalledApp, AppUsage>> {
        val known = usage
        return apps.mapNotNull { app -> known[app.id]?.takeIf { measure(it) > 0 }?.let { app to it } }
            .sortedByDescending { measure(it.second) }
            .take(BIGGEST_APPS)
    }

    /** What all the apps' caches take, `null` without usage access. */
    val cacheBytes: Long? get() = usage.takeIf { it.isNotEmpty() }?.values?.sumOf { it.cacheBytes }

    /**
     * What the apps' caches in shared storage take, `null` without usage access: Android's dialog
     * empties only those, an app's own cache only Android's page of that app.
     */
    val sharedCacheBytes: Long? get() = usage.takeIf { it.isNotEmpty() }?.values?.sumOf { it.sharedCacheBytes }

    /** The Wi-Fi network the phone is on, as last read for the Wi-Fi page. */
    var wifiDetails: WifiDetails? by state(null)
        private set

    /** Whether the caches were asked to be emptied and the system's dialog came up. */
    var cachesAsked: Boolean by state(false)
        private set

    /** Asks the system to empty every app's cache, or shows what it needs first. */
    fun clearCaches() {
        launch {
            when (val result = platform.clearCaches()) {
                is Change.Needs -> nav.push(SettingsScreen.Unlock(result.grant))
                Change.Asked, Change.Done -> cachesAsked = true
                else -> {}
            }
        }
    }

    /** Whether the sizes and the screen time could be shown after [Grant.UsageAccess]. */
    val needsUsageAccess: Boolean get() = platform.offers(Grant.UsageAccess) && Grant.UsageAccess !in grants

    val roles: List<AppRole> = listOf(
        AppRole(AppRole.HOME, "Home screen", "kpui Launcher", "launcher default", asker),
        AppRole(MessagePermissions.SmsRole, "Messages", "kpui Messages", "sms default", asker),
        AppRole(AppRole.DIALER, "Phone", "kpui Phone", "calls dialer default", asker),
    )

    // The switches as last read from the apps' stores: an app may have changed its own while
    // this one was in the back.
    private var values: Map<AppSwitch, Boolean> by state(readSwitches())

    private var stopWatching: (() -> Unit)? = null
    private var refreshing: Job? = null

    init {
        // An app open beside this one (a split screen, a window on the desktop) may switch its
        // own while this one shows.
        for (switch in switches) {
            own(stores(switch.store).observe(switch.key) { text -> values = values + (switch to (text?.toBooleanStrictOrNull() ?: switch.default)) })
        }
    }

    /**
     * Reads everything again (the phone's state, the grants, the roles and the apps' switches)
     * and listens for changes made elsewhere until [pause].
     */
    fun resume() {
        launch { phone = platform.state() }
        grants = platform.grants()
        for (role in roles) role.model.check()
        values = readSwitches()
        if (stopWatching == null) stopWatching = platform.watch(::changedElsewhere)
        // Usage access granted on Android's page, whatever kpui shows now: the sizes and the
        // screen time follow the apps already read.
        // Back from the system's dialog: the sizes read again say what came of it.
        cachesAsked = false
        if (Grant.UsageAccess !in grants) {
            usage = emptyMap()
            storageParts = null
        } else if (usage.isEmpty() && apps.isNotEmpty()) launch { usage = platform.usage(apps) }
        // The user may have allowed something, paired a device or uninstalled an app meanwhile.
        when (val top = nav.top) {
            is SettingsScreen.Page -> load(top.setting)
            is SettingsScreen.App -> load(PhoneSetting.AllApps)
            is SettingsScreen.Check, is SettingsScreen.Access -> load(PhoneSetting.Privacy)
            is SettingsScreen.Tones -> loadTones(top.kind)
            // Back on a schedule after Android dropped kpui: what was changed there is gone,
            // the schedule as kept comes back.
            is SettingsScreen.Schedule -> if (draft == null) launch {
                schedules = platform.schedules()
                draft = schedules?.firstOrNull { it.id == top.id } ?: QuietSchedule()
                draftBefore = draft
            }
            else -> {}
        }
    }

    /** Stops listening for changes and searching for devices; the app went to the back. */
    fun pause() {
        stopWatching?.invoke()
        stopWatching = null
        stopSearch()
        platform.preview(ToneKind.Ringtone, null)
    }

    /** Shows the sounds for [kind]. */
    fun openTones(kind: ToneKind) {
        tones = emptyList()
        tonePicked = null
        toneChange = null
        nav.push(SettingsScreen.Tones(kind))
        loadTones(kind)
    }

    /** Leaves the tones screen, stopping what still plays. */
    fun closeTones() {
        platform.preview(ToneKind.Ringtone, null)
        nav.pop()
    }

    private fun loadTones(kind: ToneKind) {
        launch {
            tones = platform.tones(kind)
            platform.tone(kind)?.let { tonesSet = tonesSet + (kind to it) }
        }
    }

    /**
     * Plays [tone] and sets it for [kind], as the system's list does on a tap; silent only sets.
     * Without "Modify system settings" it still plays, and [toneChange] says what is missing.
     */
    fun pickTone(kind: ToneKind, tone: Tone) {
        tonePicked = tone
        platform.preview(kind, tone.takeIf { it.id != Tone.SILENT })
        launch {
            val result = platform.setTone(kind, tone)
            toneChange = result.takeIf { it != Change.Done }
            if (result == Change.Done) tonesSet = tonesSet + (kind to tone)
        }
    }

    /** Shows [schedule] to change it, or a new one. */
    fun openSchedule(schedule: QuietSchedule?) {
        val shown = schedule ?: QuietSchedule()
        draft = shown
        draftBefore = shown
        draftEnd = false
        draftPart = TimePart.Hours
        scheduleRefused = false
        nav.push(SettingsScreen.Schedule(shown.id))
    }

    /**
     * Shows the schedule with [id] over the Do not disturb page, as when Android's own page of
     * modes opens one of kpui's; it is read on the next [resume].
     */
    fun showSchedule(id: String) {
        draft = null
        draftEnd = false
        draftPart = TimePart.Hours
        scheduleRefused = false
        nav.reset(listOf(SettingsScreen.List, SettingsScreen.Page(PhoneSetting.DoNotDisturb), SettingsScreen.Schedule(id)))
    }

    // The schedule as its screen opened on it.
    private var draftBefore: QuietSchedule? = null

    /** Whether something was changed on the schedule screen: leaving it would lose that. */
    val draftChanged: Boolean get() = draft != null && draft != draftBefore

    /** Leaves the schedule screen without keeping what was changed there. */
    fun closeSchedule() {
        nav.pop()
        draft = null
    }

    /** Changes the schedule on the schedule screen; it is kept by [saveSchedule]. */
    fun changeDraft(change: (QuietSchedule) -> QuietSchedule) {
        draft = draft?.let(change)
    }

    /** Sets the time the dial shows, the start or the end, to [hour] and [minute]. */
    fun setDraftTime(hour: Int, minute: Int) {
        val minutes = hour * 60 + minute
        changeDraft { if (draftEnd) it.copy(end = minutes) else it.copy(start = minutes) }
    }

    /** Turns the dial to the start or, with [end], the end, beginning with the hours. */
    fun pickDraftTime(end: Boolean) {
        draftEnd = end
        draftPart = TimePart.Hours
    }

    /** Keeps the schedule on the screen and goes back to the list; a schedule on no day is not kept. */
    fun saveSchedule() {
        val schedule = draft ?: return
        if (schedule.days == 0) return
        keepSchedules { platform.saveSchedule(schedule) }
    }

    /** Removes the schedule on the screen and goes back to the list. */
    fun removeSchedule() {
        val id = draft?.id?.takeIf { it.isNotEmpty() } ?: return
        keepSchedules { platform.removeSchedule(id) }
    }

    /** Switches [schedule] on or off, right in the list. */
    fun switchSchedule(schedule: QuietSchedule, on: Boolean) {
        keepSchedules { platform.saveSchedule(schedule.copy(enabled = on)) }
    }

    // Asks the platform for a change to the schedules, then reads them again; leaves the
    // schedule screen once it is done.
    private fun keepSchedules(ask: suspend () -> Change) {
        launch {
            val result = ask()
            scheduleRefused = result == Change.Failed
            when (result) {
                is Change.Needs -> nav.push(SettingsScreen.Unlock(result.grant))
                Change.Done -> {
                    if (nav.top is SettingsScreen.Schedule) {
                        nav.pop()
                        draft = null
                    }
                    schedules = platform.schedules()
                }
                else -> {}
            }
        }
    }

    // A slider dragged here, or the volume keys held, change a setting many times a second:
    // the state is read once they rest, so that a read from the middle of the drag does not
    // pull the slider back.
    private fun changedElsewhere() {
        refreshing?.cancel()
        refreshing = launch {
            delay(REFRESH_DELAY_MILLIS)
            // Shizuku comes and goes while kpui shows.
            grants = platform.grants()
            phone = platform.state()
            // The networks, devices and kinds of notification change with what changed
            // elsewhere (the Wi-Fi turned on, a device paired); the apps and the permissions
            // are read when kpui comes back.
            val top = nav.top
            if (top is SettingsScreen.Page && top.setting in followed) load(top.setting)
        }
    }

    /** Shows the system's page for [setting], or notes that there is none ([missing]). */
    fun open(setting: PhoneSetting) {
        missing = if (platform.open(setting)) null else setting
    }

    /** Whether [setting] has a page of kpui's own: knobs this phone lets it change, facts or a list. */
    fun hasPage(setting: PhoneSetting): Boolean =
        setting.knobs.any(platform::supports) || phone.facts(setting).isNotEmpty() || platform.hasList(setting) ||
            setting == PhoneSetting.LockScreen && (phone.sideKeyStartsKpui != null || phone.lockEditor != null)

    /** Whether [setting]'s page has a list on this phone. */
    fun hasList(setting: PhoneSetting): Boolean = platform.hasList(setting)

    /** Reads what [setting]'s page lists again. */
    fun load(setting: PhoneSetting) {
        if (!platform.hasList(setting)) return
        when (setting) {
            PhoneSetting.Wifi -> launch {
                wifiDetails = platform.wifiDetails()
                wifi = platform.wifiNetworks(scan = false)
            }
            PhoneSetting.Bluetooth -> launch {
                val now = platform.pairedDevices()
                // What a search found stays while it is not paired yet.
                val found = (devices as? Devices.Found)?.nearby.orEmpty()
                devices = if (now is Devices.Found) now.copy(nearby = found.filter { thing -> now.paired.none { it.address == thing.address } }) else now
            }
            PhoneSetting.Notifications -> launch { notifications = platform.notifications() }
            PhoneSetting.Permissions -> launch { permissions = readPermissions() }
            PhoneSetting.AllApps, PhoneSetting.Storage, PhoneSetting.MobileData, PhoneSetting.Battery -> launch {
                val now = platform.apps()
                apps = now
                if (Grant.UsageAccess in grants) {
                    usage = platform.usage(now)
                    if (setting == PhoneSetting.Storage) storageParts = platform.storageParts(now)
                }
            }
            PhoneSetting.DoNotDisturb -> launch { schedules = platform.schedules() }
            PhoneSetting.Privacy -> launch {
                privacy = platform.privacy()
                access = platform.access(platform.apps())
            }
            PhoneSetting.Sound -> launch {
                var now = tonesSet
                for (kind in ToneKind.entries) platform.tone(kind)?.let { now = now + (kind to it) }
                tonesSet = now
            }
            else -> {}
        }
    }

    private suspend fun readPermissions(): Map<PermissionGroup, PermissionState> {
        val all = LinkedHashMap<PermissionGroup, PermissionState>()
        for (group in PermissionGroup.entries) {
            val declared = platform.declared(group)
            if (declared.isEmpty()) continue
            val answer = asker.ask(PermissionRequest(declared, ask = false))
            all[group] = groupState(declared.map { answer[it] })
        }
        return all
    }

    /** Looks for Wi-Fi networks again. */
    fun scanWifi() {
        launch { wifi = platform.wifiNetworks(scan = true) }
    }

    /**
     * Asks for [group] in the system's dialog. Where the user refused it for good, the
     * dialog no longer shows, so the system's page for kpui opens instead.
     */
    fun allow(group: PermissionGroup) {
        val declared = platform.declared(group)
        if (declared.isEmpty()) return
        if (permissions[group] == PermissionState.DeniedForGood) {
            open(PhoneSetting.Permissions)
            return
        }
        launch {
            val answer = asker.ask(PermissionRequest(declared))
            val state = groupState(declared.map { answer[it] })
            permissions = permissions + (group to state)
            givenBack = givenBack - group
            when (group) {
                PermissionGroup.Location -> wifi = platform.wifiNetworks(scan = true)
                PermissionGroup.Nearby -> load(PhoneSetting.Bluetooth)
                PermissionGroup.Notifications -> notifications = platform.notifications()
                else -> {}
            }
            if (state == PermissionState.DeniedForGood && group == PermissionGroup.Notifications) open(PhoneSetting.Notifications)
        }
    }

    /** Gives [group] back; Android takes it when kpui next starts. */
    fun giveBack(group: PermissionGroup) {
        if (platform.giveBack(platform.declared(group))) givenBack = givenBack + group
    }

    private var stopSearching: (() -> Unit)? = null
    private var searchEnd: Job? = null

    /** Searches for Bluetooth devices nearby for [SEARCH_MILLIS], adding each found to [devices]. */
    fun search() {
        stopSearch()
        val stop = platform.searchDevices { thing ->
            val now = devices as? Devices.Found ?: Devices.Found(emptyList())
            if (now.paired.none { it.address == thing.address } && now.nearby.none { it.address == thing.address }) {
                devices = now.copy(nearby = now.nearby + thing)
            }
        } ?: return
        stopSearching = stop
        searching = true
        searchEnd = launch {
            delay(SEARCH_MILLIS)
            stopSearch()
        }
    }

    /** Ends a search for devices. */
    fun stopSearch() {
        searchEnd?.cancel()
        searchEnd = null
        stopSearching?.invoke()
        stopSearching = null
        searching = false
    }

    /** Pairs with [device], which the system confirms; the page reads the devices again on return. */
    fun pair(device: BluetoothThing) {
        stopSearch()
        platform.pair(device)
    }

    /** Shows the system's page for [channel]. */
    fun openChannel(channel: Channel) {
        missing = if (platform.openChannel(channel)) null else PhoneSetting.Notifications
    }

    /** Opens [app]'s page in kpui. */
    fun show(app: InstalledApp) = nav.push(SettingsScreen.App(app.id))

    /** The app with [id], while the list has it. */
    fun app(id: String): InstalledApp? = apps.firstOrNull { it.id == id }

    /** Shows the page where [check] is switched off, or Android's privacy page where that has none. */
    fun openCheck(check: PrivacyCheck) {
        if (!platform.openPrivacy(check)) open(PhoneSetting.Privacy)
    }

    /** Starts [app]. */
    fun launchApp(app: InstalledApp) {
        platform.launch(app)
    }

    /** Asks the system to uninstall [app]; the list is read again when kpui comes back. */
    fun uninstall(app: InstalledApp) {
        platform.uninstall(app)
    }

    /** Shows the system's page about [app]. */
    fun openApp(app: InstalledApp) {
        platform.openApp(app)
    }

    /** The knobs of [setting]'s page that this phone lets kpui change. */
    fun knobs(setting: PhoneSetting): List<Knob> = setting.knobs.filter(platform::supports)

    /** A tap on [setting]'s row: its page in kpui where it has one, the system's otherwise. */
    fun tap(setting: PhoneSetting) {
        missing = null
        if (hasPage(setting)) {
            showFromList(SettingsScreen.Page(setting))
            load(setting)
        } else {
            open(setting)
        }
    }

    /**
     * Opens [screen] from the list. On a tablet the list stays beside what is open, whose place
     * it takes then; a sound that played there stops, and what was found nearby is not searched on.
     */
    fun showFromList(screen: SettingsScreen) {
        if (!nav.canPop) return nav.push(screen)
        if (nav.top is SettingsScreen.Tones) platform.preview(ToneKind.Ringtone, null)
        if (nav.top is SettingsScreen.Schedule) draft = null
        stopSearch()
        nav.reset(listOf(SettingsScreen.List, screen))
    }

    /** How [knob] can be changed now. */
    fun control(knob: Knob): Control {
        if (!platform.supports(knob)) return Control.Elsewhere
        val needs = knob.needs
        return if (needs != null && needs !in grants) Control.After(needs) else Control.Here
    }

    /**
     * Sets [knob] to [value]: at once on the screen, then on the phone. What needs a grant
     * first shows what the grant allows ([SettingsScreen.Unlock]); what kpui cannot change
     * opens the system's page.
     */
    fun change(knob: Knob, value: Int) {
        when (val control = control(knob)) {
            Control.Elsewhere -> return open(knob.page)
            is Control.After -> return nav.push(SettingsScreen.Unlock(control.grant))
            Control.Here -> {}
        }
        val before = phone
        refused = null
        phone = phone.with(knob, value)
        launch {
            when (val result = platform.change(knob, value)) {
                Change.Done, Change.Asked -> {
                    // Location or Bluetooth turned on here: the page's list follows at once,
                    // without waiting for the system to tell.
                    val top = nav.top
                    if (top is SettingsScreen.Page && top.setting in followed) load(top.setting)
                }
                Change.Opened -> phone = before
                is Change.Needs -> {
                    phone = before
                    nav.push(SettingsScreen.Unlock(result.grant))
                }
                Change.Failed -> {
                    phone = before
                    refused = knob
                }
            }
        }
    }

    /** Shows the system's page that gives [grant]; for one only a computer gives, nothing. */
    fun unlock(grant: Grant) {
        platform.unlock(grant)
    }

    /** Whether the last [unlockSecureSettings] did not go through. */
    var unlockFailed: Boolean by state(false)
        private set

    /** Gives kpui what else only a computer gives, through the shell it already has. */
    fun unlockSecureSettings() {
        unlockFailed = false
        launch {
            unlockFailed = platform.unlockSecureSettings() != Change.Done
            grants = platform.grants()
        }
    }

    /** What kpui's launcher opens when the side key, pressed twice, starts it. */
    var sideKey: SideKeyApp by state(SideKey.opens(stores(SideKey.STORE)))
        private set

    /** Makes the side key open [app], through the launcher. */
    fun choose(app: SideKeyApp) {
        SideKey.set(stores(SideKey.STORE), app)
        sideKey = app
    }

    /** Shows the way to the maker's editor for the lock screen ([LockEditor]). */
    fun openLockEditor() {
        if (!platform.openLockEditor()) open(PhoneSetting.LockScreen)
    }

    /** Shows the maker's page where the side key is set to start kpui's launcher. */
    fun openSideKey() {
        if (!platform.openSideKey()) open(PhoneSetting.LockScreen)
    }

    /** Whether [switch] is on. */
    fun isOn(switch: AppSwitch): Boolean = values[switch] ?: switch.default

    /** Turns [switch] on or off in its app's settings. */
    fun set(switch: AppSwitch, on: Boolean) {
        stores(switch.store)[switch.key] = on
        values = values + (switch to on)
    }

    /**
     * A tap on [role]: asks for it in the system's dialog while another app holds it, and
     * shows the system's default apps once kpui does, since only there it can be given back.
     */
    fun tap(role: AppRole) {
        if (role.model.held == true) open(PhoneSetting.DefaultApps) else role.model.request()
    }

    /**
     * What [query] finds: everything in whose title, or in what else it is called, a word
     * starts with each word typed ("de" finds the degrees and the default apps, not every
     * "mode"). `null` while nothing is typed.
     */
    val matches: SettingsMatches? get() {
        val typed = wordsOf(query)
        if (typed.isEmpty()) return null
        fun found(vararg texts: String): Boolean {
            val words = texts.flatMap(::wordsOf)
            return typed.all { start -> words.any { it.startsWith(start) } }
        }
        return SettingsMatches(
            PhoneSetting.entries.filter { found(it.title, it.words, it.group.title) },
            roles.filter { found(it.title, it.app, it.words) },
            switches.filter { found(it.title, it.app, it.detail) },
            look = found("Shape and colour", "look theme design accent button color corners drop material kpui aussehen farbe farben form ecken"),
        )
    }

    private fun wordsOf(text: String): List<String> =
        text.lowercase().map { if (it.isLetterOrDigit()) it else ' ' }.joinToString("").split(' ').filter { it.isNotEmpty() }

    private fun readSwitches(): Map<AppSwitch, Boolean> =
        switches.associateWith { stores(it.store).boolean(it.key) ?: it.default }

    /**
     * Keeps the screens across Android dropping the activity (`KpuiView.keepState`). A model
     * that outlived the activity keeps its own.
     */
    fun stateSaver(): StateSaver = nav.saver(
        encode = { screen ->
            when (screen) {
                SettingsScreen.List -> "list"
                is SettingsScreen.Page -> "page:${screen.setting.name}"
                is SettingsScreen.Unlock -> "unlock:${screen.grant.name}"
                is SettingsScreen.App -> "app:${screen.id}"
                is SettingsScreen.Tones -> "tones:${screen.kind.name}"
                is SettingsScreen.Schedule -> "schedule:${screen.id}"
                is SettingsScreen.Check -> "check:${screen.check.name}"
                is SettingsScreen.Access -> "access:${screen.kind.name}"
                SettingsScreen.Look -> "look"
            }
        },
        decode = { text ->
            when {
                text == "list" -> SettingsScreen.List
                text == "look" -> SettingsScreen.Look
                text.startsWith("page:") -> PhoneSetting.entries.firstOrNull { it.name == text.removePrefix("page:") }?.let { SettingsScreen.Page(it) }
                text.startsWith("unlock:") -> Grant.entries.firstOrNull { it.name == text.removePrefix("unlock:") }?.let { SettingsScreen.Unlock(it) }
                text.startsWith("app:") -> SettingsScreen.App(text.removePrefix("app:"))
                text.startsWith("tones:") -> ToneKind.entries.firstOrNull { it.name == text.removePrefix("tones:") }?.let { SettingsScreen.Tones(it) }
                text.startsWith("check:") -> PrivacyCheck.entries.firstOrNull { it.name == text.removePrefix("check:") }?.let { SettingsScreen.Check(it) }
                text.startsWith("access:") -> AccessKind.entries.firstOrNull { it.name == text.removePrefix("access:") }?.let { SettingsScreen.Access(it) }
                text.startsWith("schedule:") -> SettingsScreen.Schedule(text.removePrefix("schedule:"))
                else -> null
            }
        },
        restore = { screens -> if (!nav.canPop) nav.reset(screens) },
    )

    override fun release() {
        pause()
        super.release()
    }

    companion object {
        /** How long the settings rest before a change made elsewhere is read. */
        const val REFRESH_DELAY_MILLIS = 250L

        // The lists read again on every change made elsewhere.
        private val followed = setOf(PhoneSetting.Wifi, PhoneSetting.Bluetooth, PhoneSetting.Notifications)

        /** How long a search for Bluetooth devices runs: what the system's own page takes. */
        const val SEARCH_MILLIS = 12_000L

        /** How many of the biggest apps the storage page lists. */
        const val BIGGEST_APPS = 5

        /** Stores kept in memory, one per name: for the tests and the screenshots. */
        fun memoryStores(): (String) -> SettingsStore {
            val made = HashMap<String, SettingsStore>()
            return { name -> made.getOrPut(name) { SettingsStore.inMemory(name = name) } }
        }
    }
}
