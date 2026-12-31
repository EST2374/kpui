package dev.kpui

import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** What [BusClient] writes and reads; the real bus is met in the hosts' own tests. */
class BusTest {
    private fun hex(text: String) = text.filter { !it.isWhitespace() }.chunked(2).map { it.toInt(16).toByte() }.toByteArray()

    // The same call as GLib writes it (Gio.DBusMessage.to_blob), the low byte first and the high byte first.
    private val lowFirst = hex(
            "6c01000184000000090000009f00000001016f001e0000002f6f72672f667265656465736b746f702f4e6f7469666963" +
            "6174696f6e730000020173001d0000006f72672e667265656465736b746f702e4e6f74696669636174696f6e73000000" +
            "060173001d0000006f72672e667265656465736b746f702e4e6f74696669636174696f6e73000000080167000d737573" +
            "73736173617b73767d6900000000000003017300060000004e6f74696679000003000000546565000700000000000000" +
            "00000000070000004772c3bcc39f65000000000000000000150000000700000064656661756c7400040000004f70656e" +
            "000000003700000007000000757267656e637900017900010a000000696d6167652d6461746100062869696179290000" +
            "01000000020000000300000001020300ffffffff",
    )
    private val highFirst = hex(
            "4201000100000084000000090000009f01016f000000001e2f6f72672f667265656465736b746f702f4e6f7469666963" +
            "6174696f6e730000020173000000001d6f72672e667265656465736b746f702e4e6f74696669636174696f6e73000000" +
            "060173000000001d6f72672e667265656465736b746f702e4e6f74696669636174696f6e73000000080167000d737573" +
            "73736173617b73767d6900000000000003017300000000064e6f74696679000000000003546565000000000700000000" +
            "00000000000000074772c3bcc39f65000000000000000000000000150000000764656661756c7400000000044f70656e" +
            "000000000000003700000007757267656e637900017900010000000a696d6167652d6461746100062869696179290000" +
            "00000001000000020000000301020300ffffffff",
    )

    private val picture = byteArrayOf(1, 2, 3)
    private val call = BusMessage(
        BusMessage.CALL, "/org/freedesktop/Notifications", "org.freedesktop.Notifications", "Notify", destination = "org.freedesktop.Notifications",
        signature = "susssasa{sv}i",
        args = listOf(
            "Tee", 7L, "", "Grüße", "", listOf("default", "Open"),
            mapOf("urgency" to BusVariant("y", 1.toByte()), "image-data" to BusVariant("(iiay)", listOf(1, 2, picture))), -1,
        ),
    )

    /** GLib has the header's fields in another order, which is free; the rest is the same byte for byte. */
    @Test
    fun aCallIsWrittenAsGLibWritesIt() {
        val written = call.encode(9L)
        assertEquals(lowFirst.size, written.size)
        // Up to the length of the fields, which counts the gaps between them.
        assertContentEquals(lowFirst.copyOfRange(0, 12), written.copyOfRange(0, 12))
        assertContentEquals(lowFirst.copyOfRange(lowFirst.size - 0x84, lowFirst.size), written.copyOfRange(written.size - 0x84, written.size))
    }

    @Test
    fun aCallOfGLibsIsReadInBothOrdersOfBytes() {
        for (bytes in listOf(lowFirst, highFirst)) {
            assertEquals(bytes.size, BusMessage.lengthOf(bytes, 0, bytes.size))
            val read = BusMessage.decode(bytes, 0, bytes.size)
            assertEquals(listOf<Any?>(call.path, call.face, call.member, call.destination, call.signature, 9L), listOf(read.path, read.face, read.member, read.destination, read.signature, read.serial))
            assertEquals(call.args.take(6), read.args.take(6))
            assertEquals(-1, read.args[7])
            val hints = read.args[6] as Map<*, *>
            assertEquals(BusVariant("y", 1.toByte()), hints["urgency"])
            assertContentEquals(picture, ((hints["image-data"] as BusVariant).value as List<*>)[2] as ByteArray)
        }
    }

    @Test
    fun everyTypeComesBackAsItWent() {
        val signature = "ybnqiuxtdsoga(is)a{sv}ayaaiv"
        val args = listOf(
            7.toByte(), true, -5, 65_000, -70_000, 4_000_000_000L, -9_000_000_000L, 9_000_000_000L, 1.5, "Größe 東京 🍵", "/a/b", "a{sv}",
            listOf(listOf(1, "one"), listOf(2, "two")), mapOf("x" to BusVariant("i", 3), "y" to BusVariant("as", listOf("p", "q"))),
            byteArrayOf(1, 2, 3), listOf(emptyList<Int>(), listOf(4, 5)), BusVariant("v", BusVariant("(yd)", listOf(9.toByte(), 2.25))),
        )
        val bytes = BusMessage(BusMessage.SIGNAL, "/a", "b.c", "D", signature = signature, args = args).encode(77L)
        assertEquals(bytes.size, BusMessage.lengthOf(bytes, 0, bytes.size))
        val read = BusMessage.decode(bytes, 0, bytes.size)
        assertEquals(77L, read.serial)
        assertEquals("D", read.member)
        assertEquals(signature, read.signature)
        assertEquals(args.size, read.args.size)
        for (i in args.indices) {
            val (given, got) = args[i] to read.args[i]
            if (given is ByteArray) assertContentEquals(given, got as ByteArray) else assertEquals(given, got)
        }
    }

    @Test
    fun emptyArraysKeepTheGapBeforeTheirElements() {
        // The gap to an address of eight is there without an element, and what follows stands behind it.
        val bytes = BusMessage(BusMessage.SIGNAL, "/a", "b.c", "D", signature = "a{sv}i", args = listOf(emptyMap<String, BusVariant>(), 5)).encode(1L)
        assertContentEquals(hex("00000000 00000000 05000000"), bytes.copyOfRange(bytes.size - 12, bytes.size))
        assertEquals(listOf(emptyMap<Any?, Any?>(), 5), BusMessage.decode(bytes, 0, bytes.size).args)
    }

    @Test
    fun aConnectionSignsInAndTakesWhatComesInAnyPieces() {
        val written = ArrayList<ByteArray>()
        val signals = ArrayList<String?>()
        val client = BusClient({ written.add(it) }, { signals += it.member })
        client.start()
        assertEquals("\u0000AUTH EXTERNAL\r\nDATA\r\nBEGIN\r\n", written[0].decodeToString())
        var answer: BusMessage? = null
        client.call("a.b", "/c", "a.b", "Ask", "s", listOf("x")) { answer = it }
        val asked = BusMessage.decode(written[2], 0, written[2].size)
        val all = "DATA\r\nOK 1234\r\n".encodeToByteArray() +
            BusMessage(BusMessage.SIGNAL, "/c", "a.b", "First").encode(1L) +
            BusMessage(BusMessage.RETURN, replyTo = asked.serial, signature = "u", args = listOf(9L)).encode(2L) +
            BusMessage(BusMessage.SIGNAL, "/c", "a.b", "Second").encode(3L)
        for (byte in all) assertTrue(client.receive(byteArrayOf(byte), 1))
        assertEquals(listOf<String?>("First", "Second"), signals)
        assertEquals(listOf<Any?>(9L), answer?.args)
    }

    @Test
    fun whoWaitsHearsThatTheConnectionEnded() {
        val client = BusClient({ true })
        val answers = ArrayList<BusMessage?>()
        client.call("a.b", "/c", "a.b", "Ask") { answers += it }
        client.end()
        client.call("a.b", "/c", "a.b", "Ask") { answers += it }
        assertEquals(listOf<BusMessage?>(null, null), answers)
    }

    @Test
    fun aCallNobodyKnowsIsAnswered() {
        val written = ArrayList<ByteArray>()
        val client = BusClient({ written.add(it) }, onCall = { if (it.member == "Known") "s" to listOf("yes") else null })
        val greeting = "OK 1\r\n".encodeToByteArray()
        client.receive(greeting, greeting.size)
        for ((i, name) in listOf("Known", "Unknown").withIndex()) {
            val call = BusMessage(BusMessage.CALL, "/c", "a.b", name).encode(i + 5L)
            client.receive(call, call.size)
        }
        val answers = written.map { BusMessage.decode(it, 0, it.size) }
        assertEquals(listOf(BusMessage.RETURN, BusMessage.ERROR), answers.map { it.type })
        assertEquals(listOf(5L, 6L), answers.map { it.replyTo })
        assertEquals(listOf<Any?>("yes"), answers[0].args)
    }

    @Test
    fun whatIsNoMessageEndsTheConnection() {
        fun takes(bytes: ByteArray): Boolean {
            val client = BusClient({ true })
            val greeting = "OK 1\r\n".encodeToByteArray()
            client.receive(greeting, greeting.size)
            return client.receive(bytes, bytes.size)
        }
        assertFalse(takes(ByteArray(16) { 'x'.code.toByte() }))
        val good = BusMessage(BusMessage.SIGNAL, "/a", "b.c", "D", signature = "as", args = listOf(listOf("one", "two"))).encode(1L)
        assertTrue(takes(good))
        // Every byte wrong once: it may still be a message, but nothing may go wrong with it but that.
        for (i in good.indices) for (wrong in listOf(0, 0x7f, 0xff)) takes(good.copyOf().also { it[i] = wrong.toByte() })
        val refused = "REJECTED EXTERNAL\r\n".encodeToByteArray()
        assertFalse(BusClient({ true }).receive(refused, refused.size))
    }

    @Test
    fun theAddressSaysWhereTheBusIs() {
        assertEquals(listOf("/run/user/1000/bus"), BusClient.socketsOf(null, "/run/user/1000"))
        assertEquals(emptyList(), BusClient.socketsOf("", null))
        assertEquals(listOf("/run/user/1000/bus"), BusClient.socketsOf("unix:path=/run/user/1000/bus,guid=12", "/elsewhere"))
        assertEquals(
            listOf("\u0000/tmp/dbus-1", "/tmp/a b,ü"),
            BusClient.socketsOf("tcp:host=x,port=1;unix:abstract=/tmp/dbus-1;unix:path=/tmp/a%20b%2c%c3%bc", null),
        )
        assertNull(BusClient.socketsOf("tcp:host=x", "/run").firstOrNull())
    }
}
