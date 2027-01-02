package dev.kpui.skin

import dev.kpui.*
import kotlin.math.roundToInt

/**
 * What came of a manifest: the [skin] with every faulty part left to the app's own look, which
 * can always be worn, and the [issues] that led there.
 */
class SkinCheck(
    val skin: ResolvedSkin,
    val issues: List<SkinIssue>,
    /** Whether it was refused only because this version of the app is too old for it. */
    val needsUpdate: Boolean = false,
) {
    val errors: List<SkinIssue> get() = issues.filter { it.isError }

    /** Whether it is as its designer meant it. Only such a skin may be given to others. */
    val isClean: Boolean get() = errors.isEmpty()

    /** Whether nothing of the file could be used; [skin] is the app's own look then. */
    val isRefused: Boolean get() = issues.any { it.isError && it.part == SkinPart.Whole }
}

/**
 * Checks skins against the [contract] of an app, in three passes: types and names, then the
 * contrast of every text with what is behind it, then the finished layout. That one is laid out
 * out of sight by kpui itself, with the same engine the app uses, on the smallest phone: so it
 * holds however the boxes are nested. Texts are measured by a rule of thumb, not by a font, so
 * that a skin passes or fails everywhere alike: on a phone, in a browser, on a server.
 *
 * What falls back, and how far, is in the [SkinPart] of each issue. What is left is checked
 * again, so a skin that comes out of here can always be used. Call it on the UI thread.
 */
class SkinValidator(private val contract: SkinContract) {
    /** Reads and checks a manifest that is a skin by itself, without pictures. Never throws, whatever [manifest] is. */
    fun check(manifest: String): SkinCheck = check(manifest, emptyMap())

    /** Checks a skin with its pictures, which are decoded in the background. Never throws either. */
    suspend fun check(skin: SkinPackage): SkinCheck {
        val issues = ArrayList(skin.notes)
        val pictures = skin.pictures(issues)
        // A name whose picture could not be used is known: that it is missing would be the second word about it.
        val checked = check(skin.manifest, pictures, pictures.keys + skin.files.keys)
        if (checked.isClean) for (name in pictures.keys - checked.skin.manifest.pictures) {
            issues.add(SkinIssue(SkinPart.Value, "assets/$name", "nothing shows this picture", isError = false))
        }
        return SkinCheck(checked.skin, (issues + checked.issues).sortedBy { !it.isError }, checked.needsUpdate)
    }

    /**
     * Checks a [manifest] with the [pictures] there are for it. Without [names] it is not known what should be there:
     * the skin was checked when it came, and its pictures are not loaded yet.
     */
    internal fun check(manifest: String, pictures: Map<String, SkinPicture>, names: Set<String>? = pictures.keys): SkinCheck {
        val issues = ArrayList<SkinIssue>()
        val reader = SkinReader(contract, contract.defaultSkin.manifest, issues, names)
        val read = reader.read(manifest) ?: return SkinCheck(contract.defaultSkin, issues, reader.needsUpdate)
        for ((slot, name) in read.tokens.icons) pictures[name]?.cover?.let { cover ->
            if (cover !in SHAPE) issues.add(SkinIssue(SkinPart.Value, "tokens.icons.$slot", "only the shape of \"$name\" is drawn, and it has ${if (cover > SHAPE.endInclusive) "no clear parts" else "next to nothing in it"}"))
        }
        // Of an arrangement that could not be read, only that there was one.
        val meant = read.screens.keys + issues.mapNotNull { (it.part as? SkinPart.Screen)?.screen }
        return SkinCheck(settle(ResolvedSkin(contract, read, meant, pictures), issues), issues)
    }

    /** Checks a skin that is there already; the app's own ones in a test. */
    fun check(skin: ResolvedSkin): SkinCheck {
        val issues = ArrayList<SkinIssue>()
        return SkinCheck(settle(skin, issues), issues)
    }

    /** Whether every text of [skin] can be read: the part of the check that its colours decide. */
    internal fun isReadable(skin: ResolvedSkin): Boolean = readable(skin).isEmpty()

    /** Whether everything in [skin] has its room, and every number is one that a manifest may have: what its sizes decide. */
    internal fun isUsable(skin: ResolvedSkin): Boolean {
        val issues = ArrayList<SkinIssue>()
        SkinReader(contract, contract.defaultSkin.manifest, issues, pictures = null).read(skin.manifest.write())
        return issues.none { it.isError } && usable(skin).isEmpty()
    }

    private fun settle(skin: ResolvedSkin, issues: MutableList<SkinIssue>): ResolvedSkin {
        var left = skin
        // Each round takes at least one part away: the styles, or a screen.
        repeat(contract.screens.size + 2) {
            val found = readable(left) + usable(left)
            if (found.isEmpty()) return left
            issues.addAll(found.filter { it !in issues })
            if (left.isDefault) return left
            for (part in found.mapTo(LinkedHashSet()) { it.part }) left = left.without(part)
        }
        return contract.defaultSkin
    }

    private fun ResolvedSkin.without(part: SkinPart): ResolvedSkin = ResolvedSkin(contract, when (part) {
        // The names of the sizes stay: the arrangement may use them.
        SkinPart.Styles -> manifest.copy(
            tokens = Tokens(sizes = manifest.tokens.sizes, icons = manifest.tokens.icons), styles = emptyMap(),
            screens = manifest.screens.mapValues { (_, all) -> all.map { one -> one.copy(styles = one.styles.mapValues { it.value.colorless() }) } },
        )
        is SkinPart.Screen -> manifest.copy(screens = manifest.screens - part.screen)
        else -> manifest
    }, meant, pictures)

    /** What is to blame for a fault in [screen]: its arrangement if it is the skin's, else the styles. */
    private fun ResolvedSkin.blame(screen: SkinScreen, rule: SizeRule?): Pair<SkinPart, String> =
        if (arranges(screen.id) && !standsIn(screen.id, rule)) SkinPart.Screen(screen.id) to "screens.${screen.id}" else SkinPart.Styles to "styles"

    // ---- contrast -------------------------------------------------------------------------

    private fun readable(skin: ResolvedSkin): List<SkinIssue> {
        val issues = LinkedHashMap<String, SkinIssue>()
        for (app in listOf(contract.light, contract.dark)) {
            val worn = skin.wear(app)
            val palette = worn.theme.palette
            val mode = if (app.isDark) "dark" else "light"
            // On a picture, or under one that lets its fill through, the place where the text is read worst counts.
            fun measure(path: String, name: String, text: Color, grounds: List<Color>, least: Float) {
                val got = grounds.minOf { contrast(text, it) }
                // One message per place: a skin with one set of colours has each fault twice.
                if (got < least) issues.getOrPut("$path $name") { SkinIssue(SkinPart.Styles, path, "$name, in $mode mode: contrast ${tenths(got)}, at least ${tenths(least)} is needed") }
            }
            // Menus, dialogs and the app's own parts write these on each other.
            fun pair(text: ThemeColor, ground: ThemeColor, least: Float = SMALL_TEXT) =
                measure("tokens.colors", "${text.key} on ${ground.key}", text.of(palette), listOf(ground.of(palette)), least)
            pair(ThemeColor.Text, ThemeColor.Window)
            pair(ThemeColor.TextMuted, ThemeColor.Window)
            pair(ThemeColor.Text, ThemeColor.Surface)
            pair(ThemeColor.TextMuted, ThemeColor.Surface)
            pair(ThemeColor.Accent, ThemeColor.Window, LARGE_TEXT)
            pair(ThemeColor.OnAccent, ThemeColor.Accent)
            pair(ThemeColor.Danger, ThemeColor.Window, LARGE_TEXT)
            fun filled(role: String, worn: WornSkin, path: String) {
                val look = worn.look(role)
                // What shows the wallpaper is read on no colour known here: the engine sees to it as it draws.
                if (look.fill?.alpha != 255 && look.fill != null) return
                look.fill?.let { measure("$path.$role", "text on its fill", look.text, listOf(it), least(look)) }
                look.picture?.let { measure("$path.$role", "text on its picture", look.text, look.seen()!!, least(look)) }
                look.fillOn?.let { measure("$path.$role", "text on its fill while it is on", look.textOn ?: look.text, listOf(it), least(look)) }
            }
            for (role in contract.roles) filled(role, worn, "styles")
            for (screen in contract.screens) for (size in listOf(null) + SizeRule.entries) {
                if (skin.standsIn(screen.id, size)) continue
                val arrangement = skin.arrangement(screen.id, size) ?: continue
                @Suppress("NAME_SHADOWING")
                val worn = worn.within(arrangement).behind(screen, null)
                // The wallpaper may be any.
                val window = if (screen.behind == null) listOf(palette.window) else worn.look(screen.behind).seen()
                for (role in arrangement.styles.keys) if (role in contract.roles) filled(role, worn, "screens.${screen.id}.styles")
                arrangement.root.grounds(window, worn) { id, behindIt ->
                    val slot = contract.slot(id) ?: return@grounds
                    for (each in listOf(slot) + screen.insteadOf(slot)) {
                        val look = worn.look(each)
                        val ground = behindIt ?: look.seen() ?: continue
                        // What is seen of this slot itself, with what is behind it where it has no fill of its own.
                        val own = look.seen(ground)
                        // An app writes smaller text into its parts as well.
                        for ((role, behind) in (each as? AreaSlot)?.inside.orEmpty()) {
                            val inner = worn.look(role)
                            val on = behind?.let { worn.look(it) }?.takeIf { it.fill != null }
                            if (inner.fill == null && (on == null || on.fill?.alpha == 255)) measure("styles.$role", "text on ${behind?.let { "the fill of \"$it\"" } ?: "what is behind \"$each\""}", inner.text, on?.seen() ?: own, least(inner))
                        }
                        if (look.fill == null) measure("styles.${each.role}", "text on what is behind \"$each\"", look.text, ground, if (each is AreaSlot) SMALL_TEXT else least(look))
                        val word = (each as? ActionSlot)?.word?.takeIf { look.word != WordPlace.None } ?: continue
                        // The engine goes by the colour below a picture.
                        val written = worn.look(word, look, ground.first())
                        measure("styles.${each.role}", "the word on \"$each\"", written.text, if (look.face == null) own else ground, least(written))
                    }
                }
            }
        }
        return issues.values.toList()
    }

    private fun least(look: SlotLook) = if (look.size >= 24f) LARGE_TEXT else SMALL_TEXT

    private fun tenths(value: Float): String = short((value * 10).toInt() / 10f)

    /**
     * The colours that a text in the box with this look may have behind it, the fill first and then those of the
     * picture on it: with [ground] showing through. `null` where that is the wallpaper, which nobody knows.
     */
    private fun SlotLook.seen(): List<Color>? = fill?.takeIf { it.alpha == 255 }?.let { listOf(it) + picture?.on(it).orEmpty() }

    private fun SlotLook.seen(ground: List<Color>): List<Color> = seen() ?: if (fill == null) ground else ground.map { fill.over(it) }

    /** Every slot of this arrangement with the colours behind it. */
    private fun Node.grounds(ground: List<Color>?, skin: WornSkin, tell: (slot: String, ground: List<Color>?) -> Unit) {
        // Of what shows the wallpaper nothing is known.
        fun on(look: SlotLook?): List<Color>? = if (look == null) ground else look.seen() ?: ground?.let { look.seen(it) }
        when (this) {
            is Box -> {
                val own = on(style?.let { skin.look(it) })
                for (child in children) child.grounds(own, skin, tell)
            }
            is Page -> {
                tell(slot, ground)
                val own = on(contract.slot(slot)?.let { skin.look(it) })
                top?.grounds(own, skin, tell)
                bottom?.grounds(own, skin, tell)
            }
            else -> for (slot in slots()) tell(slot, ground)
        }
    }

    // ---- layout ---------------------------------------------------------------------------

    private fun usable(skin: ResolvedSkin): List<SkinIssue> = contract.screens.flatMap { screen ->
        if (screen.isWide) return@flatMap measure(skin, screen, null, WIDE, "a small phone on its side")
        if (screen.isFlowing) return@flatMap flowing(skin, screen)
        val usual = skin.arrangement(screen.id, null)
        // With an arrangement for a short screen the usual one is never on one: neither as it is
        // usually, nor with what comes and goes, which needs a higher one.
        val hasShort = skin.arrangement(screen.id, SizeRule.Short) !== usual
        listOfNotNull(
            if (hasShort) measure(skin, screen, null, TALL, "a phone") { !it.isMore } else measure(skin, screen, null, UPRIGHT, "a small phone"),
            if (hasShort && screen.slots.any { it.isMore }) measure(skin, screen, null, TALLER, "a phone") else null,
            if (hasShort) measure(skin, screen, SizeRule.Short, UPRIGHT, "a small phone") else null,
            if (skin.arrangement(screen.id, SizeRule.Wide) != null) measure(skin, screen, SizeRule.Wide, WIDE, "a small phone on its side") else null,
        ).flatten()
    }

    // One arrangement for every shape of window, and for what the keyboard leaves of it.
    private fun flowing(skin: ResolvedSkin, screen: SkinScreen): List<SkinIssue> {
        fun has(rule: SizeRule) = skin.arrangement(screen.id, rule) != null
        return listOfNotNull(
            measure(skin, screen, null, UPRIGHT, "a small phone"),
            measure(skin, screen, null, WIDE, "a small phone on its side"),
            // Of what comes and goes, only what typing brings is there then; and it may take nearly all of what is lower still.
            if (screen.typed.isNotEmpty()) measure(skin, screen, null, TYPED, "what a keyboard leaves of a small phone") { !it.isMore || it in screen.typed } else null,
            if (has(SizeRule.Low)) measure(skin, screen, SizeRule.Low, LOW, "what a keyboard leaves of a phone on its side") { !it.isMore } else null,
            if (has(SizeRule.Beside)) measure(skin, screen, SizeRule.Beside, HALF, "the narrow half of a tablet") else null,
        ).flatten()
    }

    private fun measure(skin: ResolvedSkin, screen: SkinScreen, rule: SizeRule?, phone: Size, at: String, isThere: (Slot) -> Boolean = { true }): List<SkinIssue> {
        val size = Size(phone.width, phone.height - screen.kept)
        val (part, path) = skin.blame(screen, rule)
        val issues = ArrayList<SkinIssue>()
        fun wrong(message: String) { issues.add(SkinIssue(part, path, "$message, on $at")) }

        val arrangement = skin.arrangement(screen.id, rule)!!
        val worn = skin.wear(contract.light).within(arrangement)
        val boxes = boxes(screen, worn, rule, size, isThere)
        val there = arrangement.root.slots().mapNotNull(contract::slot).filter(isThere)
        val pages = arrangement.root.pages()
        for (page in pages) for (slot in page.floating(worn)) {
            wrong("\"$slot\" lies over \"${page.slot}\" and has nothing behind it: give it or its box a fill")
        }
        for (slot in there) {
            val box = (boxes[slot.id] ?: Rect.Zero).let { all ->
                // Of a page, what is free of the bars over it.
                val page = pages.find { it.slot == slot.id } ?: return@let all
                fun height(part: Node?) = part?.height?.let(skin::size) ?: 0f
                Rect(all.x, all.y + height(page.top), all.width, all.height - height(page.top) - height(page.bottom))
            }
            val look = worn.look(slot, skin.standsIn(screen.id, rule))
            val sizeOfIt = "${box.width.roundToInt()} × ${box.height.roundToInt()}"
            val line = look.size * 1.2f
            when (slot) {
                is ActionSlot -> {
                    val sign = content(slot, look, worn)
                    if (box.width < TOUCH - ROUNDING || box.height < TOUCH - ROUNDING) wrong("\"$slot\" is $sizeOfIt, a finger needs ${TOUCH.toInt()} × ${TOUCH.toInt()}")
                    else if (box.width < sign.width - ROUNDING || box.height < sign.height - ROUNDING) wrong("what is on \"$slot\" is larger than its $sizeOfIt")
                }
                is AreaSlot -> {
                    val high = if (size.height > size.width) slot.upright else slot.room.height
                    if (box.width < slot.room.width - ROUNDING || box.height < high - ROUNDING) wrong("\"$slot\" is $sizeOfIt and needs ${slot.room.width.roundToInt()} × ${high.roundToInt()}")
                }
                is ValueSlot -> if (box.height < line - ROUNDING || box.width < minOf(slot.sample.length, SAMPLE) * look.size * LETTER - ROUNDING) {
                    wrong("\"$slot\" is $sizeOfIt, too small for its text")
                }
            }
            if (box.x < -ROUNDING || box.y < -ROUNDING || box.right > size.width + ROUNDING || box.bottom > size.height + ROUNDING) wrong("\"$slot\" leaves the screen")
            val other = (slot as? ActionSlot)?.apartFrom?.let { boxes[it] }
            if (other != null && between(box, other) < APART - ROUNDING) wrong("\"$slot\" is ${between(box, other).roundToInt()} from \"${slot.apartFrom}\", at least ${APART.toInt()} is needed")
        }
        for ((i, slot) in there.withIndex()) for (k in i + 1 until there.size) {
            val one = boxes[slot.id] ?: continue
            val two = boxes[there[k].id] ?: continue
            if (pages.any { page -> page.slot == slot.id && there[k].id in page.slots() || page.slot == there[k].id && slot.id in page.slots() }) continue
            if (between(one, two) < -ROUNDING) wrong("\"$slot\" and \"${there[k]}\" lie over each other")
        }
        // Ten digits that are too small are one mistake, but the designer wants to know which.
        return if (issues.size <= MOST) issues else issues.take(MOST) + SkinIssue(part, path, "and ${issues.size - MOST} more of this kind")
    }

    private fun Node.pages(): List<Page> = when (this) {
        is Box -> children.flatMap { it.pages() }
        is Page -> listOf(this) + top?.pages().orEmpty() + bottom?.pages().orEmpty()
        else -> emptyList()
    }

    /** The slots over this page that its content would pass behind, letter on letter. A line of text goes up with it instead. */
    private fun Page.floating(skin: WornSkin): List<Slot> {
        fun Node.bare(): List<Slot> = when (this) {
            is Box -> if (style?.let { skin.look(it).fill } != null) emptyList() else children.flatMap { it.bare() }
            else -> slots().mapNotNull(contract::slot).filter { skin.look(it).fill == null }
        }
        return top?.bare().orEmpty().filter { it !is ValueSlot } + bottom?.bare().orEmpty()
    }

    /** Whether this is a part that comes and goes, for which a screen counts as short earlier. */
    private val Slot.isMore: Boolean get() = this is AreaSlot && collapses

    /** How large the sign of [slot] is, with its word and its face. */
    private fun content(slot: ActionSlot, look: SlotLook, skin: WornSkin): Size {
        val sign = if (skin.icon(slot) != null) Size(look.size, look.size) else Size(slot.sign.length * look.size * LETTER, look.size * 1.2f)
        // A sign that is larger than its face lies beyond it.
        val face = look.face?.let { Size(maxOf(it, sign.width), maxOf(it, sign.height)) } ?: sign
        val word = slot.word?.takeIf { look.word != WordPlace.None } ?: return face
        val written = skin.look(word.role)
        // On several lines it is as wide as its longest word at least.
        val letters = if (word.lines == 1) word.text.length else maxOf(word.text.split(' ').maxOf { it.length }, (word.text.length + word.lines - 1) / word.lines)
        val width = letters * written.size * LETTER
        val apart = if (look.face != null || look.word == WordPlace.Beside) 8f else 0f
        val high = written.size * 1.2f * if (letters < word.text.length) word.lines else 1
        return if (look.word == WordPlace.Beside) Size(face.width + apart + width, maxOf(face.height, high))
        else Size(maxOf(face.width, width), face.height + apart + high)
    }

    /** How far two boxes are from each other along the axis they are farther apart on; below zero they overlap. */
    private fun between(a: Rect, b: Rect): Float =
        maxOf(maxOf(a.x, b.x) - minOf(a.right, b.right), maxOf(a.y, b.y) - minOf(a.bottom, b.bottom))

    private fun boxes(screen: SkinScreen, skin: WornSkin, rule: SizeRule?, size: Size, isThere: (Slot) -> Boolean): Map<String, Rect> {
        val probe = screen.bind {
            for (slot in screen.slots) {
                // Whatever takes clicks can be asked for its box.
                slot does {}
                when (slot) {
                    is ValueSlot -> slot shows { slot.sample }
                    // Of one that is as high as its content, the least it needs.
                    is AreaSlot -> slot draws { if (slot.collapses) div { w(slot.room.width.px); h(slot.room.height.px); flexNone() } }
                    is ToggleSlot -> slot isOnWhen { false }
                    is ActionSlot -> {}
                }
                if ((slot as? ActionSlot)?.insteadOf != null || !isThere(slot)) slot isThereWhen { false }
            }
        }
        val window = Window(Nowhere, object : View() {
            override fun render(): Element = themed(skin.theme) { sizeFull(); col(); skinned(probe, skin, rule, ground = null, statusBar = 0f) }
        })
        return try {
            window.draw(size.width, size.height)
            window.find().mapNotNull { found -> (found.key as? String)?.let { it to found.bounds } }.toMap()
        } finally {
            window.dispose()
        }
    }

    companion object {
        /** The least width and height of what a finger hits (docs/LOOK.md). */
        const val TOUCH = 44f

        /** The least room between a slot and the one it must not be hit instead of. */
        const val APART = 24f

        /** A phone of 360 × 640 without its bars, upright and on its side. */
        val UPRIGHT = Size(360f, 568f)
        val WIDE = Size(592f, 336f)

        /** The lowest screens that are not [SizeRule.Short]. */
        val TALL = Size(360f, SizeRule.SHORT_BELOW)
        val TALLER = Size(360f, SizeRule.SHORT_WITH_MORE)

        /** What the keyboard leaves of a screen that is typed on, upright and, lower than [SizeRule.LOW_BELOW], on its side. */
        val TYPED = Size(360f, SizeRule.LOW_BELOW)
        val LOW = Size(360f, 140f)

        /** The list of a tablet on its side. */
        val HALF = Size(360f, 480f)

        private const val ROUNDING = 1f
        private const val LETTER = 0.6f
        private const val MOST = 5

        // How much of a picture is opaque that gives an icon its shape.
        private val SHAPE = 0.02f..0.9f
        // A longer value is cut off with an ellipsis, as it has to be anywhere.
        private const val SAMPLE = 6
    }
}

/** A host that shows nothing, for a layout nobody sees. */
internal object Nowhere : WindowHost {
    override val textSystem: TextSystem = RuleOfThumb
    override var clipboardText: String? = null
    override fun requestFrame() {}
    override fun requestFrameAfter(delayMillis: Long) {}
    override fun setCursor(cursor: Cursor) {}
    override fun setTextInputActive(active: Boolean) {}
}

/** Text without a font: every letter 0.6 of the size wide, the widest of the usual families. */
private object RuleOfThumb : TextSystem {
    override fun layout(text: String, style: TextStyle, maxWidth: Float, maxLines: Int, ellipsis: Boolean): TextLayout =
        RuledLayout(text, style, maxWidth, ellipsis)
}

internal class RuledLayout(override val text: String, val style: TextStyle, maxWidth: Float, ellipsis: Boolean) : TextLayout {
    private val letter = style.fontSize * 0.6f
    override val maxIntrinsicWidth = text.length * letter
    override val width = minOf(maxIntrinsicWidth, maxWidth)
    override val height = style.fontSize * (style.lineHeight ?: 1.2f)
    override val minIntrinsicWidth = if (ellipsis) letter else width
    override val lineCount = 1
    override val firstBaseline = style.fontSize
    override fun caretX(offset: Int) = offset * letter
    override fun offsetAt(x: Float, y: Float) = (x / letter).roundToInt().coerceIn(0, text.length)
}
