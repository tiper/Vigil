package io.github.tiper.vigil.data.repository

import io.github.tiper.vigil.data.platform.SecretStore
import kotlin.coroutines.ContinuationInterceptor
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runTest

@OptIn(ExperimentalCoroutinesApi::class)
class DefaultAppLockRepositoryTest {
    private class Secrets : SecretStore {
        val values = HashMap<String, String>()
        var isOpen = true
        val dispatchers = HashSet<ContinuationInterceptor?>()

        private suspend fun visit() {
            dispatchers += currentCoroutineContext()[ContinuationInterceptor]
        }

        override suspend fun read(key: String): String? {
            visit()
            return values[key].takeIf { isOpen }
        }

        override suspend fun isMissing(key: String): Boolean {
            visit()
            return isOpen && key !in values
        }

        override suspend fun write(key: String, value: String) {
            visit()
            values[key] = value
        }

        override suspend fun delete(key: String) {
            visit()
            values -= key
        }
    }

    @Test
    fun wrongTriesAreStillThereOnceReopened() = runTest {
        val secrets = Secrets()
        val io = StandardTestDispatcher(testScheduler)
        DefaultAppLockRepository(secrets, io).setFailures(3)
        assertEquals(3, DefaultAppLockRepository(secrets, io).failures())
        DefaultAppLockRepository(secrets, io).setFailures(0)
        assertEquals(0, DefaultAppLockRepository(secrets, io).failures())
    }

    @Test
    fun aPinFromAnEarlierVersionStays() = runTest {
        val secrets = Secrets()
        // As the first version with a lock wrote it: 2580.
        secrets.values["app-lock"] = "AAECAwQFBgcICQoLDA0ODw==:YcM+hXABj3h0LRZgSVOvmNEX0E7mwAg9PfDHu586Bsc="
        val before = secrets.values.toMap()

        val updated = DefaultAppLockRepository(secrets, StandardTestDispatcher(testScheduler))
        assertTrue(updated.observeEnabled().first())
        assertFalse(updated.matches("1234"))
        assertTrue(updated.matches("2580"))
        assertEquals(0, updated.failures())
        assertEquals<Map<String, String>>(before, secrets.values)
    }

    @Test
    fun aPinTheDeviceWontOpenYetStillLocks() = runTest {
        val secrets = Secrets()
        val io = StandardTestDispatcher(testScheduler)
        DefaultAppLockRepository(secrets, io).setPin("1234")
        val before = secrets.values.toMap()
        secrets.isOpen = false

        val repository = DefaultAppLockRepository(secrets, io)
        assertTrue(repository.observeEnabled().first())
        assertFalse(repository.canRead())
        assertFalse(repository.matches("1234"))
        assertNull(repository.failures())

        secrets.isOpen = true
        assertTrue(repository.canRead())
        assertTrue(repository.matches("1234"))
        assertTrue(repository.observeEnabled().first())
        assertEquals<Map<String, String>>(before, secrets.values)
    }

    @Test
    fun withoutAPinItOpensOnceTheDeviceSaysSo() = runTest {
        val secrets = Secrets()
        secrets.isOpen = false
        val repository = DefaultAppLockRepository(secrets, StandardTestDispatcher(testScheduler))
        val seen = mutableListOf<Boolean>()
        backgroundScope.launch { repository.observeEnabled().toList(seen) }
        advanceTimeBy(1.minutes)
        assertEquals(listOf(true), seen)
        secrets.isOpen = true
        advanceTimeBy(6.seconds)
        assertEquals(listOf(true, false), seen)
    }

    @Test
    fun theSecretStoreIsOnlyTouchedOnTheIoDispatcher() = runTest {
        val io = StandardTestDispatcher(testScheduler)
        val secrets = Secrets()
        val repository = DefaultAppLockRepository(secrets, io)

        assertFalse(repository.observeEnabled().first())
        repository.setPin("1234")
        assertTrue(repository.matches("1234"))
        repository.setPin(null)

        assertEquals(setOf<ContinuationInterceptor?>(io), secrets.dispatchers)
        assertFalse(repository.matches("1234"))
    }
}
