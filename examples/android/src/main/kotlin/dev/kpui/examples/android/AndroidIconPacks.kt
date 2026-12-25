package dev.kpui.examples.android

import android.content.Context
import android.content.Intent
import android.content.res.Resources
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.RectF
import android.graphics.drawable.Drawable
import android.util.Log
import android.util.Xml
import dev.kpui.Image
import dev.kpui.examples.apps.launcher.IconPack
import dev.kpui.examples.apps.launcher.IconPackFilter
import org.xmlpull.v1.XmlPullParser

/** What icon packs answer to; most to all of these. The manifests name them too, or Android hides the packs. */
private val PACK_ACTIONS = listOf("org.adw.launcher.THEMES", "org.adw.ActivityStarter.THEMES", "com.novalauncher.THEME")

/** The icon packs on the phone, by name; their own icons [side] wide. */
internal fun installedIconPacks(context: Context, side: Int): List<IconPack> {
    val packages = context.packageManager
    return PACK_ACTIONS.flatMap { packages.queryIntentActivities(Intent(it), 0) }
        .map { it.activityInfo.applicationInfo }
        .distinctBy { it.packageName }
        .map { IconPack(it.packageName, it.loadLabel(packages).toString(), it.loadIcon(packages).toImage(side)) }
        .sortedBy { it.label.lowercase() }
}

/** The icon pack [id], read for the apps [wanted] ([dev.kpui.examples.apps.launcher.LauncherApp.id]). */
internal class AndroidIconPack private constructor(
    val id: String,
    /** The apps it was read for; it knows nothing of any other. */
    val wanted: Set<String>,
    private val resources: Resources,
    private val filter: IconPackFilter,
) {
    /** The apps whose icons are others tomorrow. */
    val dated: Set<String> get() = filter.dated

    /** The pack's icon for the app [app] on the [day] of the month, or `null` when it has none. */
    fun iconOf(app: String, day: Int): Drawable? = filter.picturesOf(app, day).firstNotNullOfOrNull { drawable(it) }

    /**
     * [icon], of the app [app], in the pack's frame: on its back, cut by its mask and under its
     * cover. `null` when the pack has no frame.
     */
    fun framed(app: String, icon: Drawable, side: Int): Image? {
        if (!filter.hasFrame) return null
        // Of several, always the same one for an app, or its icon would change at every start.
        fun one(of: List<String>) = if (of.isEmpty()) null else drawable(of[Math.floorMod(app.hashCode(), of.size)])
        val whole = RectF(0f, 0f, side.toFloat(), side.toFloat())
        val filtered = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)

        val own = Bitmap.createBitmap(side, side, Bitmap.Config.ARGB_8888)
        val inset = side * (1f - filter.scale) / 2f
        Canvas(own).apply {
            drawBitmap(icon.toImage(side).platformImage as Bitmap, null, RectF(inset, inset, side - inset, side - inset), filtered)
            one(filter.masks)?.let { mask ->
                filtered.xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_OUT)
                drawBitmap(mask.toImage(side).platformImage as Bitmap, null, whole, filtered)
                filtered.xfermode = null
            }
        }
        val result = Bitmap.createBitmap(side, side, Bitmap.Config.ARGB_8888)
        Canvas(result).apply {
            one(filter.backs)?.let { drawBitmap(it.toImage(side).platformImage as Bitmap, null, whole, filtered) }
            drawBitmap(own, 0f, 0f, filtered)
            one(filter.covers)?.let { drawBitmap(it.toImage(side).platformImage as Bitmap, null, whole, filtered) }
        }
        return Image(side, side, result)
    }

    // A pack may name pictures it does not have, or ones that do not load.
    private fun drawable(name: String): Drawable? = try {
        val number = resources.getIdentifier(name, "drawable", id).takeIf { it != 0 } ?: resources.getIdentifier(name, "mipmap", id)
        if (number == 0) null else resources.getDrawable(number, null)
    } catch (e: Exception) {
        Log.w("kpui", "icon pack $id: no picture $name", e)
        null
    } catch (e: OutOfMemoryError) {
        // A pack's picture of any size is somebody else's; the app's own icon will do.
        Log.w("kpui", "icon pack $id: $name is too large", e)
        null
    }

    companion object {
        /** Opens the pack [id], or gives `null` when it is not there or cannot be read. */
        fun open(context: Context, id: String, wanted: Set<String>): AndroidIconPack? = try {
            val resources = context.packageManager.getResourcesForApplication(id)
            val filter = IconPackFilter(wanted)
            read(resources, id, filter)
            AndroidIconPack(id, wanted, resources, filter)
        } catch (e: Exception) {
            Log.w("kpui", "icon pack $id cannot be read", e)
            null
        }

        // Compiled in `res/xml` in most packs, as plain text in `assets` or `res/raw` in others.
        private fun read(resources: Resources, id: String, filter: IconPackFilter) {
            val compiled = resources.getIdentifier("appfilter", "xml", id)
            if (compiled != 0) return resources.getXml(compiled).use { read(it, filter) }
            val raw = resources.getIdentifier("appfilter", "raw", id)
            val stream = if (raw != 0) resources.openRawResource(raw) else resources.assets.open("appfilter.xml")
            stream.use {
                val parser = Xml.newPullParser()
                parser.setInput(it, null)
                read(parser, filter)
            }
        }

        private fun read(parser: XmlPullParser, filter: IconPackFilter) {
            while (true) {
                when (parser.next()) {
                    XmlPullParser.END_DOCUMENT -> return
                    XmlPullParser.START_TAG -> filter.add(parser.name) { parser.getAttributeValue(null, it) }
                }
            }
        }
    }
}
