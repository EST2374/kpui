package dev.kpui.examples.apps.isle

import dev.kpui.*
import dev.kpui.examples.apps.drop
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** The components, each with something to do: whatever one moves here changes the island at once. */
internal class IsleStudio(private val model: IsleModel, stage: IsleStage) : View() {
    private val frames = FrameChart(model, stage)

    override fun render(): Element = div {
        id("studio"); flex1(); minH(0.px); col(); overflowYScroll(); px(16.px); pt(16.px); pb(20.px); gap(12.px)
        hour()
        weather()
        light()
        look()
        group("What a frame takes", "canvas") { child(frames) }
        div {
            row(); gap(8.px)
            button("What is this?") { id("open-tour"); flex1(); h(44.px); onClick { model.openTour() } }
            button("Put everything back", ButtonVariant.Ghost) { id("open-reset"); flex1(); h(44.px); onClick { model.resetOpen = true } }
        }
    }

    /** A card with its name, and at the right the kpui components in it. */
    private fun Div.group(title: String, parts: String, content: Div.() -> Unit) = card {
        col(); gap(12.px); p(16.px); drop(22f); flexNone()
        div {
            row(); itemsBaseline(); gap(8.px)
            text(title) { size(16.px); weight(FontWeight.Medium) }
            spacer()
            caption(parts) { size(11.px) }
        }
        content()
    }

    private fun Div.setting(name: String, content: Div.() -> Unit) = div {
        row(); itemsCenter(); gap(12.px); minH(44.px)
        text(name) { flex1(); size(14.px) }
        content()
    }

    /** A setting that is on or off: the whole row takes the tap, and its switch keeps its own for the keyboard. */
    private fun Div.toggle(key: String, name: String, on: Boolean, onChange: (Boolean) -> Unit) = div {
        id("$key-row"); row(); itemsCenter(); gap(12.px); minH(44.px); cursorPointer()
        onClick { onChange(!on) }
        text(name) { flex1(); size(14.px) }
        switch(on, style = { id(key); label(name) }, onChange = onChange)
    }

    private fun Div.amount(key: String, name: String, value: Float, most: Float = 1f, onChange: (Float) -> Unit) = div {
        row(); itemsCenter(); gap(12.px); h(44.px)
        text(name) { w(76.px); flexNone(); size(14.px) }
        slider(value, 0f..most, thumbSize = 20.px, style = { id(key); label(name); flex1(); h(40.px) }, onChange = onChange)
        caption("${(value / most * 100f).roundToInt()} %") { w(40.px); flexNone(); textEnd() }
    }

    private fun Div.hour() = group("Time of day", "timePicker · slider · switch") {
        div {
            row(); itemsCenter(); gap(12.px)
            div {
                id("hour"); role(Role.Button); label("Time on the island, ${IsleModel.clockText(model.minute)}")
                px(12.px); mx((-12).px); drop(16f)
                hover { bg(theme.palette.surfaceHover) }
                onClick { model.openTime() }
                text(IsleModel.clockText(model.minute)) { size(44.px); weight(FontWeight.Light); lineHeight(1.2f) }
            }
            spacer()
            progressCircle(model.minute / 1440f, 36.px, 4.px) { label("How much of the day is over") }
            button(if (model.playing) "Stop" else "Play a day", if (model.playing) ButtonVariant.Default else ButtonVariant.Primary) {
                id("play-day"); h(44.px); drop(16f); onClick { model.playDay() }
            }
        }
        slider(model.minute.toFloat(), 0f..1439f, step = 1f, thumbSize = 22.px, style = { id("minute"); label("Time of day"); h(40.px) }) {
            model.minute = it.roundToInt()
        }
        toggle("follow", "Follow the real clock", model.followClock) { model.followClock = it }
    }

    private fun Div.weather() = group("Weather", "segmentedButton · datePicker") {
        div {
            row(); wrap(); gap(8.px)
            for (w in IsleWeather.entries) {
                chip(w.name, selected = model.weather == w, icon = IsleIcons.of(w)) { id("weather-${w.name.lowercase()}"); h(40.px); onClick { model.weather = w } }
            }
        }
        segmentedButton(IsleSeason.entries, model.season, label = { it.name }, style = { id("season"); h(40.px) }) { model.season = it }
        setting("Season of ${model.day.day}.${model.day.month}.${model.day.year}") {
            button("Pick a day") { id("open-date"); h(40.px); onClick { model.openDate() } }
        }
        amount("wind", "Wind", model.wind) { model.wind = it }
        amount("haze", "Haze", model.haze) { model.haze = it }
    }

    private fun Div.light() = group("Light and shadow", "PointLight · CastShadows") {
        amount("shadow", "Shadows", model.shadow) { model.shadow = it }
        amount("softness", "Softness", model.softness, IsleModel.MAX_SOFTNESS) { model.softness = it }
        toggle("lighthouse", "Lighthouse", model.lighthouse) { model.lighthouse = it }
        toggle("campfire", "Campfire", model.campfire) { model.campfire = it }
    }

    private fun Div.look() = group("Look and motion", "select · checkbox · themes") {
        setting("Accent") {
            for (a in IsleAccent.entries) {
                div { size(14.px); drop(if (theme.isDark) a.dark else a.light, 5f); if (a != model.accent) opacity(0.45f) }
            }
            select(
                IsleAccent.entries, model.accent, model.accentOpen, { model.accentOpen = it }, label = { it.name }, name = "Accent",
                style = { id("accent"); w(116.px) },
            ) { model.accent = it }
        }
        checkbox(model.ringTurns, "The ring drifts about the island", style = { id("ring-turns"); minH(40.px) }) { model.ringTurns = it }
        checkbox(model.moves, "Sea, wind and lights move", style = { id("moves"); minH(40.px) }) { model.moves = it }
        checkbox(model.labels, "Name what is drawn, in kpui's words", style = { id("labels"); minH(40.px) }) { model.labels = it }
    }
}

/** The time between the last frames as bars, drawn from what the stage measured. */
private class FrameChart(private val model: IsleModel, private val stage: IsleStage) : View() {
    override fun render(): Element = div {
        id("frames"); col()
        val accent = theme.palette.accent
        val muted = theme.palette.textMuted
        val ink = theme.palette.text
        val line = theme.palette.border
        val lives = model.moves && model.page == IslePage.Studio
        canvas({ h(92.px); wFull() }) {
            val times = stage.frames
            val n = times.size
            val top = 26f
            val room = height - top
            val most = 34f
            var sum = 0f
            var count = 0
            // One tick for each step of a 60 Hz display.
            for (ms in floatArrayOf(8.33f, 16.67f)) {
                val y = height - room * ms / most
                quad(Rect(0f, y, width, 1f), line)
            }
            val step = width / n
            for (i in 0 until n) {
                val ms = times[(stage.frameIndex + i) % n]
                if (ms <= 0f) continue
                sum += ms
                count++
                val h = max(2f, room * min(ms, most) / most)
                quad(Rect(i * step, height - h, max(1f, step - 1f), h), if (ms > 20f) muted else accent, radius = 1f)
            }
            val average = if (count == 0) 0f else sum / count
            val rate = if (average > 0f) (1000f / average).roundToInt() else 0
            text("$rate frames a second", 0f, 0f, textStyle.copy(color = ink, fontSize = 13f))
            val right = "${stage.triangles} triangles"
            val style = textStyle.copy(color = muted, fontSize = 12f)
            text(right, width - layout(right, style).width, 1f, style)
            if (lives) nextFrame()
        }
    }
}

/** A few pages about what this is, in a dialog that is swiped through. */
internal class IsleTour(private val model: IsleModel) : View() {
    private class Page(val icon: String, val title: String, val text: String)

    private val pages = listOf(
        Page(IsleIcons.Island, "One island, three views", "Island, Apps and Studio are one 3D scene. The camera flies between them, and nothing is loaded in between."),
        Page(dev.kpui.examples.apps.AppIcons.Home, "Take hold of it", "Drag to turn it, pinch to come closer, tap twice to go back. The lighthouse, the campfire and the windmill can be tapped."),
        Page(dev.kpui.examples.apps.AppIcons.Library, "Your apps as things", "Each app is a tile cut in kpui's drop shape. Tap one to open it, hold it for its shortcuts and the dock."),
        Page(IsleIcons.Studio, "All of it is kpui", "The scene, the sliders, the menus and this dialog are drawn by the same framework, in the same frame."),
    )

    override fun render(): Element = div {
        dialog(model.tour, model::closeTour) {
            id("tour"); col(); gap(14.px)
            val wide = (windowSize().width - 96f).coerceAtMost(340f)
            pager(pages.size, model.tourPage, { model.tourPage = it }, block = { w(wide.px); h(236.px) }) { index ->
                val page = pages[index]
                // The pager's own guess is the window's width, which it keeps in a dialog (FEEDBACK.md).
                w(wide.px)
                col(); itemsCenter(); gap(12.px); px(8.px); pt(12.px)
                div {
                    size(76.px); row(); center(); drop(theme.palette.accent, 26f); flexNone()
                    icon(page.icon) { size(36.px); stroke(1.6f); color(theme.palette.onAccent) }
                }
                text(page.title) { size(20.px); weight(FontWeight.Medium); mt(6.px) }
                text(page.text) { size(14.px); color(theme.palette.textMuted); textCenter(); lineHeight(1.45f) }
            }
            div {
                row(); itemsCenter(); gap(6.px)
                for (i in pages.indices) div {
                    id("dot-$i"); h(8.px); roundedFull()
                    bg(if (i == model.tourPage) theme.palette.accent else theme.palette.border)
                    animate(if (i == model.tourPage) 1f else 0f, 200, Easing.EaseOut) { t -> w((8f + 14f * t).px) }
                }
                spacer()
                val last = model.tourPage == pages.size - 1
                button(if (last) "Have a look" else "Next", ButtonVariant.Primary) {
                    id("tour-next"); h(44.px); drop(16f)
                    onClick { if (last) model.closeTour() else model.tourPage++ }
                }
            }
        }
    }
}
