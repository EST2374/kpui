package dev.kpui.skin

import dev.kpui.*
import kotlinx.coroutines.delay

/**
 * The skins an app has and the one it wears, kept in [settings]. It knows nothing of the app's
 * model, nor the model of it: that is why a switch cannot lose what the user was doing.
 *
 * [current] is read while drawing, through [SkinThemes], so wearing another skin is one
 * assignment, and every view that shows something of it draws itself again.
 */
class SkinHost(
    val contract: SkinContract,
    /** The manifests that come with the app. A test has to check them: here they are only read. */
    builtIn: List<String> = emptyList(),
    settings: SettingsStore = SettingsStore.inMemory(),
) : Entity() {
    /** All that can be chosen, the app's own look first. */
    val skins: List<ResolvedSkin> by lazy {
        listOf(contract.defaultSkin) + builtIn.mapNotNull { text ->
            SkinReader(contract, contract.defaultSkin.manifest, ArrayList()).read(text)?.let { ResolvedSkin(contract, it) }
        }
    }

    private val validator = SkinValidator(contract)
    private var chosen: String by saved("skin", SkinManifest.DEFAULT, settings)

    // What a designer is working on; it goes before the choice and is not kept.
    private var draft: ResolvedSkin? by state(null)

    /** The skin that is worn. One that is gone, after an update perhaps, is the app's own look. */
    val current: ResolvedSkin get() {
        draft?.let { return it }
        // The others are not even read by an app whose user never chose one.
        return if (chosen == SkinManifest.DEFAULT) contract.defaultSkin else skins.firstOrNull { it.id == chosen } ?: contract.defaultSkin
    }

    /** Wears one of the [skins] from now on. */
    fun choose(skin: ResolvedSkin) {
        draft = null
        chosen = skin.id
    }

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
    }
}

/**
 * The app's themes in the skin that [host] wears: give it to `surface(themes)`, and menus, dialogs
 * and fields go with the skin. The app's own look is [app] itself, untouched.
 */
class SkinThemes(val host: SkinHost, private val app: Themes) : Themes(app.light, app.dark, app.mode) {
    // The last one made, and from what: every component of a frame asks for it.
    private var made: WornSkin? = null
    private var madeOf: Theme? = null

    /** The skin as it is worn now, in light or dark mode. */
    val worn: WornSkin
        get() {
            val skin = host.current
            val theme = app.current
            made?.let { if (it.skin === skin && madeOf === theme) return it }
            return skin.wear(theme).also { made = it; madeOf = theme }
        }

    override val current: Theme get() = worn.theme

    /** [skin] as it would be worn now, for its picture where it is chosen. */
    fun of(skin: ResolvedSkin): WornSkin = skin.wear(app.current)
}
