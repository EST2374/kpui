package dev.kpui.examples.apps

import dev.kpui.*

/**
 * The question before an editor is left with something changed in it, which [leave] then throws
 * away: a back swipe is easily made by accident. Shown with [confirmDialog], as every question
 * before something is deleted.
 */
fun discardChanges(detail: String = "What you changed is not saved yet.", leave: () -> Unit) =
    Confirmation("Discard your changes?", detail, "Discard", cancel = "Keep editing", run = leave)

/** "1 photo" or "3 photos". */
fun counted(count: Int, one: String, many: String = one + "s"): String = "$count ${if (count == 1) one else many}"
