package dev.kpui.examples.apps

import dev.kpui.*

/**
 * A question asked before something is deleted or removed: the dialog's [title], a line on
 * what happens ([detail]), the button that does it ([action]) and what it does ([run]). Every
 * app asks one before it deletes, so that a stray tap loses nothing.
 */
class Confirmation(val title: String, val detail: String, val action: String = "Delete", val run: () -> Unit)

/**
 * Asks [asking] in a dialog while it is not `null`; [close] sets it back to `null`, after a
 * "Cancel", a tap beside the dialog, or once [Confirmation.run] ran. The buttons are
 * `confirm-cancel` and `confirm-delete`.
 */
fun ParentElement.confirmDialog(asking: Confirmation?, close: () -> Unit) =
    dialog(asking != null, onClose = close, title = asking?.title) {
        if (asking != null) {
            text(asking.detail) { color(theme.palette.textMuted) }
            div {
                row(); gap(8.px); justifyEnd()
                button("Cancel") { id("confirm-cancel"); onClick { close() } }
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
