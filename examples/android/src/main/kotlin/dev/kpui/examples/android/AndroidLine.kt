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
import android.telecom.TelecomManager
import android.telephony.PhoneNumberFormattingTextWatcher
import android.telephony.TelephonyManager
import android.text.Selection
import android.text.SpannableStringBuilder
import android.view.HapticFeedbackConstants
import android.view.View
import dev.kpui.examples.apps.contacts.PhoneNumbers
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
        listOf(telephony?.networkCountryIso, telephony?.simCountryIso, Locale.getDefault().country)
            .firstOrNull { !it.isNullOrEmpty() }!!.uppercase()
    }

    // The system's as-you-type formatter, reached through the watcher that wraps it: it formats
    // the whole text again on every change, which is what a number typed key by key needs.
    private val formatter by lazy { PhoneNumberFormattingTextWatcher(country) }

    private var tones: ToneGenerator? = null

    override fun call(number: String, mayCall: Boolean) {
        val uri = Uri.fromParts("tel", number, null)
        if (holdsDialerRole()) {
            // The default phone app places every call itself, emergency calls included.
            try {
                activity.getSystemService(TelecomManager::class.java).placeCall(uri, Bundle())
                return
            } catch (e: SecurityException) {
                // Fall through to the dialer below.
            }
        }
        // Other apps may not place emergency calls (ACTION_CALL refuses them): the system's
        // dialer opens with the number, one tap from the call.
        val direct = mayCall && !isEmergency(number)
        try {
            activity.startActivity(Intent(if (direct) Intent.ACTION_CALL else Intent.ACTION_DIAL, uri))
        } catch (e: SecurityException) {
            dial(uri)
        } catch (e: ActivityNotFoundException) {
            dial(uri)
        }
    }

    private fun dial(uri: Uri) {
        try {
            activity.startActivity(Intent(Intent.ACTION_DIAL, uri))
        } catch (e: ActivityNotFoundException) {
            // A device without a dialer (a tablet without telephony): nothing can call.
        }
    }

    // The default SMS app writes the message until kpui's messages can (S3).
    override fun message(number: String) {
        try {
            activity.startActivity(Intent(Intent.ACTION_SENDTO, Uri.fromParts("smsto", number, null)))
        } catch (e: ActivityNotFoundException) {
            // No messages app (a tablet without telephony): nothing can write.
        }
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
        view().performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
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

    private fun holdsDialerRole(): Boolean =
        Build.VERSION.SDK_INT >= 29 && activity.getSystemService(RoleManager::class.java).isRoleHeld(RoleManager.ROLE_DIALER)

    private companion object {
        const val TONE_VOLUME = 80
        const val TONE_MILLIS = 150
    }
}
