package dev.kpui.examples.apps.music

import dev.kpui.Color
import dev.kpui.Div
import dev.kpui.Element
import dev.kpui.FontWeight
import dev.kpui.Fraction
import dev.kpui.ParentElement
import dev.kpui.Px
import dev.kpui.SizeClass
import dev.kpui.View
import dev.kpui.basis
import dev.kpui.bg
import dev.kpui.center
import dev.kpui.col
import dev.kpui.components.Theme
import dev.kpui.components.ThemeMode
import dev.kpui.components.Themes
import dev.kpui.components.caption
import dev.kpui.components.slider
import dev.kpui.components.surface
import dev.kpui.components.textField
import dev.kpui.components.theme
import dev.kpui.cursorPointer
import dev.kpui.div
import dev.kpui.examples.apps.AppIcons
import dev.kpui.examples.apps.cover
import dev.kpui.examples.apps.formatDuration
import dev.kpui.flex1
import dev.kpui.flexNone
import dev.kpui.gap
import dev.kpui.grow
import dev.kpui.h
import dev.kpui.hsla
import dev.kpui.icon
import dev.kpui.itemsCenter
import dev.kpui.itemsEnd
import dev.kpui.justifyCenter
import dev.kpui.justifyEnd
import dev.kpui.linearGradient
import dev.kpui.maxW
import dev.kpui.minW
import dev.kpui.mr
import dev.kpui.overflowHidden
import dev.kpui.overflowXScroll
import dev.kpui.overflowYScroll
import dev.kpui.p
import dev.kpui.pb
import dev.kpui.pt
import dev.kpui.px
import dev.kpui.rgb
import dev.kpui.rounded
import dev.kpui.roundedFull
import dev.kpui.row
import dev.kpui.shadowLg
import dev.kpui.size
import dev.kpui.spacer
import dev.kpui.text
import dev.kpui.textColor
import dev.kpui.textEnd
import dev.kpui.w
import dev.kpui.wFull
import dev.kpui.windowSizeClass
import dev.kpui.wrap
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
 * The player's light and dark theme: its accent and a slider that shows its thumb only when
 * needed. It starts dark, like the apps it is modelled on.
 */
fun musicThemes(mode: ThemeMode = ThemeMode.Dark): Themes {
    fun brand(base: Theme): Theme = base.withAccent(musicAccent, onAccent = Color.Black).styled {
        rule("slider.track") { h(4.px) }
    }
    return Themes(light = brand(Theme.light()), dark = brand(Theme.dark()), mode = mode)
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
    /** A phone's layout; asked in `render`, so the view renders again when the window crosses a breakpoint. */
    private val compact: Boolean get() = windowSizeClass() == SizeClass.Compact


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
            div {
                flex1(); col(); overflowYScroll(); bg(colors.panel)
                page(colors)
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
                text("Your Library") { weight(FontWeight.Bold); color(theme.palette.textMuted) }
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

    private fun ParentElement.tabBar(colors: MusicColors) = div {
        row(); h(60.px); flexNone(); bg(colors.bar)
        tab(AppIcons.Home, "Home", model.page == Page.Home) { model.open(Page.Home) }
        tab(AppIcons.Search, "Search", model.page == Page.Search) { model.open(Page.Search) }
        tab(AppIcons.Library, "Your Library", model.page == Page.Library || model.page is Page.OfPlaylist) {
            model.open(Page.Library)
        }
    }

    private fun ParentElement.tab(path: String, label: String, active: Boolean, action: () -> Unit) = div {
        flex1(); col(); center(); gap(4.px); cursorPointer()
        onClick { action() }
        val color = if (active) theme.palette.text else theme.palette.textMuted
        icon(path) { size(22.px); stroke(2.2f); color(color) }
        text(label) { size(11.px); color(color) }
    }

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
        text(list.name) { flex1(); ellipsis(); weight(FontWeight.Bold); size(14.px) }
        if (!compact) {
            playButton(list, 36.px) { mr(10.px) }
        }
    }

    private fun ParentElement.shelf(colors: MusicColors, title: String, lists: List<Playlist>) = div {
        col(); gap(12.px)
        text(title) { size(22.px); weight(FontWeight.Bold) }
        div {
            row(); gap(if (compact) 12.px else 8.px); overflowXScroll(); scrollbars(false)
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
            h(44.px); roundedFull(); px(18.px); maxW(420.px); bg(colors.tile)
        }) { model.search = it }
        val query = model.search.trim()
        if (query.isEmpty()) {
            text("Browse all") { size(20.px); weight(FontWeight.Bold) }
            div {
                row(); wrap(); gap(16.px)
                val genres = listOf("Pop" to 330f, "Jazz" to 210f, "Focus" to 190f, "Workout" to 10f, "Indie" to 120f, "Chill" to 260f, "Rock" to 0f, "Classical" to 40f)
                for ((name, hue) in genres) {
                    div {
                        grow(); basis(if (compact) 140.px else 190.px); h(if (compact) 96.px else 120.px)
                        rounded(8.px); p(14.px); overflowHidden()
                        bg(linearGradient(45f, hsla(hue, 0.65f, 0.45f), hsla(hue + 30f, 0.70f, 0.32f)))
                        text(name) { size(20.px); weight(FontWeight.Bold); color(Color.White) }
                    }
                }
            }
        } else {
            val results = model.searchResults
            if (results.isEmpty()) {
                caption("Nothing found for “$query”.")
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
        text("Your Library") { size(24.px); weight(FontWeight.Bold); pb(8.px) }
        for (list in model.playlists) libraryRow(colors, list)
    }

    private fun ParentElement.playlistPage(colors: MusicColors, list: Playlist) = div {
        col()
        val top = hsla(list.hueA, 0.55f, if (theme.isDark) 0.36f else 0.70f)
        div {
            col(); gap(if (compact) 16.px else 0.px)
            p(if (compact) 16.px else 24.px)
            pt(if (compact) 16.px else 48.px)
            bg(linearGradient(90f, top, top.mix(colors.panel, 0.55f)))
            if (compact) {
                div {
                    row(); itemsCenter(); gap(8.px)
                    if (model.canGoBack) {
                        div {
                            size(32.px); row(); center(); roundedFull(); cursorPointer()
                            onClick { model.back() }
                            icon(AppIcons.Back) { size(22.px); stroke(2.4f) }
                        }
                    }
                }
                div { row(); justifyCenter(); cover(list.name, list.hueA, list.hueB, 200.px, radius = 6.px).shadowLg() }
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
            bg(linearGradient(90f, top.mix(colors.panel, 0.55f).withAlpha(0.6f), colors.panel))
            div {
                row(); itemsCenter(); gap(20.px)
                if (compact) spacer()
                playButton(list, 56.px)
                if (!compact) {
                    icon(AppIcons.Shuffle) { size(28.px); stroke(2f); color(if (model.shuffle) theme.palette.accent else theme.palette.textMuted) }
                    icon(AppIcons.More) { size(28.px); color(theme.palette.textMuted) }
                }
            }
            div {
                col()
                if (!compact) tableHeader()
                for ((i, track) in list.tracks.withIndex()) {
                    trackRow(colors, list, i, track, showAlbum = !compact, numbered = !compact)
                }
            }
        }
    }

    private fun ParentElement.tableHeader() = div {
        row(); itemsCenter(); gap(16.px); h(36.px); p(0.px, 16.px); pb(8.px)
        style.borderWidths = style.borderWidths.copy(bottom = 1f)
        style.borderColor = theme.palette.border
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
        if (!numbered) cover(list.name, list.hueA, list.hueB, 44.px)
        div {
            col(); flex1(); minW(0.px); gap(2.px)
            text(track.title) { ellipsis(); if (isCurrent) color(accent) }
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
            div {
                col(); gap(2.px); minW(0.px); flex1()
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
                toggleIcon("shuffle", AppIcons.Shuffle, model.shuffle) { model.shuffle = !model.shuffle }
                controlIcon("previous", AppIcons.Previous) { model.previous() }
                div {
                    id("play")
                    size(36.px); roundedFull(); row(); center(); cursorPointer()
                    bg(theme.palette.text)
                    hover { bg(theme.palette.text.withAlpha(0.85f)) }
                    onClick { model.togglePlay() }
                    icon(if (model.playing) AppIcons.Pause else AppIcons.Play) { size(16.px); color(colors.bar) }
                }
                controlIcon("next", AppIcons.Next) { model.next() }
                toggleIcon("repeat", AppIcons.Repeat, model.repeat) { model.repeat = !model.repeat }
            }
            div {
                row(); itemsCenter(); gap(8.px); wFull()
                caption(formatDuration(model.position.toInt())) { w(40.px); textEnd() }
                slider(model.position, range = 0f..track.seconds.toFloat(), style = { flex1() }) { model.seek(it) }
                caption(formatDuration(track.seconds)) { w(40.px) }
            }
        }
        // Right: the volume.
        div {
            row(); itemsCenter(); justifyEnd(); gap(8.px); w(Fraction(0.3f)); minW(180.px)
            icon(AppIcons.Volume) { size(20.px); stroke(2f); color(theme.palette.textMuted) }
            slider(model.volume, style = { w(120.px) }) { model.volume = it }
            caption("${(model.volume * 100).roundToInt()}") { w(28.px) }
        }
    }

    // The player's icons have no label; [key] names them for tests, like "play" and "mini-play".
    private fun ParentElement.controlIcon(key: String, path: String, action: () -> Unit) = div {
        id(key)
        size(32.px); row(); center(); cursorPointer()
        onClick { action() }
        val muted = theme.palette.textMuted
        val strong = theme.palette.text
        icon(path) { size(18.px); color(muted) }
        hover { textColor(strong) }
    }

    private fun ParentElement.toggleIcon(key: String, path: String, on: Boolean, action: () -> Unit) = div {
        id(key)
        size(32.px); col(); center(); cursorPointer()
        onClick { action() }
        val color = if (on) theme.palette.accent else theme.palette.textMuted
        icon(path) { size(18.px); stroke(2f); color(color) }
        if (on) div { size(4.px); roundedFull(); bg(color) }
    }

    private fun ParentElement.miniPlayer(colors: MusicColors) = div {
        val list = model.queue
        val track = model.current
        col(); flexNone(); p(0.px, 8.px); pb(4.px); bg(colors.panel)
        div {
            col(); rounded(8.px); overflowHidden()
            bg(hsla(list.hueA, 0.45f, if (theme.isDark) 0.24f else 0.86f))
            div {
                row(); itemsCenter(); gap(10.px); h(56.px); p(0.px, 8.px)
                cover(list.name, list.hueA, list.hueB, 40.px)
                div {
                    col(); flex1(); minW(0.px)
                    text(track.title) { ellipsis(); weight(FontWeight.Medium); size(13.px) }
                    caption(track.artist) { ellipsis() }
                }
                div {
                    id("mini-play")
                    size(40.px); row(); center(); cursorPointer()
                    onClick { model.togglePlay() }
                    icon(if (model.playing) AppIcons.Pause else AppIcons.Play) { size(22.px) }
                }
            }
            val fraction = model.position / track.seconds
            div {
                h(2.px); wFull(); bg(theme.palette.text.withAlpha(0.2f))
                div { h(2.px); w(Fraction(fraction)); bg(theme.palette.text) }
            }
        }
    }
}
