package dev.kpui.shell.phone

import dev.kpui.*
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay

/** How long after a surface went, or could not be made, it is made again: one whose screen is just going would else be tried without a pause. */
internal const val COVER_AGAIN_MILLIS = 100L

/** How long what lies below the lock screen has to be drawn before that is taken away for the first time. */
internal const val FIRST_DRAWN_MILLIS = 300L

/**
 * Which of the phone's surfaces there are, and in which order they are made: of those on one level a
 * compositor shows the later one over the earlier one. While the phone is locked, each screen has the lock
 * screen over everything else, also one that is plugged in meanwhile or whose surface the compositor took
 * away. The rest ([openPhone]) is made once the phone was opened for the first time and not before: it
 * would be seen until the lock screen is there, or lie over it.
 *
 * [S] is a surface. [openLock] makes the lock screen's on the screen of that name, null where that cannot be
 * now, and calls `closed` when it is gone. [secure] looks up what the phone opens to, once each time it is locked.
 */
internal class PhoneLayers<S : Any>(
    private val phone: PhoneModel,
    private val secure: () -> Unit,
    private val openLock: (screen: String, closed: () -> Unit) -> S?,
    private val closeLock: (S) -> Unit,
    private val openPhone: () -> Unit,
) : Entity() {
    /** The lock screen's surfaces by the names of their screens. */
    private val locks = HashMap<String, S>()
    private var screens = emptyList<String>()
    private var secured = false
    private var opened = false
    private var again: Job? = null

    init {
        // Not at once: the press that opened the phone is still being handled by its window.
        observe(phone) { if (if (phone.locked) uncovered().isNotEmpty() else locks.isNotEmpty() || !opened) launch { fit() } }
    }

    /** The screens are [names] now. What a locked phone needs is made before this returns. */
    fun followScreens(names: List<String>) {
        screens = names
        if (phone.locked) cover() else launch { fit() }
    }

    private suspend fun fit() { if (phone.locked) cover() else uncover() }

    private fun uncovered() = phone.screensToCover(screens, locks.keys)

    private fun cover() {
        if (!secured) { secured = true; secure() }
        for (name in uncovered()) {
            var lock: S? = null
            lock = openLock(name) { if (lock != null && locks[name] === lock) { locks.remove(name); coverAgain() } }
            if (lock != null) locks[name] = lock else coverAgain()
        }
    }

    /** One try for all the screens, however many of them have nothing. */
    private fun coverAgain() {
        if (again != null) return
        again = launch {
            delay(COVER_AGAIN_MILLIS)
            again = null
            if (phone.locked) cover()
        }
    }

    private suspend fun uncover() {
        secured = false
        // Forgotten first: should the phone be locked again meanwhile, it gets new ones, over what was made since.
        val before = locks.values.toList()
        locks.clear()
        if (!opened && screens.isNotEmpty()) {
            opened = true
            openPhone()
            if (before.isNotEmpty()) delay(FIRST_DRAWN_MILLIS)
        }
        for (lock in before) closeLock(lock)
    }
}
