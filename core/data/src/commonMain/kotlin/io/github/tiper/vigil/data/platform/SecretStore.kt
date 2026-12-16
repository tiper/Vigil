package io.github.tiper.vigil.data.platform

/**
 * Storage for credentials, backed by the platform's secure store: Android Keystore, iOS Keychain
 * or the desktop OS keyring. Browsers have no equivalent, so the web build keeps secrets in
 * `localStorage`.
 */
internal interface SecretStore {
    suspend fun lookUp(key: String): Secret

    suspend fun write(key: String, value: String)

    suspend fun delete(key: String)
}

/** What a [SecretStore] has for a key. */
internal sealed interface Secret {
    data class Found(val value: String) : Secret
    data object Missing : Secret

    /** The device won't open it, as before it's first unlocked after starting up. */
    data object Unreadable : Secret
}

/** For those who can do without it, whatever the reason. */
internal suspend fun SecretStore.read(key: String): String? = (lookUp(key) as? Secret.Found)?.value

internal expect fun createSecretStore(fallback: KeyValueStore): SecretStore

/** Unencrypted secrets in a [KeyValueStore], for platforms without a secure store. */
internal class PlainSecretStore(private val store: KeyValueStore) : SecretStore {
    override suspend fun lookUp(key: String): Secret = store.read(fileName(key))?.let(Secret::Found) ?: Secret.Missing

    override suspend fun write(key: String, value: String) = store.write(fileName(key), value)

    override suspend fun delete(key: String) = store.delete(fileName(key))

    private fun fileName(key: String) = "secret.$key"
}
