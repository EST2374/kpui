package java.util

/**
 * A time zone by Java's name, for the apps that still use Java's classes: the zone of
 * examples/platform, which the clock counts with and which asks the browser for the rules. It
 * answers to Java's names too (`id`, `getTimeZone`, `getDefault`, `getAvailableIDs`).
 */
typealias TimeZone = dev.kpui.examples.platform.Zone
