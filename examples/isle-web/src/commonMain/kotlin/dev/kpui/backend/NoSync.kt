package dev.kpui.backend

import dev.kpui.Div
import dev.kpui.ParentElement
import kotlin.random.Random

/** What the pages name of the sync with kpui-backend, which needs the JVM's sockets: nothing makes one in the browser. */
class Sync private constructor() {
    companion object {
        /** A new UUIDv7, as the backend's client makes them: the time first, so ids made later sort later. */
        fun uuid7(millis: Long): String {
            val hex = (millis.toString(16).padStart(12, '0') + "7" + Random.nextBytes(10).toHexString()).toCharArray()
            hex[16] = "89ab"[Random.nextInt(4)]
            return hex.concatToString(0, 32).let { "${it.substring(0, 8)}-${it.substring(8, 12)}-${it.substring(12, 16)}-${it.substring(16, 20)}-${it.substring(20)}" }
        }
    }
}

fun ParentElement.outdatedNote(@Suppress("UNUSED_PARAMETER") sync: Sync, @Suppress("UNUSED_PARAMETER") look: Div.() -> Unit = {}) {}
