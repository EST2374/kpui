package dev.kpui.examples.messenger

import de.connect2x.trixnity.clientserverapi.client.UIA
import de.connect2x.trixnity.clientserverapi.model.authentication.IdentifierType
import de.connect2x.trixnity.clientserverapi.model.uia.AuthenticationRequest
import de.connect2x.trixnity.clientserverapi.model.uia.AuthenticationType
import dev.kpui.examples.apps.chat.ChatProblem
import dev.kpui.examples.apps.chat.NeedsPassword
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull
import java.io.IOException
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

/**
 * Tells a server once more that it is the user who asks. It wants that before what can't be taken
 * back, so that nobody who holds a signed-in phone for a minute can take the account away.
 */
internal class MatrixProof(
    /** The user's name at the server, as it wants it with a password. */
    private val user: String,
    private val browser: SignInBrowser?,
    /** Answers the server's page for this without the user, where another server they are signed in to knows them; else `false`. */
    private val quietly: suspend (page: String) -> Boolean = { false },
    /** Called when the user is asked in their browser, and when that is over. */
    private val inBrowser: (Boolean) -> Unit = {},
) {
    /**
     * What the server says to [asked] in the end. Throws [NeedsPassword] where it wants the
     * password of the account and there is no [password].
     */
    suspend fun <T> give(asked: UIA<T>, password: String?): T {
        if (asked is UIA.Success) return asked.value
        val step = asked as? UIA.Step ?: throw ChatProblem(NOT_TAKEN)
        val ways = step.state.flows.mapNotNull { it.stages.singleOrNull() }
        if (AuthenticationType.SSO in ways && quietly(page(step))) return done(step.authenticate(AuthenticationRequest.Fallback).getOrThrow()) ?: throw ChatProblem(NOT_TAKEN)
        if (AuthenticationType.Password in ways) {
            if (password == null) throw NeedsPassword()
            return done(step.authenticate(AuthenticationRequest.Password(IdentifierType.User(user), password)).getOrThrow()) ?: throw ChatProblem("The password is wrong.")
        }
        if (AuthenticationType.SSO in ways && browser != null) return askInBrowser(step, browser)
        throw ChatProblem("Your server wants to know that it is you, in a way this app can't. Do it in your account on the server's own page.")
    }

    private fun page(step: UIA.Step<*>) = step.getFallbackUrl(AuthenticationType.SSO).toString()

    private fun <T> done(answer: UIA<T>): T? = (answer as? UIA.Success)?.value

    // The page has no way back to an app, so the app asks the server whether the user is through.
    private suspend fun <T> askInBrowser(step: UIA.Step<T>, browser: SignInBrowser): T {
        inBrowser(true)
        try {
            try {
                browser.show(page(step))
            } catch (e: IOException) {
                throw ChatProblem("No browser opens on this device.", e)
            }
            var said: Said<T>? = null
            withTimeoutOrNull(PATIENCE) {
                while (said == null) {
                    delay(EVERY)
                    val answer = step.authenticate(AuthenticationRequest.Fallback)
                    val problem = answer.exceptionOrNull()
                    // The phone may be without a network for a moment while the user is in the browser.
                    if (problem != null && !isNoAnswer(problem)) throw problem
                    said = (answer.getOrNull() as? UIA.Success)?.let { Said(it.value) }
                }
            }
            return (said ?: throw ChatProblem("Nobody has said yes in the browser. Try again.")).what
        } finally {
            inBrowser(false)
        }
    }

    private class Said<T>(val what: T)

    private companion object {
        const val NOT_TAKEN = "The server did not take it. Try again."
        val EVERY = 3.seconds
        val PATIENCE = 5.minutes
    }
}
