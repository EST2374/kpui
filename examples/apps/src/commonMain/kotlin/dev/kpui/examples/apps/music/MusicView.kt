package dev.kpui.examples.apps.music

import dev.kpui.*
import dev.kpui.examples.apps.fadingRow
import dev.kpui.examples.apps.AppThemes
import dev.kpui.examples.apps.FeedbackButton
import dev.kpui.examples.apps.AppIcons
import dev.kpui.examples.apps.cover
import dev.kpui.examples.apps.formatDuration
import kotlin.math.roundToInt

/** The accent of the player: a bright green that reads on near-black. */
private val musicAccent = rgb(0x1FC45A)

/** The colours of the player, for light and dark. The rest comes from [theme]. */
private class MusicColors(
    val window: Color,
    val panel: Color,
    val tile: Color,
    val tileHover: Color,
    val rowHover: Color,
    val bar: Color,
) {
    companion object {
        val Dark = MusicColors(
            window = rgb(0x000000), panel = rgb(0x121212), tile = rgb(0x1F1F1F), tileHover = rgb(0x2A2A2A),
            rowHover = rgb(0x262626), bar = rgb(0x000000),
        )
        val Light = MusicColors(
            window = rgb(0xE9EAEC), panel = rgb(0xFFFFFF), tile = rgb(0xF1F2F4), tileHover = rgb(0xE4E6E9),
            rowHover = rgb(0xF0F1F3), bar = rgb(0xFFFFFF),
        )
    }
}

/**
 * The player's light and dark theme: its green and thin slider tracks. It starts dark, like the
 * apps it is modelled on. The bright green has black on it in the dark (9.1:1); on a light page
 * it would be 2.3:1 as text, so the light theme takes a deeper green with white (4.8:1).
 */
fun musicThemes(mode: ThemeMode = ThemeMode.Dark): Themes {
    fun brand(base: Theme, accent: Color, onAccent: Color): Theme = base.withAccent(accent, onAccent).styled {
        rule("slider.track") { h(4.px) }
    }
    return AppThemes(
        light = brand(Theme.light(), rgb(0x14833C), Color.White),
        dark = brand(Theme.dark(), musicAccent, Color.Black),
        mode = mode,
    )
}

/**
 * A music player in the style of the well-known streaming apps: a library on the left, pages
 * of covers and track lists in the middle and the player along the bottom.
 *
 * In a compact window (a phone held upright) the library moves into a tab bar and the player
 * shrinks to a mini player above it.
 */
class MusicView(
    val model: MusicModel = MusicModel(),
    /** The app's look, which it brings into whatever window shows it. */
    val themes: Themes = musicThemes(),
) : View() {
    // Wishes and bugs, as an issue of the project (Feedback.kt).
    private val feedbackWide = FeedbackButton("Music")

    // Wishes and bugs, as an issue of the project (Feedback.kt).
    private val feedback = FeedbackButton("Music")

    /** A phone's layout; asked in `render`, so the view renders again when the window crosses a breakpoint. */
    private val compact: Boolean get() = windowSizeClass() == SizeClass.Compact


    /** How far a page with a coloured head reaches up behind the phone's status bar. */
    private val underStatusBar: Float
        get() = if (compact && (model.page == Page.Home || model.page is Page.OfPlaylist)) SystemAppearance.safeArea.top else 0f

    companion object {
        /** The key context of the whole player, where [musicKeymap]'s bindings apply. */
        const val KEY_CONTEXT = "MusicPlayer"
    }

    override fun render(): Element = surface(themes) {
        val colors = if (theme.isDark) MusicColors.Dark else MusicColors.Light
        col()
        bg(colors.window)
        // Back (the gesture, the mouse's side button) returns to the page before.
        if (model.canGoBack) onBack { model.back() }
        // Keys reach these through musicKeymap, without focus too: they then go to the root.
        keyContext(KEY_CONTEXT)
        onAction<TogglePlayback> { model.togglePlay() }
        onAction<NextTrack> { model.next() }
        onAction<PreviousTrack> { model.previous() }
        if (compact) {
            // The coloured head of a page starts at the screen's edge, behind the status bar, and
            // scrolls away with it; the pages pad their content by [underStatusBar].
            div {
                id("music-page"); flex1(); col(); overflowYScroll(); fadeFoot(); bg(colors.panel); mt((-underStatusBar).px)
                page(colors)
            }
            if (underStatusBar > 0f) {
                // Keeps the bar's signs legible over what scrolls by.
                div {
                    absolute(); left(0.px); right(0.px); top(0.px); h(underStatusBar.px)
                    bg(linearGradient(90f, colors.panel.withAlpha(0.6f), colors.panel.withAlpha(0f)))
                }
            }
            miniPlayer(colors)
            tabBar(colors)
        } else {
            div {
                row(); flex1(); gap(8.px); p(8.px); minW(0.px)
                sidebar(colors)
                div {
                    flex1(); col(); rounded(8.px); overflowHidden(); bg(colors.panel); minW(0.px)
                    div {
                        flex1(); col(); overflowYScroll()
                        page(colors)
                    }
                }
            }
            playerBar(colors)
        }
    }

    // -----------------------------------------------------------------------------------------
    // Navigation
    // -----------------------------------------------------------------------------------------

    private fun ParentElement.sidebar(colors: MusicColors) = div {
        col(); gap(8.px); w(300.px); flexNone()
        div {
            col(); p(8.px); rounded(8.px); bg(colors.panel)
            navItem(AppIcons.Home, "Home", model.page == Page.Home) { model.open(Page.Home) }
            navItem(AppIcons.Search, "Search", model.page == Page.Search) { model.open(Page.Search) }
        }
        div {
            col(); flex1(); rounded(8.px); bg(colors.panel); minW(0.px)
            div {
                row(); itemsCenter(); gap(12.px); p(16.px, 16.px); flexNone()
                icon(AppIcons.Library) { size(22.px); stroke(2f); color(theme.palette.textMuted) }
                text("Your Library") { flex1(); weight(FontWeight.Bold); color(theme.palette.textMuted) }
                child(feedbackWide)
            }
            div {
                col(); flex1(); overflowYScroll(); p(0.px, 8.px)
                for (list in model.playlists) libraryRow(colors, list)
            }
        }
    }

    private fun ParentElement.navItem(path: String, label: String, active: Boolean, action: () -> Unit) = div {
        row(); itemsCenter(); gap(16.px); h(44.px); p(0.px, 12.px); cursorPointer()
        val color = if (active) theme.palette.text else theme.palette.textMuted
        val hoverColor = theme.palette.text
        onClick { action() }
        textColor(color)
        hover { textColor(hoverColor) }
        icon(path) { size(24.px); stroke(2.2f) }
        text(label) { weight(FontWeight.Bold); size(15.px) }
    }

    private fun ParentElement.libraryRow(colors: MusicColors, list: Playlist) = div {
        id(list.id)
        row(); itemsCenter(); gap(12.px); p(8.px); rounded(6.px); cursorPointer()
        val open = model.page == Page.OfPlaylist(list.id)
        if (open) bg(colors.tileHover) else hover { bg(colors.rowHover) }
        onClick { model.open(Page.OfPlaylist(list.id)) }
        cover(list.name, list.hueA, list.hueB, 48.px)
        div {
            col(); flex1(); minW(0.px); gap(2.px)
            val playingHere = model.queueId == list.id
            text(list.name) {
                ellipsis(); weight(FontWeight.Medium)
                if (playingHere) color(theme.palette.accent)
            }
            caption("Playlist · ${list.owner}") { ellipsis() }
        }
        if (model.queueId == list.id && model.playing) {
            icon(AppIcons.Volume) { size(16.px); stroke(2f); color(theme.palette.accent) }
        }
    }

    private fun ParentElement.tabBar(colors: MusicColors) = navigationBar(style = { bg(colors.bar); borderT(0.px); p(0.px) }) {
        tab(AppIcons.Home, "Home", model.tab == Page.Home) { model.open(Page.Home) }
        tab(AppIcons.Search, "Search", model.tab == Page.Search) { model.open(Page.Search) }
        tab(AppIcons.Library, "Your Library", model.tab == Page.Library) {
            model.open(Page.Library)
        }
    }

    // White for the page that shows rather than the accent colour, and no focus, as before.
    private fun ParentElement.tab(path: String, label: String, active: Boolean, action: () -> Unit) =
        navigationItem(label, path, selected = active, style = {
            rounded(0.px); fontWeight(FontWeight.Normal); focusable(false)
            // No fill behind the page shown, whatever the theme does there: the bar is black glass.
            if (active) bg(Color.Transparent)
            textColor(if (active) theme.palette.text else theme.palette.textMuted)
        }, onSelect = action)

    // -----------------------------------------------------------------------------------------
    // Pages
    // -----------------------------------------------------------------------------------------

    private fun Div.page(colors: MusicColors) {
        when (val page = model.page) {
            Page.Home -> home(colors)
            Page.Search -> searchPage(colors)
            Page.Library -> libraryPage(colors)
            is Page.OfPlaylist -> playlistPage(colors, model.playlist(page.id))
        }
    }

    private fun ParentElement.home(colors: MusicColors) = div {
        col(); gap(28.px); p(if (compact) 16.px else 24.px); pb(32.px)
        if (compact) pt((16f + underStatusBar).px)
        bg(linearGradient(90f, 0f to hsla(240f, 0.35f, if (theme.isDark) 0.22f else 0.88f), 0.45f to colors.panel))
        text("Good evening") { size(if (compact) 24.px else 30.px); weight(FontWeight.Bold) }
        // Six quick picks, two or three to a row.
        div {
            row(); wrap(); gap(10.px)
            for (list in model.playlists.take(6)) quickPick(colors, list)
        }
        shelf(colors, "Made for you", model.playlists)
        shelf(colors, "Recently played", model.playlists.reversed())
    }

    private fun ParentElement.quickPick(colors: MusicColors, list: Playlist) = div {
        id("quick-${list.id}")
        row(); itemsCenter(); gap(12.px); h(56.px); grow(); basis(if (compact) 150.px else 260.px)
        rounded(6.px); overflowHidden(); cursorPointer()
        bg(colors.tile)
        hover { bg(colors.tileHover) }
        onClick { model.open(Page.OfPlaylist(list.id)) }
        cover(list.name, list.hueA, list.hueB, 56.px, radius = 0.px)
        if (compact) {
            // Two short lines rather than a name cut hard at the edge.
            pr(8.px)
            text(list.name) { flex1(); maxLines(2); weight(FontWeight.Bold); size(13.px) }
        } else {
            text(list.name) { flex1(); ellipsis(); weight(FontWeight.Bold); size(14.px) }
            // Only the list that plays shows its button: six green discs at once are loud, and
            // there is no hover of a parent yet to show one when the pointer comes.
            if (model.queueId == list.id) playButton(list, 36.px) { mr(10.px) }
        }
    }

    private fun ParentElement.shelf(colors: MusicColors, title: String, lists: List<Playlist>) = div {
        col(); gap(12.px)
        text(title) { size(22.px); weight(FontWeight.Bold) }
        fadingRow(colors.window) {
            gap(if (compact) 12.px else 8.px)
            for (list in lists) card(colors, list)
        }
    }

    private fun ParentElement.card(colors: MusicColors, list: Playlist) = div {
        val side = if (compact) 140.px else 170.px
        col(); gap(8.px); p(if (compact) 0.px else 12.px); rounded(8.px); flexNone(); cursorPointer()
        w(Px(side.value + if (compact) 0f else 24f))
        hover { bg(colors.tile) }
        onClick { model.open(Page.OfPlaylist(list.id)) }
        cover(list.name, list.hueA, list.hueB, side, radius = 6.px)
        text(list.name) { weight(FontWeight.Bold); ellipsis() }
        caption(list.description) { maxLines(2) }
    }

    private fun ParentElement.searchPage(colors: MusicColors) = div {
        col(); gap(20.px); p(if (compact) 16.px else 24.px)
        text("Search") { size(if (compact) 24.px else 30.px); weight(FontWeight.Bold) }
        textField(model.search, placeholder = "What do you want to play?", style = {
            includeComposition(); h(44.px); roundedFull(); px(18.px); maxW(420.px); bg(colors.tile)
        }) { model.search = it }
        val query = model.search.trim()
        if (query.isEmpty()) {
            text("Browse all") { size(20.px); weight(FontWeight.Bold) }
            div {
                row(); wrap(); gap(16.px)
                val genres = listOf("Pop" to 330f, "Jazz" to 210f, "Focus" to 190f, "Workout" to 10f, "Indie" to 120f, "Chill" to 260f, "Rock" to 0f, "Classical" to 40f)
                for ((name, hue) in genres) {
                    div {
                        id("genre-$name")
                        grow(); basis(if (compact) 140.px else 190.px); h(if (compact) 96.px else 120.px)
                        rounded(8.px); p(14.px); overflowHidden(); cursorPointer()
                        role(Role.Button); label(name)
                        onClick { model.search = name }
                        bg(linearGradient(45f, hsla(hue, 0.65f, 0.45f), hsla(hue + 30f, 0.70f, 0.32f)))
                        text(name) { size(20.px); weight(FontWeight.Bold); color(Color.White) }
                    }
                }
            }
        } else {
            val results = model.searchResults
            if (results.isEmpty()) {
                caption("Nothing found for “$query”. Try a shorter word, from a song, an artist or an album.")
            } else {
                div {
                    col()
                    for ((list, track) in results) {
                        trackRow(colors, list, list.tracks.indexOf(track), track, showAlbum = false, numbered = false)
                    }
                }
            }
        }
    }

    private fun ParentElement.libraryPage(colors: MusicColors) = div {
        col(); gap(8.px); p(16.px)
        div {
            row(); itemsCenter(); pb(8.px)
            text("Your Library") { flex1(); size(24.px); weight(FontWeight.Bold) }
            child(feedback)
        }
        for (list in model.playlists) libraryRow(colors, list)
    }

    private fun ParentElement.playlistPage(colors: MusicColors, list: Playlist) = div {
        col()
        val top = hsla(list.hueA, 0.55f, if (theme.isDark) 0.36f else 0.70f)
        div {
            col(); gap(if (compact) 16.px else 0.px)
            p(if (compact) 16.px else 24.px)
            pt(if (compact) (16f + underStatusBar).px else 48.px)
            bg(linearGradient(90f, top, top.mix(colors.panel, 0.55f)))
            if (compact) {
                // The back button lies over the cover's row instead of taking a strip of its own.
                div {
                    relative(); row(); justifyCenter()
                    cover(list.name, list.hueA, list.hueB, 200.px, radius = 6.px).shadowLg()
                    if (model.canGoBack) {
                        div {
                            absolute(); left(0.px); top(0.px)
                            size(32.px); row(); center(); roundedFull(); cursorPointer()
                            role(Role.Button); label("Back")
                            onClick { model.back() }
                            icon(AppIcons.Back) { size(22.px); stroke(2.4f) }
                        }
                    }
                }
                text(list.name) { size(24.px); weight(FontWeight.Bold) }
            } else {
                div {
                    row(); itemsEnd(); gap(24.px)
                    cover(list.name, list.hueA, list.hueB, 220.px, radius = 6.px).shadowLg()
                    div {
                        col(); gap(8.px); flex1(); minW(0.px)
                        text("Playlist") { size(13.px); weight(FontWeight.Medium) }
                        text(list.name) { size(64.px); weight(FontWeight.Bold); ellipsis() }
                        caption(list.description) { size(14.px) }
                        text("${list.owner} · ${list.tracks.size} songs, ${list.totalSeconds / 60} min") {
                            size(13.px); weight(FontWeight.Medium)
                        }
                    }
                }
            }
            if (compact) caption("${list.owner} · ${list.tracks.size} songs, ${list.totalSeconds / 60} min")
        }
        div {
            col(); p(if (compact) 8.px else 24.px); pt(16.px); gap(16.px)
            // Starts at the opaque colour the head ends with, so there is no seam between them.
            bg(linearGradient(90f, top.mix(colors.panel, 0.55f), colors.panel))
            div {
                row(); itemsCenter(); gap(20.px)
                if (compact) spacer()
                div {
                    id("playlist-shuffle"); size(40.px); row(); center(); cursorPointer()
                    role(Role.Button); label("Shuffle"); checked(model.shuffle)
                    onClick { model.shuffle = !model.shuffle }
                    icon(AppIcons.Shuffle) { size(28.px); stroke(2f); color(if (model.shuffle) theme.palette.accent else theme.palette.textMuted) }
                }
                playButton(list, 56.px)
                if (!compact) icon(AppIcons.More) { size(28.px); color(theme.palette.textMuted) }
            }
            div {
                col()
                if (!compact) tableHeader()
                for ((i, track) in list.tracks.withIndex()) {
                    // On a phone the list's cover is above; every row repeating it says nothing.
                    trackRow(colors, list, i, track, showAlbum = !compact, numbered = !compact, showCover = false)
                }
            }
        }
    }

    private fun ParentElement.tableHeader() = div {
        row(); itemsCenter(); gap(16.px); h(36.px); p(0.px, 16.px); pb(8.px)
        borderB(1.px); borderColor(theme.palette.border)
        val muted = theme.palette.textMuted
        text("#") { w(20.px); textEnd(); color(muted); size(13.px) }
        text("Title") { flex1(); color(muted); size(13.px) }
        text("Album") { flex1(); color(muted); size(13.px) }
        div { w(56.px); row(); justifyEnd(); icon(AppIcons.Clock) { size(16.px); stroke(2f); color(muted) } }
    }

    private fun ParentElement.trackRow(
        colors: MusicColors,
        list: Playlist,
        index: Int,
        track: Track,
        showAlbum: Boolean,
        numbered: Boolean,
        showCover: Boolean = !numbered,
    ) = div {
        id(track.id)
        row(); itemsCenter(); gap(16.px); h(56.px); p(0.px, if (compact) 8.px else 16.px)
        rounded(4.px); cursorPointer()
        hover { bg(colors.rowHover) }
        onClick { model.play(list.id, index) }
        val isCurrent = model.queueId == list.id && model.index == index
        val accent = theme.palette.accent
        val muted = theme.palette.textMuted
        if (numbered) {
            div {
                w(20.px); row(); justifyEnd()
                if (isCurrent && model.playing) equalizer(accent) else text("${index + 1}") { color(if (isCurrent) accent else muted) }
            }
        }
        if (showCover) cover(list.name, list.hueA, list.hueB, 44.px)
        div {
            col(); flex1(); minW(0.px); gap(2.px)
            text(track.title) { ellipsis(); weight(FontWeight.Medium); if (isCurrent) color(accent) }
            caption(track.artist) { ellipsis(); size(13.px) }
        }
        if (showAlbum) caption(track.album) { flex1(); ellipsis(); size(13.px) }
        val liked = track.id in model.liked
        div {
            size(28.px); row(); center(); flexNone()
            onClick { model.toggleLike(track.id) }
            icon(AppIcons.Heart) {
                size(18.px)
                if (liked) color(accent) else { stroke(2f); color(muted) }
            }
        }
        if (compact) {
            icon(AppIcons.MoreVertical) { size(20.px); color(muted) }
        } else {
            caption(formatDuration(track.seconds)) { w(36.px); textEnd(); size(13.px) }
        }
    }

    /** Three bars instead of the number of the track that plays. */
    private fun ParentElement.equalizer(color: Color) = div {
        row(); itemsEnd(); gap(2.px); h(14.px)
        for (height in listOf(8, 14, 10)) div { w(3.px); h(height.px); bg(color); rounded(1.px) }
    }

    /** The round accent button that plays [list], or pauses it while it plays. */
    private fun ParentElement.playButton(list: Playlist, diameter: Px, extra: Div.() -> Unit = {}) = div {
        size(diameter); roundedFull(); row(); center(); flexNone(); cursorPointer()
        bg(theme.palette.accent)
        hover { bg(theme.palette.accent.lighten(0.12f)) }
        val pauses = model.playing && model.queueId == list.id
        label(if (pauses) "Pause ${list.name}" else "Play ${list.name}")
        onClick {
            if (model.queueId == list.id) model.togglePlay() else model.play(list.id, 0)
        }
        icon(if (pauses) AppIcons.Pause else AppIcons.Play) {
            size(Px(diameter.value * 0.45f)); color(Color.Black)
        }
        extra()
    }

    // -----------------------------------------------------------------------------------------
    // The player
    // -----------------------------------------------------------------------------------------

    private fun ParentElement.playerBar(colors: MusicColors) = div {
        row(); itemsCenter(); h(88.px); p(0.px, 16.px); flexNone(); gap(16.px)
        bg(colors.bar)
        val list = model.queue
        val track = model.current
        // Left: what plays.
        div {
            row(); itemsCenter(); gap(12.px); w(Fraction(0.3f)); minW(180.px)
            cover(list.name, list.hueA, list.hueB, 56.px)
            // As wide as the names need, up to a limit: the heart stays beside them instead of
            // being pushed over to the time.
            div {
                col(); gap(2.px); minW(0.px); shrink(); maxW(220.px)
                text(track.title) { ellipsis(); weight(FontWeight.Medium) }
                caption(track.artist) { ellipsis() }
            }
            val liked = track.id in model.liked
            div {
                size(32.px); row(); center(); flexNone(); cursorPointer()
                onClick { model.toggleLike(track.id) }
                icon(AppIcons.Heart) {
                    size(18.px)
                    if (liked) color(theme.palette.accent) else { stroke(2f); color(theme.palette.textMuted) }
                }
            }
        }
        // Middle: the controls and the position.
        div {
            col(); flex1(); itemsCenter(); gap(6.px); maxW(720.px)
            div {
                row(); itemsCenter(); gap(20.px)
                toggleIcon("shuffle", AppIcons.Shuffle, "Shuffle", model.shuffle) { model.shuffle = !model.shuffle }
                controlIcon("previous", AppIcons.Previous, "Previous track") { model.previous() }
                div {
                    id("play")
                    size(36.px); roundedFull(); row(); center(); cursorPointer()
                    label(if (model.playing) "Pause" else "Play")
                    bg(theme.palette.text)
                    hover { bg(theme.palette.text.withAlpha(0.85f)) }
                    onClick { model.togglePlay() }
                    icon(if (model.playing) AppIcons.Pause else AppIcons.Play) { size(16.px); color(colors.bar) }
                }
                controlIcon("next", AppIcons.Next, "Next track") { model.next() }
                toggleIcon("repeat", AppIcons.Repeat, "Repeat", model.repeat) { model.repeat = !model.repeat }
            }
            div {
                row(); itemsCenter(); gap(8.px); wFull()
                caption(formatDuration(model.position.toInt())) { w(40.px); textEnd() }
                slider(model.position, range = 0f..track.seconds.toFloat(), thumbSize = 12.px, style = { flex1() }) { model.seek(it) }
                caption(formatDuration(track.seconds)) { w(40.px) }
            }
        }
        // Right: the volume.
        div {
            row(); itemsCenter(); justifyEnd(); gap(8.px); w(Fraction(0.3f)); minW(180.px)
            icon(AppIcons.Volume) { size(20.px); stroke(2f); color(theme.palette.textMuted) }
            slider(model.volume, thumbSize = 12.px, style = { w(120.px) }) { model.volume = it }
            caption("${(model.volume * 100).roundToInt()}") { w(28.px) }
        }
    }

    // The player's icons show no words: [key] names them for tests, like "play" and "mini-play",
    // and [name] for a screen reader.
    private fun ParentElement.controlIcon(key: String, path: String, name: String, action: () -> Unit) = div {
        id(key)
        label(name)
        size(32.px); row(); center(); cursorPointer()
        onClick { action() }
        // The colour is the box's, which the icon takes: a colour of the icon's own would not
        // follow the box's hover.
        textColor(theme.palette.textMuted)
        hover { textColor(theme.palette.text) }
        icon(path) { size(18.px) }
    }

    private fun ParentElement.toggleIcon(key: String, path: String, name: String, on: Boolean, action: () -> Unit) = div {
        id(key)
        label(name); checked(on)
        size(32.px); col(); center(); cursorPointer()
        onClick { action() }
        val color = if (on) theme.palette.accent else theme.palette.textMuted
        icon(path) { size(18.px); stroke(2f); color(color) }
        if (on) div { size(4.px); roundedFull(); bg(color) }
    }

    private fun ParentElement.miniPlayer(colors: MusicColors) = div {
        val list = model.queue
        val track = model.current
        col(); flexNone(); p(0.px, 8.px); pb(8.px); bg(colors.panel)
        div {
            col(); rounded(8.px); overflowHidden()
            bg(hsla(list.hueA, 0.45f, if (theme.isDark) 0.24f else 0.86f))
            div {
                row(); itemsCenter(); gap(10.px); h(56.px); p(0.px, 8.px)
                cover(list.name, list.hueA, list.hueB, 40.px)
                div {
                    col(); flex1(); minW(0.px)
                    text(track.title) { ellipsis(); weight(FontWeight.Medium); size(13.px) }
                    // On the cover's colour the theme's muted grey is not read (3.8:1).
                    caption(track.artist) { ellipsis(); color(theme.palette.text.withAlpha(0.85f)) }
                }
                div {
                    id("mini-play")
                    size(40.px); row(); center(); cursorPointer()
                    label(if (model.playing) "Pause" else "Play")
                    onClick { model.togglePlay() }
                    icon(if (model.playing) AppIcons.Pause else AppIcons.Play) { size(22.px) }
                }
            }
            val fraction = model.position / track.seconds
            // Inset and rounded, so the card's corners do not cut its ends off.
            div {
                h(2.px); mx(8.px); roundedFull(); overflowHidden(); bg(theme.palette.text.withAlpha(0.2f))
                div { h(2.px); w(Fraction(fraction)); bg(theme.palette.text) }
            }
        }
    }
}
