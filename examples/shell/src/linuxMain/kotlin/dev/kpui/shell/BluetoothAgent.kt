package dev.kpui.shell

/**
 * Whom BlueZ asks when a device cannot be paired without the user: for the PIN of an old headset,
 * whether a phone shows the same six digits, or to have a code typed on a keyboard. This is its
 * `org.bluez.Agent1`; what it asks becomes a [Pairing] of the [model], which [answer]s it.
 */
internal class BluetoothAgent(
    private val model: ShellModel,
    /** What the device at a path is called. */
    private val nameOf: suspend (String) -> String,
    /** Runs what it is given on the UI thread, one after another. */
    private val onUi: (suspend () -> Unit) -> Unit,
) {
    private lateinit var bus: BusListener

    /** The call that waits for the user, and the question made of it; the UI thread's. */
    private var ticket = 0L
    private var asked: Pairing? = null

    /** Tells BlueZ about it, now and whenever BlueZ starts again. Of two agents the last one that says so is asked. */
    fun register(on: BusListener) {
        bus = on
        on.tell(Devices.BLUEZ, "/org/bluez", MANAGER, "RegisterAgent", "os", PATH, "KeyboardDisplay")
        on.tell(Devices.BLUEZ, "/org/bluez", MANAGER, "RequestDefaultAgent", "o", PATH)
    }

    /** BlueZ ended, and with it whatever it asked. */
    fun lost() = onUi {
        if (ticket != 0L) bus.drop(ticket)
        ticket = 0
        model.endPairing()
    }

    fun call(message: BusMessage): Pair<String, List<Any?>>? {
        if (message.path != PATH || message.iface != AGENT) return null
        val device = message.args.firstOrNull() as? String ?: ""
        fun code() = (message.args.getOrNull(1) as? Long ?: 0L).toString().padStart(6, '0')
        return when (message.member) {
            "RequestPinCode" -> ask(message, device, Pairing.Kind.Pin)
            "RequestPasskey" -> ask(message, device, Pairing.Kind.Number)
            "RequestConfirmation" -> ask(message, device, Pairing.Kind.Compare, code())
            "RequestAuthorization" -> ask(message, device, Pairing.Kind.Allow)
            "AuthorizeService" -> ask(message, device, Pairing.Kind.Connect)
            "DisplayPinCode" -> { show(device, message.args.getOrNull(1) as? String ?: "", 0); DONE }
            // Again after every key that is typed there.
            "DisplayPasskey" -> { show(device, code(), message.args.getOrNull(2) as? Int ?: 0); DONE }
            "Cancel" -> { lost(); DONE }
            "Release" -> DONE
            else -> null
        }
    }

    private fun ask(message: BusMessage, device: String, kind: Pairing.Kind, code: String = ""): Pair<String, List<Any?>> {
        onUi {
            val name = nameOf(device)
            // One left without an answer would keep BlueZ waiting.
            if (ticket != 0L) bus.refuse(ticket, CANCELED, "Another question came")
            ticket = message.ticket
            model.ask(Pairing(device, name, kind, code).also { asked = it })
        }
        return BusListener.LATER
    }

    private fun show(device: String, code: String, typed: Int) = onUi { model.ask(Pairing(device, nameOf(device), Pairing.Kind.Show, code, typed)) }

    /** Hands BlueZ the user's [code], or their no; returns whether anybody waited for it. */
    fun answer(pairing: Pairing, code: String?): Boolean {
        val call = ticket
        if (call == 0L || pairing != asked) return false
        ticket = 0
        when {
            code == null -> bus.refuse(call, REJECTED, "Refused")
            pairing.kind == Pairing.Kind.Pin -> bus.answer(call, "s", code)
            pairing.kind == Pairing.Kind.Number -> bus.answer(call, "u", code.toLong())
            else -> bus.answer(call)
        }
        return true
    }

    private companion object {
        const val PATH = "/dev/kpui/Shell/BluetoothAgent"
        const val AGENT = "org.bluez.Agent1"
        const val MANAGER = "org.bluez.AgentManager1"
        const val REJECTED = "org.bluez.Error.Rejected"
        const val CANCELED = "org.bluez.Error.Canceled"
        val DONE: Pair<String, List<Any?>> = "" to emptyList()
    }
}
