package dev.kpui.examples.android

import android.app.Activity
import android.os.Bundle
import dev.kpui.android.setKpuiContent
import dev.kpui.components.ThemeManager
import dev.kpui.components.ThemeMode
import dev.kpui.examples.apps.chat.ChatView
import dev.kpui.examples.apps.chat.installChatTheme

/** The chat example; on a phone it shows the list or one conversation. */
class ChatActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // The theme is process-wide and the three activities share the process: each sets its own.
        installChatTheme()
        ThemeManager.mode = ThemeMode.System
        setKpuiContent { ChatView(compact = true) }
    }
}
