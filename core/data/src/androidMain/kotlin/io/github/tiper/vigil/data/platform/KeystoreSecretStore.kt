package io.github.tiper.vigil.data.platform

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import kotlin.io.encoding.Base64

internal actual fun createSecretStore(fallback: KeyValueStore): SecretStore = KeystoreSecretStore(fallback)

/**
 * Encrypts each secret with an AES-GCM key that never leaves the Android Keystore; only the
 * ciphertext is written to [store].
 */
private class KeystoreSecretStore(private val store: KeyValueStore) : SecretStore {

    override suspend fun read(key: String): String? {
        val encoded = store.read(fileName(key)) ?: return null
        // A lost key (e.g. restored onto another device) makes old secrets unreadable.
        return runCatching {
            val bytes = Base64.decode(encoded)
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, secretKey, GCMParameterSpec(TAG_BITS, bytes, 0, IV_BYTES))
            cipher.doFinal(bytes, IV_BYTES, bytes.size - IV_BYTES).decodeToString()
        }.getOrNull()
    }

    override suspend fun write(key: String, value: String) {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, secretKey)
        store.write(fileName(key), Base64.encode(cipher.iv + cipher.doFinal(value.encodeToByteArray())))
    }

    override suspend fun delete(key: String) = store.delete(fileName(key))

    private fun fileName(key: String) = "secret.$key"

    /** Loading the keystore is slow, and every camera's password needs the key. */
    private val secretKey: SecretKey by lazy {
        val keyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        (keyStore.getEntry(KEY_ALIAS, null) as? KeyStore.SecretKeyEntry)?.secretKey
            ?: KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE).run {
                init(
                    KeyGenParameterSpec.Builder(KEY_ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                        .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                        .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                        .setKeySize(256)
                        .build(),
                )
                generateKey()
            }
    }

    private companion object {
        const val ANDROID_KEYSTORE = "AndroidKeyStore"
        const val KEY_ALIAS = "vigil.credentials"
        const val TRANSFORMATION = "AES/GCM/NoPadding"
        const val IV_BYTES = 12
        const val TAG_BITS = 128
    }
}
