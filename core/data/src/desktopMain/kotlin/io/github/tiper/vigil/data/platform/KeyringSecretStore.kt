package io.github.tiper.vigil.data.platform

import com.github.javakeyring.Keyring
import com.github.javakeyring.PasswordAccessException
import io.github.tiper.vigil.domain.catching
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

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

    /** So that a move into [keyring], or a note, can't bring back what a [write] or [delete] has just replaced. */
    private val lock = Mutex()

    override suspend fun lookUp(key: String): Secret {
        (keyring?.lookUp(key) as? Secret.Found)?.let { found ->
            // Notes what an earlier version wrote before there were notes; a note that can't be written costs only that.
            // Only while it's still there, as a note outliving a deleted secret would keep Vigil locked for good.
            if (!isNoted(key)) catching { lock.withLock { if (keyring.lookUp(key) == found && !isNoted(key)) note(key) } }
            // What a move cut short left behind. Only the same secret: a different one isn't this copy's to remove. And only
            // once noted, as the copy is what locks without a note. Checked first without the lock, so most reads don't wait.
            catching {
                suspend fun leftBehind() = unencrypted.lookUp(key) == found && isNoted(key)
                if (leftBehind()) lock.withLock { if (leftBehind()) unencrypted.delete(key) }
            }
            return found
        }
        // The files hold what was written while the keyring was out of reach, by this version or an earlier one.
        val copy = unencrypted.lookUp(key) as? Secret.Found
            ?: return if (isNoted(key)) Secret.Unreadable else Secret.Missing
        if (keyring != null) catching { lock.withLock { move(key, copy, keyring) } }
        return copy
    }

    /**
     * Into [keyring], now that it's within reach, unless [copy] was replaced meanwhile, or the keyring took one of its own.
     * Noted before the copy goes, since without a note that copy is what locks; a step that fails keeps it.
     */
    private suspend fun move(key: String, copy: Secret.Found, keyring: SecretStore) {
        if (unencrypted.lookUp(key) != copy || keyring.lookUp(key) is Secret.Found) return
        keyring.write(key, copy.value)
        note(key)
        unencrypted.delete(key)
    }

    override suspend fun write(key: String, value: String) {
        lock.withLock {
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
    }

    override suspend fun delete(key: String) {
        lock.withLock {
            files.delete(noteName(key))
            keyring?.delete(key)
            unencrypted.delete(key)
        }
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
