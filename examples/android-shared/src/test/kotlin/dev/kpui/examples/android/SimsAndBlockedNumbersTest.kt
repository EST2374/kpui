package dev.kpui.examples.android

import android.Manifest
import android.app.Application
import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.Bundle
import android.provider.BlockedNumberContract
import android.telephony.SubscriptionManager
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.ShadowSubscriptionManager
import org.robolectric.shadows.ShadowSubscriptionManager.SubscriptionInfoBuilder

/**
 * The phone's SIMs and its list of blocked numbers as the messages read them (S6), against a
 * made-up phone: two SIMs, and a list that only the default app may touch. Sending with a SIM
 * and a call that is really kept away are the emulator's and the phone's
 * (docs/ANDROID-TESTING.md).
 */
@RunWith(RobolectricTestRunner::class)
class SimsAndBlockedNumbersTest {
    private val app: Application = RuntimeEnvironment.getApplication()

    @Test
    fun theSimsComeInTheOrderOfTheirSlotsWithTheDefaultMarked() {
        shadowOf(app).grantPermissions(Manifest.permission.READ_PHONE_STATE)
        val work = SubscriptionInfoBuilder.newBuilder().setId(7).setSimSlotIndex(1).setDisplayName("Work").buildSubscriptionInfo()
        val own = SubscriptionInfoBuilder.newBuilder().setId(3).setSimSlotIndex(0).setDisplayName("").setCarrierName("Magenta").buildSubscriptionInfo()
        shadowOf(app.getSystemService(SubscriptionManager::class.java)).setActiveSubscriptionInfos(work, own)
        ShadowSubscriptionManager.setDefaultSmsSubscriptionId(7)

        val sims = AndroidSims.list(app)
        assertEquals(listOf(3, 7), sims.map { it.id })
        assertEquals(listOf("SIM 1", "SIM 2"), sims.map { it.label })
        assertEquals(listOf("Magenta", "Work"), sims.map { it.name }, "the carrier's name where the user gave none")
        assertEquals(listOf(false, true), sims.map { it.default })
    }

    @Test
    fun aPhoneWithoutSimsHasNone() {
        assertEquals(emptyList(), AndroidSims.list(app))
    }

    @Test
    fun numbersAreBlockedAndUnblockedInThePhonesOwnList() = runBlocking {
        val list = Robolectric.buildContentProvider(PhoneList::class.java).create(BlockedNumberContract.AUTHORITY).get()
        val blocked = AndroidBlockedNumbers(app)
        assertEquals(emptyList(), blocked.numbers())
        assertTrue(blocked.block("+49 151 23456789"))
        assertTrue(blocked.block("DHL"))
        assertEquals(listOf("+49 151 23456789", "DHL"), blocked.numbers(), "as they were entered")
        assertTrue(blocked.unblock("+49 151 23456789"))
        assertFalse(blocked.unblock("0221 4455667"), "it was not on the list")
        assertEquals(listOf("DHL"), blocked.numbers())

        // Any app but the default one: the list reads empty and takes nothing.
        list.refuses = true
        assertEquals(emptyList(), blocked.numbers())
        assertFalse(blocked.block("0221 4455667"))
        assertFalse(blocked.unblock("DHL"))
    }

    /** `BlockedNumberContract`'s provider as far as the app uses it. */
    class PhoneList : ContentProvider() {
        val numbers = ArrayList<String>()

        /** Whether the caller is not the default SMS or phone app, as the real list decides. */
        var refuses = false

        private fun check() {
            if (refuses) throw SecurityException("Caller must be system, default dialer or default SMS app")
        }

        override fun onCreate(): Boolean = true

        override fun query(uri: Uri, projection: Array<String>?, selection: String?, selectionArgs: Array<String>?, sortOrder: String?): Cursor {
            check()
            return MatrixCursor(arrayOf(BlockedNumberContract.BlockedNumbers.COLUMN_ORIGINAL_NUMBER)).also { c -> for (n in numbers) c.addRow(arrayOf(n)) }
        }

        override fun insert(uri: Uri, values: ContentValues?): Uri {
            check()
            numbers += values!!.getAsString(BlockedNumberContract.BlockedNumbers.COLUMN_ORIGINAL_NUMBER)
            return Uri.withAppendedPath(uri, numbers.size.toString())
        }

        override fun call(method: String, arg: String?, extras: Bundle?): Bundle {
            check()
            require(method == "unblock") { method }
            return Bundle().apply { putInt("num_deleted", if (numbers.remove(arg)) 1 else 0) }
        }

        override fun getType(uri: Uri): String? = null
        override fun delete(uri: Uri, selection: String?, selectionArgs: Array<String>?): Int = 0
        override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<String>?): Int = 0
    }
}
