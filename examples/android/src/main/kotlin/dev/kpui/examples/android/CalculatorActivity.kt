package dev.kpui.examples.android

import android.app.Activity
import android.os.Bundle
import dev.kpui.Kpui
import dev.kpui.android.setKpuiContent
import dev.kpui.examples.apps.calculator.CalculatorModel
import dev.kpui.examples.apps.calculator.CalculatorView
import dev.kpui.examples.apps.calculator.calculatorSkins

/**
 * The calculator of APPS-ROADMAP.md (W2). It answers `CATEGORY_APP_CALCULATOR`, so the system's
 * calculator tile and other apps' "open the calculator" land here. A skin that another app opens
 * with it or shares with it is shown to the user ([offerSkin]).
 */
class CalculatorActivity : Activity() {
    private val model by lazy { CalculatorModel(Kpui.settings("calculator")) }
    internal val skins by lazy { calculatorSkins(Kpui.settings("calculator"), skinFolder(this, "calculator")) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setKpuiContent { CalculatorView(model, skins = skins) }
        // Not again when Android brings the activity back.
        if (savedInstanceState == null) offerSkin(intent, skins)
    }

    override fun onDestroy() {
        model.release()
        skins.release()
        super.onDestroy()
    }
}
