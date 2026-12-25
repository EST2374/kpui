package dev.kpui.examples.messenger

import dev.kpui.SettingsStore
import dev.kpui.backend.Backend
import dev.kpui.backend.DeviceInfo
import dev.kpui.backend.HttpRequest
import dev.kpui.backend.HttpResponse
import dev.kpui.backend.HttpTransport
import dev.kpui.backend.MemoryVault
import dev.kpui.backend.TokenVault
import dev.kpui.examples.apps.chat.AboutServer
import dev.kpui.examples.apps.chat.ChatProblem
import dev.kpui.examples.apps.chat.ChatServer
import dev.kpui.examples.apps.chat.FakeChatBackend
import dev.kpui.examples.apps.chat.NeedsPassword
import dev.kpui.examples.apps.chat.NoAccount
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.MockRequestHandleScope
import io.ktor.client.engine.mock.respond
import io.ktor.client.engine.mock.toByteArray
import io.ktor.client.request.HttpRequestData
import io.ktor.client.request.HttpResponseData
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import java.io.IOException
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Signing in at a homeserver, against servers in memory; [ServerSignInTest] does it with real ones. */
class MatrixChatsTest {
    /** Everything that was asked of a server of Matrix's: `GET https://host/path?query`, and what came with it. */
    private class Asked(val line: String, val bearer: String?, val cookie: String?, val body: String)

    private val asked = CopyOnWriteArrayList<Asked>()

    /** What [the kpui server][kpui] was asked. */
    private val askedKpui = CopyOnWriteArrayList<HttpRequest>()
    private var offline = false

    private fun MockRequestHandleScope.json(text: String, status: HttpStatusCode = HttpStatusCode.OK) =
        respond(text, status, headersOf(HttpHeaders.ContentType, "application/json"))

    private fun MockRequestHandleScope.refuse(code: String, status: HttpStatusCode) = json("""{"errcode":"$code","error":"no"}""", status)

    private fun engine(answer: suspend MockRequestHandleScope.(HttpRequestData) -> HttpResponseData?) = MockEngine { request ->
        asked += Asked(
            "${request.method.value} ${request.url}", request.headers[HttpHeaders.Authorization], request.headers[HttpHeaders.Cookie],
            request.body.toByteArray().decodeToString(),
        )
        if (offline) throw IOException("offline")
        answer(request) ?: refuse("M_UNRECOGNIZED", HttpStatusCode.NotFound)
    }

    /** A homeserver at [host] that takes passwords ("right") and words ("w0rd"). */
    private suspend fun MockRequestHandleScope.homeserver(request: HttpRequestData, host: String = "chat.example"): HttpResponseData? {
        if (request.url.host != host) return null
        return when (request.url.encodedPath) {
            "/_matrix/client/versions" -> json("""{"versions":["v1.11"]}""")
            "/_matrix/client/v3/login" -> when {
                request.method.value == "GET" -> json("""{"flows":[{"type":"m.login.password"},{"type":"m.login.sso"},{"type":"m.login.token"}]}""")
                request.body.toByteArray().decodeToString().let { "\"right\"" in it || "\"w0rd\"" in it } ->
                    json("""{"user_id":"@anna:example.org","access_token":"$TOKEN","device_id":"D1"}""")
                else -> refuse("M_FORBIDDEN", HttpStatusCode.Forbidden)
            }
            "/_matrix/client/v3/devices" -> json("""{"devices":[{"device_id":"D1","display_name":"This"},{"device_id":"D2","display_name":"Phone","last_seen_ts":0}]}""")
            "/_matrix/client/v3/logout" -> json("{}")
            else -> if ("/profile/" in request.url.encodedPath) json("""{"displayname":"Anna Berger"}""") else null
        }
    }

    /** The user's kpui server at [KPUI], whose chat server sends the question to [askAt]. */
    private fun kpui(chat: Boolean = true, back: String = "https://chat.example/callback?code=c0de&state=s"): Backend {
        val transport = object : HttpTransport {
            override suspend fun send(request: HttpRequest): HttpResponse {
                askedKpui += request
                return when {
                    request.path == "/api/v1/auth/login" -> HttpResponse(
                        200,
                        """{"access_token":"kpui-token","access_expires_at":"2030-01-01T00:00:00Z","refresh_token":"r","refresh_expires_at":"2030-01-01T00:00:00Z",
                            "account":{"id":"a1","username":"anna","display_name":"Anna","role":"member","personal_space_id":"s1"},
                            "device":{"id":"d1","name":"Test","platform":"linux","created_at":"2026-01-01T00:00:00Z","last_seen_on":"2026-01-01","current":true}}""",
                    )
                    request.path == "/api/v1/chat/config" && chat -> HttpResponse(
                        200, """{"homeserver":"https://chat.example","server_name":"example.org","identity_provider":"kpui","redirect_url":"$BACK"}""",
                    )
                    request.path == "/api/v1/chat/config" -> HttpResponse(404, """{"type":"about:blank","title":"No chat","status":404,"code":"chat.unavailable"}""")
                    request.path.startsWith("/oidc/authorize?") -> HttpResponse(200, """{"redirect_to":"$back"}""")
                    else -> HttpResponse(404, """{"type":"about:blank","title":"Not found","status":404,"code":"not_found"}""")
                }
            }

            override suspend fun events(path: String, token: String, onEvent: (name: String, data: String) -> Unit) = Unit
        }
        return Backend(SettingsStore.inMemory(), DeviceInfo("Laptop", "linux"), MemoryVault()) { transport }
    }

    private suspend fun Backend.signedIn() = also { assertTrue(it.signIn(KPUI, "anna", "a long password"), it.signInError) }

    private fun chats(engine: MockEngine, kpui: Backend = kpui(), vault: TokenVault = MemoryVault(), browser: SignInBrowser? = null) =
        MatrixChats(FakeChatBackend().dates, kpui, browser, vault, engine = engine)

    private fun session(token: String = TOKEN) =
        MatrixSession("https://chat.example", "example.org", "@anna:example.org", "D1", token, "Anna")

    private suspend fun problemOf(block: suspend () -> Unit): String? = assertFailsWith<ChatProblem> { block() }.message

    @Test
    fun aServerIsNamedInSeveralWays() {
        assertEquals("https://example.org", MatrixServer.address("example.org"))
        assertEquals("https://example.org:8448", MatrixServer.address("https://example.org:8448/"))
        assertEquals("https://example.org", MatrixServer.address("https://example.org/some/page"))
        assertEquals("http://localhost:8008", MatrixServer.address("localhost:8008"))
        assertEquals("http://127.0.0.1:8008", MatrixServer.address("http://127.0.0.1:8008"))
        assertNull(MatrixServer.address("http://example.org"), "everybody on the way could read along")
        assertNull(MatrixServer.address("http://localhost.example.org"))
        assertNull(MatrixServer.address("http://localhost@example.org"))
        assertNull(MatrixServer.address("ftp://example.org"))
        assertNull(MatrixServer.address("my server"))
        assertNull(MatrixServer.address(""))
    }

    @Test
    fun theServersNameLeadsToItsChatServer() = runBlocking {
        val chats = chats(engine {
            if (it.url.host == "example.org") json("""{"m.homeserver":{"base_url":"https://chat.example/"}}""") else homeserver(it)
        })
        assertEquals(ChatServer("example.org", "https://chat.example", password = true, browser = false), chats.findServer("@anna:example.org"))
        assertEquals("GET https://example.org/.well-known/matrix/client", asked.first().line)
    }

    @Test
    fun aNameWithoutAPointerIsTheServerItself() = runBlocking {
        // Many websites answer every address with a page of theirs, instead of saying that there is nothing.
        val chats = chats(engine {
            if (it.url.encodedPath.startsWith("/.well-known")) respond("<html>Welcome</html>") else homeserver(it)
        })
        assertEquals("https://chat.example", chats.findServer("chat.example").address)
    }

    @Test
    fun whatIsNoChatServerIsSaidInWords() = runBlocking {
        val chats = chats(engine {
            when (it.url.host) {
                "downgrade.example" -> json("""{"m.homeserver":{"base_url":"http://chat.example"}}""")
                else -> null
            }
        })
        assertEquals("“my server” is not the name of a server. It looks like example.org.", problemOf { chats.findServer("my server") })
        assertEquals("downgrade.example names a chat server that can't be reached safely.", problemOf { chats.findServer("downgrade.example") })
        assertEquals("There is no chat server at this address, or it has a problem at the moment.", problemOf { chats.findServer("news.example") })
        offline = true
        assertEquals("The server can't be reached. Check its name and your connection.", problemOf { chats.findServer("chat.example") })
    }

    @Test
    fun aServerThatHasHadEnoughTriesSaysSoAtOnce() = runBlocking {
        var wait = 320_000
        val chats = chats(engine {
            if (it.method.value != "POST") homeserver(it)
            else json("""{"errcode":"M_LIMIT_EXCEEDED","retry_after_ms":$wait,"error":"no"}""", HttpStatusCode.TooManyRequests)
        })
        val server = chats.findServer("chat.example")
        withTimeout(5_000) {
            assertEquals("Too many tries. Wait 6 minutes and try again.", problemOf { chats.signIn(server, "anna", "right") })
            wait = 6_000
            assertEquals("Too many tries. Wait a minute and try again.", problemOf { chats.signIn(server, "anna", "right") })
        }
        assertEquals(2, asked.count { it.line.startsWith("POST") })
    }

    @Test
    fun aPasswordGoesToItsServerAndIsNotKept() = runBlocking {
        val vault = MemoryVault()
        val chats = chats(engine { homeserver(it) }, vault = vault)
        val server = chats.findServer("chat.example")
        assertEquals("The name or the password is wrong.", problemOf { chats.signIn(server, "anna", "wrong") })
        assertFalse(chats.state.value.signedIn)
        chats.signIn(server, "anna", "right")
        val state = withTimeout(5_000) { chats.state.first { it.me.name == "Anna Berger" } }
        assertTrue(state.signedIn)
        assertEquals("@anna:example.org", state.me.address)
        assertEquals(listOf("Phone"), state.devices.map { it.name }, "this one is not another one")
        val login = asked.last { it.line.startsWith("POST") && "/login" in it.line }.body
        assertTrue("kpui on Laptop" in login, "its other devices can tell it apart")
        assertFalse(vault.saved.values.any { "right" in it })
        assertTrue(vault.saved.values.single().contains(TOKEN))
    }

    @Test
    fun theKpuiAccountIsShownOnlyToTheKpuiServer() = runBlocking {
        val kpui = kpui().signedIn()
        val chats = chats(engine {
            when (it.url.encodedPath) {
                // The question names the kpui server by another name than this device knows it by.
                "/_matrix/client/v3/login/sso/redirect/kpui" -> respond(
                    "", HttpStatusCode.Found,
                    headersOf(HttpHeaders.Location to listOf("https://elsewhere.example/oidc/authorize?client_id=m&state=s"), HttpHeaders.SetCookie to listOf("sso=c00kie; Path=/; HttpOnly")),
                )
                "/callback" -> respond("", HttpStatusCode.Found, headersOf(HttpHeaders.Location, "$BACK?loginToken=w0rd"))
                else -> homeserver(it)
            }
        }, kpui)
        chats.signIn()
        assertTrue(chats.state.value.signedIn)
        assertEquals("example.org", chats.state.value.server)
        val agreed = askedKpui.last()
        assertEquals("/oidc/authorize?client_id=m&state=s", agreed.path)
        assertEquals("kpui-token", agreed.token)
        assertEquals("sso=c00kie", asked.first { "/callback" in it.line }.cookie)
        assertTrue(asked.none { "kpui-token" in it.line + it.bearer + it.body }, "the chat server never sees it")
        assertEquals(setOf("chat.example"), asked.map { it.line.substringAfter("://").substringBefore('/') }.toSet())
    }

    @Test
    fun aSignInThatIsLedAstrayStops() = runBlocking {
        val kpui = kpui(back = "https://evil.example/callback?code=c0de").signedIn()
        val chats = chats(engine {
            respond("", HttpStatusCode.Found, headersOf(HttpHeaders.Location to listOf("https://kpui.example/oidc/authorize?a=b"), HttpHeaders.SetCookie to listOf("sso=c00kie")))
        }, kpui)
        assertEquals("The sign-in led to another server than chat.example, so it was stopped.", problemOf { chats.signIn() })
        assertTrue(asked.none { "evil" in it.line })
        assertFalse(chats.state.value.signedIn)
    }

    @Test
    fun withoutAnAccountOrAChatServerThereItSaysSo() = runBlocking<Unit> {
        assertFailsWith<NoAccount> { chats(engine { null }).signIn() }
        val chats = chats(engine { null }, kpui(chat = false).signedIn())
        assertEquals("Your kpui server has no chats yet. You can use another server.", problemOf { chats.signIn() })
        assertTrue(asked.isEmpty())
    }

    @Test
    fun theSessionOutlivesTheAppAlsoWithoutANetwork() = runBlocking {
        offline = true
        val vault = MemoryVault(mapOf(MatrixChats.SESSION to session().write()))
        val opened = CompletableDeferred<Unit>()
        val slow = object : TokenVault by vault {
            override suspend fun read(key: String): String? = opened.await().let { vault.read(key) }
        }
        val chats = chats(engine { null }, vault = slow)
        assertFalse(chats.state.value.ready)
        opened.complete(Unit)
        val state = withTimeout(5_000) { chats.state.first { it.ready } }
        assertTrue(state.signedIn)
        assertEquals("Anna", state.me.name)
        withTimeout(5_000) { while (asked.isEmpty()) delay(10) }
        // Signing out does not wait for a network either.
        chats.signOut()
        assertFalse(chats.state.value.signedIn)
        assertEquals(emptyMap(), vault.saved)
    }

    @Test
    fun aSessionTheServerEndedIsForgottenAndSaidSo() = runBlocking {
        val vault = MemoryVault(mapOf(MatrixChats.SESSION to session().write()))
        val chats = chats(engine { refuse("M_UNKNOWN_TOKEN", HttpStatusCode.Unauthorized) }, vault = vault)
        val state = withTimeout(5_000) { chats.state.first { it.signedOutBecause != null } }
        assertFalse(state.signedIn)
        assertEquals("example.org signed this device out. Sign in again to see your chats.", state.signedOutBecause)
        withTimeout(5_000) { while (vault.saved.isNotEmpty()) delay(10) }
    }

    @Test
    fun givingUpWhileTheServerAnswersLeavesNoDeviceBehind() = runBlocking {
        val reached = CompletableDeferred<Unit>()
        val answers = CompletableDeferred<Unit>()
        val left = CompletableDeferred<Unit>()
        val vault = MemoryVault()
        val chats = chats(engine {
            if (it.method.value == "POST" && it.url.encodedPath.endsWith("/login")) {
                reached.complete(Unit)
                answers.await()
            }
            if (it.url.encodedPath.endsWith("/logout")) left.complete(Unit)
            homeserver(it)
        }, vault = vault)
        val signIn = launch { chats.signIn(ChatServer("chat.example", "https://chat.example", password = true, browser = false), "anna", "right") }
        reached.await()
        signIn.cancel()
        answers.complete(Unit)
        withTimeout(5_000) { left.await() }
        signIn.join()
        assertFalse(chats.state.value.signedIn)
        assertEquals(emptyMap(), vault.saved)
    }

    @Test
    fun theWayBackFromTheBrowserHasToBeTheOneThatWasGiven() = runBlocking {
        var answer = "?loginToken=w0rd"
        val pages = ArrayList<String>()
        val browser = object : SignInBrowser {
            override suspend fun visit(page: (returnTo: String) -> String): String {
                pages += page("http://127.0.0.1:4000/abc")
                return "http://127.0.0.1:4000/abc$answer"
            }

            override suspend fun show(address: String) = Unit
        }
        val chats = chats(engine { homeserver(it) }, browser = browser)
        val server = chats.findServer("chat.example")
        assertTrue(server.browser)
        answer = "?error=no"
        assertEquals("The server did not let you in. Try again.", problemOf { chats.signInWithBrowser(server) })
        answer = "?loginToken=w0rd"
        chats.signInWithBrowser(server)
        assertTrue(chats.state.value.signedIn)
        assertEquals("https://chat.example/_matrix/client/v3/login/sso/redirect?redirectUrl=http%3A%2F%2F127.0.0.1%3A4000%2Fabc", pages.last())
    }

    /** A homeserver that wants to know that it is the user first, in one of [ways]; [saysYes] once its page is through. */
    private suspend fun MockRequestHandleScope.careful(request: HttpRequestData, vararg ways: String, saysYes: () -> Boolean = { false }): HttpResponseData? {
        val path = request.url.encodedPath
        if (path != "/_matrix/client/v3/devices/D2" && path != "/_matrix/client/v3/account/deactivate") return homeserver(request)
        val body = request.body.toByteArray().decodeToString()
        val proven = "\"m.login.password\"" in body && "\"right\"" in body || "\"session\":\"S1\"" in body && saysYes()
        if (proven) return json(if (path.endsWith("deactivate")) """{"id_server_unbind_result":"success"}""" else "{}")
        val flows = ways.joinToString(",") { """{"stages":["$it"]}""" }
        return json("""{"flows":[$flows],"params":{},"session":"S1"}""", HttpStatusCode.Unauthorized)
    }

    private suspend fun MatrixChats.phone() = withTimeout(5_000) { state.first { it.devices.isNotEmpty() } }.devices.single()

    private fun signedIn() = MemoryVault(mapOf(MatrixChats.SESSION to session().write()))

    @Test
    fun anotherDeviceIsSignedOutWithThePassword() = runBlocking {
        val chats = chats(engine { careful(it, "m.login.password") }, vault = signedIn())
        val phone = chats.phone()
        assertFailsWith<NeedsPassword> { chats.signOutDevice(phone) }
        assertEquals("The password is wrong.", problemOf { chats.signOutDevice(phone, "wrong") })
        assertEquals(listOf(phone), chats.state.value.devices)
        chats.signOutDevice(phone, "right")
        assertEquals(emptyList(), chats.state.value.devices)
        assertTrue(chats.state.value.signedIn)
    }

    @Test
    fun theKpuiAccountProvesItWithoutAQuestion() = runBlocking {
        var through = false
        val chats = chats(engine {
            when (it.url.encodedPath) {
                "/_matrix/client/v3/auth/m.login.sso/fallback/web" ->
                    respond("""<a href="/_matrix/client/v3/login/sso/redirect/kpui?redirectUrl=uiaa:S1&amp;x=1">Continue</a>""")
                "/_matrix/client/v3/login/sso/redirect/kpui" -> respond(
                    "", HttpStatusCode.Found,
                    headersOf(HttpHeaders.Location to listOf("https://kpui.example/oidc/authorize?client_id=m&state=s"), HttpHeaders.SetCookie to listOf("sso=c00kie")),
                )
                "/callback" -> respond("", HttpStatusCode.Found, headersOf(HttpHeaders.Location, "https://chat.example/done")).also { through = true }
                else -> careful(it, "m.login.sso") { through }
            }
        }, kpui().signedIn(), signedIn())
        chats.signOutDevice(chats.phone())
        assertEquals(emptyList(), chats.state.value.devices)
        assertTrue(asked.any { "redirectUrl=uiaa" in it.line && "&x=1" in it.line }, "the link is read as a browser reads it")
        assertTrue(asked.none { "kpui-token" in it.line + it.bearer + it.body }, "the chat server never sees it")
        assertEquals(listOf("chat.example", "example.org", "kpui.example"), chats.state.value.contacted.map { it.server })
    }

    @Test
    fun anotherServersPageIsShownInTheBrowser() = runBlocking {
        val shown = ArrayList<String>()
        var through = false
        val browser = object : SignInBrowser {
            override suspend fun visit(page: (returnTo: String) -> String): String = error("nobody signs in")
            override suspend fun show(address: String) {
                shown += address
                through = true
            }
        }
        // Signed in to a kpui account, but its chat server is another one.
        val chats = chats(engine { careful(it, "m.login.sso") { through } }, kpui(chat = false).signedIn(), signedIn(), browser)
        val phone = chats.phone()
        val asks = async { chats.state.first { it.asksInBrowser } }
        withTimeout(10_000) { chats.signOutDevice(phone) }
        asks.await()
        assertFalse(chats.state.value.asksInBrowser)
        assertEquals(emptyList(), chats.state.value.devices)
        assertEquals(1, shown.size)
        assertTrue(shown.single().startsWith("https://chat.example/_matrix/client/v3/auth/m.login.sso/fallback/web?session=S1"), shown.single())
    }

    @Test
    fun aWayTheAppDoesNotKnowIsSaid() = runBlocking {
        val chats = chats(engine { careful(it, "m.login.recaptcha") }, vault = signedIn())
        assertEquals(
            "Your server wants to know that it is you, in a way this app can't. Do it in your account on the server's own page.",
            problemOf { chats.signOutDevice(chats.phone()) },
        )
    }

    @Test
    fun aDeletedAccountLeavesNothingBehind() = runBlocking {
        val vault = signedIn()
        val chats = chats(engine { careful(it, "m.login.password") }, vault = vault)
        chats.phone()
        assertFailsWith<NeedsPassword> { chats.deleteAccount() }
        assertTrue(chats.state.value.signedIn)
        chats.deleteAccount("right")
        val state = chats.state.value
        assertFalse(state.signedIn)
        assertEquals("Your account on example.org is deleted.", state.signedOutBecause)
        assertEquals(emptyMap(), vault.saved)
        assertTrue("\"erase\":true" in asked.last { "/deactivate" in it.line }.body)
    }

    @Test
    fun whoRunsTheServerIsAskedAtItsName() = runBlocking {
        val chats = chats(engine {
            if (it.url.toString() == "https://example.org/.well-known/matrix/support")
                json("""{"contacts":[{"email_address":"help@example.org","role":"m.role.admin"},{"matrix_id":"@admin:example.org","role":"m.role.security"}],"support_page":"javascript:alert(1)"}""")
            else homeserver(it)
        }, vault = signedIn())
        chats.phone()
        assertEquals(AboutServer(listOf("help@example.org", "@admin:example.org")), chats.aboutServer(), "only a web page is one")
        val silent = chats(engine { homeserver(it) }, vault = signedIn())
        silent.phone()
        assertEquals(AboutServer(), silent.aboutServer())
    }

    @Test
    fun aSessionThatCanNotBeReadIsNone() {
        val session = session()
        assertEquals(session, MatrixSession.read(session.write()))
        assertNull(MatrixSession.read("no JSON"))
        assertNull(MatrixSession.read("""{"address":"https://chat.example"}"""))
        assertFalse(TOKEN in session().toString())
    }

    private companion object {
        const val KPUI = "https://kpui.example"
        const val BACK = "dev.kpui.chat:/signed-in"
        const val TOKEN = "matrix-token"
    }
}
