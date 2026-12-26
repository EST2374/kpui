package dev.kpui.android

import android.content.Context
import android.content.SharedPreferences
import dev.kpui.ExperimentalKpuiApi
import dev.kpui.SettingsHost

/**
 * Keeps [dev.kpui.SettingsStore] in the app's `SharedPreferences`, one file per store name:
 * `Kpui.settings` in `settings`, `Kpui.settings("notes")` in `notes`. An app that kept
 * preferences of that name before finds them again; values of another type than text (an
 * `Int` written with `putInt`) are read as their text. Writes go to the disk in the background
 * (`apply`), which Android finishes before the process may end.
 *
 * [dev.kpui.Kpui.settingsHost] is one of these from the start of the app's main process on; make
 * one yourself only for another context, or for a further process.
 *
 * **An app with several processes** (`android:process` in its manifest): `SharedPreferences` kept
 * by two processes overwrite each other's values. In a process other than the main one this host
 * therefore reads and writes through the main one, and a store there hears of a change made
 * anywhere in the app, as [dev.kpui.SettingsStore.observe] promises. Android hands a context to
 * kpui only in the main process, so name the host where every process starts:
 *
 * ```
 * class MyApplication : Application() {
 *     override fun onCreate() {
 *         super.onCreate()
 *         Kpui.settingsHost = AndroidSettingsHost(this)
 *     }
 * }
 * ```
 */
@ExperimentalKpuiApi
class AndroidSettingsHost(context: Context) : SettingsHost {
    private val context: Context = context.applicationContext ?: context

    // Asked late: a host made in `Application.attachBaseContext` comes before the providers.
    private val main: SettingsProcesses? by lazy { SettingsProcesses.of(this.context) }

    private fun preferences(name: String): SharedPreferences = context.getSharedPreferences(name, Context.MODE_PRIVATE)

    // Without an answer from the main process its file is read as it is: a setting that was just
    // changed may be missing, everything else is there.
    override fun read(name: String): Map<String, String> = main?.read(name) ?: readFile(name)

    private fun readFile(name: String): Map<String, String> {
        val values = HashMap<String, String>()
        for ((key, value) in preferences(name).all) {
            when (value) {
                null -> {}
                is Set<*> -> values[key] = value.joinToString("\n")
                else -> values[key] = value.toString()
            }
        }
        return values
    }

    override fun write(name: String, key: String, value: String?) {
        if (main?.write(name, key, value) == true) return
        preferences(name).edit().apply { if (value == null) remove(key) else putString(key, value) }.apply()
        if (main == null) SettingsProcesses.changed(context, name)
    }
}
