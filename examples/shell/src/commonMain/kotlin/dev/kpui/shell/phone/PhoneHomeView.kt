package dev.kpui.shell.phone

import dev.kpui.*
import dev.kpui.shell.*
import kotlin.math.abs
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay

private const val COLUMNS = 4

/** How many rows of apps the home screen has over its dock; the others are in the list of all apps. */
private const val ROWS = 3

/**
 * The home screen: the picture, the time, the apps used most and a dock. A swipe up on it brings
 * all the apps, one down the panel under the status bar. It slides away to the foot of the screen
 * when an app is opened, and comes back from there under the finger that swipes up from the foot.
 */
class PhoneHomeView(private val phone: PhoneModel, private val look: Themes, screen: String = "") : View() {
    private val page = HomePage(phone, look, screen)
    private val drawer = DrawerView(phone)
    private val overview = OverviewView(phone)
    private val splash = PhoneFrontView(phone, look)
    private var upwards: Boolean? = null

    override fun render(): Element = themed(look) {
        id("phone-home-root")
        sizeFull(); relative(); overflowHidden(); textSize(14.px); textColor(theme.palette.text)
        val home = phone.home
        if (!home.showing) return@themed
        val height = windowSize().height
        div {
            id("phone-home")
            absolute(); inset(0.px); overflowHidden()
            val fades = phone.fades
            animate(home.target, PULL_SPRING, home.held, home.speed) { t -> if (fades) opacity(t) else translate(0.px, ((1f - t) * height).px) }
            onDrag(DragAxis.Vertical) { drag ->
                if (drag.phase == GesturePhase.Start) upwards = null
                // Nothing is pulled before the finger went one way: the wrong one would stay there, unseen and over everything.
                val up = upwards ?: if (drag.movedY == 0f) return@onDrag else (drag.movedY < 0f).also { upwards = it }
                val pull = if (up) phone.drawer else phone.shade
                val moved = if (up) -drag.movedY else drag.movedY
                if (drag.cancelled) pull.cancel() else pull.hold(moved / height)
                if (drag.phase == GesturePhase.End && !drag.cancelled) pull.letGo((if (up) -drag.velocityY else drag.velocityY) / height)
            }
            div {
                absolute(); inset(0.px)
                // The page steps back a little while the list comes over it.
                animate(phone.drawer.target, PULL_SPRING, phone.drawer.held, phone.drawer.speed) { t -> translate(0.px, (-t * 40f).px) }
                child(page)
            }
            if (phone.drawer.showing) div {
                id("phone-drawer")
                absolute(); inset(0.px); overflowHidden()
                animate(phone.drawer.target, PULL_SPRING, phone.drawer.held, phone.drawer.speed, from = 0f) { t -> translate(0.px, ((1f - t) * height).px) }
                child(drawer)
            }
            over("phone-overview", phone.overview, overview)
            over("phone-splash", phone.splash, splash)
        }
    }
}

/** What comes and goes over the home screen by fading. It keeps the finger from what is below it. */
private fun Div.over(key: String, pull: Pull, view: View) {
    if (pull.showing) div {
        id(key); absolute(); inset(0.px); overflowHidden()
        animate(pull.target, PULL_SPRING, pull.held, pull.speed, from = 0f) { t -> opacity(t) }
        onMouseDown { }
        onDrag { }
        child(view)
    }
}

/** A view of its own: a finger that pulls something over it moves it without rendering it again. */
private class HomePage(private val phone: PhoneModel, look: Themes, private val screen: String) : View() {
    private val shell = phone.shell
    private val wallpaper = WallpaperView(shell, look, screen)

    override fun render(): Element = div {
        id("home-page"); sizeFull(); relative()
        // It reaches further down than the screen, for the page steps back while the list of apps comes.
        div { absolute(); left(0.px); right(0.px); top(0.px); bottom((-48).px); child(wallpaper) }
        val dock = phone.favourites.take(COLUMNS)
        val apps = phone.favourites.drop(COLUMNS).take(COLUMNS * ROWS)
        div {
            // The apps that run come over the picture alone.
            animate(phone.overview.target, PULL_SPRING, phone.overview.held, phone.overview.speed) { t -> opacity(1f - t) }
            absolute(); inset(0.px); col(); pt((PHONE_BAR + 28).px); pb((PHONE_STRIP + 8).px); px(16.px)
            onWallpaper(shell, screen)
            clock()
            div { flex1() }
            grid(phone, apps, onPicture = true)
            div {
                id("phone-dock"); row(); mt(18.px); py(12.px); drop(26f)
                bg(theme.palette.window.withAlpha(0.72f))
                for (app in dock) div { flex1(); row(); center(); appButton(phone, app, named = false) }
                if (dock.isEmpty()) muted("No apps yet") { flex1(); textCenter() }
            }
        }
    }

    private fun Div.clock() = div {
        val now = shell.clock
        col(); px(8.px)
        text(now.time) { size(72.px); weight(FontWeight.Light); lineHeight(1.05f) }
        div {
            row(); itemsCenter(); gap(8.px)
            text("${WEEKDAYS[now.weekday]}, ${now.day} ${MONTHS[now.month - 1]}") { size(16.px); ellipsis() }
            shell.weather?.let { weather ->
                icon(weatherIcon(weather.code, weather.day)) { size(18.px); stroke(1.8f); flexNone() }
                text("${weather.temperature}°") { size(16.px); flexNone() }
            }
        }
    }
}

/** White writing with a shadow on a picture, which may be anything; the theme's own on kpui's drops. */
internal fun Div.onWallpaper(shell: ShellModel, screen: String) {
    if (shell.wallpaperOn(screen) == null) return
    textColor(Color.White); textShadow(Color.Black.withAlpha(0.55f), 6.px, offsetY = 1.px)
}

private fun ParentElement.grid(phone: PhoneModel, apps: List<App>, onPicture: Boolean) = div {
    col(); gap(if (onPicture) 14.px else 18.px)
    for (line in apps.chunked(COLUMNS)) div {
        row()
        for (app in line) div { flex1(); minW(0.px); row(); justifyCenter(); appButton(phone, app, named = true) }
        repeat(COLUMNS - line.size) { div { flex1() } }
    }
}

private fun ParentElement.appButton(phone: PhoneModel, app: App, named: Boolean) = div {
    id("app-${app.name}"); role(Role.Button); label(app.name)
    col(); itemsCenter(); gap(6.px); w(76.px); minW(0.px); active { opacity(0.6f) }
    picture(phone.shell.system, app.icon, PictureKind.Kept, app.name, 54f)
    if (named) text(app.name) { size(12.px); textCenter(); ellipsis(); maxW(76.px) }
    onClick { phone.open(app) }
}

/** All the apps by their names, with a field to look for one. */
private class DrawerView(private val phone: PhoneModel) : View() {
    private var closing: Boolean? = null

    override fun render(): Element = div {
        val palette = theme.palette
        id("drawer"); sizeFull(); col(); bg(palette.window); pt((PHONE_BAR + 8).px)
        onBack { phone.leaveDrawer() }
        onKey("escape") { phone.leaveDrawer() }
        val height = windowSize().height
        // The list scrolls as long as it can; a finger that goes on down at its top comes here.
        onDrag { drag ->
            when (drag.phase) {
                GesturePhase.Start -> closing = null
                GesturePhase.Move -> {
                    val pulls = closing ?: (drag.movedY > abs(drag.movedX)).also { closing = it }
                    if (pulls) phone.drawer.hold(1f - drag.movedY / height)
                }
                GesturePhase.End -> if (closing == true) {
                    if (drag.cancelled) phone.drawer.cancel() else phone.drawer.letGo(-drag.velocityY / height)
                    if (!phone.drawer.open) phone.query = ""
                }
            }
        }
        val found = phone.shell.search(phone.query).let { all -> if (phone.query.isBlank()) all.sortedBy { it.name.lowercase() } else all }
        div {
            px(16.px); pb(12.px); flexNone()
            textField(phone.query, placeholder = "Search apps", style = {
                id("drawer-search"); wFull(); h(44.px); label("Search apps"); onSubmit { found.firstOrNull()?.let(phone::open) }
            }) { phone.query = it }
        }
        div {
            id("drawer-list"); col(); flex1(); minH(0.px); overflowYScroll(); px(16.px); pt(6.px); pb((PHONE_STRIP + 16).px)
            if (found.isEmpty()) nothing(ShellIcons.Search, if (phone.query.isBlank()) "No apps yet" else "No app is called that")
            else grid(phone, found, onPicture = false)
        }
    }
}

/**
 * The strip at the foot of the screen. A finger that swipes up from it takes the home screen with
 * it over the app in front; on the home screen it brings the list of apps.
 */
class PhoneStripView(private val phone: PhoneModel, private val look: Themes) : View() {
    /** What the finger pulls: decided as it starts, since the home screen is there from then on. */
    private var pulled: Pull? = null

    /** Waits for the finger to rest, which brings the apps that run. Once they are there it does nothing more: [switched]. */
    private var resting: Job? = null
    private var restedAt = 0f
    private var switched = false

    /** How far a finger goes for the whole way. The strip's own surface is too low to tell. */
    var reach = 800f

    override fun render(): Element = themed(look) {
        id("phone-strip"); role(Role.Button); label("Home")
        sizeFull(); row(); center()
        val home = phone.home
        val palette = theme.palette
        val picture = phone.shell.wallpaper != null
        animate(home.target, PULL_SPRING, home.held, home.speed) { t -> bg(palette.window.withAlpha((1f - t).coerceIn(0f, 1f))) }
        onAccessibilityAction(AccessibilityAction.Default) { phone.goHome() }
        onDrag(DragAxis.Vertical) { drag ->
            if (phone.locked) return@onDrag
            if (drag.phase == GesturePhase.Start) {
                pulled = when {
                    phone.shade.showing || phone.drawer.open -> null
                    home.open -> phone.drawer.takeUnless { phone.overview.open || phone.splash.open }
                    else -> home.also { phone.pullHome() }
                }
                switched = false
                restedAt = 0f
            }
            if (drag.phase == GesturePhase.End) resting?.cancel()
            if (switched) return@onDrag
            val pull = pulled
            if (pull == null) {
                // Over the panel or the list of apps, a swipe goes back to the home screen at once.
                if (drag.phase == GesturePhase.End && !drag.cancelled && drag.movedY < -HOME_SWIPE) phone.goHome()
                return@onDrag
            }
            if (drag.cancelled) pull.cancel() else pull.hold(-drag.movedY / reach)
            if (drag.phase == GesturePhase.End && !drag.cancelled) pull.letGo(-drag.velocityY / reach)
            if (drag.phase == GesturePhase.Move && abs(drag.movedY - restedAt) > REST_WAY) {
                restedAt = drag.movedY
                resting?.cancel()
                // Not where the list of apps is nearly there: a finger that stops then wants that.
                val share = -drag.movedY / reach
                if (phone.tellsWindows && share > REST_FROM && (pull === home || share < REST_TO)) resting = launch {
                    delay(REST_MILLIS)
                    switched = true
                    phone.showOverview()
                }
            }
        }
        div { w(120.px); h(4.px); roundedFull(); bg((if (picture && home.open) Color.White else palette.text).withAlpha(0.7f)) }
    }

    private companion object {
        const val HOME_SWIPE = 24f

        /** A finger that moves less than this in [REST_MILLIS] rests. */
        const val REST_WAY = 6f
        const val REST_MILLIS = 260L

        /** How far up it has to be for that, in parts of the screen, and at most over the home screen. */
        const val REST_FROM = 0.08f
        const val REST_TO = 0.5f
    }
}
