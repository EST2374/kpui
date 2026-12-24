package dev.kpui.examples.android

import android.app.role.RoleManager
import android.content.ActivityNotFoundException
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.content.pm.ResolveInfo
import android.net.Uri
import android.os.Build
import android.provider.AlarmClock
import android.provider.MediaStore
import android.provider.Settings
import android.provider.Telephony
import android.telecom.TelecomManager
import android.view.inputmethod.InputMethodManager
import dev.kpui.Image
import dev.kpui.examples.apps.launcher.AppJob
import dev.kpui.examples.apps.launcher.LauncherApp

/**
 * Which apps on this phone can do an [AppJob], and what Android has for those it decides: the
 * launcher's page "Your apps" (AppChoices). An app counts when it answers the intent Android
 * has for the job; [NAMED] adds the phone makers' apps that answer none.
 *
 * [icon] draws an app's picture; [installed] are the apps with an icon in the launcher.
 */
internal class JobApps(
    private val context: Context,
    private val installed: () -> List<LauncherApp>,
    private val icon: (ResolveInfo) -> Image,
) {
    private val packages = context.packageManager

    fun appsFor(job: AppJob): List<LauncherApp> = when (job) {
        // Neither has to have an icon in the launcher.
        AppJob.Home -> homes()
        AppJob.Keyboard -> keyboards()
        else -> {
            val all = installed()
            val ours = OURS.getValue(job)
            val kpui = all.filter { app -> componentOf(app)?.let { isKpui(it.packageName) && it.className.endsWith(".$ours") } == true }
            val answers = intentsFor(job).flatMap { packages.queryIntentActivities(it, 0) }.map { it.activityInfo }
            val others = (answers.map { it.packageName to it.name } + NAMED[job].orEmpty().map { it to "" })
                .filter { (pkg, _) -> !isKpui(pkg) }
                .mapNotNull { (pkg, activity) ->
                    // The activity that answers, where it has an icon: one package may hold the
                    // phone and the contacts. Else the package's first.
                    all.firstOrNull { it.id == ComponentName(pkg, activity).flattenToString() } ?: all.firstOrNull { componentOf(it)?.packageName == pkg }
                }
                .distinct()
            others.sortedByDescending { cameWithPhone(it) } + kpui
        }
    }

    fun isKpui(app: LauncherApp): Boolean = componentOf(app)?.let { isKpui(it.packageName) } == true

    /** The id, among [appsFor], of the app that Android lets do [job]. */
    fun systemChoice(job: AppJob): String? {
        val pkg = when (job) {
            AppJob.Home -> packages.resolveActivity(HOME, PackageManager.MATCH_DEFAULT_ONLY)?.activityInfo?.packageName
            AppJob.Phone -> context.getSystemService(TelecomManager::class.java)?.defaultDialerPackage
            AppJob.Messages -> Telephony.Sms.getDefaultSmsPackage(context)
            AppJob.Keyboard -> return Settings.Secure.getString(context.contentResolver, Settings.Secure.DEFAULT_INPUT_METHOD)
                ?.let { ComponentName.unflattenFromString(it)?.flattenToString() }
            else -> null
        } ?: return null
        return appsFor(job).firstOrNull { componentOf(it)?.packageName == pkg }?.id
    }

    /** Whether Android's question can be asked: an app may ask for itself only. */
    fun canAskFor(job: AppJob, app: LauncherApp): Boolean {
        if (Build.VERSION.SDK_INT < 29 || componentOf(app)?.packageName != context.packageName) return false
        return context.getSystemService(RoleManager::class.java)?.isRoleAvailable(job.role ?: return false) == true
    }

    /** Android's page, or for the keyboard its list, where the user chooses the app for [job]. */
    fun openSystemChoice(job: AppJob) {
        if (job == AppJob.Keyboard) {
            val keyboards = context.getSystemService(InputMethodManager::class.java)
            // The list has only the keyboards that are turned on, which the user does first.
            if (keyboards.enabledInputMethodList.any { isKpui(it.packageName) }) {
                keyboards.showInputMethodPicker()
                return
            }
        }
        startFirst(
            context,
            Intent(
                when (job) {
                    AppJob.Home -> Settings.ACTION_HOME_SETTINGS
                    AppJob.Keyboard -> Settings.ACTION_INPUT_METHOD_SETTINGS
                    else -> Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS
                },
            ),
            Intent(Settings.ACTION_SETTINGS),
        )
    }

    /** Opens [app], which the user chose for [job], at what [action] shows where it answers that. */
    fun open(app: LauncherApp, action: Intent? = null): Boolean {
        val component = componentOf(app) ?: return false
        val start = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER).setComponent(component)
        val there = when {
            action == null -> null
            // This APK holds more than one app that could answer.
            isKpui(component.packageName) -> Intent(action).setComponent(component)
            else -> Intent(action).setPackage(component.packageName)
        }
        return startFirst(context, *listOfNotNull(there, start).toTypedArray())
    }

    private fun homes(): List<LauncherApp> =
        packages.queryIntentActivities(HOME, 0)
            // Android's stand-in for a phone without a home screen, below every real one.
            .filter { it.priority >= 0 }
            .sortedByDescending { it.activityInfo.applicationInfo.flags and ApplicationInfo.FLAG_SYSTEM != 0 }
            .map(::appOf)

    private fun keyboards(): List<LauncherApp> =
        context.getSystemService(InputMethodManager::class.java).inputMethodList
            .sortedByDescending { it.serviceInfo.applicationInfo.flags and ApplicationInfo.FLAG_SYSTEM != 0 }
            .map { method ->
                val id = method.component.flattenToString()
                LauncherApp(id, method.loadLabel(packages).toString(), hueOf(id), icon(ResolveInfo().apply { serviceInfo = method.serviceInfo }))
            }

    private fun appOf(info: ResolveInfo): LauncherApp {
        val id = ComponentName(info.activityInfo.packageName, info.activityInfo.name).flattenToString()
        return LauncherApp(id, info.loadLabel(packages).toString(), hueOf(id), icon(info))
    }

    private fun intentsFor(job: AppJob): List<Intent> = when (job) {
        AppJob.Phone -> listOf(Intent(Intent.ACTION_DIAL))
        AppJob.Messages -> listOf(Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:")))
        AppJob.Clock -> listOf(Intent(AlarmClock.ACTION_SHOW_ALARMS))
        AppJob.Calendar -> listOf(main(Intent.CATEGORY_APP_CALENDAR))
        AppJob.Camera -> listOf(Intent(MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA))
        AppJob.Photos -> listOf(main(Intent.CATEGORY_APP_GALLERY))
        AppJob.Maps -> listOf(main(Intent.CATEGORY_APP_MAPS))
        AppJob.Weather -> if (Build.VERSION.SDK_INT >= 34) listOf(main(Intent.CATEGORY_APP_WEATHER)) else emptyList()
        AppJob.Notes -> if (Build.VERSION.SDK_INT >= 34) listOf(Intent(Intent.ACTION_CREATE_NOTE)) else emptyList()
        AppJob.Files -> if (Build.VERSION.SDK_INT >= 29) listOf(main(Intent.CATEGORY_APP_FILES)) else emptyList()
        AppJob.Calculator -> listOf(main(Intent.CATEGORY_APP_CALCULATOR))
        AppJob.Home, AppJob.Keyboard -> emptyList()
    }

    private fun main(category: String) = Intent(Intent.ACTION_MAIN).addCategory(category)

    private fun cameWithPhone(app: LauncherApp): Boolean = try {
        packages.getApplicationInfo(componentOf(app)?.packageName ?: "", 0).flags and ApplicationInfo.FLAG_SYSTEM != 0
    } catch (e: PackageManager.NameNotFoundException) {
        false
    }

    private fun isKpui(pkg: String) = pkg == context.packageName || pkg == TEST_BUILD || pkg.startsWith("dev.kpui.")

    private fun componentOf(app: LauncherApp): ComponentName? = ComponentName.unflattenFromString(app.id)

    private fun hueOf(id: String) = (id.hashCode() and 0xFFFF) % 360f

    private companion object {
        val HOME: Intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)

        /** The development APK, which holds every app. */
        const val TEST_BUILD = "dev.kpui.examples.gallery"

        /** The activity of kpui's app for each job, the same in the development APK and in a released app. */
        val OURS = mapOf(
            AppJob.Phone to "PhoneActivity", AppJob.Messages to "MessagesActivity", AppJob.Clock to "ClockActivity",
            AppJob.Calendar to "CalendarActivity", AppJob.Camera to "CameraActivity", AppJob.Photos to "GalleryActivity",
            AppJob.Maps to "MapsActivity", AppJob.Weather to "WeatherActivity", AppJob.Notes to "NotesActivity",
            AppJob.Files to "FilesActivity", AppJob.Calculator to "CalculatorActivity",
        )

        /** Common apps that answer no intent of their job's (or do so only on newer versions of Android). */
        val NAMED = mapOf(
            AppJob.Weather to listOf("com.sec.android.daemonapp", "com.google.android.apps.weather"),
            AppJob.Notes to listOf("com.samsung.android.app.notes", "com.google.android.keep"),
            AppJob.Files to listOf("com.sec.android.app.myfiles", "com.google.android.apps.nbu.files"),
            AppJob.Calculator to listOf("com.sec.android.app.popupcalculator", "com.google.android.calculator"),
            AppJob.Photos to listOf("com.sec.android.gallery3d", "com.google.android.apps.photos"),
            AppJob.Maps to listOf("com.google.android.apps.maps"),
        )
    }
}
