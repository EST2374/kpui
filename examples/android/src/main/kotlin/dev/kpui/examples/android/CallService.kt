package dev.kpui.examples.android

import android.Manifest
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.provider.ContactsContract
import android.telecom.Call
import android.telecom.CallAudioState
import android.telecom.CallEndpoint
import android.telecom.InCallService
import android.telecom.PhoneAccountHandle
import android.telecom.VideoProfile
import android.telephony.PhoneNumberUtils
import android.telephony.TelephonyManager
import dev.kpui.ExperimentalKpuiApi
import dev.kpui.Kpui
import dev.kpui.NotificationAction
import dev.kpui.NotificationImportance
import dev.kpui.NotificationResponse
import dev.kpui.NotificationStyle
import dev.kpui.android.AndroidNotifications
import dev.kpui.examples.android.shared.R
import dev.kpui.examples.apps.phone.AudioRoute
import dev.kpui.examples.apps.phone.CallControl
import dev.kpui.examples.apps.phone.CallModel
import dev.kpui.examples.apps.phone.CallParty
import dev.kpui.examples.apps.phone.CallPhase
import dev.kpui.examples.apps.phone.phoneSkins
import dev.kpui.examples.apps.contacts.PhoneNumbers
import dev.kpui.skin.SkinHost
import java.util.Locale
import dev.kpui.Notification as KpuiNotification
import dev.kpui.NotificationChannel as KpuiChannel

/**
 * The calls the phone has right now, shared by [KpuiInCallService], which Telecom tells about
 * them, the call screen ([CallActivity]) and the notification ([CallNotifier]). Everything here
 * runs on the main thread, where Telecom calls the service.
 */
object PhoneCalls {
    /** The call screen's model; [CallActivity] shows it. */
    val model: CallModel by lazy { CallModel(AndroidDates(appContext)) }

    /** How the phone looks: one choice for the dial pad and the call screen (docs/SKINS.md). */
    val skins: SkinHost by lazy { phoneSkins(Kpui.settings(CallScreener.STORE), skinFolder(appContext, "phone")) }

    internal lateinit var appContext: Context
    internal var service: KpuiInCallService? = null
    internal val calls = ArrayList<Call>()
    private val names = HashMap<String, String?>()

    /** The calls that stand for themselves: a conference stands for the calls joined into it. */
    private val whole: List<Call> get() = calls.filter { it.parent == null }

    /**
     * The call the screen shows: one that rings first, then the one that talks, then one being
     * placed (the call before it waits on hold by then), then one on hold, then any.
     */
    val shown: Call?
        get() {
            val whole = whole
            return whole.firstOrNull { it.state == Call.STATE_RINGING }
                ?: whole.firstOrNull { it.state == Call.STATE_ACTIVE }
                ?: whole.firstOrNull { it.state != Call.STATE_HOLDING && !isOver(it) }
                ?: whole.firstOrNull { !isOver(it) }
                ?: whole.firstOrNull()
                ?: calls.firstOrNull()
        }

    private fun isOver(call: Call): Boolean = call.state == Call.STATE_DISCONNECTED || call.state == Call.STATE_DISCONNECTING

    private fun isConference(call: Call): Boolean =
        call.details.hasProperty(Call.Details.PROPERTY_CONFERENCE) || call.children.isNotEmpty()

    /** Writes the shown call, the other ones and where they are heard into [model] and the notification. */
    internal fun refresh() {
        val call = shown
        if (call == null) {
            model.clear()
            CallNotifier.stop(appContext)
            return
        }
        val conference = isConference(call)
        val number = if (conference) "" else numberOf(call)
        val phase = phaseOf(call)
        model.show(
            control = Control(call),
            number = format(number),
            name = nameOf(number),
            phase = phase,
            connectedAt = call.details.connectTimeMillis,
            muted = service?.callAudioState?.isMuted ?: model.muted,
            others = whole.filter { it !== call && !isOver(it) }.map { partyOf(it) },
            people = if (conference) call.children.map { personOf(it) } else emptyList(),
            conference = conference,
            canMerge = phase == CallPhase.Active &&
                (call.conferenceableCalls.isNotEmpty() || call.details.can(Call.Details.CAPABILITY_MERGE_CONFERENCE)),
            canAdd = service?.canAddCall() == true,
        )
        CallAudio.report(service, model)
        CallNotifier.update(appContext)
    }

    /** The phone's other call beside the one shown. */
    private fun partyOf(call: Call): CallParty {
        val number = if (isConference(call)) "" else numberOf(call)
        return CallParty(
            control = Control(call),
            number = format(number),
            name = if (isConference(call)) "Conference call" else nameOf(number),
            phase = phaseOf(call),
            // While another call rings, a call only says that it can be held at all; answering holds it.
            holds = call.details.can(Call.Details.CAPABILITY_HOLD) || call.details.can(Call.Details.CAPABILITY_SUPPORT_HOLD),
        )
    }

    /** One of a conference's people; the network says whether their call can be ended alone. */
    private fun personOf(call: Call): CallParty {
        val number = numberOf(call)
        val alone = call.details.can(Call.Details.CAPABILITY_DISCONNECT_FROM_CONFERENCE)
        return CallParty(if (alone) Control(call) else null, format(number), nameOf(number))
    }

    internal fun phaseOf(call: Call): CallPhase = when (call.state) {
        // Only a call that comes in rings; one placed from here dials.
        Call.STATE_RINGING -> CallPhase.Ringing
        Call.STATE_ACTIVE -> CallPhase.Active
        Call.STATE_HOLDING -> CallPhase.Holding
        Call.STATE_DISCONNECTING, Call.STATE_DISCONNECTED -> CallPhase.Ended
        else -> CallPhase.Dialing
    }

    internal fun numberOf(call: Call): String = call.details.handle?.schemeSpecificPart.orEmpty()

    private fun format(number: String): String {
        if (number.isEmpty()) return number
        val telephony = appContext.getSystemService(TelephonyManager::class.java)
        val country = PhoneNumbers.country(telephony?.networkCountryIso, telephony?.simCountryIso, Locale.getDefault().country)
        return PhoneNumberUtils.formatNumber(number, country) ?: number
    }

    /** The contact's name for [number], looked up once per number while the app runs. */
    internal fun nameOf(number: String): String? {
        if (number.isEmpty()) return null
        if (appContext.checkSelfPermission(Manifest.permission.READ_CONTACTS) != PackageManager.PERMISSION_GRANTED) return null
        return names.getOrPut(number) {
            val uri = Uri.withAppendedPath(ContactsContract.PhoneLookup.CONTENT_FILTER_URI, Uri.encode(number))
            try {
                appContext.contentResolver.query(uri, arrayOf(ContactsContract.PhoneLookup.DISPLAY_NAME), null, null, null)
                    ?.use { if (it.moveToFirst()) it.getString(0) else null }
            } catch (e: RuntimeException) {
                null
            }
        }
    }

    /** What the call screen's buttons do to one call. */
    private class Control(val call: Call) : CallControl {
        override fun answer() = call.answer(VideoProfile.STATE_AUDIO_ONLY)
        override fun decline() = call.reject(false, null)
        override fun hangUp() = call.disconnect()
        override fun mute(on: Boolean) { service?.setMuted(on) }

        // What the phone refuses is put right on the screen by the report that follows.
        override fun route(route: AudioRoute) = CallAudio.choose(service, route) { refresh() }

        // Taking up a call on hold, Telecom holds the one that went on by itself.
        override fun hold(on: Boolean) = if (on) call.hold() else call.unhold()

        override fun tone(key: Char) = Tones.play(call, key)

        override fun merge() {
            // Two calls of a GSM line are joined with each other; a line that joins them itself
            // (CDMA's kind) says so with the capability.
            val other = call.conferenceableCalls.firstOrNull()
            if (other != null) {
                call.conference(other)
            } else if (call.details.can(Call.Details.CAPABILITY_MERGE_CONFERENCE)) {
                call.mergeConference()
            }
        }

        // The phone app with its keypad and contacts; a call placed there holds this one, and
        // the app's "Back to the call" leads here again.
        override fun addCall() {
            try {
                appContext.startActivity(Intent(appContext, PhoneActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            } catch (e: RuntimeException) {
                // Refused from the background: the call screen stays.
            }
        }

        override fun equals(other: Any?): Boolean = other is Control && other.call === call
        override fun hashCode(): Int = System.identityHashCode(call)
    }

    /**
     * The tones of the call screen's keys. A tone that stops in the moment it starts is too
     * short for many a hotline's menu to hear, so each lasts a moment, or until the next key.
     */
    private object Tones {
        private const val MILLIS = 180L
        private val main = Handler(Looper.getMainLooper())
        private var sounding: Call? = null
        private val stop = Runnable { end() }

        fun play(call: Call, key: Char) {
            end()
            call.playDtmfTone(key)
            sounding = call
            main.postDelayed(stop, MILLIS)
        }

        private fun end() {
            main.removeCallbacks(stop)
            sounding?.stopDtmfTone()
            sounding = null
        }
    }
}

/**
 * The phone app's part in Telecom (APPS-ROADMAP.md, T3): while kpui is the default phone app,
 * Telecom binds this service for every call and reports its changes here. It keeps
 * [PhoneCalls] current, opens the call screen for calls placed from the phone and leaves
 * incoming calls to the notification, whose full-screen intent opens the screen over the lock
 * screen.
 */
class KpuiInCallService : InCallService() {
    private val callback = object : Call.Callback() {
        override fun onStateChanged(call: Call, state: Int) {
            if (state == Call.STATE_SELECT_PHONE_ACCOUNT) pickAccount(call)
            PhoneCalls.refresh()
        }

        override fun onDetailsChanged(call: Call, details: Call.Details) = PhoneCalls.refresh()

        // Two calls joined, one of them gone again, or what can be joined now.
        override fun onChildrenChanged(call: Call, children: List<Call>) = PhoneCalls.refresh()

        override fun onParentChanged(call: Call, parent: Call?) = PhoneCalls.refresh()

        override fun onConferenceableCallsChanged(call: Call, conferenceableCalls: List<Call>) = PhoneCalls.refresh()
    }

    override fun onCreate() {
        super.onCreate()
        PhoneCalls.appContext = applicationContext
        PhoneCalls.service = this
        CallNotifier.listen(this)
    }

    override fun onCallAdded(call: Call) {
        PhoneCalls.calls += call
        call.registerCallback(callback)
        if (call.state == Call.STATE_SELECT_PHONE_ACCOUNT) pickAccount(call)
        PhoneCalls.refresh()
        // A call placed from the phone opens its screen at once. A ringing one goes through the
        // notification: Android lets it open the screen over the lock screen, and shows it as
        // a banner while the phone is in use.
        if (PhoneCalls.phaseOf(call) != CallPhase.Ringing) CallActivity.open(this)
    }

    override fun onCallRemoved(call: Call) {
        call.unregisterCallback(callback)
        PhoneCalls.calls.remove(call)
        PhoneCalls.refresh()
    }

    override fun onCallAudioStateChanged(audioState: CallAudioState) = PhoneCalls.refresh()

    // Android 14 and later tell where calls can be heard by name, each Bluetooth device its own.
    override fun onAvailableCallEndpointsChanged(availableEndpoints: List<CallEndpoint>) {
        CallAudio.available(availableEndpoints)
        PhoneCalls.refresh()
    }

    override fun onCallEndpointChanged(callEndpoint: CallEndpoint) {
        CallAudio.current(callEndpoint)
        PhoneCalls.refresh()
    }

    override fun onMuteStateChanged(isMuted: Boolean) = PhoneCalls.refresh()

    override fun onCanAddCallChanged(canAddCall: Boolean) = PhoneCalls.refresh()

    override fun onDestroy() {
        if (PhoneCalls.service === this) {
            PhoneCalls.service = null
            CallAudio.forget()
        }
        PhoneCalls.calls.clear()
        PhoneCalls.refresh()
        super.onDestroy()
    }

    /**
     * A phone with two SIMs and no default asks which one to call with. Choosing per call is
     * T6; until then the first SIM Telecom offers places it, so the call never waits.
     */
    private fun pickAccount(call: Call) {
        val accounts: List<PhoneAccountHandle>? = if (Build.VERSION.SDK_INT >= 33) {
            call.details.intentExtras?.getParcelableArrayList(Call.AVAILABLE_PHONE_ACCOUNTS, PhoneAccountHandle::class.java)
        } else {
            @Suppress("DEPRECATION")
            call.details.intentExtras?.getParcelableArrayList(Call.AVAILABLE_PHONE_ACCOUNTS)
        }
        val first = accounts?.firstOrNull()
        if (first != null) call.phoneAccountSelected(first, false) else call.disconnect()
    }
}

/**
 * The notification of a call, through kpui's notifications (K6) with a call style: with answer
 * and decline while it rings, and with hang up while it goes on. It is the foreground
 * notification of [CallKeeper], so the process stays while the call screen is in the
 * background, and its full screen opens the call screen when the phone is locked. It posts
 * through a host of its own, whose tap opens the call screen rather than the app's launcher
 * activity; the buttons come back through `Kpui.notifications` ([listen]).
 */
@OptIn(ExperimentalKpuiApi::class)
object CallNotifier {
    private val ringing = KpuiChannel(
        "calls-ringing", "Incoming calls", NotificationImportance.High,
        // Telecom rings and vibrates as the system's settings say; the channel stays quiet.
        sound = false, vibrate = false,
    )
    private val ongoing = KpuiChannel("calls-ongoing", "Ongoing calls", sound = false)
    private const val KEY = "call"
    private const val ANSWER = "answer"
    private const val DECLINE = "decline"
    private const val HANG_UP = "hang-up"

    /** The number Android knows the notification by, for `startForeground`. */
    val ID: Int get() = AndroidNotifications.androidId(KEY)
    private var keeping = false
    private var host: AppNotifications? = null

    /** Set by [CallKeeper] once it runs in the foreground: only then may a CallStyle be posted. */
    internal var foreground = false

    /**
     * Whether the call screen is in front. A call that rings then, the second one during a
     * call, is on that screen with its own answer and decline: a banner over it would only
     * cover the name and say the same twice.
     */
    private var screenInFront = false

    /** [CallActivity] says when it comes to the front and when it leaves. */
    fun screenInFront(context: Context, inFront: Boolean) {
        if (screenInFront == inFront) return
        screenInFront = inFront
        if (keeping) update(context)
    }

    /** Hands the notification's buttons to the call; [KpuiInCallService] calls it when it starts. */
    fun listen(context: Context) {
        val app = context.applicationContext
        val handler: (NotificationResponse) -> Unit = { response ->
            val model = PhoneCalls.model
            when (response.action) {
                ANSWER -> {
                    model.answer()
                    CallActivity.open(app)
                }
                DECLINE -> model.decline()
                HANG_UP -> model.hangUp()
            }
        }
        Kpui.notifications.onResponse(ringing.id, handler)
        Kpui.notifications.onResponse(ongoing.id, handler)
    }

    // A notification Android refuses must never take the call down with the process: Telecom
    // would give the call to the phone's own dialer. Hence every post here is guarded.
    fun update(context: Context) {
        if (!keeping) {
            keeping = true
            val intent = Intent(context, CallKeeper::class.java)
            try {
                if (Build.VERSION.SDK_INT >= 26) context.startForegroundService(intent) else context.startService(intent)
            } catch (e: RuntimeException) {
                keeping = false
            }
            // The keeper posts the first notification itself, with startForeground.
            return
        }
        if (!foreground) return
        // Android drops updates of a notification that come faster than a few a second, and
        // answering a call brings a burst of state changes: the last one, which says the call
        // is answered, was lost and the banner kept offering answer and decline. So only a
        // change of what the notification shows posts it, a short moment after the burst.
        val model = PhoneCalls.model
        if (shows(model) == posted) return
        main.removeCallbacks(post)
        main.postDelayed(post, SETTLE_MILLIS)
    }

    private val main = Handler(Looper.getMainLooper())
    private var posted: String? = null
    private const val SETTLE_MILLIS = 150L
    private val post = Runnable {
        if (!keeping || !foreground) return@Runnable
        val model = PhoneCalls.model
        posted = shows(model)
        // The host catches what Android refuses; the call screen still controls the call.
        hostFor(PhoneCalls.appContext).post(notification())
    }

    /** What the notification depends on; it is posted again only when this changes. */
    private fun shows(model: CallModel): String =
        "${model.phase}|${model.who}|${model.connectedAt}|$screenInFront"

    fun stop(context: Context) {
        if (!keeping) return
        keeping = false
        foreground = false
        posted = null
        main.removeCallbacks(post)
        context.stopService(Intent(context, CallKeeper::class.java))
        hostFor(context).cancel(KEY)
    }

    /** The Android notification for [CallKeeper]'s `startForeground`. */
    fun build(context: Context): android.app.Notification = hostFor(context).build(notification())

    private fun hostFor(context: Context): AppNotifications = host ?: AppNotifications(
        context, PhoneActivity::class.java, smallIcon = R.drawable.ic_phone_notification, open = { CallActivity.intent(context.applicationContext) },
    ).also { host = it }

    /** What the notification shows for the call on the screen. */
    private fun notification(): KpuiNotification {
        val model = PhoneCalls.model
        val isRinging = model.phase == CallPhase.Ringing
        // The quiet channel while the call screen shows the ringing call itself.
        val banner = isRinging && !screenInFront
        val who = model.who
        // Android counts the call's length from here, in its panel, its chip and kpui's bar.
        val goesOn = model.phase == CallPhase.Active || model.phase == CallPhase.Holding
        val connected = model.connectedAt.takeIf { goesOn && it > 0L }
        return KpuiNotification(
            id = KEY,
            channel = if (banner) ringing else ongoing,
            title = who,
            text = model.notice,
            actions = if (isRinging) {
                listOf(NotificationAction(DECLINE, "Decline"), NotificationAction(ANSWER, "Answer"))
            } else {
                listOf(NotificationAction(HANG_UP, "Hang up"))
            },
            style = if (isRinging) {
                NotificationStyle.Call(who, answer = ANSWER, decline = DECLINE)
            } else {
                NotificationStyle.Call(who, hangUp = HANG_UP, since = connected)
            },
            ongoing = true,
            fullScreen = banner,
        )
    }
}

/**
 * Runs in the foreground while there is a call, with the call's notification, so Android keeps
 * the app (and the call's controls) when the call screen is in the background.
 */
class CallKeeper : Service() {
    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        PhoneCalls.appContext = applicationContext
        try {
            val notification = CallNotifier.build(this)
            if (Build.VERSION.SDK_INT >= 30) {
                startForeground(CallNotifier.ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_PHONE_CALL)
            } else {
                startForeground(CallNotifier.ID, notification)
            }
            CallNotifier.foreground = true
            // The call may have changed while the keeper started.
            CallNotifier.update(this)
        } catch (e: RuntimeException) {
            // Android refused the foreground (or the call is already gone): no notification,
            // the call screen remains.
        }
        // Started again after the process went, with no call left: nothing to keep.
        if (PhoneCalls.calls.isEmpty()) stopSelf()
        return START_NOT_STICKY
    }
}
