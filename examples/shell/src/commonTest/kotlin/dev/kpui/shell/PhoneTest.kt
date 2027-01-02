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

    /** The surfaces of [PhoneLayers] as a compositor has them, the one on top last. */
    private inner class Compositor(vararg screens: String) {
        inner class Surface(val name: String, val closed: () -> Unit)
        val surfaces = ArrayList<Surface>()
        val shown: List<String> get() = surfaces.map { it.name }
        var secured = 0
        private var refuses = false
        private val layers = PhoneLayers(
            phone, secure = { secured++ },
            openLock = { screen, closed -> if (refuses) null else Surface("lock $screen", closed).also { surfaces.add(it) } },
            closeLock = { if (surfaces.remove(it)) it.closed() },
            openPhone = { surfaces.add(Surface("phone") {}) },
        )
        init { layers.followScreens(screens.toList()) }

        fun plug(vararg screens: String) = layers.followScreens(screens.toList())
        fun takeAway(name: String) { val surface = surfaces.first { it.name == name }; surfaces.remove(surface); surface.closed() }
        fun refuse(on: Boolean) { refuses = on }
    }

    @Test
    fun theLockScreenIsThereFirstAndOverEverything() {
        phone.lockNow()
        val window = window()
        val compositor = Compositor("phone", "dock")
        assertEquals(listOf("lock phone", "lock dock"), compositor.shown, "and nothing that it would have to hide")
        window.advance(1_000)
        assertEquals(listOf("lock phone", "lock dock"), compositor.shown)

        phone.unlock()
        window.advance(50)
        assertEquals(listOf("lock phone", "lock dock", "phone"), compositor.shown, "until the phone is drawn")
        window.advance(1_000)
        assertEquals(listOf("phone"), compositor.shown)

        phone.lockNow()
        window.advance(50)
        assertEquals(listOf("phone", "lock phone", "lock dock"), compositor.shown)
        phone.unlock()
        window.advance(50)
        assertEquals(listOf("phone"), compositor.shown)
        assertEquals(2, compositor.secured, "once each time")
    }

    @Test
    fun lockedAgainWhileItOpensForTheFirstTime() {
        phone.lockNow()
        val window = window()
        val compositor = Compositor("phone")
        phone.unlock()
        window.advance(50)
        phone.lockNow()
        window.advance(1_000)
        assertEquals(listOf("phone", "lock phone"), compositor.shown, "over what was made since, not below it")
    }

    @Test
    fun aLockScreenThatWasTakenAwayComesBack() {
        phone.lockNow()
        val window = window()
        val compositor = Compositor("phone")
        phone.unlock()
        window.advance(1_000)
        phone.lockNow()
        window.advance(50)
        compositor.takeAway("lock phone")
        window.advance(200)
        assertEquals(listOf("phone", "lock phone"), compositor.shown)

        // A screen that is plugged in, one that goes, and one that cannot have it at once.
        compositor.plug("phone", "dock")
        assertEquals(listOf("phone", "lock phone", "lock dock"), compositor.shown)
        compositor.plug("phone")
        compositor.takeAway("lock dock")
        window.advance(1_000)
        assertEquals(listOf("phone", "lock phone"), compositor.shown)
        compositor.refuse(true)
        compositor.plug("phone", "dock")
        window.advance(500)
        assertEquals(listOf("phone", "lock phone"), compositor.shown)
        compositor.refuse(false)
        window.advance(200)
        assertEquals(listOf("phone", "lock phone", "lock dock"), compositor.shown)
        assertEquals(2, compositor.secured, "what was typed meanwhile stays")

        // Nothing comes back once it is open.
        compositor.takeAway("lock dock")
        phone.unlock()
        window.advance(1_000)
        assertEquals(listOf("phone"), compositor.shown)
    }

    @Test
    fun everyScreenOfALockedPhoneIsCovered() {
        assertEquals(emptyList(), phone.screensToCover(listOf("phone", "dock"), emptySet()))
        phone.lockNow()
        assertEquals(listOf("phone", "dock"), phone.screensToCover(listOf("phone", "dock"), emptySet()))
        assertEquals(listOf("dock"), phone.screensToCover(listOf("phone", "dock"), setOf("phone", "gone")))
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

    /** A phone whose windows come and go as they are asked to. */
    private fun running(vararg apps: String): PhoneModel {
        val phone = samplePhone(object : SampleSystem() {
            override fun launch(app: App) { system.launch(app); super.launch(app) }
            override fun focusWindow(window: OpenWindow) { system.calls.add("focus ${window.title}"); super.focusWindow(window) }
            override fun closeWindow(window: OpenWindow) { system.calls.add("close ${window.title}"); if (window.title != "Text Editor") super.closeWindow(window) }
            override fun pictureWindow(window: OpenWindow, width: Int, height: Int, then: (Image) -> Unit) {
                val tall = if (window.title == "Notes") 40 else 83
                if (window.title != "Clock") then(Image(40, tall, ByteArray(40 * tall * 4) { if (it % 4 == 3) -1 else (it / 640 * 3 % 200).toByte() }))
            }
        })
        phone.shell.windows = apps.mapIndexed { at, app -> OpenWindow("w$at", app.lowercase(), app, 0, at, at == 0) }
        return phone
    }

    private fun PhoneModel.window(mode: ThemeMode = ThemeMode.Dark) =
        HeadlessWindow(WIDTH, HEIGHT, clock = VirtualClock()) { PhoneScreen(this, shellThemes(mode)) }.also { it.rest() }

    /** A finger from the foot of the screen up to [to], which rests there. */
    private fun HeadlessWindow.pullAndRest(to: Float) {
        swipe(Point(180f, HEIGHT - 6f), Point(180f, to), lift = false)
        advance(400)
        time += 400
        window.touchUp(1, 180f, to, time)
        time += 1_000
        rest()
    }

    @Test
    fun overviewPictures() {
        for (mode in listOf(ThemeMode.Dark, ThemeMode.Light)) {
            val name = mode.name.lowercase()
            val phone = running("Maps", "Notes", "Clock", "Text Editor")
            val window = phone.window(mode)
            phone.showOverview()
            window.rest()
            window.picture("overview-$name")
            phone.goHome()
            window.rest()
            phone.open(phone.shell.apps.first { it.name == "Weather" })
            window.advance(300)
            window.picture("starting-$name")
            window.dispose()
        }
    }

    @Test
    fun anAppThatRunsIsGoneBackToAndNotStartedAgain() {
        val phone = running("Maps", "Notes")
        val window = phone.window()
        window.click("app-Messages")
        assertTrue(phone.splash.open)
        assertTrue(phone.home.open)
        window.advance(400)
        assertTrue(phone.home.open, "the app before it would be seen")
        window.advance(200)
        assertFalse(phone.home.open)
        window.rest()
        assertFalse(phone.splash.showing)
        assertEquals("Messages", phone.windows.first().title)

        phone.goHome()
        window.rest()
        window.click("app-Messages")
        window.rest()
        assertFalse(phone.home.showing)
        phone.goHome()
        window.rest()
        phone.open(phone.shell.apps.first { it.name == "Notes" })
        window.rest()
        assertFalse(phone.home.showing)
        assertEquals(listOf("launch messages", "focus Messages", "focus Notes"), system.calls)
        assertEquals("Notes", phone.front?.name)
    }

    @Test
    fun aWindowThatDoesNotSayWhatItIsBelongsToTheAppThatWasStarted() {
        val phone = running()
        val window = phone.window()
        val app = phone.shell.apps.first { it.name == "Mail" }
        phone.open(app)
        window.advance(100)
        phone.shell.windows = listOf(OpenWindow("9", "org.example.odd", "Inbox", 0, 0, true))
        window.rest()
        assertFalse(phone.home.showing)
        assertEquals(app, phone.appOf(phone.windows.first { it.id == "9" }))
    }

    @Test
    fun anAppThatNeverComesLeavesTheHomeScreen() {
        val phone = samplePhone(object : ShellSystem { override val tellsWindows get() = true })
        val window = phone.window()
        phone.open(phone.shell.apps.first())
        window.advance(14_000)
        assertTrue(phone.splash.open)
        window.advance(2_000)
        window.rest()
        assertFalse(phone.splash.showing)
        assertTrue(phone.home.open)
        // And a swipe does not have to wait for that.
        phone.open(phone.shell.apps.first())
        window.advance(300)
        window.swipe(Point(180f, HEIGHT - 6f), Point(180f, 500f))
        assertFalse(phone.splash.showing)
        assertFalse(phone.drawer.showing)
        assertTrue(phone.home.open)
    }

    @Test
    fun aFingerThatRestsOnItsWayUpShowsTheAppsThatRun() {
        val phone = running("Maps", "Notes")
        val window = phone.window()
        phone.show(phone.windows.first())
        window.rest()
        assertFalse(phone.home.showing)
        window.pullAndRest(560f)
        assertTrue(phone.overview.open)
        assertTrue(phone.home.open)
        assertTrue(window.shows("Close all"))
        assertEquals(setOf("w0", "w1"), phone.previews.keys)

        system.calls.clear()
        window.click("card-w1")
        window.advance(50)
        assertEquals(listOf("Notes", "Maps"), phone.windows.map { it.title })
        assertEquals(listOf("Maps", "Notes"), phone.cards.map { it.title }, "they do not change places under the finger")
        window.rest()
        assertEquals(listOf("focus Notes"), system.calls)
        assertFalse(phone.home.showing)
        assertFalse(phone.overview.showing)
        assertTrue(phone.previews.isEmpty(), "nothing is kept of the windows")

        // From the home screen as well, where a swipe that does not rest is the one for all the apps.
        phone.goHome()
        window.rest()
        window.pullAndRest(560f)
        assertTrue(phone.overview.open)
        assertFalse(phone.drawer.showing)
        window.swipe(Point(180f, HEIGHT - 6f), Point(180f, 500f))
        assertFalse(phone.overview.showing)
        assertFalse(phone.drawer.showing)
        assertTrue(phone.home.open)
        window.swipe(Point(180f, HEIGHT - 6f), Point(180f, 300f))
        assertTrue(phone.drawer.open)
        assertFalse(phone.overview.showing)
    }

    @Test
    fun aSwipeUpIsFollowedToItsEndWhileTheHomeScreenComesUnderIt() {
        val phone = running("Maps", "Notes")
        val window = phone.window()
        phone.show(phone.windows.first())
        window.rest()
        assertFalse(phone.home.showing)
        // Drawn after every step, as on a screen: the home screen is there from the first one on.
        window.window.touchDown(1, 180f, HEIGHT - 6f, time)
        for (i in 1..10) {
            time += 16
            window.window.touchMove(1, 180f, HEIGHT - 6f - 35f * i, time)
            window.advance(16)
            window.renderFrame()
        }
        window.window.touchUp(1, 180f, HEIGHT - 356f, time)
        window.rest()
        assertFalse(phone.home.held)
        assertTrue(phone.home.open)
    }

    @Test
    fun aCardGoesUpToClose() {
        val phone = running("Maps", "Text Editor", "Notes")
        val window = phone.window()
        phone.showOverview()
        window.rest()
        val card = window.boundsOf("card-w0")
        window.swipe(Point(180f, card.y + 300f), Point(180f, card.y + 240f))
        assertEquals(emptyList(), system.calls)
        window.swipe(Point(180f, card.y + 300f), Point(180f, card.y + 60f))
        assertEquals(listOf("close Maps"), system.calls)
        assertEquals(listOf("Text Editor", "Notes"), phone.windows.map { it.title })
        // One that asks first whether to save is there again after a while.
        window.click("close-w1")
        window.advance(500)
        assertEquals(listOf("Notes"), phone.windows.map { it.title })
        window.advance(2_500)
        assertEquals(listOf("Text Editor", "Notes"), phone.windows.map { it.title })
        assertTrue(phone.overview.open)
        window.click("close-apps")
        window.advance(400)
        window.settle()
        assertFalse(phone.overview.open)
        assertTrue(phone.home.open)
    }

    @Test
    fun theAppInFrontEndsAndTheHomeScreenComes() {
        val phone = running("Maps", "Notes")
        val window = phone.window()
        phone.show(phone.windows.first())
        window.rest()
        assertFalse(phone.home.showing)
        // One that is not in front ends without a word.
        phone.shell.windows = phone.shell.windows + OpenWindow("x", "clock", "Clock", 0, 5)
        phone.shell.windows = phone.shell.windows.filter { it.id != "x" }
        window.rest()
        assertFalse(phone.home.showing)
        phone.shell.windows = listOf(OpenWindow("w1", "notes", "Notes", 0, 0, true))
        window.rest()
        assertTrue(phone.home.open)
    }

    @Test
    fun aTappedNotificationBringsItsAppToTheFront() {
        val phone = running("Maps", "Messages")
        val window = phone.window()
        // Not by itself: an app that only asks for it stays behind the home screen.
        phone.shell.windows = phone.shell.windows.map { it.copy(active = it.id == "w1") }
        window.rest()
        assertTrue(phone.home.open)
        phone.shell.windows = phone.shell.windows.map { it.copy(active = it.id == "w0") }
        phone.shell.invoke(phone.shell.history.first { it.app == "Messages" }, "default")
        phone.shell.windows = phone.shell.windows.map { it.copy(active = it.id == "w1") }
        window.rest()
        assertFalse(phone.home.showing)
    }

    @Test
    fun theLockedPhoneShowsNoWindows() {
        val phone = running("Maps")
        val window = phone.window()
        phone.showOverview()
        window.rest()
        phone.lockNow()
        window.rest()
        assertFalse(phone.overview.showing)
        phone.showOverview()
        assertFalse(phone.overview.showing)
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
