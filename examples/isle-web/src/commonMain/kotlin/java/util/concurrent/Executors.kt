package java.util.concurrent

/**
 * Java's threads for work in the background, by name. A page has one thread, so what is handed
 * over is done at once, and in the order it came.
 */
object Executors {
    fun newSingleThreadExecutor(thread: (() -> Unit) -> Thread): ExecutorService = ExecutorService()
}

/** Does what it is given before it returns. */
class ExecutorService internal constructor() {
    fun execute(task: () -> Unit) = task()

    fun submit(task: () -> Unit): Future {
        task()
        return Future()
    }
}

/** Work that is done already. */
class Future internal constructor() {
    fun get(timeout: Long, unit: TimeUnit) {}
}

/** Java's map for several threads; a page has one. */
object ConcurrentHashMap {
    fun <T> newKeySet(): MutableSet<T> = HashSet()
}

enum class TimeUnit { SECONDS }

/** The thread an executor would run; none is started. */
class Thread(task: () -> Unit, name: String) {
    var isDaemon = false
}
