package dev.kpui.examples.android

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import dev.kpui.android.KpuiView
import dev.kpui.android.setKpuiContent
import dev.kpui.examples.apps.Access
import dev.kpui.examples.apps.AccessModel
import dev.kpui.examples.apps.Need
import dev.kpui.examples.apps.steps.StepsView

/**
 * The step counter of APPS-ROADMAP.md (W13). It asks for the step sensor once the user wants to
 * count; the counting itself goes on in [StepsService] when the activity is gone. The model is
 * the process's ([Steps]), so it is not released here.
 */
class StepsActivity : Activity() {
    private lateinit var view: KpuiView
    private val model by lazy { Steps.of(this) }
    private var access: AccessModel? = null
    private var asked = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Older Androids let every app read the sensor.
        if (Build.VERSION.SDK_INT >= 29 && model.hasSensor) {
            access = AccessModel(Need(listOf(Steps.PERMISSION)), AndroidAsker(this) { view }).also { it.observe { answered(it.access) } }
        }
        view = setKpuiContent { StepsView(model, access) }
        // The screens come back after Android dropped the activity in the background.
        view.keepState("screens", model.stateSaver())
    }

    // The steps are counted without this one too, only their notification does not show then. It
    // is asked for right after the user said yes to the counting, not on a later start.
    private fun answered(access: Access) {
        val now = asked && access == Access.Granted
        asked = access == Access.Asking
        if (now && Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 0)
        }
    }

    override fun onResume() {
        super.onResume()
        model.resume()
        val access = access
        if (access != null) access.check() else if (model.hasSensor) model.allowed(true)
    }

    override fun onPause() {
        model.pause()
        super.onPause()
    }

    override fun onDestroy() {
        access?.release()
        super.onDestroy()
    }

    companion object {
        /** Opens the step counter, in its own task. */
        fun intent(context: Context): Intent = Intent(context, StepsActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
}
