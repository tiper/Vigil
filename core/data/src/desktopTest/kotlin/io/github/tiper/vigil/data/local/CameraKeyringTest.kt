package io.github.tiper.vigil.data.local

import io.github.tiper.vigil.data.platform.KeyValueStore
import io.github.tiper.vigil.data.platform.NotedSecretStore
import io.github.tiper.vigil.data.platform.Secret
import io.github.tiper.vigil.data.platform.SecretStore
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json

class CameraKeyringTest {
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

    private fun dataSource(secrets: SecretStore) = CameraLocalDataSource(files, secrets, Json, Dispatchers.Unconfined)

    @Test
    fun passwordsKeptInTheFilesMoveToTheKeyringOnceItsThere() = runTest {
        val camera = CameraEntity(id = "a", name = "a", protocol = CameraEntity.Protocol.Mjpeg, url = "http://cam/a", password = "hunter2")
        dataSource(NotedSecretStore(keyring = null, files)).write(listOf(camera), emptyMap())

        assertEquals("hunter2", dataSource(NotedSecretStore(keyring, files)).read().cameras.single().password)

        assertEquals("hunter2", keyring.values["camera.a.password"])
        assertFalse(files.values.values.any { "hunter2" in it })
    }
}
