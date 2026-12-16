package io.github.tiper.vigil.data.platform

/**
 * Storage for credentials, backed by the platform's secure store: Android Keystore, iOS Keychain
 * or the desktop OS keyring. Browsers have no equivalent, so the web build keeps secrets in
 * `localStorage`.
 */
internal interface SecretStore {
    suspend fun read(key: String): String?

    /** Whether there's surely nothing at [key], where [read] also finds nothing in what the device won't open. */
    suspend fun isMissing(key: String): Boolean

    suspend fun write(key: String, value: String)

    suspend fun delete(key: String)
}

internal expect fun createSecretStore(fallback: KeyValueStore): SecretStore

/** Unencrypted secrets in a [KeyValueStore], for platforms without a secure store. */
internal class PlainSecretStore(private val store: KeyValueStore) : SecretStore {
    override suspend fun read(key: String): String? = store.read(fileName(key))

    override suspend fun isMissing(key: String): Boolean = read(key) == null

    override suspend fun write(key: String, value: String) = store.write(fileName(key), value)

    override suspend fun delete(key: String) = store.delete(fileName(key))

    private fun fileName(key: String) = "secret.$key"
}
