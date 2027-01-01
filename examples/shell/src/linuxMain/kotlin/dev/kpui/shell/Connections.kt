package dev.kpui.shell

/**
 * The network, which is NetworkManager's. What the bar shows is read over the system bus: nmcli
 * takes the processor for longer than everything else the bar does in a minute. It is asked only
 * for what somebody does on the network's page.
 */
internal class Connections(private val model: ShellModel, private val bus: Bus, private val onUi: suspend (() -> Unit) -> Unit) {
    /** One line of nmcli's terse output: fields between colons, a colon in one escaped. */
    private fun fields(line: String): List<String> {
        val fields = ArrayList<String>()
        val field = StringBuilder()
        var i = 0
        while (i < line.length) {
            when {
                line[i] == '\\' && i + 1 < line.length -> { field.append(line[i + 1]); i++ }
                line[i] == ':' -> { fields.add(field.toString()); field.clear() }
                else -> field.append(line[i])
            }
            i++
        }
        return fields + field.toString()
    }

    private fun lines(command: String): List<List<String>> = output(command).orEmpty().lines().filter { it.isNotEmpty() }.map(::fields)

    suspend fun read() {
        val manager = bus.properties(MANAGER, MANAGER_PATH, MANAGER)
        val devices = (manager?.get("Devices") as? List<*>).orEmpty().mapNotNull { bus.properties(MANAGER, it as String, "$MANAGER.Device") }
        val network = devices.filter { it["State"] == ACTIVATED && kind(it) != null }
            // A cable before a Wi-Fi, and of several the one the machine goes out by.
            .sortedWith(compareBy({ kind(it) != Network.Kind.Cable }, { it["ActiveConnection"] != manager?.get("PrimaryConnection") }))
            .firstNotNullOfOrNull { network(it) }
        // Without a Wi-Fi card there is none to switch.
        val card = devices.any { it["DeviceType"] == WIFI }
        onUi {
            model.network = network ?: Network(Network.Kind.Offline, "")
            model.wifiOn = (manager?.get("WirelessEnabled") as? Boolean).takeIf { card }
        }
    }

    private fun kind(device: Map<*, *>): Network.Kind? = when (device["DeviceType"]) {
        ETHERNET, VETH -> Network.Kind.Cable
        WIFI -> Network.Kind.Wifi
        else -> null
    }

    /** What [device] is connected with; null for a connection another program made, such as a container's. */
    private suspend fun network(device: Map<*, *>): Network? {
        val connection = bus.properties(MANAGER, device["ActiveConnection"] as? String ?: return null, "$MANAGER.Connection.Active") ?: return null
        if ((connection["StateFlags"] as? Long ?: 0L) and EXTERNAL != 0L) return null
        val addresses = bus.properties(MANAGER, device["Ip4Config"] as? String ?: "/", "$MANAGER.IP4Config")?.get("AddressData") as? List<*>
        val address = (addresses?.firstOrNull() as? Map<*, *>)?.get("address") as? String
        return Network(kind(device) ?: return null, connection["Id"] as? String ?: "", address.orEmpty(), device["Interface"] as? String ?: "")
    }

    /** The Wi-Fis the system knows, each with the id of the connection it keeps for it. */
    private suspend fun savedWifis(): Map<String, String> {
        val all = bus.call(MANAGER, "$MANAGER_PATH/Settings", "$MANAGER.Settings", "ListConnections")?.firstOrNull() as? List<*>
        return all.orEmpty().mapNotNull { path ->
            val settings = bus.call(MANAGER, path as String, "$MANAGER.Settings.Connection", "GetSettings")?.firstOrNull()
            val name = settings.at("802-11-wireless", "ssid") as? ByteArray ?: return@mapNotNull null
            name.decodeToString() to (settings.at("connection", "uuid") as? String ?: return@mapNotNull null)
        }.toMap()
    }

    /** The Wi-Fis in reach; [search] looks for them anew, which takes seconds. */
    suspend fun readWifis(search: Boolean) {
        if (search) onUi { model.scanning = true }
        val saved = savedWifis()
        val all = lines("nmcli -t -f IN-USE,BSSID,SSID,SIGNAL,SECURITY device wifi list --rescan ${if (search) "yes" else "no"}")
            .filter { it.size == 5 && it[2].isNotEmpty() }
            .map { Wifi(it[2], it[1], it[3].toIntOrNull() ?: 0, it[4].isNotEmpty(), it[0] == "*", saved[it[2]]) }
        // One network has many stations; the strongest stands for it.
        val best = all.groupBy { it.name }.values.map { group -> group.firstOrNull { it.active } ?: group.maxBy { it.strength } }
            .sortedWith(compareBy({ !it.active }, { it.saved == null }, { -it.strength }))
        onUi { model.wifis = best; model.scanning = false }
    }

    /** The Wi-Fi connections NetworkManager keeps, by their ids; null where it does not say. */
    private fun wifiConnections(): List<String>? =
        output("nmcli -t -f UUID,TYPE connection show")?.lines()?.map(::fields)?.filter { it.size == 2 && it[1] == "802-11-wireless" }?.map { it[0] }

    suspend fun connect(wifi: Wifi, password: String?) {
        val before = if (wifi.saved == null) wifiConnections() else null
        val worked = when {
            wifi.saved != null -> output("nmcli --wait 30 connection up uuid ${quote(wifi.saved)}") != null
            // The address, not the name, which may hold anything; the password over a pipe, where no other program sees it.
            password != null -> feed("nmcli --wait 30 --ask device wifi connect ${quote(wifi.address)}", "$password\n".encodeToByteArray())
            else -> output("nmcli --wait 30 device wifi connect ${quote(wifi.address)}") != null
        }
        // nmcli keeps what it made for the try, with the wrong password in it. The network's name does not
        // tell it apart: whoever runs the network chooses that, and a VPN may be called the same.
        if (!worked && wifi.saved == null) madeSince(before, wifiConnections())?.let { output("nmcli connection delete uuid ${quote(it)}") }
        onUi { model.connecting = null; model.trouble = if (worked) "" else "Could not connect to ${wifi.name}" }
        read()
        readWifis(search = false)
    }

    suspend fun disconnect(network: Network) {
        output("nmcli device disconnect ${quote(network.device)}")
        read()
        readWifis(search = false)
    }

    suspend fun forget(wifi: Wifi) {
        wifi.saved?.let { output("nmcli connection delete uuid ${quote(it)}") }
        readWifis(search = false)
    }

    suspend fun setWifi(on: Boolean) {
        output("nmcli radio wifi ${if (on) "on" else "off"}")
        read()
        if (on) readWifis(search = true)
    }

    companion object {
        const val MANAGER = "org.freedesktop.NetworkManager"
        const val MANAGER_PATH = "/org/freedesktop/NetworkManager"

        // NetworkManager's numbers for a device's type and state, and for whose a connection is.
        private const val ETHERNET = 1L
        private const val WIFI = 2L
        private const val VETH = 20L
        private const val ACTIVATED = 100L
        private const val EXTERNAL = 0x80L
    }
}

/** The one connection that is among those [now] and was not [before]; null where there is none, where several came, or where either is not known. */
internal fun madeSince(before: List<String>?, now: List<String>?): String? = if (before == null || now == null) null else (now - before.toSet()).singleOrNull()
