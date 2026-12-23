package dev.kpui.shell

/** The network through nmcli, NetworkManager's own tool. */
internal class Connections(private val model: ShellModel, private val onUi: suspend (() -> Unit) -> Unit) {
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
        val devices = lines("nmcli -t -f TYPE,STATE,CONNECTION,DEVICE device")
        val connected = devices.filter { it.size == 4 && it[1] == "connected" }
        val first = connected.firstOrNull { it[0] == "ethernet" } ?: connected.firstOrNull { it[0] == "wifi" }
        val address = first?.let { output("nmcli -g IP4.ADDRESS device show ${quote(it[3])}") }.orEmpty().lines().first().substringBefore('/')
        val network = when (first?.get(0)) {
            null -> Network(Network.Kind.Offline, "")
            "ethernet" -> Network(Network.Kind.Cable, first[2], address, first[3])
            else -> Network(Network.Kind.Wifi, first[2], address, first[3])
        }
        val wifi = output("nmcli -t radio wifi")?.trim()?.let { it == "enabled" }
        // Without a Wi-Fi card there is none to switch.
        val card = devices.any { it[0] == "wifi" }
        onUi { model.network = network; model.wifiOn = wifi.takeIf { card } }
    }

    /** The Wi-Fis in reach; [search] looks for them anew, which takes seconds. */
    suspend fun readWifis(search: Boolean) {
        if (search) onUi { model.scanning = true }
        val saved = lines("nmcli -t -f UUID,TYPE connection show").filter { it.getOrNull(1) == "802-11-wireless" }
            .associate { output("nmcli -g 802-11-wireless.ssid connection show ${quote(it[0])}").orEmpty().trim() to it[0] }
        val all = lines("nmcli -t -f IN-USE,BSSID,SSID,SIGNAL,SECURITY device wifi list --rescan ${if (search) "yes" else "no"}")
            .filter { it.size == 5 && it[2].isNotEmpty() }
            .map { Wifi(it[2], it[1], it[3].toIntOrNull() ?: 0, it[4].isNotEmpty(), it[0] == "*", saved[it[2]]) }
        // One network has many stations; the strongest stands for it.
        val best = all.groupBy { it.name }.values.map { group -> group.firstOrNull { it.active } ?: group.maxBy { it.strength } }
            .sortedWith(compareBy({ !it.active }, { it.saved == null }, { -it.strength }))
        onUi { model.wifis = best; model.scanning = false }
    }

    suspend fun connect(wifi: Wifi, password: String?) {
        val worked = when {
            wifi.saved != null -> output("nmcli --wait 30 connection up uuid ${quote(wifi.saved)}") != null
            // The address, not the name, which may hold anything; the password over a pipe, where no other program sees it.
            password != null -> feed("nmcli --wait 30 --ask device wifi connect ${quote(wifi.address)}", "$password\n".encodeToByteArray())
            else -> output("nmcli --wait 30 device wifi connect ${quote(wifi.address)}") != null
        }
        // nmcli keeps what it made for the try, with the wrong password in it.
        if (!worked && wifi.saved == null) output("nmcli connection delete id ${quote(wifi.name)}")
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
}
