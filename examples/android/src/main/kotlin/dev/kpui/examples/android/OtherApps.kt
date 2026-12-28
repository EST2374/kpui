package dev.kpui.examples.android

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.widget.Toast
import dev.kpui.examples.apps.launcher.AppJob

/** The released apps (UPDATES-ROADMAP.md, R1) that others open, for an APK that has none of its own for the job. */
internal val RELEASED_APPS = mapOf(
    AppJob.Clock to "dev.kpui.clock", AppJob.Calendar to "dev.kpui.calendar", AppJob.Maps to "dev.kpui.maps", AppJob.Photos to "dev.kpui.photos",
)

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

/**
 * Starts the first of [intents] that something answers, in the caller's own task, and [tell]s the
 * user [otherwise] when nothing does: a tap that does nothing looks like a broken button.
 */
internal fun startOrTell(context: Context, otherwise: String, vararg intents: Intent): Boolean {
    for (intent in intents) {
        try {
            context.startActivity(intent)
            return true
        } catch (e: ActivityNotFoundException) {
            continue
        } catch (e: SecurityException) {
            continue
        }
    }
    tell(context, otherwise)
    return false
}

/**
 * Shows [words] for a moment over whatever is on the screen: for what went wrong between this app
 * and another one, where the app itself has no place to say it.
 */
internal fun tell(context: Context, words: String) {
    Toast.makeText(context, words, Toast.LENGTH_LONG).show()
}

/** What [tell] says where an app or a page to go to is missing, as far as nothing better is known. */
internal const val NO_APP = "No app on this device can open this"

/** For the page where the user lets an app read notifications, which some phones leave out. */
internal const val NO_NOTIFICATION_ACCESS_PAGE =
    "This phone does not show the page. Look for \"notification access\" in its settings"
