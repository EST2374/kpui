package dev.kpui.examples.apps

import dev.kpui.examples.apps.messages.MmsPart
import dev.kpui.examples.apps.messages.MmsPdu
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
    fun textsInOtherCharsetsAreRead() {
        assertEquals("Grüße", MmsPart("text/plain", byteArrayOf(0x47, 0x72, 0xFC.toByte(), 0xDF.toByte(), 0x65), charset = 4).text)
        assertEquals("Hi", MmsPart("text/plain", byteArrayOf(0, 0x48, 0, 0x69), charset = 1000).text)
        assertEquals("Hi", MmsPart("text/plain", byteArrayOf(0xFF.toByte(), 0xFE.toByte(), 0x48, 0, 0x69, 0), charset = 1015).text)
        // No charset: US-ASCII, read as UTF-8.
        assertEquals("ok", MmsPart("text/plain", "ok".encodeToByteArray()).text)
    }
}
