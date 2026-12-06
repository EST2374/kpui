package dev.kpui.examples.android

import android.app.Activity
import android.os.Bundle
import dev.kpui.android.KpuiView
import dev.kpui.android.setKpuiContent
import dev.kpui.examples.apps.messages.MessagesModel
import dev.kpui.examples.apps.messages.MessagesView

/** The messages app of APPS-ROADMAP.md: reads the phone's SMS and MMS (S1). */
class MessagesActivity : Activity() {
    private lateinit var view: KpuiView
    private val model by lazy {
        MessagesModel(AndroidAsker(this) { view }, AndroidMessages(this, AndroidContacts(this)), AndroidDates(this))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        view = setKpuiContent { MessagesView(model) }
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
