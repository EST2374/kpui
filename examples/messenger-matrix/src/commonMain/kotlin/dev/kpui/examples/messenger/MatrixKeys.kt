package dev.kpui.examples.messenger

import de.connect2x.trixnity.client.MatrixClient
import de.connect2x.trixnity.client.key
import de.connect2x.trixnity.client.room
import de.connect2x.trixnity.client.store.KeyStore
import de.connect2x.trixnity.client.store.OlmCryptoStore
import de.connect2x.trixnity.client.store.StoreTransactionManager
import de.connect2x.trixnity.client.verification
import de.connect2x.trixnity.client.verification.ActiveSasVerificationMethod
import de.connect2x.trixnity.client.verification.ActiveSasVerificationState
import de.connect2x.trixnity.client.verification.ActiveUserVerification
import de.connect2x.trixnity.client.verification.ActiveVerification
import de.connect2x.trixnity.client.verification.ActiveVerificationState
import de.connect2x.trixnity.client.verification.SelfVerificationMethod
import de.connect2x.trixnity.client.verification.VerificationService.SelfVerificationMethods
import de.connect2x.trixnity.clientserverapi.client.UIA
import de.connect2x.trixnity.clientserverapi.model.authentication.IdentifierType
import de.connect2x.trixnity.clientserverapi.model.room.GetEvents
import de.connect2x.trixnity.clientserverapi.model.uia.AuthenticationRequest
import de.connect2x.trixnity.clientserverapi.model.uia.AuthenticationType
import de.connect2x.trixnity.core.ClientEventEmitter
import de.connect2x.trixnity.core.model.UserId
import de.connect2x.trixnity.core.model.events.m.key.verification.VerificationCancelEventContent.Code
import de.connect2x.trixnity.core.model.events.m.key.verification.VerificationMethod
import de.connect2x.trixnity.core.model.events.m.key.verification.VerificationReadyEventContent
import de.connect2x.trixnity.core.model.events.m.secretstorage.SecretKeyEventContent
import de.connect2x.trixnity.crypto.core.SecureRandom
import de.connect2x.trixnity.crypto.core.createAesHmacSha2MacFromKey
import de.connect2x.trixnity.crypto.key.RecoveryKeyInvalidException
import de.connect2x.trixnity.crypto.key.UserTrustLevel
import de.connect2x.trixnity.crypto.key.decodeRecoveryKey
import de.connect2x.trixnity.crypto.key.encodeRecoveryKey
import dev.kpui.examples.apps.chat.ChatProblem
import dev.kpui.examples.apps.chat.ChatState
import dev.kpui.examples.apps.chat.Comparing
import dev.kpui.examples.apps.chat.Locked
import dev.kpui.examples.apps.chat.NOT_THE_SAME
import dev.kpui.examples.apps.chat.NeedsPassword
import dev.kpui.examples.apps.chat.Person
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.io.encoding.Base64
import kotlin.time.Duration.Companion.seconds

/** The user's recovery key, and how far it is: a new one is kept before the server hears of it, so that none is lost half way. */
internal data class RecoveryKey(val key: String, val step: Step) {
    enum class Step {
        /** Made here, and the server may not know it yet. */
        Making,

        /** It counts, and the user has not said yet that they wrote it down. */
        New,
        Kept,
    }

    // It opens everything, and has no place in a log.
    override fun toString(): String = "RecoveryKey($step)"
}

/**
 * Who may read the user's messages: the keys of the account and of this device, the recovery key,
 * and the comparing of emoji with other devices and other people.
 *
 * An account's first device makes its keys by itself, and [vault] has the recovery key before
 * the server has anything. Every later device is [Locked] until one of the ways of [ChatState.locked]
 * lets it in: others send it no keys to their messages before that.
 */
internal class MatrixKeys(
    private val client: MatrixClient,
    private val scope: CoroutineScope,
    private val rooms: MatrixRooms,
    private val vault: Vault,
    private val change: ((ChatState) -> ChatState) -> Unit,
) {
    /** What the session keeps of the keys. */
    interface Vault {
        val recoveryKey: RecoveryKey?

        /** The password the user has just signed in with, if they did: some servers want it for the first keys. */
        val password: String?

        suspend fun keep(key: RecoveryKey?)
    }

    private val me = client.userId
    private val own = MutableStateFlow<SelfVerificationMethods?>(null)

    suspend fun run(): Unit = coroutineScope {
        launch { client.verification.getSelfVerificationMethods().collect { own.value = it } }
        launch {
            own.collect { now ->
                when (now) {
                    // Without a network nothing is new.
                    null, is SelfVerificationMethods.PreconditionsNotMet -> Unit
                    SelfVerificationMethods.NoCrossSigningEnabled -> begin()
                    SelfVerificationMethods.AlreadyCrossSigned -> letIn()
                    is SelfVerificationMethods.CrossSigningEnabled -> locked(now)
                }
            }
        }
        launch { missNoDevice() }
        launch { checkedPeople().collect { checked -> change { it.copy(checked = checked) } } }
        launch { client.verification.activeDeviceVerification.collect { if (it != null) take(it) } }
        launch {
            rooms.questions.collect { (room, event) ->
                val asks = runCatching { client.verification.getActiveUserVerification(room, event) }.getOrNull() ?: return@collect
                take(asks)
            }
        }
    }

    // Trixnity forgets what the server says about somebody's devices while it is asking for their list,
    // and the answer on its way may be older than that. A device that has just signed in would stay
    // unknown then, and could be compared with but never let in. So it asks once more.
    private suspend fun missNoDevice(): Unit = coroutineScope {
        val store = client.di.get<KeyStore>()
        val transactions = client.di.get<StoreTransactionManager>()
        val stop = client.api.sync.subscribe(ClientEventEmitter.Priority.DEVICE_LISTS + 1) { sync ->
            val missed = sync.syncResponse.deviceLists?.changed.orEmpty() intersect store.getOutdatedKeys()
            if (missed.isNotEmpty()) launch {
                store.getOutdatedKeysFlow().first { asked -> asked.none { it in missed } }
                transactions.writeTransaction { store.updateOutdatedKeys { it + missed } }
            }
        }
        try {
            awaitCancellation()
        } finally {
            stop()
        }
    }

    // -----------------------------------------------------------------------------------------
    // The user's own keys
    // -----------------------------------------------------------------------------------------

    private val making = Mutex()

    // The account has no keys yet: this is its first device.
    private suspend fun begin() {
        // A new key that did not get to its end looks the same from outside, and is not for here.
        if (making.isLocked || !client.key.getCrossSigningKeys(me).first().isNullOrEmpty()) return
        while (own.value == SelfVerificationMethods.NoCrossSigningEnabled) {
            try {
                return make(vault.password)
            } catch (e: CancellationException) {
                throw e
            } catch (_: NeedsPassword) {
                return change { it.copy(locked = Locked(byKey = false, byDevice = false)) }
            } catch (_: Exception) {
                delay(AGAIN)
            }
        }
    }

    // Gives the account new keys, and a recovery key that opens them.
    private suspend fun make(password: String?) = making.withLock {
        // One that was begun may be known to the server in part, and then it goes on with it.
        val key = vault.recoveryKey?.takeIf { it.step == RecoveryKey.Step.Making }?.let { decodeRecoveryKey(it.key) } ?: SecureRandom.nextBytes(32)
        val text = encodeRecoveryKey(key)
        vault.keep(RecoveryKey(text, RecoveryKey.Step.Making))
        val iv = SecureRandom.nextBytes(16)
        val secret = SecretKeyEventContent.AesHmacSha2Key(iv = Base64.encode(iv), mac = createAesHmacSha2MacFromKey(key, iv))
        prove(client.key.bootstrapCrossSigning(key, secret).result.getOrThrow(), password)
        vault.keep(RecoveryKey(text, RecoveryKey.Step.New))
        show()
    }

    // Tells the server who the user is, where it asks.
    private suspend fun prove(asked: UIA<Unit>, password: String?) {
        if (asked is UIA.Success) return
        val step = asked as? UIA.Step ?: throw ChatProblem("The server did not take the new key. Try again.")
        if (step.state.flows.none { it.stages == listOf(AuthenticationType.Password) }) {
            throw ChatProblem("Your server asks for this on a page of its own, which this app can't open yet. Use your recovery key or another device.")
        }
        if (password == null) throw NeedsPassword()
        val answer = step.authenticate(AuthenticationRequest.Password(IdentifierType.User(me.full), password)).getOrThrow()
        if (answer !is UIA.Success) throw ChatProblem("The password is wrong.")
    }

    private suspend fun letIn() {
        val key = vault.recoveryKey
        // The last step of making it was not written down.
        if (key?.step == RecoveryKey.Step.Making && !making.isLocked) vault.keep(key.copy(step = RecoveryKey.Step.New))
        show()
    }

    private suspend fun locked(now: SelfVerificationMethods.CrossSigningEnabled) {
        if (making.isLocked) return
        val mine = vault.recoveryKey
        val byKey = now.methods.firstNotNullOfOrNull { it as? SelfVerificationMethod.AesHmacSha2RecoveryKey }
        while (mine != null && byKey != null && own.value === now) {
            val problem = byKey.verify(mine.key).exceptionOrNull() ?: return
            if (problem is CancellationException) throw problem
            if (problem is RecoveryKeyInvalidException) {
                // Another device has made a new one.
                vault.keep(null)
                break
            }
            delay(AGAIN)
        }
        if (own.value !== now) return
        val ways = Locked(byKey = byKey != null, byDevice = now.methods.any { it is SelfVerificationMethod.CrossSignedDeviceVerification })
        change { it.copy(locked = ways, recoveryKey = emptyList(), keyToKeep = false) }
    }

    // This device may read everything.
    private fun show() {
        val key = vault.recoveryKey?.takeIf { it.step != RecoveryKey.Step.Making }
        change { it.copy(locked = null, recoveryKey = key?.key?.split(' ').orEmpty(), keyToKeep = key?.step == RecoveryKey.Step.New) }
    }

    suspend fun keyKept() {
        val key = vault.recoveryKey ?: return
        vault.keep(key.copy(step = RecoveryKey.Step.Kept))
        show()
    }

    suspend fun unlock(typed: String) {
        val ways = (own.value as? SelfVerificationMethods.CrossSigningEnabled)?.methods ?: throw MatrixRooms.NotReached()
        val key = runCatching { decodeRecoveryKey(typed) }.getOrNull()
        if (key != null) {
            val way = ways.firstNotNullOfOrNull { it as? SelfVerificationMethod.AesHmacSha2RecoveryKey } ?: throw NotTheKey()
            verified(way.verify(typed))
            vault.keep(RecoveryKey(encodeRecoveryKey(key), RecoveryKey.Step.Kept))
        } else {
            // Other apps let people choose words of their own instead of a key.
            val way = ways.firstNotNullOfOrNull { it as? SelfVerificationMethod.AesHmacSha2RecoveryKeyWithPbkdf2Passphrase } ?: throw NotTheKey()
            verified(way.verify(typed.trim()))
        }
        withTimeoutOrNull(ANSWER) { own.first { it == SelfVerificationMethods.AlreadyCrossSigned } } ?: throw MatrixRooms.NotReached()
        show()
    }

    private fun verified(result: Result<Unit>) {
        val problem = result.exceptionOrNull() ?: return
        throw if (problem is RecoveryKeyInvalidException) NotTheKey() else problem
    }

    private class NotTheKey : ChatProblem("This is not your recovery key. Look for a letter that is not right.")

    /** Returns once the user's other devices can read everything that this one can. */
    suspend fun backedUp() {
        if (own.value == SelfVerificationMethods.AlreadyCrossSigned) client.di.get<OlmCryptoStore>().notBackedUpInboundMegolmSessions.first { it.isEmpty() }
    }

    suspend fun newKey(password: String?) {
        // Making the keys changes what the old key opens before the server asks for a password. So
        // it is asked first about something that does no harm: a device that does not exist.
        prove(client.api.device.deleteDevice("KPUI" + SecureRandom.nextBytes(6).joinToString("") { (it.toInt() and 0xff).toString(16) }).getOrThrow(), password)
        make(password)
    }

    // -----------------------------------------------------------------------------------------
    // Comparing
    // -----------------------------------------------------------------------------------------

    @OptIn(ExperimentalCoroutinesApi::class)
    private fun checkedPeople(): Flow<Set<String>> = rooms.members.flatMapLatest { people ->
        if (people.isEmpty()) return@flatMapLatest flowOf(emptySet())
        combine(people.map { user -> client.key.getTrustLevel(user).map { level -> user.full.takeIf { level.verified } } }) { it.filterNotNullTo(HashSet()) as Set<String> }
    }.distinctUntilChanged()

    private val UserTrustLevel.verified: Boolean
        get() = this is UserTrustLevel.CrossSigned && verified || this is UserTrustLevel.NotAllDevicesCrossSigned && verified

    /** One comparing, from the question to its end. */
    private inner class Running(val with: ActiveVerification, val person: Person?) {
        val end = CompletableDeferred<Boolean>()
        var job: Job? = null

        /** The user has said yes to it here. */
        @Volatile var accepted = false

        /** The user has said that the emoji are the same. */
        @Volatile var same = false

        /** The user has put it away. */
        @Volatile var closed = false

        fun say(step: Comparing.Step) {
            if (!closed) change { it.copy(comparing = Comparing(person, step)) }
        }

        fun failed(why: String) {
            say(Comparing.Step.Failed(why))
            if (running === this) running = null
            end.complete(false)
        }

        fun gone(done: Boolean) {
            if (running === this) {
                running = null
                if (!closed) change { it.copy(comparing = null) }
            }
            end.complete(done)
        }
    }

    @Volatile private var running: Running? = null
    private val taking = Mutex()

    // Follows [verification], which begins here or elsewhere. One at a time: a second one waits
    // for nobody and times out where it was asked for.
    private suspend fun take(verification: ActiveVerification): Running? = taking.withLock {
        running?.let {
            if (it.with === verification) return it
            // Whoever asks once more has given up on their first question.
            val asksAgain = it.with.theirUserId == verification.theirUserId && it.with.state.value is ActiveVerificationState.TheirRequest && !it.accepted
            if (!asksAgain) return null
            it.job?.cancel()
            it.end.complete(false)
            running = null
        }
        val state = verification.state.value
        if (state is ActiveVerificationState.Cancel || state is ActiveVerificationState.Done || state == ActiveVerificationState.AcceptedByOtherDevice || state == ActiveVerificationState.Undefined) return null
        val new = Running(verification, if (verification.theirUserId == me) null else rooms.somebody(verification.theirUserId))
        val asksHere = state is ActiveVerificationState.OwnRequest
        running = new
        new.job = scope.launch { follow(new, asksHere) }
        new
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    private suspend fun follow(it: Running, asksHere: Boolean) {
        it.with.state.mapLatest { now -> step(it, now, asksHere) }.first { over -> over }
    }

    // Shows where a comparing is and does what needs no user. Returns whether it is over.
    private suspend fun step(it: Running, now: ActiveVerificationState, asksHere: Boolean): Boolean {
        when (now) {
            is ActiveVerificationState.OwnRequest -> it.say(Comparing.Step.Waiting)
            is ActiveVerificationState.TheirRequest -> {
                // After a start an old question comes by once more, and a little later that it is over.
                if (System.currentTimeMillis() - it.with.timestamp > OLD.inWholeMilliseconds) delay(ASKED_LATER)
                it.say(Comparing.Step.Asked)
            }
            is ActiveVerificationState.Ready -> {
                it.say(Comparing.Step.Making)
                // Who asked begins. Other apps leave it to either side.
                if (!asksHere) {
                    withTimeoutOrNull(ANSWER) { yesIsBack(it.with) }
                    delay(BEGINS_LATER)
                }
                goOn { now.start(VerificationMethod.Sas) }
            }
            is ActiveVerificationState.Start -> (now.method as? ActiveSasVerificationMethod)?.state?.collect { sas -> compare(it, sas) }
            is ActiveVerificationState.WaitForDone -> it.say(Comparing.Step.Checking)
            ActiveVerificationState.Done -> {
                it.gone(true)
                return true
            }
            // Another device of the user's has answered, or this one did before it was started again.
            ActiveVerificationState.AcceptedByOtherDevice, ActiveVerificationState.Undefined -> {
                if (it.accepted) it.failed(why(Code.InternalError, it.person)) else it.gone(false)
                return true
            }
            is ActiveVerificationState.Cancel -> {
                val stoppedHere = now.isOurOwn && now.content.code == Code.User
                if (stoppedHere || it.closed) it.gone(false) else it.failed(why(now.content.code, it.person))
                return true
            }
        }
        return false
    }

    // Waits until the yes said here has come back from the server: the library gives up when it has begun by then.
    private suspend fun yesIsBack(verification: ActiveVerification) {
        val chat = (verification as? ActiveUserVerification)?.roomId ?: return
        val question = verification.relatesTo?.eventId ?: return
        client.room.getTimelineEvents(chat, question, GetEvents.Direction.FORWARDS)
            .map { event -> event.first { it.content != null } }
            .first { it.event.sender == me && it.content?.getOrNull() is VerificationReadyEventContent }
    }

    // Every step ends the one before while it is still being sent, so none may wait for it.
    private fun goOn(step: suspend () -> Unit) {
        scope.launch { step() }
    }

    private fun compare(it: Running, sas: ActiveSasVerificationState) {
        when (sas) {
            // The user has said yes already.
            is ActiveSasVerificationState.TheirSasStart -> goOn { sas.accept() }
            is ActiveSasVerificationState.ComparisonByUser ->
                it.say(if (it.same) Comparing.Step.Checking else Comparing.Step.Compare(sas.emojis.map { (number, sign) -> Comparing.Emoji(sign, WORDS[number]) }))
            ActiveSasVerificationState.WaitForMacs -> it.say(Comparing.Step.Checking)
            else -> it.say(Comparing.Step.Making)
        }
    }

    private fun why(code: Code, person: Person?): String = when (code) {
        Code.MismatchedSas, Code.MismatchedCommitment, Code.KeyMismatch, Code.UserMismatch -> NOT_THE_SAME
        Code.Timeout -> "Nobody answered in time. Try again when you talk to each other."
        Code.User -> if (person == null) "The other device said no." else "${person.firstName} has stopped it."
        else -> "It did not work this time. Try again."
    }

    suspend fun compare(person: Person?) {
        running?.let { stop() }
        val verification = if (person == null) {
            val ways = (own.value as? SelfVerificationMethods.CrossSigningEnabled)?.methods.orEmpty()
            val way = ways.firstNotNullOfOrNull { it as? SelfVerificationMethod.CrossSignedDeviceVerification } ?: throw ChatProblem("There is no other device that could help.")
            way.createDeviceVerification().getOrThrow()
        } else {
            val user = UserId(person.address)
            if (client.key.getTrustLevel(user).first() == UserTrustLevel.Unknown) throw ChatProblem("${person.firstName} has no keys to compare yet. Try again once they have opened their app.")
            change { it.copy(comparing = Comparing(person, Comparing.Step.Waiting)) }
            val asked = try {
                withTimeoutOrNull(ANSWER) { client.verification.createUserVerificationRequest(user) }?.getOrThrow()
            } catch (e: Exception) {
                change { it.copy(comparing = null) }
                throw e
            }
            if (asked == null) {
                change { it.copy(comparing = null) }
                throw MatrixRooms.NotReached()
            }
            asked
        }
        take(verification)
    }

    suspend fun accept() {
        val it = running ?: return
        val asks = it.with.state.value as? ActiveVerificationState.TheirRequest ?: return
        it.accepted = true
        it.say(Comparing.Step.Making)
        asks.ready()
    }

    suspend fun match(): Boolean {
        val it = running ?: return false
        val shown = shown(it) ?: return false
        it.same = true
        it.say(Comparing.Step.Checking)
        shown.match()
        return it.end.await()
    }

    suspend fun differ() {
        val it = running ?: return
        shown(it)?.noMatch()
    }

    private fun shown(it: Running) =
        ((it.with.state.value as? ActiveVerificationState.Start)?.method as? ActiveSasVerificationMethod)?.state?.value as? ActiveSasVerificationState.ComparisonByUser

    suspend fun stop() {
        val it = running
        change { state -> state.copy(comparing = null) }
        if (it != null) {
            it.closed = true
            running = null
            it.end.complete(false)
            // The other side is told, and waits no longer.
            scope.launch {
                it.with.cancel()
                it.job?.cancel()
            }
        }
    }

    private companion object {
        val AGAIN = 30.seconds
        val ANSWER = 20.seconds
        val BEGINS_LATER = 4.seconds
        val ASKED_LATER = 3.seconds
        val OLD = 15.seconds

        /** What Matrix calls the pictures that two people compare, in its order. */
        val WORDS = listOf(
            "Dog", "Cat", "Lion", "Horse", "Unicorn", "Pig", "Elephant", "Rabbit", "Panda", "Rooster", "Penguin", "Turtle", "Fish", "Octopus", "Butterfly", "Flower",
            "Tree", "Cactus", "Mushroom", "Globe", "Moon", "Cloud", "Fire", "Banana", "Apple", "Strawberry", "Corn", "Pizza", "Cake", "Heart", "Smiley", "Robot",
            "Hat", "Glasses", "Spanner", "Santa", "Thumbs Up", "Umbrella", "Hourglass", "Clock", "Gift", "Light Bulb", "Book", "Pencil", "Paperclip", "Scissors", "Lock", "Key",
            "Hammer", "Telephone", "Flag", "Train", "Bicycle", "Aeroplane", "Rocket", "Trophy", "Ball", "Guitar", "Trumpet", "Bell", "Anchor", "Headphones", "Folder", "Pin",
        )
    }
}
