package dev.kpui.examples.apps

import dev.kpui.*
import dev.kpui.desktop.HeadlessWindow
import dev.kpui.examples.apps.messages.BackupFormatException
import dev.kpui.examples.apps.messages.BackupMessage
import dev.kpui.examples.apps.messages.BackupPart
import dev.kpui.examples.apps.messages.BackupPlatform
import dev.kpui.examples.apps.messages.BackupSink
import dev.kpui.examples.apps.messages.BackupSource
import dev.kpui.examples.apps.messages.MessagePart
import dev.kpui.examples.apps.messages.MessagesModel
import dev.kpui.examples.apps.messages.MessagesScreen
import dev.kpui.examples.apps.messages.MessagesView
import dev.kpui.examples.apps.messages.MmsAddress
import dev.kpui.examples.apps.messages.MmsBox
import dev.kpui.examples.apps.messages.SampleMessages
import dev.kpui.examples.apps.messages.SmsBackupXml
import dev.kpui.examples.apps.messages.SmsBox
import dev.kpui.examples.apps.messages.isoDay
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking

/** S7 of APPS-ROADMAP.md: all messages into one file and back, and the way to another app. */
class MessagesBackupTest {
    private var host: HeadlessWindow? = null
    private val dates = SampleDates()

    @AfterTest
    fun reset() {
        host?.dispose()
    }

    /** Files in memory, read back a few characters at a time to cross every buffer's edge. */
    private class MemoryBackups : BackupPlatform {
        val names = ArrayList<String>()
        val types = ArrayList<String>()
        var written = ""
        var toRead: String? = null
        var cancel = false
        var opened = 0
        var defaultApps = 0

        override suspend fun create(name: String, type: String): BackupSink? {
            if (cancel) return null
            names += name
            types += type
            val out = StringBuilder()
            return object : BackupSink {
                override fun write(text: String) {
                    out.append(text)
                }

                override fun close() {
                    written = out.toString()
                }
            }
        }

        override suspend fun open(): BackupSource? {
            opened++
            return toRead?.let(::source)
        }

        override fun openDefaultApps() {
            defaultApps++
        }
    }

    private fun open(
        store: SampleMessages = SampleMessages(),
        backups: MemoryBackups = MemoryBackups(),
        isDefault: Boolean = true,
    ): Pair<HeadlessWindow, MessagesModel> {
        lateinit var window: HeadlessWindow
        val model = MessagesModel(object : PlatformAsker {
            override suspend fun <A> ask(request: PlatformRequest<A>): A = window.window.ask(request)
            override suspend fun openSettings() {}
        }, store, dates, backups = backups, io = Dispatchers.Unconfined)
        window = HeadlessWindow(390, 800, clock = VirtualClock()) { MessagesView(model) }
        window.answerRequests = { r -> if (r is RoleRequest) isDefault else r.fallback }
        host = window
        model.resume()
        window.advance(0)
        return window to model
    }

    private fun backupOf(store: SampleMessages): String = runBlocking {
        val out = StringBuilder()
        out.append(SmsBackupXml.header(store.backupCount(), dates.now()))
        store.backUp { _, m -> out.append(SmsBackupXml.element(m, dates)) }
        out.append(SmsBackupXml.FOOTER)
        out.toString()
    }

    private fun readAll(xml: String): List<BackupMessage> {
        val out = ArrayList<BackupMessage>()
        SmsBackupXml.read(source(xml)) { out += it }
        return out
    }

    // -----------------------------------------------------------------------------------------
    // The file
    // -----------------------------------------------------------------------------------------

    @Test
    fun messagesComeBackFromTheXmlAsTheyWent() {
        val picture = ByteArray(300) { (it * 7).toByte() }
        val sms = BackupMessage.Sms(
            "+43 664 1234567", "Fish & chips <tonight>?\n\"Yes\" 🎂 \u0001", 1_796_000_000_123L, SmsBox.SENT,
            dateSent = 1_796_000_000_000L, read = true, status = 0, contactName = "Anna",
        )
        val mms = BackupMessage.Mms(
            listOf(
                MmsAddress("+49 160 5550123", MmsAddress.FROM),
                MmsAddress("+43 664 1234567", MmsAddress.TO),
                MmsAddress("+39 347 1234567", MmsAddress.TO),
            ),
            1_796_000_100_000L, MmsBox.INBOX,
            listOf(
                BackupPart("application/smil", "smil.xml", "smil", text = "<smil><body/></smil>"),
                BackupPart("image/jpeg", "lake.jpg", "lake", data = picture),
                BackupPart("text/plain", "text_0.txt", "text_0", text = "Look where we ended up"),
            ),
            read = false, subject = "Saturday", messageId = "m-42",
        )
        val xml = SmsBackupXml.header(2, 0) + SmsBackupXml.element(sms, dates) + SmsBackupXml.element(mms, dates) + SmsBackupXml.FOOTER
        assertTrue("count=\"2\"" in xml)
        // People read the dates and names; a line break stays one, not a space.
        assertTrue("readable_date=\"${isoDay(dates.day(sms.date))}" in xml)
        assertTrue("&#10;" in xml)

        val back = readAll(xml)
        assertEquals(2, back.size)
        assertEquals(sms, back[0])
        val read = assertIs<BackupMessage.Mms>(back[1])
        assertEquals(mms.addresses, read.addresses)
        assertEquals(mms.date, read.date)
        assertEquals(MmsBox.INBOX, read.box)
        assertFalse(read.read)
        assertEquals("Saturday", read.subject)
        assertEquals("m-42", read.messageId)
        assertEquals("+49 160 5550123", read.from)
        assertEquals(listOf("application/smil", "image/jpeg", "text/plain"), read.parts.map { it.contentType })
        assertEquals("<smil><body/></smil>", read.parts[0].text)
        assertContentEquals(picture, read.parts[1].data)
        assertEquals("lake.jpg", read.parts[1].name)
        assertEquals("lake", read.parts[1].contentId)
        assertEquals("Look where we ended up", read.text)
    }

    @Test
    fun aBackupOfSmsBackupAndRestoreIsRead() {
        // As that app writes it: emoji as the two halves Java writes, "null" for what is not
        // there, an MMS's date in milliseconds and its date_sent in seconds, a group's people
        // joined by "~", and a call log element this app does not know.
        val xml = """
            <?xml version='1.0' encoding='UTF-8' standalone='yes' ?>
            <!--File Created By SMS Backup & Restore v10.20.002 on 06/12/2026 12:00:00-->
            <?xml-stylesheet type="text/xsl" href="sms.xsl"?>
            <smses count="4" backup_set="b1" backup_date="1796558400000" type="full">
              <sms protocol="0" address="+4366412345" date="1796550000000" type="1" subject="null" body="Hi &#55357;&#56832; &amp; bye" toa="null" sc_toa="null" service_center="+436640501" read="1" status="-1" locked="0" date_sent="1796549990000" sub_id="1" readable_date="6 Dec 2026 09:40:00" contact_name="Anna" />
              <sms protocol="0" address="+4366412345" date="1796550001000" type="3" body="a draft" read="1" />
              <call number="+4366412345" duration="12" date="1796550002000" type="1" />
              <mms date="1796551000000" rr="null" sub="null" ct_t="application/vnd.wap.multipart.related" read_status="null" seen="1" msg_box="1" address="+4366412345~+4917012345" date_sent="1796550990" m_type="132" read="0" m_id="abc" contact_name="(Unknown)">
                <parts>
                  <part seq="-1" ct="application/smil" name="null" chset="null" cd="null" fn="null" cid="&lt;smil&gt;" cl="smil.xml" ctt_s="null" ctt_t="null" text="&lt;smil /&gt;" />
                  <part seq="0" ct="text/plain" name="null" chset="106" cd="null" fn="null" cid="&lt;text_0&gt;" cl="text_0.txt" ctt_s="null" ctt_t="null" text="Group hello" />
                  <part seq="0" ct="image/png" name="dot.png" chset="null" cd="null" fn="null" cid="&lt;dot&gt;" cl="dot.png" ctt_s="null" ctt_t="null" text="null" data="AAEC/w==" />
                </parts>
                <addrs>
                  <addr address="+4917012345" type="137" charset="106" />
                  <addr address="+4366412345" type="151" charset="106" />
                  <addr address="+4366499999" type="151" charset="106" />
                </addrs>
              </mms>
              <mms date="1796552000000" msg_box="1" m_type="130" address="+4366412345" read="0" />
            </smses>
        """.trimIndent()
        val messages = readAll(xml)
        assertEquals(2, messages.size, "the draft, the call and the unfetched MMS are left out")
        val sms = assertIs<BackupMessage.Sms>(messages[0])
        assertEquals("Hi 😀 & bye", sms.body)
        assertEquals("+4366412345", sms.address)
        assertEquals(1_796_550_000_000L, sms.date)
        assertEquals(1_796_549_990_000L, sms.dateSent)
        assertEquals(SmsBox.INBOX, sms.type)
        val mms = assertIs<BackupMessage.Mms>(messages[1])
        assertEquals(1_796_551_000_000L, mms.date)
        assertEquals(1_796_550_990_000L, mms.dateSent, "seconds become milliseconds")
        assertEquals("+4917012345", mms.from)
        assertEquals(3, mms.addresses.size)
        assertNull(mms.subject)
        assertEquals("Group hello", mms.parts[1].text)
        assertEquals("smil", mms.parts[0].contentId)
        assertContentEquals(byteArrayOf(0, 1, 2, -1), mms.parts[2].data)
        assertNull(mms.parts[2].text)
    }

    @Test
    fun aFileThatIsNoBackupIsRefused() {
        assertFailsWith<BackupFormatException> { readAll("<html><body>Hello</body></html>") }
        assertFailsWith<BackupFormatException> { readAll("just some text") }
        assertFailsWith<BackupFormatException> { readAll("<smses count=\"1\"><mms date=\"1\" msg_box=\"1\"><parts>") }
    }

    @Test
    fun theSampleMessagesGoIntoABackupAndComeBack() {
        val store = SampleMessages()
        val xml = backupOf(store)
        val messages = readAll(xml)
        assertEquals(runBlocking { store.backupCount() }, messages.size)
        // Restoring into the same phone adds nothing.
        val again = runBlocking { store.restore { keep -> SmsBackupXml.read(source(xml)) { keep(it) } } }
        assertEquals(0, again)
        // A phone that lost a message gets it back, in its conversation.
        val lost = SampleMessages()
        runBlocking { lost.delete("s1") }
        val restored = runBlocking { lost.restore { keep -> SmsBackupXml.read(source(xml)) { keep(it) } } }
        assertEquals(1, restored)
        val anna = runBlocking { lost.messages(1) }
        assertTrue(anna.any { it.outgoing && it.text == "Yes! 10 at the market?" })
        assertEquals(runBlocking { SampleMessages().messages(1) }.map { it.text }, anna.map { it.text })
    }

    // -----------------------------------------------------------------------------------------
    // The page
    // -----------------------------------------------------------------------------------------

    @Test
    fun theListMenuLeadsToThePage() {
        val backups = MemoryBackups()
        val (window, model) = open(backups = backups)
        window.click("list-menu")
        window.advance(400)
        window.clickText("Back up and restore")
        window.advance(400)
        assertEquals(MessagesScreen.Backup, model.nav.top)
        assertTrue(window.shows("Switch to another app"))
        window.click("open-default-apps")
        assertEquals(1, backups.defaultApps)
    }

    @Test
    fun aBackupIsSavedWhereTheUserSays() {
        val backups = MemoryBackups()
        val store = SampleMessages()
        val (window, model) = open(store, backups)
        model.showBackup()
        window.advance(400)
        window.click("backup-xml")
        window.advance(0)
        assertNull(model.backupProgress)
        assertEquals(listOf("messages-2026-12-06.xml"), backups.names)
        val count = runBlocking { store.backupCount() }
        assertEquals("Saved $count messages in “messages-2026-12-06.xml”.", model.backupResult)
        window.renderFrame()
        assertTrue(window.shows("Saved $count messages"))
        assertTrue(backups.written.startsWith("<?xml"))
        assertTrue(backups.written.trimEnd().endsWith("</smses>"))
        assertEquals(count, readAll(backups.written).size)
    }

    @Test
    fun aCancelledPickerSavesNothing() {
        val backups = MemoryBackups().apply { cancel = true }
        val (window, model) = open(backups = backups)
        model.showBackup()
        model.backUp()
        window.advance(0)
        assertNull(model.backupProgress)
        assertNull(model.backupResult)
        assertEquals("", backups.written)
    }

    @Test
    fun theTextIsForReading() {
        val backups = MemoryBackups()
        val store = SampleMessages().apply { files["lake"] = byteArrayOf(1, 2, 3) }
        val (window, model) = open(store, backups)
        model.backUp(asText = true)
        window.advance(0)
        assertEquals(listOf("messages-2026-12-06.txt"), backups.names)
        assertEquals(listOf("text/plain"), backups.types)
        val text = backups.written
        assertTrue(text.startsWith("Messages, saved by kpui on 2026-12-06 12:00"))
        assertTrue("== Anna Berg (+49 151 23456789) ==" in text, text)
        assertTrue("You: Yes! 10 at the market?" in text, text)
        assertTrue("Anna Berg: [Picture: lake.jpg] Look where we ended up" in text, text)
        assertTrue("You (not sent): Running out of battery, see you at 6" in text, text)
        assertTrue("Mia Schneider: [Voice message: recording.m4a]" in text, text)
        assertFalse("<sms" in text)
    }

    @Test
    fun aRestoreLeavesOutWhatThePhoneHas() {
        val full = SampleMessages()
        val backups = MemoryBackups().apply { toRead = backupOf(full) }
        val store = SampleMessages()
        runBlocking {
            store.delete("s1")
            store.delete("s9")
        }
        val (window, model) = open(store, backups)
        model.showBackup()
        window.advance(400)
        window.click("restore")
        window.advance(0)
        val total = runBlocking { full.backupCount() }
        assertEquals("Restored 2 messages; the other ${total - 2} were on the phone already.", model.backupResult)
        // Restored once more: nothing is added twice.
        model.restore()
        window.advance(0)
        assertEquals("All $total messages of the backup were on the phone already.", model.backupResult)
        val group = runBlocking { store.messages(3) }
        assertEquals(runBlocking { full.messages(3) }.size, group.size)
        assertTrue(group.any { m -> m.parts.any { it is MessagePart.Audio } })
    }

    @Test
    fun onlyTheDefaultAppRestores() {
        val backups = MemoryBackups().apply { toRead = backupOf(SampleMessages()) }
        val (window, model) = open(backups = backups, isDefault = false)
        model.showBackup()
        window.advance(400)
        assertTrue(window.shows("Make default"))
        model.restore()
        window.advance(0)
        assertEquals(0, backups.opened)
        assertNull(model.backupResult)
    }

    @Test
    fun aBrokenBackupSaysSo() {
        val backups = MemoryBackups().apply { toRead = "<html>not a backup</html>" }
        val (window, model) = open(backups = backups)
        model.restore()
        window.advance(0)
        assertEquals("This file is not a backup of messages.", model.backupResult)
        assertNull(model.backupProgress)
    }
}

/** [text] as a backup file that hands out at most seven characters a read. */
private fun source(text: String): BackupSource = object : BackupSource {
    private var at = 0

    override fun read(buffer: CharArray): Int {
        if (at >= text.length) return -1
        val n = minOf(7, buffer.size, text.length - at)
        text.toCharArray(buffer, 0, at, at + n)
        at += n
        return n
    }

    override fun close() {}
}
