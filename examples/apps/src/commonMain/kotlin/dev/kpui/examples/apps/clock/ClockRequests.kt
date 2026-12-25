package dev.kpui.examples.apps.clock

/**
 * What other apps ask of the clock on Android, and which of it the clock does.
 *
 * The requests come in at a door of their own (the manifest's `ClockRequests`, an alias of the
 * clock's activity) that only lets an app through which declares Android's permission to set
 * alarms, as Android's own clock does. The clock's activity itself has to stay open to every
 * app, since the launcher starts it; a request that names it directly, around the door, sets
 * nothing.
 */
object ClockRequests {
    /** Android's `AlarmClock.ACTION_SET_ALARM`. */
    const val SET_ALARM = "android.intent.action.SET_ALARM"

    /** Android's `AlarmClock.ACTION_SET_TIMER`. */
    const val SET_TIMER = "android.intent.action.SET_TIMER"

    /** Android's `AlarmClock.ACTION_SHOW_ALARMS`. */
    const val SHOW_ALARMS = "android.intent.action.SHOW_ALARMS"

    /** Android's `AlarmClock.ACTION_SHOW_TIMERS`. */
    const val SHOW_TIMERS = "android.intent.action.SHOW_TIMERS"

    /** The permission an app declares to get through the door. */
    const val PERMISSION = "com.android.alarm.permission.SET_ALARM"

    /** The door's name in the manifest, in the development APK and in the released clock. */
    const val DOOR = "dev.kpui.examples.android.ClockRequests"

    /**
     * Whether the clock does what [action] asks, for a request that came to the component
     * named [component]. Showing a page harms nobody; an alarm or a timer is set only for a
     * request that came through the [DOOR].
     */
    fun taken(action: String?, component: String?): Boolean = when (action) {
        SET_ALARM, SET_TIMER -> component == DOOR
        else -> true
    }
}
