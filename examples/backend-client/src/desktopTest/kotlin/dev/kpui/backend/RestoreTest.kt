package dev.kpui.backend

import dev.kpui.*
import kotlinx.coroutines.runBlocking
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** A server that was put back to a backup: what it lost comes back from the devices, and nothing goes there. */
class RestoreTest {
    init {
        // Every round is the test's own; see SyncTest.
        Kpui.uiDispatcher = VirtualClock()
    }

    private val server = FakeServer()
    private val account = server.addUser("anna", "secret-password")

    private fun signedIn(name: String) = TestDevice(name, server).also { signIn(it) }

    private fun signIn(device: TestDevice, user: String = "anna") = runBlocking {
        assertTrue(device.backend.signIn("localhost:8080", user, "secret-password"), device.backend.signInError)
    }

    private fun task(title: String, notes: String = "") = mapOf("title" to title, "notes" to notes)

    private fun stored() = server.items(account, "tasks").values.map { it.str("title") to it.str("notes") }.sortedBy { it.first }

    @Test
    fun whatCameAfterTheBackupIsSentAgain() {
        val phone = signedIn("Phone")
        val laptop = signedIn("Laptop")
        phone.collection.items["Milk"] = task("Milk")
        phone.collection.items["Bread"] = task("Bread")
        phone.syncNow(); laptop.syncNow()
        val restore = server.backup()
        phone.collection.items["Eggs"] = task("Eggs")
        phone.syncNow(); laptop.syncNow()
        laptop.collection.items["Milk"] = task("Milk", "two litres")
        laptop.syncNow(); phone.syncNow()
        restore()
        // New on the server: its revisions are those that other items had before.
        laptop.collection.items["Salt"] = task("Salt")
        laptop.syncNow()
        phone.collection.items["Eggs"] = task("Eggs", "a dozen")
        phone.syncNow(); laptop.syncNow()
        val all = listOf("Bread" to "", "Eggs" to "a dozen", "Milk" to "two litres", "Salt" to "")
        assertEquals(all, stored())
        for (device in listOf(phone, laptop)) {
            assertEquals(all.map { task(it.first, it.second) }.toSet(), device.collection.items.values.toSet(), device.name)
            assertEquals(4, device.collection.items.size, device.name)
            assertTrue(device.sync.status is SyncStatus.Synced)
        }
    }

    @Test
    fun theDeviceThatComesFirstDoesNotWinWithSomethingOlder() {
        val phone = signedIn("Phone")
        val laptop = signedIn("Laptop")
        phone.collection.items["Milk"] = task("Milk")
        phone.syncNow()
        val restore = server.backup()
        phone.collection.items["Milk"] = task("Milk", "one litre")
        phone.syncNow(); laptop.syncNow()
        server.offline += "Laptop"
        phone.collection.items["Milk"] = task("Milk", "two litres")
        phone.syncNow()
        restore()
        server.offline -= "Laptop"
        laptop.syncNow()
        assertEquals(listOf("Milk" to "one litre"), stored())
        phone.syncNow(); laptop.syncNow()
        assertEquals(listOf("Milk" to "two litres"), stored())
        assertEquals(task("Milk", "two litres"), laptop.collection.items["Milk"])
    }

    @Test
    fun signingInAgainAfterTheRestoreGoesOnWithTheSameItems() {
        val phone = signedIn("Phone")
        phone.collection.items["Milk"] = task("Milk")
        phone.syncNow()
        val restore = server.backup()
        phone.collection.items["Milk"] = task("Milk", "two litres")
        phone.collection.items["Eggs"] = task("Eggs")
        phone.syncNow()
        // The refresh token was renewed since, so the restored server knows the phone no more.
        restore()
        server.signOutAll()
        phone.syncNow()
        assertEquals(SyncStatus.Off, phone.sync.status)
        phone.collection.items["Eggs"] = task("Eggs", "a dozen")
        signIn(phone)
        phone.syncNow()
        assertEquals(listOf("Eggs" to "a dozen", "Milk" to "two litres"), stored())
        assertEquals(setOf("Milk", "Eggs"), phone.collection.items.keys.toSet())
    }

    @Test
    fun whatIsGoneFromASignedOutDeviceStaysOnTheServer() {
        val phone = signedIn("Phone")
        val laptop = signedIn("Laptop")
        for (title in listOf("Milk", "Eggs")) phone.collection.items[title] = task(title)
        phone.syncNow(); laptop.syncNow()
        runBlocking { phone.backend.signOut() }
        phone.collection.items.clear()
        laptop.collection.items.remove("Eggs")
        laptop.syncNow()
        signIn(phone)
        phone.syncNow()
        assertEquals(listOf("Milk" to ""), stored())
        assertEquals(setOf("Milk"), phone.collection.items.keys.toSet())
    }

    @Test
    fun whatWasDeletedWhileADeviceWasSignedOutGoesThereToo() {
        val phone = signedIn("Phone")
        val laptop = signedIn("Laptop")
        for (title in listOf("Milk", "Eggs")) phone.collection.items[title] = task(title)
        phone.syncNow(); laptop.syncNow()
        runBlocking { phone.backend.signOut() }
        laptop.collection.items.remove("Eggs")
        laptop.syncNow()
        signIn(phone)
        phone.syncNow()
        assertEquals(listOf("Milk" to ""), stored())
        assertNull(phone.collection.items["Eggs"])
    }

    @Test
    fun anotherAccountGetsItemsOfItsOwn() {
        val other = server.addUser("bert", "secret-password")
        val phone = signedIn("Phone")
        phone.collection.items["Milk"] = task("Milk")
        phone.syncNow()
        runBlocking { phone.backend.signOut() }
        signIn(phone, "bert")
        phone.syncNow()
        assertEquals(1, server.items(other, "tasks").size)
        assertEquals(1, stored().size)
        assertTrue(server.items(other, "tasks").keys.none { it in server.items(account, "tasks") })
    }

    /**
     * Two devices that change, delete, go offline and sign in again, and a server that is put back
     * now and then: in the end all have the same, and every item that nobody deleted is there.
     */
    @Test
    fun nothingIsLostWhateverTheOrder() {
        for (seed in 0 until 300) {
            val random = Random(seed)
            val server = FakeServer()
            val account = server.addUser("anna", "secret-password")
            val devices = listOf("Phone", "Laptop").map { TestDevice(it, server).also(::signIn) }
            val made = HashSet<String>()
            val deleted = HashSet<String>()
            var restore = server.backup()
            repeat(30) { step ->
                val device = devices.random(random)
                val items = device.collection.items
                when (random.nextInt(12)) {
                    0, 1, 2 -> "item $step".let { items[it] = task(it); made += it }
                    3, 4 -> items.keys.randomOrNull(random)?.let { items[it] = task(it, "changed $step") }
                    5 -> if (device.backend.signedIn) items.keys.randomOrNull(random)?.let { items.remove(it); deleted += it }
                    6 -> if (!server.offline.remove(device.name)) server.offline += device.name
                    7 -> restore = server.backup()
                    8 -> { restore(); if (random.nextBoolean()) server.signOutAll() }
                    else -> device.syncNow()
                }
                if (!device.backend.signedIn && device.name !in server.offline) signIn(device)
            }
            server.offline.clear()
            repeat(3) {
                for (device in devices) {
                    device.syncNow()
                    if (!device.backend.signedIn) { signIn(device); device.syncNow() }
                }
            }
            val there = server.items(account, "tasks").values.map { it - FieldClocks.FIELD_CLOCK }
            assertEquals(there.size, there.map { it["title"] }.toSet().size, "seed $seed: twice the same item")
            assertTrue(there.map { it["title"] }.containsAll(made - deleted), "seed $seed: lost ${made - deleted - there.map { it["title"] }.toSet()}")
            for (device in devices) assertEquals(there.toSet(), device.collection.items.values.toSet(), "seed $seed: ${device.name}")
        }
    }
}
