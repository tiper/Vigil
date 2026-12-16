package io.github.tiper.vigil.data.repository

import io.github.tiper.vigil.data.platform.KeyValueStore
import io.github.tiper.vigil.data.platform.SecretStore
import io.github.tiper.vigil.domain.model.DeviceCameraInterruption
import io.github.tiper.vigil.domain.model.DeviceCameraLens
import io.github.tiper.vigil.domain.model.DeviceCameraMode
import io.github.tiper.vigil.domain.model.DeviceCameraSettings
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue
import kotlin.time.Instant
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json

class DeviceCameraRepositoryTest {
    private class MapStore : KeyValueStore, SecretStore {
        val values = mutableMapOf<String, String>()
        override suspend fun read(key: String) = values[key]
        override suspend fun write(key: String, value: String) { values[key] = value }
        override suspend fun delete(key: String) { values.remove(key) }
    }

    private val files = MapStore()
    private val secrets = MapStore()
    private var seed = 0

    private fun TestScope.repository() = DefaultDeviceCameraRepository(
        files,
        secrets,
        Json { ignoreUnknownKeys = true },
        { count -> ByteArray(count) { (seed++ * 7).toByte() } },
        StandardTestDispatcher(testScheduler),
    )

    @Test
    fun startsOffWithLowDefaultsAndAPasswordOfItsOwn() = runTest {
        val settings = repository().observeSettings().first()

        assertFalse(settings.enabled)
        assertEquals(DeviceCameraMode(640, 480, 15), settings.mode)
        assertFalse(settings.sound)
        assertFalse(settings.comeBack)
        assertFalse(settings.makerListChecked)
        assertEquals("vigil", settings.credentials.username)
        assertEquals(16, settings.credentials.password.length)
        assertTrue(settings.cameraId.value.isNotEmpty())
    }

    @Test
    fun thePasswordAndTheCameraStayTheSame() = runTest {
        val first = repository().observeSettings().first()
        assertEquals(first, repository().observeSettings().first())
    }

    @Test
    fun thePasswordIsKeptWithTheSecretsOnly() = runTest {
        val password = repository().observeSettings().first().credentials.password
        assertEquals(listOf(password), secrets.values.values.toList())
        assertFalse(files.values.values.any { password in it })
    }

    @Test
    fun whatTheUserChoosesIsKept() = runTest {
        val repository = repository()
        repository.update { it.copy(enabled = true, lens = DeviceCameraLens.Front, mode = DeviceCameraMode(1280, 720, 30), sound = true, comeBack = true, makerListChecked = true) }
        val before = repository.observeSettings().first()
        repository.newPassword()

        val kept = repository().observeSettings().first()
        assertEquals(before.copy(credentials = kept.credentials), kept)
        assertTrue(kept.enabled && kept.sound && kept.comeBack && kept.makerListChecked)
        assertEquals(DeviceCameraLens.Front, kept.lens)
        assertNotEquals(before.credentials.password, kept.credentials.password)
        assertEquals(DeviceCameraSettings.DEFAULT_USERNAME, kept.credentials.username)
    }

    @Test
    fun whatStoppedTheCameraIsKept() = runTest {
        val paused = DeviceCameraInterruption(DeviceCameraInterruption.Kind.Paused, Instant.fromEpochMilliseconds(1_700_000_000_123))
        repository().update { it.copy(interruption = paused) }
        assertEquals(paused, repository().observeSettings().first().interruption)
    }

    @Test
    fun aSizeKeptByAnOlderVersionBecomesTheNearestMode() = runTest {
        files.values["device-camera.json"] = """{"enabled":true,"resolution":"FullHd","frameRate":30,"cameraId":"c"}"""
        assertEquals(DeviceCameraMode(1920, 1080, 30), repository().observeSettings().first().mode)
    }

    @Test
    fun aLostPasswordIsReplacedNotLeftEmpty() = runTest {
        val first = repository().observeSettings().first()
        secrets.values.clear()
        val second = repository().observeSettings().first()
        assertEquals(first.cameraId, second.cameraId)
        assertEquals(16, second.credentials.password.length)
        assertNotEquals(first.credentials.password, second.credentials.password)
    }
}
