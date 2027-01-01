package dev.kpui.examples.android

import android.accounts.AbstractAccountAuthenticator
import android.accounts.Account
import android.accounts.AccountAuthenticatorResponse
import android.accounts.AccountManager
import android.app.Service
import android.content.AbstractThreadedSyncAdapter
import android.content.ContentProviderClient
import android.content.Context
import android.content.Intent
import android.content.OperationApplicationException
import android.content.SyncResult
import android.os.Bundle
import android.os.IBinder
import android.os.RemoteException
import android.util.Log
import dev.kpui.backend.FileSyncStore
import dev.kpui.examples.apps.contacts.stored.ContactsSync
import dev.kpui.examples.apps.contacts.stored.PhoneBridge
import dev.kpui.examples.apps.contacts.stored.StoredContacts
import dev.kpui.examples.platform.JavaFolder
import java.io.File
import java.io.IOException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext

/**
 * The contacts of the user's kpui-backend ([ContactsSync]) on this phone, and among the phone's
 * own where the user wants them there ([PhoneBridge]). There is one of it in the process, for the
 * phone app's screens and for what Android runs without one ([ContactsSyncService]). Everything
 * here runs on the main thread, but for the store's reads and writes.
 */
class OwnContacts private constructor(context: Context) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val folder = File(context.filesDir, "contacts")
    private val stored = StoredContacts(JavaFolder(folder), starting = false)
    private val book = AndroidPhoneBook(context, { phoneBackend(context).account?.username ?: "kpui" }, ::exchangeSoon)

    /** The sync, for the phone app's account screen. */
    val sync = ContactsSync(stored, phoneBackend(context), FileSyncStore(File(folder, ".kpui-sync.json")))

    /** The way to the phone's contacts. */
    val bridge = PhoneBridge(stored, book, folder)

    private var soon: Job? = null

    init {
        // Something came from the server; a change on the phone comes from the book.
        stored.observe { exchangeSoon() }
        // Only the phone app's screen listens to the server all the time.
        sync.sync.pause()
    }

    /** Compares the two sides in a moment: a sync and an editor write many rows, one after the other. */
    fun exchangeSoon() {
        if (soon?.isActive == true) return
        soon = scope.launch {
            delay(QUIET)
            soon = null
            exchange()
        }
    }

    private suspend fun exchange() {
        try {
            bridge.exchange()
        } catch (e: IOException) {
            failed(e)
        } catch (e: RemoteException) {
            failed(e)
        } catch (e: OperationApplicationException) {
            failed(e)
        } catch (e: RuntimeException) {
            // A right that was taken away, or a store that refuses: the files keep everything.
            failed(e)
        }
    }

    // The kind of failure only, never who it was about.
    private fun failed(e: Exception) {
        if (e is kotlin.coroutines.cancellation.CancellationException) throw e
        Log.w("kpui-contacts", "The phone's contacts could not be brought in step: ${e.javaClass.simpleName}")
    }

    /** One whole round: from the phone to the server and back. */
    suspend fun round() {
        exchange()
        sync.sync.syncNow()
        exchange()
    }

    companion object {
        private const val QUIET = 700L

        @Volatile
        private var made: OwnContacts? = null

        /** The one of the process, made for [context] the first time. */
        fun of(context: Context): OwnContacts = made ?: synchronized(this) {
            made ?: OwnContacts(context.applicationContext).also { made = it }
        }
    }
}

/**
 * Android's way to have an account's contacts synced while the app is closed: it calls after a
 * change made in any contacts app, and about once in an hour, when the phone is online.
 */
class ContactsSyncService : Service() {
    private val adapter by lazy {
        object : AbstractThreadedSyncAdapter(applicationContext, true) {
            // On a thread of its own, which Android interrupts when the round takes too long.
            override fun onPerformSync(account: Account, extras: Bundle, authority: String, provider: ContentProviderClient, result: SyncResult) {
                try {
                    runBlocking {
                        withContext(Dispatchers.Main) {
                            val own = OwnContacts.of(context)
                            if (own.sync.signedIn) own.round()
                        }
                    }
                } catch (e: InterruptedException) {
                    Thread.currentThread().interrupt()
                }
            }
        }
    }

    override fun onBind(intent: Intent): IBinder? = adapter.syncAdapterBinder
}

/**
 * Lets the phone have an account of this app's, which contacts belong to. It has no password:
 * signing in is the app's account screen, where "Add account" in the system's settings leads.
 */
class ContactsAccountService : Service() {
    private val authenticator by lazy {
        object : AbstractAccountAuthenticator(this) {
            override fun addAccount(response: AccountAuthenticatorResponse?, accountType: String?, authTokenType: String?, requiredFeatures: Array<String>?, options: Bundle?): Bundle =
                Bundle().apply { putParcelable(AccountManager.KEY_INTENT, Intent(this@ContactsAccountService, PhoneActivity::class.java).setAction(PhoneActivity.ACCOUNT)) }

            override fun editProperties(response: AccountAuthenticatorResponse?, accountType: String?): Bundle? = null
            override fun confirmCredentials(response: AccountAuthenticatorResponse?, account: Account?, options: Bundle?): Bundle? = null
            override fun getAuthToken(response: AccountAuthenticatorResponse?, account: Account?, authTokenType: String?, options: Bundle?): Bundle? = null
            override fun getAuthTokenLabel(authTokenType: String?): String? = null
            override fun updateCredentials(response: AccountAuthenticatorResponse?, account: Account?, authTokenType: String?, options: Bundle?): Bundle? = null
            override fun hasFeatures(response: AccountAuthenticatorResponse?, account: Account?, features: Array<String>?): Bundle =
                Bundle().apply { putBoolean(AccountManager.KEY_BOOLEAN_RESULT, false) }
        }
    }

    override fun onBind(intent: Intent): IBinder? = authenticator.iBinder
}
