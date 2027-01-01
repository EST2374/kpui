package dev.kpui.examples.messenger

import de.connect2x.trixnity.client.CryptoDriverModule
import de.connect2x.trixnity.client.CustomEventContentSerializerMappings
import de.connect2x.trixnity.client.MatrixClient
import de.connect2x.trixnity.client.MatrixClientConfiguration
import de.connect2x.trixnity.client.MediaStoreModule
import de.connect2x.trixnity.client.RepositoriesModule
import de.connect2x.trixnity.client.create
import de.connect2x.trixnity.client.cryptodriver.vodozemac.vodozemac
import de.connect2x.trixnity.clientserverapi.client.ClassicMatrixClientAuthProviderData
import de.connect2x.trixnity.core.ErrorResponse
import de.connect2x.trixnity.core.MatrixServerException
import de.connect2x.trixnity.core.model.events.m.Presence
import dev.kpui.Image
import dev.kpui.Kpui
import dev.kpui.PickedFile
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
import dev.kpui.examples.apps.chat.AboutServer
import dev.kpui.examples.apps.chat.Chat
import dev.kpui.examples.apps.chat.ChatBackend
import dev.kpui.examples.apps.chat.ChatDevice
import dev.kpui.examples.apps.chat.ChatProblem
import dev.kpui.examples.apps.chat.ChatServer
import dev.kpui.examples.apps.chat.ChatState
import dev.kpui.examples.apps.chat.Contacted
import dev.kpui.examples.apps.chat.Invite
import dev.kpui.examples.apps.chat.JoinRequest
import dev.kpui.examples.apps.chat.MessageState
import dev.kpui.examples.apps.chat.NewMessage
import dev.kpui.examples.apps.chat.NoAccount
import dev.kpui.examples.apps.chat.Person
import dev.kpui.examples.apps.chat.ReadyFile
import io.ktor.client.engine.HttpClientEngine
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
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.koin.core.qualifier.named
import org.koin.dsl.module
import kotlin.io.encoding.Base64
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Duration

/**
 * The chats on a Matrix homeserver: the one that belongs to the user's kpui account ([account]),
 * or any other one. What [store] keeps of them is there at the next start, without a network too.
 * Messages are encrypted from one device to the others; who may read them is in [MatrixKeys].
 *
 * The session is in [vault] and nowhere else, and with it the key that opens [store] and the
 * recovery key. A kpui account is only ever shown to the user's own kpui server, and a password
 * only to the server the user named.
 */
class MatrixChats(
    override val dates: Dates,
    private val account: Backend,
    private val browser: SignInBrowser? = null,
    private val vault: TokenVault = SecretsVault,
    private val store: ChatStore = NoChatStore,
    private val engine: HttpClientEngine = platformEngine(),
    /** Whether this is a page in a browser, where [account] can't be signed in and [browser] is the page itself. */
    override val inPage: Boolean = false,
) : ChatBackend {
    private val matrix = MatrixServer(engine)
    private val scope = CoroutineScope(SupervisorJob() + Kpui.uiDispatcher)
    private val held = MutableStateFlow(ChatState(ready = false, chatsKnown = false))
    override val state: StateFlow<ChatState> = held.asStateFlow()

    private var session: MatrixSession? = null

    // The chats of [session], once the server answered, and what keeps them up to date.
    private var rooms: MatrixRooms? = null
    private var keys: MatrixKeys? = null
    private val running = MutableStateFlow<MatrixClient?>(null)
    private var following: Job? = null
    private var paused = false

    init {
        scope.launch { restore() }
    }

    private suspend fun restore() {
        val kept = try {
            vault.read(SESSION).let { text ->
                val found = text?.let(MatrixSession::read)
                // Nobody can open what is there without a session. Nobody signs in this early.
                if (found == null) forget()
                found
            }
        } catch (_: SecretsUnavailableException) {
            // The keyring is locked, or there is none: then the user signs in again.
            null
        }
        // Whoever signed in meanwhile did so on purpose.
        if (session == null && kept != null) show(kept) else held.update { it.copy(ready = true) }
        if (kept != null && session?.token == kept.token) refresh(kept)
    }

    // Asks the server what it knows of the user, which also tells whether the session still
    // counts. Offline everything stays as it was.
    private suspend fun refresh(of: MatrixSession) {
        try {
            devices(of)
            val profile = matrix.profile(of)
            // Not over what the user chose meanwhile.
            keep(of) { it.copy(name = if (it.name == of.name) profile.name else it.name, picture = if (it.picture == of.picture) profile.picture else it.picture) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (session?.token == of.token && e.isRefused()) ended()
        }
    }

    private suspend fun devices(of: MatrixSession) {
        val devices = matrix.otherDevices(of).map { ChatDevice(it.deviceId, it.displayName ?: "A device without a name", lastUsed(it.lastSeenTs)) }
        if (session?.token == of.token) held.update { it.copy(devices = devices) }
    }

    /** Whom this device talks to for [of]: whatever is asked in here goes to one of them, and nowhere else. */
    private fun contacted(of: MatrixSession): List<Contacted> = listOfNotNull(
        Contacted(Url(of.address).host, "Your chat server. Everything you do here goes through it."),
        MatrixServer.address(of.server)?.let { Contacted(Url(it).host, "Where the name of your chat server leads. It says how to reach it, and who runs it.") },
        of.pushes?.let { Contacted(Url(it).host, "Wakes this device when a message is there. It learns that, but not from whom or what it says.") },
        account.takeIf { it.signedIn }?.let { Contacted(Url(it.server).host, "Your kpui account. It tells the chat server who you are when you sign in.") },
    ).distinctBy { it.server }

    // How others see the user changed.
    private suspend fun keep(of: MatrixSession, change: (MatrixSession) -> MatrixSession) {
        val now = session?.takeIf { it.token == of.token } ?: return
        val changed = change(now)
        if (changed == now) return
        session = changed
        held.update { it.copy(me = it.me.copy(name = changed.name, picture = changed.picture)) }
        write()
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
            me = Person(session.name, hueOf(session.userId), session.userId, session.picture),
            server = session.server,
            chatsKnown = false,
            sendsMore = false,
            contacted = contacted(session),
        )
        follow(session)
    }

    private fun follow(of: MatrixSession) {
        val before = following
        rooms = null
        keys = null
        following = scope.launch {
            before?.cancelAndJoin()
            // Not on the UI's thread: a store and a sync after a long time are a lot to read.
            withContext(Dispatchers.Default) { keepUp(of) }
        }
    }

    // Until the server no longer knows [of].
    private suspend fun keepUp(of: MatrixSession) {
        // Without a place for its key the store would be closed for ever after this run.
        val store = if (vault.available) store else NoChatStore
        var wait = FIRST_WAIT
        // What an earlier session left, or a first start that did not get to its end, is of no use.
        var begins = !of.kept
        while (true) {
            try {
                if (begins) store.forget()
                store.use(Base64.decode(of.storeKey)) { repositories, media ->
                    // Nothing of the client may use the store once this is over, and it only ends by itself.
                    val life = SupervisorJob()
                    try {
                        val client = client(of, repositories, media, life, begins)
                        if (begins) withContext(Kpui.uiDispatcher) { keepStore(of) }
                        begins = false
                        wait = LATER_WAIT
                        held.update { it.copy(waitsFor = null) }
                        try {
                            follow(of, client)
                        } finally {
                            running.value = null
                            withContext(NonCancellable) { client.closeSuspending() }
                        }
                    } finally {
                        withContext(NonCancellable) { life.cancelAndJoin() }
                    }
                }
                return
            } catch (e: CancellationException) {
                throw e
            } catch (_: ChatStoreTaken) {
                held.update { it.copy(waitsFor = "Your chats are open in another window of this app. Close it to see them here.") }
                delay(FIRST_WAIT)
                continue
            } catch (_: StoreLost) {
                begins = true
                continue
            } catch (_: DeviceLost) {
                scope.launch { if (session?.token == of.token) startAgain(of) }
                return
            } catch (e: Exception) {
                if (e.isRefused()) {
                    scope.launch { if (session?.token == of.token) ended() }
                    return
                }
                // Whatever else it was, a new start reads everything again.
                held.update { it.copy(offline = true) }
            }
            delay(wait)
            wait = minOf(wait * 2, 60.seconds)
        }
    }

    // Until the server signs the session out.
    private suspend fun follow(of: MatrixSession, client: MatrixClient) = coroutineScope {
        val now = MatrixRooms(client, this)
        val change = { change: (ChatState) -> ChatState -> if (session?.token == of.token) held.update(change) }
        val keys = MatrixKeys(client, this, now, KeyVault(of), proof(of), change)
        now.listen()
        // Whoever sees a chat can write in it.
        withContext(Kpui.uiDispatcher) {
            rooms = now
            this@MatrixChats.keys = keys
        }
        val run = launch {
            launch { now.run(change) }
            // Read from the store before anybody can leave a chat.
            if (inPage) launch { holdNotifications(client) }
            keys.run()
        }
        // From here a failure is one of the whole session, which starts again as after any other.
        val over = launch { failWhenOver(client.di.get<CoroutineScope>().coroutineContext.job) }
        withContext(Kpui.uiDispatcher) {
            running.value = client
            if (!paused) client.startSync(PRESENCE)
        }
        client.loginState.first { it == MatrixClient.LoginState.LOGGED_OUT }
        run.cancel()
        over.cancel()
        scope.launch { if (session?.token == of.token) ended() }
        Unit
    }

    /**
     * The client with what [repositories] hold, which needs no network. Where it [begins] they are
     * empty, and the server is told of this device first.
     */
    private suspend fun client(of: MatrixSession, repositories: RepositoriesModule, media: MediaStoreModule, life: Job, begins: Boolean): MatrixClient {
        // Others would go on writing for the keys that are lost, and never see why nobody reads it.
        if (begins && matrix.hasKeys(of)) throw DeviceLost()
        // With the token the client would ask the server about it again, and not start offline.
        val token = if (begins) ClassicMatrixClientAuthProviderData(Url(of.address), of.token, accessTokenExpiresInMs = null, refreshToken = null) else null
        val client = MatrixClient.create(repositories, media, CryptoDriverModule.vodozemac(), token, Dispatchers.Default + life) {
            name = "chats"
            httpClientEngine = engine
            httpClientConfig = MatrixServer.limits
            deleteRooms = MatrixClientConfiguration.DeleteRooms.OnLeave
            // Kpui.images keeps what is shown; the files would stay in memory a second time.
            cacheExpireDurations = cacheExpireDurations.copy(media = Duration.ZERO)
            if (inPage) modulesFactories = withoutNotifications(modulesFactories)
            modulesFactories += { module { single<CustomEventContentSerializerMappings>(named("polls")) { pollEvents } } }
            modulesFactories += { module { single<CustomEventContentSerializerMappings>(named("voice")) { voiceEvents } } }
        }
        client.onSuccess { return it }
        val e = client.exceptionOrNull()!!
        // Without a token it wants to find what an earlier start kept.
        throw if (!begins && (e is IllegalArgumentException || e is IllegalStateException && e !is CancellationException)) StoreLost() else e
    }

    /** The store was damaged or removed, though the session is still there. */
    private class StoreLost : Exception()

    /** The server knows this device by keys that are no longer here. */
    private class DeviceLost : Exception()

    // Only another device, with keys of its own, can go on from here.
    private suspend fun startAgain(of: MatrixSession) {
        withTimeoutOrNull(LEAVE_MILLIS) { runCatching { matrix.leave(of) } }
        if (session?.token == of.token) ended("Your chats on this device were damaged. Sign in again, and they come back.")
    }

    // What the session keeps of the user's keys. The keys are made off the UI's thread.
    private inner class KeyVault(private val of: MatrixSession) : MatrixKeys.Vault {
        private val now get() = session?.takeIf { it.token == of.token }
        override val recoveryKey: RecoveryKey? get() = now?.recoveryKey
        override val password: String? get() = enteredWith

        override suspend fun keep(key: RecoveryKey?) = withContext(Kpui.uiDispatcher) {
            session = (now ?: return@withContext).copy(recoveryKey = key)
            // Its first keys are made, so nobody asks for it again.
            if (key?.step != RecoveryKey.Step.Making) enteredWith = null
            write()
        }
    }

    // The password of a sign-in that has just been, until the account has its keys. It is never written down.
    @Volatile private var enteredWith: String? = null

    // From now on a start goes on with what is in the store.
    private suspend fun keepStore(of: MatrixSession) {
        val now = session?.takeIf { it.token == of.token } ?: return
        val new = now.copy(kept = true)
        session = new
        write()
    }

    // Without its key nobody reads the store any more, so it does no harm where it can't be removed.
    private suspend fun forget() {
        try {
            store.forget()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
        }
    }

    private suspend fun unfollow() {
        enteredWith = null
        rooms = null
        keys = null
        running.value = null
        following?.cancelAndJoin()
        following = null
    }

    /**
     * Stops asking the server for news while nobody sees the chats, so that a phone in a pocket
     * can sleep; [resume] goes on where it stopped, and [catchUp] looks once.
     */
    fun pause() {
        paused = true
        scope.launch { running.value?.stopSync() }
    }

    fun resume() {
        if (!paused) return
        paused = false
        scope.launch { running.value?.startSync(PRESENCE) }
    }

    /**
     * Asks the server once for what is new, also while [pause]d, and returns when it is in
     * [state]. `false` says that this took too long, or that nobody is signed in.
     */
    suspend fun catchUp(): Boolean {
        val caughtUp = withTimeoutOrNull(CATCH_UP_MILLIS) {
            state.first { it.ready }
            if (session == null) return@withTimeoutOrNull false
            val client = running.first { it != null }!!
            // Else what is new comes by itself.
            while (paused) {
                try {
                    if (client.syncOnce(PRESENCE).isSuccess) break
                } catch (e: CancellationException) {
                    // That is also how it ends when somebody else stops the client meanwhile.
                    currentCoroutineContext().ensureActive()
                }
            }
            val rooms = rooms ?: return@withTimeoutOrNull false
            withTimeoutOrNull(SETTLED_MILLIS) { rooms.settled() }
            true
        }
        return caughtUp == true
    }

    /** Waits until the server has what the user wrote, but no longer than a phone may be kept awake for it. */
    suspend fun sent(): Boolean = withTimeoutOrNull(CATCH_UP_MILLIS) {
        state.first { it.chats.none { chat -> chat.messages.any { message -> message.state == MessageState.Sending } } }
    } != null

    /**
     * Has the server say at [endpoint], which a push server gave out for this device, when
     * something is new; `null` ends that. The user's server and the push server learn from each
     * other that something came and in which chat, but not from whom or what.
     */
    suspend fun pushTo(endpoint: String?) = asking {
        pushing.withLock {
            val of = session ?: return@withLock
            if (of.pushes == endpoint) return@withLock
            if (endpoint != null) {
                val gateway = matrix.gateway(endpoint) ?: throw ChatProblem("The server that would wake this phone takes no messages from chat servers.")
                matrix.push(of, endpoint, gateway, deviceName)
            }
            of.pushes?.let { matrix.stopPush(of, it) }
            val now = (session?.takeIf { it.token == of.token } ?: return@withLock).copy(pushes = endpoint)
            session = now
            held.update { it.copy(contacted = contacted(now)) }
            write()
        }
    }

    private val pushing = Mutex()

    // The session as it is now: what changes about it changes in more than one place.
    private suspend fun write() {
        if (!vault.available) return
        writing.withLock {
            try {
                vault.write(SESSION, (session ?: return).write())
            } catch (_: SecretsUnavailableException) {
                // It lasts as long as this run, as where no secrets are kept at all.
            }
        }
    }

    private val writing = Mutex()

    // The server no longer knows the session: another device ended it, or the server's owner.
    private suspend fun ended(because: String? = null) {
        // The server signs out an account that is being deleted before it says that it is.
        if (deleting) return
        val server = session?.server ?: return
        session = null
        held.value = ChatState(signedOutBecause = because ?: "$server signed this device out. Sign in again to see your chats.")
        withContext(NonCancellable) { runCatching { vault.delete(SESSION) } }
        unfollow()
        if (session == null) forget()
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
        enter { matrix.enter(server.address, server.name, username, password, deviceName).also { enteredWith = password } }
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
                write()
                scope.launch { refresh(new) }
            } else {
                runCatching { matrix.leave(new) }
            }
        }
    }

    override suspend fun signOut() {
        val old = session ?: return
        withContext(NonCancellable) {
            // What came in the last second is not in the backup yet, and only here.
            withTimeoutOrNull(BACKUP_MILLIS) { keys?.backedUp() }
            unfollow()
            // Without a network the server learns nothing, but this device forgets all the same.
            withTimeoutOrNull(LEAVE_MILLIS) {
                old.pushes?.let { runCatching { matrix.stopPush(old, it) } }
                runCatching { matrix.leave(old) }
            }
            try {
                vault.delete(SESSION)
            } catch (e: SecretsUnavailableException) {
                follow(old)
                throw ChatProblem("This device could not forget the sign-in, because its store for passwords is locked. Unlock it and try again.", e)
            }
            session = null
            forget()
            held.value = ChatState()
        }
    }

    override suspend fun loadDevices() = asking { session?.let { devices(it) } ?: Unit }

    override suspend fun signOutDevice(device: ChatDevice, password: String?) = asking {
        val of = session ?: return@asking
        matrix.signOut(of, device.id, proof(of), password)
        if (session?.token == of.token) held.update { it.copy(devices = it.devices - device) }
    }

    override suspend fun deleteAccount(password: String?) = asking {
        val of = session ?: return@asking
        deleting = true
        try {
            matrix.delete(of, proof(of), password)
            withContext(NonCancellable) {
                session = null
                held.value = ChatState(signedOutBecause = "Your account on ${of.server} is deleted.")
                // Where the store for secrets is locked an old session stays, and the server refuses it.
                runCatching { vault.delete(SESSION) }
                unfollow()
                forget()
            }
        } finally {
            deleting = false
        }
    }

    // While the user's account is being deleted. The news of it can come from two sides.
    private var deleting = false

    override suspend fun aboutServer(): AboutServer = asking {
        val of = session ?: return@asking AboutServer()
        // The kpui account can have come or gone since the sign-in.
        held.update { it.copy(contacted = contacted(of)) }
        val says = matrix.support(of) ?: return@asking AboutServer()
        AboutServer(
            contacts = says.contacts.flatMap { listOfNotNull(it.emailAddress, it.userId?.full) }.distinct(),
            page = says.supportPage?.takeIf { it.startsWith("https://") },
        )
    }

    /** Tells the server of [of] that it is the user: by their kpui account, their password, or in the browser. */
    private fun proof(of: MatrixSession) = MatrixProof(
        of.userId, browser,
        quietly = { page ->
            // Whoever came with a kpui account has no password at the chat server, and no browser
            // knows them: their kpui server signs in only a device that has its token.
            fromAccount(of) && matrix.confirmThrough(of.address, page) { question ->
                account.authorized { api, token -> api.authorize(token, Url(question).encodedQuery) }
            }
        },
        inBrowser = { asks -> held.update { it.copy(asksInBrowser = asks) } },
    )

    // Whether the chat server is the one that belongs to the kpui account of this device.
    private suspend fun fromAccount(of: MatrixSession): Boolean = account.signedIn && try {
        account.authorized { api, token -> api.chatConfig(token) }.let { MatrixServer.address(it.homeserver) == of.address }
    } catch (_: ProblemException) {
        false
    } catch (_: SignedOutException) {
        false
    }

    override suspend fun rename(name: String) = asking {
        val of = session ?: return@asking
        matrix.rename(of, name)
        keep(of) { it.copy(name = name) }
    }

    override suspend fun setPicture(file: PickedFile?) = inRooms {
        val of = session ?: return@inRooms
        val picture = file?.let { files.uploadFace(it) }
        matrix.setPicture(of, picture)
        keep(of) { it.copy(picture = picture) }
    }

    override suspend fun face(picture: String, side: Int): Image? = inRooms { files.face(picture, side) }

    // -----------------------------------------------------------------------------------------
    // The chats
    // -----------------------------------------------------------------------------------------

    private suspend fun <T> inRooms(block: suspend MatrixRooms.() -> T): T = asking {
        (rooms ?: throw ChatProblem("Your chats are still on their way. Try again in a moment.")).block()
    }

    private suspend fun <T> withKeys(block: suspend MatrixKeys.() -> T): T = asking { (keys ?: throw MatrixRooms.NotReached()).block() }

    override suspend fun keyKept() = withKeys { keyKept() }
    override suspend fun unlock(recoveryKey: String) = withKeys { unlock(recoveryKey) }
    override suspend fun newKey(password: String?) = withKeys { newKey(password) }
    override suspend fun compare(person: Person?) = withKeys { compare(person) }
    override suspend fun acceptComparing() = withKeys { accept() }
    override suspend fun emojiMatch(): Boolean = withKeys { match() }
    override suspend fun emojiDiffer() = withKeys { differ() }
    override suspend fun stopComparing() = withKeys { stop() }

    override fun send(chatId: String, message: NewMessage) {
        rooms?.send(chatId, message)
    }

    override suspend fun prepare(file: PickedFile, original: Boolean): ReadyFile = inRooms { files.prepare(file, original) }
    override suspend fun again(chatId: String, messageId: String): ReadyFile = inRooms { again(chatId, messageId) }
    override suspend fun file(chatId: String, messageId: String): ByteArray = inRooms { file(chatId, messageId) }
    override suspend fun picture(chatId: String, messageId: String, whole: Boolean, width: Int, height: Int): Image? = inRooms { picture(chatId, messageId, whole, width, height) }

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
    override suspend fun wholeChat(chatId: String): Chat = inRooms { withContext(Dispatchers.Default) { whole(chatId) } }
    override suspend fun edit(chatId: String, messageId: String, text: String) = inRooms { edit(chatId, messageId, text) }
    override suspend fun delete(chatId: String, messageId: String) = inRooms { delete(chatId, messageId) }
    override suspend fun react(chatId: String, messageId: String, emoji: String) = inRooms { react(chatId, messageId, emoji) }
    override suspend fun setMuted(chatId: String, muted: Boolean) = inRooms { setMuted(chatId, muted) }
    override suspend fun findPeople(query: String): List<Person> = inRooms { findPeople(query) }
    override suspend fun chatWith(person: Person): String = inRooms { chatWith(person) }
    override suspend fun newGroup(name: String, people: List<Person>, picture: PickedFile?): String = inRooms { newGroup(name, people, picture) }
    override suspend fun leave(chatId: String) = inRooms { leave(chatId) }
    override suspend fun loadPeople(chatId: String) = inRooms { loadPeople(chatId) }
    override suspend fun renameGroup(chatId: String, name: String) = inRooms { renameGroup(chatId, name) }
    override suspend fun setGroupPicture(chatId: String, file: PickedFile?) = inRooms { setGroupPicture(chatId, file) }
    override suspend fun addPeople(chatId: String, people: List<Person>) = inRooms { addPeople(chatId, people) }
    override suspend fun removePerson(chatId: String, person: Person) = inRooms { removePerson(chatId, person) }
    override suspend fun setAdmin(chatId: String, person: Person, admin: Boolean) = inRooms { setAdmin(chatId, person, admin) }
    override suspend fun setModerator(chatId: String, person: Person, moderator: Boolean) = inRooms { setModerator(chatId, person, moderator) }
    override suspend fun keepOut(chatId: String, person: Person) = inRooms { keepOut(chatId, person) }
    override suspend fun letIn(chatId: String, person: Person) = inRooms { letIn(chatId, person) }
    override suspend fun setOpen(chatId: String, open: Boolean, asksFirst: Boolean) = inRooms { setOpen(chatId, open, asksFirst) }
    override fun isGroupLink(text: String): Boolean = GroupLink.parse(text) != null
    override suspend fun join(link: String): String? = inRooms { join(link) }
    override suspend fun takeBack(request: JoinRequest) = inRooms { leave(request.id) }
    override suspend fun accept(invite: Invite): String = inRooms { accept(invite) }
    override suspend fun decline(invite: Invite) = inRooms { leave(invite.id) }

    override suspend fun vote(chatId: String, messageId: String, option: Int) = inRooms { vote(chatId, messageId, option) }
    override suspend fun endPoll(chatId: String, messageId: String) = inRooms { endPoll(chatId, messageId) }

    // Nothing on the screen leads to this: nobody can be asked to come to the server.
    override suspend fun invite(person: Person) = notYet()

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
        private const val BACKUP_MILLIS = 4_000L

        /** How long a look for news may take, and in it what is done with the answer. */
        private const val CATCH_UP_MILLIS = 25_000L
        private const val SETTLED_MILLIS = 6_000L

        /** How long to wait before the next try: at first, and after the chats have been there. */
        private val FIRST_WAIT = 2.seconds
        private val LATER_WAIT = 30.seconds

        /** The app says nothing about who is there, and so it tells nobody that this user is. */
        private val PRESENCE = Presence.OFFLINE
    }
}
