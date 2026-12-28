package dev.kpui.examples.desktop

import dev.kpui.ExperimentalKpuiApi
import dev.kpui.Kpui
import dev.kpui.Subscription
import dev.kpui.backend.Backend
import dev.kpui.desktop.ApplicationScope
import dev.kpui.desktop.DesktopWindow
import dev.kpui.examples.apps.DesktopNotificationHost
import dev.kpui.examples.apps.chat.ChatBackend
import dev.kpui.examples.apps.chat.ChatModel
import dev.kpui.examples.apps.chat.ChatNotifier
import dev.kpui.examples.apps.chat.ChatView
import dev.kpui.examples.apps.chat.ComputerAlerts
import dev.kpui.examples.messenger.DesktopChatSound
import java.awt.event.WindowEvent
import java.awt.event.WindowFocusListener
import javax.swing.SwingUtilities
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/**
 * The user's own chats in this program, with a window or without: a notification says what comes
 * while they don't look, and if they want it ([ComputerAlerts]) the program goes on once the
 * window is closed. A click on a notification opens it again, and so does starting the chat
 * again ([ToolboxInstance]).
 *
 * Everything here runs on the UI thread. Which server the chats come from is [chats]' affair.
 */
@OptIn(ExperimentalKpuiApi::class)
internal class DesktopChats(private val application: ApplicationScope, private val chats: ChatBackend, private val account: Backend) {
    private val settings = Kpui.settings("chat")
    private val scope = CoroutineScope(SupervisorJob() + Kpui.uiDispatcher)

    private val notifications = if (!DesktopNotificationHost.available) null else DesktopNotificationHost("Chat") { response ->
        SwingUtilities.invokeLater {
            // A click beside the buttons leads to the chat, so there has to be a window for it.
            if (response.action == null) open()
            scope.launch { notifier?.respond(response) }
        }
    }
    private val notifier: ChatNotifier? = notifications?.let { ChatNotifier(chats, it, settings) }

    // Without notifications nobody would hear of what comes to a closed window.
    private val alerts = if (notifications != null) ComputerAlerts(settings) else null

    private var window: DesktopWindow? = null
    private var running: Subscription? = null
    private var ended = false

    init {
        scope.launch {
            chats.state.collect {
                notifier?.show(it)
                // The server has ended the session: there is nothing to go on for, and nobody who could sign in.
                if (window == null && running != null && it.ready && !it.signedIn) end()
            }
        }
    }

    /** Shows the chats: in a new window, or in the one there is. */
    fun open(): DesktopWindow? {
        if (ended) return null
        window?.let {
            raise(it)
            return it
        }
        // The chats stay when the window goes.
        val model = ChatModel(object : ChatBackend by chats { override fun close() {} }, settings, alerts, account.savePlace, DesktopChatSound())
        fun looks(now: Boolean) {
            notifier?.onScreen = now
            model.watched = now
        }
        val opened = application.window(title = "Chat", width = 1200, height = 780) { ChatView(model) }
        window = opened
        notifier?.onOpen = model::showFromOutside
        looks(opened.frame.isFocused)
        opened.frame.addWindowFocusListener(object : WindowFocusListener {
            override fun windowGainedFocus(event: WindowEvent) = looks(true)
            override fun windowLostFocus(event: WindowEvent) = looks(false)
        })
        opened.whenClosed {
            window = null
            notifier?.onOpen = null
            looks(false)
            model.release()
            val state = chats.state.value
            if (alerts?.stays == true && state.signedIn) running = application.keepRunning() else end()
        }
        // The window keeps the program running from here on.
        running?.cancel()
        running = null
        return opened
    }

    private fun end() {
        if (ended) return
        ended = true
        scope.cancel()
        chats.close()
        notifications?.close()
        running?.cancel()
    }
}
