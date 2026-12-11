package dev.kpui.examples.android

import android.content.Context
import dev.kpui.examples.apps.SettingsStore

/**
 * A [SettingsStore] in the `SharedPreferences` file [name] (APPS-ROADMAP.md, U2), one per app:
 * `notes`, `gallery`, `calculator`, `phone`. Writes go to the disk in the background
 * (`apply`), which Android finishes before the process may end.
 */
class PreferencesSettings(context: Context, name: String) : SettingsStore {
    private val preferences = context.getSharedPreferences(name, Context.MODE_PRIVATE)

    override fun get(key: String): String? = preferences.getString(key, null)

    override fun set(key: String, value: String?) {
        preferences.edit().apply { if (value == null) remove(key) else putString(key, value) }.apply()
    }
}
