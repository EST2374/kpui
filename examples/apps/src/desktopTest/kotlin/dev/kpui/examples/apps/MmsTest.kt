package dev.kpui.examples.apps

import dev.kpui.examples.apps.messages.MmsDeliveryReport
import dev.kpui.examples.apps.messages.MmsNotice
import dev.kpui.examples.apps.messages.MmsPart
import dev.kpui.examples.apps.messages.MmsPdu
import dev.kpui.examples.apps.messages.OwnNumber
import dev.kpui.examples.apps.messages.mmsConversation
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The MMS PDUs of APPS-ROADMAP.md, S4: what the phone sends and what it reads. */
class MmsTest {
    /** Bytes written as a PDU is laid out in OMA-TS-MMS_ENC, for messages built by hand. */
    private class Bytes {
        private val out = ArrayList<Byte>()
        fun b(vararg values: Int) = apply { for (v in values) out += v.toByte() }
        fun text(s: String) = apply { for (x in s.encodeToByteArray()) out += x; out += 0 }
        fun raw(bytes: ByteArray) = apply { for (x in bytes) out += x }
        fun uintvar(v: Int) = apply {
            if (v >= 128) b(0x80 or (v shr 7))
            b(v and 0x7F)
        }
        val size get() = out.size
        fun array() = out.toByteArray()
    }

    private val jpeg = ByteArray(300) { (it * 7).toByte() }

    // An M-Retrieve.conf as a network hands over a group message: a SMIL layout, a picture and
    // a text, with the headers in the order phones send them.
    private fun retrieved(): ByteArray {
        val subject = "Grüße".encodeToByteArray()
        val from = "+436641234567/TYPE=PLMN"
        val text = "Bis Sonntag 🎂".encodeToByteArray()
        val smil = "<smil><body><par><img src=\"cake.jpg\"/></par></body></smil>".encodeToByteArray()
        val pdu = Bytes()
            .b(0x8C, 0x84) // X-Mms-Message-Type: m-retrieve-conf
            .b(0x98).text("tid-42") // X-Mms-Transaction-Id
            .b(0x8D, 0x92) // X-Mms-MMS-Version: 1.2
            .b(0x8B).text("msg-0001@mmsc") // Message-ID
            .b(0x85, 0x04, 0x67, 0x1E, 0x5A, 0x00) // Date: 0x671E5A00 seconds
            .b(0x89, from.length + 2, 0x80).text(from) // From: address-present
            .b(0x97).text("+436649876543/TYPE=PLMN") // To
            .b(0x97).text("+4367612345678/TYPE=PLMN") // To
            .b(0x96, subject.size + 2, 0xEA).raw(subject).b(0) // Subject: UTF-8
            .b(0x8A, 0x80) // X-Mms-Message-Class: personal
            .b(0x8F, 0x81) // X-Mms-Priority: normal
            .b(0x99, 0x80) // X-Mms-Retrieve-Status: ok
        // Content-Type: multipart.related; type="application/smil"; start="<smil>"
        val type = Bytes().b(0xB3).b(0x89).text("application/smil").b(0x8A).text("<smil>")
        pdu.b(0x84, type.size).raw(type.array())
        pdu.uintvar(3)
        // The layout: its type as text, a Content-ID.
        val smilHeaders = Bytes().text("application/smil").b(0xC0, 0x22).text("<smil>")
        pdu.uintvar(smilHeaders.size).uintvar(smil.size).raw(smilHeaders.array()).raw(smil)
        // The picture: image/jpeg with a name, a Content-Location and a Content-ID.
        val jpegType = Bytes().b(0x9E, 0x85).text("cake.jpg")
        val jpegHeaders = Bytes().b(jpegType.size).raw(jpegType.array()).b(0x8E).text("cake.jpg").b(0xC0, 0x22).text("<cake>")
        pdu.uintvar(jpegHeaders.size).uintvar(jpeg.size).raw(jpegHeaders.array()).raw(jpeg)
        // The text: text/plain in UTF-8, and a header this reader does not know (textual).
        val textType = Bytes().b(0x83, 0x81, 0xEA)
        val textHeaders = Bytes().b(textType.size).raw(textType.array()).text("X-Kind").text("note").b(0x8E).text("text_0.txt")
        pdu.uintvar(textHeaders.size).uintvar(text.size).raw(textHeaders.array()).raw(text)
        return pdu.array()
    }

    @Test
    fun readsAFetchedGroupMessage() {
        val message = assertNotNull(MmsPdu.parseRetrieved(retrieved()))
        assertTrue(message.retrieved)
        assertEquals("+436641234567", message.from)
        assertEquals(listOf("+436649876543", "+4367612345678"), message.to)
        assertEquals(0x671E5A00L, message.date)
        assertEquals("Grüße", message.subject)
        assertEquals("msg-0001@mmsc", message.messageId)
        assertEquals("tid-42", message.transactionId)
        assertEquals("application/vnd.wap.multipart.related", message.contentType)
        assertEquals(listOf("application/smil", "image/jpeg", "text/plain"), message.parts.map { it.contentType })
        val (smil, picture, text) = message.parts
        assertTrue(smil.layout)
        assertEquals("smil", smil.contentId)
        assertEquals("cake.jpg", picture.name)
        assertEquals("cake", picture.contentId)
        assertContentEquals(jpeg, picture.data)
        assertEquals(106, text.charset)
        assertEquals("text_0.txt", text.name)
        assertEquals("Bis Sonntag 🎂", message.text)
    }

    @Test
    fun aMessageCutShortKeepsTheWholeParts() {
        val whole = retrieved()
        // Cut in the middle of the text part: the layout and the picture stay.
        val cut = MmsPdu.parseRetrieved(whole.copyOf(whole.size - 4))
        assertEquals(listOf("application/smil", "image/jpeg"), assertNotNull(cut).parts.map { it.contentType })
        // Cut anywhere: never an exception.
        for (size in 0 until whole.size step 7) MmsPdu.parseRetrieved(whole.copyOf(size))
        // Another PDU type is not a fetched message.
        assertNull(MmsPdu.parseRetrieved(MmsPdu.notifyResponse("t")))
    }

    @Test
    fun aLengthThatPointsBackwardsEndsTheReadingAndDoesNotRepeatIt() {
        // A five-byte Uintvar whose 35 bits come out as −2 in an Int: taken as the length of a
        // header's value, it sends the reader back to that header, for ever. Anyone can send
        // such a notification by SMS.
        val backwards = byteArrayOf(0xFF.toByte(), 0x1F, 0x8F.toByte(), 0xFF.toByte(), 0xFF.toByte(), 0xFF.toByte(), 0x7E)
        fun pdu(type: Int) = byteArrayOf(0x8C.toByte(), type.toByte()) + backwards
        val done = java.util.concurrent.CountDownLatch(1)
        val results = ArrayList<Any?>()
        val reader = Thread {
            results += MmsNotice.parse(pdu(0x82))
            results += MmsPdu.parseRetrieved(pdu(0x84))
            results += MmsDeliveryReport.parse(pdu(0x86))
            done.countDown()
        }
        reader.isDaemon = true
        reader.start()
        assertTrue(done.await(10, java.util.concurrent.TimeUnit.SECONDS), "the reader came to an end")
        assertEquals(listOf<Any?>(null, null, null), results, "what breaks the encoding is no message")
        // A value of 31 bytes or more has its length as a Uintvar, and is skipped from where
        // that ends: the header after a long one the app does not know is read.
        val long = byteArrayOf(0x8C.toByte(), 0x84.toByte(), 0xFF.toByte(), 0x1F, 40) + ByteArray(40) { 0x41 } +
            byteArrayOf(0x96.toByte(), 'H'.code.toByte(), 'i'.code.toByte(), 0)
        assertEquals("Hi", assertNotNull(MmsPdu.parseRetrieved(long)).subject)
        // A part whose lengths are the largest there are (and add up to a small number again)
        // runs past the end like any other: the parts before it stay.
        val huge = byteArrayOf(0x87.toByte(), 0xFF.toByte(), 0xFF.toByte(), 0xFF.toByte(), 0x7F)
        val mixed = byteArrayOf(0x8C.toByte(), 0x84.toByte(), 0x84.toByte(), 0xA3.toByte())
        val onePart = byteArrayOf(0x02, 0x01, 0x02, 0x83.toByte(), 'h'.code.toByte(), 'i'.code.toByte())
        val message = assertNotNull(MmsPdu.parseRetrieved(mixed + onePart + huge + huge))
        assertEquals(listOf("text/plain"), message.parts.map { it.contentType })
        assertEquals("hi", message.text)
    }

    @Test
    fun aSentMessageReadsBackAsItWasBuilt() {
        val picture = MmsPart("image/jpeg", jpeg, "IMG_2041.jpg")
        val parts = MmsPdu.slides("Look 🙂", listOf(picture))
        val pdu = MmsPdu.sendRequest("T19a", listOf("0664 987 65 43", "+43 676 1234-5678", "anna@example.org"), parts, subject = "Ausflug", date = 1_800_000_000)
        assertEquals(0x80, MmsPdu.typeOf(pdu))
        val read = assertNotNull(MmsPdu.parseSendRequest(pdu))
        // Numbers go without spaces; the network fills in the sender.
        assertEquals(listOf("06649876543", "+4367612345678", "anna@example.org"), read.to)
        assertEquals("", read.from)
        assertEquals("Ausflug", read.subject)
        assertEquals(1_800_000_000L, read.date)
        assertEquals("application/vnd.wap.multipart.related", read.contentType)
        // The layout first, then the picture under a name of its own, then the text.
        assertEquals(listOf("application/smil", "image/jpeg", "text/plain"), read.parts.map { it.contentType })
        val smil = read.parts[0].text
        assertTrue("""<img src="image0.jpg"""" in smil, smil)
        assertTrue("""<text src="text_0.txt"""" in smil, smil)
        assertEquals("image0.jpg", read.parts[1].name)
        assertEquals("image0", read.parts[1].contentId)
        assertContentEquals(jpeg, read.parts[1].data)
        assertEquals("Look 🙂", read.text)
    }

    @Test
    fun largePartsAndNonAsciiSubjectsKeepTheirLengths() {
        val big = ByteArray(300_000) { (it % 251).toByte() }
        val parts = MmsPdu.slides("", listOf(MmsPart("image/png", big, "a.png")))
        val pdu = MmsPdu.sendRequest("T1", listOf("+436641234567"), parts, subject = "Grüße aus Wien")
        val read = assertNotNull(MmsPdu.parseSendRequest(pdu))
        assertEquals("Grüße aus Wien", read.subject)
        assertContentEquals(big, read.parts.single { it.contentType == "image/png" }.data)
        // No text: the layout shows the picture alone.
        assertEquals(2, read.parts.size)
    }

    @Test
    fun aTextAloneHasNoPictureInItsLayout() {
        val parts = MmsPdu.slides("Hallo zusammen", emptyList())
        val read = assertNotNull(MmsPdu.parseSendRequest(MmsPdu.sendRequest("T2", listOf("1", "2"), parts)))
        assertEquals("Hallo zusammen", read.text)
        assertFalse("<img" in read.parts[0].text)
    }

    @Test
    fun theAnswersToTheNetworkAreTheBytesTheSpecSays() {
        // Type, transaction, version, X-Mms-Status: retrieved, X-Mms-Report-Allowed: no.
        assertContentEquals(
            byteArrayOf(0x8C.toByte(), 0x83.toByte(), 0x98.toByte(), 'T'.code.toByte(), '7'.code.toByte(), 0, 0x8D.toByte(), 0x92.toByte(), 0x95.toByte(), 0x81.toByte(), 0x91.toByte(), 0x81.toByte()),
            MmsPdu.notifyResponse("T7"),
        )
        assertContentEquals(
            byteArrayOf(0x8C.toByte(), 0x85.toByte(), 0x98.toByte(), 'x'.code.toByte(), 0, 0x8D.toByte(), 0x92.toByte(), 0x91.toByte(), 0x80.toByte()),
            MmsPdu.acknowledge("x", reportAllowed = true),
        )
    }

    @Test
    fun readsTheNetworksAnswerToASentMessage() {
        val ok = Bytes().b(0x8C, 0x81).b(0x98).text("T19a").b(0x8D, 0x92).b(0x92, 0x80).b(0x8B).text("0123ABC").array()
        val confirmation = assertNotNull(MmsPdu.parseSendConfirmation(ok))
        assertTrue(confirmation.ok)
        assertEquals("0123ABC", confirmation.messageId)
        assertEquals("T19a", confirmation.transactionId)
        // A permanent error (sending address unresolved), with the network's words.
        val refused = Bytes().b(0x8C, 0x81).b(0x98).text("T2").b(0x8D, 0x92).b(0x92, 0xE2).b(0x93).text("No such number").array()
        val no = assertNotNull(MmsPdu.parseSendConfirmation(refused))
        assertFalse(no.ok)
        assertEquals("No such number", no.text)
        assertNull(MmsPdu.parseSendConfirmation(MmsPdu.notifyResponse("T")))
    }

    @Test
    fun readsTheNetworksReportOnADeliveredMessage() {
        // Message-Type m-delivery-ind, Message-ID, Date, X-Mms-Status: retrieved.
        val report = Bytes()
            .b(0x8C, 0x86)
            .b(0x98).text("tid")
            .b(0x8D, 0x92)
            .b(0x8B).text("0123ABC@mmsc")
            .b(0x85, 0x04, 0x67, 0x1E, 0x5A, 0x00)
            .b(0x95, 0x81)
            .array()
        val read = assertNotNull(MmsDeliveryReport.parse(report))
        assertEquals("0123ABC@mmsc", read.messageId)
        assertTrue(read.retrieved)
        assertEquals(0x671E5A00L, read.date)
        // The other phone did not get it: expired. The bubble says nothing new.
        val expired = Bytes().b(0x8C, 0x86).b(0x8B).text("x").b(0x95, 0x80).array()
        assertFalse(assertNotNull(MmsDeliveryReport.parse(expired)).retrieved)
        // Anything else that arrives as a WAP push is no report.
        assertNull(MmsDeliveryReport.parse(MmsPdu.notifyResponse("T")))
        // A PDU cut short is not one.
        assertNull(MmsDeliveryReport.parse(report.copyOf(4)))
    }

    @Test
    fun aSentMessageAsksForItsDeliveryReport() {
        val asking = MmsPdu.sendRequest("T1", listOf("+436641234567"), MmsPdu.slides("", emptyList()), deliveryReport = true)
        assertTrue(assertNotNull(MmsPdu.parseSendRequest(asking)).deliveryReport)
        val quiet = MmsPdu.sendRequest("T2", listOf("+436641234567"), MmsPdu.slides("", emptyList()))
        assertFalse(assertNotNull(MmsPdu.parseSendRequest(quiet)).deliveryReport)
    }

    @Test
    fun aVoiceMessageAndAVideoGoInTheirLayout() {
        val sound = MmsPart("audio/mp4", ByteArray(50), "voice.m4a")
        // Sounds alone have no layout: every phone plays them one after the other.
        val mixed = MmsPdu.slides("", listOf(sound))
        val read = assertNotNull(MmsPdu.parseSendRequest(MmsPdu.sendRequest("T1", listOf("1"), mixed)))
        assertEquals("application/vnd.wap.multipart.mixed", read.contentType)
        assertEquals(listOf("audio/mp4"), read.parts.map { it.contentType })
        assertEquals("audio0.m4a", read.parts[0].name)
        // A video shows on a slide, like a picture does.
        val clip = MmsPart("video/mp4", ByteArray(60), "clip.mp4")
        val shown = MmsPdu.slides("Look", listOf(clip))
        val readShown = assertNotNull(MmsPdu.parseSendRequest(MmsPdu.sendRequest("T2", listOf("1"), shown)))
        assertEquals(listOf("application/smil", "video/mp4", "text/plain"), readShown.parts.map { it.contentType })
        assertTrue("""<video src="video0.mp4"""" in readShown.parts[0].text, readShown.parts[0].text)
        assertTrue("""<text src="text_0.txt"""" in readShown.parts[0].text, readShown.parts[0].text)
        // A picture and a recording go together: the layout shows the picture, the sound rides along.
        val both = MmsPdu.slides("Hi", listOf(MmsPart("image/jpeg", jpeg, "p.jpg"), sound))
        val readBoth = assertNotNull(MmsPdu.parseSendRequest(MmsPdu.sendRequest("T3", listOf("1"), both)))
        assertEquals(listOf("application/smil", "image/jpeg", "audio/mp4", "text/plain"), readBoth.parts.map { it.contentType })
    }

    @Test
    fun aConversationIsTheOthersOfAMessage() {
        val me = "+43 664 9876543"
        // A message to this phone alone is the conversation with its sender.
        assertEquals(listOf("+436641234567"), mmsConversation("+436641234567", listOf("+436649876543"), emptyList(), listOf(me)))
        assertEquals(listOf("+436641234567"), mmsConversation("+436641234567", listOf("+436649876543"), emptyList(), emptyList()))
        // A group: the sender and everyone else, this phone left out even as written at home.
        assertEquals(
            listOf("+436641234567", "+4367612345678"),
            mmsConversation("+436641234567", listOf("06649876543", "+4367612345678"), emptyList(), listOf(me)),
        )
        // Not knowing its own number, the phone keeps everyone of a group.
        assertEquals(3, mmsConversation("+436641234567", listOf("06649876543", "+4367612345678"), emptyList(), emptyList()).size)
        // One person twice (in To and Cc, written two ways) is one.
        assertEquals(
            listOf("+436641234567", "+4367612345678"),
            mmsConversation("+436641234567", listOf("+4367612345678", me), listOf("0676 12345678"), listOf(me)),
        )
    }

    @Test
    fun thePhoneLearnsItsNumberOnceTwoSendersNamedIt() {
        val me = "+436649876543"
        // A message for this phone alone names it in To; one sender is not yet enough, as a
        // message the phone got as Bcc names someone else there.
        val once = OwnNumber().learn("+436641234567", listOf("$me/TYPE=PLMN"), emptyList())
        assertNull(once.number)
        // The same sender again proves nothing new.
        assertNull(once.learn("+436641234567", listOf(me), emptyList()).number)
        val twice = once.learn("0676 1112223", listOf(me), emptyList())
        assertEquals(me, twice.number)
        // A group's To is everyone, any of whom could be this phone: nothing is learned.
        assertEquals(OwnNumber(), OwnNumber().learn("+436641234567", listOf(me, "+4367612345678"), emptyList()))
        // The sender is the other phone, never this one; an e-mail address or a short code is no number.
        assertEquals(OwnNumber(), OwnNumber().learn("+436641234567", listOf("+436641234567"), emptyList()))
        assertEquals(OwnNumber(), OwnNumber().learn("news@example.org", listOf("news@example.org"), emptyList()))
        assertEquals(OwnNumber(), OwnNumber().learn("+436641234567", listOf("6245"), emptyList()))
        // A wrong first guess, a Bcc from two senders of a list, gives way to the number more senders named.
        var guess = OwnNumber()
        for (sender in listOf("+4366411111111", "+4366422222222")) guess = guess.learn(sender, listOf("+4369912345678"), emptyList())
        assertEquals("+4369912345678", guess.number)
        for (sender in listOf("+4366433333333", "+4366444444444")) guess = guess.learn(sender, listOf(me), emptyList())
        assertEquals("+4369912345678", guess.number, "a tie keeps the number taken")
        guess = guess.learn("+4366455555555", listOf(me), emptyList())
        assertEquals(me, guess.number)
        // What it learned is kept as text in the settings, and read back the same.
        assertEquals(guess, OwnNumber.parse(guess.lines()))
    }

    @Test
    fun textsInOtherCharsetsAreRead() {
        assertEquals("Grüße", MmsPart("text/plain", byteArrayOf(0x47, 0x72, 0xFC.toByte(), 0xDF.toByte(), 0x65), charset = 4).text)
        assertEquals("Hi", MmsPart("text/plain", byteArrayOf(0, 0x48, 0, 0x69), charset = 1000).text)
        assertEquals("Hi", MmsPart("text/plain", byteArrayOf(0xFF.toByte(), 0xFE.toByte(), 0x48, 0, 0x69, 0), charset = 1015).text)
        // No charset: US-ASCII, read as UTF-8.
        assertEquals("ok", MmsPart("text/plain", "ok".encodeToByteArray()).text)
    }
}
