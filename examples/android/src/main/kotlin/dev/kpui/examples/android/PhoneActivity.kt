package dev.kpui.examples.android

import android.app.Activity
import android.os.Bundle
import dev.kpui.android.KpuiView
import dev.kpui.android.setKpuiContent
import dev.kpui.examples.apps.phone.PhoneModel
import dev.kpui.examples.apps.phone.PhoneView

/**
 * The phone app of APPS-ROADMAP.md: asks for contacts and calls (U1), lists the contacts (U3),
 * dials (T1) and shows the recent calls (T2).
 */
class PhoneActivity : Activity() {
    private lateinit var view: KpuiView
    private val line by lazy { AndroidLine(this) { view } }
    private val model by lazy {
        PhoneModel(AndroidAsker(this) { view }, AndroidContacts(this), line, AndroidCalls(this), AndroidDates(this))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        view = setKpuiContent { PhoneView(model) }
    }

    // Each time it comes to the front, since the user may have changed what it may do in the
    // system's settings meanwhile.
    override fun onResume() {
        super.onResume()
        model.resume()
    }

    override fun onDestroy() {
        model.release()
        line.release()
        super.onDestroy()
    }
}
