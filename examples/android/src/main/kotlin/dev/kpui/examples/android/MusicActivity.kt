package dev.kpui.examples.android

import android.app.Activity
import android.os.Bundle
import dev.kpui.android.setKpuiContent
import dev.kpui.components.ThemeManager
import dev.kpui.components.ThemeMode
import dev.kpui.examples.apps.music.MusicView
import dev.kpui.examples.apps.music.installMusicTheme

/** The music player example, dark like the apps it is modelled on. */
class MusicActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        installMusicTheme()
        ThemeManager.mode = ThemeMode.Dark
        setKpuiContent { MusicView(compact = true) }
    }
}
