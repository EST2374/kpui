package dev.kpui.examples.android

import android.app.Application
import android.net.Uri
import android.provider.Telephony
import dev.kpui.examples.apps.messages.BackupMessage
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlinx.coroutines.runBlocking
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

/**
 * When a conversation's last message came, where the phone's threads say when something was last
 * written into them instead (docs/ANDROID-TESTING.md). That the real provider stamps them so, and
 * picks each conversation's newest message when asked, was looked up on an emulator.
 */
@RunWith(RobolectricTestRunner::class)
class ConversationTimesTest {
    private val app: Application = RuntimeEnvironment.getApplication()
    private val sms = Tables.at("sms")
    private val mms = Tables.at("mms")
    private val phone = Tables.at("mms-sms")
    private val threads = Uri.parse("content://mms-sms/conversations?simple=true")
    private val store = AndroidMessages(app, AndroidContacts(app))

    private fun thread(id: Long, date: Long, snippet: String?) =
        mapOf("_id" to id, "date" to date, "recipient_ids" to "$id", "snippet" to snippet, "has_attachment" to 0, "message_count" to 1)

    private fun newest(thread: Long, at: Long, body: String?, subject: String? = null) =
        mapOf("thread_id" to thread, "normalized_date" to at, "body" to body, "sub" to subject)

    private fun listed() = runBlocking { store.conversations() }.map { Triple(it.id, it.at, it.snippet) }

    @Test
    fun aRestoredConversationHasItsMessagesTimeAndPlace() {
        // Both as the phone leaves them: the first was restored at NOW, the older of its messages last.
        phone.put(threads, thread(1, NOW, "An older one"), thread(2, NOON + 400, "See you at noon"))
        phone.put(Telephony.MmsSms.CONTENT_CONVERSATIONS_URI, newest(1, MIDNIGHT, "Good night"), newest(2, NOON, "See you at noon"))
        assertEquals(listOf(Triple(2L, NOON, "See you at noon"), Triple(1L, MIDNIGHT, "Good night")), listed())
        // The threads, and one question for the newest messages, however many conversations there are.
        assertEquals(2, phone.asked.count { it == "/conversations" })
        assertEquals(1, sms.asked.count { it == "/" || it.isEmpty() }, "only the unread ones are counted")
    }

    @Test
    fun aRestoredPictureIsNoChatMessageAndALaterOneIs() {
        phone.put(threads, thread(1, MIDNIGHT, "Good night"), thread(2, NOON, null))
        phone.put(Telephony.MmsSms.CONTENT_CONVERSATIONS_URI, newest(1, MIDNIGHT, "Good night"), newest(2, MIDNIGHT, "Hello"))
        // The phone stamps what is written into with the time of writing, and a picture has no words.
        sms.whenInserted = { phone.put(threads, thread(1, NOW, null), thread(2, NOON, null)) }
        val stored = runBlocking {
            store.restore { keep -> keep(BackupMessage.Sms("+4915123456789", "An older one", MIDNIGHT - 1000, Telephony.Sms.MESSAGE_TYPE_INBOX)) }
        }
        assertEquals(1, stored)
        // The second was left alone: a chat message came there at noon, and the list says so.
        assertEquals(listOf(Triple(2L, NOON, ""), Triple(1L, MIDNIGHT, "Good night")), listed())

        // Now one comes in the first too.
        phone.put(threads, thread(1, NOW + 120_000, null), thread(2, NOON, null))
        assertEquals(listOf(Triple(1L, NOW + 120_000, ""), Triple(2L, NOON, "")), listed())
    }

    @Test
    fun aPhoneThatDoesNotSayTheNewestMessagesIsReadAsBefore() {
        phone.put(threads, thread(1, NOON, "See you at noon"))
        assertEquals(listOf(Triple(1L, NOON, "See you at noon")), listed())
    }

    private companion object {
        const val MIDNIGHT = 1_798_758_390_000L
        const val NOON = MIDNIGHT + 12 * 3_600_000L
        const val NOW = MIDNIGHT + 20 * 3_600_000L
    }
}
