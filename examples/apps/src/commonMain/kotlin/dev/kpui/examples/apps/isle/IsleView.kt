package dev.kpui.examples.apps.isle

import dev.kpui.*
import dev.kpui.examples.apps.noMatchWords
import dev.kpui.examples.apps.AppIcons
import dev.kpui.examples.apps.drop
import dev.kpui.examples.apps.sheetCorners
import dev.kpui.examples.apps.launcher.LauncherApp
import dev.kpui.examples.apps.launcher.clockText
import kotlin.math.abs
import kotlin.math.roundToInt

/** Outlines for this launcher only; the rest are [AppIcons]. */
internal object IsleIcons {
    const val Island = "M3 19c3-3.500 15-3.500 18 0M12 16.500C11.500 12 12 9 13.500 6.500M13.500 6.500C11 4.500 8 5 6.500 7.500M13.500 6.500C16 4 19.500 5 20.500 8M13.500 6.500c-2.500.500-4 2.500-4 5M13.500 6.500c2.500.500 4 2.500 4 5"
    const val Studio = "M4 7h8M18 7h2M4 17h2M12 17h8M15 4.500a2.500 2.500 0 1 1 0 5 2.500 2.500 0 0 1 0-5zM9 14.500a2.500 2.500 0 1 1 0 5 2.500 2.500 0 0 1 0-5z"
    const val Star = "M12 3l2.300 6.700L21 12l-6.700 2.300L12 21l-2.300-6.700L3 12l6.700-2.300zM19 3.500v3M17.500 5h3"
    const val Whole = "M4 9V4h5M20 9V4h-5M4 15v5h5M20 15v5h-5"
    const val Sun = "M12 8a4 4 0 1 1 0 8 4 4 0 0 1 0-8zM12 2.500v2M12 19.500v2M2.500 12h2M19.500 12h2M5.300 5.300l1.400 1.400M17.300 17.300l1.400 1.400M5.300 18.700l1.400-1.400M17.300 6.700l1.400-1.400"
    const val Moon = "M20 14.500A8.500 8.500 0 1 1 9.500 4a7 7 0 0 0 10.500 10.500z"
    const val Cloud = "M7 18.500a4 4 0 0 1 0-8 5.500 5.500 0 0 1 10.500 1 3.500 3.500 0 0 1 0 7z"
    const val Rain = "M7 14a4 4 0 0 1 0-8 5.500 5.500 0 0 1 10.500 1 3.500 3.500 0 0 1 0 7zM8 17.500l-1 3M12.500 17.500l-1 3M17 17.500l-1 3"
    const val Snow = "M12 3v18M4.200 7.500l15.600 9M19.800 7.500l-15.600 9M9.500 4.500L12 7l2.500-2.500M9.500 19.500L12 17l2.500 2.500"
    const val Storm = "M7 14a4 4 0 0 1 0-8 5.500 5.500 0 0 1 10.500 1 3.500 3.500 0 0 1 0 7M13 11l-3 4.500h4l-3 5"

    fun of(weather: IsleWeather): String = when (weather) {
        IsleWeather.Clear -> Sun
        IsleWeather.Clouds -> Cloud
        IsleWeather.Rain -> Rain
        IsleWeather.Snow -> Snow
        IsleWeather.Storm -> Storm
    }
}

/**
 * A home screen that shows what kpui can do: one island in 3D, looked at from four sides.
 * *Island* is the clock and the dock over the view, *Apps* the ring of apps from near, *Sky* the
 * apps as stars above it, *Studio* the components that change the island while one watches.
 */
class IsleView(
    val model: IsleModel,
    /** Whether a mouse's wheel comes closer to the island: on the desktop. */
    wheel: Boolean = false,
) : View() {
    private val stage = IsleStage()
    private val world = IsleWorldView(model, stage, wheel)
    private val sky = IsleSkyView(model, stage)
    private val studio = IsleStudio(model, stage)
    private val tour = IsleTour(model)

    init {
        model.startClock()
    }

    override fun render(): Element = themed(model.themes) {
        id("isle"); sizeFull(); relative(); overflowHidden()
        // The sky lies behind the status bar, and is never pale up there. The stage says its
        // colour with each frame: the scene alone does not tell what is under a 3D picture.
        reportContentBehindBars(dark = true, color = stage.skyBehindBar ?: IsleSky.at(model.minute.toFloat(), 0f).top)
        textColor(theme.palette.text)
        textSize(theme.metrics.fontSize)
        // Back leaves a search in the sky first, and the sky after it.
        val skySearch = model.search && model.page == IslePage.Sky
        if (model.page != IslePage.Island) onBack { if (skySearch) model.closeSearch() else model.goHome() }
        onKey("escape") { if (skySearch) model.closeSearch() else model.goHome() }
        val wide = windowSizeClass() != SizeClass.Compact
        world.panel = if (wide && model.page == IslePage.Studio) STUDIO_WIDE + SystemAppearance.safeArea.right else 0f

        child(world)
        child(sky)
        page(IslePage.Island) { home() }
        page(IslePage.Apps) { apps() }
        page(IslePage.Sky) { skyHead() }
        studioPanel(wide)
        bar()
        notice()

        menus()
        search()
        dialogs()
        child(tour)
    }

    /** One page's things over the island: they come up a little as they appear. */
    private fun Div.page(which: IslePage, content: Div.() -> Unit) = div {
        id("page-${which.name.lowercase()}")
        val shown = model.page == which
        val safe = SystemAppearance.safeArea
        absolute(); left(0.px); right(0.px); top(0.px); bottom((BAR + safe.bottom).px)
        pt(safe.top.px); pl(safe.left.px); pr(safe.right.px); col()
        val still = SystemAppearance.motion != MotionPreference.Full
        animate(if (shown) 1f else 0f, if (still) 0 else 260, Easing.EaseOut) { t ->
            if (t <= 0.01f) hidden() else opacity(t)
            translate(0.px, (14f * (1f - t)).px)
        }
        content()
    }

    // --- Island -----------------------------------------------------------------------------

    private fun Div.home() {
        val shade = TextShadow(rgb(0x0B1A2C).withAlpha(0.45f), 0f, 2f, 14f)
        val short = windowSize().height < 520f
        div {
            col(); itemsCenter(); pt(if (short) 8.px else 34.px); textColor(Color.White)
            div {
                id("clock"); role(Role.Button); label("Clock, ${model.time}"); px(16.px); rounded(20.px)
                active { opacity(0.7f) }
                reached()
                onClick { model.showClock() }
                clockText(model.time, if (short) 56f else 92f) {
                    lineHeight(1.05f)
                    textShadow(shade.color, shade.blur.px, offsetY = shade.offsetY.px)
                }
            }
            div {
                id("date"); role(Role.Button); px(16.px); py(4.px); rounded(12.px)
                active { opacity(0.7f) }
                reached()
                onClick { model.showCalendar() }
                text(model.date) { size(17.px); textShadow(shade.color, shade.blur.px, offsetY = shade.offsetY.px) }
            }
            div {
                id("summary"); mt(10.px); row(); itemsCenter(); gap(8.px); h(36.px); px(14.px)
                drop(rgb(0x0B1A2C).withAlpha(0.42f), 16f)
                hover { bg(rgb(0x0B1A2C).withAlpha(0.56f)) }
                active { opacity(0.8f) }
                role(Role.Button); reached()
                onClick { model.show(IslePage.Studio) }
                icon(if (model.night && model.weather == IsleWeather.Clear) IsleIcons.Moon else IsleIcons.of(model.weather)) { size(16.px); stroke(1.8f); color(Color.White) }
                text(model.summary) { size(13.px) }
            }
        }
        spacer()
        dock()
    }

    private fun Div.dock() = div {
        id("dock"); selfCenter(); row(); itemsCenter(); gap(14.px); mb(14.px); px(14.px); h(80.px)
        drop(theme.palette.surface.withAlpha(0.88f), 28f)
        shadow(Color.Black.withAlpha(0.22f), 24.px, offsetY = 8.px)
        for (app in model.dock) {
            div {
                id("dock-${app.id}"); role(Role.Button); label(app.label); rounded(16.px)
                hover { translate(0.px, (-3).px) }
                active { opacity(0.7f) }
                // White would be lost on the dock.
                reached(theme.palette.accent)
                onClick { event -> model.launch(app, event.bounds) }
                onLongPress { event -> performHaptic(Haptic.LongPress); model.openMenu(event.position, app) }
                onContextMenu { event -> model.openMenu(event.position, app) }
                isleIcon(app, 50.px)
            }
        }
        if (model.dock.isEmpty()) caption("Hold an app to put it here") { px(12.px) }
    }

    /**
     * The Tab key stops here, and Enter or Space press it: an island in a browser or on a desk
     * has a keyboard before it. The ring shows only for the keyboard, in [ink], white over the
     * sky, and as a shadow, which moves nothing.
     */
    private fun Div.reached(ink: Color = Color.White.withAlpha(0.9f)) {
        focusable()
        focusVisible { shadow(ink, blur = 0.px, spread = 2.px) }
    }

    // --- Apps -------------------------------------------------------------------------------

    private fun Div.apps() {
        val app = model.frontApp
        div {
            row(); itemsCenter(); px(20.px); pt(14.px); textColor(Color.White)
            div {
                flex1(); col()
                text("Apps") { size(30.px); weight(FontWeight.Light); textShadow(SHADE, 12.px, offsetY = 1.px) }
                text("${model.apps.size} on the ring") { size(13.px); textShadow(SHADE, 8.px, offsetY = 1.px) }
            }
            iconButton(AppIcons.Search, "Search apps") {
                id("open-search"); size(48.px); drop(rgb(0x0B1A2C).withAlpha(0.42f), 18f); textColor(Color.White)
                onClick { model.openSearch() }
            }
        }
        spacer()
        if (app != null) div {
            id("front-card"); selfCenter(); wFull(); maxW(460.px); px(16.px); pb(14.px)
            div {
                col(); gap(14.px); p(16.px); drop(theme.palette.surface.withAlpha(0.94f), 26f)
                shadow(Color.Black.withAlpha(0.22f), 24.px, offsetY = 8.px)
                div {
                    row(); itemsCenter(); gap(14.px)
                    isleIcon(app, 48.px)
                    div {
                        flex1(); minW(0.px); col()
                        text(app.label) { size(22.px); weight(FontWeight.Normal); ellipsis() }
                        caption(if (model.inDock(app)) "In the dock" else "App ${model.front + 1} of ${model.apps.size}")
                    }
                    iconButton(AppIcons.MoreVertical, "More about ${app.label}", filled = true) {
                        id("front-more"); size(44.px)
                        onClick { event -> model.openMenu(Point(event.bounds.x, event.bounds.bottom), app) }
                    }
                    button("Open", ButtonVariant.Primary) {
                        id("front-open"); h(44.px); px(20.px); drop(16f)
                        onClick { model.launch(app, stage.boundsOf(model.front)) }
                    }
                }
                div {
                    row(); itemsCenter(); gap(12.px)
                    text(app.label.take(1).uppercase()) { w(18.px); size(15.px); color(theme.palette.accent); weight(FontWeight.SemiBold) }
                    slider(
                        model.front.toFloat(), 0f..(model.apps.size - 1).coerceAtLeast(1).toFloat(), step = 1f, thumbSize = 22.px,
                        style = { id("letters"); label("App on the ring"); flex1(); h(40.px) },
                    ) { value ->
                        val index = value.roundToInt()
                        if (index != model.front) performHaptic(Haptic.Tick)
                        model.bringToFront(index)
                    }
                }
            }
        }
    }

    // --- Sky --------------------------------------------------------------------------------

    private fun Div.skyHead() {
        val groups = model.groups
        val group = groups.getOrNull(model.constellation)
        if (model.search) { skySearch(); return }
        div {
            row(); itemsCenter(); gap(8.px); px(20.px); pt(14.px); textColor(Color.White)
            div {
                flex1(); minW(0.px); col()
                text(if (model.wholeSky) "The whole sky" else group?.name ?: "No apps") { size(30.px); weight(FontWeight.Light); ellipsis() }
                text(if (model.wholeSky) "${model.apps.size} apps" else "${group?.apps?.size ?: 0} apps · ${model.constellation + 1} of ${groups.size}") { size(13.px) }
            }
            iconButton(AppIcons.Search, "Search the sky") {
                id("sky-search"); size(48.px); drop(Color.White.withAlpha(0.12f), 18f); textColor(Color.White)
                onClick { model.openSearch() }
            }
            iconButton(IsleIcons.Whole, if (model.wholeSky) "Closer" else "The whole sky") {
                id("whole-sky"); size(48.px); drop(Color.White.withAlpha(0.12f), 18f); textColor(Color.White)
                onClick { model.wholeSky = !model.wholeSky }
            }
        }
    }

    /** The search in the sky: only a field, for what it finds are the stars themselves. */
    private fun Div.skySearch() = div {
        id("sky-search-head"); col(); gap(6.px); px(16.px); pt(12.px); textColor(Color.White)
        animate(1f, 160, Easing.EaseOut, from = 0f) { t -> opacity(t); translate(0.px, (-8f * (1f - t)).px) }
        val found = if (model.query.isBlank()) emptyList() else model.found
        div {
            row(); itemsCenter(); gap(8.px)
            searchField(
                model.query, "Search ${model.apps.size} apps", onSubmit = model::openFound,
                field = { id("sky-search-field"); includeComposition(); autoFocus() }, style = { flex1(); h(48.px) },
            ) { model.query = it }
            iconButton(AppIcons.Close, "Close the search") {
                id("sky-search-close"); size(48.px); drop(Color.White.withAlpha(0.12f), 18f); textColor(Color.White)
                onClick { model.closeSearch() }
            }
        }
        text(
            when {
                model.query.isBlank() -> "What you type flies to the middle"
                found.isEmpty() -> noMatchWords("app")
                found.size == 1 -> "Enter opens ${found[0].label}"
                else -> "${found.size} apps · Enter opens ${found[0].label}"
            },
        ) { px(6.px); size(13.px); color(Color.White.withAlpha(0.8f)); ellipsis() }
    }

    // --- The bar, notices, menus -------------------------------------------------------------

    private fun Div.studioPanel(wide: Boolean) = div {
        id("studio-panel")
        val shown = model.page == IslePage.Studio
        val safe = SystemAppearance.safeArea
        val size = windowSize()
        absolute(); right(0.px); bottom((BAR + safe.bottom).px); col()
        bg(theme.palette.window)
        shadow(Color.Black.withAlpha(0.25f), 30.px)
        if (wide) {
            // Its colour goes on behind the buttons at the side of a phone held sideways.
            w((STUDIO_WIDE + safe.right).px); top(0.px); pt(safe.top.px); pr(safe.right.px)
        } else {
            left(0.px); h((size.height * 0.56f - BAR - safe.bottom).px); sheetCorners(); overflowHidden()
        }
        val still = SystemAppearance.motion != MotionPreference.Full
        animate(if (shown) 1f else 0f, if (still) 0 else 320, Easing.EaseOut) { t ->
            if (t <= 0.005f) hidden()
            if (wide) translate(((STUDIO_WIDE + safe.right) * (1f - t)).px, 0.px) else translate(0.px, (size.height * 0.56f * (1f - t)).px)
        }
        child(studio)
        // What scrolls out is cut by the panel's edge in the middle of a chip or a slider's
        // thumb: it goes pale into the panel there instead, which also says that there is more.
        val ground = theme.palette.window
        div { absolute(); left(0.px); right(0.px); top((if (wide) safe.top else 0f).px); h(STUDIO_FADE.px); bg(linearGradient(90f, ground, ground.withAlpha(0f))) }
        div { absolute(); left(0.px); right(0.px); bottom(0.px); h((STUDIO_FADE * 1.5f).px); bg(linearGradient(90f, ground.withAlpha(0f), ground)) }
    }

    private fun Div.bar() = navigationBar({
        val safe = SystemAppearance.safeArea
        absolute(); left(0.px); right(0.px); bottom(0.px); h((BAR + safe.bottom).px); pb((4f + safe.bottom).px)
        bg(theme.palette.surface); justifyCenter()
    }) {
        navigationItem("Island", IsleIcons.Island, model.page == IslePage.Island, style = { id("go-island"); maxW(160.px) }) { model.show(IslePage.Island) }
        navigationItem("Apps", AppIcons.Keypad, model.page == IslePage.Apps, filled = true, style = { id("go-apps"); maxW(160.px) }) {
            model.show(IslePage.Apps, stage.front)
        }
        navigationItem("Sky", IsleIcons.Star, model.page == IslePage.Sky, style = { id("go-sky"); maxW(160.px) }) { model.show(IslePage.Sky) }
        navigationItem("Studio", IsleIcons.Studio, model.page == IslePage.Studio, style = { id("go-studio"); maxW(160.px) }) { model.show(IslePage.Studio) }
    }

    private fun Div.notice() {
        val notice = model.notice ?: return
        // Above what the page has at its foot.
        val above = when (model.page) { IslePage.Island -> 108f; IslePage.Apps -> 168f; IslePage.Sky, IslePage.Studio -> 14f }
        // Over the tabs, which keep clear of what floats; it comes and goes with the theme's motion.
        floating {
            id("notice"); left(16.px); right(16.px); bottom(above.px); row(); justifyCenter()
            snackbar(
                notice.text, action = if (notice.undo != null) "Undo" else null, onAction = model::undoNotice, floating = false,
                style = { id("notice-bar"); maxW(440.px); wFull() },
            )
        }.motion(theme.motion.floating)
    }

    private fun Div.menus() {
        val app = model.menuApp
        contextMenu(model.menuAt, model::closeMenu, style = { minW(210.px) }) {
            if (app != null) {
                section(app.label)
                item("Open") { model.launch(app, null) }
                val shortcuts = model.shortcuts(app)
                if (shortcuts.isNotEmpty()) submenu("Shortcuts") {
                    for (shortcut in shortcuts) {
                        val image = shortcut.icon
                        item(shortcut.label, icon = if (image == null) null else ({ img(image) { size(24.px) } })) { model.startShortcut(app, shortcut) }
                    }
                }
                separator()
                item(if (model.inDock(app)) "Take out of the dock" else "Add to the dock") { model.toggleDock(app) }
                item("App info") { model.showDetails(app) }
            } else {
                section("The island")
                submenu("Weather") { for (w in IsleWeather.entries) item(w.name) { model.weather = w } }
                submenu("Season") { for (s in IsleSeason.entries) item(s.name) { model.season = s } }
                item(if (model.playing) "Stop the day" else "Play a whole day") { model.playDay() }
                item(if (model.labels) "Hide the names" else "Name what is drawn") { model.labels = !model.labels }
                separator()
                item("Turn back to the front") { stage.resetView() }
                item("What is this?") { model.openTour() }
            }
        }
    }

    // In the sky the stars are the list: the sheet is for the island and the ring.
    private fun Div.search() = sheet(model.search && model.page != IslePage.Sky, model::closeSearch, style = { id("search") }) {
        val found = model.found
        col(); gap(8.px)
        searchField(
            model.query, "Search ${model.apps.size} apps",
            onSubmit = model::openFound,
            field = { includeComposition() }, style = { id("search-field"); h(48.px) },
        ) { model.query = it }
        if (found.isEmpty()) {
            div { h(120.px); col(); center(); caption(noMatchWords("app")) }
        } else {
            val height = (windowSize().height * 0.5f).coerceAtMost(found.size * ROW)
            uniformList(found.size, ROW.px, block = { id("search-list"); h(height.px) }) { index -> row(found[index]) }
        }
    }

    private fun Div.row(app: LauncherApp) {
        id("found-${app.id}"); role(Role.Button); label(app.label)
        row(); itemsCenter(); gap(14.px); px(8.px); rounded(14.px)
        hover { bg(theme.palette.surfaceHover) }
        active { bg(theme.palette.surfaceHover) }
        focusable()
        focusVisible { shadow(theme.palette.focusRing, blur = 0.px, spread = 2.px) }
        onClick { event -> model.closeSearch(); model.launch(app, event.bounds) }
        isleIcon(app, 38.px)
        text(app.label) { flex1(); size(16.px); ellipsis() }
        iconButton(IsleIcons.Island, "Show ${app.label} on the ring") {
            id("show-${app.id}"); size(44.px)
            onClick {
                model.closeSearch()
                model.show(IslePage.Apps, model.apps.indexOf(app))
                model.bringToFront(model.apps.indexOf(app))
            }
        }
    }

    // --- Dialogs ----------------------------------------------------------------------------

    private fun Div.dialogs() {
        dialog(model.timeOpen, model::closeTime, "Time on the island") {
            col(); gap(16.px); itemsCenter()
            val dial = (windowSize().width - 120f).coerceIn(200f, 280f)
            timePicker(model.minute / 60, model.minute % 60, model.timePart, { model.timePart = it }, dialSize = dial.px) { h, m ->
                model.minute = h * 60 + m
            }
            div {
                row(); wFull(); justifyEnd(); gap(8.px)
                button("Use the real time", ButtonVariant.Ghost) { id("time-now"); onClick { model.followClock = true; model.closeTime() } }
                button("Done", ButtonVariant.Primary) { id("time-done"); onClick { model.closeTime() } }
            }
        }
        dialog(model.dateOpen, model::closeDate, "A day of the year") {
            col(); gap(12.px)
            datePicker(model.day, model.month, { model.month = it }, today = model.today) { model.chooseDay(it) }
            div {
                row(); itemsCenter(); gap(8.px)
                caption("The island is in ${model.season.name.lowercase()}")
                spacer()
                button("Done", ButtonVariant.Primary) { id("date-done"); onClick { model.closeDate() } }
            }
        }
        val putBack = if (!model.resetOpen) null else Confirmation(
            "Put everything back?", "The hour, the weather, the colours and the dock go back to how they were at first.", "Put back",
        ) {
            model.reset()
            stage.resetView()
        }
        confirmDialog(putBack, onClose = { model.resetOpen = false }) { maxW(340.px) }
    }

    internal companion object {
        const val BAR = 64f
        const val STUDIO_WIDE = 392f
        /** How far the Studio's content goes pale at the panel's upper edge; half as much again at the lower one. */
        private const val STUDIO_FADE = 16f
        private const val ROW = 56f
        private val SHADE = rgb(0x0B1A2C).withAlpha(0.45f)
    }
}

/** The island itself, and the fingers on it. A view of its own: it alone is drawn in every frame. */
internal class IsleWorldView(
    private val model: IsleModel,
    private val stage: IsleStage,
    private val wheel: Boolean,
) : View() {
    /** What the Studio covers at the right. */
    var panel by state(0f)

    // Whether a press is under way that nothing has taken over.
    private var down = false

    override fun render(): Element = div {
        id("world"); absolute(); left(0.px); right(0.px); top(0.px); bottom(0.px)
        role(Role.Image); label("An island with a lighthouse, and the apps on a ring about it")
        val motion = SystemAppearance.motion
        val world = IsleWorld(
            page = model.page, front = model.front, apps = model.apps, pixels = model.pixels,
            minute = model.minute.toFloat(), playing = model.playing, weather = model.weather, season = model.season,
            wind = model.wind, haze = model.haze, shadow = model.shadow, softness = model.softness,
            lighthouse = model.lighthouse, campfire = model.campfire, ringTurns = model.ringTurns,
            moves = model.moves && motion == MotionPreference.Full, glides = motion == MotionPreference.Full,
            labels = model.labels, panel = panel,
        )
        canvas({ sizeFull() }) { stage.draw(this, world) }

        onMouseDown { event ->
            if (event.button != MouseButton.Left) { event.propagate(); return@onMouseDown }
            down = true
            stage.hold()
            val index = stage.appAt(event.localPosition.x, event.localPosition.y)
            stage.pressed = model.apps.getOrNull(index)?.id
            notify()
        }
        onDrag { drag ->
            // Not after a long press, which opened a menu.
            if (!down) return@onDrag
            when (drag.phase) {
                GesturePhase.Start -> {
                    stage.pressed = null
                    notify()
                }
                GesturePhase.Move -> {
                    stage.drag(drag.deltaX, drag.deltaY)
                    if (model.page == IslePage.Apps && stage.front != model.front) {
                        performHaptic(Haptic.Tick)
                        model.bringToFront(stage.front)
                    }
                    notify()
                }
                GesturePhase.End -> letGo(drag)
            }
        }
        onMouseUp { event ->
            if (!down) return@onMouseUp
            finish()
            settle()
            if (event.button == MouseButton.Left) tap(event.localPosition)
        }
        onPressCancel { if (down) { finish(); settle() } }
        onLongPress { event ->
            finish(); settle()
            performHaptic(Haptic.LongPress)
            menu(event)
        }
        onContextMenu { event -> menu(event) }
        onDoubleTap { stage.resetView(); notify() }
        onPinch { event ->
            if (down) { finish(); settle() }
            stage.zoomBy(event.scale)
            notify()
        }
        // Only for a mouse: with a scroll handler on it, a finger's drag would arrive as scrolling.
        if (wheel) onScrollWheel { event ->
            stage.zoomBy(if (event.deltaY < 0f) 1.08f else 1f / 1.08f)
            notify()
        }
    }

    private fun finish() {
        down = false
        stage.pressed = null
        notify()
    }

    /** The finger that turned the island or the ring lifted: it glides on, or one looks up. */
    private fun letGo(drag: DragEvent) {
        finish()
        if (drag.cancelled) return settle()
        // Flicked up: one looks up.
        val speed = if (drag.velocityY != 0f) drag.velocityY else stage.downSpeed
        if (model.page == IslePage.Island && -drag.movedY > 70f && -drag.movedY > 1.6f * abs(drag.movedX) && speed < -450f) {
            stage.release(0f)
            stage.lookUp()
            model.show(IslePage.Sky)
            return
        }
        val front = stage.release(drag.velocityX)
        if (model.page == IslePage.Apps) model.bringToFront(front)
    }

    /** The ring goes to the app that is nearest, without a flick. */
    private fun settle() {
        val front = stage.release(0f)
        if (model.page == IslePage.Apps) model.bringToFront(front)
    }

    private fun menu(event: MouseEvent) {
        val p = event.localPosition
        model.openMenu(event.position, model.apps.getOrNull(stage.appAt(p.x, p.y)))
    }

    private fun tap(p: Point) {
        val index = stage.appAt(p.x, p.y)
        val app = model.apps.getOrNull(index)
        when {
            app == null -> stage.landmarkAt(p.x, p.y)?.let { mark ->
                performHaptic(Haptic.Tick)
                model.touch(mark)
            }
            // On the ring from near, the ones at the side come to the front first.
            model.page == IslePage.Apps && index != model.front -> model.bringToFront(index)
            else -> model.launch(app, stage.boundsOf(index))
        }
    }

    private companion object {
    }
}
