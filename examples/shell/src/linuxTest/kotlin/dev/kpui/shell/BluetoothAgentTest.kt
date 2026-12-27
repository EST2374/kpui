package dev.kpui.shell

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** BlueZ's questions over a bus of the test's own; without a `dbus-daemon` there is nothing to ask over. */
class BluetoothAgentTest {
    private val own = OwnSystemBus()

    private val system: ShellSystem = object : ShellSystem {
        override fun answer(pairing: Pairing, code: String?) { agent.answer(pairing, code) }
    }
    private val model = ShellModel(system)
    private val questions = Channel<suspend () -> Unit>(Channel.UNLIMITED)
    private val agent: BluetoothAgent = BluetoothAgent(model, { "Phone" }) { questions.trySend(it) }

    @AfterTest
    fun cleanUp() = own.end()

    @Test
    fun answersBluezOnceTheUserDid() = runBlocking {
        if (!own.runs) return@runBlocking
        val registered = CompletableDeferred<String>()
        val bluez = BusListener(system = true, names = listOf("org.bluez"), rules = emptyList(), onCall = {
            if (it.member == "RegisterAgent") registered.complete(it.sender)
            "" to emptyList()
        }) {}
        Threads.forever("test-bluez") { bluez.run() }
        withTimeout(20_000) {
            own.waitFor("org.bluez")
            lateinit var listener: BusListener
            listener = BusListener(system = true, names = emptyList(), rules = emptyList(), onCall = agent::call, onConnect = { agent.register(listener) }) {}
            Threads.forever("test-agent") { listener.run() }
            val address = registered.await()
            var error = ""
            suspend fun ask(member: String, signature: String, vararg args: Any?) = Threads.aside {
                Bus(system = true).call(address, "/dev/kpui/Shell/BluetoothAgent", "org.bluez.Agent1", member, signature, *args) { error = it }
            }

            val pin = async { ask("RequestPinCode", "o", "/org/bluez/hci0/dev_1") }
            questions.receive()()
            assertEquals(Pairing("/org/bluez/hci0/dev_1", "Phone", Pairing.Kind.Pin), model.pairing)
            model.answerPairing("00x0")
            assertEquals(listOf<Any?>("00x0"), pin.await())

            val number = async { ask("RequestPasskey", "o", "/org/bluez/hci0/dev_1") }
            questions.receive()()
            model.answerPairing("001234")
            assertEquals(listOf<Any?>(1234L), number.await())

            val refused = async { ask("RequestConfirmation", "ou", "/org/bluez/hci0/dev_1", 42L) }
            questions.receive()()
            assertEquals("000 042", model.pairing?.spoken)
            model.answerPairing(null)
            assertNull(refused.await())
            assertEquals("Refused", error)

            // Answered at once, since the code is typed on the device, and again for every key there.
            for (typed in 0..2) {
                assertEquals(emptyList(), ask("DisplayPasskey", "ouq", "/org/bluez/hci0/dev_1", 4711L, typed))
                questions.receive()()
            }
            assertEquals(Pairing("/org/bluez/hci0/dev_1", "Phone", Pairing.Kind.Show, "004711", 2), model.pairing)
            ask("Cancel", "")
            questions.receive()()
            assertNull(model.pairing)
        }
    }
}
