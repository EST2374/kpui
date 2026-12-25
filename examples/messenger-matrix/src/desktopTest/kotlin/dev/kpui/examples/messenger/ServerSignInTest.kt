package dev.kpui.examples.messenger

import dev.kpui.SettingsStore
import dev.kpui.backend.Backend
import dev.kpui.backend.DeviceInfo
import dev.kpui.backend.MemoryVault
import dev.kpui.examples.apps.chat.ChatProblem
import dev.kpui.examples.apps.chat.ChatState
import dev.kpui.examples.apps.chat.FakeChatBackend
import dev.kpui.examples.apps.chat.NoAccount
import io.ktor.client.engine.okhttp.OkHttp
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import java.net.HttpURLConnection
import java.net.URI
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * The C2 check against real servers, with accounts made for it; `desktopTest` leaves it out. It
 * signs devices in and out again and writes to nobody.
 *
 * `KPUI_BACKEND_*` name a kpui-backend with a homeserver beside it and an account there:
 *
 * ```
 * docker compose -f compose.yaml -f compose.matrix.yaml up        # in kpui-backend/deploy
 * ```
 *
 * `KPUI_MATRIX_URL` names a homeserver that takes passwords and where the tests can make
 * accounts, here Tuwunel on its own:
 *
 * ```
 * docker run --rm --network host -e TUWUNEL_SERVER_NAME=probe.test -e TUWUNEL_DATABASE_PATH=/tmp/db \
 *     -e TUWUNEL_ADDRESS=127.0.0.1 -e TUWUNEL_PORT=18008 -e TUWUNEL_ALLOW_REGISTRATION=true -e 'TUWUNEL_IP_RANGE_DENYLIST=[]' \
 *     -e TUWUNEL_YES_I_AM_VERY_VERY_SURE_I_WANT_AN_OPEN_REGISTRATION_SERVER_PRONE_TO_ABUSE=true jevolk/tuwunel:v2.1.1
 * KPUI_BACKEND_URL=http://localhost:8080 KPUI_BACKEND_USER=... KPUI_BACKEND_PASSWORD=... \
 *     KPUI_MATRIX_URL=http://localhost:18008 \
 *     ./gradlew :examples:messenger-matrix:serverTest
 * ```
 *
 * Tuwunel lets one address try only so many passwords. After some runs in a row it answers "Too
 * many tries", until it is started again or some minutes have gone by. It runs in the machine's
 * network and may call it for [ServerPushTest], which is the push server itself.
 */
class ServerSignInTest {
    private fun named(name: String) = checkNotNull(System.getenv(name)) { "$name is not set, see this class" }

    private fun kpui() = Backend(SettingsStore.inMemory(), DeviceInfo("Test", "linux"), MemoryVault())

    private fun chats(vault: MemoryVault, kpui: Backend = kpui(), browser: SignInBrowser? = null) =
        MatrixChats(FakeChatBackend().dates, kpui, browser, vault)

    private suspend fun MatrixChats.until(condition: (ChatState) -> Boolean): ChatState = withTimeout(20_000) { state.first(condition) }

    @Test
    fun theKpuiAccountOpensItsChatServerWithoutABrowser() = runBlocking {
        val kpui = kpui()
        val vault = MemoryVault()
        val first = chats(vault, kpui)
        first.until { it.ready }
        assertFailsWith<NoAccount> { first.signIn() }

        assertTrue(kpui.signIn(named("KPUI_BACKEND_URL"), named("KPUI_BACKEND_USER"), named("KPUI_BACKEND_PASSWORD")), kpui.signInError)
        first.signIn()
        val me = first.state.value.me
        assertEquals("@${named("KPUI_BACKEND_USER")}:${first.state.value.server}", me.address)
        first.close()

        // The app starts again.
        val second = chats(vault, kpui)
        assertEquals(me.address, second.until { it.ready }.me.address)
        val session = assertNotNull(MatrixSession.read(vault.saved.values.single()))
        second.signOut()
        assertFalse(second.state.value.signedIn)
        assertEquals(emptyMap(), vault.saved)
        val refused = chats(MemoryVault(mapOf(MatrixChats.SESSION to session.write())), kpui)
        assertNotNull(refused.until { it.signedOutBecause != null }, "the server forgot the session too")
        second.close()
        refused.close()
        kpui.signOut()
    }

    @Test
    fun aServerWithPasswordsSignsInAndSaysSoWhenAnotherDeviceEndsTheSession() = runBlocking {
        val vault = MemoryVault()
        val here = chats(vault)
        val server = here.findServer(named("KPUI_MATRIX_URL"))
        val user = account(server.address, "anna")
        assertTrue(server.password)
        assertEquals("The name or the password is wrong.", assertFailsWith<ChatProblem> { here.signIn(server, user, "not this one") }.message)
        here.signIn(server, user, TEST_PASSWORD)
        val name = "Anna ${System.nanoTime() % 1000}"
        here.rename(name)
        assertEquals(name, here.state.value.me.name)
        here.close()

        val again = chats(vault)
        assertEquals(name, again.until { it.ready }.me.name)
        // What another device does that signs this one out.
        MatrixServer(OkHttp.create()).leave(MatrixSession.read(vault.saved.values.single())!!)
        assertFailsWith<ChatProblem> { again.rename("Nobody") }
        assertFalse(again.state.value.signedIn)
        assertNotNull(again.state.value.signedOutBecause)
        // The news can have come from two sides at once: from this question, and from the chats that wait for messages.
        withTimeout(5_000) { while (vault.saved.isNotEmpty()) delay(20) }
        again.close()
    }

    @Test
    fun aServersOwnPageLeadsBackThroughTheBrowser() = runBlocking {
        val kpui = kpui()
        assertTrue(kpui.signIn(named("KPUI_BACKEND_URL"), named("KPUI_BACKEND_USER"), named("KPUI_BACKEND_PASSWORD")), kpui.signInError)
        val home = kpui.authorized { api, token -> api.chatConfig(token) }.homeserver
        // A browser in which the user is signed in to the kpui account; answers the address that leads back.
        fun signInAt(address: String): String {
            val question = answer(address)
            val back = runBlocking { kpui.authorized { api, token -> api.authorize(token, URI(question.getHeaderField("Location")).rawQuery) } }
            val cookie = question.getHeaderField("Set-Cookie").substringBefore(';')
            val last = answer(back, cookie)
            // To an app Tuwunel leads at once; to a web address it asks once more on a page of its own, whose link leads back.
            return last.getHeaderField("Location") ?: Regex("href=\"(http://127[^\"]+)\"").find(last.inputStream.readBytes().decodeToString())!!.groupValues[1]
        }
        // On a desktop the browser calls a port, on a phone the system hands the address to the app.
        lateinit var phone: AppLinkBrowser
        phone = AppLinkBrowser("dev.kpui.chat") { assertTrue(phone.cameBack(signInAt(it))) }
        for (browser in listOf(LoopbackBrowser { assertEquals(200, answer(signInAt(it)).responseCode) }, phone)) {
            val chats = chats(MemoryVault(), kpui, browser)
            val server = chats.findServer(home)
            assertTrue(server.browser)
            chats.signInWithBrowser(server)
            assertTrue(chats.state.value.signedIn)
            chats.signOut()
            chats.close()
        }
        kpui.signOut()
    }

    private fun answer(address: String, cookie: String? = null): HttpURLConnection = (URI(address).toURL().openConnection() as HttpURLConnection).apply {
        instanceFollowRedirects = false
        if (cookie != null) setRequestProperty("Cookie", cookie)
        responseCode
    }
}
