package dev.kpui.examples.apps.chat

import dev.kpui.SettingsStore
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/**
 * [ChatAlerts] on a computer: nothing there ends a program that nobody looks at, so the chat can
 * simply go on once its window is closed, and does so only if the user wants it to. What they
 * chose is kept in [settings], under the names [PhoneAlerts] uses.
 */
class ComputerAlerts(private val settings: SettingsStore) : ChatAlerts {
    private val held = MutableStateFlow(
        AlertState(
            when (settings.lines(PhoneAlerts.WAY).firstOrNull()) {
                PhoneAlerts.OFF -> AlertWay.Off
                PhoneAlerts.CONNECTION -> AlertWay.Connection
                else -> null
            },
            listOf(AlertWay.Connection), computer = true,
        ),
    )
    override val state: StateFlow<AlertState> = held.asStateFlow()

    /** Whether the program goes on without its window. */
    val stays: Boolean get() = held.value.way == AlertWay.Connection

    override suspend fun choose(way: AlertWay) {
        settings.setLines(PhoneAlerts.WAY, listOf(if (way == AlertWay.Connection) PhoneAlerts.CONNECTION else PhoneAlerts.OFF))
        held.update { it.copy(way = way) }
    }
}
