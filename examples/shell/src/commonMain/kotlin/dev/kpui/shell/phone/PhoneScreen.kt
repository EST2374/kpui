package dev.kpui.shell.phone

import dev.kpui.*
import dev.kpui.shell.*

/** What is behind the apps: the one that was opened last, until its window is there. */
class PhoneFrontView(private val phone: PhoneModel, private val look: Themes, private val hint: String = "") : View() {
    override fun render(): Element = themed(look) {
        id("phone-front"); sizeFull(); col(); center(); gap(14.px); textColor(theme.palette.text); bg(theme.palette.window)
        val app = phone.front ?: return@themed
        picture(phone.shell.system, app.icon, PictureKind.Kept, app.name, 84f)
        text(app.name) { size(20.px) }
        if (hint.isNotEmpty()) muted(hint) { px(32.px); textCenter() }
    }
}

/**
 * The whole phone in one window: what its surfaces are on a phone, one over the other, with a
 * stand-in for the app in front. For trying it on a desktop, and for the tests.
 */
class PhoneScreen(private val phone: PhoneModel, private val look: Themes) : View() {
    private val front = PhoneFrontView(phone, look, "Swipe up from the foot of the screen for the home screen")
    private val home = PhoneHomeView(phone, look)
    private val strip = PhoneStripView(phone, look)
    private val bar = PhoneBarView(phone, look)
    private val lock = PhoneLockView(phone, look)

    override fun render(): Element = themed(look) {
        sizeFull(); relative(); bg(theme.palette.window); textColor(theme.palette.text)
        strip.reach = windowSize().height
        div { absolute(); inset(0.px); child(front) }
        // A view that is away leaves the pointer to what is below it.
        if (phone.home.showing) div { absolute(); inset(0.px); child(home) }
        // By names, not by their places among the others: the home screen comes before them while a finger pulls it up, and they are to stay who they are.
        div { id("strip-place"); absolute(); left(0.px); right(0.px); bottom(0.px); h(PHONE_STRIP.px); child(strip) }
        div { id("bar-place"); absolute(); inset(0.px); child(bar) }
        if (phone.locked) div { absolute(); inset(0.px); child(lock) }
    }
}
