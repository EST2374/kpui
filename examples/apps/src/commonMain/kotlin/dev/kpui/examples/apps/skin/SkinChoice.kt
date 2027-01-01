package dev.kpui.examples.apps.skin

import dev.kpui.*
import dev.kpui.examples.apps.reasonOf
import dev.kpui.examples.apps.weather.Json
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay

/**
 * A skin from a file, read and checked, while its user looks at it ([SkinChoice.offer]): nothing
 * of it is kept until [SkinChoice.add].
 */
class SkinOffer(
    /** The name of the file it came in. */
    val file: String,
    val check: SkinCheck,
    /** The user's own skin of the same id, whose place it would take. */
    val replaces: Skin?,
    internal val manifest: String,
)

/**
 * The skins an app has and the one its user chose, kept in [settings]. It knows nothing of the
 * app's model, nor the model of it: that is why a switch cannot lose what the user was doing.
 *
 * [current] is read in `render` (through [SkinThemes] and for the arrangement), so choosing
 * another is one assignment, and every view that shows something of it renders again.
 */
class SkinChoice(
    val contract: SkinContract,
    private val builtIn: List<Skin> = emptyList(),
    private val settings: SettingsStore = SettingsStore.inMemory(),
) : Entity() {
    private val standard = Skin(Skin.DEFAULT, "kpui")
    private val validator = SkinValidator(contract)
    private var chosen: String by saved("skin", Skin.DEFAULT, settings)

    // The manifests the user added, as they are in the settings: a few kilobytes each, and there
    // on every platform without a folder of their own.
    private var files: List<String> by state(settings.lines(FILES))

    // The same read and checked. Checking is work, so it waits until somebody asks for one.
    private class Kept(val files: List<String>, val skins: List<Skin>, val manifests: Map<String, String>)

    private var kept: Kept? = null

    // What a designer is working on; it goes before the choice and is not kept.
    private var draft: Skin? by state(null)

    /** Whether the page with the skins is open ([skinSheet]). */
    var open: Boolean by state(false)

    /** The file the user is asked about, in the place of the skins. */
    var offer: SkinOffer? by state(null)
        private set

    /** Why a file did not get as far as an [offer], for the user. */
    var problem: String? by state(null)
        private set

    private class Removed(val skin: Skin, val files: List<String>, val chosen: String)

    private var lastRemoved: Removed? by state(null)

    /** The skin that was removed last, until the page closes or something else is done: [undoRemove] brings it back. */
    val removed: Skin? get() = lastRemoved?.skin

    init {
        // Another window of the app adds and removes too.
        own(settings.observe(FILES) { files = settings.lines(FILES) })
    }

    /**
     * The skins the user added, in that order. They were clean when they came; after an update of
     * the app one may be no more, and is then shown with what is left of it.
     */
    val own: List<Skin> get() = keptNow().skins

    private fun keptNow(): Kept {
        val files = files
        kept?.let { if (it.files === files) return it }
        val manifests = LinkedHashMap<String, String>()
        val skins = files.mapNotNull { text ->
            validator.check(text).skin?.takeIf { skin -> builtIn.none { it.id == skin.id } && skin.id !in manifests }?.also { manifests[it.id] = text }
        }
        return Kept(files, skins, manifests).also { kept = it }
    }

    /** All that can be chosen: the app's own look, those that come with it, and the user's [own]. */
    val skins: List<Skin> get() = listOf(standard) + builtIn + own

    /** The skin that applies. One that is gone, after an update perhaps, is the app's own look. */
    val current: Skin
        get() = draft ?: if (chosen == Skin.DEFAULT) standard else builtIn.find { it.id == chosen } ?: own.find { it.id == chosen } ?: standard

    fun choose(skin: Skin) {
        draft = null
        lastRemoved = null
        chosen = skin.id
    }

    /** Closes the page; a file that was not added is forgotten. */
    fun close() {
        open = false
        offer = null
        problem = null
        lastRemoved = null
    }

    /** Asks the user for the file of a skin and opens it. */
    fun pick(window: Window) {
        problem = null
        lastRemoved = null
        launch { window.pickFiles(TYPES).firstOrNull()?.let { look(it) } }
    }

    /**
     * Opens [file], which the user chose, dropped or opened with this app, on the page with the
     * skins: it shows what the skin looks like, or what is wrong with it.
     */
    fun offer(file: PickedFile) {
        launch { look(file) }
    }

    private suspend fun look(file: PickedFile) {
        open = true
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
            problem = "${file.name} could not be read. ${reasonOf(e)}"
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
        if (skin != null && builtIn.any { it.id == skin.id }) {
            problem = "${skin.name} has the id of a skin that comes with the app (${skin.id}). It needs one of its own."
            return
        }
        offer = SkinOffer(file.name, check, own.find { it.id == skin?.id }, text)
    }

    /** Goes back from the [offer] to the skins. */
    fun decline() {
        offer = null
    }

    /** Keeps the skin of the [offer] and shows it, in the place of an older one with its id. Only a clean one is taken. */
    fun add() {
        val offered = offer ?: return
        val skin = offered.check.skin?.takeIf { offered.check.isClean } ?: return
        // As short as JSON gets; what an app of a later version reads in it stays.
        val manifest = Json.write(Json.parse(offered.manifest))
        val old = keptNow().manifests[skin.id]
        if (old == null && files.size >= MOST_FILES) {
            offer = null
            problem = "There is room for $MOST_FILES skins of your own. Remove one, then add this one again."
            return
        }
        keep(if (old == null) files + manifest else files.map { if (it == old) manifest else it })
        // Closed, the page lets the app be seen in it.
        close()
        choose(skin)
    }

    /** Removes one of the user's [own] skins. If it applies, the app's own look follows it. */
    fun remove(skin: Skin) {
        val manifest = keptNow().manifests[skin.id] ?: return
        val before = Removed(skin, files, chosen)
        keep(files - manifest)
        if (chosen == skin.id) chosen = Skin.DEFAULT
        problem = null
        lastRemoved = before
    }

    /** Brings back what [remove] took last. */
    fun undoRemove() {
        val before = lastRemoved ?: return
        lastRemoved = null
        keep(before.files)
        chosen = before.chosen
    }

    // The observer above puts it into `files`.
    private fun keep(manifests: List<String>) = settings.setLines(FILES, manifests)

    /**
     * Shows the skin of this [manifest] without keeping it. As long as nothing of it can be used
     * (a file caught halfway through saving), the last one stays.
     */
    fun tryOut(manifest: String): SkinCheck = validator.check(manifest).also { check -> check.skin?.let { draft = it } }

    /** Reloads what [read] gives whenever it is another text, and tells [told] what came of it. */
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
        const val FILES = "skin-files"
        const val MOST_FILES = 24
        const val MOST_BYTES = SkinValidator.MOST_LENGTH * 4L

        // JSON, and what phones and chats call a file whose kind they do not know.
        val TYPES = listOf("application/json", "text/plain", "application/octet-stream")
    }
}

/**
 * The app's [app] themes in the skin of [choice]. The app's own look is [app] itself, untouched,
 * with all the user picked for every app; any other skin brings a look of its own.
 */
class SkinThemes(private val choice: SkinChoice, private val app: Themes) : Themes(app.light, app.dark, app.mode) {
    // The last theme made, and from what: every component of a frame asks for it.
    private class Made(val skin: Skin, val dark: Boolean, val theme: Theme)

    private var made: Made? = null

    override val current: Theme
        get() {
            val skin = choice.current
            val base = app.current
            if (skin.isDefault) return base
            made?.let { if (it.skin === skin && it.dark == base.isDark) return it.theme }
            return choice.contract.themeOf(skin, base.isDark).also { made = Made(skin, base.isDark, it) }
        }

    /** The theme [skin] would give, for its picture where it is chosen. */
    fun of(skin: Skin): Theme = if (skin.isDefault) app.current else choice.contract.themeOf(skin, app.current.isDark)
}
