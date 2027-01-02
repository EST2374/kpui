package dev.kpui.examples.platform

/**
 * How many bytes the program may still take before the system refuses them or pushes other
 * programs out, for what reads as much as fits (a log kept in memory); `null` where nothing says,
 * as for a page in a browser. On the JVM and on Android it is what is left of the heap, on Linux
 * what the kernel counts as available.
 */
expect fun memoryLeft(): Long?
