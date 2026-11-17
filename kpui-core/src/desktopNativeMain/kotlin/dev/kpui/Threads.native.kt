package dev.kpui

import kotlin.native.concurrent.ThreadLocal
import kotlinx.coroutines.CoroutineDispatcher

/** One instance per thread, which is all [currentThread] needs: something to compare by identity. */
@ThreadLocal
private object ThreadToken

internal actual fun currentThread(): Any = ThreadToken

// There is no Dispatchers.Main on the native desktop; the host's event loop sets Kpui.uiDispatcher.
internal actual fun platformUiDispatcher(): CoroutineDispatcher? = null
