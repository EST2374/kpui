package dev.kpui.examples.apps.installer.adb

import dev.kpui.examples.apps.SaidException
import dev.kpui.examples.apps.installer.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File

/** The computer's USB as a program without `adb` sees it: the phones with USB debugging on. */
interface UsbPhones {
    /** Why there is no way to them at all, or `null`. */
    val problem: String?

    /** Has the user pick one, where they are asked first. */
    suspend fun pick()

    /** The phones that are plugged in and may be spoken to. */
    suspend fun list(): List<UsbPhone>
}

/** A phone on the USB. */
interface UsbPhone {
    /** The same for as long as the phone stays plugged in, and another one after that. */
    val connection: String
    val serial: String

    /** Takes the phone's ADB interface for this program; throws [UsbRefused] where it cannot be had. */
    suspend fun open(): AdbPipe
}

/** A phone that could not be taken, and what the page says to it. */
class UsbRefused(val state: PhoneState, cause: Throwable? = null) : Exception("The phone was not opened: $state", cause)

/**
 * [PhoneBridge] that speaks to the phones itself instead of through the `adb` program: what
 * `adb`'s server does on a computer that has one. It connects as soon as it sees a phone, and
 * again after a connection broke.
 */
class DirectBridge(
    private val usb: UsbPhones,
    private val key: suspend () -> AdbKey,
    private val scope: CoroutineScope,
) : PhoneBridge {
    private class Session(val phone: UsbPhone) {
        var state = PhoneState.Offline
        var connection: AdbConnection? = null
        var connecting: Job? = null

        // Two services at a time would take each other's packets.
        val oneAtATime = Mutex()
    }

    private val sessions = LinkedHashMap<String, Session>()

    override val inBrowser: Boolean get() = true

    override suspend fun pick() = usb.pick()

    override suspend fun phones(): List<Phone> {
        usb.problem?.let { throw SaidException(it) }
        val there = usb.list()
        for (gone in sessions.keys - there.map { it.connection }.toSet()) sessions.remove(gone)?.let(::drop)
        for (phone in there) {
            val session = sessions.getOrPut(phone.connection) { Session(phone) }
            if (session.connection == null && session.connecting?.isActive != true) connect(session)
        }
        return sessions.values.map { session ->
            Phone(session.phone.serial, session.state, session.connection?.properties?.get("ro.product.model"), wireless = false)
        }
    }

    /** Starts to connect, and waits a moment for how it goes: a phone that knows the computer is ready at once. */
    private suspend fun connect(session: Session) {
        val settled = CompletableDeferred<Unit>()
        session.connecting = scope.launch {
            var pipe: AdbPipe? = null
            // A phone that says nothing at all is given up; one whose user is asked has all the time.
            val patience = launch {
                delay(ANSWER_MILLIS)
                pipe?.close()
            }
            try {
                pipe = session.phone.open()
                val connection = AdbConnection.open(pipe, key()) {
                    patience.cancel()
                    session.state = PhoneState.NotAllowed
                    settled.complete(Unit)
                }
                session.connection = connection
                session.state = if (connection.state == "device") PhoneState.Ready else PhoneState.Other
            } catch (e: CancellationException) {
                pipe?.close()
                throw e
            } catch (e: Exception) {
                pipe?.close()
                session.state = (e as? UsbRefused)?.state ?: PhoneState.Offline
            } finally {
                patience.cancel()
                settled.complete(Unit)
            }
        }
        withTimeoutOrNull(SETTLE_MILLIS) { settled.await() }
    }

    private fun drop(session: Session) {
        session.connecting?.cancel()
        session.connection?.close()
        session.connection = null
        session.state = PhoneState.Offline
    }

    /** Runs [action] on the connection to [serial]; one that failed in the middle is not used again. */
    private suspend fun <T> with(serial: String, seconds: Int, action: suspend (AdbConnection) -> T): T {
        val session = sessions.values.firstOrNull { it.phone.serial == serial && it.connection != null } ?: throw gone(null)
        return session.oneAtATime.withLock {
            val connection = session.connection ?: throw gone(null)
            try {
                withTimeout(seconds * 1000L) { action(connection) }
            } catch (e: Exception) {
                drop(session)
                throw when (e) {
                    is TimeoutCancellationException -> SaidException("The phone did not answer within $seconds seconds", e)
                    is CancellationException, is SaidException -> e
                    else -> gone(e)
                }
            }
        }
    }

    private fun gone(cause: Throwable?) = SaidException("The phone was gone before this ended. Plug it in again and try again", cause)

    override suspend fun about(serial: String): PhoneInfo = parseAbout(with(serial, 30) { it.shell(ABOUT_COMMAND) })

    override suspend fun installedVersions(serial: String): Map<String, Long> = parsePackages(with(serial, 30) { it.shell(PACKAGES_COMMAND) })

    override suspend fun inCall(serial: String): Boolean = parseInCall(with(serial, 30) { it.shell(CALLS_COMMAND) })

    override suspend fun install(serial: String, apk: File): InstallOutcome {
        val bytes = apk.readBytes()
        // -r installs over what is there; never -d, which would put an older version over a newer one.
        val answer = with(serial, 300) { it.run("exec:cmd package install -r -S ${bytes.size}", bytes) }
        return parseInstall(answer.decodeToString(), exitCode = 0)
    }

    override suspend fun openHomeSettings(serial: String) = checkHomeOpened(with(serial, 30) { it.shell(HOME_COMMAND) })

    override fun close() {
        sessions.values.forEach(::drop)
        sessions.clear()
    }

    private companion object {
        const val ANSWER_MILLIS = 5_000L
        const val SETTLE_MILLIS = 1_500L
    }
}
