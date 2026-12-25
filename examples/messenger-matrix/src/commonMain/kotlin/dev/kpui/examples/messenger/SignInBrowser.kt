package dev.kpui.examples.messenger

/**
 * The device's browser, for a server that signs people in on a page of its own. The desktop
 * waits for the way back on a port of its own ([LoopbackBrowser] there).
 */
interface SignInBrowser {
    /**
     * Opens the address that [page] makes from the one the server shall lead back to, waits until
     * it does, and answers the address it led to, with what the server added to it. Cancelling
     * gives up. Throws an `IOException` when no browser opens.
     */
    suspend fun visit(page: (returnTo: String) -> String): String
}
