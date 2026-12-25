package dev.kpui.examples.android

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import dev.kpui.android.setKpuiContent
import dev.kpui.examples.apps.chat.ChatModel
import dev.kpui.examples.apps.chat.ChatView
import dev.kpui.examples.messenger.AndroidChatStore
import dev.kpui.examples.messenger.AppLinkBrowser
import dev.kpui.examples.messenger.MatrixChats
import java.io.IOException

/**
 * The chat with the user's own chats on a Matrix server, where [ChatActivity] shows made-up ones.
 * It asks the server for news only while it is on the screen: messages for a closed app come with
 * notifications (MESSENGER-ROADMAP C8).
 */
class ServerChatActivity : Activity() {
    private val browser = AppLinkBrowser("dev.kpui.chat") { address ->
        try {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(address)).addCategory(Intent.CATEGORY_BROWSABLE))
        } catch (e: ActivityNotFoundException) {
            throw IOException("No browser opens here", e)
        }
    }
    private lateinit var chats: MatrixChats
    private lateinit var model: ChatModel

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        chats = MatrixChats(AndroidDates(this), phoneBackend(this), browser, store = AndroidChatStore(this))
        model = ChatModel(chats)
        setKpuiContent { ChatView(model) }
    }

    override fun onStart() {
        super.onStart()
        chats.resume()
    }

    override fun onStop() {
        chats.pause()
        super.onStop()
    }

    // The way back from the browser. In onCreate nobody waits any more: the system ended the app
    // meanwhile, and the user begins again.
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        intent.dataString?.let(browser::cameBack)
    }

    override fun onDestroy() {
        model.release()
        super.onDestroy()
    }
}
