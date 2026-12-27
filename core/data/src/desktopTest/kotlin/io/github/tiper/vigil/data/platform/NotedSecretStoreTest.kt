package io.github.tiper.vigil.data.platform

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFails
import kotlin.test.assertFalse
import kotlinx.coroutines.test.runTest

class NotedSecretStoreTest {
    private val files = MapStore()

    /** Stands for the OS keyring, which says the same for what it hasn't got and for what it won't open. */
    private val keyring = object : SecretStore {
        val values = mutableMapOf<String, String>()
        var isOpen = true
        var isWritable = true

        override suspend fun lookUp(key: String) = values[key]?.takeIf { isOpen }?.let(Secret::Found) ?: Secret.Missing

        override suspend fun write(key: String, value: String) {
            check(isWritable) { "refused" }
            values[key] = value
        }

        override suspend fun delete(key: String) {
            values -= key
        }
    }
    private val secrets = NotedSecretStore(keyring, files)

    /** The same files, with the keyring out of reach. */
    private val fallback = NotedSecretStore(keyring = null, files)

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
        assertEquals(Secret.Unreadable, fallback.lookUp("app-lock"))
    }

    /** A PIN set while the keyring was out of reach went to the files, where it's read once the keyring is back. */
    @Test
    fun aSecretWrittenWithoutTheKeyringIsReadWhenItsBack() = runTest {
        fallback.write("app-lock", "pin")
        assertEquals(Secret.Found("pin"), secrets.lookUp("app-lock"))
    }

    /** A secret written without the keyring moves into it once it's back, and leaves no copy in the files. */
    @Test
    fun aSecretWrittenWithoutTheKeyringMovesIntoItWhenItsBack() = runTest {
        fallback.write("camera.1.password", "secret")

        assertEquals(Secret.Found("secret"), secrets.lookUp("camera.1.password"))

        assertEquals("secret", keyring.values["camera.1.password"])
        assertFalse(files.values.values.any { it == "secret" })
        keyring.isOpen = false
        assertEquals(Secret.Unreadable, secrets.lookUp("camera.1.password"))
    }

    /** As with a secret an earlier version wrote to the files, before there were notes: a PIN moved still locks. */
    @Test
    fun aSecretMovedWithoutANoteIsNotedFirst() = runTest {
        files.values["secret.app-lock"] = "pin"

        secrets.lookUp("app-lock")

        keyring.isOpen = false
        assertEquals(Secret.Unreadable, secrets.lookUp("app-lock"))
    }

    /** One the keyring won't take stays in the files, rather than being lost. */
    @Test
    fun aSecretTheKeyringWontTakeStaysInTheFiles() = runTest {
        fallback.write("camera.1.password", "secret")
        keyring.isWritable = false

        assertEquals(Secret.Found("secret"), secrets.lookUp("camera.1.password"))
        assertEquals(Secret.Found("secret"), fallback.lookUp("camera.1.password"))
    }

    /** Nor does one whose note can't be written leave the files, where it's all that would still lock. */
    @Test
    fun aSecretThatCantBeNotedStaysInTheFiles() = runTest {
        files.values["secret.app-lock"] = "pin"
        files.isReadOnly = true

        assertEquals(Secret.Found("pin"), secrets.lookUp("app-lock"))
        assertEquals(Secret.Found("pin"), fallback.lookUp("app-lock"))
    }

    /** The note is only kept for what an earlier version wrote, and isn't worth losing the secret over. */
    @Test
    fun aNoteThatCantBeWrittenDoesntStopTheRead() = runTest {
        keyring.values["app-lock"] = "pin"
        files.isReadOnly = true
        assertEquals(Secret.Found("pin"), secrets.lookUp("app-lock"))
    }

    /** A PIN changed once the keyring was back mustn't leave the old one in the files, to be let in by. */
    @Test
    fun aChangedPinLeavesNoOldOneBehind() = runTest {
        fallback.write("app-lock", "old")
        secrets.write("app-lock", "new")
        keyring.isOpen = false
        assertEquals(Secret.Unreadable, secrets.lookUp("app-lock"))
    }

    /** Nor may a PIN removed once the keyring was back come back when it's out of reach again. */
    @Test
    fun aRemovedPinStaysRemovedWithoutTheKeyring() = runTest {
        fallback.write("app-lock", "old")
        secrets.delete("app-lock")
        assertEquals(Secret.Missing, fallback.lookUp("app-lock"))
    }

    /** As with a PIN an earlier version wrote to the files, before there were notes. */
    @Test
    fun aSecretAnEarlierVersionWroteWithoutTheKeyringIsRead() = runTest {
        files.values["secret.app-lock"] = "pin"
        assertEquals(Secret.Found("pin"), secrets.lookUp("app-lock"))
    }

    /** A PIN saved is saved, whatever becomes of its note: a PIN said not to be saved but in use would keep its owner out. */
    @Test
    fun aNoteThatCantBeWrittenDoesntStopTheWrite() = runTest {
        files.isReadOnly = true
        secrets.write("app-lock", "pin")
        assertEquals(Secret.Found("pin"), secrets.lookUp("app-lock"))
    }

    /** A note left without its PIN would keep Vigil locked for good, so a note that can't go keeps the PIN too. */
    @Test
    fun aNoteThatCantBeRemovedKeepsItsSecret() = runTest {
        secrets.write("app-lock", "pin")
        files.isReadOnly = true
        assertFails { secrets.delete("app-lock") }
        assertEquals(Secret.Found("pin"), secrets.lookUp("app-lock"))
    }

    private class MapStore : KeyValueStore {
        val values = mutableMapOf<String, String>()
        var isReadOnly = false

        override suspend fun read(key: String) = values[key]

        override suspend fun write(key: String, value: String) {
            check(!isReadOnly) { "read-only" }
            values[key] = value
        }

        override suspend fun delete(key: String) {
            check(!isReadOnly) { "read-only" }
            values -= key
        }
    }
}
