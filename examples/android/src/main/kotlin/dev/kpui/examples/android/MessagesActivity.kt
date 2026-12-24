package dev.kpui.examples.android

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Bundle
import android.provider.CalendarContract
import android.widget.Toast
import dev.kpui.ExperimentalKpuiApi
import dev.kpui.Image
import dev.kpui.android.AndroidNotifications
import dev.kpui.android.KpuiView
import dev.kpui.android.setKpuiContent
import dev.kpui.examples.apps.launcher.AppJob
import dev.kpui.examples.apps.links.WebLinks
import dev.kpui.examples.apps.messages.MessagesModel
import dev.kpui.examples.apps.messages.MessagesView
import dev.kpui.examples.apps.messages.TextTarget
import java.util.Calendar

/**
 * The messages app of APPS-ROADMAP.md: reads the phone's SMS and MMS (S1) and, as the default
 * SMS app, stores what arrives (S2, [SmsDeliverReceiver]). It answers `sms:` and `smsto:` links
 * of other apps with the conversation, and the taps on its notifications. Backups go to and
 * come from the system's document pickers (S7, [AndroidMessageBackups]). Beside the phone's
 * own messages app it shows the RCS chats that [ChatNotificationListener] saw in that app's
 * notifications (S8). Links in messages open in the browser, and [WebLinks] reads their
 * previews when the user asks for one (S1).
 */
@OptIn(ExperimentalKpuiApi::class)
class MessagesActivity : Activity() {
    private lateinit var view: KpuiView
    private val messaging by lazy { Messaging.of(this) }
    private val asker by lazy { AndroidAsker(this) { view } }
    private val model by lazy {
        MessagesModel(
            asker, messaging.store, AndroidDates(this), messaging.notifier,
            photos = AndroidMessagePictures(this) { view },
            audio = AndroidMessageAudio(this),
            recorder = AndroidMessageRecorder(this),
            backups = AndroidMessageBackups(this, asker),
            blocker = AndroidBlockedNumbers(this),
            chats = AndroidChatAccess(this),
            links = WebLinks(decode = ::previewPicture, opener = ::openLink),
        )
    }

    /** The app for what was tapped in a message. Each of them only shows it: nobody is called, written to or noted down yet. */
    private fun openLink(target: TextTarget) {
        val intent = when (target) {
            is TextTarget.Web -> Intent(Intent.ACTION_VIEW, Uri.parse(target.address))
            is TextTarget.Phone -> Intent(Intent.ACTION_DIAL, Uri.fromParts("tel", target.number, null))
            is TextTarget.Email -> Intent(Intent.ACTION_SENDTO, Uri.fromParts("mailto", target.address, null))
            is TextTarget.Place -> Intent(Intent.ACTION_VIEW, Uri.parse("geo:0,0?q=" + Uri.encode(target.words)))
            is TextTarget.Event -> Intent(Intent.ACTION_INSERT, CalendarContract.Events.CONTENT_URI)
                .putExtra(CalendarContract.Events.TITLE, target.title)
                .putExtra(CalendarContract.Events.DESCRIPTION, target.note)
                .apply {
                    target.location?.let { putExtra(CalendarContract.Events.EVENT_LOCATION, it) }
                    // Calendars read the day of a whole-day event in UTC or in the phone's zone: noon is the same day in both.
                    putExtra(CalendarContract.EXTRA_EVENT_BEGIN_TIME, millisOf(target.day, target.minute ?: (12 * 60)))
                    if (target.minute == null) putExtra(CalendarContract.EXTRA_EVENT_ALL_DAY, true)
                    val end = target.endMinute
                    if (end != null) putExtra(CalendarContract.EXTRA_EVENT_END_TIME, millisOf(target.endDay ?: target.day, end))
                }
        }
        // The maps and the calendar of the launcher's "Your apps", instead of Android's question.
        val job = when (target) {
            is TextTarget.Place -> AppJob.Maps
            is TextTarget.Event -> AppJob.Calendar
            else -> null
        }
        try {
            startActivity(job?.let { ChosenApps.made(intent, it, this) } ?: intent)
        } catch (e: ActivityNotFoundException) {
            Toast.makeText(this, if (target is TextTarget.Web) "This device has no browser to open the link in" else NO_APP, Toast.LENGTH_LONG).show()
        }
    }

    // The moment the phone's clock shows [minute] on [day], counted from 1 January 1970.
    private fun millisOf(day: Long, minute: Int): Long = Calendar.getInstance().run {
        clear()
        set(1970, Calendar.JANUARY, 1 + day.toInt(), minute / 60, minute % 60)
        timeInMillis
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        view = setKpuiContent { MessagesView(model) }
        // The screens come back after Android dropped the activity in the background.
        view.keepState("screens", model.stateSaver())
        // Only a new start follows the intent: one made again (a theme change) keeps its screen.
        if (savedInstanceState == null) follow(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        follow(intent)
    }

    private fun follow(intent: Intent?) {
        // A tap on a notification goes to the notifier, which opens its conversation in the
        // model: the model must exist first, to have told the notifier where to open.
        val model = model
        if (AndroidNotifications.handleIntent(intent)) return
        val data = intent?.data ?: return
        if (intent.action == Intent.ACTION_SENDTO || intent.action == Intent.ACTION_VIEW) {
            addressOf(data)?.let { model.openAddress(it) }
        }
    }

    // Each time it comes to the front, since the user may have changed what it may do in the
    // system's settings meanwhile.
    override fun onResume() {
        super.onResume()
        model.resume()
    }

    override fun onPause() {
        model.pause()
        super.onPause()
    }

    override fun onDestroy() {
        model.release()
        super.onDestroy()
    }

    companion object {
        /** Opens the messages app, in its own task. */
        fun intent(context: Context): Intent = Intent(context, MessagesActivity::class.java)
    }
}

// The picture of a link's preview at the size it is shown, not at the one it was made in: a
// page may name one of a hundred megapixels.
private fun previewPicture(bytes: ByteArray): Image? {
    val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
    var sample = 1
    while (maxOf(options.outWidth, options.outHeight) / (sample * 2) >= 800) sample *= 2
    options.inJustDecodeBounds = false
    options.inSampleSize = sample
    return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)?.let { Image(it.width, it.height, it) }
}
