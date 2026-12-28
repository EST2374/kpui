package dev.kpui.examples.android

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.provider.Settings
import dev.kpui.examples.apps.settings.LockShortcut
import org.json.JSONObject

/**
 * The two shortcuts at the bottom of Samsung's lock screen, which One UI keeps as JSON in the
 * system table (`lock_application_shortcut`): `{"leftShortcut": {"component": ..., "enable":
 * true}, "rightShortcut": ..., "version": "1.0"}`. Any app may read it; writing it is a key
 * Android lets no ordinary app put into that table, so a shell writes what [with] makes.
 */
internal object LockShortcuts {
    const val KEY = "lock_application_shortcut"
    private const val LEFT = "leftShortcut"
    private const val RIGHT = "rightShortcut"

    /** The value on this phone, `null` on one that is not Samsung's or cannot be read. */
    fun current(context: Context): String? = try {
        Settings.System.getString(context.contentResolver, KEY)?.takeIf { it.isNotBlank() }
    } catch (e: Exception) {
        null
    }

    /** What the [left] or right shortcut of [value] opens, a [LockShortcut] place. */
    fun read(value: String?, left: Boolean, packageName: String): Int? {
        val side = parse(value)?.optJSONObject(if (left) LEFT else RIGHT) ?: return null
        val component = side.optString("component")
        return when {
            !side.optBoolean("enable", true) || component.isEmpty() -> LockShortcut.NONE
            component == phone(packageName).flattenToString() -> LockShortcut.PHONE
            component == camera(packageName).flattenToString() -> LockShortcut.CAMERA
            else -> LockShortcut.OTHER
        }
    }

    /**
     * [value] with the [left] or right shortcut set to [place] ([LockShortcut.PHONE],
     * [LockShortcut.CAMERA] or [LockShortcut.NONE]); the other side and whatever else One UI
     * keeps there stay. `null` for [LockShortcut.OTHER], which is the maker's page to choose.
     */
    fun with(value: String?, left: Boolean, place: Int, packageName: String): String? {
        val component = when (place) {
            LockShortcut.PHONE -> phone(packageName)
            LockShortcut.CAMERA -> camera(packageName)
            LockShortcut.NONE -> null
            else -> return null
        }
        val all = parse(value) ?: JSONObject().put("version", "1.0")
        val name = if (left) LEFT else RIGHT
        val side = all.optJSONObject(name) ?: JSONObject()
        // "Nothing" keeps the app that was there, switched off, as One UI's own page does.
        if (component != null) side.put("component", component.flattenToString())
        side.put("enable", component != null)
        all.put(name, side)
        return all.toString()
    }

    /** The maker's page where any app can be chosen; on Samsung's the lock screen's settings. */
    fun pages(): List<Intent> = listOf(
        Intent().setComponent(ComponentName("com.android.settings", "com.android.settings.Settings\$LockscreenSettingsActivity")),
        Intent(Settings.ACTION_SECURITY_SETTINGS),
    )

    private fun phone(packageName: String) = ComponentName(packageName, PhoneActivity::class.java.name)

    private fun camera(packageName: String) = ComponentName(packageName, CameraActivity::class.java.name)

    private fun parse(value: String?): JSONObject? = try {
        value?.let(::JSONObject)
    } catch (e: Exception) {
        null
    }
}
