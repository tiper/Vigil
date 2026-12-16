package io.github.tiper.vigil.data.platform

import com.github.javakeyring.Keyring
import com.github.javakeyring.PasswordAccessException

/**
 * Uses the OS keyring: macOS Keychain, Windows Credential Manager or the Linux Secret Service.
 * Falls back to [fallback] when no keyring is available (e.g. a headless Linux box).
 */
internal actual fun createSecretStore(fallback: KeyValueStore): SecretStore =
    runCatching { KeyringSecretStore(Keyring.create()) }.getOrElse {
        System.err.println("Vigil: no OS keyring available (${it.message}); storing passwords unencrypted.")
        PlainSecretStore(fallback)
    }

private class KeyringSecretStore(private val keyring: Keyring) : SecretStore {
    /** A keyring fails the same way for what it hasn't got and for what it won't open, so the two can't be told apart here. */
    override suspend fun lookUp(key: String): Secret =
        try {
            keyring.getPassword(SERVICE, key)?.let(Secret::Found) ?: Secret.Missing
        } catch (_: PasswordAccessException) {
            Secret.Missing
        }

    override suspend fun write(key: String, value: String) = keyring.setPassword(SERVICE, key, value)

    override suspend fun delete(key: String) {
        try {
            keyring.deletePassword(SERVICE, key)
        } catch (_: PasswordAccessException) {
            // Already gone.
        }
    }

    private companion object {
        const val SERVICE = "io.github.tiper.vigil"
    }
}
