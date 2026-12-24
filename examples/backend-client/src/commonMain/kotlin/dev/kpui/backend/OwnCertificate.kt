package dev.kpui.backend

import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.security.cert.Certificate
import java.security.cert.CertificateException
import java.security.cert.X509Certificate
import java.util.concurrent.ConcurrentHashMap
import javax.net.ssl.HttpsURLConnection
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLSocketFactory
import javax.net.ssl.X509TrustManager

/**
 * A server that vouches for itself: kpui-backend on a computer at home has no domain, so no
 * authority confirms its certificate. The user compares [code] with the one that the server shows,
 * and [Backend.trust] then takes this certificate, and no other, at [address].
 */
class UnknownServer(
    /** The server's address, as [Backend.normalize] writes it. */
    val address: String,
    /** The SHA-256 of its certificate, in hexadecimal digits. */
    val certificate: String,
    /** Whether another certificate was taken at this address before. */
    val changed: Boolean,
) {
    /**
     * What the user compares: the first 80 bits of [certificate] in Crockford's base 32, which has
     * no letter that looks like a digit, such as `7KQ4-M2XF-9TRW-3HBC`. The server computes the same.
     */
    val code: String = certificate.take(20).chunked(5).joinToString("-") { part ->
        val bits = part.toInt(16)
        String(CharArray(4) { DIGITS[bits shr (15 - 5 * it) and 31] })
    }

    private companion object {
        const val DIGITS = "0123456789ABCDEFGHJKMNPQRSTVWXYZ"
    }
}

/** The server showed a certificate that nobody vouches for and the user has not taken; nothing was sent to it. */
class UnknownServerException(val server: UnknownServer) : IOException("The certificate of ${server.address} is not known")

/** Certificates that the user took, or is asked about, in place of an authority's. */
internal object OwnCertificate {
    fun hashOf(certificate: Certificate): String =
        MessageDigest.getInstance("SHA-256").digest(certificate.encoded).joinToString("") { "%02x".format(it) }

    // Kept for the process: connections and sessions are reused only with the same factory.
    private val factories = ConcurrentHashMap<String, SSLSocketFactory>()

    /** Makes [connection] accept a server with the certificate [hash] alone, whatever name it is reached by. */
    fun require(connection: HttpsURLConnection, hash: String) {
        connection.sslSocketFactory = factories.getOrPut(hash) { factory(Only(hash)) }
        connection.setHostnameVerifier { _, session -> hashOf(session.peerCertificates.first()) == hash }
    }

    /**
     * The hash of the certificate that the server at [address] shows, or `null` when it shows none.
     * The connection ends there: what stands at the address learns nothing but that somebody called.
     */
    fun ask(address: String, timeoutMillis: Int): String? {
        val connection = URL(address).openConnection() as HttpURLConnection
        if (connection !is HttpsURLConnection) return null
        val only = Only(null)
        try {
            connection.sslSocketFactory = factory(only)
            connection.connectTimeout = timeoutMillis
            connection.readTimeout = timeoutMillis
            connection.connect()
        } catch (e: IOException) {
            // As meant: no certificate is taken here.
        } finally {
            connection.disconnect()
        }
        return only.met
    }

    private fun factory(trust: X509TrustManager): SSLSocketFactory =
        SSLContext.getInstance("TLS").apply { init(null, arrayOf(trust), null) }.socketFactory

    /** Takes the certificate [hash] and no other; with `null` none at all. [met] is the last one shown. */
    private class Only(private val hash: String?) : X509TrustManager {
        @Volatile var met: String? = null

        override fun checkServerTrusted(chain: Array<X509Certificate>, authType: String) {
            val shown = hashOf(chain.first())
            met = shown
            if (shown != hash) throw CertificateException("Not the certificate that was taken")
        }

        override fun checkClientTrusted(chain: Array<X509Certificate>, authType: String): Unit = throw CertificateException("No server")
        override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
    }
}
