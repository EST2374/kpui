package dev.kpui.android

import android.app.ActivityManager
import android.app.Application
import android.content.Context
import android.database.ContentObserver
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.Process
import dev.kpui.Kpui
import java.util.concurrent.ConcurrentHashMap
import kotlin.coroutines.EmptyCoroutineContext
import kotlinx.coroutines.Dispatchers

/**
 * The settings of an app that runs in more than one process. `SharedPreferences` belong to one:
 * each process keeps its own copy of the file and writes all of it, so two of them undo each
 * other's changes. Here the main process alone has the files. The others ask it through
 * [KpuiInitProvider], and it announces every change, which their stores then take over.
 *
 * An object of this class is a further process's side; the main process has none.
 */
internal class SettingsProcesses private constructor(private val context: Context) {
    private val handler = Handler(Looper.getMainLooper())

    // The stores with a change not taken over yet. Used on the UI thread only.
    private val stale = HashSet<String>()

    init {
        // Registered before the first read, so no change can fall between the two. A store is
        // read whole, so many changes at once (an app saving a page of settings) are read once.
        val changes = object : ContentObserver(handler) {
            override fun onChange(selfChange: Boolean, uri: Uri?) {
                val name = uri?.lastPathSegment ?: return
                if (stale.add(name)) handler.postDelayed({ stale -= name; Kpui.openSettings(name)?.refresh() }, GATHER_MILLIS)
            }
        }
        runCatching { context.contentResolver.registerContentObserver(address(context), true, changes) }
    }

    /** Every value of the store [name], or `null` if the main process does not answer. */
    fun read(name: String): Map<String, String>? {
        val values = call(READ, Bundle().apply { putString(NAME, name) }) ?: return null
        return values.keySet().associateWith { values.getString(it).orEmpty() }
    }

    /** Has the main process save the value; whether it did. */
    fun write(name: String, key: String, value: String?): Boolean =
        call(WRITE, Bundle().apply { putString(NAME, name); putString(KEY, key); putString(VALUE, value) }) != null

    // An unstable client: Android ends a process whose stable provider dies, and a settings call
    // must not take the app down with it. Twice, since the first call may find the main process
    // just gone; the second starts it anew.
    private fun call(method: String, extras: Bundle): Bundle? {
        repeat(2) {
            val client = runCatching { context.contentResolver.acquireUnstableContentProviderClient(address(context)) }.getOrNull()
                ?: return null
            try {
                return client.use { it.call(method, null, extras) }
            } catch (e: Exception) {
                // DeadObjectException, or a store too large to send: the caller has a way without.
            }
        }
        return null
    }

    companion object {
        /** How long a change waits for others; short enough to seem immediate. */
        private const val GATHER_MILLIS = 16L

        private const val READ = "dev.kpui.settings.read"
        private const val WRITE = "dev.kpui.settings.write"
        private const val NAME = "name"
        private const val KEY = "key"
        private const val VALUE = "value"

        private fun address(context: Context): Uri = Uri.parse("content://${context.packageName}.kpui-init")

        /** The way to the main process, or `null` in the main process itself. */
        fun of(context: Context): SettingsProcesses? {
            val here = processName(context) ?: return null
            return if (here == context.applicationInfo.processName) null else SettingsProcesses(context)
        }

        // The stores with a change not announced yet.
        private val unannounced = ConcurrentHashMap.newKeySet<String>()

        /**
         * Announces from the main process that something in the store [name] has another value.
         * Not on the caller's thread, which is mostly the UI's: the call waits for the system.
         * Changes that come while one waits its turn go with it.
         */
        fun changed(context: Context, name: String) {
            if (!unannounced.add(name)) return
            Dispatchers.IO.dispatch(EmptyCoroutineContext) {
                unannounced -= name
                // An app may have taken the provider out of its manifest; then it has one process.
                runCatching { context.contentResolver.notifyChange(address(context).buildUpon().appendPath(name).build(), null) }
            }
        }

        /** The main process's answer to [call], or `null` for a [method] that is not one of these. */
        fun answer(method: String, extras: Bundle?): Bundle? {
            val store = Kpui.settings(extras?.getString(NAME) ?: return null)
            return when (method) {
                READ -> Bundle().apply { for (key in store.keys) putString(key, store[key]) }
                WRITE -> {
                    val key = extras.getString(KEY) ?: return null
                    // Saved before the answer goes back; the observers belong to screens, so they
                    // hear of it on the UI thread, not on the binder's.
                    if (store.put(key, extras.getString(VALUE))) Handler(Looper.getMainLooper()).post { store.tell(key) }
                    Bundle.EMPTY
                }
                else -> null
            }
        }

        private fun processName(context: Context): String? {
            if (Build.VERSION.SDK_INT >= 28) return Application.getProcessName()
            val processes = (context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager)?.runningAppProcesses
            return processes?.find { it.pid == Process.myPid() }?.processName
        }
    }
}
