package dev.kpui.examples.apps.installer

import dev.kpui.examples.apps.SaidException
import dev.kpui.examples.apps.weather.Json
import java.util.zip.Inflater
import kotlin.io.encoding.Base64

/** The hashes and signatures of the platform; in a browser they answer later. */
interface Seals {
    /** The hash of [bytes]; [algorithm] is `SHA-256`, `SHA-384` or `SHA-512`. */
    suspend fun digest(algorithm: String, bytes: ByteArray): ByteArray

    /**
     * Whether [signature] is one of [data], by RSA with PKCS #1's padding and the hash
     * [algorithm], under [publicKey] (an X.509 `SubjectPublicKeyInfo`).
     */
    suspend fun signedBy(publicKey: ByteArray, algorithm: String, signature: ByteArray, data: ByteArray): Boolean
}

/**
 * Reads the `entry.jar` of an F-Droid repository where Java's `JarFile` is not there to check it,
 * and returns the index it names. The certificate with the SHA-256 [fingerprint] must be in the
 * jar's signature, and its key must have signed it; the chain goes from there over the `.SF` file
 * and the manifest to `entry.json`. Anything that does not fit throws.
 */
internal suspend fun readSignedEntry(jar: ByteArray, fingerprint: String, seals: Seals): IndexFile {
    val wanted = fingerprint.replace(":", "").lowercase()
    if (wanted.length != 64) throw SaidException("The repository's key is not known to this program yet")
    val text = try {
        checkedEntry(jar, wanted, seals)
    } catch (e: SaidException) {
        throw e
    } catch (e: Exception) {
        // Cut off, or no jar at all.
        throw SaidException("The repository's signature is broken; nothing is installed from it", e)
    }
    return entryIndex(text)
}

/** The index that the text of an `entry.json` names. */
internal fun entryIndex(text: String): IndexFile =
    fileOf((Json.parse(text) as? Map<*, *>)?.get("index")) ?: throw SaidException("The repository's entry names no index")

private suspend fun checkedEntry(jar: ByteArray, wanted: String, seals: Seals): String {
    val files = unzip(jar)
    val entry = files["entry.json"] ?: throw SaidException("The repository has no signed entry")
    val manifest = files["META-INF/MANIFEST.MF"] ?: throw SaidException("The repository has no signed entry")
    val block = files.keys.singleOrNull { it.startsWith("META-INF/") && it.endsWith(".RSA") } ?: throw SaidException("The repository has no signed entry")
    val signed = files[block.removeSuffix(".RSA") + ".SF"] ?: throw SaidException("The repository has no signed entry")

    checkSignature(files.getValue(block), signed, wanted, seals)
    val whole = attributes(signed.decodeToString()).first()
    if (!matches(whole, "-Digest-Manifest", manifest, seals)) broken()
    val named = attributes(manifest.decodeToString()).drop(1).singleOrNull { it["Name"] == "entry.json" } ?: broken()
    if (!matches(named, "-Digest", entry, seals)) broken()
    return entry.decodeToString()
}

private fun broken(): Nothing = throw SaidException("The repository's signature is broken; nothing is installed from it")

private val HASHES = listOf("SHA-512", "SHA-384", "SHA-256")

/** Whether the strongest hash that [attributes] names for [bytes] is theirs. */
private suspend fun matches(attributes: Map<String, String>, suffix: String, bytes: ByteArray, seals: Seals): Boolean {
    val algorithm = HASHES.firstOrNull { it + suffix in attributes } ?: return false
    return Base64.decode(attributes.getValue(algorithm + suffix)).contentEquals(seals.digest(algorithm, bytes))
}

/** The sections of a manifest or `.SF` file, the main one first; a line that starts with a space goes on the one before. */
private fun attributes(text: String): List<Map<String, String>> =
    text.replace("\r\n", "\n").replace('\r', '\n').replace("\n ", "").trimEnd('\n').split(Regex("\n\n+")).map { section ->
        section.split('\n').filter { ": " in it }.associate { it.substringBefore(": ") to it.substringAfter(": ") }
    }

// --- The signature: PKCS #7, in ASN.1's DER ------------------------------------------------------

private suspend fun checkSignature(block: ByteArray, signed: ByteArray, wanted: String, seals: Seals) {
    // ContentInfo { oid, [0] SignedData { version, digests, content, [0] certificates, [1] revoked, signers } }
    val data = Der(block).inside()[1].inside()[0].inside()
    val certificates = data.firstOrNull { it.tag == 0xA0 }?.inside().orEmpty()
    val certificate = certificates.firstOrNull { hex(seals.digest("SHA-256", it.whole)) == wanted }
        ?: throw SaidException("The repository is not signed with the key it should have; nothing is installed from it")
    // Certificate { TBSCertificate { [0] version, serial, algorithm, issuer, validity, subject, key, ... }, ... }
    val key = certificate.inside()[0].inside().dropWhile { it.tag == 0xA0 }[5].whole
    for (signer in data.last { it.tag == 0x31 }.inside()) {
        // SignerInfo { version, issuer and serial, digest, [0] attributes, algorithm, signature, ... }
        val parts = signer.inside()
        val algorithm = DIGESTS[hex(parts[2].inside()[0].content)] ?: continue
        val signature = parts.first { it.tag == 0x04 }.content
        val attributes = parts.firstOrNull { it.tag == 0xA0 }
        if (attributes == null) {
            if (seals.signedBy(key, algorithm, signature, signed)) return
            continue
        }
        // Then the signature is over the attributes, as a set of their own, and one of them is the hash.
        val hash = attributes.inside().map { it.inside() }.firstOrNull { hex(it[0].content) == MESSAGE_DIGEST }?.get(1)?.inside()?.get(0)?.content
        val set = attributes.whole.copyOf().also { it[0] = 0x31 }
        if (hash.contentEquals(seals.digest(algorithm, signed)) && seals.signedBy(key, algorithm, signature, set)) return
    }
    broken()
}

private const val MESSAGE_DIGEST = "2a864886f70d010904"
private val DIGESTS = mapOf("608648016503040201" to "SHA-256", "608648016503040202" to "SHA-384", "608648016503040203" to "SHA-512")

/** One value in DER from [start] on: its tag, its length, its content, which can be values again. */
private class Der(private val bytes: ByteArray, private val start: Int = 0) {
    val tag: Int = bytes[start].toInt() and 0xFF
    private val from: Int
    private val end: Int

    init {
        val first = bytes[start + 1].toInt() and 0xFF
        val more = if (first < 0x80) 0 else first and 0x7F
        require(more <= 3) { "Too long" }
        val length = if (more == 0) first else (0 until more).fold(0) { value, i -> (value shl 8) or (bytes[start + 2 + i].toInt() and 0xFF) }
        from = start + 2 + more
        end = from + length
        require(end <= bytes.size) { "Cut off" }
    }

    val whole: ByteArray get() = bytes.copyOfRange(start, end)
    val content: ByteArray get() = bytes.copyOfRange(from, end)

    fun inside(): List<Der> = buildList {
        var at = from
        while (at < end) add(Der(bytes, at).also { at = it.end })
    }
}

// --- The archive ---------------------------------------------------------------------------------

private const val MOST = 1024 * 1024

/** The files of the small archive [bytes], by its table at the end, which is what counts for Java too. */
private fun unzip(bytes: ByteArray): Map<String, ByteArray> {
    fun number(at: Int, count: Int) = (0 until count).fold(0) { value, i -> value or ((bytes[at + i].toInt() and 0xFF) shl (8 * i)) }
    val end = (bytes.size - 22 downTo 0).first { number(it, 4) == 0x06054b50 }
    val files = LinkedHashMap<String, ByteArray>()
    var at = number(end + 16, 4)
    repeat(number(end + 10, 2)) {
        require(number(at, 4) == 0x02014b50) { "No archive" }
        val method = number(at + 10, 2)
        val packed = number(at + 20, 4)
        val size = number(at + 24, 4)
        require(packed in 0..MOST && size in 0..MOST) { "Too large" }
        val name = bytes.decodeToString(at + 46, at + 46 + number(at + 28, 2))
        val local = number(at + 42, 4)
        val from = local + 30 + number(local + 26, 2) + number(local + 28, 2)
        val content = when (method) {
            0 -> bytes.copyOfRange(from, from + size)
            8 -> inflate(bytes, from, packed, size)
            else -> throw IllegalArgumentException("Packed in another way")
        }
        require(files.put(name, content) == null) { "Twice $name" }
        at += 46 + number(at + 28, 2) + number(at + 30, 2) + number(at + 32, 2)
    }
    return files
}

private fun inflate(bytes: ByteArray, from: Int, packed: Int, size: Int): ByteArray {
    val content = ByteArray(size)
    val inflater = Inflater(true)
    try {
        inflater.setInput(bytes, from, packed)
        var at = 0
        while (at < size) {
            val count = inflater.inflate(content, at, size - at)
            require(count > 0) { "Cut off" }
            at += count
        }
    } finally {
        inflater.end()
    }
    return content
}

internal fun hex(bytes: ByteArray): String = bytes.joinToString("") { (it.toInt() and 0xFF).toString(16).padStart(2, '0') }
