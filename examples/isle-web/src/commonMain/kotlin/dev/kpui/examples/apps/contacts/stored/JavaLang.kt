package dev.kpui.examples.apps.contacts.stored

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers

// What the JVM brings into every file, for the contacts in files.

internal typealias System = java.lang.System

internal val Dispatchers.IO: CoroutineDispatcher get() = Dispatchers.Default

internal fun String.toByteArray(): ByteArray = encodeToByteArray()
