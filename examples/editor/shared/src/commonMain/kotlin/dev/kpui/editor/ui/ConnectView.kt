package dev.kpui.editor.ui

import dev.kpui.*
import dev.kpui.editor.model.remote.RemoteException
import kotlinx.coroutines.CancellationException

/**
 * The form for a project on another machine (stage EM4): the host's [address] as `host:port`
 * and its [token], which `kpui-editor --serve` prints there. [connect] does the rest (it
 * throws [RemoteException] with what to show when the host refuses or cannot be reached);
 * [cancel] goes back.
 */
class ConnectView(
    address: String,
    token: String,
    private val connect: suspend (address: String, token: String) -> Unit,
    private val cancel: () -> Unit,
) : View() {
    /** The host as `host:port`. */
    var address: String by state(address)

    /** The token the host printed. */
    var token: String by state(token)

    /** Why the last try failed, or `null`. */
    var problem: String? by state(null)
        private set

    /** Whether a try is under way. */
    var busy: Boolean by state(false)
        private set

    /** Connects with what the fields hold now, as the button does. */
    fun connectNow() {
        if (busy || address.isBlank() || token.isBlank()) return
        busy = true
        problem = null
        val address = address.trim()
        val token = token.trim()
        launch {
            try {
                connect(address, token)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: RemoteException) {
                problem = failure.message
            } catch (failure: Exception) {
                problem = failure.message ?: failure::class.simpleName
            } finally {
                busy = false
            }
        }
    }

    override fun render(): Element = surface {
        col(); sizeFull(); px(24.px); gap(12.px)
        // Below the status bar, where the phone's window starts behind it.
        pt((SystemAppearance.safeArea.top + 32f).px)
        val palette = theme.palette
        text("Open a project on a computer") { semibold(); textSize(20.px) }
        text("On the computer, start the editor with --serve and the project's folder; it prints the token.") {
            textColor(palette.textMuted)
        }
        text("Computer") { textColor(palette.textMuted); textSize(13.px) }
        textField(address, placeholder = "host:port", style = { id("address"); wFull(); literal() }) { address = it }
        text("Token") { textColor(palette.textMuted); textSize(13.px) }
        // Dots, and a keyboard that neither suggests nor learns it: the token opens the computer.
        textField(token, placeholder = "Token", style = { id("token"); wFull(); password(); onSubmit { connectNow() } }) { token = it }
        problem?.let { text(it) { textColor(palette.danger) } }
        div {
            row(); gap(8.px); justifyEnd()
            button("Cancel", ButtonVariant.Ghost) { onClick { cancel() } }
            button(if (busy) "Connecting…" else "Connect", ButtonVariant.Primary, enabled = !busy) { onClick { connectNow() } }
        }
    }
}
