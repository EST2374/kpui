package dev.kpui.android

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import dev.kpui.ExperimentalKpuiApi
import dev.kpui.SecretsHost
import dev.kpui.SecretsUnavailableException
import java.security.GeneralSecurityException
import java.security.KeyStore
import javax.crypto.AEADBadTagException
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Keeps [dev.kpui.Secrets] on Android: each secret is encrypted with AES-GCM under a key that
 * the Android Keystore makes and keeps (it never leaves the Keystore, on most phones its secure
 * hardware), and the result is kept in the app's private preferences file [file]. The secret's
 * name is bound into the encryption, so a value copied to another name does not decrypt.
 *
 * A secret that no longer decrypts reads as none and is removed: a backup restored onto another
 * phone brings the file but not the Keystore's key. That is the same as what AndroidX's
 * deprecated `EncryptedSharedPreferences` did, without its dependency.
 *
 * [dev.kpui.Kpui.secrets] uses one of these from the process's start on.
 */
@ExperimentalKpuiApi
class AndroidSecrets(
    context: Context,
    private val file: String = "kpui.secrets",
    private val alias: String = "kpui.secrets",
) : SecretsHost {
    private val context: Context = context.applicationContext ?: context
    private val preferences by lazy { this.context.getSharedPreferences(file, Context.MODE_PRIVATE) }

    override suspend fun read(key: String): String? = withContext(Dispatchers.IO) {
        val stored = preferences.getString(key, null) ?: return@withContext null
        val bytes = try {
            Base64.decode(stored, Base64.NO_WRAP)
        } catch (e: IllegalArgumentException) {
            null
        }
        val secretKey = existingKey()
        if (bytes == null || bytes.size <= IV_BYTES || secretKey == null) {
            // Not ours, or the Keystore's key is gone (a restored backup, a reset lock screen).
            preferences.edit().remove(key).apply()
            return@withContext null
        }
        try {
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, secretKey, GCMParameterSpec(TAG_BITS, bytes, 0, IV_BYTES))
            cipher.updateAAD(key.encodeToByteArray())
            cipher.doFinal(bytes, IV_BYTES, bytes.size - IV_BYTES).decodeToString()
        } catch (e: AEADBadTagException) {
            // Encrypted under another key or name: it will never decrypt.
            preferences.edit().remove(key).apply()
            null
        } catch (e: GeneralSecurityException) {
            // The Keystore failed this time; the secret may still be readable later.
            null
        }
    }

    override suspend fun write(key: String, value: String) = withContext(Dispatchers.IO) {
        try {
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.ENCRYPT_MODE, existingKey() ?: newKey())
            cipher.updateAAD(key.encodeToByteArray())
            val sealed = cipher.iv + cipher.doFinal(value.encodeToByteArray())
            // commit, not apply: a caller that awaited write may end the process next.
            if (!preferences.edit().putString(key, Base64.encodeToString(sealed, Base64.NO_WRAP)).commit()) {
                throw SecretsUnavailableException("Could not write the secrets file $file")
            }
        } catch (e: GeneralSecurityException) {
            throw SecretsUnavailableException("The Android Keystore refused: ${e.message}", e)
        }
    }

    override suspend fun delete(key: String) = withContext(Dispatchers.IO) {
        preferences.edit().remove(key).commit()
        Unit
    }

    private fun existingKey(): SecretKey? {
        val store = KeyStore.getInstance(KEYSTORE).apply { load(null) }
        return store.getKey(alias, null) as? SecretKey
    }

    private fun newKey(): SecretKey = synchronized(AndroidSecrets::class.java) {
        existingKey() ?: KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE).run {
            init(
                KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                    .setKeySize(256)
                    .build(),
            )
            generateKey()
        }
    }

    private companion object {
        const val KEYSTORE = "AndroidKeyStore"
        const val TRANSFORMATION = "AES/GCM/NoPadding"
        const val IV_BYTES = 12
        const val TAG_BITS = 128
    }
}
