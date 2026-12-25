package dev.kpui.examples.messenger

import de.connect2x.trixnity.client.CryptoDriverModule
import de.connect2x.trixnity.client.MatrixClient
import de.connect2x.trixnity.client.MatrixClientConfiguration
import de.connect2x.trixnity.client.MediaStoreModule
import de.connect2x.trixnity.client.RepositoriesModule
import de.connect2x.trixnity.client.create
import de.connect2x.trixnity.client.cryptodriver.vodozemac.vodozemac
import de.connect2x.trixnity.client.media.inMemory
import de.connect2x.trixnity.client.store.repository.inMemory
import de.connect2x.trixnity.clientserverapi.client.ClassicMatrixClientAuthProviderData
import de.connect2x.trixnity.core.ErrorResponse
import de.connect2x.trixnity.core.MatrixServerException
import de.connect2x.trixnity.core.model.events.m.Presence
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
import dev.kpui.examples.apps.chat.Invite
import dev.kpui.examples.apps.chat.NewMessage
import dev.kpui.examples.apps.chat.NoAccount
import dev.kpui.examples.apps.chat.Person
import io.ktor.client.engine.HttpClientEngine
import io.ktor.client.engine.okhttp.OkHttp
import io.ktor.http.HttpStatusCode
import io.ktor.http.Url
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.time.Duration.Companion.seconds

/**
 * The chats on a Matrix homeserver: the one that belongs to the user's kpui account ([account]),
 * or any other one. The chats are in memory and come from the server at each start, until they
 * are kept on the device (MESSENGER-ROADMAP C5); encrypted ones can't be opened before C4.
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
    private val held = MutableStateFlow(ChatState(ready = false, chatsKnown = false))
    override val state: StateFlow<ChatState> = held.asStateFlow()

    /** That is MESSENGER-ROADMAP C4. */
    override val encrypts: Boolean get() = false

    private var session: MatrixSession? = null

    // The chats of [session], once the server answered, and what keeps them up to date.
    private var rooms: MatrixRooms? = null
    private var client: MatrixClient? = null
    private var following: Job? = null
    private var paused = false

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
            val name = matrix.name(of)
            // Not over one the user chose meanwhile.
            if (session == of) keepName(of, name)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (session == of && e.isRefused()) ended()
        }
    }

    private suspend fun keepName(of: MatrixSession, name: String) {
        val now = session?.takeIf { it.token == of.token && it.name != name } ?: return
        val renamed = now.copy(name = name)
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
            me = Person(session.name, hueOf(session.userId), session.userId),
            server = session.server,
            chatsKnown = false,
            // They come with C7 and C13.
            sendsMore = false,
        )
        follow(session)
    }

    private fun follow(of: MatrixSession) {
        val before = following
        rooms = null
        following = scope.launch {
            before?.cancelAndJoin()
            // Not on the UI's thread: a sync after a long time is a lot to read.
            withContext(Dispatchers.Default) {
                while (true) {
                    val client = connect(of) ?: return@withContext
                    try {
                        follow(of, client)
                        return@withContext
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        // Whatever it was, a new start reads everything again.
                        held.update { it.copy(offline = true) }
                    } finally {
                        withContext(NonCancellable) { client.closeSuspending() }
                    }
                    delay(30.seconds)
                }
            }
        }
    }

    // Until the server signs the session out.
    private suspend fun follow(of: MatrixSession, client: MatrixClient) = coroutineScope {
        val now = MatrixRooms(client, this)
        now.listen()
        val run = launch { now.run { change -> if (session?.token == of.token) held.update(change) } }
        withContext(Kpui.uiDispatcher) {
            rooms = now
            this@MatrixChats.client = client
            if (!paused) client.startSync(PRESENCE)
        }
        client.loginState.first { it == MatrixClient.LoginState.LOGGED_OUT }
        run.cancel()
        scope.launch { if (session?.token == of.token) ended() }
        Unit
    }

    // Tries until the server answers; `null` when it no longer knows [of].
    private suspend fun connect(of: MatrixSession): MatrixClient? {
        var wait = 2.seconds
        while (true) {
            val client = MatrixClient.create(
                RepositoriesModule.inMemory(), MediaStoreModule.inMemory(), CryptoDriverModule.vodozemac(),
                ClassicMatrixClientAuthProviderData(Url(of.address), of.token, accessTokenExpiresInMs = null, refreshToken = null),
            ) {
                name = "chats"
                httpClientEngine = engine
                httpClientConfig = MatrixServer.limits
                deleteRooms = MatrixClientConfiguration.DeleteRooms.OnLeave
            }
            client.onSuccess { return it }
            val e = client.exceptionOrNull()
            if (e is CancellationException) throw e
            if (e is Exception && e.isRefused()) {
                scope.launch { if (session?.token == of.token) ended() }
                return null
            }
            held.update { it.copy(offline = true) }
            delay(wait)
            wait = minOf(wait * 2, 60.seconds)
        }
    }

    private suspend fun unfollow() {
        rooms = null
        client = null
        following?.cancelAndJoin()
        following = null
    }

    /**
     * Stops asking the server for news while nobody sees the chats, so that a phone in a pocket
     * can sleep; [resume] goes on where it stopped.
     */
    fun pause() {
        paused = true
        scope.launch { client?.stopSync() }
    }

    fun resume() {
        if (!paused) return
        paused = false
        scope.launch { client?.startSync(PRESENCE) }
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
        val server = session?.server ?: return
        session = null
        held.value = ChatState(signedOutBecause = "$server signed this device out. Sign in again to see your chats.")
        withContext(NonCancellable) { runCatching { vault.delete(SESSION) } }
        unfollow()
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
            unfollow()
            // Without a network the server learns nothing, but this device forgets all the same.
            withTimeoutOrNull(LEAVE_MILLIS) { runCatching { matrix.leave(old) } }
            try {
                vault.delete(SESSION)
            } catch (e: SecretsUnavailableException) {
                follow(old)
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

    // -----------------------------------------------------------------------------------------
    // The chats
    // -----------------------------------------------------------------------------------------

    private suspend fun <T> inRooms(block: suspend MatrixRooms.() -> T): T = asking {
        (rooms ?: throw ChatProblem("Your chats are still on their way. Try again in a moment.")).block()
    }

    override fun send(chatId: String, message: NewMessage) {
        rooms?.send(chatId, message)
    }

    override fun retry(chatId: String, messageId: String) {
        rooms?.retry(chatId, messageId)
    }

    override fun markRead(chatId: String, tellOthers: Boolean) {
        // The number goes at once; the server hears of it on the way.
        held.update { state -> state.copy(chats = state.chats.map { if (it.id == chatId) it.copy(unread = 0) else it }) }
        rooms?.markRead(chatId, tellOthers)
    }

    override fun setTyping(chatId: String, typing: Boolean) {
        rooms?.setTyping(chatId, typing)
    }

    override suspend fun loadOlder(chatId: String) = inRooms { loadOlder(chatId) }
    override suspend fun edit(chatId: String, messageId: String, text: String) = inRooms { edit(chatId, messageId, text) }
    override suspend fun delete(chatId: String, messageId: String) = inRooms { delete(chatId, messageId) }
    override suspend fun react(chatId: String, messageId: String, emoji: String) = inRooms { react(chatId, messageId, emoji) }
    override suspend fun setMuted(chatId: String, muted: Boolean) = inRooms { setMuted(chatId, muted) }
    override suspend fun findPeople(query: String): List<Person> = inRooms { findPeople(query) }
    override suspend fun chatWith(person: Person): String = inRooms { chatWith(person) }
    override suspend fun newGroup(name: String, people: List<Person>): String = inRooms { newGroup(name, people) }
    override suspend fun leave(chatId: String) = inRooms { leave(chatId) }
    override suspend fun accept(invite: Invite): String = inRooms { accept(invite) }
    override suspend fun decline(invite: Invite) = inRooms { leave(invite.id) }

    // Nothing on the screen leads to these: there are no polls (C13), no contacts to ask along (C9)
    // and no emoji to compare (C4).
    override suspend fun vote(chatId: String, messageId: String, option: Int) = notYet()
    override suspend fun invite(person: Person) = notYet()
    override suspend fun confirm(person: Person) = notYet()

    // The server wants the password or the browser once more for this (C10).
    override suspend fun signOutDevice(device: ChatDevice) = notYet()

    private fun notYet(): Nothing = throw ChatProblem("This does not work here yet.")

    override fun close() {
        val running = following
        scope.cancel()
        // The chats still use it to say good-bye.
        if (running == null) engine.close() else running.invokeOnCompletion { engine.close() }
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
        e is MatrixServerException && e.statusCode == HttpStatusCode.TooManyRequests -> ChatProblem("Too many tries. Wait ${minutes(e)} and try again.", e)
        e is MatrixServerException && e.errorResponse is ErrorResponse.UserDeactivated -> ChatProblem("This account no longer exists.", e)
        e is MatrixServerException && e.statusCode == HttpStatusCode.Forbidden -> ChatProblem("The server does not allow this.", e)
        isNoAnswer(e) -> ChatProblem("The server can't be reached. Check its name and your connection.", e)
        else -> ChatProblem("There is no chat server at this address, or it has a problem at the moment.", e)
    }

    // How long the server that said [e] wants to be left alone.
    private fun minutes(e: MatrixServerException): String {
        @Suppress("DEPRECATION") // The header that replaces it does not get through to here.
        val millis = (e.errorResponse as? ErrorResponse.LimitExceeded)?.retryAfterMillis ?: 0
        val minutes = (millis + 59_999) / 60_000
        return if (minutes > 1) "$minutes minutes" else "a minute"
    }

    private fun Exception.isRefused() = this is MatrixServerException && statusCode == HttpStatusCode.Unauthorized && errorResponse is ErrorResponse.UnknownToken

    internal companion object {
        /** Where the session is in the vault. */
        const val SESSION = "kpui.chat.session"
        private const val LEAVE_MILLIS = 10_000L

        /** The app says nothing about who is there, and so it tells nobody that this user is. */
        private val PRESENCE = Presence.OFFLINE
    }
}
