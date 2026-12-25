package io.github.tiper.vigil.di

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.DependencyGraph
import dev.zacsweers.metro.Provides
import dev.zacsweers.metro.SingleIn
import dev.zacsweers.metro.createGraphFactory
import dev.zacsweers.metrox.viewmodel.ViewModelGraph
import io.github.tiper.vigil.crash.catchCrashes
import io.github.tiper.vigil.data.PlatformContext
import io.github.tiper.vigil.data.StorageLocation
import io.github.tiper.vigil.domain.diagnostics.CrashReport
import io.github.tiper.vigil.domain.diagnostics.CrashRepository
import io.github.tiper.vigil.domain.diagnostics.Diagnostics
import io.github.tiper.vigil.domain.footage.FootageRecorder
import io.github.tiper.vigil.domain.lock.AppLock
import io.github.tiper.vigil.domain.motion.MotionMonitor
import io.github.tiper.vigil.domain.repository.SyncRepository
import io.github.tiper.vigil.domain.service.KeyframeDecoder
import io.github.tiper.vigil.domain.service.MinuteOfDay
import io.github.tiper.vigil.domain.service.SoundDecoder
import io.github.tiper.vigil.domain.service.VideoSound
import io.github.tiper.vigil.domain.usecase.AnnounceDeviceCameraUseCase
import io.github.tiper.vigil.domain.usecase.ObserveCamerasUseCase
import io.github.tiper.vigil.domain.usecase.ObserveDeviceCameraUseCase
import io.github.tiper.vigil.domain.usecase.ObserveViewSettingsUseCase
import io.github.tiper.vigil.domain.usecase.ObserveVisibleCamerasUseCase
import io.github.tiper.vigil.domain.usecase.PlayVideoUseCase
import io.github.tiper.vigil.domain.usecase.RecordingResults
import io.github.tiper.vigil.domain.usecase.ReportDeviceCameraUseCase
import io.github.tiper.vigil.domain.usecase.RetryUnsavedRecordingsUseCase
import io.github.tiper.vigil.domain.usecase.SetWatchInBackgroundUseCase
import io.github.tiper.vigil.domain.usecase.TakeCameraPictureUseCase
import io.github.tiper.vigil.domain.usecase.UpdateDeviceCameraUseCase
import io.github.tiper.vigil.notifications.SmallPicture
import io.github.tiper.vigil.ui.feed.platformKeyframeDecoder
import io.github.tiper.vigil.ui.feed.platformSoundDecoder
import io.github.tiper.vigil.ui.feed.platformVideoSound
import io.github.tiper.vigil.ui.time.currentMinuteOfDay
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob

/** Root of the object graph. Bindings are contributed to [AppScope] by every module. */
@DependencyGraph(AppScope::class)
interface AppGraph : ViewModelGraph {

    /**
     * Where work that outlives every screen runs, for as long as the process does. Whatever runs
     * in it catches its own failures: one left uncaught takes the app down, as it should.
     */
    val appScope: CoroutineScope

    /** Started by each platform's entry point; runs for as long as the process does. */
    val motionMonitor: MotionMonitor

    /** Started alongside [motionMonitor], and allowed to run when it is. */
    val footageRecorder: FootageRecorder

    /** Started by the first screen, not with the process; keeps cameras the same across paired devices. */
    val syncRepository: SyncRepository

    /** Told about by the app itself: a recording can end after its screen has gone. */
    val recordingResults: RecordingResults

    /** Run as the process starts, and when the app is asked to try again. */
    val retryUnsavedRecordings: RetryUnsavedRecordingsUseCase

    /** Shows the video a recording was saved as. */
    val playVideo: PlayVideoUseCase

    /** Read by notifications, which speak for a Vigil too small to. */
    val smallPicture: SmallPicture

    /** Read by notifications, which leave pictures out while the lock is on. */
    val appLock: AppLock

    /** Read by the iOS widgets, which have no view models. */
    val observeCameras: ObserveCamerasUseCase

    /** Read by the widgets, the launcher's shortcuts and the Android Auto screens, which the app lock empties. */
    val observeVisibleCameras: ObserveVisibleCamerasUseCase

    /** Read by the Android Auto screens, which can only show still pictures. */
    val takeCameraPicture: TakeCameraPictureUseCase

    /** Read by the Android service that keeps Vigil running while anything is being watched. */
    val observeViewSettings: ObserveViewSettingsUseCase

    /** Read by the notification that turns watching in the background off. */
    val setWatchInBackground: SetWatchInBackgroundUseCase

    /** Read by the Android service that makes the device a camera. */
    val observeDeviceCamera: ObserveDeviceCameraUseCase

    /** Told by that service how the camera is doing. */
    val reportDeviceCamera: ReportDeviceCameraUseCase

    /** How that service shows the device to paired ones as a camera. */
    val announceDeviceCamera: AnnounceDeviceCameraUseCase

    /** Read by the notification that turns the device's camera off. */
    val updateDeviceCamera: UpdateDeviceCameraUseCase

    /** Given each crash as the app goes down, wherever Vigil runs, the car included. */
    val crashes: CrashRepository

    @Provides
    @SingleIn(AppScope::class)
    fun provideAppScope(): CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    @Provides
    fun keyframeDecoder(): KeyframeDecoder = platformKeyframeDecoder

    @Provides
    fun soundDecoder(): SoundDecoder = platformSoundDecoder

    @Provides
    fun videoSound(): VideoSound = platformVideoSound

    @Provides
    fun minuteOfDay(): MinuteOfDay = MinuteOfDay(::currentMinuteOfDay)

    @DependencyGraph.Factory
    fun interface Factory {
        fun create(@Provides storageLocation: StorageLocation, @Provides platformContext: PlatformContext): AppGraph
    }
}

/**
 * Creates the graph. Call once per process and keep the instance (e.g. in the Android `Application`).
 * Each platform exposes its own `createAppGraph` that supplies these.
 *
 * @param storageRoot directory for app data; a `localStorage` key prefix on the web.
 */
internal fun buildAppGraph(storageRoot: String, context: PlatformContext): AppGraph =
    createGraphFactory<AppGraph.Factory>().create(StorageLocation(storageRoot), context).also { graph ->
        catchCrashes(context) { trace, version, platform ->
            graph.crashes.keep(CrashReport.describe(trace, version, platform, Diagnostics.recent))
        }
    }
