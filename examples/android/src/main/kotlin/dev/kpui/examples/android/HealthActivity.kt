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
import dev.kpui.examples.apps.health.HealthScreen
import dev.kpui.examples.apps.health.HealthView

/**
 * kpui Health of APPS-ROADMAP.md (W13). It asks for the step sensor once the user wants to
 * count; the counting itself goes on in [StepsService] when the activity is gone. The model is
 * the process's ([Health]), so it is not released here.
 */
class HealthActivity : Activity() {
    private lateinit var view: KpuiView
    private val model by lazy { Health.of(this) }
    private var access: AccessModel? = null
    private var asked = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Older Androids let every app read the sensor.
        if (Build.VERSION.SDK_INT >= 29 && model.steps.hasSensor) {
            access = AccessModel(Need(listOf(Steps.PERMISSION)), AndroidAsker(this) { view }).also { it.observe { answered(it.access) } }
        }
        view = setKpuiContent { HealthView(model, access) }
        // The screens come back after Android dropped the activity in the background.
        view.keepState("screens", model.stateSaver())
        view.keepState("steps", model.steps.stateSaver())
        if (savedInstanceState == null) open(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        open(intent)
    }

    // The page the widget or the notification stands for, with the overview below it.
    private fun open(intent: Intent) {
        val page = HealthScreen.entries.firstOrNull { it.name == intent.getStringExtra(PAGE) } ?: return
        if (model.nav.top != page) model.nav.reset(listOf(HealthScreen.Today, page))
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
        // Back from Android's page the use may be read now, and is to be kept from here on.
        ScreenTimeJob.plan(this, UsageAccess.allowed(this))
        model.resume()
        val access = access
        if (access != null) access.check() else if (model.steps.hasSensor) model.steps.allowed(true)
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
        private const val PAGE = "page"

        /** Opens kpui Health in its own task, at [page] or where it was. */
        fun intent(context: Context, page: HealthScreen? = null): Intent = Intent(context, HealthActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            .apply { if (page != null) putExtra(PAGE, page.name) }
    }
}
