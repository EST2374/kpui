package dev.kpui.examples.apps

import dev.kpui.examples.apps.installer.InstallOutcome
import dev.kpui.examples.apps.installer.PhoneState
import dev.kpui.examples.apps.installer.RecordedAdb
import dev.kpui.examples.apps.installer.adb.AdbConnection
import dev.kpui.examples.apps.installer.adb.AdbKey
import dev.kpui.examples.apps.installer.adb.AdbPacket
import dev.kpui.examples.apps.installer.adb.AdbPipe
import dev.kpui.examples.apps.installer.adb.DirectBridge
import dev.kpui.examples.apps.installer.adb.UsbPhone
import dev.kpui.examples.apps.installer.adb.UsbPhones
import dev.kpui.examples.apps.installer.adb.UsbRefused
import dev.kpui.examples.apps.installer.adb.adbPublicKey
import dev.kpui.examples.apps.installer.adb.signedBlock
import dev.kpui.examples.apps.installer.checkAgainstRecordedAdb
import java.io.ByteArrayOutputStream
import java.io.File
import java.math.BigInteger
import java.net.Socket
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.interfaces.RSAPrivateCrtKey
import java.security.interfaces.RSAPublicKey
import javax.crypto.Cipher
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.yield

/** ADB without `adb`: the packets, the key and the connection of the web installer (R12), against a phone played here. */
class AdbProtocolTest {
    // --- Packets and the key -----------------------------------------------------------------

    @Test
    fun aPacketsHeaderIsAdbs() {
        val hello = AdbPacket(AdbPacket.CNXN, AdbPacket.VERSION, 256 * 1024, "host::features=cmd".toByteArray())
        assertEquals("434e584e" + "01000001".chunked(2).reversed().joinToString("") + "00000400" + "12000000" + "02070000" + "bcb1a7b1", hello.header().hex())
        assertTrue(AdbPacket.isHeader(hello.header()))
        assertTrue(!AdbPacket.isHeader(hello.header().also { it[23] = 0 }))
        assertEquals("CNXN(16777217, 262144, 18 bytes)", hello.toString())
    }

    /** The handshake and a question, byte for byte as the platform tools' `adb` sent them. */
    @Test
    fun everyByteIsAsAdbSentIt() = runBlocking {
        fun number(text: String) = BigInteger(1, java.util.Base64.getUrlDecoder().decode(text))
        val modulus = number(RecordedAdb.MODULUS)
        checkAgainstRecordedAdb(object : AdbKey {
            override suspend fun sign(token: ByteArray): ByteArray = bytesOf(BigInteger(1, signedBlock(token)).modPow(number(RecordedAdb.EXPONENT), modulus))
            override val publicKey = adbPublicKey(bytesOf(modulus), "kpui@browser")
            private fun bytesOf(value: BigInteger) = value.toByteArray().let { ByteArray(maxOf(0, 256 - it.size)) + it.takeLast(256) }
        })
    }

    @Test
    fun theSignatureIsRsaOverTheTokenAsItIs() = runBlocking {
        val key = JavaKey()
        val token = ByteArray(20) { it.toByte() }
        val block = Cipher.getInstance("RSA/ECB/NoPadding").run { init(Cipher.ENCRYPT_MODE, key.pair.public); doFinal(key.sign(token)) }
        assertContentEquals(signedBlock(token), block)
        // What is in it: 1, the padding, "a SHA-1" and the token.
        assertEquals("0001ffff", block.copyOf(4).hex())
        assertEquals("ff003021300906052b0e03021a05000414" + token.hex(), block.copyOfRange(256 - 37, 256).hex())
    }

    // --- The connection ----------------------------------------------------------------------

    @Test
    fun aPhoneThatKnowsTheKeyIsReadyAtOnce() = bridged(PlayedPhone(knows = true)) { bridge, phone ->
        val seen = bridge.phones().single()
        assertEquals(PhoneState.Ready, seen.state)
        assertEquals("SM-S928B", seen.title)
        assertEquals("R3TEST", seen.serial)
        assertEquals("Samsung", bridge.about("R3TEST").maker)
        assertEquals("17", bridge.about("R3TEST").android)
        assertEquals(mapOf("dev.kpui.clock" to 1000L), bridge.installedVersions("R3TEST"))
        assertEquals(false, bridge.inCall("R3TEST"))
        assertEquals(0, phone.asked)
    }

    @Test
    fun aPhoneThatDoesNotKnowItAsksItsUser() = bridged(PlayedPhone(knows = false)) { bridge, phone ->
        assertEquals(PhoneState.NotAllowed, bridge.phones().single().state)
        assertEquals(1, phone.asked)
        assertEquals(PhoneState.NotAllowed, bridge.phones().single().state)
        phone.allow()
        withTimeout(5_000) { while (bridge.phones().single().state != PhoneState.Ready) delay(10) }
        // Asked once, not again with every look.
        assertEquals(1, phone.asked)
        assertTrue(phone.offered!!.endsWith(" kpui@test\u0000"))
    }

    /** An earlier page was closed before it read all the phone had sent. */
    @Test
    fun whatAnEarlierPageLeftUnreadIsPassedOver() {
        val left = byteArrayOf(1, 2, 3) + AdbPacket(AdbPacket.WRTE, 7, 9, ByteArray(700) { 0x43 }).run { header() + payload }
        bridged(PlayedPhone(knows = true, left = left)) { bridge, phone ->
            assertEquals(PhoneState.Ready, bridge.phones().single().state)
            assertEquals(0, phone.asked)
        }
    }

    @Test
    fun anAppIsStreamedIntoThePhonesInstaller() = bridged(PlayedPhone(knows = true)) { bridge, phone ->
        bridge.phones()
        val apk = File.createTempFile("app", ".apk").apply { deleteOnExit(); writeBytes(ByteArray(600_000) { (it % 251).toByte() }) }
        assertEquals(InstallOutcome.Installed, bridge.install("R3TEST", apk))
        assertEquals("exec:cmd package install -r -S 600000", phone.services.last())
        assertContentEquals(apk.readBytes(), phone.installed)
        assertTrue(phone.largest <= PlayedPhone.MAX, "a payload of ${phone.largest} bytes")

        phone.refuse = "Failure [INSTALL_FAILED_UPDATE_INCOMPATIBLE: Existing package signatures do not match]\n"
        val refused = assertIs<InstallOutcome.Failed>(bridge.install("R3TEST", apk))
        assertEquals("INSTALL_FAILED_UPDATE_INCOMPATIBLE", refused.code)
        assertTrue(phone.services.none { "-d" in it || "uninstall" in it })
    }

    @Test
    fun aPhoneUnpluggedInTheMiddleSaysSoAndComesBack() = bridged(PlayedPhone(knows = true)) { bridge, phone ->
        bridge.phones()
        phone.pullOn = "dumpsys"
        val failure = assertFailsWith<SaidException> { bridge.inCall("R3TEST") }
        assertTrue("Plug it in again" in reasonOf(failure), reasonOf(failure))
        phone.pullOn = null
        assertEquals(PhoneState.Ready, bridge.phones().single().state)
        assertEquals(false, bridge.inCall("R3TEST"))
    }

    @Test
    fun aPhoneThatAnotherProgramHasIsTriedAgain() = bridged(PlayedPhone(knows = true)) { bridge, phone ->
        phone.refused = PhoneState.InUse
        assertEquals(PhoneState.InUse, bridge.phones().single().state)
        phone.refused = null
        assertEquals(PhoneState.Ready, bridge.phones().single().state)
        bridge.close()
        assertTrue(phone.closed)
    }

    /**
     * The same against the `adbd` of a real device, over its TCP port, where `adb` itself speaks to
     * it over USB: `KPUI_ADB_SOCKET=localhost:5561` for the emulator with the console port 5560.
     * It installs the APK that `KPUI_ADB_APK` names. The first time, the device asks its user.
     */
    @Test
    fun aRealDeviceUnderstandsIt() {
        val address = System.getenv("KPUI_ADB_SOCKET")?.takeIf { it.isNotBlank() } ?: return
        val apk = System.getenv("KPUI_ADB_APK")?.let(::File)
        val key = JavaKey(File("build/installer/adbkey.pkcs8"))
        val sent = ArrayList<String>()
        val usb = object : UsbPhones {
            override val problem = null
            override suspend fun pick() {}
            override suspend fun list() = listOf(object : UsbPhone {
                override val connection = address
                override val serial = address
                override suspend fun open(): AdbPipe = SocketPipe(Socket(address.substringBefore(':'), address.substringAfter(':').toInt()), sent)
            })
        }
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val bridge = DirectBridge(usb, { key }, scope)
        try {
            runBlocking {
                withTimeout(120_000) { while (bridge.phones().single().also { println("${it.title}: ${it.state}") }.state != PhoneState.Ready) delay(1_000) }
                println(bridge.about(address))
                println("${bridge.installedVersions(address).size} packages, in a call: ${bridge.inCall(address)}")
                if (apk != null) assertEquals(InstallOutcome.Installed, bridge.install(address, apk))
            }
        } finally {
            File("build/installer/adb-traffic.txt").apply { parentFile.mkdirs() }.writeText(sent.joinToString("\n"))
            bridge.close()
            scope.cancel()
        }
    }

    private fun bridged(phone: PlayedPhone, test: suspend (DirectBridge, PlayedPhone) -> Unit) = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            test(DirectBridge(phone, { JavaKey.shared }, scope), phone)
        } finally {
            scope.cancel()
        }
    }

    /** A phone's side of the protocol, as far as the installer meets it. */
    private class PlayedPhone(private var knows: Boolean, private val left: ByteArray = ByteArray(0)) : UsbPhones, UsbPhone {
        val services = ArrayList<String>()
        var asked = 0
        var offered: String? = null
        var installed = ByteArray(0)
        var largest = 0
        var refuse: String? = null
        var refused: PhoneState? = null
        var pullOn: String? = null
        var closed = false
        private val allowed = CompletableDeferred<Unit>()
        private var plugs = 0

        override val problem = null
        override suspend fun pick() {}
        override suspend fun list() = listOf(this)
        override val connection get() = "usb"
        override val serial = "R3TEST"

        fun allow() { knows = true; allowed.complete(Unit) }

        override suspend fun open(): AdbPipe {
            refused?.let { throw UsbRefused(it) }
            return Plug(if (plugs++ == 0) left else ByteArray(0))
        }

        private inner class Plug(left: ByteArray) : AdbPipe {
            private val toHost = Channel<ByteArray>(Channel.UNLIMITED).apply { if (left.isNotEmpty()) trySend(left) }
            private var header: AdbPacket? = null
            private var size = 0
            private var token = ByteArray(20)
            private var tokens = 0
            private var service = ""
            private var taken = ByteArrayOutputStream()

            private fun answer(packet: AdbPacket) {
                toHost.trySend(packet.header())
                if (packet.payload.isNotEmpty()) toHost.trySend(packet.payload)
            }

            override suspend fun receive(size: Int): ByteArray = toHost.receive()

            override suspend fun send(bytes: ByteArray) {
                yield()
                val before = header
                if (before == null) {
                    assertTrue(bytes.size == AdbPacket.HEADER && AdbPacket.isHeader(bytes), "no header: ${bytes.size} bytes")
                    fun number(at: Int) = (0 until 4).fold(0) { v, i -> v or ((bytes[at + i].toInt() and 0xFF) shl (8 * i)) }
                    size = number(12)
                    val packet = AdbPacket(number(0), number(4), number(8))
                    if (size == 0) packet(packet) else header = packet
                } else {
                    assertEquals(size, bytes.size)
                    header = null
                    packet(AdbPacket(before.command, before.arg0, before.arg1, bytes))
                }
            }

            private suspend fun packet(packet: AdbPacket) {
                largest = maxOf(largest, packet.payload.size)
                when (packet.command) {
                    AdbPacket.CNXN -> ask()
                    AdbPacket.AUTH -> if (packet.arg0 == AdbPacket.SIGNATURE) {
                        val right = Cipher.getInstance("RSA/ECB/NoPadding").run { init(Cipher.ENCRYPT_MODE, JavaKey.shared.pair.public); doFinal(packet.payload) }
                        if (knows && right.contentEquals(signedBlock(token))) hello() else ask()
                    } else {
                        asked++
                        offered = packet.payload.decodeToString()
                        CoroutineScope(Dispatchers.Default).let { scope -> allowed.invokeOnCompletion { hello(); scope.cancel() } }
                    }
                    AdbPacket.OPEN -> {
                        service = packet.payload.decodeToString().trimEnd('\u0000')
                        services += service
                        if (pullOn?.let { it in service } == true) { toHost.close(java.io.IOException("unplugged")); return }
                        taken = ByteArrayOutputStream()
                        answer(AdbPacket(AdbPacket.OKAY, REMOTE, packet.arg0))
                        val command = service.removePrefix("exec:")
                        when {
                            "getprop" in command -> print(packet.arg0, "samsung\n17\n")
                            "pm list" in command -> print(packet.arg0, "package:dev.kpui.clock versionCode:1000\n")
                            "dumpsys" in command -> print(packet.arg0, "  mCallState=0\n")
                        }
                    }
                    AdbPacket.WRTE -> {
                        taken.write(packet.payload)
                        answer(AdbPacket(AdbPacket.OKAY, REMOTE, packet.arg0))
                        if (taken.size() == service.substringAfterLast(' ').toInt()) {
                            installed = taken.toByteArray()
                            print(packet.arg0, refuse ?: "Success\n")
                        }
                    }
                }
            }

            private fun print(local: Int, text: String) {
                answer(AdbPacket(AdbPacket.WRTE, REMOTE, local, text.toByteArray()))
                answer(AdbPacket(AdbPacket.CLSE, REMOTE, local))
            }

            private fun ask() {
                token = ByteArray(20) { (it + tokens).toByte() }
                tokens++
                answer(AdbPacket(AdbPacket.AUTH, AdbPacket.TOKEN, 0, token))
            }

            private fun hello() = answer(AdbPacket(AdbPacket.CNXN, AdbPacket.VERSION, MAX, "device::ro.product.name=e3qxeea;ro.product.model=SM-S928B;ro.product.device=e3q;features=cmd,shell_v2".toByteArray()))

            override fun close() {
                closed = true
                toHost.close(java.io.IOException("closed"))
            }
        }

        companion object {
            const val MAX = 64 * 1024
            const val REMOTE = 77
        }
    }

    /** Packets over TCP; what went each way is written down in [log] in hex, for the browser's tests. */
    private class SocketPipe(private val socket: Socket, private val log: MutableList<String>) : AdbPipe {
        override suspend fun send(bytes: ByteArray) {
            log += "> " + bytes.hex()
            socket.getOutputStream().write(bytes)
        }

        override suspend fun receive(size: Int): ByteArray {
            val bytes = ByteArray(size)
            val count = socket.getInputStream().read(bytes)
            if (count < 0) throw java.io.IOException("closed")
            return bytes.copyOf(count).also { log += "< " + it.hex() }
        }

        override fun close() = socket.close()
    }

    /** A key by Java's library, kept in [file] where one is given. */
    private class JavaKey(file: File? = null) : AdbKey {
        val pair: KeyPair = if (file?.isFile == true) {
            val factory = java.security.KeyFactory.getInstance("RSA")
            val private = factory.generatePrivate(java.security.spec.PKCS8EncodedKeySpec(file.readBytes())) as RSAPrivateCrtKey
            KeyPair(factory.generatePublic(java.security.spec.RSAPublicKeySpec(private.modulus, private.publicExponent)), private)
        } else {
            KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair().also { pair ->
                file?.apply { parentFile.mkdirs() }?.writeBytes(pair.private.encoded)
            }
        }

        override suspend fun sign(token: ByteArray): ByteArray =
            Cipher.getInstance("RSA/ECB/NoPadding").run { init(Cipher.DECRYPT_MODE, pair.private); doFinal(signedBlock(token)) }

        override val publicKey: String =
            adbPublicKey((pair.public as RSAPublicKey).modulus.toByteArray().takeLast(256).toByteArray(), "kpui@test")

        companion object { val shared by lazy { JavaKey() } }
    }
}

private fun ByteArray.hex() = joinToString("") { "%02x".format(it) }
