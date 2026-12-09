package dev.kpui.examples.android

import android.accessibilityservice.AccessibilityService
import android.content.Intent
import android.os.Build
import android.view.accessibility.AccessibilityEvent

/**
 * Locks the screen for the launcher's double tap. Android lets only an accessibility service do
 * that (`GLOBAL_ACTION_LOCK_SCREEN`, Android 9 and later), so this is one, which the user turns on
 * in the system's accessibility settings. It asks for no events and reads no window content:
 * locking is all it does.
 */
class LockService : AccessibilityService() {
    override fun onServiceConnected() {
        connected = this
    }

    override fun onUnbind(intent: Intent?): Boolean {
        if (connected === this) connected = null
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        if (connected === this) connected = null
        super.onDestroy()
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {}

    override fun onInterrupt() {}

    companion object {
        // Android binds the service in the launcher's process while the user has it turned on.
        private var connected: LockService? = null

        /** Whether the service is on and this Android can lock the screen through it. */
        val canLock: Boolean get() = connected != null && Build.VERSION.SDK_INT >= 28

        /** Locks the screen; does nothing while [canLock] is `false`. */
        fun lock() {
            if (Build.VERSION.SDK_INT >= 28) connected?.performGlobalAction(GLOBAL_ACTION_LOCK_SCREEN)
        }
    }
}
