package java.io

/** What the apps' platforms throw when reading or writing fails, by Java's name. */
open class IOException(message: String? = null, cause: Throwable? = null) : Exception(message, cause)
