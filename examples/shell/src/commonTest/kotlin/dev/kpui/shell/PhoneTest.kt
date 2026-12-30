package dev.kpui.shell

import dev.kpui.*
import dev.kpui.native.HeadlessWindow
import dev.kpui.shell.phone.*
import kotlin.test.*

/** The shell on a phone, all its surfaces in one window without a screen; pictures in `build/shell/`. */
class PhoneTest {
    private class FakeSystem : ShellSystem {
        val calls = ArrayList<String>()
        override fun launch(app: App) { calls.add("launch ${app.command}") }
        override fun closed(notice: Notice, reason: CloseReason) { calls.add("closed ${notice.id} $reason") }
        override fun invoke(notice: Notice, action: String) { calls.add("invoke ${notice.id} $action") }
        override fun setWifi(on: Boolean) { calls.add("wifi $on") }
        override fun session(action: SessionAction) { calls.add("session $action") }
    }

    private val system = FakeSystem()
    private val phone = samplePhone(system)
    private var time = 1_000L

    private fun window(mode: ThemeMode = ThemeMode.Dark) =
        HeadlessWindow(WIDTH, HEIGHT, clock = VirtualClock()) { PhoneScreen(phone, shellThemes(mode)) }.also { it.settle() }

    /** A finger from [from] to [to], slowly so that the way counts, or as a flick. It stays down with [lift] false. */
    private fun HeadlessWindow.swipe(from: Point, to: Point, flick: Boolean = false, lift: Boolean = true) {
        val steps = 10
        val step = if (flick) 8L else 40L
        window.touchDown(1, from.x, from.y, time)
        for (i in 1..steps) {
            time += step
            window.touchMove(1, from.x + (to.x - from.x) * i / steps, from.y + (to.y - from.y) * i / steps, time)
            advance(step)
        }
        if (!lift) return
        if (!flick) time += 300
        window.touchUp(1, to.x, to.y, time)
        time += 1_000
        rest()
    }

    /** Until everything has come or gone: a surface is taken off a moment after its motion. */
    private fun HeadlessWindow.rest() {
        settle()
        advance(1_000)
        settle()
    }

    private fun HeadlessWindow.picture(name: String) {
        platform.posix.mkdir("build", 0x1FFu)
        platform.posix.mkdir("build/shell", 0x1FFu)
        assertTrue(screenshot("build/shell/phone-$name.png"))
    }

    @Test
    fun pictures() {
        for (mode in listOf(ThemeMode.Dark, ThemeMode.Light)) {
            val name = mode.name.lowercase()
            val window = window(mode)
            window.rest()
            window.picture("home-$name")
            window.swipe(Point(180f, 8f), Point(180f, 420f), lift = false)
            window.picture("pulling-$name")
            window.window.touchCancel()
            phone.shade.show()
            window.rest()
            window.picture("shade-$name")
            phone.shade.hide()
            phone.drawer.show()
            window.rest()
            window.picture("drawer-$name")
            phone.pin = LockModel("anna", check = { Verdict(false) }, open = phone::unlock)
            phone.password = LockModel("anna", check = { Verdict(false) }, open = phone::unlock)
            phone.lockNow()
            window.rest()
            window.picture("lock-$name")
            phone.keypad.show()
            phone.pin!!.type("1234")
            window.rest()
            window.picture("keypad-$name")
            phone.asksPassword = true
            window.rest()
            window.picture("password-$name")
            phone.unlock()
            phone.goHome()
            window.dispose()
        }
    }

    @Test
    fun theStatusBarPullsThePanelAfterTheFinger() {
        val window = window()
        window.swipe(Point(100f, 8f), Point(100f, HEIGHT / 2f), lift = false)
        assertEquals(0.5f, phone.shade.target, 0.01f)
        assertFalse(phone.shade.open)
        window.window.touchUp(1, 100f, HEIGHT / 2f, time + 300)
        window.rest()
        assertTrue(phone.shade.open)
        assertTrue(window.shows("Clear all"))

        // Up again where the list has nothing to scroll: the handle.
        window.swipe(Point(180f, HEIGHT - 12f), Point(180f, 200f))
        assertFalse(phone.shade.showing)
        assertFalse(window.shows("Clear all"))
    }

    @Test
    fun aShortPullGoesBackAndAFlickOpens() {
        val window = window()
        window.swipe(Point(100f, 8f), Point(100f, 90f))
        assertFalse(phone.shade.open)
        window.swipe(Point(100f, 8f), Point(100f, 90f), flick = true)
        assertTrue(phone.shade.open)
    }

    @Test
    fun aSwipeDownOnTheHomeScreenPullsThePanelToo() {
        val window = window()
        window.swipe(Point(180f, 260f), Point(180f, 600f))
        assertTrue(phone.shade.open)
        assertFalse(phone.drawer.showing)
    }

    @Test
    fun aTileSwitches() {
        val window = window()
        phone.shade.show()
        window.rest()
        window.click("tile-wifi")
        assertEquals(listOf("wifi false"), system.calls)
        assertFalse(phone.tiles.first { it.id == "wifi" }.on)
    }

    @Test
    fun aNotificationGoesWithASwipeToTheSide() {
        val window = window()
        phone.shade.show()
        window.rest()
        val before = phone.shell.history.map { it.id }
        val card = window.boundsOf("note-1")
        window.swipe(Point(card.x + 60f, card.y + 20f), Point(card.x + 280f, card.y + 24f))
        assertEquals(before - 1, phone.shell.history.map { it.id })
        assertTrue(phone.shade.open)
    }

    @Test
    fun anAppOpensFromTheListAndTheFootLeadsHome() {
        val window = window()
        window.swipe(Point(180f, 400f), Point(180f, 60f))
        assertTrue(phone.drawer.open)
        assertFalse(phone.shade.showing)
        window.click("drawer-search")
        window.window.textInput("tun")
        window.render()
        window.clickText("Tuner")
        window.rest()
        assertEquals(listOf("launch tuner"), system.calls)
        assertFalse(phone.home.showing)
        assertFalse(phone.drawer.showing)
        assertEquals("", phone.query)

        window.swipe(Point(180f, HEIGHT - 6f), Point(180f, 300f), lift = false)
        assertFalse(phone.home.open)
        assertTrue(phone.home.target in 0.5f..0.8f)
        window.window.touchUp(1, 180f, 300f, time + 300)
        window.rest()
        assertTrue(phone.home.open)
        // There, the same swipe is the one for all the apps.
        window.swipe(Point(180f, HEIGHT - 6f), Point(180f, 300f))
        assertTrue(phone.drawer.open)
        window.swipe(Point(180f, HEIGHT - 6f), Point(180f, 300f))
        assertFalse(phone.drawer.showing)
    }

    @Test
    fun aNewNotificationDropsInAndIsNotShownWhileLocked() {
        val window = window()
        phone.shell.notify(Notice(9, "Chat", "Ben", "On my way"))
        window.settle()
        assertTrue(window.shows("On my way"))
        phone.lockNow()
        phone.shell.notify(Notice(10, "Chat", "Ben", "The code is 4711"))
        window.rest()
        assertFalse(window.shows("The code is 4711"))
        assertTrue(window.shows("2 notifications"))
    }

    @Test
    fun theLockedPhoneGivesNothingAway() {
        val window = window()
        phone.lockNow()
        window.rest()
        window.swipe(Point(100f, 8f), Point(100f, 500f))
        assertFalse(phone.shade.showing)
        window.swipe(Point(180f, HEIGHT - 6f), Point(180f, HEIGHT - 60f))
        assertFalse(phone.drawer.showing)
        assertTrue(phone.locked)
        assertFalse(window.shows("Anna"))
    }

    @Test
    fun aSwipeUnlocksWithoutAPin() {
        val window = window()
        phone.lockNow()
        window.rest()
        window.swipe(Point(180f, 640f), Point(180f, 200f))
        assertFalse(phone.locked)
    }

    @Test
    fun onlyTheRightPinUnlocks() {
        val asked = ArrayList<String>()
        phone.pin = LockModel("anna", check = PinCheck { asked.add(it); it == "1234" }::check, open = phone::unlock)
        val window = window()
        phone.lockNow()
        window.rest()
        window.swipe(Point(180f, 640f), Point(180f, 200f))
        assertTrue(phone.locked)
        fun type(digits: String) { for (digit in digits) window.click("key-$digit"); window.click("enter"); window.advance(50) }
        type("1235")
        assertTrue(phone.locked)
        assertTrue(window.shows("Wrong PIN"))
        type("1234")
        assertEquals(listOf("1235", "1234"), asked)
        assertFalse(phone.locked)
    }

    @Test
    fun thePasswordOpensAsWellAsThePin() {
        phone.pin = LockModel("anna", check = { Verdict(false) }, open = phone::unlock)
        phone.password = LockModel("anna", check = { Verdict(it == "rose") }, open = phone::unlock)
        val window = window()
        phone.lockNow()
        phone.keypad.show()
        window.rest()
        window.click("key-1")
        window.click("lock-other")
        window.rest()
        assertEquals("", phone.pin!!.password)
        window.window.textInput("rose")
        window.window.keyDown(Keys.Enter)
        window.advance(50)
        assertFalse(phone.locked)
    }

    @Test
    fun withoutAPinThePasswordIsAskedForAndMayBeDigits() {
        phone.password = LockModel("anna", check = { Verdict(it == "20") }, open = phone::unlock)
        val window = window()
        phone.lockNow()
        phone.keypad.show()
        window.rest()
        assertTrue(window.shows("Enter your password"))
        assertFalse(window.shows("Use the PIN"))
        window.click("lock-letters")
        for (key in listOf("key-2", "key-0", "enter")) window.click(key)
        window.advance(50)
        assertFalse(phone.locked)
    }

    @Test
    fun whoOnlyTriesPinsHasToWaitLongerEachTime() = kotlinx.coroutines.runBlocking {
        var now = 0L
        var looked = 0
        val pins = PinCheck({ now }) { looked++; it == "1234" }
        repeat(PinCheck.FREE_TRIES - 1) { assertEquals("Wrong PIN", pins.check("0000").said) }
        assertEquals("Wrong PIN. Wait 30 seconds.", pins.check("0000").said)
        // The right one is not even looked at now.
        assertFalse(pins.check("1234").right)
        assertEquals(PinCheck.FREE_TRIES, looked)
        now += PinCheck.FIRST_WAIT
        assertEquals("Wrong PIN. Wait 1 minutes.", pins.check("0000").said)
        now += 2 * PinCheck.FIRST_WAIT
        assertTrue(pins.check("1234").right)
        assertEquals("Wrong PIN", pins.check("0000").said)
    }

    private companion object {
        const val WIDTH = 360
        const val HEIGHT = 800
    }
}
