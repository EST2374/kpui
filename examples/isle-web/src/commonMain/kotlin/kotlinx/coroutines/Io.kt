package kotlinx.coroutines

/**
 * The dispatcher for work that waits on a disk or the network. A page has one thread and waits
 * on neither by blocking, so here it is the default one.
 */
val Dispatchers.IO: CoroutineDispatcher get() = Dispatchers.Default
