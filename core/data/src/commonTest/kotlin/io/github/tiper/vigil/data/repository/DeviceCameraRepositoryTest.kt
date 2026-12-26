package io.github.tiper.vigil.data.repository

import io.github.tiper.vigil.data.platform.KeyValueStore
import io.github.tiper.vigil.data.platform.Secret
import io.github.tiper.vigil.data.platform.SecretStore
import io.github.tiper.vigil.domain.model.Credentials
import io.github.tiper.vigil.domain.model.DeviceCameraInterruption
import io.github.tiper.vigil.domain.model.DeviceCameraLens
import io.github.tiper.vigil.domain.model.DeviceCameraMode
import io.github.tiper.vigil.domain.model.DeviceCameraSettings
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json

class DeviceCameraRepositoryTest {
    private class MapStore : KeyValueStore {
        val values = mutableMapOf<String, String>()
        var failing = false
        override suspend fun read(key: String) = values[key]
        override suspend fun write(key: String, value: String) {
            check(!failing) { "Disk full" }
            values[key] = value
        }
        override suspend fun delete(key: String) { values.remove(key) }
    }

    private class MapSecrets : SecretStore {
        val values = mutableMapOf<String, String>()
        var isOpen = true

        /** What was written with a key the device no longer has. */
        val lost = mutableSetOf<String>()
        override suspend fun lookUp(key: String) = values[key]?.let { if (isOpen && key !in lost) Secret.Found(it) else Secret.Unreadable } ?: Secret.Missing
        override suspend fun write(key: String, value: String) {
            check(isOpen) { "keystore unavailable" }
            values[key] = value
            lost -= key
        }
        override suspend fun delete(key: String) { values.remove(key) }
    }

    private val files = MapStore()
    private val secrets = MapSecrets()
    private val random = Random(0)

    private fun TestScope.repository() = DefaultDeviceCameraRepository(
        files,
        secrets,
        Json { ignoreUnknownKeys = true },
        random::nextBytes,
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
    fun showsWhatTheCameraSeesWhileItRuns() = runTest {
        val repository = repository()
        assertNull(repository.picture())

        val camera = launch { repository.offerPictures { byteArrayOf(1) } }
        runCurrent()
        assertContentEquals(byteArrayOf(1), repository.picture())

        camera.cancelAndJoin()
        assertNull(repository.picture())
    }

    @Test
    fun thePasswordAndTheCameraStayTheSame() = runTest {
        val first = repository().observeSettings().first()
        assertEquals(first, repository().observeSettings().first())
    }

    @Test
    fun aPasswordTheDeviceWontOpenForNowStays() = runTest {
        val password = repository().observeSettings().first().credentials.password
        secrets.isOpen = false
        backgroundScope.launch {
            delay(1.seconds)
            secrets.isOpen = true
        }
        assertEquals(password, repository().observeSettings().first().credentials.password)
    }

    @Test
    fun theCameraWorksWhereThePasswordCantBeKept() = runTest {
        val password = repository().observeSettings().first().credentials.password
        secrets.isOpen = false
        assertEquals(16, repository().observeSettings().first().credentials.password.length)
        assertEquals(listOf(password), secrets.values.values.toList())
    }

    @Test
    fun aPasswordTheDeviceWontOpenIsNeverWrittenOverAndComesBack() = runTest {
        val before = repository().observeSettings().first()
        secrets.isOpen = false
        val repository = repository()
        assertNotEquals(before.credentials, repository.observeSettings().first().credentials)
        repository.update { it.copy(sound = true) }

        secrets.isOpen = true
        repository.update { it.copy(night = false) }
        assertEquals(before.copy(sound = true, night = false), repository.observeSettings().first())
        assertEquals(before.copy(sound = true, night = false), repository().observeSettings().first())
    }

    @Test
    fun aNewPasswordAskedForReplacesOneTheDeviceWontOpen() = runTest {
        repository().observeSettings().first()
        secrets.isOpen = false
        val repository = repository()
        repository.observeSettings().first()
        assertFailsWith<IllegalStateException> { repository.newPassword() }

        secrets.isOpen = true
        repository.newPassword()
        assertEquals(repository.observeSettings().first(), repository().observeSettings().first())
    }

    @Test
    fun aNewNameSavedWithTheStandInLeavesThePassword() = runTest {
        val before = repository().observeSettings().first().credentials
        secrets.isOpen = false
        val repository = repository()
        val standIn = repository.observeSettings().first().credentials

        secrets.isOpen = true
        repository.update { it.copy(credentials = standIn.copy(username = "me")) }
        assertEquals(before.copy(username = "me"), repository().observeSettings().first().credentials)
    }

    @Test
    fun thePasswordComesBackByItselfForWhoIsWatching() = runTest {
        val before = repository().observeSettings().first()
        secrets.isOpen = false
        val seen = mutableListOf<DeviceCameraSettings>()
        val repository = repository()
        backgroundScope.launch { repository.observeSettings().toList(seen) }
        advanceTimeBy(1.minutes)
        assertNotEquals(before, seen.single())
        secrets.isOpen = true
        advanceTimeBy(2.minutes)
        assertEquals(before, seen.last())
    }

    @Test
    fun withThePasswordLostForGoodEveryStartHasTheSameOne() = runTest {
        val before = repository().observeSettings().first()
        secrets.lost += secrets.values.keys
        val first = repository().observeSettings().first()
        assertNotEquals(before, first)
        assertEquals(first, repository().observeSettings().first())

        val repository = repository()
        repository.newPassword()
        assertEquals(repository.observeSettings().first(), repository().observeSettings().first())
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
    fun aNewPasswordThatCannotBeSavedChangesNothing() = runTest {
        val repository = repository()
        val before = repository.observeSettings().first()
        files.failing = true

        assertFailsWith<IllegalStateException> { repository.newPassword() }

        files.failing = false
        assertEquals(before, repository.observeSettings().first())
        assertEquals(before, repository().observeSettings().first())
    }

    @Test
    fun aSignInThatCannotBeSavedChangesNothing() = runTest {
        val repository = repository()
        val before = repository.observeSettings().first()
        files.failing = true

        assertFailsWith<IllegalStateException> { repository.update { it.copy(credentials = Credentials("garden", "another-password")) } }

        files.failing = false
        assertEquals(before, repository.observeSettings().first())
        assertEquals(before, repository().observeSettings().first())
    }

    @Test
    fun aSignInWhosePasswordCannotBeKeptShowsWhatTheNextStartReads() = runTest {
        val repository = repository()
        val before = repository.observeSettings().first()
        secrets.isOpen = false

        assertFailsWith<IllegalStateException> { repository.update { it.copy(credentials = Credentials("garden", "another-password")) } }

        secrets.isOpen = true
        val shown = repository.observeSettings().first().credentials
        assertEquals(Credentials("garden", before.credentials.password), shown)
        assertEquals(shown, repository().observeSettings().first().credentials)
    }

    @Test
    fun aPasswordThatCouldNotBeKeptIsKeptWithTheNextChange() = runTest {
        secrets.isOpen = false
        val repository = repository()
        val made = repository.observeSettings().first().credentials.password

        secrets.isOpen = true
        repository.update { it.copy(sound = true) }
        assertEquals(made, repository().observeSettings().first().credentials.password)
    }

    @Test
    fun aChangeSavedWhileThePasswordStillCantBeKeptDoesntFail() = runTest {
        secrets.isOpen = false
        val repository = repository()
        val made = repository.observeSettings().first().credentials.password

        repository.update { it.copy(sound = true) }

        assertEquals(made, repository.observeSettings().first().credentials.password)
        assertTrue(repository().observeSettings().first().sound)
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
