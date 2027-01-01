package dev.kpui.android

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.content.Context
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.drawable.Icon
import android.os.Build
import android.os.Bundle
import android.util.SizeF
import android.widget.RemoteViews
import dev.kpui.ExperimentalKpuiApi
import dev.kpui.PictureParts
import dev.kpui.Size
import dev.kpui.View
import dev.kpui.core.R
import dev.kpui.pictureParts
import kotlin.math.roundToInt

/**
 * Draws a home-screen widget of [size] logical pixels ([widgetSize]) with kpui, for
 * `AppWidgetManager.updateAppWidget`. A widget is a picture, in which nothing of kpui's runs any
 * more, so its taps are the system's: one on an element with an `id` and an `onClick` sends what
 * [tap] has for that id, and one anywhere else sends [open]. An element without a [tap] belongs to the rest.
 * The handler of `onClick` is never called.
 *
 * A screen reader reads the elements with a [tap] one by one and the texts of the rest as one,
 * with their labels as in a window (`label(...)`).
 *
 * [view] is made for the light and for the dark theme (its parameter); from Android 12 on the home
 * screen changes between the two by itself, before that it gets the one that is on now. Both
 * must have the same elements in the same places. With [themed] off it is made once, for a widget
 * that looks the same in both. As with [renderBitmap] it is one frame, and to be called on the UI
 * thread.
 *
 * [over] lies on the picture, under the taps: what Android moves by itself, such as a
 * `TextClock`. `@layout/kpui_widget` is an empty widget for the provider's `initialLayout`.
 */
@ExperimentalKpuiApi
fun renderWidget(
    context: Context,
    size: Size,
    open: PendingIntent?,
    tap: (id: Any) -> PendingIntent? = { null },
    themed: Boolean = true,
    over: RemoteViews? = null,
    view: (dark: Boolean) -> View,
): RemoteViews {
    val density = context.resources.displayMetrics.density
    val taps = HashMap<Any, PendingIntent>()
    var found: PictureParts? = null
    fun picture(dark: Boolean): Bitmap = drawOnce(size.width, size.height, density, { view(dark) }) { window ->
        if (found == null) found = window.pictureParts { key -> tap(key)?.also { taps[key] = it } != null }
    }

    val views = RemoteViews(context.packageName, R.layout.kpui_widget)
    if (!themed) {
        views.setImageViewBitmap(R.id.kpui_widget_picture, picture(false))
    } else if (Build.VERSION.SDK_INT >= 31) {
        views.setIcon(
            R.id.kpui_widget_picture, "setImageIcon", Icon.createWithBitmap(picture(false)), Icon.createWithBitmap(picture(true)),
        )
    } else {
        val night = context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK
        views.setImageViewBitmap(R.id.kpui_widget_picture, picture(night == Configuration.UI_MODE_NIGHT_YES))
    }
    val parts = found!!
    views.setContentDescription(R.id.kpui_widget_picture, parts.says)
    if (open != null) views.setOnClickPendingIntent(android.R.id.background, open)
    // Those of the picture before would stay under the new ones.
    views.removeAllViews(R.id.kpui_widget_parts)
    if (over != null) views.addView(R.id.kpui_widget_parts, over)
    for (part in parts.parts) {
        val place = RemoteViews(context.packageName, R.layout.kpui_widget_part)
        val box = part.bounds
        place.setViewPadding(
            R.id.kpui_widget_place,
            (box.x * density).roundToInt(),
            (box.y * density).roundToInt(),
            ((size.width - box.right) * density).roundToInt().coerceAtLeast(0),
            ((size.height - box.bottom) * density).roundToInt().coerceAtLeast(0),
        )
        place.setContentDescription(R.id.kpui_widget_part, part.says)
        place.setOnClickPendingIntent(R.id.kpui_widget_part, taps.getValue(part.key))
        views.addView(R.id.kpui_widget_parts, place)
    }
    return views
}

/**
 * The size the home screen gives a widget, in logical pixels, from its [options]
 * (`AppWidgetManager.getAppWidgetOptions`): the one it has while the phone is held upright.
 * [otherwise] where the home screen does not say.
 */
@ExperimentalKpuiApi
fun widgetSize(options: Bundle, otherwise: Size): Size {
    // Android 12 lists the sizes a widget may take, the upright one first; before it there are
    // the width of the one and the height of the other.
    if (Build.VERSION.SDK_INT >= 31) {
        @Suppress("DEPRECATION")
        val first = options.getParcelableArrayList<SizeF>(AppWidgetManager.OPTION_APPWIDGET_SIZES)?.firstOrNull()
        if (first != null && first.width > 0f && first.height > 0f) return Size(first.width, first.height)
    }
    val width = options.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH)
    val height = options.getInt(AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT)
    return if (width > 0 && height > 0) Size(width.toFloat(), height.toFloat()) else otherwise
}
