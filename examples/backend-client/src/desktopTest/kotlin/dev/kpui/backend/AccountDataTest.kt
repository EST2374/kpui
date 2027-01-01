package dev.kpui.backend

import dev.kpui.*
import dev.kpui.desktop.HeadlessWindow
import kotlinx.coroutines.runBlocking
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.OutputStream
import java.nio.file.Files
import java.nio.file.attribute.PosixFilePermissions
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The account page's parts about open invites, the account's data as a file, and its deletion. */
class AccountDataTest {
    private val clock = VirtualClock()
    private val server = FakeServer(now = { 1_798_000_000_000 })
    private val phone: TestDevice
    private val windows = ArrayList<HeadlessWindow>()

    // Where the user keeps the file; `null` cancels the dialog.
    private var kept: ByteArrayOutputStream? = ByteArrayOutputStream()
    private var asked: String? = null
    private var whole: Boolean? = null
    private var full = false
    private val place = object : SavePlace {
        override suspend fun save(window: Window, name: String, write: suspend (OutputStream) -> Unit): Boolean {
            asked = name
            val out = kept ?: return false
            whole = false
            write(if (full) object : OutputStream() { override fun write(b: Int) = throw IOException("No space left on device") } else out)
            whole = true
            return true
        }
    }

    init {
        Kpui.uiDispatcher = clock
        server.addUser("anna", "secret-password")
        phone = TestDevice("Phone", server)
        assertTrue(signIn(phone, "anna"))
        phone.backend.savePlace = place
    }

    @AfterTest
    fun close() = windows.forEach { it.dispose() }

    private fun signIn(device: TestDevice, name: String, password: String = "secret-password") =
        runBlocking { device.backend.signIn("localhost:8080", name, password) }

    private fun page(device: TestDevice = phone) =
        HeadlessWindow(1200, 1700, clock = clock) { AccountView(device.backend, device.sync, now = { 0L }) }.also { windows += it; it.advance(100) }

    private fun HeadlessWindow.press(id: String) {
        shows("")
        click(id)
        advance(100)
    }

    @Test
    fun openInvitesAreListedAndWithdrawn() {
        val wrong = server.invite()
        val shown = page()
        val open = phone.backend.invites!!.single()
        assertTrue(shown.shows("Invite until ${dayWords(open.expiresAt, System.currentTimeMillis())}"))
        assertTrue(shown.shows("made ${dayWords(open.createdAt, System.currentTimeMillis())} on the server itself"))

        shown.press("invite-someone")
        assertEquals(2, phone.backend.invites!!.size)
        assertTrue(shown.shows("made ${dayWords(open.createdAt, System.currentTimeMillis())} by you"))

        shown.press("invite-withdraw-${open.id}")
        assertTrue(shown.shows("Whoever has it can no longer make an account with it."))
        shown.press("invite-keep")
        assertEquals(2, phone.backend.invites!!.size)
        shown.press("invite-withdraw-${open.id}")
        shown.press("invite-withdraw-confirm")
        assertFalse(shown.shows("on the server itself"))
        assertTrue(shown.shows("Copy"), "the text of the other one still shows")
        val stranger = TestDevice("Stranger", server)
        assertFalse(runBlocking { stranger.backend.register("localhost:8080", wrong, "eve", "Eve", "long-enough-now") })

        val mine = phone.backend.invites!!.single()
        shown.press("invite-withdraw-${mine.id}")
        shown.press("invite-withdraw-confirm")
        assertFalse(shown.shows("Copy"), "the text of a withdrawn one must not be sent")
        assertTrue(shown.shows("Invite someone"))
    }

    @Test
    fun anInviteUsedMeanwhileSaysSo() {
        val token = server.invite()
        val shown = page()
        val open = phone.backend.invites!!.single()
        assertTrue(runBlocking { TestDevice("Laptop", server).backend.register("localhost:8080", token, "ben", "Ben", "long-enough-now") })
        shown.press("invite-withdraw-${open.id}")
        shown.press("invite-withdraw-confirm")
        assertTrue(shown.shows("This invite was used already, or ran out."))
        assertEquals(emptyList(), phone.backend.invites)
    }

    @Test
    fun anOlderServerJustListsNone() {
        server.listsInvites = false
        server.invite()
        val shown = page()
        assertNull(phone.backend.invites)
        shown.press("invite-someone")
        assertTrue(shown.shows("Copy"))
        assertFalse(shown.shows("Withdraw"))
    }

    @Test
    fun everythingIsSavedAsAFile() {
        val shown = page()
        shown.press("download-all")
        assertTrue(shown.shows("Saved. The file is not locked: keep it where only you can open it."))
        assertEquals("kpui-anna-", asked!!.take(10))
        assertTrue(asked!!.endsWith(".zip"))
        assertEquals("PK, everything", kept!!.toString())
        assertEquals(true, whole)

        // Without a dialog that can save, there is nothing to press.
        val laptop = TestDevice("Laptop", server)
        assertTrue(signIn(laptop, "anna"))
        assertFalse(page(laptop).shows("Download everything"))
    }

    @Test
    fun aDownloadThatFailsSaysWhy() {
        val shown = page()
        kept = null
        shown.press("download-all")
        assertNull(phone.backend.download, "called off in the dialog")
        assertTrue(shown.shows("Download everything"))

        kept = ByteArrayOutputStream()
        server.exportBreaksAfter = 5
        shown.press("download-all")
        assertTrue(shown.shows("The download broke off, and nothing was kept. Check the connection and try again."))
        assertEquals(false, whole)
        assertEquals("PK, e", kept!!.toString(), "not once more into the same file")

        server.exportBreaksAfter = null
        full = true
        shown.press("download-all")
        assertTrue(shown.shows("The file could not be written. Is there enough room for it?"))

        full = false
        kept = ByteArrayOutputStream()
        server.expireAccessTokens()
        shown.press("download-all")
        assertEquals("PK, everything", kept!!.toString(), "a renewed sign-in does not get into the file")
        assertEquals(Download.Done, phone.backend.download)
    }

    @Test
    fun theAccountIsDeletedForItsPassword() {
        val laptop = TestDevice("Laptop", server)
        assertTrue(signIn(laptop, "anna"))
        phone.collection.items["1"] = mapOf("title" to "Milk")
        phone.syncNow()
        val shown = page()
        shown.press("delete-account")
        assertTrue(shown.shows("Delete your account?"))
        shown.window.textInput("not-the-password")
        shown.press("delete-go")
        assertTrue(shown.shows("This is not the password of your account."))
        assertEquals(setOf("anna"), server.usernames)

        shown.press("delete-cancel")
        shown.press("delete-account")
        shown.press("delete-go")
        assertEquals(setOf("anna"), server.usernames, "nothing typed is left, and nothing goes without a password")
        shown.shows("")
        shown.click("delete-password")
        shown.window.textInput("secret-password")
        shown.press("delete-go")
        assertEquals(emptySet(), server.usernames)
        assertFalse(phone.backend.signedIn)
        assertTrue(shown.shows("Your account on localhost:8080 is deleted. What this device has stays here."))
        assertEquals("Milk", phone.collection.items["1"]?.get("title"))

        laptop.syncNow()
        assertFalse(laptop.backend.signedIn, "the other devices are out as well")
    }

    @Test
    fun withoutANetworkNothingIsDeleted() {
        val shown = page()
        server.offline += "Phone"
        shown.press("delete-account")
        shown.window.textInput("secret-password")
        shown.press("delete-go")
        assertTrue(shown.shows("The server cannot be reached, so nothing was deleted. Check the connection and try again."))
        assertTrue(phone.backend.signedIn)
    }

    @Test
    fun aFileIsReplacedOnlyByAWholeOne() {
        val folder = Files.createTempDirectory("kpui-save").toFile()
        val file = File(folder, "all.zip").apply { writeText("the earlier one") }
        phone.backend.savePlace = FileSavePlace { file }
        val shown = page()
        fun done() {
            // It writes on another thread, whose answer comes back through the clock.
            val until = System.nanoTime() + 10_000_000_000
            while (phone.backend.download.let { it == null || it is Download.Running } && System.nanoTime() < until) {
                Thread.sleep(5)
                shown.advance(1)
            }
        }

        server.exportBreaksAfter = 5
        shown.press("download-all")
        done()
        assertTrue(phone.backend.download is Download.Failed)
        assertEquals("the earlier one", file.readText())

        server.exportBreaksAfter = null
        shown.press("download-all")
        done()
        assertEquals(Download.Done, phone.backend.download)
        assertEquals("PK, everything", file.readText())
        assertEquals(listOf("all.zip"), folder.list()!!.toList())
        assertEquals("rw-------", PosixFilePermissions.toString(Files.getPosixFilePermissions(file.toPath())))
        folder.deleteRecursively()
    }
}
