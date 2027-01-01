package dev.kpui.examples.android

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

/**
 * What the launcher makes of Android's answer about a profile that was removed a moment ago. That
 * a removed work profile really answers so, and that the home screen stays, is the emulator's
 * (docs/ANDROID-TESTING.md): `pm create-user --profileOf 0 --managed Work`, then `pm remove-user`.
 */
class RemovedProfileTest {
    @Test
    fun aProfileThatIsGoneHasNoAnswerAndEndsNothing() {
        assertEquals(listOf("Mail"), whileThere(emptyList()) { listOf("Mail") })
        assertEquals(emptyList(), whileThere(emptyList<String>()) { throw SecurityException("You need INTERACT_ACROSS_USERS") })
        // Anything else is a fault of the app's own and must show.
        assertFailsWith<IllegalStateException> { whileThere(null) { error("not about the profile") } }
    }
}
