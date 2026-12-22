package dev.kpui.examples.android

import android.accessibilityservice.AccessibilityService
import android.content.Intent
import android.content.res.Configuration
import android.os.Build
import android.view.accessibility.AccessibilityEvent
import dev.kpui.Kpui
import dev.kpui.Subscription
import dev.kpui.examples.apps.statusbar.StatusBarSwitch

/**
 * Locks the screen for the launcher's double tap. Android lets only an accessibility service do
 * that (`GLOBAL_ACTION_LOCK_SCREEN`, Android 9 and later), so this is one, which the user turns on
 * in the system's accessibility settings. For the same reason it carries kpui's own status bar
 * ([StatusBarOverlay]) while that is turned on in the launcher's settings: only such a service may
 * draw over the system's bar. It asks for no events and reads no window content.
 */
class LockService : AccessibilityService() {
    private var bar: StatusBarOverlay? = null
    private var barSwitch: Subscription? = null

    override fun onServiceConnected() {
        connected = this
        val store = Kpui.settings(StatusBarSwitch.STORE)
        barSwitch?.cancel()
        barSwitch = StatusBarSwitch.observe(store, ::showBar)
        showBar(StatusBarSwitch.isOn(store))
    }

    private fun showBar(on: Boolean) {
        if (on == (bar != null)) return
        bar?.close()
        bar = if (on) StatusBarOverlay.open(this) else null
    }

    private fun end() {
        barSwitch?.cancel()
        barSwitch = null
        showBar(false)
        if (connected === this) connected = null
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        bar?.configurationChanged()
    }

    override fun onUnbind(intent: Intent?): Boolean {
        end()
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        end()
        super.onDestroy()
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {}

    override fun onInterrupt() {}

    companion object {
        // Android binds the service in the launcher's process while the user has it turned on.
        private var connected: LockService? = null

        /** Whether the service is on and this Android can lock the screen through it. */
        val canLock: Boolean get() = connected != null && Build.VERSION.SDK_INT >= 28

        /** Opens kpui's own panel where its status bar is shown; `false` leaves it to the system's. */
        fun openPanel(): Boolean {
            val bar = connected?.bar ?: return false
            bar.openPanel()
            return true
        }

        /** Locks the screen; does nothing while [canLock] is `false`. */
        fun lock() {
            if (Build.VERSION.SDK_INT >= 28) connected?.performGlobalAction(GLOBAL_ACTION_LOCK_SCREEN)
        }
    }
}
