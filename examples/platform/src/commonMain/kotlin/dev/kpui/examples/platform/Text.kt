package dev.kpui.examples.platform

/**
 * [length] of [bytes] from [from] on as text with one character for each byte (ISO 8859-1), so
 * that a place in the text is the place in the bytes: for searching bytes with what a system has
 * to search text.
 */
expect fun latin1(bytes: ByteArray, from: Int = 0, length: Int = bytes.size - from): String

/**
 * [bytes] as text in the encoding [charset] names, by a name as pages of the web and mails write
 * them ("windows-1252", "Shift_JIS", "utf-8"); `null` where the system knows no encoding of that
 * name. What is no text in the encoding becomes the replacement character. The encodings are the
 * system's own: Java's on the JVM and on Android, the C library's on Linux, the browser's in a page.
 */
expect fun textIn(bytes: ByteArray, charset: String): String?
