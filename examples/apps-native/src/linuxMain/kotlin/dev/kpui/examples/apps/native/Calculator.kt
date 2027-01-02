package dev.kpui.examples.apps.native

import dev.kpui.Kpui
import dev.kpui.examples.apps.calculator.CalculatorModel
import dev.kpui.examples.apps.calculator.CalculatorView
import dev.kpui.examples.apps.calculator.calculatorSkins
import dev.kpui.examples.apps.skins.DesignedSkin
import dev.kpui.examples.apps.skins.SkinFolder
import dev.kpui.examples.platform.PosixFolder
import dev.kpui.native.NativeStorage
import dev.kpui.native.application

/**
 * The calculator. It counts with the decimals written in Kotlin (examples/platform), which give what
 * Java's give on a phone, and writes numbers with the signs of the user's locale. Its history and its
 * skin are kept with the JVM app's. `--skin=my-skin.json` shows a designer's skin and follows it
 * as it is saved (docs/SKINS.md), with what is wrong with it on the terminal.
 */
fun calculator(args: Array<String>) {
    prepare()
    val settings = Kpui.settings("calculator")
    val model = CalculatorModel(settings)
    val skins = calculatorSkins(settings, skinFolder("calculator"))
    // No way to hand a file on yet: the text of a skin that is made here can be copied.
    skins.hand = null
    application {
        argument(args, "skin")?.let { path ->
            skins.follow(designedSkin(path)::read) { check ->
                println(if (check.isClean) "$path: ${check.skin.name} is fine" else "$path:")
                check.issues.forEach { println("  $it") }
            }
        }
        window(title = "Calculator", width = 400, height = 720) { CalculatorView(model, skins = skins) }.onClosed = {
            skins.release()
            model.release()
        }
    }
}

/** The skin in the file at [path], a manifest or a ZIP file. */
internal fun designedSkin(path: String): DesignedSkin =
    // A name alone is a file of the folder the program was started in.
    DesignedSkin(PosixFolder(if ('/' in path) path.substringBeforeLast('/').ifEmpty { "/" } else "."), path.substringAfterLast('/'))

/** Where the skins of [app] that have pictures are kept, beside its settings: those of the JVM app. */
internal fun skinFolder(app: String): SkinFolder = SkinFolder(PosixFolder("${NativeStorage.configFolder("kpui-examples")}/skins/$app"))
