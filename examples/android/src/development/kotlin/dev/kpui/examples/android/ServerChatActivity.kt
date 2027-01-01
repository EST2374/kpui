package dev.kpui.examples.android

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import dev.kpui.android.AndroidNotifications
import dev.kpui.android.KpuiView
import dev.kpui.android.setKpuiContent
import dev.kpui.examples.apps.chat.ChatModel
import dev.kpui.examples.apps.chat.ChatView

/**
 * The chat with the user's own chats on a Matrix server, where [ChatActivity] shows made-up ones.
 * The chats are the process's ([ServerChats]), which also tells of new messages while this is closed.
 */
class ServerChatActivity : Activity() {
    private lateinit var chats: ServerChats
    private lateinit var model: ChatModel
    private lateinit var view: KpuiView
    internal val asker = AndroidAsker(this) { view }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        chats = ServerChats.of(this)
        model = chats.model()
        view = setKpuiContent { ChatView(model) }
        chats.notifier.onOpen = model::showFromOutside
        AndroidNotifications.handleIntent(intent)
        // The user was asked for a chat before the system ended the app, and is asked again.
        share(intent)
    }

    /** What another app shares, or false. No app offers this one for it yet, as nothing leads to it. */
    private fun share(intent: Intent, again: Boolean = false): Boolean {
        val files = givenFiles(intent, again)
        model.share(files.map(::picked))
        return files.isNotEmpty()
    }

    override fun onStart() {
        super.onStart()
        chats.shown(this)
        model.watched = true
    }

    override fun onStop() {
        // Android lets nobody listen who is not seen.
        model.holdRecording()
        model.watched = false
        chats.hidden(this)
        super.onStop()
    }

    // A tap on a notification, or the way back from the browser. The latter not in onCreate:
    // nobody waits there any more, since the system ended the app meanwhile, and the user begins again.
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        if (!AndroidNotifications.handleIntent(intent) && !share(intent, again = true)) intent.dataString?.let(chats.browser::cameBack)
    }

    override fun onDestroy() {
        chats.notifier.onOpen = null
        model.release()
        super.onDestroy()
    }
}
