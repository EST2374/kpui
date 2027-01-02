package dev.kpui.examples.platform

/**
 * The SHA-1 of [bytes], 20 bytes. For the names and numbers that were made of it from the start and
 * have to stay what they are on every system; it protects nothing. On the JVM and on Android it is
 * Java's own, elsewhere Okio's.
 */
expect fun sha1(bytes: ByteArray): ByteArray

/**
 * The SHA-256 of [bytes], 32 bytes: the keys of the folders the calendars from the web are kept in are
 * made of it, and have to be the same on every system that opens such a folder. Java's own on the JVM
 * and on Android, elsewhere Okio's.
 */
expect fun sha256(bytes: ByteArray): ByteArray
