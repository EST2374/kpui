package dev.kpui.examples.apps.settings

import dev.kpui.*
import dev.kpui.examples.apps.CARD_EDGE
import dev.kpui.examples.apps.topNotices
import dev.kpui.examples.apps.HEADER
import dev.kpui.examples.apps.FollowedLook
import dev.kpui.examples.apps.drop
import dev.kpui.examples.apps.pageColumn

/**
 * The page "Shape and colour" as a screen of its own, for an app that is released alone and has
 * no settings to put it in. [followed] says whether it looks as the other kpui apps do; without
 * one, in the APK with all apps, the page is the one kpui Settings has.
 */
class LookView(
    private val followed: FollowedLook? = null,
    private val themes: Themes = settingsThemes(),
    private val onClose: () -> Unit = {},
) : View() {
    override fun render(): Element = surface(themes) {
        val palette = theme.palette
        col(); bg(palette.window); pageColumn()
        // The page runs on under its bar and the status bar (docs/LOOK.md, "The top is the page's").
        underTop(height = HEADER.px, bar = { topBar("Shape and colour", onBack = onClose) }) { room ->
            if (followed == null) {
                div { lookPage(top = room) }
                return@underTop
            }
            val top = topNotices(room) {
                followSwitch(followed, "Like the other kpui apps", "The shape and the colour picked in kpui Launcher or kpui Settings.")
            }
            if (followed.picksItself) div {
                lookPage("For this app.", unpicked = "As designed", unpickedAbout = "The app's own colour", top = top)
            }
        }
    }
}

/** The row that turns [FollowedLook.follows] on and off, where there is somebody to look like. */
internal fun Div.followSwitch(followed: FollowedLook, name: String, about: String) {
    if (!followed.hasOthers) return
    div {
        val palette = theme.palette
        id("look-follows"); row(); itemsCenter(); gap(12.px); mx(CARD_EDGE.px); mt(4.px); mb(12.px); px(16.px); py(12.px); flexNone()
        drop(20f); bg(palette.surface); cursorPointer(); active { bg(palette.surfacePressed) }
        onClick { followed.follow(!followed.follows) }
        div {
            col(); flex1(); minW(0.px); gap(2.px)
            text(name) { size(15.px) }
            text(about) { size(12.px); color(palette.textMuted); lineHeight(1.35f) }
        }
        switch(followed.follows, style = { id("look-follows-switch"); label(name) }) { followed.follow(it) }
    }
}
