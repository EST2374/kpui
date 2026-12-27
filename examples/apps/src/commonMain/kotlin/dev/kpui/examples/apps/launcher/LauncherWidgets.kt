package dev.kpui.examples.apps.launcher

import dev.kpui.Image

/**
 * A kind of widget the user can put on the home screen: an Android app's widget provider, or one
 * of the [SampleWidgets]. [rows] is how many rows of a page it takes when it is added.
 */
data class WidgetProvider(
    /** Names the provider to the [LauncherWidgets] that listed it (a component name on Android). */
    val id: String,
    val label: String,
    /** The app the widget belongs to. */
    val app: String,
    val rows: Int,
    val icon: Image? = null,
    /** How many of the page's columns it takes: all unless it asks for fewer. */
    val cols: Int = LauncherModel.COLUMNS,
)

/** What the launcher draws for widget [id] where its native view does not show. */
data class WidgetInfo(
    val label: String,
    /** The widget kpui draws itself, for the [SampleWidgets]; `null` for an app's widget. */
    val sample: SampleWidget? = null,
    /** Whether the widget has settings that [LauncherWidgets.configure] opens again. */
    val configurable: Boolean = false,
    /** Whether the user may give it other columns, and other rows. */
    val resizesWide: Boolean = true,
    val resizesHigh: Boolean = true,
    /** The least room it can be drawn in, in the launcher's pixels; 0 where it does not say. */
    val leastWidth: Float = 0f,
    val leastHeight: Float = 0f,
)

/** The widgets kpui draws itself, on the desktop and in the tests. */
enum class SampleWidget(val label: String, val rows: Int, val cols: Int = LauncherModel.COLUMNS) {
    Weather("Weather", 2),
    NowPlaying("Now playing", 1),

    /** Half the page's width: it stands left, in the middle or right, with apps beside it. */
    SmallWeather("Weather, small", 2, 2),

    /** One row, two columns: a quarter of the page's rows of apps keep their place beside it. */
    StripWeather("Weather, one row", 1, 2),
}

/**
 * Where the launcher's widgets come from, besides its own clock. On Android an `AppWidgetHost`
 * makes them and shows each in a native view with the key [LauncherModel.widgetKey]; the desktop
 * and the tests use [SampleWidgets]. A widget is known by the id [create] gave it, which the
 * layout saves.
 */
interface LauncherWidgets {
    /** The widgets that can be added, for the picker. */
    fun providers(): List<WidgetProvider>

    /**
     * Makes a widget of [provider] and calls [done] with its id, or with `null` if none was made.
     * On Android that may take the user's answer first: allowing the launcher to bind the
     * widget, and the widget's own configuration.
     */
    fun create(provider: WidgetProvider, done: (String?) -> Unit)

    /** What widget [id] is, or `null` if it is not one of this host's (any more). */
    fun describe(id: String): WidgetInfo?

    /**
     * The widgets the home screen has now, after it loaded and after every change. A host with
     * native views makes the views of new ones and drops those of the others.
     */
    fun show(ids: Set<String>) {}

    /** Widget [id] left the home screen for good: the host frees it. */
    fun delete(id: String) {}

    /**
     * Opens the settings of widget [id] again, if [WidgetInfo.configurable] says it has some.
     * The widget applies them itself; the layout does not change.
     */
    fun configure(id: String) {}

    /** What a widget of [provider] looks like, for the picker, or `null` if nothing says. */
    fun preview(provider: WidgetProvider): Image? = null
}

/**
 * Widgets that kpui draws itself ([SampleWidget]): on the desktop, in the tests and in the
 * screenshots, in the same cells an Android widget takes.
 */
class SampleWidgets : LauncherWidgets {
    // The next number for an id; ids already on the home screen are not given out again.
    private var next = 1

    override fun providers(): List<WidgetProvider> =
        SampleWidget.entries.map { WidgetProvider(PREFIX + it.name, it.label, "kpui", it.rows, cols = it.cols) }

    override fun create(provider: WidgetProvider, done: (String?) -> Unit) {
        val kind = SampleWidget.entries.firstOrNull { PREFIX + it.name == provider.id }
        done(kind?.let { PREFIX + it.name + "-" + next++ })
    }

    override fun describe(id: String): WidgetInfo? {
        val kind = SampleWidget.entries.firstOrNull { id.startsWith(PREFIX + it.name + "-") } ?: return null
        return WidgetInfo(kind.label, kind)
    }

    override fun show(ids: Set<String>) {
        for (id in ids) {
            val number = id.substringAfterLast('-').toIntOrNull() ?: continue
            if (number >= next) next = number + 1
        }
    }

    private companion object {
        const val PREFIX = "sample-"
    }
}
