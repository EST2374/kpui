package dev.kpui.examples.apps.settings

import dev.kpui.Entity
import dev.kpui.SettingsStore
import dev.kpui.examples.apps.PlatformAsker
import dev.kpui.examples.apps.RoleModel
import dev.kpui.examples.apps.messages.MessagePermissions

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
            AppSwitch("Notes", "notes", "reading", "Open notes to read", "formatted; the pencil edits", false),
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

/** What a search found: the system's settings, the roles and the apps' switches that match. */
class SettingsMatches(val settings: List<PhoneSetting>, val roles: List<AppRole>, val switches: List<AppSwitch>) {
    val isEmpty: Boolean get() = settings.isEmpty() && roles.isEmpty() && switches.isEmpty()
}

/**
 * The settings app of APPS-ROADMAP.md (W9). It is not Android's settings and cannot be: an app
 * may read some of the phone's settings and change none. So it lists the ones people change
 * most with their state ([phone]) and opens the system's page for the one tapped ([open]),
 * and it is the one place for what the kpui apps decide themselves: which of them hold a
 * system role ([roles], asked for through [asker]) and their own switches ([switches], kept in
 * the apps' stores that [stores] finds by name).
 *
 * Call [resume] when the app comes to the front: everything here may have changed elsewhere.
 */
class SettingsModel(
    private val platform: PhoneSettings,
    asker: PlatformAsker,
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

    val roles: List<AppRole> = listOf(
        AppRole(AppRole.HOME, "Home screen", "kpui Launcher", "launcher default", asker),
        AppRole(MessagePermissions.SmsRole, "Messages", "kpui Messages", "sms default", asker),
        AppRole(AppRole.DIALER, "Phone", "kpui Phone", "calls dialer default", asker),
    )

    // The switches as last read from the apps' stores: an app may have changed its own while
    // this one was in the back.
    private var values: Map<AppSwitch, Boolean> by state(readSwitches())

    init {
        // An app open beside this one (a split screen, a window on the desktop) may switch its
        // own while this one shows.
        for (switch in switches) {
            own(stores(switch.store).observe(switch.key) { text -> values = values + (switch to (text?.toBooleanStrictOrNull() ?: switch.default)) })
        }
    }

    /** Reads everything again: the phone's state, the roles and the apps' switches. */
    fun resume() {
        launch { phone = platform.state() }
        for (role in roles) role.model.check()
        values = readSwitches()
    }

    /** Shows the system's page for [setting], or notes that there is none ([missing]). */
    fun open(setting: PhoneSetting) {
        missing = if (platform.open(setting)) null else setting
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
        )
    }

    private fun wordsOf(text: String): List<String> =
        text.lowercase().map { if (it.isLetterOrDigit()) it else ' ' }.joinToString("").split(' ').filter { it.isNotEmpty() }

    private fun readSwitches(): Map<AppSwitch, Boolean> =
        switches.associateWith { stores(it.store).boolean(it.key) ?: it.default }

    companion object {
        /** Stores kept in memory, one per name: for the tests and the screenshots. */
        fun memoryStores(): (String) -> SettingsStore {
            val made = HashMap<String, SettingsStore>()
            return { name -> made.getOrPut(name) { SettingsStore.inMemory(name = name) } }
        }
    }
}
