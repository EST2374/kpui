package dev.kpui.examples.apps

import dev.kpui.SavedState
import dev.kpui.StateSaver

/**
 * Hands what this saver saves to [into] through text, as Android does across an activity's
 * recreation and the process ending in the background (issue #28).
 */
internal fun StateSaver.saveInto(into: StateSaver) {
    val saved = SavedState()
    save(saved)
    into.restore(SavedState.decode(saved.encode())!!)
}
