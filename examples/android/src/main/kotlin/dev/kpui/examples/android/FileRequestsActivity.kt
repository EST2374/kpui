package dev.kpui.examples.android

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import dev.kpui.*
import dev.kpui.android.AndroidFiles
import dev.kpui.android.setKpuiContent

/**
 * A check for picking and sharing files (K5) on a phone, in the debug build only and with no icon of its own:
 * `adb shell am start -n dev.kpui.examples.gallery/dev.kpui.examples.android.FileRequestsActivity`.
 * "Pick" opens the system's picker, "Share" offers two files of one name and one whose name
 * points out of its folder, and an explicit `ACTION_SEND` to the activity shows what
 * [AndroidFiles.received] reads from it.
 */
class FileRequestsActivity : Activity() {
    private val demo = FileRequestsDemo()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setKpuiContent { demo }
        receive(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        receive(intent)
    }

    private fun receive(intent: Intent) {
        val files = AndroidFiles.received(intent)
        if (files.isNotEmpty()) demo.show("Received", files)
    }
}

/** Two buttons and what the last pick, share or share to the app answered. */
private class FileRequestsDemo : View() {
    private var report by state("Nothing yet")

    fun show(what: String, files: List<PickedFile>) {
        launch {
            val first = files.first().read().decodeToString().take(40)
            report = "$what ${files.size}: " + files.joinToString { "${it.name} (${it.size ?: "?"} B)" } + "\nFirst: $first"
        }
    }

    override fun render(): Element = div {
        val safe = SystemAppearance.safeArea
        col(); sizeFull(); gap(16.px); p(24.px); pt((safe.top + 24f).px)
        bg(theme.palette.window)
        button("Pick") {
            id("pick")
            onClick { event ->
                val window = event.window
                launch {
                    val files = window.pickFiles(multiple = true)
                    if (files.isEmpty()) report = "Picked nothing" else show("Picked", files)
                }
            }
        }
        button("Share") {
            id("share")
            onClick { event ->
                val window = event.window
                launch {
                    val note = "hello from kpui".encodeToByteArray()
                    window.shareFiles(
                        listOf(
                            SharedFile("note.txt", "text/plain", note),
                            SharedFile("note.txt", "text/plain", note),
                            SharedFile("../../shared_prefs/evil.txt", "text/plain", note),
                        ),
                        subject = "kpui K5 check",
                    )
                    report = "Share sheet shown"
                }
            }
        }
        text(report) { textSize(16.px); color(theme.palette.text) }
    }
}
