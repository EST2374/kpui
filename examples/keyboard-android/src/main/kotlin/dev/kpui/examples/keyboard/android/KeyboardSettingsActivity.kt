package dev.kpui.examples.keyboard.android

import android.app.Activity
import android.os.Bundle
import dev.kpui.android.setKpuiContent
import dev.kpui.examples.keyboard.KeyboardSettingsView

/**
 * The keyboard's settings (W10): the height of its keys and the words it learned. It runs in
 * the keyboard's process, beside the service, and shares its model, so a change is in the keys at
 * once and a forgotten word is not written back by the keyboard. Opened by a long press on the
 * keyboard's globe, from the launcher, from kpui Settings and from Android's list of keyboards.
 */
class KeyboardSettingsActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val model = KeyboardService.keyboardModel(this)
        setKpuiContent { KeyboardSettingsView(model, onTick = { window.decorView.playTick(it) }, onClose = ::finish) }
    }
}
