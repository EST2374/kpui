package dev.kpui.examples.android

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import dev.kpui.Kpui
import dev.kpui.android.setKpuiContent
import dev.kpui.examples.apps.calculator.CalculatorModel
import dev.kpui.examples.apps.calculator.CalculatorView
import dev.kpui.examples.apps.calculator.calculatorSkins

/**
 * The calculator of APPS-ROADMAP.md (W2). It answers `CATEGORY_APP_CALCULATOR`, so the system's
 * calculator tile and other apps' "open the calculator" land here. A skin (docs/SKINS.md) that
 * another app opens with it or shares with it is shown to the user, who adds it or not.
 */
class CalculatorActivity : Activity() {
    private val model by lazy { CalculatorModel(Kpui.settings("calculator")) }
    internal val skins by lazy { calculatorSkins(Kpui.settings("calculator")) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setKpuiContent { CalculatorView(model, skins = skins) }
        // Not again when Android brings the activity back.
        if (savedInstanceState == null) openSkin(intent)
    }

    private fun openSkin(intent: Intent) {
        val uri = if (intent.action == Intent.ACTION_VIEW) intent.data else sharedFiles(intent).firstOrNull()
        if (uri != null && isGiven(uri)) skins.offer(picked(uri))
    }

    override fun onDestroy() {
        model.release()
        skins.release()
        super.onDestroy()
    }
}
