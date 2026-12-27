package dev.kpui.android

import android.app.Activity
import android.app.role.RoleManager
import android.content.Context
import android.content.Intent
import android.content.IntentSender
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import dev.kpui.PermissionAnswer
import dev.kpui.PermissionRequest
import dev.kpui.PermissionState
import dev.kpui.PickFilesRequest
import dev.kpui.PlatformRequest
import dev.kpui.RoleRequest
import dev.kpui.ShareFilesRequest
import dev.kpui.refusedForGood
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

/** What an activity started for its result answered: its result code and the intent it set. */
class ActivityResult(val resultCode: Int, val data: Intent?) {
    /** Whether the activity finished with [Activity.RESULT_OK]. */
    val ok: Boolean get() = resultCode == Activity.RESULT_OK

    override fun toString(): String = "ActivityResult($resultCode, $data)"
}

/**
 * Starts [intent] for its result: a picker, the system's settings page for the app, anything
 * that `startActivityForResult` starts. If no activity takes the intent, or the platform
 * refuses to start it, the answer is [Activity.RESULT_CANCELED].
 */
class ActivityResultRequest(val intent: Intent) : PlatformRequest<ActivityResult>() {
    override val fallback: ActivityResult get() = ActivityResult(Activity.RESULT_CANCELED, null)

    override fun toString(): String = "ActivityResultRequest($intent)"
}

/**
 * Starts [sender] for its result: the system's confirmation dialogs hand one out
 * (`MediaStore.createDeleteRequest`, `createTrashRequest`, `createWriteRequest`). [fillIn] is
 * merged into its intent, as in `startIntentSenderForResult`.
 */
class IntentSenderRequest(val sender: IntentSender, val fillIn: Intent? = null) : PlatformRequest<ActivityResult>() {
    override val fallback: ActivityResult get() = ActivityResult(Activity.RESULT_CANCELED, null)

    override fun toString(): String = "IntentSenderRequest($sender)"
}

/**
 * Answers [PlatformRequest]s on Android. What is known without asking (a permission the app has,
 * a role it holds) is answered at once; everything else is asked through
 * [KpuiRequestActivity], an invisible activity of kpui's own that receives the system's
 * callbacks. So an app's activity routes no `onActivityResult` or
 * `onRequestPermissionsResult` and keeps no request codes.
 */
internal object PlatformRequests {
    private class Pending(val request: PlatformRequest<*>, val answer: (Any?) -> Unit)

    private val ids = AtomicInteger()
    private val pending = ConcurrentHashMap<Int, Pending>()

    fun ask(context: Context, request: PlatformRequest<*>, answer: (Any?) -> Unit) {
        when (request) {
            is PermissionRequest -> {
                val found = permissionAnswer(context, request.permissions, refused = emptySet())
                if (!request.ask || found.allGranted) return answer(found)
            }
            is RoleRequest -> {
                if (Build.VERSION.SDK_INT < 29) return answer(false)
                val roles = context.getSystemService(RoleManager::class.java)
                if (roles == null || !roles.isRoleAvailable(request.role)) return answer(false)
                if (!request.ask || roles.isRoleHeld(request.role)) return answer(roles.isRoleHeld(request.role))
            }
            is ActivityResultRequest, is IntentSenderRequest -> {}
            // The document picker is asked through KpuiRequestActivity, as an activity result
            // is; the share needs no result, so it opens the sheet from the context itself.
            is PickFilesRequest -> {}
            is ShareFilesRequest -> return share(context, request, answer)
            else -> return answer(request.fallback)
        }
        val id = ids.incrementAndGet()
        pending[id] = Pending(request, answer)
        val intent = Intent(context, KpuiRequestActivity::class.java).putExtra(KpuiRequestActivity.EXTRA_ID, id)
        intent.addFlags(Intent.FLAG_ACTIVITY_NO_ANIMATION)
        if (context !is Activity) intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        try {
            context.startActivity(intent)
        } catch (e: RuntimeException) {
            // ActivityNotFoundException when an app's manifest dropped kpui's activity,
            // SecurityException from a platform that refuses: the question goes unasked.
            pending.remove(id)
            answer(request.fallback)
        }
    }

    fun request(id: Int): PlatformRequest<*>? = pending[id]?.request

    fun complete(id: Int, value: Any?) {
        pending.remove(id)?.answer?.invoke(value)
    }

    /**
     * The answer to a [request] whose dialog went away without one: how things stand for what can
     * be looked up, else the same as for a request that nobody could take.
     */
    fun unanswered(context: Context, request: PlatformRequest<*>): Any? = when (request) {
        is PermissionRequest -> permissionAnswer(context, request.permissions, refused = emptySet())
        is RoleRequest -> Build.VERSION.SDK_INT >= 29 &&
            context.getSystemService(RoleManager::class.java)?.isRoleHeld(request.role) == true
        else -> request.fallback
    }

    /**
     * Where [permissions] stand. Android tells a permission refused for good from one never asked
     * for only right after a request: both have no rationale when looked at later (and a reset in
     * the settings clears it too). So only [refused], the ones a request just found refused
     * for good ([refusedForGood]), are [PermissionState.DeniedForGood]; a later look says [PermissionState.Denied],
     * and asking again finds out at once, without a dialog.
     */
    fun permissionAnswer(context: Context, permissions: List<String>, refused: Set<String>): PermissionAnswer =
        PermissionAnswer(permissions.associateWith { name ->
            when {
                context.checkSelfPermission(name) == PackageManager.PERMISSION_GRANTED -> PermissionState.Granted
                name in refused -> PermissionState.DeniedForGood
                else -> PermissionState.Denied
            }
        })
}

/**
 * The invisible activity through which kpui asks Android what only an activity can ask: runtime
 * permissions, roles, activities started for a result and intent senders. It shows nothing of
 * its own, starts the system's dialog, hands the answer to the waiting [dev.kpui.Window.ask] and
 * finishes. Declared in kpui-core's manifest, which apps merge; apps never start it themselves.
 */
class KpuiRequestActivity : Activity() {
    private var id = 0

    // The permissions Android had a rationale for when they were asked for, and when that was;
    // 0 once this activity was made anew, which takes a dialog that stood there.
    private var explained = emptyList<String>()
    private var askedAt = 0L

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (Build.VERSION.SDK_INT >= 34) overrideActivityTransition(OVERRIDE_TRANSITION_CLOSE, 0, 0)
        id = intent.getIntExtra(EXTRA_ID, 0)
        val request = PlatformRequests.request(id)
        // Gone when the process was restarted while the system's dialog was up: nobody waits.
        if (request == null) return close()
        // Recreated while the dialog is up: the answer still comes to this activity.
        if (savedInstanceState != null) {
            explained = savedInstanceState.getStringArrayList(EXPLAINED).orEmpty()
            return
        }
        try {
            when (request) {
                is PermissionRequest -> {
                    val missing = request.permissions.filter { checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED }
                    explained = missing.filter(::shouldShowRequestPermissionRationale)
                    askedAt = SystemClock.elapsedRealtime()
                    requestPermissions(missing.toTypedArray(), CODE)
                }
                is RoleRequest -> {
                    // PlatformRequests sends a role here only from Android 10 on, where roles exist.
                    if (Build.VERSION.SDK_INT < 29) return answer(false)
                    val roles = getSystemService(RoleManager::class.java)
                    startActivityForResult(roles.createRequestRoleIntent(request.role), CODE)
                }
                is ActivityResultRequest -> startActivityForResult(request.intent, CODE)
                is PickFilesRequest -> startActivityForResult(pickIntent(request), CODE)
                is IntentSenderRequest -> startIntentSenderForResult(request.sender, CODE, request.fillIn, 0, 0, 0)
                else -> answer(request.fallback)
            }
        } catch (e: IntentSender.SendIntentException) {
            answer(request.fallback)
        } catch (e: RuntimeException) {
            // No activity takes the intent (ActivityNotFoundException), the platform refuses it
            // (SecurityException), or it does not fit through to the system: an intent with
            // some thousand URIs, a whole library shared at once, is past what one call
            // carries, and Android throws a RuntimeException around its
            // TransactionTooLargeException. Left alone, it would end the app from here.
            answer(request.fallback)
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putStringArrayList(EXPLAINED, ArrayList(explained))
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        val request = PlatformRequests.request(id) as? PermissionRequest ?: return close()
        val millis = if (askedAt == 0L) Long.MAX_VALUE else SystemClock.elapsedRealtime() - askedAt
        // An empty result refuses nothing: Android took the question back.
        val refused = permissions.indices
            .filter { grantResults.getOrNull(it) == PackageManager.PERMISSION_DENIED }
            .map { permissions[it] }
            .filter { refusedForGood(it in explained, shouldShowRequestPermissionRationale(it), millis) }
            .toSet()
        answer(PlatformRequests.permissionAnswer(this, request.permissions, refused))
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        when (val request = PlatformRequests.request(id)) {
            null -> close()
            // The role's dialog has no reliable result code on every phone; whether the role is
            // held now is the answer.
            is RoleRequest -> answer(Build.VERSION.SDK_INT >= 29 && getSystemService(RoleManager::class.java).isRoleHeld(request.role))
            // The picker's URIs are this activity's to read, and it finishes a moment later:
            // granted to the app's package, the access lasts until the device restarts.
            is PickFilesRequest -> {
                keepGrants(data)
                answer(pickAnswer(contentResolver, resultCode, data))
            }
            else -> {
                keepGrants(data)
                answer(ActivityResult(resultCode, data))
            }
        }
    }

    /**
     * Hands the app the access that came with a result: a picker grants the pictures or files
     * picked to the activity that receives its result, which is this one, and Android takes the
     * grant back when it finishes, a moment later. Granted to the app's package instead, the
     * access lasts until the device restarts, as the picker's documentation promises.
     */
    private fun keepGrants(data: Intent?) {
        if (data == null) return
        val mode = data.flags and (Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
        if (mode == 0) return
        val uris = ArrayList<android.net.Uri>()
        data.data?.let { uris += it }
        data.clipData?.let { clip -> for (i in 0 until clip.itemCount) clip.getItemAt(i).uri?.let { uris += it } }
        for (uri in uris) {
            try {
                grantUriPermission(packageName, uri, mode)
            } catch (e: SecurityException) {
                // Not this activity's to hand on: the app reads it while it may, as before.
            }
        }
    }

    /**
     * The system can end this activity without a result: the picker it waits for crashes, or the
     * Home key brings a launcher's own activity back, which clears what lies above it. The one
     * who asked must hear of it all the same, since a window asks one thing at a time and a
     * question left open holds up every later one.
     */
    override fun onDestroy() {
        super.onDestroy()
        // Not finishing means that Android recreates it, and the result comes to the next one.
        if (!isFinishing) return
        val request = PlatformRequests.request(id) ?: return
        PlatformRequests.complete(id, PlatformRequests.unanswered(this, request))
    }

    private fun answer(value: Any?) {
        PlatformRequests.complete(id, value)
        close()
    }

    private fun close() {
        finish()
        @Suppress("DEPRECATION")
        if (Build.VERSION.SDK_INT < 34) overridePendingTransition(0, 0)
    }

    internal companion object {
        const val EXTRA_ID = "dev.kpui.request"
        private const val CODE = 1
        private const val EXPLAINED = "dev.kpui.explained"
    }
}
