package dev.kpui.examples.messenger

import io.ktor.client.engine.HttpClientEngine
import io.ktor.client.engine.okhttp.OkHttp

/** What talks to the servers where nobody names something else: the only engine of Ktor's that Android and the desktop share and that speaks HTTP/2. */
internal fun platformEngine(): HttpClientEngine = OkHttp.create()
