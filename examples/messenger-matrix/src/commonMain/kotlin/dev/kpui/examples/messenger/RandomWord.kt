package dev.kpui.examples.messenger

import java.security.SecureRandom

/** Nobody can guess it. */
internal fun randomWord(): String = ByteArray(16).also { SecureRandom().nextBytes(it) }.joinToString("") { "%02x".format(it) }
