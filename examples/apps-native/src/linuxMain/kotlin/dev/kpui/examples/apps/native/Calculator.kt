package dev.kpui.examples.apps.native

import dev.kpui.Kpui
import dev.kpui.examples.apps.calculator.CalculatorModel
import dev.kpui.examples.apps.calculator.CalculatorView
import dev.kpui.examples.apps.calculator.calculatorSkins
import dev.kpui.examples.platform.IOException
import dev.kpui.examples.platform.PosixFolder
import dev.kpui.examples.platform.readText
import dev.kpui.examples.platform.waitingDispatcher
import dev.kpui.native.application
import kotlinx.coroutines.withContext

/**
 * The calculator. It counts with the decimals written in Kotlin (examples/platform), which give what
 * Java's give on a phone, and writes numbers with the signs of the user's locale. Its history and its
 * skin are kept with the JVM app's. `--skin=my-skin.json` shows a designer's manifest and follows it
 * as it is saved (docs/SKINS.md), with what is wrong with it on the terminal.
 */
fun calculator(args: Array<String>) {
    prepare()
    val settings = Kpui.settings("calculator")
    val model = CalculatorModel(settings)
    val skins = calculatorSkins(settings)
    application {
        argument(args, "skin")?.let { path ->
            skins.follow(read = { withContext(waitingDispatcher) { textOf(path) } }) { check ->
                println(if (check.isClean) "$path: ${check.skin?.name} is fine" else "$path:")
                check.issues.forEach { println("  $it") }
            }
        }
        window(title = "Calculator", width = 400, height = 720) { CalculatorView(model, skins = skins) }.onClosed = {
            skins.release()
            model.release()
        }
    }
}

/** What the file at [path] says, or `null` while it cannot be read: an editor may be halfway through saving it. */
internal fun textOf(path: String): String? = try {
    // A name alone is a file of the folder the program was started in.
    PosixFolder(if ('/' in path) path.substringBeforeLast('/') else ".").readText(path.substringAfterLast('/'))
} catch (e: IOException) {
    null
}
