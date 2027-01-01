package dev.kpui.examples.android

import android.app.Activity
import android.app.role.RoleManager
import android.content.ActivityNotFoundException
import android.content.Intent
import android.media.AudioManager
import android.media.ToneGenerator
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.telecom.PhoneAccountHandle
import android.telecom.TelecomManager
import android.telephony.PhoneNumberFormattingTextWatcher
import android.telephony.TelephonyManager
import android.text.Selection
import android.text.SpannableStringBuilder
import android.view.View
import dev.kpui.examples.apps.contacts.PhoneNumbers
import dev.kpui.examples.apps.messages.Sim
import dev.kpui.examples.apps.phone.PhoneLine
import java.util.Locale

/**
 * The phone app's [PhoneLine] on Android: places calls, formats numbers as the phone's country
 * writes them while they are typed, and plays the dial pad's tones and ticks. [view] gives the
 * view that ticks, which is made after the model.
 */
class AndroidLine(private val activity: Activity, private val view: () -> View) : PhoneLine {
    private val telephony = activity.getSystemService(TelephonyManager::class.java)
    private val audio = activity.getSystemService(AudioManager::class.java)

    private val country: String by lazy {
        PhoneNumbers.country(telephony?.networkCountryIso, telephony?.simCountryIso, Locale.getDefault().country)
    }

    // The system's as-you-type formatter, reached through the watcher that wraps it: it formats
    // the whole text again on every change, which is what a number typed key by key needs.
    private val formatter by lazy { PhoneNumberFormattingTextWatcher(country) }

    private var tones: ToneGenerator? = null

    private val telecom: TelecomManager? get() = activity.getSystemService(TelecomManager::class.java)

    // The accounts behind the SIMs last listed, by the id the model knows them by.
    private var accounts: Map<Int, PhoneAccountHandle> = emptyMap()

    override fun call(number: String, mayCall: Boolean) = call(number, mayCall, null)

    override fun call(number: String, mayCall: Boolean, sim: Int?) =
        place(Uri.fromParts("tel", number, null), mayCall && !isEmergency(number), sim)

    /**
     * The accounts the phone calls with (T6), each SIM one. Reading them takes
     * `READ_PHONE_STATE`, which the default phone app holds through its role; without it there
     * is no choice and the phone's default SIM calls, as before.
     */
    override fun sims(): List<Sim> = try {
        val manager = telecom
        val handles = manager?.callCapablePhoneAccounts.orEmpty()
        val default = manager?.getDefaultOutgoingPhoneAccount("tel")
        val found = LinkedHashMap<Int, PhoneAccountHandle>()
        val sims = handles.mapIndexed { index, handle ->
            // The subscription's id where the phone tells it: it stays when a SIM changes its slot.
            val subscription = if (Build.VERSION.SDK_INT >= 30) telephony?.getSubscriptionId(handle) ?: -1 else -1
            val id = if (subscription >= 0) subscription else handle.id.hashCode()
            found[id] = handle
            val name = manager?.getPhoneAccount(handle)?.label?.toString()?.takeIf { it.isNotBlank() } ?: "SIM ${index + 1}"
            Sim(id, index, name, default = handle == default)
        }
        accounts = found
        sims
    } catch (e: SecurityException) {
        accounts = emptyMap()
        emptyList()
    }

    // Whether the SIM knows a mailbox. A phone that does not let the app ask is taken to have
    // one: the call then says what is missing.
    override val hasVoicemail: Boolean get() = try {
        !telephony?.voiceMailNumber.isNullOrBlank()
    } catch (e: SecurityException) {
        true
    }

    // "voicemail:" is the mailbox of the account the call goes with; the app need not know its number.
    override fun callVoicemail(mayCall: Boolean, sim: Int?) = place(Uri.fromParts("voicemail", "", null), mayCall, sim)

    private fun place(uri: Uri, direct: Boolean, sim: Int?) {
        val account = sim?.let { accounts[it] }
        if (holdsDialerRole()) {
            // The default phone app places every call itself, emergency calls included.
            try {
                val extras = Bundle()
                if (account != null) extras.putParcelable(TelecomManager.EXTRA_PHONE_ACCOUNT_HANDLE, account)
                telecom?.placeCall(uri, extras)
                return
            } catch (e: SecurityException) {
                // Fall through to the dialer below.
            }
        }
        // Other apps may not place emergency calls (ACTION_CALL refuses them): the system's
        // dialer opens with the number, one tap from the call.
        try {
            val intent = Intent(if (direct) Intent.ACTION_CALL else Intent.ACTION_DIAL, uri)
            if (account != null) intent.putExtra(TelecomManager.EXTRA_PHONE_ACCOUNT_HANDLE, account)
            activity.startActivity(intent)
        } catch (e: SecurityException) {
            dial(uri)
        } catch (e: ActivityNotFoundException) {
            dial(uri)
        }
    }

    private fun dial(uri: Uri) {
        // A device without a dialer: a tablet without telephony.
        startOrTell(activity, "This device has no app that makes calls", Intent(Intent.ACTION_DIAL, uri))
    }

    // The default SMS app writes the message until kpui's messages can (S3).
    override fun message(number: String) {
        startOrTell(
            activity, "This device has no app that sends messages",
            Intent(Intent.ACTION_SENDTO, Uri.fromParts("smsto", number, null)),
        )
    }

    override fun isEmergency(number: String): Boolean {
        if (Build.VERSION.SDK_INT >= 29) {
            try {
                return telephony.isEmergencyNumber(number)
            } catch (e: RuntimeException) {
                // No telephony service, or one that refuses: the common list below.
            }
        }
        return super.isEmergency(number)
    }

    override fun formatTyping(typed: String): String {
        if (typed.isEmpty()) return typed
        val text = SpannableStringBuilder(typed)
        Selection.setSelection(text, text.length)
        formatter.afterTextChanged(text)
        return text.toString()
    }

    override fun keyFeedback(key: Char) {
        // Tones as the phone's own dialer plays them: when the setting is on and the phone rings
        // aloud.
        val wanted = Settings.System.getInt(activity.contentResolver, Settings.System.DTMF_TONE_WHEN_DIALING, 1) == 1
        if (!wanted || audio.ringerMode != AudioManager.RINGER_MODE_NORMAL) return
        val tone = when (key) {
            in '0'..'9' -> ToneGenerator.TONE_DTMF_0 + (key - '0')
            '*' -> ToneGenerator.TONE_DTMF_S
            '#' -> ToneGenerator.TONE_DTMF_P
            else -> return
        }
        val generator = tones ?: try {
            ToneGenerator(AudioManager.STREAM_DTMF, TONE_VOLUME).also { tones = it }
        } catch (e: RuntimeException) {
            // The audio system has no tone generator to give right now.
            return
        }
        generator.startTone(tone, TONE_MILLIS)
    }

    /** Lets go of the tone generator; the activity calls it when it is destroyed. */
    fun release() {
        tones?.release()
        tones = null
    }

    /** Whether kpui is the phone's default phone app, which alone may block numbers. */
    fun holdsDialerRole(): Boolean =
        Build.VERSION.SDK_INT >= 29 && activity.getSystemService(RoleManager::class.java).isRoleHeld(RoleManager.ROLE_DIALER)

    private companion object {
        const val TONE_VOLUME = 80
        const val TONE_MILLIS = 150
    }
}
