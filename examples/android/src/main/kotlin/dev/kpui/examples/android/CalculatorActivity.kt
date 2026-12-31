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
 * calculator tile and other apps' "open the calculator" land here.
 */
class CalculatorActivity : Activity() {
    private val model by lazy { CalculatorModel(Kpui.settings("calculator")) }
    private val skins by lazy { calculatorSkins(Kpui.settings("calculator")) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setKpuiContent { CalculatorView(model, skins = skins) }
    }

    override fun onDestroy() {
        model.release()
        skins.release()
        super.onDestroy()
    }
}
