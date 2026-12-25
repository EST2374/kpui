package dev.kpui.examples.messenger

import java.net.HttpURLConnection
import java.net.URI

/** The password of every [account]. */
internal const val TEST_PASSWORD = "probe-password-1"

/**
 * Makes an account on the server at [address], where anybody can: [name] with something behind it
 * that no other has, so that no test meets what another left, a server's patience included.
 */
internal fun account(address: String, name: String): String {
    // A new server makes its first account the owner, who also has a chat with the server itself.
    if (servers.add(address)) register(address, "owner")
    return register(address, name)
}

private val servers = HashSet<String>()

private fun register(address: String, name: String): String {
    val user = "$name${System.nanoTime() % 100_000_000}"
    val call = URI("$address/_matrix/client/v3/register").toURL().openConnection() as HttpURLConnection
    call.requestMethod = "POST"
    call.doOutput = true
    call.outputStream.use { it.write("""{"username":"$user","password":"$TEST_PASSWORD","auth":{"type":"m.login.dummy"},"inhibit_login":true}""".encodeToByteArray()) }
    check(call.responseCode == 200) { "No account: ${call.responseCode}" }
    return user
}
