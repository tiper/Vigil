package io.github.tiper.vigil.data.platform

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFails
import kotlin.test.assertFalse
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest

class NotedSecretStoreTest {
    private val files = MapStore()

    /** Stands for the OS keyring, which says the same for what it hasn't got and for what it won't open. */
    private val keyring = object : SecretStore {
        val values = mutableMapOf<String, String>()
        var isOpen = true
        var isWritable = true

        /** Holds writes back until it's completed. */
        var gate: CompletableDeferred<Unit>? = null

        /** Holds back the answer to the next look, once it's read, until it's completed. */
        var lookUpGate: CompletableDeferred<Unit>? = null

        override suspend fun lookUp(key: String): Secret {
            val found = values[key]?.takeIf { isOpen }?.let(Secret::Found) ?: Secret.Missing
            lookUpGate?.also { lookUpGate = null }?.await()
            return found
        }

        override suspend fun write(key: String, value: String) {
            check(isWritable) { "refused" }
            gate?.await()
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
    fun aSecretIsNotedBeforeItLeavesTheFiles() = runTest {
        files.values["secret.app-lock"] = "pin"
        files.refused = setOf("held.app-lock")

        assertEquals(Secret.Found("pin"), secrets.lookUp("app-lock"))
        // Then found in the keyring, still without its note.
        assertEquals(Secret.Found("pin"), secrets.lookUp("app-lock"))
        assertEquals(Secret.Found("pin"), fallback.lookUp("app-lock"))
    }

    /** A move cut short after the keyring took the secret leaves a copy in the files, which goes on a later read. */
    @Test
    fun aCopyLeftByAMoveCutShortGoesLater() = runTest {
        files.values["secret.app-lock"] = "pin"
        files.refused = setOf("held.app-lock")
        secrets.lookUp("app-lock")
        files.refused = emptySet()

        assertEquals(Secret.Found("pin"), secrets.lookUp("app-lock"))

        assertFalse(files.values.values.any { it == "pin" })
        keyring.isOpen = false
        assertEquals(Secret.Unreadable, secrets.lookUp("app-lock"))
    }

    /** One written to the files since, without the keyring, is newer than the keyring's, and stays. */
    @Test
    fun aNewerCopyBesideTheKeyringsStays() = runTest {
        secrets.write("camera.1.password", "old")
        fallback.write("camera.1.password", "new")

        // The keyring's own is the one read while it's there.
        assertEquals(Secret.Found("old"), secrets.lookUp("camera.1.password"))

        assertEquals(Secret.Found("new"), fallback.lookUp("camera.1.password"))
    }

    /** A PIN removed while it was moving stays removed, rather than the move bringing it back. */
    @Test
    fun aSecretDeletedWhileMovingStaysDeleted() = runTest {
        fallback.write("app-lock", "pin")
        val gate = CompletableDeferred<Unit>().also { keyring.gate = it }
        launch { secrets.lookUp("app-lock") }
        runCurrent()
        launch { secrets.delete("app-lock") }
        runCurrent()

        gate.complete(Unit)
        advanceUntilIdle()

        assertEquals(Secret.Missing, secrets.lookUp("app-lock"))
    }

    /** Nor does one changed while it was about to move go back to what it was. */
    @Test
    fun aSecretChangedBeforeAMoveStaysChanged() = runTest {
        fallback.write("app-lock", "old")
        val gate = CompletableDeferred<Unit>().also { keyring.gate = it }
        launch { secrets.write("app-lock", "new") }
        runCurrent()
        launch { secrets.lookUp("app-lock") }
        runCurrent()

        gate.complete(Unit)
        advanceUntilIdle()

        assertEquals(Secret.Found("new"), secrets.lookUp("app-lock"))
    }

    /** A PIN removed while it was being read, before there were notes, isn't noted back as one held. */
    @Test
    fun aSecretDeletedWhileBeingNotedStaysMissing() = runTest {
        keyring.values["app-lock"] = "pin"
        val gate = CompletableDeferred<Unit>().also { keyring.lookUpGate = it }
        launch { secrets.lookUp("app-lock") }
        runCurrent()
        launch { secrets.delete("app-lock") }
        runCurrent()

        gate.complete(Unit)
        advanceUntilIdle()

        assertEquals(Secret.Missing, secrets.lookUp("app-lock"))
    }

    /** Nor does a move bring back an old one beside the new one in the keyring, when the files kept the old one. */
    @Test
    fun aSecretChangedBeforeAMoveStaysChangedWhenItsOldCopyStays() = runTest {
        fallback.write("app-lock", "old")
        files.undeletable = setOf("secret.app-lock")
        val gate = CompletableDeferred<Unit>().also { keyring.gate = it }
        launch { secrets.write("app-lock", "new") }
        runCurrent()
        launch { secrets.lookUp("app-lock") }
        runCurrent()

        gate.complete(Unit)
        advanceUntilIdle()

        assertEquals(Secret.Found("new"), secrets.lookUp("app-lock"))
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

        /** Files it won't write, though it still deletes them. */
        var refused = emptySet<String>()

        /** Files it won't delete. */
        var undeletable = emptySet<String>()

        override suspend fun read(key: String) = values[key]

        override suspend fun write(key: String, value: String) {
            check(!isReadOnly && key !in refused) { "read-only" }
            values[key] = value
        }

        override suspend fun delete(key: String) {
            check(!isReadOnly && key !in undeletable) { "read-only" }
            values -= key
        }
    }
}
