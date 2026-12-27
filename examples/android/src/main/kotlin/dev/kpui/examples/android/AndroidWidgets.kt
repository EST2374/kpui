package dev.kpui.examples.android

import android.app.Activity
import android.appwidget.AppWidgetHost
import android.appwidget.AppWidgetHostView
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProviderInfo
import android.content.ActivityNotFoundException
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Build
import android.view.View
import android.widget.FrameLayout
import android.widget.RemoteViews
import dev.kpui.Image
import android.os.Bundle
import android.util.SizeF
import dev.kpui.android.KpuiView
import dev.kpui.examples.apps.launcher.LauncherModel
import dev.kpui.examples.apps.launcher.LauncherWidgets
import dev.kpui.examples.apps.launcher.WidgetInfo
import dev.kpui.examples.apps.launcher.WidgetProvider
import kotlin.math.abs
import kotlin.math.ceil

/**
 * Android's app widgets on the launcher's home screen (H8): an [AppWidgetHost] of its own makes
 * them, and each one's [AppWidgetHostView] is a platform view (K2) of [view], under the key
 * [LauncherModel.widgetKey]. A widget's id for the launcher is `app-` and its app widget id.
 *
 * Binding a widget needs the user's permission the first time: [create] asks for it with
 * Android's own dialog (`ACTION_APPWIDGET_BIND`) and then starts the widget's configuration, if
 * it has one; the activity hands both results to [onActivityResult].
 */
class AndroidWidgets(private val activity: Activity, state: Bundle?) : LauncherWidgets {
    private val manager = AppWidgetManager.getInstance(activity)
    private val host = Host(activity)

    /** Told when widgets may have gone with their app. */
    var onGone: (() -> Unit)? = null

    // Read each time: the activity lives on when the user picks another display size.
    private val density get() = activity.resources.displayMetrics.density
    private val iconSide get() = (36 * density).toInt()

    /** The view that shows the widgets; set once the activity has it. */
    var view: KpuiView? = null
        set(value) {
            field = value
            show(shown)
        }

    // The widgets the home screen has, their views, and whether ids that the layout lost (a
    // crash between binding and saving) were freed yet.
    private var shown: Set<String> = emptySet()
    private val views = HashMap<String, AppWidgetHostView>()
    private var orphansFreed = false

    // The widget being made: its app widget id, its provider and who waits for it. The last is
    // gone where Android ended the launcher behind the widget's settings, which then answer the
    // next one: onKeptMade takes the widget there, with the page it was picked on.
    private var pendingId = state?.getInt(PENDING_ID, -1) ?: -1
    private var pendingProvider = state?.getString(PENDING_PROVIDER).orEmpty()
    private val pendingPage = state?.getInt(PENDING_PAGE) ?: 0
    private var pendingDone: ((String?) -> Unit)? = null

    /** Who takes a widget that a launcher before this one asked for: its id, its provider's and the page. */
    var onKeptMade: ((id: String, provider: String, page: Int) -> Unit)? = null

    /** Keeps the widget being made, picked on [page], for the next launcher if Android ends this one. */
    fun save(state: Bundle, page: Int) {
        if (pendingId < 0) return
        state.putInt(PENDING_ID, pendingId)
        state.putString(PENDING_PROVIDER, pendingProvider)
        state.putInt(PENDING_PAGE, if (pendingDone != null) page else pendingPage)
    }

    fun startListening() = host.startListening()

    fun stopListening() = host.stopListening()

    override fun providers(): List<WidgetProvider> {
        val packages = activity.packageManager
        return manager.installedProviders.filter { info -> shownInPicker(info) }.map { info ->
            val app = try {
                packages.getApplicationLabel(packages.getApplicationInfo(info.provider.packageName, 0)).toString()
            } catch (e: Exception) {
                info.provider.packageName
            }
            WidgetProvider(
                id = info.provider.flattenToString(),
                label = info.loadLabel(packages),
                app = app,
                rows = rowsOf(info),
                icon = info.loadIcon(activity, activity.resources.displayMetrics.densityDpi)?.toImage(iconSide),
                cols = colsOf(info),
            )
        }
    }

    /**
     * Whether [info] belongs in the picker: a home screen widget its app does not hide there.
     * Samsung's weather app has a hidden copy of each widget, which doubled the list.
     */
    private fun shownInPicker(info: AppWidgetProviderInfo): Boolean {
        if (info.widgetCategory and AppWidgetProviderInfo.WIDGET_CATEGORY_HOME_SCREEN == 0) return false
        return Build.VERSION.SDK_INT < 28 || info.widgetFeatures and AppWidgetProviderInfo.WIDGET_FEATURE_HIDE_FROM_PICKER == 0
    }

    /** How many rows of a page [info]'s widget takes: what it asks for from Android 12 on, else by its height. */
    private fun rowsOf(info: AppWidgetProviderInfo): Int {
        val rows = if (Build.VERSION.SDK_INT >= 31 && info.targetCellHeight > 0) {
            info.targetCellHeight
        } else {
            ceil(info.minHeight / density / ROW_DP).toInt()
        }
        return rows.coerceIn(1, LauncherModel.ROWS)
    }

    /**
     * How many columns [info]'s widget takes: what it asks for from Android 12 on (a 2×2 stands
     * beside apps), else the page's width, as older widgets' least widths say little.
     */
    private fun colsOf(info: AppWidgetProviderInfo): Int {
        val cols = if (Build.VERSION.SDK_INT >= 31 && info.targetCellWidth > 0) info.targetCellWidth else LauncherModel.COLUMNS
        return cols.coerceIn(1, LauncherModel.COLUMNS)
    }

    override fun create(provider: WidgetProvider, done: (String?) -> Unit) {
        val component = ComponentName.unflattenFromString(provider.id) ?: return done(null)
        cancelPending()
        val id = host.allocateAppWidgetId()
        pendingId = id
        pendingProvider = provider.id
        pendingDone = done
        if (manager.bindAppWidgetIdIfAllowed(id, component)) {
            configure(id)
        } else {
            // The system asks the user; the answer comes to onActivityResult.
            val intent = Intent(AppWidgetManager.ACTION_APPWIDGET_BIND)
                .putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, id)
                .putExtra(AppWidgetManager.EXTRA_APPWIDGET_PROVIDER, component)
            try {
                activity.startActivityForResult(intent, REQUEST_BIND)
            } catch (e: ActivityNotFoundException) {
                // A system that cannot ask: the widget is not made.
                finish(false)
            }
        }
    }

    /**
     * Starts the configuration of the bound widget [id] if it needs one; otherwise it is done.
     * A widget whose configuration is optional is placed at once, as Android's own launcher does:
     * Samsung's weather editor answers "cancelled" even to its save button, which lost the widget.
     */
    private fun configure(id: Int) {
        val info = manager.getAppWidgetInfo(id)
        val optional = Build.VERSION.SDK_INT >= 31 &&
            info != null && info.widgetFeatures and AppWidgetProviderInfo.WIDGET_FEATURE_CONFIGURATION_OPTIONAL != 0
        if (info?.configure == null || optional) {
            finish(true)
            return
        }
        try {
            host.startAppWidgetConfigureActivityForResult(activity, id, 0, REQUEST_CONFIGURE, null)
        } catch (e: RuntimeException) {
            // Not exported or gone: the widget is not made.
            tell(activity, "This widget cannot be set up. Its app may have been removed or turned off")
            finish(false)
        }
    }

    /** What the bind dialog or the configuration answered; returns whether it was one of those. */
    fun onActivityResult(requestCode: Int, resultCode: Int): Boolean {
        if (requestCode == REQUEST_RECONFIGURE) return true
        if (requestCode != REQUEST_BIND && requestCode != REQUEST_CONFIGURE) return false
        if (pendingId < 0) return true
        when {
            resultCode != Activity.RESULT_OK -> finish(false)
            requestCode == REQUEST_BIND -> configure(pendingId)
            else -> finish(true)
        }
        return true
    }

    private fun finish(made: Boolean) {
        val id = pendingId
        val done = pendingDone
        pendingId = -1
        pendingDone = null
        if (!made) host.deleteAppWidgetId(id)
        if (done != null) done(if (made) PREFIX + id else null)
        else if (made) onKeptMade?.invoke(PREFIX + id, pendingProvider, pendingPage)
    }

    private fun cancelPending() {
        if (pendingId >= 0) finish(false)
    }

    override fun describe(id: String): WidgetInfo? {
        val info = appWidgetId(id)?.let { manager.getAppWidgetInfo(it) } ?: return null
        val reconfigurable = Build.VERSION.SDK_INT >= 28 &&
            info.widgetFeatures and AppWidgetProviderInfo.WIDGET_FEATURE_RECONFIGURABLE != 0
        // An app that names no least size for resizing means the one it asks for at first.
        fun least(resized: Int, asked: Int) = (if (resized > 0) minOf(resized, asked) else asked) / density
        return WidgetInfo(
            info.loadLabel(activity.packageManager),
            configurable = info.configure != null && reconfigurable,
            resizesWide = info.resizeMode and AppWidgetProviderInfo.RESIZE_HORIZONTAL != 0,
            resizesHigh = info.resizeMode and AppWidgetProviderInfo.RESIZE_VERTICAL != 0,
            leastWidth = least(info.minResizeWidth, info.minWidth),
            leastHeight = least(info.minResizeHeight, info.minHeight),
        )
    }

    override fun preview(provider: WidgetProvider): Image? {
        val component = ComponentName.unflattenFromString(provider.id) ?: return null
        val info = manager.installedProviders.firstOrNull { it.provider == component } ?: return null
        val metrics = activity.resources.displayMetrics
        val width = (metrics.widthPixels - (88 * density).toInt()) * provider.cols / LauncherModel.COLUMNS
        val height = (provider.rows * ROW_DP * density).toInt()
        // Android 12's preview is the widget's own layout, as its launcher shows it; older apps
        // give a picture.
        if (Build.VERSION.SDK_INT >= 31 && info.previewLayout != 0) {
            try {
                val frame = FrameLayout(activity)
                val view = RemoteViews(component.packageName, info.previewLayout).apply(activity, frame)
                view.measure(
                    View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY),
                )
                view.layout(0, 0, width, height)
                val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
                view.draw(Canvas(bitmap))
                return Image(width, height, bitmap)
            } catch (e: RuntimeException) {
                // A layout that does not inflate outside its widget: try the picture.
            }
        }
        val drawable = info.loadPreviewImage(activity, metrics.densityDpi) ?: return null
        val w = drawable.intrinsicWidth.takeIf { it > 0 } ?: return null
        val h = drawable.intrinsicHeight.takeIf { it > 0 } ?: return null
        val bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        drawable.setBounds(0, 0, w, h)
        drawable.draw(Canvas(bitmap))
        return Image(w, h, bitmap)
    }

    override fun configure(id: String) {
        val appWidgetId = appWidgetId(id) ?: return
        // Only the host may start a widget's settings (they are not exported). What they answer
        // does not matter: the widget is placed already and applies its settings itself.
        try {
            host.startAppWidgetConfigureActivityForResult(activity, appWidgetId, 0, REQUEST_RECONFIGURE, null)
        } catch (e: RuntimeException) {
            tell(activity, "This widget's settings cannot be opened")
        }
    }

    override fun show(ids: Set<String>) {
        shown = ids
        val target = view ?: return
        if (!orphansFreed && Build.VERSION.SDK_INT >= 26) {
            orphansFreed = true
            val known = ids.mapNotNull { appWidgetId(it) }.toSet()
            for (id in host.appWidgetIds) if (id !in known && id != pendingId) host.deleteAppWidgetId(id)
        }
        for (id in views.keys - ids) views.remove(id)?.let { target.removePlatformView(LauncherModel.widgetKey(id)) }
        for (id in ids) {
            if (id in views) continue
            val appWidgetId = appWidgetId(id) ?: continue
            val info = manager.getAppWidgetInfo(appWidgetId) ?: continue
            val hostView = host.createView(activity, appWidgetId, info)
            // The widget lays itself out for the size it gets; it hears of it when the box changes.
            hostView.addOnLayoutChangeListener(SizeTeller(hostView))
            views[id] = hostView
            target.addPlatformView(LauncherModel.widgetKey(id), hostView)
        }
    }

    /**
     * Tells [view]'s app the size of its box, once that has settled. Each time asks the system
     * twice, waits for the answers and has it wake the app: never while something moves
     * (FEEDBACK.md, launcher 237).
     */
    private inner class SizeTeller(private val view: AppWidgetHostView) : View.OnLayoutChangeListener, Runnable {
        private var toldWidth = 0
        private var toldHeight = 0

        override fun onLayoutChange(v: View, left: Int, top: Int, right: Int, bottom: Int, oldLeft: Int, oldTop: Int, oldRight: Int, oldBottom: Int) {
            if (right - left == oldRight - oldLeft && bottom - top == oldBottom - oldTop) return
            view.removeCallbacks(this)
            view.postDelayed(this, SETTLED_MILLIS)
        }

        override fun run() {
            val width = view.width
            val height = view.height
            // A pixel more or less is no size to draw anew for.
            if (abs(width - toldWidth) <= 1 && abs(height - toldHeight) <= 1) return
            toldWidth = width
            toldHeight = height
            tellSize(view, width / density, height / density)
        }
    }

    /**
     * Has the widget [id] of this app draw itself, with the message Android sends for that. When
     * the app is updated Android empties its widgets and asks them to draw, but that message is
     * lost where the launcher is this very app: Android stops the home screen's process for the
     * update, more than once, and the message goes with it. The widget then stayed empty until
     * its next half hour (FEEDBACK.md, launcher 237).
     */
    private fun askToDraw(id: Int, provider: ComponentName) {
        activity.sendBroadcast(
            Intent(AppWidgetManager.ACTION_APPWIDGET_UPDATE)
                .setComponent(provider)
                .putExtra(AppWidgetManager.EXTRA_APPWIDGET_IDS, intArrayOf(id)),
        )
    }

    /** The host, whose views notice when they have nothing to show. */
    private inner class Host(context: Context) : AppWidgetHost(context, HOST_ID) {
        override fun onCreateView(context: Context, id: Int, info: AppWidgetProviderInfo?): AppWidgetHostView = HostView(context)

        // Android says when widgets go with their app, a moment after the launcher heard that the
        // app is gone. Android 11 names the widget, earlier ones only say that some app's changed.
        override fun onAppWidgetRemoved(id: Int) {
            onGone?.invoke()
        }

        override fun onProvidersChanged() {
            onGone?.invoke()
        }
    }

    /**
     * A widget's view that asks a widget of this app to draw itself whenever Android has nothing
     * for it: once it was made, and after each update of the app, whatever became of the message
     * the system sends. Other apps are asked by Android and get theirs.
     */
    private inner class HostView(context: Context) : AppWidgetHostView(context), Runnable {
        override fun updateAppWidget(views: RemoteViews?) {
            super.updateAppWidget(views)
            removeCallbacks(this)
            // A moment later: a drawing of its own may be on its way, and an update of the app
            // tells of its new providers one after the other.
            if (views == null) postDelayed(this, EMPTY_MILLIS)
        }

        override fun run() {
            val provider = appWidgetInfo?.provider ?: return
            if (provider.packageName == context.packageName) askToDraw(appWidgetId, provider)
        }
    }

    private fun tellSize(view: AppWidgetHostView, width: Float, height: Float) {
        if (Build.VERSION.SDK_INT >= 31) {
            view.updateAppWidgetSize(Bundle(), listOf(SizeF(width, height)))
        } else {
            @Suppress("DEPRECATION")
            view.updateAppWidgetSize(null, width.toInt(), height.toInt(), width.toInt(), height.toInt())
        }
    }

    override fun delete(id: String) {
        val appWidgetId = appWidgetId(id) ?: return
        views.remove(id)?.let { view?.removePlatformView(LauncherModel.widgetKey(id)) }
        host.deleteAppWidgetId(appWidgetId)
    }

    private fun appWidgetId(id: String): Int? = if (id.startsWith(PREFIX)) id.removePrefix(PREFIX).toIntOrNull() else null

    private companion object {
        /** The host's own id, which keeps its widgets apart from other hosts' in this app ("kp"). */
        const val HOST_ID = 0x6B70

        /** How long a widget of this app may have nothing to show before it is asked to draw. */
        const val EMPTY_MILLIS = 1_000L
        const val PREFIX = "app-"
        const val REQUEST_BIND = 0x6B71
        const val REQUEST_CONFIGURE = 0x6B72
        const val PENDING_ID = "widget-id"
        const val PENDING_PROVIDER = "widget-provider"
        const val PENDING_PAGE = "widget-page"
        const val REQUEST_RECONFIGURE = 0x6B73

        /** How long a widget's box must have kept its size before the widget's app hears of it. */
        const val SETTLED_MILLIS = 150L

        /** How tall a widget's row is taken to be, for one that does not say in cells. */
        const val ROW_DP = 90f
    }
}
