package dev.kpui.backend

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.IOException
import java.net.Inet4Address
import java.net.InetAddress
import java.net.NetworkInterface
import java.net.URI

/**
 * A platform that lets an app reach the devices of the user's own network only once the user
 * allows it: Android from version 17 on, where a server at home is out of reach without. The
 * calls fail there as if the server were off, after the whole time limit, so [Backend] asks here.
 */
interface HomeNetwork {
    /** The platform's name of the permission, for a [dev.kpui.PermissionRequest]. */
    val permission: String

    /** Whether the app has it now. */
    val allowed: Boolean

    companion object {
        /**
         * Whether [server], an address as [Backend.normalize] writes it, is in the user's own
         * network and not on this device or on the internet. A name is looked up for it; one that
         * nobody knows counts as elsewhere.
         */
        suspend fun has(server: String): Boolean {
            val host = try {
                URI(server).host?.removeSurrounding("[", "]")
            } catch (e: java.net.URISyntaxException) {
                null
            } ?: return false
            // Such a name is asked of the network's devices themselves, which needs the permission too.
            if (host.endsWith(".local", ignoreCase = true)) return true
            return withContext(Dispatchers.IO) {
                try {
                    InetAddress.getAllByName(host).any(::isNear)
                } catch (e: IOException) {
                    false
                }
            }
        }

        internal fun isNear(address: InetAddress): Boolean {
            if (address.isLoopbackAddress) return false
            if (address.isSiteLocalAddress || address.isLinkLocalAddress) return true
            val bytes = address.address
            val first = bytes[0].toInt() and 0xff
            if (address is Inet4Address) {
                // 100.64.0.0/10, which providers and some home networks use inside.
                if (first == 100 && (bytes[1].toInt() and 0xc0) == 0x40) return true
            } else if (first and 0xfe == 0xfc) {
                // fc00::/7, IPv6's addresses for private networks.
                return true
            }
            // With IPv6 a device at home has an address of the internet's: what this device's own network covers.
            val interfaces = try {
                NetworkInterface.getNetworkInterfaces()?.toList().orEmpty()
            } catch (e: IOException) {
                emptyList()
            }
            return interfaces.any { one -> one.interfaceAddresses.any { covers(it.address.address, it.networkPrefixLength.toInt(), bytes) } }
        }

        /** Whether [other] shares its first [prefix] bits with [own]. */
        internal fun covers(own: ByteArray, prefix: Int, other: ByteArray): Boolean {
            if (own.size != other.size || prefix <= 0 || prefix > own.size * 8) return false
            for (bit in 0 until prefix) {
                val mask = 0x80 shr (bit % 8)
                if ((own[bit / 8].toInt() xor other[bit / 8].toInt()) and mask != 0) return false
            }
            return true
        }
    }
}
