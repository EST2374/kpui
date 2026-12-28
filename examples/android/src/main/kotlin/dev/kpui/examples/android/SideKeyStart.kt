package dev.kpui.examples.android

import android.app.Activity
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.provider.Settings
import android.util.Log
import dev.kpui.Kpui
import dev.kpui.examples.apps.settings.SideKey
import dev.kpui.examples.apps.settings.SideKeyApp

/**
 * The side key, pressed twice, opening an app of kpui's. Samsung lets the key open any app
 * ("Apps"), but lists one entry per package, and all of kpui is one package, whose entry is the
 * launcher; Samsung also takes the choice from nobody but its own settings app. So the key starts
 * [LauncherActivity] as an app, and the launcher hands over to the [SideKeyApp] chosen in kpui
 * Settings. The home button never comes here: its intent says HOME.
 */
internal object SideKeyStart {
    private const val TAG = "KpuiSideKey"

    // One UI's global keys for the double press: on, what it does, and the app for "Apps".
    private const val DOUBLE_PRESS = "function_key_config_doublepress"
    private const val CHOSEN = "function_key_config_doublepress_selected_item"
    private const val APP = "function_key_config_doublepress_value"
    private const val APPS = "key_apps"

    /**
     * Whether an intent that reached the launcher is a start as an app (MAIN and LAUNCHER, not
     * HOME) that no home app sent: an icon tapped in another launcher stays the launcher, so
     * does kpui's own, which sends nothing. [referrer] is the package Android names as its sender.
     */
    fun forwards(action: String?, categories: Set<String>?, referrer: String?, homes: Set<String>, own: String): Boolean =
        action == Intent.ACTION_MAIN &&
            categories?.contains(Intent.CATEGORY_LAUNCHER) == true &&
            !categories.contains(Intent.CATEGORY_HOME) &&
            referrer != own && referrer !in homes

    /** The activity of [app]. */
    fun target(app: SideKeyApp): Class<out Activity> = when (app) {
        SideKeyApp.Camera -> CameraActivity::class.java
        SideKeyApp.Phone -> PhoneActivity::class.java
        SideKeyApp.Notes -> NotesActivity::class.java
        SideKeyApp.Clock -> ClockActivity::class.java
        SideKeyApp.Calculator -> CalculatorActivity::class.java
    }

    /** Starts the chosen app when [intent] came from the side key; `true` if it did. */
    fun handle(activity: Activity, intent: Intent?): Boolean {
        intent ?: return false
        val referrer = activity.referrer?.host
        if (!forwards(intent.action, intent.categories, referrer, homes(activity), activity.packageName)) return false
        val app = SideKey.opens(Kpui.settings(SideKey.STORE))
        Log.i(TAG, "started as an app by $referrer, opening $app")
        return try {
            activity.startActivity(Intent(activity, target(app)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            true
        } catch (e: RuntimeException) {
            Log.w(TAG, "could not open $app", e)
            false
        }
    }

    /**
     * Whether the side key starts kpui's launcher now; `null` on a phone without One UI's keys,
     * or where they cannot be read.
     */
    fun startsKpui(context: Context): Boolean? = try {
        val resolver = context.contentResolver
        val chosen = Settings.Global.getString(resolver, CHOSEN)
        if (chosen == null) null
        else Settings.Global.getInt(resolver, DOUBLE_PRESS, 0) == 1 && chosen == APPS &&
            ComponentName.unflattenFromString(Settings.Global.getString(resolver, APP).orEmpty())?.packageName == context.packageName
    } catch (e: Exception) {
        null
    }

    /** One UI's page for the double press, then its page for the side key. */
    fun pages(): List<Intent> = listOf(
        Intent().setComponent(ComponentName("com.android.settings", "com.android.settings.Settings\$FunctionKeyDoublePressSettingsActivity")),
        Intent().setComponent(ComponentName("com.android.settings", "com.android.settings.Settings\$FunctionKeySettingsActivity")),
    )

    private fun homes(context: Context): Set<String> = try {
        context.packageManager.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME), 0)
            .mapTo(HashSet()) { it.activityInfo.packageName }
    } catch (e: RuntimeException) {
        emptySet()
    }
}
