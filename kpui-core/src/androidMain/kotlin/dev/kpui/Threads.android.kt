package dev.kpui

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers

internal actual fun currentThread(): Any = Thread.currentThread()

internal actual fun platformUiDispatcher(): CoroutineDispatcher? = Dispatchers.Main
