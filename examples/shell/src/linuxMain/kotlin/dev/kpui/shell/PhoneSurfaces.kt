package dev.kpui.shell

import dev.kpui.*
import dev.kpui.native.*
import dev.kpui.shell.pam.kpui_pam_load
import dev.kpui.shell.phone.*
import kotlinx.cinterop.pointed
import kotlinx.cinterop.toKString

/** Wider than any screen. */
private const val WIDE = 100_000f

/** What a notification below the status bar takes of the finger: about as high as one with buttons is. */
private const val HEADS_UP = 140f

/**
 * The phone's surfaces: on its first screen the home screen, over the apps while it is there, and
 * the strip at the foot and the status bar over that; on every screen the lock screen over
 * everything, for a second one shows apps as well. [PhoneLayers] says when which of them is made.
 *
 * The home screen and the status bar are as large as the screen all the time, and only what they
 * take of the finger changes: a new size would flicker. The home screen is on the highest level
 * too, below the others for being made first: over an app that fills the screen a compositor
 * shows no lower one. The lock screen is a layer as well, not a lock of the compositor's, since
 * phoc has no ext-session-lock: should the shell crash, the phone is open.
 */
internal class PhoneSurfaces(private val scope: ApplicationScope, private val phone: PhoneModel, private val look: Themes, system: LinuxShell) : Entity() {
    /** Kept, though nothing is done with it: it goes with the program. */
    private var front: SdlWindow? = null
    private var home: SdlWindow? = null
    private var strip: SdlWindow? = null
    private var bar: SdlWindow? = null
    private val stripView = PhoneStripView(phone, look)
    private val layers = PhoneLayers(phone, secure = phone::secure, openLock = ::openLock, closeLock = SdlWindow::close, openPhone = ::openPhone)
    private var screen: DesktopScreen? = null
    private var homeTakes: Boolean? = null
    private var barTakes: Float? = null
    private var homeTypes: Boolean? = null

    init {
        // Before sleep, and when logind asks for it.
        system.lockItself = {
            phone.lockNow()
            // Until it is drawn: nothing else may be on the screen when it lights up again.
            kotlinx.coroutines.delay(300)
        }
        followScreens()
        for (part in listOf(phone, phone.home, phone.shade, phone.drawer, phone.peek)) observe(part) { follow() }
    }

    fun followScreens() {
        // One that is only being set up has no size yet, and shows nothing.
        val screens = scope.screens.filter { it.height > 0 }
        val now = screens.firstOrNull()
        val before = screen
        if (now != null) {
            screen = now
            stripView.reach = now.height.toFloat()
        }
        layers.followScreens(screens.map { it.name })
        if (now != null && before != null && before.height != now.height) bar?.resizeLayer(0, now.height)
    }

    /** What a phone that is open shows, on its first screen. */
    private fun openPhone() {
        val on = screen ?: return
        val name = on.name.ifEmpty { null }
        val sides = setOf(LayerEdge.Left, LayerEdge.Right)
        front = scope.layer(LayerOptions("kpui-phone-front", LayerLevel.Background, LayerEdge.entries.toSet(), reserve = -1, screen = name)) { PhoneFrontView(phone, look) }
        home = scope.layer(LayerOptions("kpui-phone-home", LayerLevel.Overlay, LayerEdge.entries.toSet(), reserve = -1, screen = name)) { PhoneHomeView(phone, look, on.name) }
        strip = scope.layer(LayerOptions("kpui-phone-strip", LayerLevel.Overlay, sides + LayerEdge.Bottom, height = PHONE_STRIP, reserve = PHONE_STRIP, screen = name)) { stripView }
        bar = scope.layer(LayerOptions("kpui-phone-bar", LayerLevel.Overlay, sides + LayerEdge.Top, height = on.height, reserve = PHONE_BAR, screen = name)) { PhoneBarView(phone, look) }
        follow()
    }

    private fun follow() {
        // Nothing to set before they are there, and openPhone comes back here.
        if (home == null) return
        val takesHome = phone.home.showing
        if (takesHome != homeTakes) { homeTakes = takesHome; home?.setLayerInput(if (takesHome) null else Rect(0f, 0f, 0f, 0f)) }
        val takesBar = if (phone.shade.showing) WIDE else if (phone.peek.open) PHONE_BAR + HEADS_UP else PHONE_BAR.toFloat()
        if (takesBar != barTakes) { barTakes = takesBar; bar?.setLayerInput(Rect(0f, 0f, WIDE, takesBar)) }
        // Only for looking for an app: else the keys belong to the app in front.
        val types = phone.drawer.open && phone.home.open
        if (types != homeTypes) { homeTypes = types; home?.setLayerKeyboard(if (types) LayerKeyboard.OnDemand else LayerKeyboard.None) }
    }

    private fun openLock(on: String, closed: () -> Unit): SdlWindow? {
        val options = LayerOptions("kpui-phone-lock", LayerLevel.Overlay, LayerEdge.entries.toSet(), reserve = -1, keyboard = LayerKeyboard.Exclusive, screen = on.ifEmpty { null })
        // A screen can go again before its surface is there.
        return try { scope.layer(options, look.current.palette.window) { PhoneLockView(phone, look, on) } } catch (error: IllegalStateException) { println("kpui-shell: ${error.message}"); null }
            ?.also { it.onClosed = closed }
    }
}

/** What the phone opens to: looked up each time it is locked, for a PIN can come and go. */
internal fun PhoneModel.secure() {
    val user = platform.posix.getpwuid(platform.posix.getuid())?.pointed?.pw_name?.toKString().orEmpty()
    val file = PinFile()
    if (!file.exists) pin = null
    else if (pin == null) pin = LockModel(user, check = PinCheck { typed -> Threads.aside { file.matches(typed) } }::check, open = ::unlock)
    val service = pamService()?.takeIf { user.isNotEmpty() && kpui_pam_load() != 0 }
    password = service?.let { LockModel(user, check = { typed -> Threads.aside { checkPassword(it, user, typed) } }, open = ::unlock) }
    asksPassword = pin == null
}

/** `kpui-shell phone-demo`: the phone in a window, with made-up apps and nothing behind its switches. Its PIN is 1234, its password "kpui". */
internal fun showPhoneDemo() = application {
    val phone = samplePhone()
    phone.pin = LockModel("demo", check = PinCheck { it == "1234" }::check, open = phone::unlock)
    phone.password = LockModel("demo", check = { Verdict(it == "kpui") }, open = phone::unlock)
    window("kpui phone", 400, 860) { PhoneScreen(phone, shellThemes()) }
}
