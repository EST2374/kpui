package dev.kpui.examples.apps.skin

import dev.kpui.*
import kotlinx.coroutines.delay

/**
 * The skins an app has and the one its user chose, kept in [settings]. It knows nothing of the
 * app's model, nor the model of it: that is why a switch cannot lose what the user was doing.
 *
 * [current] is read in `render` (through [SkinThemes] and for the arrangement), so choosing
 * another is one assignment, and every view that shows something of it renders again.
 */
class SkinChoice(
    val contract: SkinContract,
    builtIn: List<Skin> = emptyList(),
    settings: SettingsStore = SettingsStore.inMemory(),
) : Entity() {
    /** All that can be chosen, the app's own look first. */
    val skins: List<Skin> = listOf(Skin(Skin.DEFAULT, "kpui")) + builtIn

    private val validator = SkinValidator(contract)
    private var chosen: String by saved("skin", Skin.DEFAULT, settings)

    // What a designer is working on; it goes before the choice and is not kept.
    private var draft: Skin? by state(null)

    /** The skin that applies. One that is gone, after an update perhaps, is the app's own look. */
    val current: Skin get() = draft ?: skins.firstOrNull { it.id == chosen } ?: skins.first()

    fun choose(skin: Skin) {
        draft = null
        chosen = skin.id
    }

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
