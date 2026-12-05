package io.github.tiper.vigil.domain.motion

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import io.github.tiper.vigil.domain.catching
import io.github.tiper.vigil.domain.model.Camera
import io.github.tiper.vigil.domain.model.CameraFeed
import io.github.tiper.vigil.domain.model.CameraId
import io.github.tiper.vigil.domain.model.Detection
import io.github.tiper.vigil.domain.model.LumaFrame
import io.github.tiper.vigil.domain.model.MotionEvent
import io.github.tiper.vigil.domain.model.MotionSettings
import io.github.tiper.vigil.domain.model.OnvifBinding
import io.github.tiper.vigil.domain.model.OnvifUnsupportedException
import io.github.tiper.vigil.domain.model.SoundSensitivity
import io.github.tiper.vigil.domain.model.StreamSource
import io.github.tiper.vigil.domain.model.alerting
import io.github.tiper.vigil.domain.model.canSpotMotion
import io.github.tiper.vigil.domain.model.forPreview
import io.github.tiper.vigil.domain.repository.CameraFeedRepository
import io.github.tiper.vigil.domain.repository.CameraRepository
import io.github.tiper.vigil.domain.repository.MotionEventRepository
import io.github.tiper.vigil.domain.repository.OnvifRepository
import io.github.tiper.vigil.domain.repository.SettingsRepository
import io.github.tiper.vigil.domain.service.KeyframeDecoder
import io.github.tiper.vigil.domain.service.MinuteOfDay
import io.github.tiper.vigil.domain.service.LumaDecoder
import io.github.tiper.vigil.domain.service.SoundDecoder
import io.github.tiper.vigil.video.VideoFrame
import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.ExperimentalTime
import kotlin.time.TimeMark
import kotlin.time.TimeSource
import kotlin.uuid.ExperimentalUuidApi
import kotlin.uuid.Uuid
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.SendChannel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.filterIsInstance
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.sample
import kotlinx.coroutines.launch
import kotlinx.coroutines.supervisorScope

/**
 * Watches every camera with motion detection on, and listens to every camera with sound alerts on,
 * while allowed to, and reports what it notices through [alerts] and the event log. Cameras added through ONVIF report their own
 * detections, which is lighter and smarter (people, vehicles, line crossings); the others are
 * watched for changing pixels, comparing JPEG frames or, for video, keyframes. Sound is measured
 * by [SoundDetector]. Feeds are shared, so cameras already on screen don't open a second connection.
 */
@Inject
@SingleIn(AppScope::class)
class MotionMonitor(
    private val cameras: CameraRepository,
    private val feeds: CameraFeedRepository,
    private val decoder: LumaDecoder,
    private val keyframes: KeyframeDecoder,
    private val events: MotionEventRepository,
    private val onvif: OnvifRepository,
    private val settings: SettingsRepository,
    private val clock: MinuteOfDay,
    private val clips: MotionClips,
    private val activity: MotionActivity,
    private val sound: SoundDecoder,
) {
    private val _alerts = MutableSharedFlow<MotionEvent>(extraBufferCapacity = 8)

    /** New motion events as they happen. */
    val alerts: SharedFlow<MotionEvent> = _alerts.asSharedFlow()

    private val _watching = MutableStateFlow(0)

    /** How many cameras are being watched or listened to. */
    val watching: StateFlow<Int> = _watching.asStateFlow()

    private var job: Job? = null

    /** Starts watching for as long as [allowed]; calling it again does nothing. */
    @OptIn(ExperimentalCoroutinesApi::class)
    fun start(scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default), allowed: Flow<Boolean> = flowOf(true)) {
        if (job != null) return
        job = scope.launch {
            catching { takeOverSharedAlerts() }
            // One camera failing leaves the others watched.
            supervisorScope {
                val watchers = HashMap<CameraId, Watcher>()
                combine(cameras.observeCameras(), settings.observeViewSettings(), allowed) { list, here, allowed ->
                    if (allowed) list.map(here::alerting).filter { it.spotsMotion || it.listens } else emptyList()
                }
                    .distinctUntilChanged()
                    .collect { watched ->
                        // Only cameras that changed start over: the others would lose their connection and cooldown.
                        val wanted = watched.associateBy { it.id }
                        watchers.values.removeAll { watcher ->
                            (wanted[watcher.camera.id] != watcher.camera).also { changed -> if (changed) watcher.job.cancel() }
                        }
                        wanted.forEach { (id, camera) ->
                            if (id !in watchers) watchers[id] = Watcher(camera, launch { watch(camera) })
                        }
                        _watching.value = watchers.size
                    }
            }
        }
    }

    private class Watcher(val camera: Camera, val job: Job)

    /**
     * Keeps what alerted here before alerts became each device's own: the settings cameras used to
     * share become this device's, once. Paired devices' changes to them reach nobody after that.
     */
    private suspend fun takeOverSharedAlerts() {
        if (settings.observeViewSettings().first().alertsTakenOver) return
        val shared = cameras.observeCameras().first().filter { it.motion != MotionSettings() }.associate { it.id to it.motion }
        settings.updateViewSettings { it.copy(ownAlerts = shared + it.ownAlerts, alertsTakenOver = true) }
    }

    private suspend fun watch(camera: Camera) = coroutineScope {
        val wanted = Channel<String>(Channel.CONFLATED)
        val keeping = if (camera.motion.clips && clips.canKeep(camera)) launch { clips.keep(camera, wanted) } else null
        val listening = camera.motion.sound?.takeIf { camera.listens }?.let { launch { hear(camera, it, wanted) } }
        if (camera.spotsMotion) detect(camera, wanted)
        listening?.join()
        keeping?.cancel()
    }

    /**
     * Alerts on what the camera hears: told by the camera itself where it says so, as a phone being
     * a camera does, which keeps no stream open all night; otherwise listened to here.
     */
    private suspend fun hear(camera: Camera, sensitivity: SoundSensitivity, clip: SendChannel<String>): Unit = coroutineScope {
        val binding = camera.onvif ?: return@coroutineScope listen(camera, sensitivity, clip)
        val told = suspend { Detection.Sound in onvif.detectionKinds(binding, camera.credentials) }
        if (!told()) {
            // Listened to meanwhile. A camera that was off when asked can't say, so it's asked again,
            // less and less often: one that answers it doesn't hear for itself costs little to ask.
            val listening = launch { listen(camera, sensitivity, clip) }
            var wait = SOUND_ASKED_AGAIN
            do {
                delay(wait)
                wait = (wait * 2).coerceAtMost(SOUND_ASKED_AT_MOST)
            } while (!told())
            listening.cancel()
        }
        // Already told, along with what it sees.
        if (camera.spotsMotion && camera.motion.wants(Detection.Sound)) return@coroutineScope
        val sounds = camera.copy(motion = camera.motion.copy(alertFor = setOf(Detection.Sound)))
        if (!watchDetections(sounds, binding, Cooldown(), clip)) listen(camera, sensitivity, clip)
    }

    /**
     * Listens to the camera's sound, which only comes while its stream is open: keeping it open is
     * also what gives an event its picture, the latest keyframe, decoded only when something is heard.
     */
    private suspend fun listen(camera: Camera, sensitivity: SoundSensitivity, clip: SendChannel<String>) = coroutineScope {
        val feed = camera.forPreview()
        val keyframe = MutableStateFlow<VideoFrame?>(null)
        launch {
            feeds.encodedFrames(feed).filterIsInstance<CameraFeed.Video>().collect { if (it.frame.isKeyframe) keyframe.value = it.frame }
        }
        val detector = SoundDetector(sensitivity)
        val cooldown = Cooldown()
        sound.open().use { decoding ->
            feeds.audio(feed).collect { chunk ->
                val pcm = decoding.decode(chunk) ?: return@collect
                val started = detector.update(pcm.data, pcm.format.sampleRate, pcm.format.channels)
                if (detector.isHearing) activity.report(camera.id)
                if (started && cooldown.allows(Detection.Sound)) report(camera, picture(camera, keyframe.value), Detection.Sound, clip)
            }
        }
    }

    /** What the camera sees now: its own snapshot where it offers one, which costs no decoding. */
    private suspend fun picture(camera: Camera, keyframe: VideoFrame?): ByteArray? {
        camera.onvif?.let { binding -> catching { return onvif.snapshot(binding, camera.credentials) } }
        return keyframe?.let { keyframes.jpeg(it) }
    }

    private suspend fun detect(camera: Camera, clip: SendChannel<String>): Unit = coroutineScope {
        val binding = camera.onvif
        if (binding != null) {
            // A camera whose own detections leave motion out, as a phone being a camera that only
            // hears, still has its picture watched, unless only what it names is wanted.
            if (camera.motion.alertFor.isEmpty() && camera.watchesPixels) {
                val kinds = catching { onvif.detectionKinds(binding, camera.credentials) }.getOrNull().orEmpty()
                if (kinds.isNotEmpty() && Detection.Motion !in kinds) launch { keepWatchingPixels(camera, Cooldown(), clip) }
            }
            if (watchDetections(camera, binding, Cooldown(), clip)) return@coroutineScope
        }
        if (camera.watchesPixels) keepWatchingPixels(camera, Cooldown(), clip)
    }

    private suspend fun keepWatchingPixels(camera: Camera, cooldown: Cooldown, clip: SendChannel<String>) {
        while (true) {
            catching { return watchPixels(camera, cooldown, clip) }
            // A full disk, say: it mustn't take the other cameras down with it.
            delay(MAX_BACKOFF)
        }
    }

    /**
     * Listens to the camera's own detections, resubscribing when the connection drops.
     *
     * @return `false` straight away if the camera reports none; otherwise only ends when cancelled.
     */
    private suspend fun watchDetections(camera: Camera, binding: OnvifBinding, cooldown: Cooldown, clip: SendChannel<String>): Boolean {
        var backoff = MIN_BACKOFF
        while (true) {
            catching {
                onvif.detections(binding, camera.credentials, camera.motion.sound).collect { detection ->
                    backoff = MIN_BACKOFF
                    val wanted = camera.motion.wants(detection)
                    if (wanted) activity.report(camera.id)
                    if (wanted && cooldown.allows(detection)) report(camera, onvif.snapshot(binding, camera.credentials), detection, clip)
                }
            }.onFailure {
                // Otherwise unreachable, or the subscription expired: try again shortly.
                if (it is OnvifUnsupportedException) return false
            }
            delay(backoff)
            backoff = (backoff * 2).coerceAtMost(MAX_BACKOFF)
        }
    }

    /** Works on the grid's lighter stream where there is one, which is also likelier to be connected already. */
    @OptIn(FlowPreview::class)
    private suspend fun watchPixels(camera: Camera, cooldown: Cooldown, clip: SendChannel<String>) {
        val feed = camera.forPreview()
        val isVideo = feed.source is StreamSource.Rtsp
        // Keyframes are clean and seconds apart: waiting for a second one could miss someone walking past.
        val detector = MotionDetector(camera.motion.sensitivity, framesInARow = if (isVideo) 1 else 2, ignored = camera.motion.ignored)
        val pictures = if (isVideo) {
            feeds.encodedFrames(feed)
                .filterIsInstance<CameraFeed.Video>()
                .map { it.frame }
                .filter { it.isKeyframe }
                .sample(KEYFRAME_INTERVAL)
                .map { keyframe ->
                    val decoded = keyframes.decode(keyframe)
                    Still({ decoded?.luma ?: jpeg()?.let(decoder::decode) }, { decoded?.jpeg() })
                }
        } else {
            feeds.frames(feed)
                .filterIsInstance<CameraFeed.Frame>()
                .sample(ANALYSIS_INTERVAL)
                .map { frame -> Still({ decoder.decode(frame.jpeg) }, { frame.jpeg }) }
        }
        pictures.collect { still ->
            val luma = still.luma() ?: return@collect
            val started = detector.update(luma)
            if (detector.isMoving) activity.report(camera.id)
            if (started && cooldown.allows(Detection.Motion)) report(camera, still.jpeg(), Detection.Motion, clip)
        }
    }

    /**
     * One picture to compare, and the JPEG for when it shows motion, which is rarely worth making.
     * The JPEG is made once at most, whether for the event or to read the brightness from.
     */
    private class Still(private val readLuma: suspend Still.() -> LumaFrame?, private val readJpeg: suspend () -> ByteArray?) {
        private var jpeg: ByteArray? = null
        private var made = false

        suspend fun luma(): LumaFrame? = readLuma()

        suspend fun jpeg(): ByteArray? {
            if (!made) {
                jpeg = readJpeg()
                made = true
            }
            return jpeg
        }
    }

    @OptIn(ExperimentalTime::class, ExperimentalUuidApi::class)
    private suspend fun report(camera: Camera, jpeg: ByteArray?, detection: Detection, clip: SendChannel<String>) {
        val event = MotionEvent(Uuid.random().toString(), camera.id, camera.name, Clock.System.now(), jpeg, camera.orientation, detection = detection)
        events.add(event)
        clip.trySend(event.id)
        val quiet = settings.observeViewSettings().first().quietHours
        if (quiet == null || clock.now() !in quiet) _alerts.emit(event)
    }

    /** One alert per [COOLDOWN], however long the motion lasts, unless it turns out to be something likelier to matter. */
    private class Cooldown {
        private var last: TimeMark? = null
        private var lastDetection = Detection.Motion

        fun allows(detection: Detection): Boolean {
            if (last?.let { it.elapsedNow() < COOLDOWN } == true && detection >= lastDetection) return false
            last = TimeSource.Monotonic.markNow()
            lastDetection = detection
            return true
        }
    }

    private val Camera.spotsMotion: Boolean
        get() = motion.enabled && canSpotMotion(keyframes.isAvailable)

    /** Only RTSP streams carry sound. */
    private val Camera.listens: Boolean
        get() = motion.sound != null && source is StreamSource.Rtsp && sound.isAvailable

    private val Camera.watchesPixels: Boolean
        get() = canSpotMotion(hasEvents = false, isVideo = source is StreamSource.Rtsp, decodesVideo = keyframes.isAvailable)

    companion object {
        /** Analyse at most twice a second per camera; motion doesn't need more. */
        val ANALYSIS_INTERVAL: Duration = 500.milliseconds

        /** Decoding a keyframe costs far more than reading a JPEG, and they rarely come faster anyway. */
        val KEYFRAME_INTERVAL: Duration = 2.seconds

        /** One alert per camera per half minute, however long the motion lasts. */
        val COOLDOWN: Duration = 30.seconds

        val MIN_BACKOFF: Duration = 5.seconds
        val MAX_BACKOFF: Duration = 5.minutes

        /** How soon a camera is first asked again whether it says what it hears, then twice as long each time. */
        val SOUND_ASKED_AGAIN: Duration = 30.seconds

        /** How long it goes at most without being asked. */
        val SOUND_ASKED_AT_MOST: Duration = 30.minutes
    }
}
