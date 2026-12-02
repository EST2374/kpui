package dev.kpui.examples.android

import android.app.Activity
import android.os.Bundle
import dev.kpui.android.setKpuiContent
import dev.kpui.examples.apps.chat.ChatView

/** The chat example; on a phone it shows the list or one conversation. */
class ChatActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // The view brings its own themes, following the system's light or dark setting; the
        // other activities of the process keep theirs.
        setKpuiContent { ChatView() }
    }
}
