package dev.kpui.examples.isle.web

import dev.kpui.Entity
import dev.kpui.examples.apps.OpenPlace
import dev.kpui.examples.apps.SaidException

/** A folder of the user's own that the browser lets the page use: to change what is in it, or to be read only. */
internal class OwnFolder(val handle: JsAny, val readOnly: Boolean) {
    val name: String get() = nameOf(handle)
}

/**
 * The way from an app in a page to a folder of the user's own: asking for one, and opening the
 * last one again. A folder that the page may change is known at the next visit too, when the
 * browser may ask again whether the page may use it. [app] is the name it is kept under, and [show]
 * puts a folder in front.
 */
internal class OwnFolders(private val app: String, private val folders: DiskFolders, private val show: (OwnFolder) -> Unit) : Entity() {
    // The folder that was opened last, at this visit or the one before.
    private var last: OwnFolder? by state(null)
    private var looked = false

    /** Shows the last folder if the browser lets the page have it without a question; only the first call looks. */
    fun openLast() {
        if (looked || !folders.canPick()) return
        looked = true
        launch {
            val kept = OwnFolder(runCatching { folders.kept(app).answer("") }.getOrNull() ?: return@launch, readOnly = false)
            // One that was chosen meanwhile stays.
            if (last != null) return@launch
            last = kept
            if (mayUse(kept, ask = false)) show(kept)
        }
    }

    /** The last folder, if there is one, which may need the user's word again. */
    val before: OpenPlace?
        get() = last?.let { folder ->
            OpenPlace(folder.name, "Opened before") {
                if (!mayUse(folder, ask = true)) throw SaidException("The browser was not allowed to use \"${folder.name}\"")
                show(folder)
            }
        }

    /** Asks the user for a folder, as the menu entry [name]. */
    fun picking(name: String) = OpenPlace(name, if (folders.canPick()) "On this device" else "On this device, to look at only") {
        if (folders.canPick()) {
            folders.pick().answer("")?.let { handle ->
                // Without it the folder opens all the same, and has to be chosen again next time.
                runCatching { folders.keep(app, handle).answer("") }
                open(OwnFolder(handle, readOnly = false))
            }
        } else {
            folders.pickToRead().answer("")?.let { open(OwnFolder(it, readOnly = true)) }
        }
    }

    private fun open(folder: OwnFolder) {
        last = folder
        show(folder)
    }

    private suspend fun mayUse(folder: OwnFolder, ask: Boolean): Boolean =
        runCatching { asText(folders.permission(folder.handle, ask).answer("")!!) }.getOrNull() == "granted"
}
