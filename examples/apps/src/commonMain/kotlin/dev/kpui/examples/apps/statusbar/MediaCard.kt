package dev.kpui.examples.apps.statusbar

import dev.kpui.*
import dev.kpui.examples.apps.AppIcons
import dev.kpui.examples.apps.drop
import dev.kpui.examples.apps.formatDuration
import dev.kpui.examples.apps.kpuiThemes
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin

/** How far the finger moves up before it pushes the card away instead of tapping it. */
private const val PUSH = 24f

/** The widest the card gets: a phone on its side, a tablet. */
private const val CARD_WIDTH = 560f

/** The song line's wave: from crest to crest, how high, and how long a crest takes to the next. */
private const val WAVE_LENGTH = 26f
private const val WAVE_HEIGHT = 3f
private const val WAVE_NANOS = 1_400_000_000L

/** How long the wave takes to rise when the music starts, and to lie down when it stops. */
private const val WAVE_RISES_NANOS = 320_000_000f

private const val THUMB = 14f

/** The player's buttons beyond the usual three stand at the row's ends: one before, one after. */
private const val EXTRA_BUTTONS = 2

private const val HEADPHONES =
    "M4 15v-2.5a8 8 0 0 1 16 0V15M4 14.5h2.5a1 1 0 0 1 1 1V19a1 1 0 0 1-1 1H6a2 2 0 0 1-2-2zM20 14.5h-2.5a1 1 0 0 0-1 1V19a1 1 0 0 0 1 1h.5a2 2 0 0 0 2-2z"
internal const val NOTE = "M9 18V6l10-2v12M9 18a2.5 2.5 0 1 1-5 0 2.5 2.5 0 0 1 5 0zM19 16a2.5 2.5 0 1 1-5 0 2.5 2.5 0 0 1 5 0z"

/**
 * What the player's window below the bar shows: [MediaCard], which drops out of the pill, and
 * nothing around it. A tap beside the card, a push up or back closes it.
 */
class MediaCardView(val model: StatusBarModel, private val themes: Themes = kpuiThemes()) : View() {
    private var downY = 0f
    private var pushed = false
    private val card = MediaCard(model) { pushed }

    override fun render(): Element = themed(themes) {
        id("media-window")
        col(); itemsCenter(); sizeFull(); px(12.px); pt(6.px)
        textColor(theme.palette.text)
        onBack { model.closeMedia() }
        onKey("escape") { model.closeMedia() }
        onMouseDown { event -> downY = event.position.y; pushed = false }
        onMouseMove { event ->
            if (!event.isDragging || pushed || downY - event.position.y < PUSH) return@onMouseMove
            pushed = true
            model.closeMedia()
        }
        onClick { model.closeMedia() }
        div {
            id("media-drop")
            w(100.percent); maxW(CARD_WIDTH.px); flexNone(); drop(24f); shadowLg()
            animate(if (model.mediaOpen) 1f else 0f, StatusBarModel.MEDIA_MILLIS, Easing.EaseOut, from = 0f) { t ->
                opacity(t); translate(0.px, (-(1f - t) * 18f).px)
            }
            // A tap on the card between its buttons is not one beside it.
            onClick { }
            child(card)
        }
    }
}

/**
 * The player as a card: the cover, the song, what it is heard on, a line that moves like a wave
 * while it plays and takes a finger to any place in the song, and the buttons. A view of its
 * own, so that the seconds passing render nothing else. [dragged] tells whether the finger that
 * lifts over a button came by from elsewhere.
 */
internal class MediaCard(private val model: StatusBarModel, private val dragged: () -> Boolean) : View() {
    /** Where the finger holds the line, 0 to 1, while it does. */
    private var scrub: Float? by state(null)

    // What it shows while it goes, once the player is gone.
    private var last: BarMedia? = null

    // The wave's height, 0 to 1: it lives in the drawing, which alone knows the frames.
    private var swell = 0f
    private var drawnAt = 0L

    override fun render(): Element = div {
        val media = model.media?.also { last = it } ?: last ?: return@div
        val palette = theme.palette
        id("media-card")
        relative(); col(); gap(12.px); p(16.px); drop(24f); overflowHidden(); flexNone(); bg(palette.surface)
        // The cover, very faint, gives the card the song's colours; the words stay readable.
        media.cover?.let { cover ->
            img(cover) { absolute(); inset(0.px); sizeFull(); fit(ObjectFit.Cover) }
            div { absolute(); inset(0.px); bg(palette.surface.withAlpha(COVER_VEIL)) }
        }
        song(media)
        if (media.duration > 0) line(media)
        buttons(media)
    }

    private fun ParentElement.song(media: BarMedia) = div {
        val palette = theme.palette
        id("media-song")
        role(Role.Button); label("${media.title}, ${media.artist}, open ${media.app}")
        row(); itemsCenter(); gap(14.px); flexNone(); cursorPointer()
        active { opacity(0.7f) }
        onClick { if (!dragged()) model.openPlayer() }
        if (media.cover != null) img(media.cover) { size(64.px); drop(16f); fit(ObjectFit.Cover); flexNone() }
        else div {
            size(64.px); row(); center(); drop(palette.text.withAlpha(0.08f), 16f); flexNone()
            icon(NOTE) { size(26.px); stroke(1.6f); color(palette.textMuted) }
        }
        div {
            col(); gap(2.px); flex1(); minW(0.px)
            div {
                row(); itemsCenter(); gap(5.px); minW(0.px)
                if (media.output.isNotEmpty()) icon(HEADPHONES) { size(12.px); stroke(2f); color(palette.textMuted); flexNone() }
                text(media.output.ifEmpty { media.app }) { size(12.px); color(palette.textMuted); minW(0.px); ellipsis() }
            }
            text(media.title) { size(20.px); weight(FontWeight.Light); ellipsis() }
            if (media.artist.isNotEmpty()) text(media.artist) { size(14.px); color(palette.textMuted); ellipsis() }
        }
    }

    private fun ParentElement.line(media: BarMedia) = div {
        val palette = theme.palette
        val at = scrub ?: (model.mediaPosition.toFloat() / media.duration).coerceIn(0f, 1f)
        val seconds = (at * media.duration / 1000f).toInt()
        col(); gap(2.px); flexNone()
        div {
            id("media-line")
            relative(); h(28.px); flexNone()
            role(Role.Slider); label("Position in the song"); valueText(formatDuration(seconds)); rangeValue(at, 0f..1f)
            if (media.canSeek) {
                cursorPointer()
                onAccessibilityAction(AccessibilityAction.Increment) { model.seekMedia(model.mediaPosition + STEP_MILLIS) }
                onAccessibilityAction(AccessibilityAction.Decrement) { model.seekMedia(model.mediaPosition - STEP_MILLIS) }
                onMouseDown { event ->
                    // The list below may not scroll with it, nor the card be pushed away.
                    event.window.holdPress()
                    scrub = share(event)
                }
                onMouseMove { event -> if (event.isDragging && scrub != null) scrub = share(event) else event.propagate() }
                onMouseUp {
                    scrub?.let { model.seekMedia((it * media.duration).toLong()) }
                    scrub = null
                }
                onPressCancel { scrub = null }
            }
            val moves = media.playing && SystemAppearance.motion != MotionPreference.None
            canvas({ absolute(); inset(0.px) }) { wave(at, moves, palette.accent, palette.text.withAlpha(0.18f)) }
            if (media.canSeek) div {
                absolute(); top(((28f - THUMB) / 2f).px); left(Fraction(at)); ml((-at * THUMB).px)
                size(THUMB.px); drop(palette.accent, THUMB / 2f)
            }
        }
        div {
            row(); justifyBetween(); flexNone()
            text(formatDuration(seconds)) { size(12.px); color(palette.textMuted) }
            text(formatDuration((media.duration / 1000).toInt())) { size(12.px); color(palette.textMuted) }
        }
    }

    // The thumb stays on the line, as a slider's does: its middle covers all but half of it.
    private fun share(event: MouseEvent): Float {
        val usable = event.bounds.width - THUMB
        return if (usable > 0f) ((event.localPosition.x - THUMB / 2f) / usable).coerceIn(0f, 1f) else 0f
    }

    /** What was heard as a wave up to [at], what is to come as a straight line. */
    private fun PaintScope.wave(at: Float, moves: Boolean, played: Color, rest: Color) {
        val now = frameTimeNanos
        val goal = if (moves) 1f else 0f
        val passed = if (drawnAt == 0L) 0f else ((now - drawnAt) / WAVE_RISES_NANOS).coerceIn(0f, 1f)
        drawnAt = now
        swell = if (swell < goal) minOf(goal, swell + passed) else maxOf(goal, swell - passed)
        val middle = height / 2f
        val end = THUMB / 2f + (width - THUMB) * at
        if (end < width - 2f) line(Point(end, middle), Point(width - 2f, middle), rest, 3f)
        val phase = (now % WAVE_NANOS).toFloat() / WAVE_NANOS
        val path = Path().moveTo(2f, middle)
        var x = 4f
        while (x < end) {
            // Flat at both ends, so that it starts on the line and meets the thumb.
            val calm = minOf(1f, x / WAVE_LENGTH, (end - x) / WAVE_LENGTH)
            path.lineTo(x, middle + sin((x / WAVE_LENGTH - phase) * 2f * PI.toFloat()) * WAVE_HEIGHT * swell * calm)
            x += 2f
        }
        if (end > 2f) path(path.lineTo(end, middle), stroke = played, strokeWidth = 3f)
        if (moves || abs(swell - goal) > 0f) nextFrame() else drawnAt = 0L
    }

    private fun ParentElement.buttons(media: BarMedia) = div {
        val palette = theme.palette
        id("media-buttons")
        row(); itemsCenter(); justifyBetween(); flexNone()
        val extra = media.buttons.take(EXTRA_BUTTONS)
        extra(extra, 0)
        key("previous", "Previous", AppIcons.Previous, media.canPrevious) { model.press(MediaKey.Previous) }
        div {
            id("media-play")
            role(Role.Button); label(if (media.playing) "Pause" else "Play")
            size(56.px); row(); center(); drop(palette.accent, 20f); flexNone(); cursorPointer()
            active { opacity(0.7f) }
            onClick { if (!dragged()) model.press(MediaKey.PlayPause) }
            icon(if (media.playing) AppIcons.Pause else AppIcons.Play) { size(24.px); color(palette.onAccent) }
        }
        key("next", "Next", AppIcons.Next, media.canNext) { model.press(MediaKey.Next) }
        extra(extra, 1)
    }

    private fun ParentElement.key(key: String, name: String, glyph: String, enabled: Boolean, tap: () -> Unit) = div {
        id("media-$key")
        role(Role.Button); label(name); enabled(enabled)
        size(48.px); row(); center(); flexNone(); drop(theme.palette.text.withAlpha(0.08f), 16f); cursorPointer()
        active { opacity(0.6f) }
        whenDisabled { opacity(0.35f) }
        onClick { if (!dragged()) tap() }
        icon(glyph) { size(20.px); color(theme.palette.text) }
    }

    /** The player's own button at [index], or as much room: "play" stays in the middle. */
    private fun ParentElement.extra(buttons: List<MediaButton>, index: Int) = div {
        size(44.px); row(); center(); flexNone()
        val button = buttons.getOrNull(index) ?: return@div
        id("media-extra-$index")
        role(Role.Button); label(button.name); cursorPointer()
        active { opacity(0.6f) }
        onClick { if (!dragged()) model.pressMedia(index) }
        img(glyphFor(button.glyph)) { size(22.px) }
    }

    private companion object {
        /** How much of the surface lies over the cover. */
        const val COVER_VEIL = 0.84f
        const val STEP_MILLIS = 10_000L
    }
}
