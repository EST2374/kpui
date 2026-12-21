package dev.kpui.examples.android

import android.app.Activity
import android.os.Bundle
import dev.kpui.android.setKpuiContent
import dev.kpui.examples.apps.keyboard.KeyboardSettingsView

/**
 * The keyboard's settings (W10): the height of its keys and the words it learned. It runs in
 * the keyboard's own process (`:keyboard` in the manifest), where the keyboard's model is, so a
 * change is in the keys at once and a forgotten word is not written back by the keyboard.
 * Opened by a long press on the keyboard's globe, from kpui Settings and from Android's list of
 * keyboards.
 */
class KeyboardSettingsActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val model = KeyboardService.keyboardModel(this)
        setKpuiContent { KeyboardSettingsView(model, onClose = ::finish) }
    }
}
