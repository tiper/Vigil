package io.github.tiper.vigil.data.platform

import com.github.javakeyring.Keyring
import com.github.javakeyring.PasswordAccessException
import io.github.tiper.vigil.domain.catching

/**
 * Uses the OS keyring: macOS Keychain, Windows Credential Manager or the Linux Secret Service.
 * Falls back to [fallback] when no keyring is available (e.g. a headless Linux box).
 */
internal actual fun createSecretStore(fallback: KeyValueStore): SecretStore {
    val keyring = runCatching { KeyringSecretStore(Keyring.create()) }.getOrElse {
        System.err.println("Vigil: no OS keyring available (${it.message}); storing passwords unencrypted.")
        PlainSecretStore(fallback)
    }
    return NotedSecretStore(keyring, files = fallback)
}

/**
 * [keyring], with a note in [files] of each key it holds. A keyring answers alike for what it hasn't got
 * and for what it won't open: locked, its prompt refused, or out of reach so that the unencrypted files
 * stand in. The note tells the two apart, so that a PIN it won't open still locks, as on the phones.
 * Someone who can change Vigil's files can take the note away, as they could the keyring's entry.
 */
internal class NotedSecretStore(private val keyring: SecretStore, private val files: KeyValueStore) : SecretStore {
    private val unencrypted = PlainSecretStore(files)

    override suspend fun lookUp(key: String): Secret = when (val secret = keyring.lookUp(key)) {
        // Notes what an earlier version wrote before there were notes; a note that can't be written costs only that.
        is Secret.Found -> secret.also { if (!isNoted(key)) catching { note(key) } }
        Secret.Missing -> when {
            !isNoted(key) -> Secret.Missing
            // Written to the files while the keyring was out of reach.
            else -> unencrypted.lookUp(key) as? Secret.Found ?: Secret.Unreadable
        }
        Secret.Unreadable -> secret
    }

    override suspend fun write(key: String, value: String) {
        keyring.write(key, value)
        note(key)
    }

    override suspend fun delete(key: String) {
        keyring.delete(key)
        files.delete(noteName(key))
    }

    private suspend fun isNoted(key: String) = files.read(noteName(key)) != null

    private suspend fun note(key: String) = files.write(noteName(key), "")

    private fun noteName(key: String) = "held.$key"
}

private class KeyringSecretStore(private val keyring: Keyring) : SecretStore {
    /** A keyring fails the same way for what it hasn't got and for what it won't open; [NotedSecretStore] tells them apart. */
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
