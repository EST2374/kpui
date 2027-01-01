package dev.kpui.examples.keyboard.android

import android.app.Activity
import android.os.Bundle
import dev.kpui.android.setKpuiContent
import dev.kpui.examples.keyboard.KeySound
import dev.kpui.examples.keyboard.KeyboardSettingsView
import dev.kpui.examples.statusbar.StatusBarTeller

/**
 * The keyboard's settings (W10): its language, the height of its keys and the words it learned.
 * It runs in the keyboard's process, beside the service, and shares its model, so a change is in
 * the keys at once and a forgotten word is not written back by the keyboard. Opened by the key
 * among the keyboard's last signs, from the launcher, from kpui Settings and from Android's list
 * of keyboards.
 */
class KeyboardSettingsActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Only the colour of this page, for kpui's own status bar above it.
        StatusBarTeller.start(application)
        val model = KeyboardService.keyboardModel(this)
        // An app of kpui's may have been installed since the keyboard started.
        KeyboardService.appsLook?.ask()
        setKpuiContent {
            KeyboardSettingsView(
                model,
                onTick = { window.decorView.playTick(it) },
                onSound = { playKeySound(KeySound.Key) },
                onClose = ::finish,
            )
        }
    }
}
