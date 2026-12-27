package dev.kpui.backend

import dev.kpui.Entity
import dev.kpui.Kpui
import dev.kpui.SettingsStore
import dev.kpui.Subscription
import dev.kpui.Window
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.io.IOException
import java.io.OutputStream
import java.io.RandomAccessFile
import java.net.URI
import java.net.URISyntaxException
import java.nio.channels.OverlappingFileLockException

/**
 * Where the tokens are kept: [Kpui.secrets] in the apps ([SecretsVault]), a map in the tests.
 * The calls suspend, as a keyring may ask the user to unlock it.
 */
interface TokenVault {
    /** Whether this platform keeps secrets at all; without, signing in keeps the tokens for this run only. */
    val available: Boolean get() = true

    /** The value under [key], or `null`. */
    suspend fun read(key: String): String?

    /** Keeps [value] under [key]. */
    suspend fun write(key: String, value: String)

    /** Forgets [key]. */
    suspend fun delete(key: String)
}

/** [TokenVault] in [Kpui.secrets]: Android's Keystore, the desktop's Secret Service. */
object SecretsVault : TokenVault {
    override val available: Boolean get() = Kpui.secrets.available
    override suspend fun read(key: String): String? = Kpui.secrets.read(key)
    override suspend fun write(key: String, value: String) = Kpui.secrets.write(key, value)
    override suspend fun delete(key: String) = Kpui.secrets.delete(key)
}

/** A [TokenVault] in memory, for the tests and for platforms that keep no secrets. */
class MemoryVault(values: Map<String, String> = emptyMap()) : TokenVault {
    private val values = HashMap(values)

    /** What is kept now. */
    val saved: Map<String, String> get() = synchronized(values) { values.toMap() }

    override suspend fun read(key: String): String? = synchronized(values) { values[key] }
    override suspend fun write(key: String, value: String) { synchronized(values) { values[key] = value } }
    override suspend fun delete(key: String) { synchronized(values) { values.remove(key) } }
}

/**
 * This device's link to a kpui-backend: the server, the account signed in on it, and its other
 * devices. Apps share one per process ([Backend.shared] on the phone and the desktop) and show
 * [AccountView] to sign in, out, and to revoke a lost phone.
 *
 * The server's address and who is signed in are kept in [settings]; the tokens in [vault], never
 * in the settings. Every call goes through [authorized], which renews an expired access token
 * once, and on a session the server ended (revoked from another device, or a copied refresh
 * token) signs this device out: [signedOutBecause] says why, and the data stays on the device.
 */
class Backend(
    private val settings: SettingsStore,
    /** What this device calls itself when it signs in. */
    val deviceInfo: DeviceInfo,
    private val vault: TokenVault = SecretsVault,
    /** Set where the platform guards the user's own network ([HomeNetwork]). */
    private val homeNetwork: HomeNetwork? = null,
    /** Searches the user's own network for servers. */
    private val finder: ServerFinder = ServerSearch,
    /** Which app this is, for the server and for the way to its update. */
    val app: AppInfo? = null,
    private val transportFor: (server: String) -> HttpTransport = { UrlTransport(it, trustedAt(settings)[it] as? String, app = app) },
) : Entity() {
    /** The server's address, as last entered. */
    var server: String by state(settings[SERVER] ?: "")
        private set

    /** The signed-in account, `null` when signed out. */
    var account: Account? by state(settings[ACCOUNT]?.let { runCatching { Account.of(Json.parseObject(it)) }.getOrNull() })
        private set

    /** This device's id on the server, while signed in. */
    var deviceId: String? by state(settings[DEVICE])
        private set

    /** The account's devices, as last listed ([loadDevices]). */
    var devices: List<Device> by state(emptyList())
        private set

    /** The passwords of other programs ([loadAppPasswords]); `null` until listed, and where the server has none. */
    var appPasswords: List<AppPassword>? by state(null)
        private set

    /** Whether a sign-in is under way. */
    var signingIn: Boolean by state(false)
        private set

    /** Why the last sign-in failed, in words for the user; `null` after one that worked. */
    var signInError: String? by state(null)
        private set

    /**
     * Whether the account that the last sign-in named wants a code of its authenticator app as
     * well; the password was right. The next [signIn] with a code answers it, [forgetCode] takes it back.
     */
    var needsCode: Boolean by state(false)
        private set

    /** Why this device was signed out without the user asking, while that should be shown. */
    var signedOutBecause: String? by state(null)
        private set

    /** The permission that the last call failed for want of ([permissionFor]), or `null`. */
    var barredBy: String? by state(null)
        private set

    /**
     * The server that the last call met and nobody vouches for, until the user takes it ([trust])
     * or not ([distrust]); `null` when there is no such question.
     */
    var unknownServer: UnknownServer? by state(null)
        private set

    /** What the last [findServers] found; `null` before the first one and while one runs. */
    var foundServers: List<FoundServer>? by state(null)
        private set

    /** Whether [findServers] runs. */
    var searching: Boolean by state(false)
        private set

    /** The contract the server serves, as its last answer said; `null` for a server older than 0.21.0, and before the first answer. */
    var serverContract: String? by state(null)
        private set

    /** Whether the last try to sign in failed because the server no longer takes this version of the app. */
    var signInOutdated: Boolean by state(false)
        private set

    /** Whether an account is signed in. */
    val signedIn: Boolean get() = account != null

    /**
     * A file that this device's programs with the same account and vault take turns with to renew
     * its tokens, on a computer where each app is a program of its own. After an hour's sleep all of
     * them want new ones at once, and a refresh token used twice ends the session of them all.
     */
    var turns: File? = null

    private val listeners = ArrayList<(Boolean) -> Unit>()
    private val refreshing = Mutex()
    private var access: String? = null

    // When this device last searched the network for a server that had moved, in nanoseconds.
    private val moving = Mutex()
    private var searchedAt: Long? = null

    /** The calls, to the server last signed in to. */
    val api: BackendApi get() = apiAt(server)

    private fun apiAt(address: String) = BackendApi(transportFor(address)) { serverContract = it }

    /** Calls [listener] with [signedIn] whenever the account comes or goes, until it is cancelled or [release]. */
    fun onAccountChange(listener: (signedIn: Boolean) -> Unit): Subscription {
        listeners += listener
        return Subscription { listeners -= listener }
    }

    /**
     * The permission this app still lacks to reach [server], by its platform's name: that for the
     * user's own network, when the server is there. `null` when nothing stands in the way.
     */
    suspend fun permissionFor(server: String = this.server): String? {
        val guard = homeNetwork?.takeUnless { it.allowed } ?: return null
        val address = normalize(server) ?: return null
        return guard.permission.takeIf { HomeNetwork.has(address) }
    }

    /** The permission without which [findServers] finds nothing, by its platform's name, or `null`. */
    val permissionToSearch: String? get() = homeNetwork?.takeUnless { it.allowed }?.permission

    /** Searches the user's own network for kpui servers, for two seconds, into [foundServers]. */
    suspend fun findServers() {
        if (searching) return
        searching = true
        foundServers = null
        try {
            foundServers = finder.find { false }
        } finally {
            searching = false
        }
    }

    /**
     * Whether the server is somewhere else than at [last] by now. The router may give a computer
     * at home another address: the server with the certificate that the user took is searched for,
     * and [server] changes once it answered from there with that certificate. At most once a
     * minute, as a phone that left home cannot reach its server for hours.
     */
    private suspend fun moved(last: String): Boolean = moving.withLock {
        if (server != last) return true
        val certificate = trustedAt(settings)[last] as? String ?: return false
        if (permissionToSearch != null) return false
        val time = System.nanoTime()
        searchedAt?.let { if (time - it < SEARCH_AGAIN_NANOS) return false }
        searchedAt = time
        val code = UnknownServer(last, certificate, changed = false).code
        val candidates = finder.find { it.code == code && it.address != last }.filter { it.code == code && it.address != last }
        for (candidate in candidates) {
            val before = settings[TRUSTED]
            // From here on only this certificate is accepted there, so an answer is the server's own.
            trust(UnknownServer(candidate.address, certificate, changed = false))
            try {
                transportFor(candidate.address).send(HttpRequest("GET", "/healthz"))
            } catch (e: IOException) {
                if (before != null) settings[TRUSTED] = before
                continue
            }
            server = candidate.address
            settings[SERVER] = candidate.address
            return true
        }
        false
    }

    /** Looks again whether [barredBy] still holds: the user may have answered, or been to the settings. */
    fun checkBarred() {
        if (homeNetwork?.allowed != false) barredBy = null
    }

    /** Takes the certificate of [server] from now on, and no other at its address: the user compared its code. */
    fun trust(server: UnknownServer) {
        settings[TRUSTED] = Json.write(trustedAt(settings) + (server.address to server.certificate))
        unknownServer = null
    }

    /** Puts the question about [unknownServer] aside; the next call asks again. */
    fun distrust() {
        unknownServer = null
    }

    /**
     * A certificate that was taken at another address is this user's server too: the network gave it
     * a new address, and nobody else has its key. Says whether [server] was one, which is then trusted.
     */
    private fun knownElsewhere(server: UnknownServer): Boolean {
        if (server.certificate !in trustedAt(settings).values) return false
        trust(server)
        return true
    }

    /**
     * Signs this device in to [server] as [username], in capital or small letters. On success the
     * account and this device are kept, and the listeners hear of it; on failure [signInError] says
     * why. An account with an authenticator app sets [needsCode] instead: then once more, with [code]
     * (six digits, or one of the recovery codes).
     */
    suspend fun signIn(server: String, username: String, password: String, code: String? = null): Boolean = enter(server) { api ->
        api.login(username.trim().lowercase(), password, deviceInfo, code?.trim()?.ifEmpty { null })
    }

    /**
     * Makes a new account on [server] with an [invite] of its admin and signs this device in to it.
     * [displayName] is how others read the name; for the rest see [signIn]. What the server would
     * not take anyway is said before anything is sent ([problemOf]).
     */
    suspend fun register(server: String, invite: String, username: String, displayName: String, password: String): Boolean {
        needsCode = false
        problemOf(invite, username, displayName, password)?.let {
            signInError = it
            return false
        }
        return enter(server) { api -> api.register(invite.trim(), username.trim().lowercase(), displayName.trim(), password, deviceInfo) }
    }

    /** Takes [needsCode] and [signInError] back: the user names another account, or makes one. */
    fun forgetCode() {
        needsCode = false
        signInError = null
    }

    // Gets a session from [server] by [ask] and keeps it, or says why there is none.
    private suspend fun enter(server: String, ask: suspend (BackendApi) -> Session): Boolean {
        val address = normalize(server)
        if (address == null) {
            signInError = if (unprotected(server)) UNPROTECTED else "Enter the server's address, such as https://kpui.example.org"
            return false
        }
        signingIn = true
        signInError = null
        signInOutdated = false
        unknownServer = null
        try {
            // Without the permission the call would only run into its time limit.
            permissionFor(address)?.let {
                barredBy = it
                signInError = BARRED
                return false
            }
            val session = try {
                ask(apiAt(address))
            } catch (e: UnknownServerException) {
                if (knownElsewhere(e.server)) ask(apiAt(address)) else throw e
            }
            this.server = address
            settings[SERVER] = address
            keep(session)
            needsCode = false
            signedOutBecause = null
            barredBy = null
            listeners.toList().forEach { it(true) }
            return true
        } catch (e: CancellationException) {
            throw e
        } catch (e: ProblemException) {
            signInOutdated = e.problem.code == CLIENT_OUTDATED
            // Asking for the code is no failure: the password was right, and the form says what is missing.
            if (e.problem.code == "auth.totp_required") needsCode = true else signInError = wordsFor(e.problem)
            return false
        } catch (e: UnknownServerException) {
            unknownServer = e.server
            return false
        } catch (e: IOException) {
            barredBy = permissionFor(address)
            signInError = if (barredBy != null) BARRED
            else "$address cannot be reached. Check the address, and that the server is running. (${e.message ?: e::class.simpleName})"
            return false
        } catch (e: IllegalArgumentException) {
            signInError = NO_SERVER
            return false
        } finally {
            signingIn = false
        }
    }

    /** What [problem] means for the user, in a sentence or two. */
    fun wordsFor(problem: Problem): String = when (val code = problem.code) {
        "auth.invalid_credentials" -> "The username or the password is wrong."
        "auth.totp_invalid" -> CODE_REFUSED
        "auth.password_mismatch" -> "This is not the password of your account."
        "auth.invite_invalid" -> "This invite was used already, or is too old. If you just made your account with it, sign in. " +
            "Otherwise ask the server's admin for a new one."
        "auth.username_taken" -> "Another account has this username. Choose a different one."
        CLIENT_OUTDATED -> "This version of the app is too old for the server. Update the app, then try again."
        "rate_limited" -> "Too many tries. Wait a minute and try again."
        else -> when {
            // No answer of kpui's: what stands at the address has pages of its own, or stands before a server that is down.
            code.startsWith("http.5") -> "The server has a problem at the moment. Try again later."
            code.startsWith("http.") -> NO_SERVER
            else -> problem.detail ?: problem.title.ifBlank { "The server refused: $code" }
        }
    }

    /** Signs this device out: tells the server when it can, and forgets the tokens either way. */
    suspend fun signOut() {
        val token = access ?: tokens.read(ACCESS)
        if (token != null) {
            try {
                api.logout(token)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // Offline, or already ended: the tokens go anyway, and the server ends them in time.
            }
        }
        forget(null)
    }

    /** Lists the account's devices into [devices]; nothing when signed out or offline. */
    suspend fun loadDevices() {
        if (!signedIn) return
        try {
            devices = authorized { api, token -> api.devices(token) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // The list stays as it was; the screen shows it with the account.
        }
    }

    /** Signs [device] out on the server, and lists the devices again. Revoking this one signs out here too. */
    suspend fun revoke(device: Device) {
        if (device.current) {
            signOut()
            return
        }
        authorized { api, token -> api.revokeDevice(token, device.id) }
        loadDevices()
    }

    /** Lists the passwords of other programs into [appPasswords]; it stays as it was when that fails. */
    suspend fun loadAppPasswords() {
        if (!signedIn) return
        try {
            appPasswords = authorized { api, token -> api.appPasswords(token) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // Offline, or a server from before they existed: the screen leaves them out.
        }
    }

    /**
     * Makes a password called [name] for another program, which opens [scopes] and nothing else
     * ([AppPassword.CONTACTS], [AppPassword.CALENDAR]) for as long as the server allows. The
     * account's own [password] is asked again by the server. Answers the new one: only now.
     */
    suspend fun createAppPassword(name: String, scopes: List<String>, password: String): String {
        val made = authorized { api, token -> api.createAppPassword(token, name.trim(), scopes, AppPassword.MAX_DAYS, password) }
        loadAppPasswords()
        return made
    }

    /** Deletes [appPassword]: the program that has it is out at once. */
    suspend fun deleteAppPassword(appPassword: AppPassword) {
        try {
            authorized { api, token -> api.deleteAppPassword(token, appPassword.id) }
        } catch (e: ProblemException) {
            // Deleted from another device meanwhile: as wanted.
            if (e.problem.status != 404) throw e
        }
        loadAppPasswords()
    }

    /** Whether the signed-in account manages the server, and so may [invite]. */
    val isAdmin: Boolean get() = account?.role == "admin"

    /** Makes an invite for one new account on the server; only an admin may. */
    suspend fun invite(): Invite {
        val made = authorized { api, token -> api.createInvite(token) }
        loadInvites()
        return made
    }

    /** The invites that nobody used yet, for an admin ([loadInvites]); `null` until listed, and where the server does not list them. */
    var invites: List<OpenInvite>? by state(null)
        private set

    /** Lists the open invites into [invites]; it stays as it was when that fails. */
    suspend fun loadInvites() {
        if (!isAdmin) return
        try {
            invites = authorized { api, token -> api.invites(token) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // Offline, or a server from before contract 0.24: the screen leaves them out.
        }
    }

    /** Withdraws [invite]; `false` when it was not open any more, as somebody used it or it ran out. */
    suspend fun withdraw(invite: OpenInvite): Boolean {
        val open = try {
            authorized { api, token -> api.withdrawInvite(token, invite.id) }
            true
        } catch (e: ProblemException) {
            if (e.problem.status != 404) throw e
            false
        }
        loadInvites()
        return open
    }

    /** How this device keeps a file that the user downloads ([downloadAll]); a host that can sets it. */
    var savePlace: SavePlace? = null

    /** How the last [downloadAll] stands; `null` before one, and after one that was called off. */
    var download: Download? by state(null)
        private set

    private var downloading: Job? = null

    /**
     * Saves everything that the server keeps of the account as one ZIP file, where the user says in
     * a dialog over [window] ([savePlace]). It goes on when the screen that started it is left;
     * [download] tells how far it is, [cancelDownload] ends it.
     */
    fun downloadAll(window: Window) {
        val place = savePlace ?: return
        val who = account ?: return
        if (downloading?.isActive == true) return
        download = null
        downloading = launch {
            download = try {
                val name = "kpui-${who.username}-${Iso.format(System.currentTimeMillis()).take(10)}.zip"
                if (place.save(window, name, ::fetchAll)) Download.Done else null
            } catch (e: CancellationException) {
                download = null
                throw e
            } catch (e: ProblemException) {
                Download.Failed(wordsFor(e.problem))
            } catch (e: SignedOutException) {
                null
            } catch (e: NotWritten) {
                Download.Failed("The file could not be written. Is there enough room for it?")
            } catch (e: IOException) {
                Download.Failed("The download broke off, and nothing was kept. Check the connection and try again.")
            }
        }
    }

    /** Ends the download that runs; what came of the file is gone. */
    fun cancelDownload() {
        downloading?.cancel()
    }

    private suspend fun fetchAll(file: OutputStream) = coroutineScope {
        val out = Counted(file)
        download = Download.Running(0)
        val counting = this.launch {
            while (true) {
                delay(250)
                download = Download.Running(out.count)
            }
        }
        try {
            authorized { api, token ->
                // The answer starts at its beginning again, and half of the first one is in the file.
                if (out.count > 0) throw IOException("The download broke off")
                api.exportAccount(token, out)
            }
        } finally {
            counting.cancel()
        }
    }

    // What goes wrong with the file is no trouble with the network, which [authorized] would look into.
    private class NotWritten(cause: IOException) : Exception(cause)

    private class Counted(private val file: OutputStream) : OutputStream() {
        @Volatile var count = 0L
            private set

        override fun write(b: Int) = write(byteArrayOf(b.toByte()), 0, 1)

        override fun write(b: ByteArray, off: Int, len: Int) {
            try {
                file.write(b, off, len)
            } catch (e: IOException) {
                throw NotWritten(e)
            }
            count += len
        }
    }

    /**
     * Erases the account on the server, for its [password], and signs this device out: the others
     * are signed out by the server. What the devices have stays on them.
     */
    suspend fun deleteAccount(password: String) {
        val where = server.removePrefix("https://").removePrefix("http://")
        authorized { api, token -> api.deleteAccount(token, password) }
        forget(null)
        signedOutBecause = "Your account on $where is deleted. What this device has stays here."
    }

    /** Whether signing in to the account takes a code of an authenticator app, as last asked ([loadTotp]). */
    var totp: TotpStatus? by state(null)
        private set

    /** Asks the server for [totp]; nothing when signed out or offline. */
    suspend fun loadTotp() {
        if (!signedIn) return
        try {
            totp = authorized { api, token -> api.totpStatus(token) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // What was known stays, as with the devices.
        }
    }

    /** Changes the account's [password] to [new]; with [signOutOthers] this device alone stays signed in. */
    suspend fun changePassword(password: String, new: String, signOutOthers: Boolean) {
        authorized { api, token -> api.changePassword(token, password, new, signOutOthers) }
        if (signOutOthers) loadDevices()
    }

    /** Starts turning codes on: [confirmTotp] with the first one of the authenticator app ends it. */
    suspend fun startTotp(password: String): TotpSetup = authorized { api, token -> api.startTotp(token, password) }

    /** Turns codes on and answers the recovery codes, which nobody sees again. */
    suspend fun confirmTotp(code: String): List<String> =
        authorized { api, token -> api.confirmTotp(token, code.trim()) }.also { totp = TotpStatus(true, it.size) }

    /** Makes new recovery codes; the earlier ones no longer work. */
    suspend fun renewRecoveryCodes(password: String): List<String> =
        authorized { api, token -> api.renewRecoveryCodes(token, password) }.also { totp = TotpStatus(true, it.size) }

    /** Turns codes off, and the recovery codes with them. */
    suspend fun disableTotp(password: String) {
        authorized { api, token -> api.disableTotp(token, password) }
        totp = TotpStatus(false, 0)
    }

    /** Takes back what [signedOutBecause] said, once the user saw it. */
    fun dismissSignedOut() {
        signedOutBecause = null
    }

    /**
     * Runs [call] with a valid access token: renews it when the server says it expired, and
     * signs this device out (throwing [SignedOutException]) when the session is gone.
     */
    suspend fun <T> authorized(call: suspend (api: BackendApi, token: String) -> T): T {
        var address = server
        var api = api
        var token = access ?: tokens.read(ACCESS) ?: renew(null)
        access = token
        var tries = 0
        while (true) {
            try {
                return call(api, token).also {
                    if (barredBy != null) barredBy = null
                    if (unknownServer != null) unknownServer = null
                }
            } catch (e: IOException) {
                if (e !is SignedOutException && moved(address)) {
                    address = server
                    api = this.api
                    continue
                }
                if (e is UnknownServerException) unknownServer = e.server else barredBy = permissionFor()
                throw e
            } catch (e: ProblemException) {
                // What another app of this device's renewed may be out of date as well: then once more.
                if (e.problem.status != 401 || ++tries > 2) throw e
                if (e.problem.code == "auth.session_revoked") ended()
                token = renew(token)
            }
        }
    }

    // New tokens for the refresh token. One renewal at a time: a refresh token used twice ends
    // the session, so a second caller waits and takes the tokens the first one got.
    private suspend fun renew(stale: String?): String = refreshing.withLock {
        val current = access
        if (current != null && current != stale) return@withLock current
        inTurn {
            // Another app of the same account keeps its tokens in the same vault, and may have been first.
            val kept = tokens.read(ACCESS)
            if (kept != null && kept != stale) {
                access = kept
                return@inTurn kept
            }
            val refresh = tokens.read(REFRESH) ?: ended()
            val session = try {
                api.refresh(refresh)
            } catch (e: ProblemException) {
                if (e.problem.status == 401) ended() else throw e
            }
            keep(session)
            session.accessToken
        }
    }

    // Runs [block] while no other program does ([turns]). One that hangs is waited for half a minute.
    private suspend fun <T> inTurn(block: suspend () -> T): T {
        val channel = turns?.let { file ->
            withContext(Dispatchers.IO) {
                runCatching {
                    file.absoluteFile.parentFile.mkdirs()
                    RandomAccessFile(file, "rw").channel
                }.getOrNull()
            }
        } ?: return block()
        return channel.use {
            withTimeoutOrNull(30_000L) {
                while (true) {
                    val lock = try {
                        channel.tryLock()
                    } catch (e: OverlappingFileLockException) {
                        // Held in this very program.
                        null
                    }
                    if (lock != null) break
                    delay(50)
                }
            }
            block()
        }
    }

    private suspend fun keep(session: Session) {
        access = session.accessToken
        tokens.write(ACCESS, session.accessToken)
        tokens.write(REFRESH, session.refreshToken)
        account = session.account
        deviceId = session.device.id
        settings[ACCOUNT] = Json.write(session.account.json())
        settings[DEVICE] = session.device.id
    }

    // Where no platform vault is, the tokens last as long as this run.
    private val memory = MemoryVault()
    private val tokens: TokenVault get() = if (vault.available) vault else memory

    private suspend fun ended(): Nothing {
        forget("This device was signed out of ${account?.username ?: "the account"}, from another device or by the server. What it has stays here.")
        throw SignedOutException()
    }

    private suspend fun forget(reason: String?) {
        val was = signedIn
        access = null
        tokens.delete(ACCESS)
        tokens.delete(REFRESH)
        settings.remove(ACCOUNT)
        settings.remove(DEVICE)
        account = null
        deviceId = null
        devices = emptyList()
        appPasswords = null
        invites = null
        download = null
        totp = null
        if (reason != null && was) signedOutBecause = reason
        if (was) listeners.toList().forEach { it(false) }
    }

    override fun release() {
        listeners.clear()
        super.release()
    }

    companion object {
        private const val SEARCH_AGAIN_NANOS = 60 * 1_000_000_000L
        private const val NO_SERVER = "There is no kpui server at this address. Check it for a typing mistake."
        internal const val UNPROTECTED = "This address starts with http://, which would send your password for others on the network to read. " +
            "Enter the server's https:// address."
        internal const val CODE_REFUSED = "This code is wrong, or was used already. Take the one that the app shows now."
        private var made: Backend? = null

        /**
         * The one of this process, made for [deviceInfo] the first time: the apps in it (the notes
         * and the calendar on the phone) are signed in and out together. It is never released.
         */
        fun shared(homeNetwork: HomeNetwork? = null, app: AppInfo? = null, deviceInfo: () -> DeviceInfo): Backend = synchronized(this) {
            made ?: Backend(Kpui.settings("kpui-backend"), deviceInfo(), homeNetwork = homeNetwork, app = app).also { made = it }
        }

        // The server's code for an app that is too old for it (426).
        internal const val CLIENT_OUTDATED = "client.outdated"

        private const val BARRED = "The server is in your own network, which this app may not reach."
        private const val SERVER = "server"
        private const val ACCOUNT = "account"
        private const val DEVICE = "device"
        private const val TRUSTED = "trusted-certificates"

        /** The certificates that the user took, by address. */
        private fun trustedAt(settings: SettingsStore): Map<String, Any?> =
            settings[TRUSTED]?.let { runCatching { Json.parseObject(it) }.getOrNull() }.orEmpty()
        private const val ACCESS = "kpui-backend.access"
        private const val REFRESH = "kpui-backend.refresh"

        private const val MIN_PASSWORD = 10

        /** What the server would refuse in a new account, in words for the user, or `null`. */
        internal fun problemOf(invite: String, username: String, displayName: String, password: String): String? {
            val name = username.trim()
            val strange = name.firstOrNull { it !in 'a'..'z' && it !in 'A'..'Z' && it !in '0'..'9' && it !in "._-" }
            return when {
                invite.isBlank() -> "Enter the invite that you got from the server's admin."
                displayName.isBlank() -> "Enter your name, as people read it."
                displayName.trim().length > 64 -> "Your name is too long. Use at most 64 characters."
                strange != null -> "A username cannot have ${if (strange.isWhitespace()) "spaces" else "the character $strange"}. " +
                    "Use letters from a to z, digits, dots, _ or - instead."
                name.length < 2 -> "This username is too short. Use at least 2 characters."
                name.length > 32 -> "This username is too long. Use at most 32 characters."
                !name[0].isLetterOrDigit() -> "Start the username with a letter or a digit."
                else -> problemOf(password)
            }
        }

        /** What the server would refuse in a new [password], or `null`. */
        internal fun problemOf(password: String): String? {
            val missing = MIN_PASSWORD - password.length
            return if (missing <= 0) null else "This password is too short. Add at least $missing more ${if (missing == 1) "character" else "characters"}."
        }

        /**
         * The address as the client uses it: `https://` when none is given (`http://` only for this
         * machine or the emulator's host), without a trailing slash. `null` when it is none, and
         * when it asks for `http://` to anywhere else ([unprotected]): the name, the password and
         * every token after them would cross the network for anyone on the way to read.
         */
        fun normalize(server: String): String? {
            val text = server.trim().trimEnd('/')
            if (text.isEmpty() || text.any(Char::isWhitespace)) return null
            val scheme = SCHEME.find(text)?.groupValues?.get(1)?.lowercase()
            val address = when (scheme) {
                "https", "http" -> scheme + text.substring(scheme.length)
                null -> (if (isHere("http://$text")) "http://" else "https://") + text
                else -> return null
            }
            return address.takeUnless(::unprotected)
        }

        /**
         * Whether [server] is written with `http://` and leads away from this device: an address
         * [normalize] refuses and [UrlTransport] does not talk to.
         */
        fun unprotected(server: String): Boolean {
            val address = server.trim()
            return address.startsWith("http://", ignoreCase = true) && !isHere(address)
        }

        private val SCHEME = Regex("^([A-Za-z][A-Za-z0-9+.-]*)://")

        // This machine, and the machine an Android emulator runs on: the only places Android's
        // apps reach without https (network_security_config.xml), and the desktop keeps to them.
        private val HERE = setOf("localhost", "127.0.0.1", "[::1]", "10.0.2.2")

        // By the host the address really leads to, not by how it starts: `localhost.example.org`
        // and `localhost@example.org` are somewhere else.
        private fun isHere(address: String): Boolean {
            val host = try {
                URI(address).host
            } catch (e: URISyntaxException) {
                null
            }
            return host?.lowercase() in HERE
        }
    }
}

/** How this device keeps a file that the user downloads: with a dialog, or a place of its own. */
interface SavePlace {
    /**
     * Asks over [window] where to keep a file, suggesting [name], and has [write] fill it, in the
     * context that this was called in. Answers `false` when the user keeps none. When [write]
     * fails or is cancelled, no half of a file stays, and the failure goes on to the caller.
     */
    suspend fun save(window: Window, name: String, write: suspend (OutputStream) -> Unit): Boolean
}

/** How a download stands ([Backend.download]). */
sealed interface Download {
    /** [bytes] have come so far; the server does not know how many there will be. */
    data class Running(val bytes: Long) : Download

    /** The file is where the user wanted it. */
    data object Done : Download

    /** There is no file; [message] says why. */
    data class Failed(val message: String) : Download
}

/** The session is over: the device was signed out ([Backend.signedOutBecause] says why). */
class SignedOutException : IOException("Signed out")
