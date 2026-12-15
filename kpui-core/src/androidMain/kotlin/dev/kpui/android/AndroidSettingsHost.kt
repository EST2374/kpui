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
 * [dev.kpui.Kpui.settingsHost] is one of these from the process's start on; make one yourself
 * only for another context.
 */
@ExperimentalKpuiApi
class AndroidSettingsHost(context: Context) : SettingsHost {
    private val context: Context = context.applicationContext ?: context

    private fun preferences(name: String): SharedPreferences = context.getSharedPreferences(name, Context.MODE_PRIVATE)

    override fun read(name: String): Map<String, String> {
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
        preferences(name).edit().apply { if (value == null) remove(key) else putString(key, value) }.apply()
    }
}
