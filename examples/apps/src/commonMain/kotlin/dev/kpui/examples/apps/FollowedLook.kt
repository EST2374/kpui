package dev.kpui.examples.apps

import dev.kpui.*

/**
 * Where the [AppLook] of an app that is released alone comes from: the calculator, the clock and
 * the photos are packages of their own, which hear from kpui Launcher or the APK with all apps
 * what the user picked there ([heard]) and wear it as long as they [follow] it. Without either on
 * the phone, or once the user wants it otherwise, the look is picked in the app itself.
 *
 * What is worn is kept in [store], where [AppLook] reads it: the app starts in the right look,
 * before anybody was asked.
 */
class FollowedLook(private val store: SettingsStore) : Entity() {
    /** Whether the app looks as the others do, where there are any. */
    var follows by saved("follows", true, store)
        private set

    // What the others wear, by the names in their store; null while nobody has answered.
    private var others by state<Map<String, String>?>(null)

    /** Whether there is another kpui app on the phone to look like. */
    val hasOthers: Boolean get() = others != null

    /** Whether the look is picked in this app. */
    val picksItself: Boolean get() = !hasOthers || !follows

    /** What the others answered, at the start and after every change; null when nobody did. */
    fun heard(look: Map<String, String>?) {
        others = look
        if (follows) wear()
    }

    /** Looks like the others from now on, or stays as it is, to be changed in the app itself. */
    fun follow(on: Boolean) {
        follows = on
        if (on) wear()
    }

    // No answer changes nothing: the other app may only be in the middle of its update.
    private fun wear() {
        val look = others ?: return
        for (key in listOf(AppLook.SHAPE, AppLook.COLOR)) store[key] = look[key]
    }
}
