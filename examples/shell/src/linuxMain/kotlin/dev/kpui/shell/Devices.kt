package dev.kpui.shell

import kotlin.concurrent.Volatile
import kotlinx.coroutines.*

/** Bluetooth (BlueZ), the battery (UPower) and the power profiles, over the system bus. */
internal class Devices(private val model: ShellModel, private val bus: Bus, private val onUi: suspend (() -> Unit) -> Unit) {
    private var adapter: String? = null
    private var batteryPath: String? = null
    /** The profiles' service can take a minute to answer, and a connection serves one call at a time. */
    private val profiles = Bus(system = true)

    suspend fun readBluetooth() {
        val objects = bus.call(BLUEZ, "/", "org.freedesktop.DBus.ObjectManager", "GetManagedObjects")?.firstOrNull() as? Map<*, *>
        val found = objects?.entries?.firstOrNull { (it.value as Map<*, *>).containsKey(ADAPTER) }
        adapter = found?.key as String?
        if (found == null) return onUi { model.bluetooth = null }
        val about = (found.value as Map<*, *>)[ADAPTER] as Map<*, *>
        val devices = objects.mapNotNull { (path, interfaces) ->
            interfaces as Map<*, *>
            val device = interfaces[DEVICE] as? Map<*, *> ?: return@mapNotNull null
            val paired = device["Paired"] == true
            val name = device["Alias"] as? String ?: ""
            // Strangers without a name of their own are called by their address: nobody knows those.
            if (!paired && device["Name"] == null) return@mapNotNull null
            BluetoothDevice(
                path as String, name, device["Icon"] as? String ?: "", paired, device["Connected"] == true,
                ((interfaces["org.bluez.Battery1"] as? Map<*, *>)?.get("Percentage") as? Int),
            )
        }.sortedWith(compareBy({ !it.connected }, { it.name.lowercase() }))
        val now = Bluetooth(about["Powered"] == true, about["Discoverable"] == true, about["Discovering"] == true, devices)
        onUi { model.bluetooth = now }
    }

    suspend fun setAdapter(property: String, on: Boolean) {
        bus.set(BLUEZ, adapter ?: return, ADAPTER, property, "b", on, onError = { trouble(it) })
        readBluetooth()
    }

    suspend fun search(on: Boolean) {
        bus.call(BLUEZ, adapter ?: return, ADAPTER, if (on) "StartDiscovery" else "StopDiscovery")
        readBluetooth()
    }

    /** What the device at [path] is called, or its address where BlueZ does not say. */
    suspend fun nameOf(path: String): String =
        bus.properties(BLUEZ, path, DEVICE)?.get("Alias") as? String ?: path.substringAfterLast("/dev_").replace('_', ':')

    /** Lets the device at [path] connect without a question from now on. */
    suspend fun trust(path: String) { bus.set(BLUEZ, path, DEVICE, "Trusted", "b", true) }

    suspend fun cancelPairing(path: String) { bus.call(BLUEZ, path, DEVICE, "CancelPairing") }

    /** The device whose pairing the user refused: that it failed is no news then. */
    @Volatile var refused: String? = null

    /** Connects, disconnects or pairs, which can take a while; what goes wrong is shown. */
    suspend fun ask(device: BluetoothDevice, method: String) {
        var error: String? = null
        refused = null
        // Longer for pairing: BlueZ gives the user a minute for a code.
        Bus.callAlone(true, BLUEZ, device.path, DEVICE, method, if (method == "Pair") 90 else 40) { error = it }
        if (method == "Pair") onUi { model.endPairing(device.path) }
        if (refused == device.path) error = null
        if (method == "Pair" && error == null && refused == null) {
            trust(device.path)
            Bus.callAlone(true, BLUEZ, device.path, DEVICE, "Connect", 40) { error = it }
        }
        onUi { model.connecting = null; model.trouble = error?.let { "${device.name}: $it" }.orEmpty() }
        readBluetooth()
    }

    suspend fun forget(device: BluetoothDevice) {
        bus.call(BLUEZ, adapter ?: return, ADAPTER, "RemoveDevice", "o", device.path)
        readBluetooth()
    }

    private fun trouble(text: String) { CoroutineScope(dev.kpui.Kpui.uiDispatcher + faults.handler).launch { model.trouble = text } }

    suspend fun readPower() {
        val whole = bus.properties(UPOWER, "/org/freedesktop/UPower/devices/DisplayDevice", UPOWER_DEVICE)
        if (batteryPath == null) {
            batteryPath = (bus.call(UPOWER, "/org/freedesktop/UPower", UPOWER, "EnumerateDevices")?.firstOrNull() as? List<*>)
                ?.filterIsInstance<String>()?.firstOrNull { "/battery_BAT" in it }
        }
        val one = batteryPath?.let { bus.properties(UPOWER, it, UPOWER_DEVICE) }
        val battery = if (whole == null || whole["IsPresent"] != true) null else {
            // 1 charging, 4 full, 5 and 6 waiting on the mains.
            val state = (whole["State"] as? Long)?.toInt() ?: 0
            val charging = state == 1 || state == 4 || state == 5
            Battery(
                (whole["Percentage"] as? Double ?: 0.0).toInt().coerceIn(0, 100), charging,
                (whole[if (charging) "TimeToFull" else "TimeToEmpty"] as? Long) ?: 0L, (whole["EnergyRate"] as? Double ?: 0.0).toFloat(),
                (one?.get("Capacity") as? Double)?.takeIf { it > 0 }?.let { (it / 100).toFloat() }, (one?.get("ChargeCycles") as? Int) ?: 0,
                if (one?.get("ChargeThresholdSupported") == true) one["ChargeThresholdEnabled"] == true else null,
            )
        }
        onUi { model.battery = battery }
    }

    /**
     * Asks for the power profiles, which starts their service where it does not run yet. systemd
     * has that wait for the whole machine to be up, so for the network too: up to a minute
     * after somebody signed in.
     */
    suspend fun readProfiles() {
        val power = profiles.call(PROFILES, PROFILES_PATH, Bus.PROPERTIES, "GetAll", "s", PROFILES, seconds = 90)?.firstOrNull() as? Map<*, *>
        val names = (power?.get("Profiles") as? List<*>).orEmpty().mapNotNull { (it as? Map<*, *>)?.get("Profile") as? String }
        onUi {
            model.profiles = names
            model.profile = power?.get("ActiveProfile") as? String ?: ""
        }
    }

    suspend fun setProfile(name: String) {
        profiles.set(PROFILES, PROFILES_PATH, PROFILES, "ActiveProfile", "s", name)
        readProfiles()
    }

    suspend fun limitCharging(on: Boolean) {
        // polkit may ask for a password first.
        bus.call(UPOWER, batteryPath ?: return, UPOWER_DEVICE, "EnableChargeThreshold", "b", on, seconds = 60)
        readPower()
    }

    companion object {
        const val BLUEZ = "org.bluez"
        private const val ADAPTER = "org.bluez.Adapter1"
        private const val DEVICE = "org.bluez.Device1"
        const val UPOWER = "org.freedesktop.UPower"
        private const val UPOWER_DEVICE = "org.freedesktop.UPower.Device"
        const val PROFILES = "org.freedesktop.UPower.PowerProfiles"
        const val PROFILES_PATH = "/org/freedesktop/UPower/PowerProfiles"
    }
}
