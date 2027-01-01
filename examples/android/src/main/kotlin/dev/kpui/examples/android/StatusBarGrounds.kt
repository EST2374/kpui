package dev.kpui.examples.android

import android.content.ContentProvider
import android.content.ContentValues
import android.content.pm.PackageManager
import android.database.Cursor
import android.net.Uri
import android.os.Binder
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.Message
import android.os.Messenger
import android.os.Process
import android.os.RemoteException
import dev.kpui.Color
import dev.kpui.examples.apps.statusbar.BarGround
import dev.kpui.examples.apps.statusbar.BarGrounds
import dev.kpui.examples.statusbar.StatusBarWords

/**
 * What kpui's apps say they show behind the status bar, for kpui's own one ([StatusBarOverlay]).
 * Each app sends it by itself (`StatusBarTeller`), those of this process too. Main thread only.
 */
internal object StatusBarGrounds {
    /** The bar while there is one; it gets what is known at once. */
    var onChange: ((BarGround?) -> Unit)? = null
        set(value) {
            field = value
            value?.invoke(ground)
        }
    private var ground: BarGround? = null

    private val grounds = BarGrounds {
        ground = it
        onChange?.invoke(it)
    }

    /** One activity of an app: [process] is the app's own messenger. */
    private data class RemoteApp(val process: IBinder, val activity: Int)

    private val main = Handler(Looper.getMainLooper())
    private val followed = HashSet<IBinder>()

    /** Where the apps write to. */
    val messenger = Messenger(object : Handler(Looper.getMainLooper()) {
        override fun handleMessage(message: Message) {
            val process = message.replyTo?.binder ?: return
            val app = RemoteApp(process, message.arg1)
            when (message.what) {
                StatusBarWords.TELL -> {
                    follow(process)
                    val data = message.peekData()
                    val known = data != null && data.containsKey(StatusBarWords.COLOR)
                    grounds.tell(app, if (known) BarGround(Color(data.getInt(StatusBarWords.COLOR)), data.getBoolean(StatusBarWords.DARK)) else null)
                }
                StatusBarWords.LEFT -> grounds.left(app)
            }
        }
    })

    // An app whose process ends says nothing any more.
    private fun follow(process: IBinder) {
        if (!followed.add(process)) return
        val gone = Runnable {
            followed.remove(process)
            grounds.leftIf { it is RemoteApp && it.process == process }
        }
        try {
            process.linkToDeath({ main.post(gone) }, 0)
        } catch (e: RemoteException) {
            main.post(gone)
        }
    }
}

/**
 * Hands [StatusBarGrounds.messenger] to kpui's apps, at `content://<package>.statusbar`. Only to
 * those with the same signature, since the status bar takes its colour from what comes in there.
 */
class StatusBarProvider : ContentProvider() {
    override fun onCreate(): Boolean = true

    override fun call(method: String, arg: String?, extras: Bundle?): Bundle? {
        val packages = context?.packageManager ?: return null
        // Not a permission: Android would grant that only to apps installed after the launcher.
        if (packages.checkSignatures(Binder.getCallingUid(), Process.myUid()) != PackageManager.SIGNATURE_MATCH) return null
        return Bundle().apply { putBinder(StatusBarWords.MESSENGER, StatusBarGrounds.messenger.binder) }
    }

    override fun query(uri: Uri, projection: Array<out String>?, selection: String?, selectionArgs: Array<out String>?, sortOrder: String?): Cursor? = null
    override fun getType(uri: Uri): String? = null
    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0
    override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?): Int = 0
}
