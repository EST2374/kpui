package dev.kpui.examples.android

import android.Manifest
import android.app.Activity
import android.app.role.RoleManager
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import dev.kpui.Kpui
import dev.kpui.android.KpuiView
import dev.kpui.android.setKpuiContent
import dev.kpui.examples.apps.phone.PhoneModel
import dev.kpui.examples.apps.phone.PhoneTab
import dev.kpui.examples.apps.phone.PhoneView

/**
 * The phone app of APPS-ROADMAP.md: asks for contacts and calls (U1), lists the contacts (U3),
 * dials (T1) and shows the recent calls (T2).
 */
class PhoneActivity : Activity() {
    private lateinit var view: KpuiView
    private val line by lazy { AndroidLine(this) { view } }
    private val model by lazy {
        PhoneModel(AndroidAsker(this) { view }, AndroidContacts(this), line, AndroidCalls(this), AndroidDates(this), Kpui.settings("phone"))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        view = setKpuiContent { PhoneView(model) }
        dialFrom(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        dialFrom(intent)
    }

    // Another app's "dial this" (ACTION_DIAL or a tel: link) puts the number on the keypad; the
    // user places the call, as with every phone app.
    private fun dialFrom(intent: Intent?) {
        val number = intent?.data?.takeIf { it.scheme == "tel" }?.schemeSpecificPart ?: return
        model.tab = PhoneTab.Keypad
        model.dial.enter(number)
    }

    // Each time it comes to the front, since the user may have changed what it may do in the
    // system's settings meanwhile.
    override fun onResume() {
        super.onResume()
        model.resume()
        // The default phone app shows its calls as notifications, which Android 13 asks for.
        if (Build.VERSION.SDK_INT >= 33 && getSystemService(RoleManager::class.java).isRoleHeld(RoleManager.ROLE_DIALER) &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 0)
        }
    }

    override fun onDestroy() {
        model.release()
        line.release()
        super.onDestroy()
    }
}
