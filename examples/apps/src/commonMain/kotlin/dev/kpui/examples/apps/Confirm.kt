package dev.kpui.examples.apps

import dev.kpui.*

/**
 * A question asked before something is deleted or removed: the dialog's [title], a line on
 * what happens ([detail]), the button that does it ([action]) and what it does ([run]), and the
 * one that leaves everything as it is ([stay]). Every app asks one before it deletes, so that a
 * stray tap loses nothing.
 */
class Confirmation(val title: String, val detail: String, val action: String = "Delete", val stay: String = "Cancel", val run: () -> Unit)

/**
 * The question before an editor is left with something changed in it, which [leave] then throws
 * away: a back swipe is easily made by accident.
 */
fun discardChanges(detail: String = "What you changed is not saved yet.", leave: () -> Unit) =
    Confirmation("Discard your changes?", detail, action = "Discard", stay = "Keep editing", run = leave)

/**
 * Asks [asking] in a dialog while it is not `null`; [close] sets it back to `null`, after a
 * [Confirmation.stay], a tap beside the dialog, or once [Confirmation.run] ran. The buttons are
 * `confirm-cancel` and `confirm-delete`.
 */
fun ParentElement.confirmDialog(asking: Confirmation?, close: () -> Unit) =
    dialog(asking != null, onClose = close, title = asking?.title) {
        if (asking != null) {
            text(asking.detail) { color(theme.palette.textMuted) }
            div {
                row(); gap(8.px); justifyEnd()
                button(asking.stay) { id("confirm-cancel"); onClick { close() } }
                button(asking.action, ButtonVariant.Danger) {
                    id("confirm-delete")
                    onClick {
                        close()
                        asking.run()
                    }
                }
            }
        }
    }

/** "1 photo" or "3 photos". */
fun counted(count: Int, one: String, many: String = one + "s"): String = "$count ${if (count == 1) one else many}"
