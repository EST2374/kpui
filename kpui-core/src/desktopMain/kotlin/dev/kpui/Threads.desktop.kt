package dev.kpui

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers

internal actual fun currentThread(): Any = Thread.currentThread()

// kotlinx-coroutines-swing makes this the AWT event thread, where the desktop host draws.
internal actual fun platformUiDispatcher(): CoroutineDispatcher? = Dispatchers.Main
