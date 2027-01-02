package dev.kpui.skin

import dev.kpui.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.yield

/**
 * Where an app keeps the files of the skins that have pictures, each as it came, by names that [SkinHost] gives
 * them: small letters, digits, dots and hyphens. A folder of the app's own, for example. Its functions are called on
 * the UI thread and suspend while they wait for a disk; what goes wrong is thrown, and told to the user in words
 * from the host.
 */
interface SkinFiles {
    /** The names of all files that are there. */
    suspend fun list(): List<String>

    /** The bytes of the file [name], or `null` if there is none. */
    suspend fun read(name: String): ByteArray?

    /** Keeps [bytes] as the file [name], in the place of an older one. A program that ends halfway leaves that one. */
    suspend fun write(name: String, bytes: ByteArray)

    /** Takes the file [name] away. */
    suspend fun delete(name: String)
}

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
    /** The whole file, if there are pictures in it that the skin shows. */
    internal val zip: ByteArray? = null,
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
    /** Where the pictures of the user's skins are kept. Without one there are only skins without pictures. */
    private val store: SkinFiles? = null,
    /** Says to the user why a file could not be read or kept. */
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

    // What the user changed about some of them, by their ids.
    private var changes: Map<String, SkinChanges> by saved("skin-changes", emptyMap(), settings, SkinChanges::pack, SkinChanges::unpack)

    private class Changed(val of: ResolvedSkin, val changes: SkinChanges, val skin: ResolvedSkin)

    // The last that came of it for each: a skin has to stay the same object as long as nothing changes.
    private val changed = HashMap<String, Changed>()

    /** This skin as its user has it. */
    private fun ResolvedSkin.asChanged(): ResolvedSkin {
        val new = changes[id] ?: return this
        changed[id]?.let { if (it.of === this && it.changes == new) return it.skin }
        return validator.fitting(this, new).also { changed[id] = Changed(this, new, it) }
    }

    // Checking is work, a layout for every screen: of those the user has, only the one that is worn
    // is checked when the app starts, and the others when the page with them opens.
    private inner class Added(val text: String) {
        val id: String? = try {
            ((SkinJson.parse(text) as? Map<*, *>)?.get("id") as? String)?.takeIf(SKIN_ID::matches)
        } catch (e: IllegalArgumentException) {
            null
        }

        // Clean when it came. After an update of the app it may be no more, and is worn with what is left of it.
        // What is known without its pictures: until they are here, their places have the colours below them.
        private val bare: ResolvedSkin by lazy { validator.check(text, emptyMap(), names = null).skin }

        val skin: ResolvedSkin get() = pictured[text] ?: bare

        val hasPictures: Boolean get() = bare.manifest.pictures.isNotEmpty()
    }

    // The user's skins that have pictures, with them, by their manifests.
    private var pictured: Map<String, ResolvedSkin> by state(emptyMap())

    // Those whose pictures were asked for. One whose file is gone is not asked for again and again.
    private val asked = HashSet<String>()

    /** Brings the pictures of [one], if it has any and they are not here. */
    private fun load(one: Added) {
        if (store == null || !one.hasPictures || !asked.add(one.text)) return
        launch {
            // This is asked for while something is drawn, which is no moment to change what it shows.
            yield()
            bring(one)
        }
    }

    private suspend fun bring(one: Added) {
        val check = try {
            store?.read(fileOf(one.id!!))?.let { validator.check(SkinPackage(one.text, SkinPackage.read(it).files)) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // Without its pictures it is still a skin.
            null
        }
        if (check != null && !check.isRefused) pictured = pictured + (one.text to check.skin)
    }

    private fun fileOf(id: String) = "$id.zip"

    private var loading: Job? = null

    /** Brings the pictures of all skins, for the page that shows them, one after the other and as many as fit into the memory. */
    private fun loadAll() {
        if (store == null) return
        loading = launch {
            for (one in added()) {
                if (pictured.values.sumOf { it.pixels() } > MOST_PIXELS) break
                if (one.hasPictures && asked.add(one.text)) bring(one)
            }
        }
    }

    private fun ResolvedSkin.pixels(): Long = pictures.values.sumOf { it.image.width.toLong() * it.image.height }

    /** Lets go of the pictures that only the page with the skins showed, and of the files of skins that are gone and what was changed about them. */
    private fun tidy() {
        made.intersect(added().mapNotNull { it.id }.toSet()).let { if (it != made) made = it }
        (changes.keys - included.map { it.id }.toSet() - added().mapNotNull { it.id }.toSet()).let { if (it.isNotEmpty()) changes = changes - it }
        val store = store ?: return
        loading?.cancel()
        val there = added()
        val worn = there.find { it.id == chosen }?.text
        pictured = pictured.filterKeys { it == worn }
        // What was still on its way is asked for again if it is worn.
        asked.retainAll { it in pictured }
        launch {
            try {
                // What is being worked on may have the pictures of a skin that is gone.
                val from = begun.firstOrNull()?.let(::fileOf)
                for (name in store.list()) if (name != from && added().none { it.hasPictures && fileOf(it.id!!) == name }) store.delete(name)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // They take some room, and the next time is soon enough.
            }
        }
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
    val own: List<ResolvedSkin> get() = added().map { it.skin }.filter { !it.isDefault }.map { it.asChanged() }

    /** All that can be chosen: the app's own look, those that come with it, and the user's [own]. */
    val skins: List<ResolvedSkin> get() = included.map { it.asChanged() } + own

    // What a designer is working on; it goes before the choice and is not kept.
    private var draft: ResolvedSkin? by state(null)

    /** The skin that is worn. One that is gone, after an update perhaps, is the app's own look. */
    val current: ResolvedSkin get() {
        draft?.let { return it }
        // The others are not even read by an app whose user never chose one.
        if (chosen == SkinManifest.DEFAULT) return contract.defaultSkin
        return designed(chosen)?.asChanged() ?: contract.defaultSkin
    }

    /** The skin with this [id] as its designer made it. */
    private fun designed(id: String): ResolvedSkin? = included.find { it.id == id } ?: added().find { it.id == id }?.also(::load)?.skin

    /** Wears one of the [skins] from now on. */
    fun choose(skin: ResolvedSkin) {
        draft = null
        lastRemoved = null
        lastDiscarded = null
        problem = null
        chosen = skin.id
    }

    // ---- a skin as its user wants it --------------------------------------------------------

    /** The user's work on the skin that is worn, in the place of the skins while the page is open. */
    var adjustment: SkinAdjustment? by state(null)
        private set

    /** Lets the user change the skin that is worn. The app's own look is none of those that can be: the app itself has its settings. */
    fun adjust() {
        val skin = designed(chosen)?.takeIf { !it.isDefault } ?: return
        problem = null
        lastRemoved = null
        lastDiscarded = null
        offer = null
        adjustment = SkinAdjustment(skin, validator, changes[skin.id] ?: SkinChanges.None) { new ->
            if (new != (changes[skin.id] ?: SkinChanges.None)) changes = if (new.isEmpty) changes - skin.id else changes + (skin.id to new)
        }
    }

    /** Goes back to the skins. What was changed is kept already, as far as it can be read and used. */
    fun endAdjustment() {
        adjustment?.release()
        adjustment = null
    }

    /** Whether the user changed something about this [skin]. */
    fun isChanged(skin: ResolvedSkin): Boolean = skin.id in changes

    // ---- a skin that is made here -----------------------------------------------------------

    /** The skin a designer is working on, in the place of the skins while the page is open. */
    var workshop: SkinWorkshop? by state(null)
        private set

    // The one that was begun last and is not finished: the id of the skin it was made from, its manifest and its name.
    private var begun: List<String> by saved("skin-workshop", emptyList(), settings, { SkinJson.write(it) }, ::words)

    // The ids of the user's skins that were made here and not by somebody else.
    private var made: Set<String> by saved("skin-made", emptySet(), settings, { SkinJson.write(it.toList()) }, { words(it)?.toSet() })

    private fun words(text: String): List<String>? = try {
        (SkinJson.parse(text) as? List<*>)?.filterIsInstance<String>()
    } catch (e: IllegalArgumentException) {
        null
    }

    /** The name of the skin that was begun and is not finished, if there is one: [make] goes on with it. */
    val unfinished: String? get() = begun.getOrNull(2)

    /** Whether [skin] is the user's own work, which [make] changes. Of any other it makes a new one. */
    fun isMade(skin: ResolvedSkin): Boolean = skin.id in made

    /**
     * Opens the workshop: with what was not finished there, or else with the skin that is worn. One that was made here is
     * gone on with as its next version; any other is where a new one begins.
     */
    fun make() {
        problem = null
        lastRemoved = null
        lastDiscarded = null
        offer = null
        endAdjustment()
        val (from, text) = begun.takeIf { it.size == 3 } ?: current.let { skin ->
            val start = if (isMade(skin)) skin.manifest.copy(version = skin.manifest.version + 1) else SkinWorkshop.begin(skin, newId())
            listOf(skin.id, start.write(), start.name)
        }
        val shop = SkinWorkshop(contract, validator, from, text, ::wear)
        workshop = shop
        // One that is new has to be changed before there is anything to keep of it.
        if (begun.isNotEmpty()) wear(shop)
        launch { shop.illustrate() }
    }

    private fun newId(): String {
        while (true) {
            val id = "my-" + List(6) { LETTERS.random() }.joinToString("")
            if (skins.none { it.id == id }) return id
        }
    }

    private fun wear(shop: SkinWorkshop) {
        if (shop.check.isClean) draft = shop.check.skin
        begun = listOf(shop.from, shop.text, shop.shown.name)
    }

    private suspend fun SkinWorkshop.illustrate() {
        val files = try {
            store?.takeIf { shown.manifest.pictures.isNotEmpty() }?.read(fileOf(from))?.let { SkinPackage.read(it).files }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            null
        }.orEmpty()
        illustrate(files, SkinPackage(text, files).pictures(ArrayList()))
        if (workshop === this && begun.isNotEmpty()) wear(this)
    }

    /** Goes back to the skins. What was done is kept, and [make] goes on with it. */
    fun leaveWorkshop() {
        workshop?.release()
        workshop = null
    }

    // What was thrown away last, until the page closes or something else is done.
    private var lastDiscarded: List<String>? by state(null)

    /** The name of the unfinished skin that was thrown away last: [undoDiscard] brings it back. */
    val discarded: String? get() = lastDiscarded?.getOrNull(2)

    /** Throws away what was begun. */
    fun discardWorkshop() {
        val before = begun
        forgetWorkshop()
        problem = null
        lastRemoved = null
        lastDiscarded = before.ifEmpty { null }
    }

    private fun forgetWorkshop() {
        leaveWorkshop()
        begun = emptyList()
        draft = null
    }

    /** Brings back what [discardWorkshop] threw away, and goes on with it. */
    fun undoDiscard() {
        begun = lastDiscarded ?: return
        make()
    }

    /** Keeps the finished skin among the user's [own] and wears it. Only a clean one is taken. */
    fun finishWorkshop() {
        val shop = workshop?.takeIf { it.isReady } ?: return
        val skin = shop.check.skin
        problem = null
        val there = skins.find { it.id == skin.id }
        // Somebody else's, or one that comes with the app: the id was changed by hand.
        if (there != null && (there.id != shop.from || !isMade(there))) {
            problem = "${there.name} has the id ${skin.id} already. This one needs another, in its text."
            return
        }
        take(skin, shop.text, shop.packed()) { workshop === shop }
    }

    private fun SkinWorkshop.packed(): ByteArray? {
        val names = check.skin.manifest.pictures
        return if (names.isEmpty()) null else SkinPackage.write(text, files.orEmpty().filterKeys { it in names })
    }

    /**
     * Hands a file on that the user wants to give to others: to the system, unless the app knows better. A computer has
     * nobody to ask, and there an app saves it. `null` where there is no way at all, and then it is not offered.
     */
    var hand: (suspend (Window, SharedFile) -> Unit)? = { window, file -> window.shareFiles(listOf(file), file.name) }

    /** Gives the skin in the workshop to others as a file, a manifest or with pictures a ZIP file. Only a clean one is given. */
    fun share(window: Window) {
        val shop = workshop?.takeIf { it.isReady } ?: return
        val hand = hand ?: return
        val zip = shop.packed()
        val name = shop.check.skin.name.map { if (it.isLetterOrDigit()) it else '-' }.joinToString("").trim('-').ifEmpty { "skin" }
        val file = if (zip != null) SharedFile("$name.zip", "application/zip", zip) else SharedFile("$name.json", "application/json", shop.text.encodeToByteArray())
        launch {
            try {
                hand(window, file)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                problem = "${shop.check.skin.name} could not be shared. ${reasonOf(e)}".trim()
            }
        }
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
        if (!isOpen) loadAll()
        isOpen = true
    }

    /** Closes it; a file that was not added is forgotten. */
    fun close() {
        isOpen = false
        endAdjustment()
        leaveWorkshop()
        offer = null
        problem = null
        lastRemoved = null
        lastDiscarded = null
        tidy()
    }

    /** One step back, for the Escape key: from a file or an adjustment to the skins, and from them to the app. */
    fun back() {
        if (offer != null) decline() else if (adjustment != null) endAdjustment() else if (workshop != null) leaveWorkshop() else close()
    }

    /** Asks the user for the file of a skin and opens it. */
    fun pick(window: Window) {
        problem = null
        lastRemoved = null
        lastDiscarded = null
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
        open()
        endAdjustment()
        leaveWorkshop()
        offer = null
        problem = null
        lastRemoved = null
        lastDiscarded = null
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
        val isZip = SkinPackage.isZip(bytes)
        if (bytes.size > if (isZip) MOST_BYTES else MOST_LETTERS) {
            problem = tooLong
            return
        }
        val pack = try {
            if (isZip) SkinPackage.read(bytes) else SkinPackage(SkinPackage.text(bytes))
        } catch (e: SkinFileException) {
            offer = SkinOffer(file.name, refused(e), null, "")
            return
        }
        val text = pack.manifest
        val check = validator.check(pack)
        val skin = check.skin
        val hasPictures = skin.manifest.pictures.isNotEmpty()
        if (check.isClean && hasPictures && store == null) {
            problem = "${skin.name} has pictures, and there is no place to keep them here."
            return
        }
        if (!check.isRefused && included.any { it.id == skin.id }) {
            problem = "${skin.name} has the id of a skin that comes with the app (${skin.id}). It needs one of its own."
            return
        }
        offer = SkinOffer(file.name, check, if (check.isRefused) null else added().find { it.id == skin.id }?.skin, text, bytes.takeIf { hasPictures })
    }

    private fun refused(why: SkinFileException) = SkinCheck(contract.defaultSkin, listOf(SkinIssue(SkinPart.Whole, "", why.message.orEmpty())))

    /** Goes back from the [offer] to the skins. */
    fun decline() {
        offer = null
    }

    /** Keeps the skin of the [offer] and wears it, in the place of an older one with its id. Only a clean one is taken. */
    fun add() {
        val offered = offer ?: return
        if (!offered.check.isClean) return
        // Unless its user has gone back meanwhile. The file goes when the page closes.
        take(offered.check.skin, offered.text, offered.zip) { offer === offered }
    }

    /** Keeps a clean [skin] and wears it, if it [isWanted] still once its file is written. */
    private fun take(skin: ResolvedSkin, text: String, zip: ByteArray?, isWanted: () -> Boolean) {
        val there = added()
        if (there.none { it.id == skin.id } && there.size >= MOST_FILES) {
            offer = null
            problem = "There is room for $MOST_FILES skins of your own. Remove one, then add this one again."
            return
        }
        if (zip == null) return keep(skin, text, hasFile = false)
        if (keeping != null) return
        keeping = launch {
            try {
                store?.write(fileOf(skin.id), zip)
                if (isWanted()) keep(skin, text, hasFile = true)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                offer = null
                problem = "${skin.name} could not be kept. ${reasonOf(e)}".trim()
            } finally {
                keeping = null
            }
        }
    }

    // The skin whose file is being written just now.
    private var keeping: Job? = null

    private fun keep(skin: ResolvedSkin, text: String, hasFile: Boolean) {
        val there = added()
        files = if (there.any { it.id == skin.id }) there.map { if (it.id == skin.id) text else it.text } else there.map { it.text } + text
        // Its pictures are here already, and need not come from the disk.
        if (hasFile) added().find { it.id == skin.id }?.let { one ->
            asked.add(one.text)
            pictured = pictured + (one.text to skin)
        }
        if (workshop != null) {
            made = made + skin.id
            // What was changed about it is in it now.
            changes = changes - skin.id
            forgetWorkshop()
        } else made = made - skin.id
        choose(skin)
        // Closed, the page lets the app be seen in it.
        close()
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
        lastDiscarded = null
        files = before.files
        chosen = before.chosen
    }

    // ---- for designers --------------------------------------------------------------------

    /**
     * Wears the skin of this [manifest] without keeping it. As long as nothing of it can be used
     * (a file caught halfway through saving), the last one stays.
     */
    fun tryOut(manifest: String): SkinCheck = validator.check(manifest).also(::draw)

    /** The same with a skin that may have pictures. */
    suspend fun tryOut(skin: SkinPackage): SkinCheck = validator.check(skin).also(::draw)

    private fun draw(check: SkinCheck) {
        if (!check.isRefused) draft = check.skin
    }

    /**
     * For designers: tries out what [read] gives whenever it is another one, and tells [told] what came of it. A file
     * of which [read] says that it is no skin (a [SkinFileException]) is told too, once, and the last one stays.
     */
    fun follow(read: suspend () -> SkinPackage?, told: (SkinCheck) -> Unit) {
        launch {
            var last: SkinPackage? = null
            var wrong: String? = null
            while (true) {
                try {
                    val skin = read()
                    if (skin != null && (wrong != null || !skin.isSame(last))) told(tryOut(skin))
                    last = skin ?: last
                    wrong = null
                } catch (e: SkinFileException) {
                    if (wrong != e.message) told(refused(e))
                    wrong = e.message
                }
                delay(FOLLOW_MILLIS)
            }
        }
    }

    private companion object {
        const val FOLLOW_MILLIS = 300L
        const val MOST_FILES = 24

        const val MOST_BYTES = SkinPackage.MAX_BYTES.toLong()

        // Of a manifest alone: a letter takes up to four bytes.
        const val MOST_LETTERS = SkinManifest.MAX_LENGTH * 4L

        // What an id is made of: none that are easily taken for each other.
        const val LETTERS = "abcdefghjkmnpqrstuvwxyz23456789"

        // So many pixels of pictures are in the memory at once while the page is open, four bytes each, and one skin more.
        const val MOST_PIXELS = 2 * SkinPackage.MAX_PIXELS

        // JSON, ZIP files by their two names, and what phones and chats call a file whose kind they do not know.
        val TYPES = listOf("application/json", "application/zip", "application/x-zip-compressed", "text/plain", "application/octet-stream")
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
            // The small pictures of all the others hold on to theirs.
            if (!host.isOpen && pictured.isNotEmpty()) pictured.clear()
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

    /** The theme of the app whose mode [skin] follows. */
    internal fun modeOf(skin: ResolvedSkin): Theme = themeOf(skin)

    private val pictured = HashMap<ResolvedSkin, WornSkin>()
    private var picturedIn: Pair<Theme, Theme>? = null

    private companion object {
        // All there can be, the user's own ones included, and a few that are only looked at.
        const val MOST_PICTURED = 64
    }
}
