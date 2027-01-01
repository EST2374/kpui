package dev.kpui

import kotlin.concurrent.Volatile

/**
 * The app's secrets, [Kpui.secrets]: an access token, a password the user chose to keep, the
 * key of a local database. Unlike [SettingsStore] they are kept encrypted, where no other app (and on
 * the desktop no program without the user's keyring) can read them:
 *
 * - Android: encrypted with an AES key in the Android Keystore, which never leaves it, and kept
 *   in the app's private files (`dev.kpui.android.AndroidSecrets`). Found without any setup.
 * - Linux desktop: the Secret Service (GNOME Keyring, KWallet), which the user's login unlocks,
 *   once the app names itself (`dev.kpui.desktop.DesktopStorage.install(app)`, in a native
 *   program `dev.kpui.native.NativeStorage.install(app)`).
 * - Elsewhere (the browser, Windows and macOS for now): nothing; [available]
 *   says so, [read] finds nothing and [write] fails.
 *
 * The calls suspend, since a keyring may answer slowly or ask the user to unlock it; call them
 * from a coroutine ([Entity.launch]). They are safe from any thread.
 *
 * ```
 * launch {
 *     val token = Kpui.secrets.read("token") ?: return@launch showSignIn()
 *     connect(token)
 * }
 * ```
 */
class Secrets internal constructor() {
    @Volatile private var chosen: SecretsHost? = null

    /**
     * Keeps the secrets. Android's `KpuiView` (and the process's start) installs
     * `AndroidSecrets`; `DesktopStorage.install` and `NativeStorage.install` the Secret Service;
     * a test a [MemorySecrets].
     */
    @ExperimentalKpuiApi
    var host: SecretsHost
        get() = chosen ?: Kpui.exclusive { chosen ?: (platformSecretsHost() ?: None).also { chosen = it } }
        set(value) { chosen = value }

    /** Whether this platform keeps secrets; without, [write] throws a [SecretsUnavailableException]. */
    @OptIn(ExperimentalKpuiApi::class)
    val available: Boolean get() = host.available

    /**
     * The secret saved under [key], or `null` if there is none, or it can no longer be read (a
     * backup restored onto another phone, whose Keystore has another key).
     */
    @OptIn(ExperimentalKpuiApi::class)
    suspend fun read(key: String): String? = host.read(key)

    /**
     * Saves [value] under [key], replacing the one there.
     *
     * @throws SecretsUnavailableException where the platform keeps no secrets, or the keyring
     *   refused (locked, and the user did not unlock it).
     */
    @OptIn(ExperimentalKpuiApi::class)
    suspend fun write(key: String, value: String) = host.write(key, value)

    /** Removes the secret under [key], if there is one. */
    @OptIn(ExperimentalKpuiApi::class)
    suspend fun delete(key: String) = host.delete(key)

    /** The host of platforms without a place for secrets: nothing is found, nothing is kept. */
    @ExperimentalKpuiApi
    object None : SecretsHost {
        override val available: Boolean get() = false
        override suspend fun read(key: String): String? = null
        override suspend fun write(key: String, value: String): Unit =
            throw SecretsUnavailableException("No place for secrets on this platform: see Kpui.secrets")
        override suspend fun delete(key: String) {}
    }
}

/** [Secrets.write] could not keep the secret: the platform has no place for it, or refused. */
class SecretsUnavailableException(message: String, cause: Throwable? = null) : IllegalStateException(message, cause)

/**
 * Keeps [Secrets]: `dev.kpui.android.AndroidSecrets`, `SecretServiceSecrets` (in
 * `dev.kpui.desktop` and `dev.kpui.native`), or [MemorySecrets] in tests. Called on any thread; a host that blocks moves to a background
 * dispatcher itself.
 */
@ExperimentalKpuiApi
interface SecretsHost {
    /** Whether [write] can keep anything. */
    val available: Boolean get() = true

    /** The secret under [key], or `null`. */
    suspend fun read(key: String): String?

    /** Keeps [value] under [key]; throws a [SecretsUnavailableException] if it cannot. */
    suspend fun write(key: String, value: String)

    /** Removes the secret under [key]. */
    suspend fun delete(key: String)
}

/** A [SecretsHost] in memory, for tests: [Secrets] that last until the process ends, unencrypted. */
@ExperimentalKpuiApi
class MemorySecrets(values: Map<String, String> = emptyMap()) : SecretsHost {
    private val lock = ThreadLock()
    private val values = HashMap(values)

    /** What is kept now, for a test to check. */
    val saved: Map<String, String> get() = lock.locked { values.toMap() }

    override suspend fun read(key: String): String? = lock.locked { values[key] }

    override suspend fun write(key: String, value: String) {
        lock.locked { values[key] = value }
    }

    override suspend fun delete(key: String) {
        lock.locked { values.remove(key) }
    }
}

/** The host of a platform that keeps secrets without being told how: Android's Keystore. */
@ExperimentalKpuiApi
internal expect fun platformSecretsHost(): SecretsHost?
