package dev.kpui.examples.platform

/** Lets one thread at a time through, and the one that holds it as often as it asks. For a few steps, never for a wait. */
expect class Lock() {
    fun lock()

    fun unlock()
}

/** What [block] gives, with this lock held around it. */
inline fun <T> Lock.hold(block: () -> T): T {
    lock()
    try {
        return block()
    } finally {
        unlock()
    }
}
