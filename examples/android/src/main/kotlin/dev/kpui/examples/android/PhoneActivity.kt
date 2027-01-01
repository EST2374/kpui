package dev.kpui.examples.android

import android.Manifest
import android.app.Activity
import android.app.role.RoleManager
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import dev.kpui.Kpui
import dev.kpui.android.KpuiView
import dev.kpui.android.setKpuiContent
import dev.kpui.examples.apps.contacts.stored.PhoneContacts
import dev.kpui.examples.apps.phone.PhoneModel
import dev.kpui.examples.apps.phone.PhoneTab
import dev.kpui.examples.apps.phone.PhoneView

/**
 * The phone app of APPS-ROADMAP.md: asks for contacts and calls (U1), lists the contacts (U3),
 * dials (T1) and shows the recent calls (T2). The contacts of the user's kpui-backend are among
 * the phone's where the user wants it ([OwnContacts]).
 */
class PhoneActivity : Activity() {
    private lateinit var view: KpuiView
    private val line by lazy { AndroidLine(this) { view } }
    private val own by lazy { OwnContacts.of(this) }
    private val onPhone by lazy { PhoneContacts(own.bridge, AndroidAsker(this) { view }) }
    private val model by lazy {
        PhoneModel(
            AndroidAsker(this) { view }, AndroidContacts(this), line, AndroidCalls(this), AndroidDates(this), Kpui.settings(CallScreener.STORE),
            blocker = AndroidBlockedNumbers(this), isDefault = { line.holdsDialerRole() },
        )
    }

    // A call can go on behind this app: after the call screen's "Add call", or when it is opened beside one.
    private val screen by lazy {
        PhoneView(model, account = own.sync.account(onPhone), call = PhoneCalls.model, onShowCall = { CallActivity.open(this) }, skins = PhoneCalls.skins)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        PhoneCalls.appContext = applicationContext
        view = setKpuiContent { screen }
        dialFrom(intent)
        // Not again when Android brings the activity back.
        if (savedInstanceState == null) offerSkin(intent, PhoneCalls.skins)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        dialFrom(intent)
        offerSkin(intent, PhoneCalls.skins, again = true)
    }

    // Another app's "dial this" (ACTION_DIAL or a tel: link) puts the number on the keypad; the
    // user places the call, as with every phone app.
    private fun dialFrom(intent: Intent?) {
        // The system's settings, where the user adds an account.
        if (intent?.action == ACCOUNT) {
            model.tab = PhoneTab.Contacts
            screen.showAccount()
            return
        }
        val number = intent?.data?.takeIf { it.scheme == "tel" }?.schemeSpecificPart ?: return
        model.tab = PhoneTab.Keypad
        model.dial.enter(number)
    }

    // Each time it comes to the front, since the user may have changed what it may do in the
    // system's settings meanwhile.
    override fun onResume() {
        super.onResume()
        model.resume()
        own.sync.sync.start()
        // What was changed while no process of the app was there to hear of it.
        own.exchangeSoon()
        // The default phone app shows its calls as notifications, which Android 13 asks for.
        if (Build.VERSION.SDK_INT >= 33 && getSystemService(RoleManager::class.java).isRoleHeld(RoleManager.ROLE_DIALER) &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 0)
        }
    }

    override fun onPause() {
        own.sync.sync.pause()
        super.onPause()
    }

    override fun onDestroy() {
        // The skins outlive this page, since the call screen has them too.
        if (isFinishing) PhoneCalls.skins.close()
        onPhone.release()
        model.release()
        line.release()
        super.onDestroy()
    }

    companion object {
        /** Opens the account screen of the contacts. */
        const val ACCOUNT = "dev.kpui.examples.android.CONTACTS_ACCOUNT"
    }
}
