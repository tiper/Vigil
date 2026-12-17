package io.github.tiper.vigil.domain.usecase

import dev.zacsweers.metro.Inject
import io.github.tiper.vigil.domain.model.Camera
import io.github.tiper.vigil.domain.model.CameraId
import io.github.tiper.vigil.domain.model.Credentials
import io.github.tiper.vigil.domain.model.Detection
import io.github.tiper.vigil.domain.model.MotionEvent
import io.github.tiper.vigil.domain.model.MotionSettings
import io.github.tiper.vigil.domain.model.OnvifBinding
import io.github.tiper.vigil.domain.model.SavedMedia
import io.github.tiper.vigil.domain.model.SoundSensitivity
import io.github.tiper.vigil.domain.model.alerting
import io.github.tiper.vigil.domain.motion.MotionMonitor
import io.github.tiper.vigil.domain.repository.MediaRepository
import io.github.tiper.vigil.domain.repository.MotionEventRepository
import io.github.tiper.vigil.domain.repository.OnvifRepository
import io.github.tiper.vigil.domain.repository.SettingsRepository
import io.github.tiper.vigil.domain.service.KeyframeDecoder
import io.github.tiper.vigil.domain.service.SoundDecoder
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

@Inject
class ObserveMotionEventsUseCase(private val repository: MotionEventRepository) {
    operator fun invoke(): Flow<List<MotionEvent>> = repository.observeEvents()
}

@Inject
class ObserveUnseenMotionEventsUseCase(private val repository: MotionEventRepository) {
    operator fun invoke(): Flow<Int> = repository.observeUnseenCount()
}

@Inject
class MarkMotionEventsSeenUseCase(private val repository: MotionEventRepository) {
    suspend operator fun invoke() = repository.markSeen()
}

@Inject
class GetMotionEventPictureUseCase(private val repository: MotionEventRepository) {
    suspend operator fun invoke(event: MotionEvent): ByteArray? = event.jpeg ?: repository.picture(event.id)
}

@Inject
class RemoveMotionEventUseCase(private val repository: MotionEventRepository) {
    suspend operator fun invoke(id: String): MotionEvent? = repository.remove(id)
}

@Inject
class RemoveMotionEventsUseCase(private val repository: MotionEventRepository) {
    suspend operator fun invoke(ids: Set<String>): List<MotionEvent> = repository.remove(ids)
}

/** A clip goes with its event, but only once there's no taking the event back. */
@Inject
class DeleteMotionClipsUseCase(private val media: MediaRepository) {
    suspend operator fun invoke(events: List<MotionEvent>) = events.forEach { event -> event.clip?.let { media.deleteVideo(it) } }
}

@Inject
class PlayMotionClipUseCase(private val media: MediaRepository) {
    suspend operator fun invoke(event: MotionEvent): Boolean = event.clip?.let { media.playVideo(it) } == true
}

/** Plays a video saved under this name. @return `false` if it has gone, or nothing here can play it. */
@Inject
class PlayVideoUseCase(private val media: MediaRepository) {
    suspend operator fun invoke(fileName: String): Boolean = media.playVideo(fileName)
}

@Inject
class RestoreMotionEventsUseCase(private val repository: MotionEventRepository) {
    suspend operator fun invoke(events: List<MotionEvent>) = repository.restore(events)
}

/** Keeps an event's picture among the user's photos. @return `null` if the event has no picture. */
@Inject
class SaveMotionEventPictureUseCase(
    private val events: MotionEventRepository,
    private val media: MediaRepository,
) {
    suspend operator fun invoke(event: MotionEvent): SavedMedia? {
        val jpeg = event.jpeg ?: events.picture(event.id) ?: return null
        return media.saveSnapshot(event.cameraName, jpeg, event.orientation)
    }
}

/** Whether motion can be spotted in the picture of a camera that only sends video. */
@Inject
class SpotsMotionInVideoUseCase(private val decoder: KeyframeDecoder) {
    operator fun invoke(): Boolean = decoder.isAvailable
}

/** This device's alert settings for [camera]: each device's own, never shared. */
@Inject
class ObserveOwnAlertsUseCase(private val settings: SettingsRepository) {
    operator fun invoke(camera: Camera): Flow<MotionSettings> = settings.observeViewSettings().map { it.alerting(camera).motion }.distinctUntilChanged()
}

/** Sets this device's alert settings for [camera], which reach no other device. */
@Inject
class SetOwnAlertsUseCase(private val settings: SettingsRepository) {
    suspend operator fun invoke(camera: CameraId, alerts: MotionSettings) = settings.updateViewSettings {
        it.copy(ownAlerts = it.ownAlerts + (camera to alerts))
    }
}

/**
 * Subscribes this device to what [camera] hears, or unsubscribes it: its sound alerts, here only.
 * Subscribing keeps Vigil watching with it closed, since that is what alerts are for.
 */
@Inject
class SetSoundAlertsUseCase(private val settings: SettingsRepository) {
    suspend operator fun invoke(camera: Camera, on: Boolean) = settings.updateViewSettings {
        val alerts = it.alerting(camera).motion
        val sound = if (on) alerts.sound ?: SoundSensitivity.Medium else null
        it.copy(ownAlerts = it.ownAlerts + (camera.id to alerts.copy(sound = sound)), watchInBackground = it.watchInBackground || on)
    }
}

/** Whether this device can listen to cameras' sound, to alert when one hears something. */
@Inject
class HearsSoundUseCase(private val decoder: SoundDecoder) {
    operator fun invoke(): Boolean = decoder.isAvailable
}

/** What a camera can tell apart from plain motion, to choose what alerts from; nothing if it reports no such thing. */
@Inject
class GetDetectionKindsUseCase(private val onvif: OnvifRepository) {
    suspend operator fun invoke(binding: OnvifBinding, credentials: Credentials?): List<Detection> =
        onvif.detectionKinds(binding, credentials).let { reported -> Detection.named.filter { it in reported } }
}

/** Motion events as they happen, for alerts. */
@Inject
class ObserveMotionAlertsUseCase(private val monitor: MotionMonitor) {
    operator fun invoke(): Flow<MotionEvent> = monitor.alerts
}
