package dev.kpui.examples.android

import android.app.Application
import android.app.NotificationManager
import android.app.role.RoleManager
import android.content.Intent
import android.net.Uri
import android.provider.Telephony
import dev.kpui.ExperimentalKpuiApi
import dev.kpui.examples.android.shared.R
import dev.kpui.examples.apps.SaidException
import dev.kpui.examples.apps.messages.Attachment
import dev.kpui.examples.apps.messages.MessageArrival
import dev.kpui.examples.apps.messages.MessageNotifier
import dev.kpui.examples.apps.messages.SmsPart
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import android.app.Notification as SystemNotification

/**
 * What the messages say when the phone's own messages or the radio do not take one: an error for
 * whoever sends, a notification for what came in. That a real provider refuses, and what the radio
 * reports later, are the phone's (docs/ANDROID-TESTING.md).
 */
@OptIn(ExperimentalKpuiApi::class)
@RunWith(RobolectricTestRunner::class)
class MessagesNotTakenTest {
    private val app: Application = RuntimeEnvironment.getApplication()
    private val notifications = shadowOf(app.getSystemService(NotificationManager::class.java))
    private val sms = Tables.at("sms")
    private val mms = Tables.at("mms")

    private fun beDefault() = shadowOf(app.getSystemService(RoleManager::class.java)).addHeldRole(RoleManager.ROLE_SMS)

    @Test
    fun aTextTheProviderRefusesIsAnErrorAndDoesNotGo() {
        beDefault()
        sms.takesNothing = true
        assertFailsWith<SaidException> { SmsSending.send(app, "+4915123456789", "Hello") }
        sms.takesNothing = false
        sms.refusal = SecurityException("not the default app")
        assertFailsWith<SaidException> { SmsSending.send(app, "+4915123456789", "Hello") }
        assertEquals(emptyList(), sms.inserted)

        // Taken, it is in the outbox, whatever the radio says then.
        sms.refusal = null
        assertNotNull(SmsSending.send(app, "+4915123456789", "Hello"))
        assertEquals("Hello", sms.inserted.single().second.getAsString(Telephony.Sms.BODY))
    }

    @Test
    fun aTextTheRadioRefusesIsAnErrorOnlyWhereNothingElseHasIt() {
        // Beside the phone's own app kpui keeps nothing of it. The simulated phone sends no SMS at all.
        assertFailsWith<SaidException> { SmsSending.send(app, "+4915123456789", "Hello") }
        // As the default app the text is in the outbox by then, and fails there.
        beDefault()
        assertNotNull(SmsSending.send(app, "+4915123456789", "Hello"))
        assertEquals(1, sms.inserted.size)
    }

    @Test
    fun aVoiceMessageTheProviderRefusesIsAnErrorAndNotNothingLeftOut() {
        beDefault()
        val voice = File(app.cacheDir, "voice.m4a").apply { writeBytes(ByteArray(2_000)) }
        val attachments = listOf(Attachment(Uri.fromFile(voice).toString(), "audio/mp4", "voice.m4a", voice.length()))
        mms.takesNothing = true
        assertFailsWith<SaidException> { MmsTransport.send(app, 1, listOf("+4915123456789"), "", attachments) }
        mms.takesNothing = false
        mms.refusal = SecurityException("not the default app")
        assertFailsWith<SaidException> { MmsTransport.send(app, 1, listOf("+4915123456789"), "", attachments) }
        assertTrue(voice.exists())
    }

    @Test
    fun anIncomingTextTheProviderRefusesIsInANotification() {
        beDefault()
        sms.takesNothing = true
        val store = AndroidMessages(app, AndroidContacts(app))
        val host = AppNotifications(app, MessagesActivity::class.java, R.drawable.ic_messages_notification, open = { MessagesActivity.intent(app) })
        val arrival = MessageArrival(store, MessageNotifier(store, host)) { 1_765_022_400_000 }
        assertFailsWith<IllegalStateException> { runBlocking { arrival.sms(listOf(SmsPart("+4915123456789", "The key is under the pot", 1_765_022_400_000))) } }
        val shown = notifications.allNotifications.single()
        assertEquals("+4915123456789", shown.extras.getCharSequence(SystemNotification.EXTRA_TITLE).toString())
        assertEquals("The key is under the pot", shown.extras.getCharSequence(SystemNotification.EXTRA_TEXT).toString())
        assertTrue(shown.flags and SystemNotification.FLAG_ONGOING_EVENT != 0)
    }

    @Test
    fun aQuickReplyToACallThatIsNotTakenIsInANotification() {
        beDefault()
        sms.takesNothing = true
        val intent = Intent("android.intent.action.RESPOND_VIA_MESSAGE", Uri.parse("smsto:+4915123456789")).putExtra(Intent.EXTRA_TEXT, "Can't talk now")
        Robolectric.buildService(RespondViaMessageService::class.java, intent).create().startCommand(0, 1)
        val shown = notifications.allNotifications.single()
        assertEquals("Not sent to +4915123456789", shown.extras.getCharSequence(SystemNotification.EXTRA_TITLE).toString())
        val messages = SystemNotification.MessagingStyle.Message.getMessagesFromBundleArray(shown.extras.getParcelableArray(SystemNotification.EXTRA_MESSAGES))
        assertEquals("Can't talk now", messages.first().text.toString())
    }
}
