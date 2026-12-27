package dev.kpui.examples.android

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.drawable.AdaptiveIconDrawable
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.Drawable
import android.graphics.drawable.LayerDrawable
import android.graphics.drawable.RotateDrawable
import android.os.Build
import android.os.Bundle
import android.provider.AlarmClock
import android.util.Log
import dev.kpui.Image
import dev.kpui.examples.apps.launcher.ClockHands
import java.util.Calendar

/** An icon as it is now, and what draws it [again] where it shows the time. */
internal class Picture(val image: Image, val again: (() -> Image)? = null) {
    /** This one with something done to it each time it is drawn. */
    fun with(change: (Image) -> Image) = Picture(change(image), again?.let { draw -> { change(draw()) } })
}

/** This icon drawn by [draw], its [hands] at the time it is then. */
internal fun Drawable.picture(hands: ClockHands?, draw: (Drawable) -> Image): Picture {
    if (hands == null || !turn(hands)) return Picture(draw(this))
    return Picture(draw(this)) {
        turn(hands)
        draw(this)
    }
}

private val Drawable.layers: LayerDrawable?
    get() = (if (Build.VERSION.SDK_INT >= 26 && this is AdaptiveIconDrawable) foreground else this) as? LayerDrawable

/** Whether something in this icon turns, as a clock's hands do. */
internal val Drawable.hasHands: Boolean
    get() = layers?.let { layers -> (0 until layers.numberOfLayers).any { layers.getDrawable(it) is RotateDrawable } } == true

/** Turns the [hands] to the time it is, or says `false` when the icon has no such layers. */
private fun Drawable.turn(hands: ClockHands): Boolean {
    // Drawables of one resource share their state, the angle of a hand too.
    val layers = mutate().layers ?: return false
    fun layer(index: Int?): Drawable? = index?.takeIf { it < layers.numberOfLayers }?.let(layers::getDrawable)
    val hour = layer(hands.hour)
    val minute = layer(hands.minute)
    if (hour == null && minute == null) return false
    val now = Calendar.getInstance()
    val hours = now.get(Calendar.HOUR_OF_DAY)
    val minutes = now.get(Calendar.MINUTE)
    hour?.level = hands.hourLevel(hours, minutes)
    minute?.level = hands.minuteLevel(hours, minutes)
    hands.second?.takeIf { it < layers.numberOfLayers }?.let { layers.setDrawable(it, ColorDrawable(Color.TRANSPARENT)) }
    return true
}

/** The clocks among the pictures of the icon pack [id], by name; none if it cannot be read. */
internal fun clocksOfPack(context: Context, id: String): Map<String, ClockHands> =
    AndroidIconPack.open(context, id, emptySet())?.clocks.orEmpty()

/** A clock app whose own icon can show the time, and how to load that icon. */
internal class ClockApp(val hands: ClockHands, val icon: () -> Drawable?)

// What Android's own launcher reads of a clock app; the clock of AOSP, Google's and kpui's say it.
private const val CLOCK_ICON = "com.android.launcher3."

/** The clock apps that say what the hands in their icon are, by component. */
internal fun clockAppsOn(context: Context): Map<String, ClockApp> {
    // Before, an icon has no layers that a launcher could tell apart.
    if (Build.VERSION.SDK_INT < 26) return emptyMap()
    val packages = context.packageManager
    val clocks = packages.queryIntentActivities(Intent(AlarmClock.ACTION_SHOW_ALARMS), PackageManager.GET_META_DATA)
        .distinctBy { it.activityInfo.packageName }
    return clocks.flatMap { clock ->
        val id = clock.activityInfo.packageName
        packages.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER).setPackage(id), PackageManager.GET_META_DATA)
            .mapNotNull { found ->
                val info = found.activityInfo
                // An app with one icon says it once, one with several beside each.
                val app = info.metaData?.clockOf(packages, id) ?: info.applicationInfo.metaData?.clockOf(packages, id)
                app?.let { "$id/${info.name}" to it }
            }
    }.toMap()
}

private fun Bundle.clockOf(packages: PackageManager, id: String): ClockApp? {
    val icon = getInt(CLOCK_ICON + "LEVEL_PER_TICK_ICON_ROUND")
    if (icon == 0) return null
    fun layer(name: String) = getInt(CLOCK_ICON + name + "_LAYER_INDEX", -1).takeIf { it >= 0 }
    val hands = ClockHands(
        layer("HOUR"), layer("MINUTE"), layer("SECOND"),
        getInt(CLOCK_ICON + "DEFAULT_HOUR"), getInt(CLOCK_ICON + "DEFAULT_MINUTE"),
    )
    return ClockApp(hands) {
        try {
            packages.getResourcesForApplication(id).getDrawable(icon, null)
        } catch (e: Exception) {
            Log.w("kpui", "$id: no icon with hands", e)
            null
        }
    }
}
