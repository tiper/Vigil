package io.github.tiper.vigil.data.repository

import io.github.tiper.vigil.data.platform.SecretStore
import kotlin.coroutines.ContinuationInterceptor
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest

class DefaultAppLockRepositoryTest {
    private class Secrets : SecretStore {
        val values = HashMap<String, String>()
        val dispatchers = HashSet<ContinuationInterceptor?>()

        private suspend fun visit() {
            dispatchers += currentCoroutineContext()[ContinuationInterceptor]
        }

        override suspend fun read(key: String): String? {
            visit()
            return values[key]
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
