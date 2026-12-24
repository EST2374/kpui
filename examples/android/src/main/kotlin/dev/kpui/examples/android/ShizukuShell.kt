package dev.kpui.examples.android

import android.annotation.TargetApi
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.os.Binder
import android.os.Build
import android.os.IBinder
import android.os.Parcel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import rikka.shizuku.Shizuku
import java.util.concurrent.TimeUnit
import kotlin.system.exitProcess

/**
 * The shell kpui Settings reaches through Shizuku (SETTINGS-ROADMAP.md, SE5): an app of its own
 * that the user starts over wireless debugging and that then runs [ShellService] with the
 * shell's rights. Everything here answers "no" where Shizuku is missing, stopped or has not
 * allowed kpui. Called from the main thread, except where it suspends.
 */
internal object ShizukuShell {
    private const val MANAGER = "moe.shizuku.privileged.api"
    private const val ASK_REQUEST = 51

    // How long Shizuku may take to start the service's process, and a command to end.
    private const val START_MILLIS = 10_000L

    private var service: CompletableDeferred<IBinder>? = null

    /** Whether the Shizuku app is on the phone, and Android new enough for [ShellService] (8). */
    fun installed(context: Context): Boolean = Build.VERSION.SDK_INT >= 26 && try {
        context.packageManager.getPackageInfo(MANAGER, 0)
        true
    } catch (e: PackageManager.NameNotFoundException) {
        false
    }

    /** Whether Shizuku runs and the user allowed kpui there. */
    fun allowed(): Boolean = try {
        Shizuku.pingBinder() && !Shizuku.isPreV11() && Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
    } catch (e: RuntimeException) {
        // It stopped between the two calls.
        false
    }

    /**
     * Asks the user in Shizuku's dialog; where Shizuku does not run, or was told not to ask
     * again, opens the app instead, where both are settled.
     */
    fun ask(context: Context): Boolean {
        val asks = try {
            Shizuku.pingBinder() && !Shizuku.isPreV11() && !Shizuku.shouldShowRequestPermissionRationale()
        } catch (e: RuntimeException) {
            false
        }
        if (asks) {
            Shizuku.requestPermission(ASK_REQUEST)
            return true
        }
        val app = context.packageManager.getLaunchIntentForPackage(MANAGER) ?: return false
        context.startActivity(app.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        return true
    }

    /** Calls [changed] when Shizuku starts, stops or answers [ask], until the returned function is called. */
    fun watch(changed: () -> Unit): () -> Unit {
        val started = Shizuku.OnBinderReceivedListener { changed() }
        val stopped = Shizuku.OnBinderDeadListener { changed() }
        val answered = Shizuku.OnRequestPermissionResultListener { _, _ -> changed() }
        Shizuku.addBinderReceivedListenerSticky(started)
        Shizuku.addBinderDeadListener(stopped)
        Shizuku.addRequestPermissionResultListener(answered)
        return {
            Shizuku.removeBinderReceivedListener(started)
            Shizuku.removeBinderDeadListener(stopped)
            Shizuku.removeRequestPermissionResultListener(answered)
        }
    }

    /** Runs [command] as the shell and answers its exit code, `null` where it could not run. */
    suspend fun run(context: Context, vararg command: String): Int? {
        val binder = try {
            withTimeoutOrNull(START_MILLIS) { connect(context).await() }
        } catch (e: RuntimeException) {
            // Cancelled with the screen, or Shizuku refused to start the service.
            if (e is CancellationException) throw e
            null
        }
        if (binder == null) {
            service = null
            return null
        }
        return withContext(Dispatchers.IO) {
            val data = Parcel.obtain()
            val reply = Parcel.obtain()
            try {
                data.writeStringArray(command)
                if (!binder.transact(ShellService.RUN, data, reply, 0)) return@withContext null
                reply.readException()
                reply.readInt()
            } catch (e: Exception) {
                null
            } finally {
                data.recycle()
                reply.recycle()
            }
        }
    }

    private fun connect(context: Context): CompletableDeferred<IBinder> {
        service?.let { if (!it.isCompleted || it.getCompletedOrNull()?.isBinderAlive == true) return it }
        val waiting = CompletableDeferred<IBinder>()
        service = waiting
        // Not a daemon: the process ends with kpui's. A new version replaces a running one.
        val version = context.packageManager.getPackageInfo(context.packageName, 0).let {
            @Suppress("DEPRECATION")
            it.versionCode
        }
        val args = Shizuku.UserServiceArgs(ComponentName(context.packageName, ShellService::class.java.name))
            .daemon(false).processNameSuffix("shell").version(version)
        val connection = object : ServiceConnection {
            override fun onServiceConnected(name: ComponentName, binder: IBinder?) {
                if (binder != null) waiting.complete(binder)
            }

            override fun onServiceDisconnected(name: ComponentName) {
                if (service === waiting) service = null
            }
        }
        try {
            Shizuku.bindUserService(args, connection)
        } catch (e: RuntimeException) {
            waiting.completeExceptionally(e)
        }
        return waiting
    }

    private fun CompletableDeferred<IBinder>.getCompletedOrNull(): IBinder? =
        @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
        if (isCompleted && getCompletionExceptionOrNull() == null) getCompleted() else null
}

/**
 * Runs in a process of its own that Shizuku starts with the shell's rights, not as a service of
 * the manifest: only kpui gets its binder. One call, [RUN]: a command and its arguments, no
 * shell in between that could read them another way.
 */
@TargetApi(26)
class ShellService : Binder() {
    override fun onTransact(code: Int, data: Parcel, reply: Parcel?, flags: Int): Boolean = when (code) {
        RUN -> {
            val result = run(data.createStringArray().orEmpty().filterNotNull())
            reply?.writeNoException()
            reply?.writeInt(result)
            true
        }
        // Shizuku's own number for "end".
        DESTROY -> exitProcess(0)
        else -> super.onTransact(code, data, reply, flags)
    }

    private fun run(command: List<String>): Int = try {
        val process = ProcessBuilder(command).redirectErrorStream(true).redirectOutput(java.io.File("/dev/null")).start()
        if (process.waitFor(COMMAND_SECONDS, TimeUnit.SECONDS)) process.exitValue() else {
            process.destroy()
            FAILED
        }
    } catch (e: Exception) {
        FAILED
    }

    companion object {
        const val RUN = IBinder.FIRST_CALL_TRANSACTION
        private const val DESTROY = 16777115
        private const val FAILED = -1
        private const val COMMAND_SECONDS = 10L
    }
}
