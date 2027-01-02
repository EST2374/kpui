package dev.kpui.examples.platform

/**
 * The SHA-1 of [bytes], 20 bytes. For the names and numbers that were made of it from the start and
 * have to stay what they are on every system; it protects nothing. On the JVM and on Android it is
 * Java's own, elsewhere Okio's.
 */
expect fun sha1(bytes: ByteArray): ByteArray
