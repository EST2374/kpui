package dev.kpui.examples.android

import android.app.Activity
import android.os.Bundle
import dev.kpui.android.setKpuiContent
import dev.kpui.examples.apps.music.MusicView
import dev.kpui.examples.apps.music.installMusicKeys

/** The music player example, dark like the apps it is modelled on. */
class MusicActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // For a hardware keyboard or a Chromebook.
        installMusicKeys()
        // Dark by default, with its own themes; the other activities keep theirs.
        setKpuiContent { MusicView() }
    }
}
