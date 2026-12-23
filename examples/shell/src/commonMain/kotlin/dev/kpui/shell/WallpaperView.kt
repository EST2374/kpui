package dev.kpui.shell

import dev.kpui.*

/** The background of the monitor [screen]: the picture chosen for it if there is one, else kpui's drops in its green. */
class WallpaperView(private val model: ShellModel, private val look: Themes, private val screen: String = "") : View() {
    override fun render(): Element = themed(look) {
        val dark = theme.isDark
        val accent = theme.palette.accent
        sizeFull(); overflowHidden()
        val picture = model.wallpaperOn(screen)?.let { model.system.picture(it.path) }
        if (picture != null) {
            img(picture) { sizeFull() }
        } else {
            bg(if (dark) linearGradient(60f, rgb(0x0E1512), rgb(0x16261D)) else linearGradient(60f, rgb(0xF1F3EF), rgb(0xD5E5DA)))
            // Large drops that run out of the lower right corner.
            for ((index, size) in listOf(900f, 640f, 400f).withIndex()) div {
                absolute(); right((-120f + index * 60f).px); bottom((-200f + index * 70f).px)
                size(size.px); drop(size * 0.32f)
                bg(accent.withAlpha(if (dark) 0.07f + index * 0.03f else 0.10f + index * 0.04f))
            }
        }
    }
}
