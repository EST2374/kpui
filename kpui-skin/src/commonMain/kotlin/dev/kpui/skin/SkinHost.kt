package dev.kpui.skin

import dev.kpui.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay

/**
 * A skin from a file, read and checked, while its user looks at it ([SkinHost.offer]): nothing of
 * it is kept until [SkinHost.add].
 */
class SkinOffer internal constructor(
    /** The name of the file it came in. */
    val file: String,
    val check: SkinCheck,
    /** The user's own skin of the same id, whose place it would take. */
    val replaces: ResolvedSkin?,
    internal val text: String,
)

/**
 * The skins an app has and the one it wears, kept in [settings]: those that come with it, and
 * those its user added from files. It knows nothing of the app's model, nor the model of it: that
 * is why a switch cannot lose what the user was doing.
 *
 * [current] is read while drawing, through [SkinThemes], so wearing another skin is one
 * assignment, and every view that shows something of it draws itself again. [skinSheet] is the
 * page for all of it.
 */
class SkinHost(
    val contract: SkinContract,
    /** The manifests that come with the app. A test has to check them: here they are only read. */
    builtIn: List<String> = emptyList(),
    settings: SettingsStore = SettingsStore.inMemory(),
    /** Says to the user why a file could not be read. */
    private val reasonOf: (Throwable) -> String = { "" },
) : Entity() {
    private val included: List<ResolvedSkin> by lazy {
        listOf(contract.defaultSkin) + builtIn.mapNotNull { text ->
            SkinReader(contract, contract.defaultSkin.manifest, ArrayList()).read(text)?.let { ResolvedSkin(contract, it) }
        }
    }

    private val validator = SkinValidator(contract)
    private var chosen: String by saved("skin", SkinManifest.DEFAULT, settings)

    // The manifests that the user added, whole: a few kilobytes each, and there on every platform
    // without a folder of their own.
    private var files: List<String> by saved("skin-files", emptyList(), settings, SkinJson::pack, SkinJson::unpack)

    // Checking is work, a layout for every screen: of those the user has, only the one that is worn
    // is checked when the app starts, and the others when the page with them opens.
    private inner class Added(val text: String) {
        val id: String? = try {
            (SkinJson.parse(text) as? Map<*, *>)?.get("id") as? String
        } catch (e: IllegalArgumentException) {
            null
        }

        // Clean when it came. After an update of the app it may be no more, and is worn with what is left of it.
        val skin: ResolvedSkin by lazy { validator.check(text).skin }
    }

    private var added: List<Added> = emptyList()
    private var addedOf: List<String> = emptyList()

    private fun added(): List<Added> {
        val files = files
        if (files !== addedOf) {
            val before = added.associateBy { it.text }
            // An update of the app may bring a skin that the user had as a file.
            added = files.map { before[it] ?: Added(it) }.filter { one -> one.id != null && included.none { it.id == one.id } }.distinctBy { it.id }
            addedOf = files
        }
        return added
    }

    /** The skins that the user added, in that order. */
    val own: List<ResolvedSkin> get() = added().map { it.skin }.filter { !it.isDefault }

    /** All that can be chosen: the app's own look, those that come with it, and the user's [own]. */
    val skins: List<ResolvedSkin> get() = included + own

    // What a designer is working on; it goes before the choice and is not kept.
    private var draft: ResolvedSkin? by state(null)

    /** The skin that is worn. One that is gone, after an update perhaps, is the app's own look. */
    val current: ResolvedSkin get() {
        draft?.let { return it }
        // The others are not even read by an app whose user never chose one.
        if (chosen == SkinManifest.DEFAULT) return contract.defaultSkin
        return included.find { it.id == chosen } ?: added().find { it.id == chosen }?.skin ?: contract.defaultSkin
    }

    /** Wears one of the [skins] from now on. */
    fun choose(skin: ResolvedSkin) {
        draft = null
        lastRemoved = null
        chosen = skin.id
    }

    // ---- a skin from a file ---------------------------------------------------------------

    /** Whether the page with the skins is open ([skinSheet]). */
    var isOpen: Boolean by state(false)
        private set

    /** The file the user is asked about, in the place of the skins. */
    var offer: SkinOffer? by state(null)
        private set

    /** Why a file did not get as far as an [offer], for the user. */
    var problem: String? by state(null)
        private set

    private class Removed(val skin: ResolvedSkin, val files: List<String>, val chosen: String)

    private var lastRemoved: Removed? by state(null)

    /** The skin that was removed last, until the page closes or something else is done: [undoRemove] brings it back. */
    val removed: ResolvedSkin? get() = lastRemoved?.skin

    /** Opens the page with the skins. */
    fun open() {
        isOpen = true
    }

    /** Closes it; a file that was not added is forgotten. */
    fun close() {
        isOpen = false
        offer = null
        problem = null
        lastRemoved = null
    }

    /** One step back, for the Escape key: from a file to the skins, and from them to the app. */
    fun back() {
        if (offer != null) decline() else close()
    }

    /** Asks the user for the file of a skin and opens it. */
    fun pick(window: Window) {
        problem = null
        lastRemoved = null
        launch { window.pickFiles(TYPES).firstOrNull()?.let { look(it) } }
    }

    /**
     * Opens [file], which the user dropped onto the app or opened with it, on the page with the
     * skins: it shows what the skin looks like, or what is wrong with it.
     */
    fun offer(file: PickedFile) {
        launch { look(file) }
    }

    private suspend fun look(file: PickedFile) {
        isOpen = true
        offer = null
        problem = null
        lastRemoved = null
        // Only what can be a manifest is read: a picker may offer a film.
        val tooLong = "${file.name} is too large for a skin."
        if ((file.size ?: 0L) > MOST_BYTES) {
            problem = tooLong
            return
        }
        val bytes = try {
            file.read()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            problem = "${file.name} could not be read. ${reasonOf(e)}".trim()
            return
        }
        if (bytes.size > MOST_BYTES) {
            problem = tooLong
            return
        }
        // Some editors on Windows put a mark before the text.
        val text = bytes.decodeToString().removePrefix("\uFEFF")
        val check = validator.check(text)
        val skin = check.skin
        if (!check.isRefused && included.any { it.id == skin.id }) {
            problem = "${skin.name} has the id of a skin that comes with the app (${skin.id}). It needs one of its own."
            return
        }
        offer = SkinOffer(file.name, check, if (check.isRefused) null else added().find { it.id == skin.id }?.skin, text)
    }

    /** Goes back from the [offer] to the skins. */
    fun decline() {
        offer = null
    }

    /** Keeps the skin of the [offer] and wears it, in the place of an older one with its id. Only a clean one is taken. */
    fun add() {
        val offered = offer ?: return
        if (!offered.check.isClean) return
        val skin = offered.check.skin
        val there = added()
        if (there.none { it.id == skin.id } && there.size >= MOST_FILES) {
            offer = null
            problem = "There is room for $MOST_FILES skins of your own. Remove one, then add this one again."
            return
        }
        files = if (there.any { it.id == skin.id }) there.map { if (it.id == skin.id) offered.text else it.text } else there.map { it.text } + offered.text
        // Closed, the page lets the app be seen in it.
        close()
        choose(skin)
    }

    /** Removes one of the user's [own] skins. If it is worn, the app's own look follows it. */
    fun remove(skin: ResolvedSkin) {
        val there = added()
        if (there.none { it.id == skin.id }) return
        val before = Removed(skin, files, chosen)
        files = there.filter { it.id != skin.id }.map { it.text }
        if (chosen == skin.id) chosen = SkinManifest.DEFAULT
        problem = null
        lastRemoved = before
    }

    /** Brings back what [remove] took last. */
    fun undoRemove() {
        val before = lastRemoved ?: return
        lastRemoved = null
        files = before.files
        chosen = before.chosen
    }

    // ---- for designers --------------------------------------------------------------------

    /**
     * Wears the skin of this [manifest] without keeping it. As long as nothing of it can be used
     * (a file caught halfway through saving), the last one stays.
     */
    fun tryOut(manifest: String): SkinCheck = validator.check(manifest).also { if (!it.isRefused) draft = it.skin }

    /** For designers: tries out what [read] gives whenever it is another text, and tells [told] what came of it. */
    fun follow(read: suspend () -> String?, told: (SkinCheck) -> Unit) {
        launch {
            var last: String? = null
            while (true) {
                val text = read()
                if (text != null && text != last) told(tryOut(text))
                last = text ?: last
                delay(FOLLOW_MILLIS)
            }
        }
    }

    private companion object {
        const val FOLLOW_MILLIS = 300L
        const val MOST_FILES = 24

        // A letter takes up to four bytes.
        const val MOST_BYTES = SkinManifest.MAX_LENGTH * 4L

        // JSON, and what phones and chats call a file whose kind they do not know.
        val TYPES = listOf("application/json", "text/plain", "application/octet-stream")
    }
}

/**
 * The app's themes in the skin that [host] wears: give it to `surface(themes)`, and menus, dialogs
 * and fields go with the skin. The app's own look is [app] itself, untouched.
 */
class SkinThemes(
    val host: SkinHost,
    private val app: Themes,
    /** Which of its two sets of colours a skin has, where that is not the app's mode: an app that is always dark. */
    private val skinned: Themes = app,
) : Themes(app.light, app.dark, app.mode) {
    // The last one made, and from what: every component of a frame asks for it.
    private var made: WornSkin? = null
    private var madeOf: Theme? = null

    /** The skin as it is worn now, in light or dark mode. */
    val worn: WornSkin
        get() {
            val skin = host.current
            val theme = themeOf(skin)
            made?.let { if (it.skin === skin && madeOf === theme) return it }
            return skin.wear(theme).also { made = it; madeOf = theme }
        }

    override val current: Theme get() = worn.theme

    /** [skin] as it would be worn now, for its picture where it is chosen. */
    fun of(skin: ResolvedSkin): WornSkin {
        val theme = themeOf(skin)
        val inMode = app.current to skinned.current
        // The same one as long as nothing changed, or the page with the pictures would be out of date at once.
        if (inMode.first !== picturedIn?.first || inMode.second !== picturedIn?.second) {
            pictured.clear()
            picturedIn = inMode
        }
        if (pictured.size > MOST_PICTURED) pictured.clear()
        return pictured.getOrPut(skin) { skin.wear(theme) }
    }

    private fun themeOf(skin: ResolvedSkin): Theme = if (skin.isDefault) app.current else skinned.current

    private val pictured = HashMap<ResolvedSkin, WornSkin>()
    private var picturedIn: Pair<Theme, Theme>? = null

    private companion object {
        // All there can be, the user's own ones included, and a few that are only looked at.
        const val MOST_PICTURED = 64
    }
}
