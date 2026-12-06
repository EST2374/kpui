package dev.kpui.examples.android

import android.app.Activity
import android.os.Bundle
import dev.kpui.android.KpuiView
import dev.kpui.android.setKpuiContent
import dev.kpui.examples.apps.phone.PhoneModel
import dev.kpui.examples.apps.phone.PhoneView

/** The phone app of APPS-ROADMAP.md; so far it asks for contacts and calls (U1). */
class PhoneActivity : Activity() {
    private lateinit var view: KpuiView
    private val model = PhoneModel(AndroidAsker(this) { view })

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
        super.onDestroy()
    }
}
