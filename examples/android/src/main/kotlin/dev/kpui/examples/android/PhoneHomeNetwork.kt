package dev.kpui.examples.android

import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import dev.kpui.backend.HomeNetwork

/**
 * Android 17's permission for the devices in the user's own network ("Nearby devices"), which a
 * kpui server at home (`phoneBackend`) and a project on a computer ([EditorActivity]) need.
 */
class PhoneHomeNetwork private constructor(private val context: Context) : HomeNetwork {
    override val permission = "android.permission.ACCESS_LOCAL_NETWORK"
    override val allowed: Boolean get() = context.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED

    companion object {
        /** `null` before Android 17, which does not guard that network. */
        fun of(context: Context): PhoneHomeNetwork? =
            if (Build.VERSION.SDK_INT >= 37) PhoneHomeNetwork(context.applicationContext) else null
    }
}
