package dev.kpui.examples.messenger

import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.io.IOException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.security.SecureRandom

/**
 * [SignInBrowser] on the desktop: the server leads back to a port that listens on this machine
 * alone, and only while the user signs in. [open] shows an address in the browser.
 *
 * Any page the user has open could call that port, and bring a sign-in of somebody else's along.
 * So the address holds a random word, and nothing answers without it.
 */
class LoopbackBrowser(private val open: (address: String) -> Unit) : SignInBrowser {
    override suspend fun visit(page: (returnTo: String) -> String): String {
        val word = ByteArray(16).also { SecureRandom().nextBytes(it) }.joinToString("") { "%02x".format(it) }
        val back = CompletableDeferred<String>()
        val server = withContext(Dispatchers.IO) { HttpServer.create(InetSocketAddress(InetAddress.getByName(HOST), 0), 0) }
        val address = "http://$HOST:${server.address.port}/$word"
        server.createContext("/") { exchange ->
            val ours = exchange.requestMethod == "GET" && exchange.requestURI.path == "/$word"
            val answer = (if (ours) DONE else "").encodeToByteArray()
            exchange.responseHeaders.add("Content-Type", "text/html; charset=utf-8")
            // The address holds the server's word for the user: it stays out of caches and other pages.
            exchange.responseHeaders.add("Cache-Control", "no-store")
            exchange.responseHeaders.add("Referrer-Policy", "no-referrer")
            exchange.sendResponseHeaders(if (ours) 200 else 404, if (ours) answer.size.toLong() else -1L)
            exchange.responseBody.use { if (ours) it.write(answer) }
            if (ours) back.complete("$address?${exchange.requestURI.rawQuery.orEmpty()}")
        }
        server.start()
        try {
            withContext(Dispatchers.IO) {
                try {
                    open(page(address))
                } catch (e: UnsupportedOperationException) {
                    throw IOException("No browser opens here", e)
                }
            }
            // The browser may still be reading the page when the port closes.
            return back.await().also { delay(300) }
        } finally {
            server.stop(0)
        }
    }

    private companion object {
        const val HOST = "127.0.0.1"
        const val DONE = "<!doctype html><html lang=en><meta charset=utf-8><meta name=viewport content=\"width=device-width\">" +
            "<title>Signed in</title><style>body{font:18px system-ui;display:grid;place-content:center;min-height:90vh;text-align:center;" +
            "color-scheme:light dark}</style><h1>That's it</h1><p>You can close this page and go back to your chats."
    }
}
