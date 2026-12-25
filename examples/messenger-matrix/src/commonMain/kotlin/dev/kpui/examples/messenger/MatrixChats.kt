package dev.kpui.examples.messenger

import de.connect2x.trixnity.core.ErrorResponse
import de.connect2x.trixnity.core.MatrixServerException
import dev.kpui.Kpui
import dev.kpui.SecretsUnavailableException
import dev.kpui.Subscription
import dev.kpui.View
import dev.kpui.backend.AccountView
import dev.kpui.backend.Backend
import dev.kpui.backend.ProblemException
import dev.kpui.backend.SecretsVault
import dev.kpui.backend.SignedOutException
import dev.kpui.backend.TokenVault
import dev.kpui.examples.apps.Dates
import dev.kpui.examples.apps.chat.ChatBackend
import dev.kpui.examples.apps.chat.ChatDevice
import dev.kpui.examples.apps.chat.ChatProblem
import dev.kpui.examples.apps.chat.ChatServer
import dev.kpui.examples.apps.chat.ChatState
import dev.kpui.examples.apps.chat.NewMessage
import dev.kpui.examples.apps.chat.NoAccount
import dev.kpui.examples.apps.chat.Person
import io.ktor.client.engine.HttpClientEngine
import io.ktor.client.engine.okhttp.OkHttp
import io.ktor.http.HttpStatusCode
import io.ktor.http.Url
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/**
 * The chats on a Matrix homeserver: the one that belongs to the user's kpui account ([account]),
 * or any other one. So far it signs in and out and knows the user's name; the chats themselves
 * come with MESSENGER-ROADMAP C3.
 *
 * The session is in [vault] and nowhere else. A kpui account is only ever shown to the user's own
 * kpui server, and a password only to the server the user named.
 */
class MatrixChats(
    override val dates: Dates,
    private val account: Backend,
    private val browser: SignInBrowser? = null,
    private val vault: TokenVault = SecretsVault,
    private val engine: HttpClientEngine = OkHttp.create(),
) : ChatBackend {
    private val matrix = MatrixServer(engine)
    private val scope = CoroutineScope(SupervisorJob() + Kpui.uiDispatcher)
    private val held = MutableStateFlow(ChatState(ready = false))
    override val state: StateFlow<ChatState> = held.asStateFlow()

    private var session: MatrixSession? = null

    init {
        scope.launch { restore() }
    }

    private suspend fun restore() {
        val kept = try {
            vault.read(SESSION)?.let(MatrixSession::read)
        } catch (_: SecretsUnavailableException) {
            // The keyring is locked, or there is none: then the user signs in again.
            null
        }
        // Whoever signed in meanwhile did so on purpose.
        if (session == null && kept != null) show(kept) else held.update { it.copy(ready = true) }
        if (kept != null && session == kept) refresh(kept)
    }

    // Asks the server what it knows of the user, which also tells whether the session still
    // counts. Offline everything stays as it was.
    private suspend fun refresh(of: MatrixSession) {
        try {
            val devices = matrix.otherDevices(of).map { ChatDevice(it.deviceId, it.displayName ?: "A device without a name", lastUsed(it.lastSeenTs)) }
            if (session == of) held.update { it.copy(devices = devices) }
            keepName(of, matrix.name(of))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (session == of && e.isRefused()) ended()
        }
    }

    private suspend fun keepName(of: MatrixSession, name: String) {
        if (session != of || name == of.name) return
        val renamed = of.copy(name = name)
        session = renamed
        held.update { it.copy(me = it.me.copy(name = name)) }
        write(renamed)
    }

    private fun lastUsed(at: Long?): String = when (val day = at?.let(dates::day)) {
        null -> ""
        dates.day(dates.now()) -> "Last used today"
        dates.day(dates.now()) - 1 -> "Last used yesterday"
        else -> "Last used on ${dates.shortDate(day)}"
    }

    private fun show(session: MatrixSession) {
        this.session = session
        held.value = ChatState(
            signedIn = true,
            // The same colour on every device: it comes from what stays the same about a person.
            me = Person(session.name, session.userId.hashCode().mod(360).toFloat(), session.userId),
            server = session.server,
        )
    }

    private suspend fun write(session: MatrixSession) {
        if (!vault.available) return
        try {
            vault.write(SESSION, session.write())
        } catch (_: SecretsUnavailableException) {
            // It lasts as long as this run, as where no secrets are kept at all.
        }
    }

    // The server no longer knows the session: another device ended it, or the server's owner.
    private suspend fun ended() {
        val server = session?.server
        session = null
        held.value = ChatState(signedOutBecause = "$server signed this device out. Sign in again to see your chats.")
        withContext(NonCancellable) { runCatching { vault.delete(SESSION) } }
    }

    override suspend fun signIn() = asking {
        if (!account.signedIn) throw NoAccount()
        val config = try {
            account.authorized { api, token -> api.chatConfig(token) }
        } catch (e: ProblemException) {
            throw if (e.problem.code == "chat.unavailable") ChatProblem("Your kpui server has no chats yet. You can use another server.", e) else e
        }
        val home = MatrixServer.address(config.homeserver) ?: throw ChatProblem("Your kpui server names a chat server that can't be reached safely.")
        val word = matrix.wordThrough(home, config.identityProvider, config.redirectUrl) { question ->
            // Only what is asked is taken from there. The account's token goes to the kpui server
            // this device knows, wherever the question points.
            account.authorized { api, token -> api.authorize(token, Url(question).encodedQuery) }
        }
        enter { matrix.enter(home, config.serverName, word, deviceName) }
    }

    override fun accountView(onBack: () -> Unit, onSignedIn: () -> Unit): View {
        lateinit var watch: Subscription
        watch = account.onAccountChange { signedIn ->
            if (signedIn) {
                watch.cancel()
                onSignedIn()
            }
        }
        return AccountView(account, title = "kpui account", onBack = { watch.cancel(); onBack() })
    }

    override suspend fun findServer(name: String): ChatServer = asking { matrix.find(name, opensBrowser = browser != null) }

    override suspend fun signIn(server: ChatServer, username: String, password: String) = asking {
        enter { matrix.enter(server.address, server.name, username, password, deviceName) }
    }

    override suspend fun signInWithBrowser(server: ChatServer) = asking {
        val browser = browser ?: throw ChatProblem("This device can't open the server's page.")
        var returnTo = ""
        val address = browser.visit { returnTo = it; matrix.page(server, it) }
        val word = matrix.wordIn(address, returnTo)
        enter { matrix.enter(server.address, server.name, word, deviceName) }
    }

    // Runs [login] to its end even when the user gives up meanwhile: the server would keep a
    // device that nobody knows of. One that came too late is signed out again.
    private suspend fun enter(login: suspend () -> MatrixSession) {
        val asked = currentCoroutineContext()
        withContext(NonCancellable) {
            val new = login()
            if (asked.isActive) {
                show(new)
                write(new)
                scope.launch { refresh(new) }
            } else {
                runCatching { matrix.leave(new) }
            }
        }
    }

    override suspend fun signOut() {
        val old = session ?: return
        withContext(NonCancellable) {
            // Without a network the server learns nothing, but this device forgets all the same.
            withTimeoutOrNull(LEAVE_MILLIS) { runCatching { matrix.leave(old) } }
            try {
                vault.delete(SESSION)
            } catch (e: SecretsUnavailableException) {
                throw ChatProblem("This device could not forget the sign-in, because its store for passwords is locked. Unlock it and try again.", e)
            }
            session = null
            held.value = ChatState()
        }
    }

    override suspend fun rename(name: String) = asking {
        val of = session ?: return@asking
        matrix.rename(of, name)
        keepName(of, name)
    }

    // Until C3 there is no chat and nobody to write to, so nothing on the screen leads to these.
    override fun send(chatId: String, message: NewMessage) = Unit
    override fun retry(chatId: String, messageId: String) = Unit
    override fun markRead(chatId: String, tellOthers: Boolean) = Unit
    override fun setTyping(chatId: String, typing: Boolean) = Unit
    override suspend fun edit(chatId: String, messageId: String, text: String) = notYet()
    override suspend fun delete(chatId: String, messageId: String) = notYet()
    override suspend fun react(chatId: String, messageId: String, emoji: String) = notYet()
    override suspend fun vote(chatId: String, messageId: String, option: Int) = notYet()
    override suspend fun setMuted(chatId: String, muted: Boolean) = notYet()
    override suspend fun chatWith(person: Person): String = notYet()
    override suspend fun newGroup(name: String, people: List<Person>): String = notYet()
    override suspend fun leave(chatId: String) = notYet()
    override suspend fun accept(person: Person) = notYet()
    override suspend fun decline(person: Person) = notYet()
    override suspend fun invite(person: Person) = notYet()
    override suspend fun confirm(person: Person) = notYet()
    override suspend fun signOutDevice(device: ChatDevice) = notYet()

    private fun notYet(): Nothing = throw ChatProblem("This does not work here yet.")

    override fun close() {
        scope.cancel()
        engine.close()
    }

    /** What the user's other devices call this one. */
    private val deviceName get() = "kpui on ${account.deviceInfo.name}"

    // Runs [block], and puts what goes wrong in it into words.
    private suspend fun <T> asking(block: suspend () -> T): T = try {
        block()
    } catch (e: CancellationException) {
        throw e
    } catch (e: ChatProblem) {
        throw e
    } catch (e: Exception) {
        val of = session
        if (of != null && e.isRefused()) ended()
        throw problem(e)
    }

    private fun problem(e: Exception): ChatProblem = when {
        e is SignedOutException -> NoAccount()
        e is ProblemException -> ChatProblem(account.wordsFor(e.problem), e)
        e is MatrixServerException && e.statusCode == HttpStatusCode.TooManyRequests -> ChatProblem("Too many tries. Wait a minute and try again.", e)
        e is MatrixServerException && e.errorResponse is ErrorResponse.UserDeactivated -> ChatProblem("This account no longer exists.", e)
        e is MatrixServerException && e.statusCode == HttpStatusCode.Forbidden -> ChatProblem("The server does not allow this.", e)
        isNoAnswer(e) -> ChatProblem("The server can't be reached. Check its name and your connection.", e)
        else -> ChatProblem("There is no chat server at this address, or it has a problem at the moment.", e)
    }

    private fun Exception.isRefused() = this is MatrixServerException && statusCode == HttpStatusCode.Unauthorized && errorResponse is ErrorResponse.UnknownToken

    internal companion object {
        /** Where the session is in the vault. */
        const val SESSION = "kpui.chat.session"
        private const val LEAVE_MILLIS = 10_000L
    }
}
