package dev.kpui.examples.apps.chat

import dev.kpui.*
import kotlinx.coroutines.flow.StateFlow

/**
 * How the user hears of messages while the app is closed, on a device where that is a choice:
 * a phone ends what nobody looks at. Where [ChatModel.alerts] is `null` nothing is asked.
 */
interface ChatAlerts {
    val state: StateFlow<AlertState>

    /** Has messages come by [way] from now on. Throws [ChatProblem] when that is not possible after all. */
    suspend fun choose(way: AlertWay)
}

data class AlertState(
    /** What the user chose, or `null` as long as they have not said anything. */
    val way: AlertWay? = null,
    /** What this device has to offer besides [AlertWay.Off], the one that is easiest on the battery first. */
    val ways: List<AlertWay> = emptyList(),
    /** Why messages don't come at the moment although they should, in plain words. */
    val trouble: String? = null,
)

/** One way for a message to reach a closed app. */
sealed interface AlertWay {
    /** Messages wait until the user opens the app. */
    data object Off : AlertWay

    /** The app keeps its own connection to the server. */
    data object Connection : AlertWay

    /** Another app wakes this one up; it keeps one connection for all apps ([UnifiedPush](https://unifiedpush.org/)). */
    data class Through(val app: String, val name: String) : AlertWay
}

/** What a way is called, and what it means for the user. */
private val AlertWay.words: Pair<String, String>
    get() = when (this) {
        AlertWay.Off -> "Not at all" to "Messages wait until you open the app"
        AlertWay.Connection -> "On its own" to "Stays connected, which uses more battery"
        is AlertWay.Through -> "Through $name" to "One connection for all your apps, so the battery lasts longer"
    }

/** What stands beside the setting that leads to [alertWays]. */
internal val AlertState.line: String
    get() = when {
        way == null || way == AlertWay.Off -> "Messages wait until you open the app"
        trouble != null -> "Does not work at the moment"
        way is AlertWay.Through -> "They come through ${way.name}"
        else -> "They come at once"
    }

/** The page where the user picks how messages reach them. */
internal fun Div.alertWays(model: ChatModel) {
    val state = model.alerts ?: return
    text("How messages reach you while the app is closed.") { size(15.px); lineHeight(1.45f); color(theme.palette.textMuted); px(20.px); pb(14.px) }
    state.trouble?.let { trouble ->
        text(trouble) { size(15.px); lineHeight(1.45f); color(theme.palette.danger); px(20.px); pb(14.px) }
    }
    sheetOfRows {
        for (way in state.ways + AlertWay.Off) {
            val (title, line) = way.words
            val chosen = way == (state.way ?: AlertWay.Off)
            settingRow(
                when (way) {
                    AlertWay.Off -> ChatIcons.BellOff
                    AlertWay.Connection -> ChatIcons.Server
                    is AlertWay.Through -> ChatIcons.Bell
                },
                title, line, "alert-${(way as? AlertWay.Through)?.app ?: way}", onClick = { model.alertBy(way) },
            ) { radio(chosen, style = { id("radio"); label(title) }) { model.alertBy(way) } }
        }
    }
    if (state.ways.none { it is AlertWay.Through }) {
        text("An app such as ntfy can wake this one and others like it, with a single connection for all of them. Once it is installed, you can choose it here.") {
            size(14.px); lineHeight(1.45f); color(theme.palette.textMuted); px(20.px); pt(14.px)
        }
    }
}
