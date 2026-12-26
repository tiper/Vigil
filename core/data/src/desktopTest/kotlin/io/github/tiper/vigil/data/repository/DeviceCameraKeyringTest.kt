package io.github.tiper.vigil.data.repository

import io.github.tiper.vigil.data.platform.KeyValueStore
import io.github.tiper.vigil.data.platform.NotedSecretStore
import io.github.tiper.vigil.data.platform.Secret
import io.github.tiper.vigil.data.platform.SecretStore
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json

class DeviceCameraKeyringTest {
    private val files = object : KeyValueStore {
        val values = mutableMapOf<String, String>()
        override suspend fun read(key: String) = values[key]
        override suspend fun write(key: String, value: String) { values[key] = value }
        override suspend fun delete(key: String) { values -= key }
    }

    private val keyring = object : SecretStore {
        val values = mutableMapOf<String, String>()
        override suspend fun lookUp(key: String) = values[key]?.let(Secret::Found) ?: Secret.Missing
        override suspend fun write(key: String, value: String) { values[key] = value }
        override suspend fun delete(key: String) { values -= key }
    }

    private fun TestScope.repository(secrets: SecretStore) =
        DefaultDeviceCameraRepository(files, secrets, Json, Random(0)::nextBytes, StandardTestDispatcher(testScheduler))

    @Test
    fun aPasswordKeptInTheFilesMovesToTheKeyringWithTheNextChange() = runTest {
        val password = repository(NotedSecretStore(keyring = null, files)).observeSettings().first().credentials.password

        repository(NotedSecretStore(keyring, files)).update { it.copy(sound = true) }

        assertEquals(password, keyring.values["device-camera"])
        assertFalse(files.values.values.any { it == password })
    }
}
