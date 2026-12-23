package dev.kpui.examples.android

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent

/** The released clock (UPDATES-ROADMAP.md, R1), for a launcher whose own APK has none. */
internal const val CLOCK_APP = "dev.kpui.clock"

/**
 * Starts the first of [intents] that something answers, each in a task of its own, and says
 * whether one did. The development APK holds every app, a released one only its own: what opens
 * another kpui app names that one first and then what to do without it.
 */
internal fun startFirst(context: Context, vararg intents: Intent): Boolean {
    for (intent in intents) {
        // Tried, not asked: since Android 11 an app cannot see all that would answer.
        try {
            context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            return true
        } catch (e: ActivityNotFoundException) {
            continue
        } catch (e: SecurityException) {
            // It wants a permission this app lacks; the next one may not.
            continue
        }
    }
    return false
}
