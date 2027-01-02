package dev.kpui.examples.platform

/** The clock on the wall, where this device is: the time and how far it is from UTC here. */
interface WallClock {
    /** Milliseconds since 1970 (UTC). */
    fun now(): Long

    /** How far the local time at [millis] is ahead of UTC, in milliseconds, summer time included. */
    fun offset(millis: Long): Long

    /** Whether the user reads the time with twelve hours ("7:02 PM"). */
    val twelveHours: Boolean
}

/** The system's clock in the time zone it is set to. */
expect val systemClock: WallClock

/** The language of the user's system, as two or three small letters (ISO 639): "en", "de". */
expect val systemLanguage: String

/** The country the user's system is set to, as two capital letters (ISO 3166): "AT", "DE". Empty where it names none. */
expect val systemCountry: String
