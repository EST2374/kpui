package kotlinx.coroutines

/**
 * The dispatcher for work that waits on a disk or the network. A page has one thread and waits
 * on neither by blocking, so here it is the default one.
 */
val Dispatchers.IO: CoroutineDispatcher get() = Dispatchers.Default

/** The page's own executor does its work at once ([java.util.concurrent.Executors]). */
fun java.util.concurrent.ExecutorService.asCoroutineDispatcher(): CoroutineDispatcher = Dispatchers.Default
