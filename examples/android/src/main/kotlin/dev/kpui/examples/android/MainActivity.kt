package dev.kpui.examples.android

import android.app.Activity
import android.os.Bundle
import dev.kpui.android.setKpuiContent
import dev.kpui.components.Theme
import dev.kpui.components.ThemeManager
import dev.kpui.components.ThemeMode
import dev.kpui.examples.gallery.GalleryView

class MainActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // The example apps change the process-wide theme; the gallery starts from the default.
        ThemeManager.light = Theme.light()
        ThemeManager.dark = Theme.dark()
        ThemeManager.mode = ThemeMode.System
        setKpuiContent { GalleryView() }
    }
}
