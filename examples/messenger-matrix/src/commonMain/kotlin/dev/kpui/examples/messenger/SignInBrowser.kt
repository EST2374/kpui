package dev.kpui.examples.messenger

import kotlinx.coroutines.CompletableDeferred
import java.security.SecureRandom

/**
 * The device's browser, for a server that signs people in on a page of its own. The desktop
 * waits for the way back on a port of its own (`LoopbackBrowser`), a phone for an address that
 * belongs to the app ([AppLinkBrowser]).
 */
interface SignInBrowser {
    /**
     * Opens the address that [page] makes from the one the server shall lead back to, waits until
     * it does, and answers the address it led to, with what the server added to it. Cancelling
     * gives up. Throws an `IOException` when no browser opens.
     */
    suspend fun visit(page: (returnTo: String) -> String): String

    /** Opens [address], from which nothing leads back. Throws an `IOException` when no browser opens. */
    suspend fun show(address: String)
}

/**
 * [SignInBrowser] where the system hands addresses that begin with "[scheme]:" to this app, as
 * Android does with an intent filter: [open] shows an address in the browser and throws an
 * `IOException` when there is none, and [cameBack] takes what the system hands over.
 *
 * Any app and any page can send such an address, and bring a sign-in of somebody else's along.
 * So the address holds a random word, and nothing else counts.
 */
class AppLinkBrowser(private val scheme: String, private val open: (address: String) -> Unit) : SignInBrowser {
    // One visit at a time: a new one is there because the user began again.
    private var waiting: Pair<String, CompletableDeferred<String>>? = null

    override suspend fun visit(page: (returnTo: String) -> String): String {
        val returnTo = "$scheme:/signed-in/${randomWord()}"
        val visit = returnTo to CompletableDeferred<String>()
        waiting = visit
        try {
            open(page(returnTo))
            return visit.second.await()
        } finally {
            if (waiting === visit) waiting = null
        }
    }

    override suspend fun show(address: String) = open(address)

    /** Whether somebody waited for [address]. */
    fun cameBack(address: String): Boolean {
        val (returnTo, back) = waiting ?: return false
        return address.substringBefore('?') == returnTo && back.complete(address)
    }
}

/** Nobody can guess it. */
internal fun randomWord(): String = ByteArray(16).also { SecureRandom().nextBytes(it) }.joinToString("") { "%02x".format(it) }
