package io.github.tiper.vigil.data.platform

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlinx.coroutines.test.runTest

class NotedSecretStoreTest {
    private val files = MapStore()

    /** Stands for the OS keyring, which says the same for what it hasn't got and for what it won't open. */
    private val keyring = object : SecretStore {
        val values = mutableMapOf<String, String>()
        var isOpen = true

        override suspend fun lookUp(key: String) = values[key]?.takeIf { isOpen }?.let(Secret::Found) ?: Secret.Missing

        override suspend fun write(key: String, value: String) {
            values[key] = value
        }

        override suspend fun delete(key: String) {
            values -= key
        }
    }
    private val secrets = NotedSecretStore(keyring, files)

    @Test
    fun aSecretTheKeyringWontOpenIsUnreadable() = runTest {
        secrets.write("app-lock", "pin")
        keyring.isOpen = false
        assertEquals(Secret.Unreadable, secrets.lookUp("app-lock"))
        keyring.isOpen = true
        assertEquals(Secret.Found("pin"), secrets.lookUp("app-lock"))
    }

    @Test
    fun aSecretNeverWrittenIsMissing() = runTest {
        keyring.isOpen = false
        assertEquals(Secret.Missing, secrets.lookUp("app-lock"))
    }

    @Test
    fun aDeletedSecretIsMissing() = runTest {
        secrets.write("app-lock", "pin")
        secrets.delete("app-lock")
        keyring.isOpen = false
        assertEquals(Secret.Missing, secrets.lookUp("app-lock"))
    }

    /** As with a PIN an earlier version put in the keyring, before there were notes. */
    @Test
    fun aSecretReadOnceIsUnreadableWhenTheKeyringLaterWontOpen() = runTest {
        keyring.values["app-lock"] = "pin"
        assertEquals(Secret.Found("pin"), secrets.lookUp("app-lock"))
        keyring.isOpen = false
        assertEquals(Secret.Unreadable, secrets.lookUp("app-lock"))
    }

    /** As when Vigil starts without the keyring, and falls back on unencrypted files that never held the PIN. */
    @Test
    fun aKeyringThatCantBeReachedStillLocks() = runTest {
        secrets.write("app-lock", "pin")
        val fallback = NotedSecretStore(PlainSecretStore(files), files)
        assertEquals(Secret.Unreadable, fallback.lookUp("app-lock"))
    }

    /** A PIN set while the keyring was out of reach went to the files, where it's read once the keyring is back. */
    @Test
    fun aSecretWrittenWithoutTheKeyringIsReadWhenItsBack() = runTest {
        NotedSecretStore(PlainSecretStore(files), files).write("app-lock", "pin")
        assertEquals(Secret.Found("pin"), secrets.lookUp("app-lock"))
    }

    /** The note is only kept for what an earlier version wrote, and isn't worth losing the secret over. */
    @Test
    fun aNoteThatCantBeWrittenDoesntStopTheRead() = runTest {
        keyring.values["app-lock"] = "pin"
        files.isFull = true
        assertEquals(Secret.Found("pin"), secrets.lookUp("app-lock"))
    }

    private class MapStore : KeyValueStore {
        val values = mutableMapOf<String, String>()
        var isFull = false

        override suspend fun read(key: String) = values[key]

        override suspend fun write(key: String, value: String) {
            check(!isFull) { "no room" }
            values[key] = value
        }

        override suspend fun delete(key: String) {
            values -= key
        }
    }
}
