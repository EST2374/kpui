package dev.kpui.examples.apps.skin

import dev.kpui.*
import dev.kpui.examples.apps.reasonOf
import dev.kpui.examples.apps.weather.Json
import kotlinx.coroutines.CancellationException

/**
 * A skin that is being made, by its user with a few colours or by a designer in the text:
 * [manifest] is all there is of it, and every control changes a place in that text. [check] says
 * what is wrong with it, [preview] shows it, faults included, since a page that jumps back to other
 * colours while one drags at a slider helps nobody. Only a clean one can be kept or handed on.
 */
class SkinWorkshop internal constructor(
    private val choice: SkinChoice,
    start: Map<String, Any?>,
    /** The own skin whose place the result takes, or `null` for a new one. */
    private val replaces: Skin?,
) : Entity() {
    val contract: SkinContract get() = choice.contract
    private val validator = SkinValidator(contract)
    private val first = readableJson(start)

    /** The text of the manifest. */
    var manifest: String by state(first)
        private set

    /** What the validator says to it. */
    var check: SkinCheck by state(validator.check(first))
        private set

    /** A choice of its own that always shows the [draft], for the app's view beside the controls. */
    val preview = SkinChoice(contract)

    /** The skin as it is written, the last one that could be read. */
    var draft: Skin by state(check.written ?: Skin("draft", "Skin"))
        private set

    /** Which of the two sets of colours is looked at and changed. */
    var dark: Boolean by state(false)

    /** Why it could not be kept or handed on, for the user. */
    var problem: String? by state(null)
        private set

    init {
        preview.show(draft)
    }

    val isChanged: Boolean get() = manifest != first

    /** Whether the controls can change the text: not while it is no JSON. */
    val canEdit: Boolean get() = parsed() != null

    /** Whether the skin has colours of their own for light and for dark. */
    val hasBothModes: Boolean get() = draft.light.isNotEmpty() && draft.dark.isNotEmpty()

    /** The theme of the [draft] in the mode looked at. */
    val theme: Theme get() = contract.themeOf(draft, dark)

    private fun parsed(): Map<*, *>? = try {
        Json.parse(manifest) as? Map<*, *>
    } catch (e: IllegalArgumentException) {
        null
    }

    /** Puts [text] in the place of the manifest, whatever it is. */
    fun write(text: String) {
        manifest = text
        problem = null
        check = validator.check(text)
        check.written?.let {
            draft = it
            preview.show(it)
        }
    }

    /** Sets the value at [path] of the manifest, or takes it out with `null`, and with it goes back to the app's own. */
    fun set(vararg path: String, value: Any?) {
        val top = parsed() ?: return
        write(readableJson(top.with(path.asList(), value)))
    }

    /** Changes a colour in the mode looked at, or in the one set the skin has. */
    fun set(token: ColorToken, color: Color) = set("colors", colorSet(), token.key, value = color.hex())

    private fun colorSet(): String = if (if (hasBothModes) dark else draft.dark.isNotEmpty()) "dark" else "light"

    /** Gives the skin the arrangement of [other]. */
    fun arrangeAs(other: Skin) = set("layout", value = contract.manifestOf(other)["layout"])

    /** Whether something wrong with it is a text that is hard to read: what [makeReadable] is for. */
    val isHardToRead: Boolean get() = check.errors.any { it.path.startsWith("colors.") && "contrast" in it.message }

    /** Makes every text lighter or darker until it can be read, as far as that goes. */
    fun makeReadable() {
        var top: Map<*, *> = parsed() ?: return
        val better = contract.readable(draft)
        for ((name, was, now) in listOf(Triple("light", draft.light, better.light), Triple("dark", draft.dark, better.dark))) {
            for ((token, color) in now) if (was[token] != color) top = top.with(listOf("colors", name, token.key), color.hex())
        }
        for ((role, style) in better.roles) if (draft.roles[role]?.text != style.text) top = top.with(listOf("roles", role, "text"), style.text?.written())
        write(readableJson(top))
    }

    /** Keeps the skin among the user's own, chooses it and ends the work. Returns whether it did. */
    fun save(): Boolean {
        problem = choice.keepMade(manifest, check, replaces)
        return problem == null
    }

    /** Hands the skin to another app as a file, or has it saved where there are none. */
    fun share(window: Window) {
        val skin = check.skin?.takeIf { check.isClean } ?: return
        problem = null
        val file = SharedFile(slugOf(skin.name) + ".json", "application/json", manifest.encodeToByteArray())
        launch {
            try {
                choice.share(window, file)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                problem = "The file could not be handed on. ${reasonOf(e)}"
            }
        }
    }

    override fun release() {
        preview.release()
        super.release()
    }
}

/** [name] in small letters, digits and hyphens, for an id and for the name of a file. */
internal fun slugOf(name: String): String =
    name.lowercase().map { if (it in 'a'..'z' || it in '0'..'9') it else '-' }.joinToString("").split('-').filter { it.isNotEmpty() }.joinToString("-").ifEmpty { "skin" }
