package dev.kpui.examples.apps

import dev.kpui.*

/**
 * How an app's models reach the platform's questions ([Window.ask]). A model cannot find its
 * window from a click handler, so the activity, the desktop or the test hands it one of these
 * (FEEDBACK.md, "Everyday apps" 1).
 */
interface PlatformAsker {
    /** Asks [request] and suspends until the platform answers. */
    suspend fun <A> ask(request: PlatformRequest<A>): A

    /**
     * Shows the app's page in the system's settings and returns when the user comes back; where
     * there is none (the desktop), returns at once.
     */
    suspend fun openSettings()
}

/** A [PlatformAsker] that asks [window] and has no settings page: the desktop and the tests. */
fun Window.asker(): PlatformAsker {
    val window = this
    return object : PlatformAsker {
        override suspend fun <A> ask(request: PlatformRequest<A>): A = window.ask(request)
        override suspend fun openSettings() {}
    }
}

/**
 * What a part of an app needs: [permissions] that together allow all of it, and [partly], those
 * that allow some of it (Android 14's "selected photos" next to all photos). Asked for together.
 */
class Need(val permissions: List<String>, val partly: List<String> = emptyList()) {
    init {
        require(permissions.isNotEmpty()) { "A Need names at least one permission" }
    }

    internal val all: List<String> get() = permissions + partly
}

/** Where a [Need] stands, as [AccessModel.access] shows it. */
enum class Access {
    /** Not looked at yet: the first check is on its way. */
    Unknown,

    /** The system's dialog is up. */
    Asking,

    /** Everything is allowed. */
    Granted,

    /** Only some of it: the [Need.partly] permissions. The app works and offers to allow all. */
    Partly,

    /** Not allowed; the app explains why it needs it and asks when the user wants. */
    Denied,

    /**
     * Refused for good: asking again shows nothing, so the app sends the user to its page in the
     * system's settings instead.
     */
    DeniedForGood,
}

/**
 * The access of one [Need], kept as state. An app looks with [check] when it starts and each
 * time it comes back to the front (the user may have changed it in the settings meanwhile), and
 * asks with [request] only when the user taps the button that explains it: never by itself.
 */
class AccessModel(val need: Need, private val asker: PlatformAsker) : Entity() {
    var access: Access by state(Access.Unknown)
        private set

    /** Whether the app can do what it needs this for, fully or in part. */
    val allowed: Boolean get() = access == Access.Granted || access == Access.Partly

    /**
     * Looks where the need stands, without showing anything; [then] gets what it found, unless
     * the system's dialog is up, whose [request] tells its own.
     */
    fun check(then: (Access) -> Unit = {}) {
        if (access == Access.Asking) return
        launch {
            val found = accessOf(asker.ask(PermissionRequest(need.all, ask = false)))
            // A look cannot tell a refusal for good from a plain one (PermissionState), and the
            // app comes back to the front right after the system's dialog: keep what the
            // request found.
            if (!(found == Access.Denied && access == Access.DeniedForGood)) access = found
            then(access)
        }
    }

    /**
     * Asks the user: the system's dialog, or, when it was refused for good, the app's page in the
     * settings, after which it looks again. [then] gets how it ended, unless a request was on
     * its way already: what an app does with the access goes there.
     */
    fun request(then: (Access) -> Unit = {}) {
        if (access == Access.Asking) return
        val forGood = access == Access.DeniedForGood
        access = Access.Asking
        launch {
            val answer = if (forGood) {
                asker.openSettings()
                accessOf(asker.ask(PermissionRequest(need.all, ask = false)))
            } else {
                accessOf(asker.ask(PermissionRequest(need.all)))
            }
            access = answer
            then(answer)
        }
    }

    private fun accessOf(answer: PermissionAnswer): Access = when {
        need.permissions.all { answer[it] == PermissionState.Granted } -> Access.Granted
        need.partly.any { answer[it] == PermissionState.Granted } -> Access.Partly
        need.permissions.any { answer[it] == PermissionState.DeniedForGood } -> Access.DeniedForGood
        else -> Access.Denied
    }
}

/**
 * Whether the app holds a system [role] (the default SMS or phone app), kept as state. As with
 * [AccessModel], [check] on start and on coming back, since the user may have chosen another
 * app meanwhile, and [request] from a button that says what changes.
 */
class RoleModel(val role: String, private val asker: PlatformAsker) : Entity() {
    /** `null` until the first [check] answered. */
    var held: Boolean? by state(null)
        private set

    var asking: Boolean by state(false)
        private set

    fun check() {
        if (asking) return
        launch { held = asker.ask(RoleRequest(role, ask = false)) }
    }

    /** Asks for the role; [then] gets the answer, unless a request was on its way already. */
    fun request(then: (Boolean) -> Unit = {}) {
        if (asking) return
        asking = true
        launch {
            val answer = asker.ask(RoleRequest(role))
            held = answer
            asking = false
            then(answer)
        }
    }
}

/**
 * Shows [content] when [model] allows it, and otherwise why the app needs it with a button to
 * allow it: the system's dialog, or the settings once it was refused for good. In part, the
 * content shows under a bar that offers to allow all. [title] and [why] say what the app does
 * with it, in the user's terms; [instead] adds to that page what works without it.
 *
 * Under an [underTop], [top] is the room its bar takes: the page that asks, and the bar about a
 * part, begin below it, and the content leaves [accessRoom] of it.
 */
/**
 * The room at the top that the content of an [accessGate] under an [underTop] leaves: [room]
 * where it begins at the window's top, none where the bar about a part is above it.
 */
fun accessRoom(model: AccessModel, room: Px): Px = if (model.access == Access.Partly) 0.px else room

fun ParentElement.accessGate(
    model: AccessModel,
    title: String,
    why: String,
    icon: String = AppIcons.Lock,
    instead: (Div.() -> Unit)? = null,
    top: Px = 0.px,
    content: Div.() -> Unit,
): Div = div {
    id("access"); col(); flex1(); minH(0.px)
    val palette = theme.palette
    when (model.access) {
        Access.Unknown -> {}
        Access.Granted -> div { col(); flex1(); minH(0.px); content() }
        Access.Partly -> {
            div {
                id("access-partly"); mt(top)
                row(); itemsCenter(); gap(12.px); px(16.px); py(10.px)
                bg(palette.surface); borderB(1.px); borderColor(palette.border)
                text("You allowed only some of it.") { flex1(); size(13.px); color(palette.textMuted) }
                button("Allow all", ButtonVariant.Ghost) { onClick { model.request() } }
            }
            div { col(); flex1(); minH(0.px); content() }
        }
        Access.Asking, Access.Denied, Access.DeniedForGood -> div {
            id("access-explain")
            col(); flex1(); center(); gap(14.px); p(32.px); pt((top.value + 32f).px)
            div {
                size(64.px); roundedFull(); row(); center(); bg(palette.accent.withAlpha(0.14f))
                icon(icon) { size(30.px); stroke(); color(palette.accent) }
            }
            text(title) { size(20.px); weight(FontWeight.Medium); textCenter() }
            text(why) { size(14.px); color(palette.textMuted); textCenter(); maxW(360.px) }
            if (model.access == Access.DeniedForGood) {
                text("You turned this off. Allow it in the app's settings, then come back.") {
                    size(13.px); color(palette.textMuted); textCenter(); maxW(360.px)
                }
            }
            val label = if (model.access == Access.DeniedForGood) "Open settings" else "Allow"
            button(label, ButtonVariant.Primary, enabled = model.access != Access.Asking) {
                id("access-allow"); mt(6.px); onClick { model.request() }
            }
            if (instead != null) instead()
        }
    }
}
