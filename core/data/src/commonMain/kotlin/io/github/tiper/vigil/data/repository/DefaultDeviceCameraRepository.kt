package io.github.tiper.vigil.data.repository

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import io.github.tiper.vigil.data.platform.IoDispatcher
import io.github.tiper.vigil.data.platform.KeyValueStore
import io.github.tiper.vigil.data.platform.Secret
import io.github.tiper.vigil.data.platform.SecretStore
import io.github.tiper.vigil.data.platform.SecureBytes
import io.github.tiper.vigil.data.platform.read
import io.github.tiper.vigil.domain.catching
import io.github.tiper.vigil.domain.model.CameraId
import io.github.tiper.vigil.domain.model.Credentials
import io.github.tiper.vigil.domain.model.DeviceCameraInterruption
import io.github.tiper.vigil.domain.model.DeviceCameraLens
import io.github.tiper.vigil.domain.model.DeviceCameraMode
import io.github.tiper.vigil.domain.model.DeviceCameraSettings
import io.github.tiper.vigil.domain.model.DeviceCameraStatus
import io.github.tiper.vigil.domain.model.newDeviceCameraPassword
import io.github.tiper.vigil.domain.repository.DeviceCameraRepository
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant
import kotlin.uuid.ExperimentalUuidApi
import kotlin.uuid.Uuid
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.transformLatest
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** The settings in a file, except the stream's password, which goes where the cameras' passwords do. */
@Inject
@SingleIn(AppScope::class)
@ContributesBinding(AppScope::class)
internal class DefaultDeviceCameraRepository(
    private val store: KeyValueStore,
    private val secrets: SecretStore,
    private val json: Json,
    private val random: SecureBytes,
    @param:IoDispatcher private val ioDispatcher: CoroutineDispatcher,
) : DeviceCameraRepository {
    private val mutex = Mutex()
    private val cache = MutableStateFlow<DeviceCameraSettings?>(null)

    /** The password in use while the device won't open the one it has, and never written over that one. */
    private var standIn: String? = null

    /**
     * The password this run has written to the secrets, which isn't written again. One read from them isn't
     * counted: written once more, it moves to where the secrets go now, as from the files to a keyring that's
     * come within reach on a computer.
     */
    private var keptPassword: String? = null
    private val current = MutableStateFlow<DeviceCameraStatus>(DeviceCameraStatus.Off)

    override val status: StateFlow<DeviceCameraStatus> get() = current

    override fun report(status: DeviceCameraStatus) {
        current.value = status
    }

    private val camera = MutableStateFlow<(suspend () -> ByteArray?)?>(null)

    override suspend fun picture(): ByteArray? = camera.value?.invoke()

    override suspend fun offerPictures(take: suspend () -> ByteArray?): Nothing {
        camera.value = take
        try {
            awaitCancellation()
        } finally {
            // Unless another has taken over since.
            camera.compareAndSet(take, null)
        }
    }

    /** Goes on asking for the password while there's a [standIn] for it, so that the camera takes it back by itself. */
    @OptIn(ExperimentalCoroutinesApi::class)
    override fun observeSettings(): Flow<DeviceCameraSettings> =
        cache.onStart { mutex.withLock { loadLocked() } }.filterNotNull().transformLatest { settings ->
            emit(settings)
            while (settings.credentials.password == standIn) {
                delay(RETRY_LATER)
                mutex.withLock { loadLocked() }
            }
        }

    override suspend fun update(transform: (DeviceCameraSettings) -> DeviceCameraSettings) = mutex.withLock {
        val before = loadLocked()
        val updated = transform(before)
        if (updated != before) write(updated)
    }

    override suspend fun newPassword() = update { it.copy(credentials = it.credentials.copy(password = password())) }

    private fun password() = newDeviceCameraPassword(random::bytes)

    /** What's kept, completed and kept again where a password or a camera id is missing. */
    @OptIn(ExperimentalUuidApi::class)
    private suspend fun loadLocked(): DeviceCameraSettings {
        cache.value?.let { return withKeptPassword(it) }
        val (entity, kept) = withContext(ioDispatcher) {
            store.read(KEY)?.let { runCatching { json.decodeFromString<Entity>(it) }.getOrNull() } to readPassword()
        }
        val password = when (kept) {
            is Secret.Found -> kept.value
            Secret.Missing -> password()
            Secret.Unreadable -> standIn()
        }
        val settings = DeviceCameraSettings(
            enabled = entity?.enabled ?: false,
            lens = DeviceCameraLens.entries.firstOrNull { it.name == entity?.lens } ?: DeviceCameraLens.Back,
            mode = entity?.mode() ?: DeviceCameraMode.Default,
            sound = entity?.sound ?: false,
            night = entity?.night ?: true,
            nightMono = entity?.nightMono ?: false,
            comeBack = entity?.comeBack ?: false,
            makerListChecked = entity?.makerListChecked ?: false,
            interruption = entity?.interruption(),
            credentials = Credentials(entity?.username ?: DeviceCameraSettings.DEFAULT_USERNAME, password),
            cameraId = CameraId(entity?.cameraId ?: Uuid.random().toString()),
        )
        // Where it can't be kept, the camera still works until Vigil closes.
        if (entity?.cameraId == null || kept == Secret.Missing) catching { write(settings) }
        cache.value = settings
        return settings
    }

    /** Asked for again where the device has one and won't open it for now: a new one would shut out everyone who uses it. */
    private suspend fun readPassword(): Secret {
        repeat(TRIES) {
            secrets.lookUp(PASSWORD).let { if (it != Secret.Unreadable) return it }
            delay(RETRY)
        }
        return secrets.lookUp(PASSWORD)
    }

    /** The same one at every start, where that can be kept: the device may have lost the real one for good. */
    private suspend fun standIn(): String = withContext(ioDispatcher) {
        secrets.read(STAND_IN) ?: password().also { catching { secrets.write(STAND_IN, it) } }
    }.also { standIn = it }

    /** [settings] with the password that's kept instead of the [standIn], once the device opens it. */
    private suspend fun withKeptPassword(settings: DeviceCameraSettings): DeviceCameraSettings {
        if (settings.credentials.password != standIn) return settings
        val kept = withContext(ioDispatcher) { secrets.read(PASSWORD) } ?: return settings
        return settings.copy(credentials = settings.credentials.copy(password = kept)).also { cache.value = it }
    }

    /** Finished once begun, so that the file, the password and what's shown agree even when the screen is closed. */
    private suspend fun write(settings: DeviceCameraSettings) = withContext(NonCancellable + ioDispatcher) {
        store.write(
            KEY,
            json.encodeToString(
                Entity(
                    enabled = settings.enabled,
                    lens = settings.lens.name,
                    width = settings.mode.width,
                    height = settings.mode.height,
                    frameRate = settings.mode.frameRate,
                    sound = settings.sound,
                    night = settings.night,
                    nightMono = settings.nightMono,
                    comeBack = settings.comeBack,
                    makerListChecked = settings.makerListChecked,
                    interruption = settings.interruption?.kind?.name,
                    interruptedAt = settings.interruption?.at?.toEpochMilliseconds(),
                    username = settings.credentials.username,
                    cameraId = settings.cameraId.value,
                ),
            ),
        )
        // After the file, so that a file that can't be written leaves the password as it was too.
        val password = settings.credentials.password
        val shown = cache.value?.credentials?.password
        if (password != standIn && password != keptPassword) {
            try {
                secrets.write(PASSWORD, password)
                keptPassword = password
            } catch (e: Exception) {
                // Only a new password fails the change: one that couldn't be kept since the start is tried again with each.
                if (password != shown) {
                    // The rest is in the file: shown with the password still kept, as the next start reads them.
                    shown?.let { cache.value = settings.copy(credentials = settings.credentials.copy(password = it)) }
                    throw e
                }
            }
        }
        cache.value = settings
    }

    /** The mode kept, or the nearest to what an older version kept. */
    private fun Entity.mode(): DeviceCameraMode {
        val rate = frameRate?.takeIf { it > 0 } ?: DeviceCameraMode.Default.frameRate
        if (width != null && height != null) return DeviceCameraMode(width, height, rate)
        val (oldWidth, oldHeight) = when (resolution) {
            "Hd" -> 1280 to 720
            "FullHd" -> 1920 to 1080
            // As big as it goes: the lens's biggest is the nearest.
            "Highest" -> 7680 to 4320
            else -> DeviceCameraMode.Default.width to DeviceCameraMode.Default.height
        }
        return DeviceCameraMode(oldWidth, oldHeight, rate)
    }

    private fun Entity.interruption(): DeviceCameraInterruption? {
        val kind = DeviceCameraInterruption.Kind.entries.firstOrNull { it.name == interruption } ?: return null
        return DeviceCameraInterruption(kind, Instant.fromEpochMilliseconds(interruptedAt ?: return null))
    }

    @Serializable
    private data class Entity(
        val enabled: Boolean = false,
        val lens: String? = null,
        val width: Int? = null,
        val height: Int? = null,
        val frameRate: Int? = null,
        /** How older versions kept the size: by name, now [width] and [height]. */
        val resolution: String? = null,
        val sound: Boolean = false,
        val night: Boolean = true,
        val nightMono: Boolean = false,
        val comeBack: Boolean = false,
        val makerListChecked: Boolean = false,
        val interruption: String? = null,
        val interruptedAt: Long? = null,
        val username: String? = null,
        val cameraId: String? = null,
    )

    private companion object {
        const val KEY = "device-camera.json"
        const val TRIES = 5
        val RETRY = 500.milliseconds
        val RETRY_LATER = 1.minutes
        const val PASSWORD = "device-camera"
        const val STAND_IN = "device-camera.stand-in"
    }
}
