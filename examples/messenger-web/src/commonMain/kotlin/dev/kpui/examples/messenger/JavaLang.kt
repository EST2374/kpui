package dev.kpui.examples.messenger

import io.ktor.client.engine.HttpClientEngine
import io.ktor.client.engine.js.Js
import kotlin.time.Clock
import kotlin.uuid.ExperimentalUuidApi
import kotlin.uuid.Uuid

// What the Matrix side of the chats (examples/messenger-matrix) takes from the JVM: what that
// brings into a file unasked, and the few functions that module has in files of their own for it.

// A page has one thread.
internal annotation class Volatile

internal object System {
    fun currentTimeMillis(): Long = Clock.System.now().toEpochMilliseconds()
}

/** What talks to the servers: the browser's own `fetch`. */
internal fun platformEngine(): HttpClientEngine = Js.create()

/** Nobody can guess it: 122 bits from the browser's source for secrets. */
@OptIn(ExperimentalUuidApi::class)
internal fun randomWord(): String = Uuid.random().toHexString()
