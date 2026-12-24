package dev.kpui.shell

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals

class DevicesTest {
    private val own = OwnSystemBus()

    @AfterTest
    fun cleanUp() = own.end()

    /** As after the machine started: systemd starts the profiles' service only once everything else is up. */
    @Test
    fun theBatteryDoesNotWaitForThePowerProfiles() = runBlocking {
        if (!own.runs) return@runBlocking
        val model = ShellModel(object : ShellSystem {})
        val devices = Devices(model, Bus(system = true)) { it() }
        val asked = CompletableDeferred<Long>()
        val service = BusListener(system = true, names = listOf(Devices.PROFILES, Devices.UPOWER), rules = emptyList(), onCall = { call ->
            when {
                call.path == Devices.PROFILES_PATH -> { asked.complete(call.ticket); BusListener.LATER }
                call.member == "EnumerateDevices" -> "ao" to listOf(emptyList<String>())
                else -> "a{sv}" to listOf(mapOf("IsPresent" to Variant("b", true), "Percentage" to Variant("d", 71.0), "State" to Variant("u", 2L)))
            }
        }) {}
        Threads.forever("test-power") { service.run() }
        withTimeout(20_000) {
            own.waitFor(Devices.UPOWER)
            val profiles = async { Threads.aside { devices.readProfiles() } }
            val ticket = asked.await()
            devices.readPower()
            assertEquals(71, model.battery?.percent)
            assertEquals(emptyList(), model.profiles)
            service.answer(ticket, "a{sv}", mapOf("ActiveProfile" to Variant("s", "balanced")))
            profiles.await()
            assertEquals("balanced", model.profile)
        }
    }
}
