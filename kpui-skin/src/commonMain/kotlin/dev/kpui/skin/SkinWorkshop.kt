package dev.kpui.skin

import dev.kpui.*

/**
 * A designer at work on a skin ([SkinHost.make]): [text] is its manifest, which is arranged by dragging the parts of a
 * picture or written by hand, the one as good as the other. Every step is checked ([check]), and as long as the skin is
 * clean the app behind the page wears it. Only a clean one can be kept or given to others.
 *
 * It is kept when its page closes, whatever state it is in, and can be gone on with ([SkinHost.unfinished]).
 */
class SkinWorkshop internal constructor(
    private val contract: SkinContract,
    private val validator: SkinValidator,
    /** The skin it was begun with, whose pictures it has. */
    internal val from: String,
    start: String,
    private val changed: (SkinWorkshop) -> Unit,
) : Entity() {
    /** The manifest as it stands, which need not be one while it is being written. */
    var text: String by state(start)
        private set

    /** What the validator says of it. */
    var check: SkinCheck by state(validator.check(start, emptyMap(), names = null))
        private set

    /** The skin as it is meant, its faults included, for the picture of it: the last that could be read. */
    var shown: ResolvedSkin by state(check.skin)
        private set

    /** Whether all of the [text] could be read. Only then can it be arranged by hand: what was not read would be lost. */
    var isReadable: Boolean by state(false)
        private set

    // ---- its pictures ----

    private var pictures: Map<String, SkinPicture> = emptyMap()

    /** The files of its pictures. `null` while they are not here yet. */
    internal var files: Map<String, ByteArray>? = null
        private set

    internal fun illustrate(files: Map<String, ByteArray>, pictures: Map<String, SkinPicture>) {
        this.files = files
        this.pictures = pictures
        look()
    }

    /** Whether it can be kept and given to others. */
    val isReady: Boolean get() = check.isClean && check.skin.manifest.pictures.let { it.isEmpty() || files?.keys?.containsAll(it) == true }

    // ---- steps, and back again ----

    private val past = ArrayList<String>()
    private val future = ArrayList<String>()
    private var lastKind: String? = null

    /** Whether there is a step that [undo] takes back, or one that [redo] makes again. */
    var canUndo: Boolean by state(false)
        private set
    var canRedo: Boolean by state(false)
        private set

    /** Writes the manifest by hand. */
    fun write(text: String) = put(text, "text")

    /** Takes the last step back: what was written in one go is one, as is a part that was moved. */
    fun undo() = go(past, future)

    /** Makes the step again that [undo] took back. */
    fun redo() = go(future, past)

    private fun go(from: ArrayList<String>, to: ArrayList<String>) {
        val text = from.removeLastOrNull() ?: return
        to.add(this.text)
        lastKind = null
        set(text)
    }

    // Steps of the same [kind] one after the other are one: the letters of a word, the places a slider went through.
    private fun put(new: String, kind: String?) {
        if (new == text) return
        if (kind == null || kind != lastKind) {
            past.add(text)
            if (past.size > MOST_STEPS) past.removeAt(0)
        }
        future.clear()
        lastKind = kind
        set(new)
    }

    private fun put(new: SkinManifest, kind: String? = null) = put(new.write(), kind)

    private fun set(new: String) {
        text = new
        canUndo = past.isNotEmpty()
        canRedo = future.isNotEmpty()
        look()
        changed(this)
    }

    private fun look() {
        val names = files?.keys
        check = validator.check(text, pictures, names)
        val issues = ArrayList<SkinIssue>()
        val read = SkinReader(contract, contract.defaultSkin.manifest, issues, names).read(text)
        isReadable = read != null && issues.none { it.isError }
        if (read != null && isReadable) shown = ResolvedSkin(contract, read, pictures = pictures)
        if (selected !in parts()) selected = null
        if (selected == null) isSwapping = false
    }

    // ---- what it is called ----

    /** Gives it another name. */
    fun rename(name: String) { if (isReadable && name.isNotBlank()) put(shown.manifest.copy(name = name.trim()), "name") }

    /** Says who made it. */
    fun sign(author: String) { if (isReadable) put(shown.manifest.copy(author = author), "author") }

    // ---- its colours and sizes ----

    private var adjusting: SkinAdjustment? = null
    private var adjusted: ResolvedSkin? = null

    /** The controls for its colours and sizes, which write into the manifest what can be read and used. */
    internal fun adjustment(): SkinAdjustment {
        adjusting?.let { if (adjusted === shown) return it }
        val skin = shown
        val before = adjusting
        // Nothing is written while it is made, which is in the middle of drawing.
        var isMade = false
        return SkinAdjustment(skin, validator, SkinChanges.None, keepsAll = true) { new ->
            if (isMade) {
                put(skin.manifest.with(new), "adjust ${adjusting?.picked?.name}")
                // The same controls go on: a slider is being held.
                adjusted = shown
            }
        }.also {
            isMade = true
            it.inDark = before?.inDark
            adjusting = it
            adjusted = skin
            before?.release()
        }
    }

    // ---- its arrangements ----

    /** What can be arranged: every screen, for each size the app has an arrangement of its own for. */
    val arrangements: List<Pair<SkinScreen, SizeRule?>> = contract.screens.flatMap { screen ->
        contract.defaultSkin.manifest.screens.getValue(screen.id).map { screen to it.whenSize }.sortedBy { it.second?.ordinal ?: -1 }
    }

    /** The one that is looked at. */
    var screen: SkinScreen by state(contract.screens.first())
        private set
    var size: SizeRule? by state(null)
        private set

    /** Looks at another of the [arrangements]. */
    fun open(screen: SkinScreen, size: SizeRule? = null) {
        this.screen = screen
        this.size = size
        selected = null
        isSwapping = false
        lastKind = null
    }

    /** The part that was picked to be changed, by its slot. */
    var selected: String? by state(null)
        private set

    /** Whether the next part that is picked changes places with the [selected] one. */
    var isSwapping: Boolean by state(false)

    /** Picks the part [slot], or none. */
    fun select(slot: String?) {
        val first = selected
        if (isSwapping && first != null && slot != null && slot != first) swap(first, slot)
        else selected = if (slot == first) null else slot
        isSwapping = false
    }

    private fun arrangement(): Arrangement? = shown.arrangement(screen.id, size)

    /** The parts of the arrangement that is looked at, by their slots. */
    fun parts(): List<String> = arrangement()?.root?.slots().orEmpty()

    /** The parts that this arrangement leaves out and that it could have. */
    val leftOut: List<Slot> get() {
        val there = parts().toSet()
        val covered = there.flatMapTo(HashSet()) { id -> (contract.slot(id) as? AreaSlot)?.covers.orEmpty().map { it.id } }
        return screen.slots.filter { slot ->
            slot.id !in there && slot.id !in covered && (slot as? ActionSlot)?.insteadOf == null && (slot as? AreaSlot)?.covers.orEmpty().none { it.id in there }
        }
    }

    /** Whether something is wrong with [slot] on the screen that is looked at. */
    internal fun isFaulty(slot: Slot): Boolean = check.errors.any { it.path == "screens.${screen.id}" && "\"$slot\"" in it.message }

    /** Whether [a] and [b] can change places: what fills a page scrolls, and a button does not. */
    fun canSwap(a: String, b: String): Boolean {
        if (!isReadable || a == b) return false
        val pages = arrangement()?.root?.pages().orEmpty().map { it.slot }
        return a !in pages && b !in pages || contract.slot(a) is AreaSlot && contract.slot(b) is AreaSlot
    }

    /** Puts each of two parts where the other is. */
    fun swap(a: String, b: String) {
        if (canSwap(a, b)) arrange { it.swapped(a, b) }
        selected = a
    }

    /** What makes the [selected] part larger or smaller, one further up or down, or takes it away; `null` where that does not go. */
    internal fun resized(isLarger: Boolean): (() -> Unit)? = change { root, slot ->
        root.resized(slot, isLarger, shown::size) { place ->
            when (val one = contract.slot(place.slot)) {
                is AreaSlot -> one.room.width to one.room.height
                is ActionSlot -> BUTTON to BUTTON
                else -> null
            }
        }
    }

    internal fun moved(isUp: Boolean): (() -> Unit)? = change { root, slot -> root.moved(slot, isUp) }

    internal fun removed(): (() -> Unit)? = change { root, slot ->
        val isNeeded = contract.slot(slot)?.let { screen.needs(it, size) } != false
        if (isNeeded || root.pages().any { it.slot == slot }) null else root.without(slot)
    }

    private fun change(of: (root: Node, slot: String) -> Node?): (() -> Unit)? {
        val slot = selected ?: return null
        if (!isReadable) return null
        val new = of(arrangement()?.root ?: return null, slot) ?: return null
        return { arrange { new } }
    }

    /** Brings a part that was [leftOut] into the arrangement, where it is picked at once. */
    fun add(slot: Slot) {
        if (!isReadable || slot !in leftOut) return
        arrange { it.with(slot) }
        selected = slot.id
    }

    private fun arrange(change: (Node) -> Node) {
        val now = arrangement() ?: return
        val own = contract.defaultSkin.manifest
        val manifest = shown.manifest
        // Of a screen that the skin has left to the app, all arrangements become its own, and each looks as it did.
        val there = manifest.screens[screen.id].orEmpty()
        val borrowed = if (there.isEmpty()) own.screens.getValue(screen.id) else if (shown.standsIn(screen.id, size)) listOf(now.copy(whenSize = size)) else emptyList()
        // A size that the skin has no arrangement of its own for may have had its usual one until now.
        val apart = if (borrowed.isEmpty() && there.none { it.whenSize == size }) listOf(now.copy(whenSize = size)) else emptyList()
        val all = (there + apart + borrowed.map { it.copy(styles = forms(it)) }).map { if (it.whenSize == size) it.copy(root = change(it.root)) else it }
        // The app's sizes have names that the manifest does not know.
        val names = all.flatMapTo(HashSet()) { one -> one.root.sizeNames() + one.styles.values.flatMap { listOfNotNull(it.size?.name, it.radius?.name, it.face?.name) } }
        val sizes = own.tokens.sizes.filterKeys { it in names && it !in manifest.tokens.sizes }
        val new = manifest.copy(tokens = manifest.tokens.copy(sizes = manifest.tokens.sizes + sizes), screens = manifest.screens + (screen.id to all))
        put(if (borrowed.isEmpty()) new else legible(new, borrowed.map { it.whenSize }))
    }

    /**
     * The styles that an arrangement of the app's needs in this skin to look as it does while it only stands in for one of the
     * skin's own ([WornSkin.look]): buttons in the form that the app has room for, and lines of text on their side.
     */
    private fun forms(arrangement: Arrangement): Map<String, SlotStyle> {
        val app = contract.defaultSkin
        val styles = arrangement.styles.mapValuesTo(LinkedHashMap()) { it.value.colorless() }
        if (shown.meant.isEmpty()) return styles
        // A name may stand for another size in this skin.
        fun size(size: SkinSize?): SkinSize? = size?.let { if (it != SkinSize.None && it.name in shown.manifest.tokens.sizes) SkinSize(fixed = app.size(it)) else it }
        for (slot in arrangement.root.slots().mapNotNull(contract::slot).flatMap { listOf(it) + screen.insteadOf(it) }.distinctBy { it.role }) {
            val form = arrangement.styles[slot.role].let { own -> app.style(slot.role).let { own?.over(it) ?: it } }
            val mine = shown.style(slot.role)
            val new = when {
                slot is ValueSlot && form.align != mine.align -> SlotStyle(align = form.align ?: SkinAlign.Center)
                slot is ActionSlot && (form.face != mine.face || form.word != mine.word) -> SlotStyle(
                    face = size(form.face) ?: SkinSize.None, word = form.word ?: WordPlace.Under, size = size(form.size),
                    radius = size(form.radius) ?: SkinSize(fixed = 0f), corners = form.corners,
                )
                else -> continue
            }
            styles[slot.role] = new.over(styles[slot.role])
        }
        return styles
    }

    /** [new] with the colour of the theme for each text that cannot be read any more where the app's arrangements for these [sizes] put it. */
    private fun legible(new: SkinManifest, sizes: List<SizeRule?>): SkinManifest {
        fun faults(manifest: SkinManifest) = validator.faults(ResolvedSkin(contract, manifest, pictures = pictures)).mapTo(HashSet()) { it.path }
        val roles = (faults(new) - faults(shown.manifest)).filter { it.startsWith(STYLES) }.map { it.removePrefix(STYLES) }
        return new.copy(screens = new.screens + (screen.id to new.screens.getValue(screen.id).map { one ->
            if (one.whenSize !in sizes) one else one.copy(styles = one.styles + roles.associateWith { SlotStyle(text = SkinPaint(ThemeColor.Text.key)).over(one.styles[it]) })
        }))
    }

    // ---- what its page remembers ----

    internal enum class Page(val title: String) { Arrange("Arrange"), Colours("Colours"), Text("Text"), Name("Name") }

    internal var page: Page by state(Page.Arrange)

    /** The list of screens is open. */
    internal var isChoosing: Boolean by state(false)

    /** What is dragged, and how far from its place, or nothing. */
    internal var drag: Dragged? by state(null)

    internal data class Dragged(val slot: String, val x: Float, val y: Float, val over: String?)

    /** What is typed into the field for the name, which may be none for a moment. */
    internal var typedName: String? by state(null)

    init {
        look()
    }

    override fun release() {
        adjusting?.release()
        super.release()
    }

    internal companion object {
        private const val MOST_STEPS = 100
        private const val BUTTON = 48f
        private const val STYLES = "styles."

        /**
         * What a designer begins with who takes [skin] as it is: a skin of their own. One that leaves the colours to the
         * app, as its own look does, has them written out, so that there is something to change.
         */
        fun begin(skin: ResolvedSkin, id: String): SkinManifest {
            val manifest = skin.manifest
            fun colors(theme: Theme) = ThemeColor.entries.associate { it.key to it.of(theme.palette) }
            val contract = skin.contract
            val hasNone = manifest.tokens.light.isEmpty() && manifest.tokens.dark.isEmpty()
            val tokens = if (!skin.isDefault && !hasNone) manifest.tokens
            else manifest.tokens.copy(light = colors(contract.light) + manifest.tokens.light, dark = colors(contract.dark) + manifest.tokens.dark)
            return manifest.copy(id = id, name = if (skin.isDefault) "My look" else "My ${skin.name}".take(40), author = "", version = 1, contract = contract.version, tokens = tokens)
        }
    }
}
