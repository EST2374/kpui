package dev.kpui.examples.messenger.web

import dev.kpui.backend.Json
import dev.kpui.examples.apps.chat.ChatServer
import dev.kpui.examples.messenger.SignInBrowser
import dev.kpui.examples.messenger.randomWord
import kotlinx.coroutines.awaitCancellation
import java.io.IOException

/**
 * [SignInBrowser] for a page, which is in the browser already: the server's page takes the place
 * of this one and leads back to its address, where the page starts anew. What it began is in the
 * tab's own `sessionStorage` until then ([begun]), and with it a random word that the way back has
 * to bring: any page can link here with a sign-in of somebody else's.
 *
 * [address] is the page's address as it was loaded, [own] the same without what follows the path.
 */
internal class WebSignInBrowser(
    address: String,
    private val own: String,
    private val kept: Kept = TabStorage,
    private val leave: (address: String) -> Unit = ::jsGoTo,
    private val open: (address: String) -> Boolean = ::jsOpenBeside,
) : SignInBrowser {
    /** What a tab remembers while its page is away. */
    interface Kept {
        fun read(key: String): String?
        fun write(key: String, value: String?)
    }

    /** The server whose page led back here, until [visit] has taken what it brought. */
    var begun: ChatServer? = null
        private set
    private var broughtBack: String? = null

    init {
        val waiting = kept.read(WAITING)?.let { runCatching { Json.parseObject(it) }.getOrNull() }
        kept.write(WAITING, null)
        val query = address.substringAfter('?', "").substringBefore('#').split('&').mapNotNull { part ->
            part.takeIf { '=' in it }?.let { it.substringBefore('=') to it.substringAfter('=') }
        }.toMap()
        val word = waiting?.get("word") as? String
        val token = query[TOKEN]
        if (word != null && query[WORD] == word && !token.isNullOrEmpty() && address.substringBefore('?') == own) {
            fun part(key: String) = waiting[key] as? String
            val name = part("name")
            val server = part("address")
            if (name != null && server != null) {
                begun = ChatServer(name, server, password = part("password") == "true", browser = true)
                broughtBack = token
            }
        }
    }

    /** Whether [address] is one that a server's page led back to: it holds a word that is good once, which belongs in no history. */
    fun isWayBack(address: String): Boolean = "$TOKEN=" in address.substringAfter('?', "")

    /**
     * For the server that [visit] is about to leave for: the page that comes back has to know
     * whom it asked. Without it the way back leads nowhere.
     */
    fun leavingFor(server: ChatServer) {
        leaving = server
    }

    private var leaving: ChatServer? = null

    override suspend fun visit(page: (returnTo: String) -> String): String {
        broughtBack?.let { token ->
            broughtBack = null
            begun = null
            // As if the server had led back to the page's own address: its word for this visit is checked already.
            page(own)
            return "$own?$TOKEN=$token"
        }
        val server = leaving ?: throw IOException("Nobody said which server's page to open")
        val word = randomWord()
        kept.write(
            WAITING,
            Json.write(mapOf("word" to word, "name" to server.name, "address" to server.address, "password" to server.password.toString())),
        )
        leave(page("$own?$WORD=$word"))
        // The page is going away; whoever gives up before that has not signed in.
        try {
            awaitCancellation()
        } finally {
            kept.write(WAITING, null)
        }
    }

    override suspend fun show(address: String) {
        if (!open(address)) throw IOException("The browser opened no page")
    }

    companion object {
        const val WAITING = "kpui-chat/sign-in"

        /** What the page's address says on the way back: its own word, and the server's. */
        const val WORD = "signed-in"
        const val TOKEN = "loginToken"
    }
}

private object TabStorage : WebSignInBrowser.Kept {
    override fun read(key: String): String? = jsTabRead(key)
    override fun write(key: String, value: String?) = if (value == null) jsTabForget(key) else jsTabWrite(key, value)
}

private fun jsTabRead(key: String): String? = js("(() => { try { return sessionStorage.getItem(key); } catch (e) { return null; } })()")

private fun jsTabWrite(key: String, value: String) { js("{ try { sessionStorage.setItem(key, value); } catch (e) {} }") }

private fun jsTabForget(key: String) { js("{ try { sessionStorage.removeItem(key); } catch (e) {} }") }

private fun jsGoTo(address: String) { js("location.assign(address)") }

// Without a way back to this page: the other one learns nothing of it.
private fun jsOpenBeside(address: String): Boolean = js("(() => { try { window.open(address, '_blank', 'noopener'); return true; } catch (e) { return false; } })()")
