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
        null
    }
    return NotedSecretStore(keyring, files = fallback)
}

/**
 * Secrets in [keyring], or unencrypted in [files] while it's out of reach (`null`), with a note in [files] of
 * each key held. A keyring answers alike for what it hasn't got and for what it won't open, locked or its
 * prompt refused; the note tells the two apart, so that a PIN it won't open still locks, as on the phones.
 * The note is written after its secret and removed before it, so it never outlasts it: one left alone would
 * keep Vigil locked for good. Someone who can change Vigil's files can take the note away, as they could the
 * keyring's entry.
 * What's in [files] moves into [keyring] the first time it's looked up once that's back.
 */
internal class NotedSecretStore(private val keyring: SecretStore?, private val files: KeyValueStore) : SecretStore {
    private val unencrypted = PlainSecretStore(files)

    override suspend fun lookUp(key: String): Secret {
        (keyring?.lookUp(key) as? Secret.Found)?.let { found ->
            // Notes what an earlier version wrote before there were notes; a note that can't be written costs only that.
            if (!isNoted(key)) catching { note(key) }
            return found
        }
        // The files hold what was written while the keyring was out of reach, by this version or an earlier one.
        val copy = unencrypted.lookUp(key) as? Secret.Found ?: return if (isNoted(key)) Secret.Unreadable else Secret.Missing
        // Into the keyring, now that it's within reach. Noted before the copy goes, since without a note that copy is what
        // locks; a step that fails keeps it.
        if (keyring != null) catching {
            keyring.write(key, copy.value)
            note(key)
            unencrypted.delete(key)
        }
        return copy
    }

    override suspend fun write(key: String, value: String) {
        if (keyring == null) {
            unencrypted.write(key, value)
        } else {
            keyring.write(key, value)
            // An older copy in the files would otherwise be let in by whenever the keyring won't open.
            catching { unencrypted.delete(key) }
        }
        // The secret is saved by now, and a PIN said not to be saved but in use would keep its owner out.
        catching { note(key) }
    }

    override suspend fun delete(key: String) {
        files.delete(noteName(key))
        keyring?.delete(key)
        unencrypted.delete(key)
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
