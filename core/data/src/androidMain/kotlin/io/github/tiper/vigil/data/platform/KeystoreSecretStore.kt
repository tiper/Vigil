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

    override suspend fun lookUp(key: String): Secret {
        val encoded = store.read(fileName(key)) ?: return Secret.Missing
        // A lost key (e.g. restored onto another device) makes old secrets unreadable. No new one is made
        // here: it would take the place of one the keystore only failed to find for now.
        return runCatching {
            val secretKey = existingKey() ?: return Secret.Unreadable
            val bytes = Base64.decode(encoded)
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, secretKey, GCMParameterSpec(TAG_BITS, bytes, 0, IV_BYTES))
            Secret.Found(cipher.doFinal(bytes, IV_BYTES, bytes.size - IV_BYTES).decodeToString())
        }.getOrDefault(Secret.Unreadable)
    }

    override suspend fun write(key: String, value: String) {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, existingKey() ?: newKey())
        store.write(fileName(key), Base64.encode(cipher.iv + cipher.doFinal(value.encodeToByteArray())))
    }

    override suspend fun delete(key: String) = store.delete(fileName(key))

    private fun fileName(key: String) = "secret.$key"

    /** Kept, as loading the keystore is slow and every camera's password needs the key. */
    private var loaded: SecretKey? = null

    /**
     * `null` where there's none, and before Android 12 also where the keystore doesn't answer.
     * @throws java.security.GeneralSecurityException where a newer one can't say, which `getEntry` takes for none.
     */
    @Synchronized
    private fun existingKey(): SecretKey? = loaded
        ?: (KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }.getKey(KEY_ALIAS, null) as? SecretKey)?.also { loaded = it }

    /**
     * Making a key deletes the one that had its name, so another is made first: that throws where the
     * keystore doesn't answer, and where it does, whether there's a key can be trusted.
     */
    @Synchronized
    private fun newKey(): SecretKey {
        generateKey(PROBE_ALIAS)
        return existingKey() ?: generateKey(KEY_ALIAS).also { loaded = it }
    }

    private fun generateKey(alias: String): SecretKey = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE).run {
        init(
            KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build(),
        )
        generateKey()
    }

    private companion object {
        const val ANDROID_KEYSTORE = "AndroidKeyStore"
        const val KEY_ALIAS = "vigil.credentials"
        const val PROBE_ALIAS = "vigil.probe"
        const val TRANSFORMATION = "AES/GCM/NoPadding"
        const val IV_BYTES = 12
        const val TAG_BITS = 128
    }
}
