package io.github.tiper.vigil.data.di

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.BindingContainer
import dev.zacsweers.metro.ContributesTo
import dev.zacsweers.metro.Provides
import dev.zacsweers.metro.SingleIn
import io.github.tiper.vigil.data.PlatformContext
import io.github.tiper.vigil.data.StorageLocation
import io.github.tiper.vigil.data.media.MediaLibrary
import io.github.tiper.vigil.data.media.UnsavedRecordings
import io.github.tiper.vigil.data.media.createMediaLibrary
import io.github.tiper.vigil.data.network.NetworkChanges
import io.github.tiper.vigil.data.network.networkChanges
import io.github.tiper.vigil.data.onvif.MulticastLock
import io.github.tiper.vigil.data.onvif.ServiceFinder
import io.github.tiper.vigil.data.onvif.multicastLock
import io.github.tiper.vigil.data.onvif.serviceFinder
import io.github.tiper.vigil.data.platform.IoDispatcher
import io.github.tiper.vigil.data.platform.KeyValueStore
import io.github.tiper.vigil.data.platform.PictureStore
import io.github.tiper.vigil.data.platform.SecretStore
import io.github.tiper.vigil.data.platform.SecureBytes
import io.github.tiper.vigil.data.platform.createKeyValueStore
import io.github.tiper.vigil.data.platform.createPictureStore
import io.github.tiper.vigil.data.platform.createSecretStore
import io.github.tiper.vigil.data.platform.platformIoDispatcher
import io.github.tiper.vigil.data.platform.secureBytes
import io.github.tiper.vigil.data.rtsp.rtspConnector
import io.github.tiper.vigil.domain.lock.AppLock
import io.github.tiper.vigil.domain.repository.UnsavedRecordingRepository
import io.github.tiper.vigil.domain.service.VideoSound
import io.github.tiper.vigil.rtsp.RtspConnector
import io.ktor.client.HttpClient
import io.ktor.client.plugins.HttpTimeout
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.serialization.json.Json

@ContributesTo(AppScope::class)
@BindingContainer
object DataProviders {

    @Provides
    @SingleIn(AppScope::class)
    fun provideJson(): Json = Json { ignoreUnknownKeys = true }

    @Provides
    @SingleIn(AppScope::class)
    fun provideHttpClient(): HttpClient = HttpClient {
        expectSuccess = false
        install(HttpTimeout) {
            connectTimeoutMillis = 10_000
            // MJPEG responses never finish, so only bound the time between packets.
            socketTimeoutMillis = 15_000
        }
    }

    @Provides
    @IoDispatcher
    private fun provideIoDispatcher(): CoroutineDispatcher = platformIoDispatcher

    @Provides
    @SingleIn(AppScope::class)
    private fun provideRtspConnector(@IoDispatcher dispatcher: CoroutineDispatcher): RtspConnector? = rtspConnector(dispatcher)

    @Provides
    @SingleIn(AppScope::class)
    private fun provideKeyValueStore(location: StorageLocation): KeyValueStore = createKeyValueStore(location)

    @Provides
    @SingleIn(AppScope::class)
    private fun providePictureStore(location: StorageLocation): PictureStore = createPictureStore(location)

    @Provides
    @SingleIn(AppScope::class)
    private fun provideMediaLibrary(context: PlatformContext, appLock: AppLock, videoSound: VideoSound): MediaLibrary =
        createMediaLibrary(context, appLock::onCovered, videoSound)

    /** Bound here since recordings in progress need the class itself, which a contributed binding hides. */
    @Provides
    private fun provideUnsavedRecordingRepository(recordings: UnsavedRecordings): UnsavedRecordingRepository = recordings

    @Provides
    @SingleIn(AppScope::class)
    private fun provideSecretStore(store: KeyValueStore): SecretStore = createSecretStore(fallback = store)

    @Provides
    @SingleIn(AppScope::class)
    private fun provideServiceFinder(context: PlatformContext): ServiceFinder = serviceFinder(context)

    @Provides
    @SingleIn(AppScope::class)
    private fun provideMulticastLock(context: PlatformContext): MulticastLock = multicastLock(context)

    @Provides
    @SingleIn(AppScope::class)
    private fun provideNetworkChanges(context: PlatformContext): NetworkChanges = networkChanges(context)

    @Provides
    private fun provideSecureBytes(): SecureBytes = SecureBytes(::secureBytes)
}
