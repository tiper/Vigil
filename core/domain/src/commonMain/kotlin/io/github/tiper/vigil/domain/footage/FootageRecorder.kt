package io.github.tiper.vigil.domain.footage

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import io.github.tiper.vigil.domain.catching
import io.github.tiper.vigil.domain.diagnostics.Diagnostics
import io.github.tiper.vigil.domain.model.AudioChunk
import io.github.tiper.vigil.domain.model.Camera
import io.github.tiper.vigil.domain.model.CameraFeed
import io.github.tiper.vigil.domain.model.CameraId
import io.github.tiper.vigil.domain.model.FootageItem
import io.github.tiper.vigil.domain.model.RecordingMode
import io.github.tiper.vigil.domain.model.alerting
import io.github.tiper.vigil.domain.model.expired
import io.github.tiper.vigil.domain.model.stream
import io.github.tiper.vigil.domain.motion.Backlog
import io.github.tiper.vigil.domain.motion.MotionActivity
import io.github.tiper.vigil.domain.motion.footprint
import io.github.tiper.vigil.domain.repository.CameraFeedRepository
import io.github.tiper.vigil.domain.repository.CameraRepository
import io.github.tiper.vigil.domain.repository.FootageRepository
import io.github.tiper.vigil.domain.repository.FootageWriter
import io.github.tiper.vigil.domain.repository.SettingsRepository
import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.ExperimentalTime
import kotlin.time.Instant
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.launch
import kotlinx.coroutines.supervisorScope
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * Records every camera set to record by itself, while allowed to: all the time, or from a little
 * before motion until a little after it. Footage is kept in segments a couple of minutes long, so
 * that the oldest can go a little at a time, and what a crash costs is short. It takes the
 * camera's full picture, as encoded, with its sound.
 */
@OptIn(ExperimentalTime::class)
@Inject
@SingleIn(AppScope::class)
class FootageRecorder(
    private val cameras: CameraRepository,
    private val feeds: CameraFeedRepository,
    private val footage: FootageRepository,
    private val activity: MotionActivity,
    private val settings: SettingsRepository,
) {
    /** The time, which tests set. */
    internal var now: () -> Instant = { Clock.System.now() }

    private val _recording = MutableStateFlow(0)

    /** How many cameras are set to record, while allowed to. */
    val recording: StateFlow<Int> = _recording.asStateFlow()

    private var job: Job? = null
    private val pruning = Mutex()
    private var undeletedNoted = false

    /** Starts recording for as long as [allowed]; calling it again does nothing. */
    fun start(scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default), allowed: Flow<Boolean> = flowOf(true)) {
        if (job != null || !footage.isSupported) return
        job = scope.launch {
            // The limits may have been lowered, or days have passed, since anything was last recorded.
            launch { catching { prune() } }
            // One camera failing leaves the others recording.
            supervisorScope {
                val recorders = HashMap<CameraId, Recorder>()
                combine(cameras.observeCameras(), settings.observeViewSettings(), allowed) { list, here, allowed ->
                    if (!allowed) return@combine emptyList()
                    list.map(here::alerting).mapNotNull { camera ->
                        when (here.recording[camera.id]) {
                            RecordingMode.Always -> Plan(camera, onMotion = false)
                            // Nothing looks for motion on a camera with detection off.
                            RecordingMode.Motion -> if (camera.motion.enabled) Plan(camera, onMotion = true) else null
                            else -> null
                        }
                    }
                }
                    .distinctUntilChanged { old, new -> old.map { it.key } == new.map { it.key } }
                    .collect { plans ->
                        // Only cameras that changed start over: the others would lose a piece of footage.
                        val wanted = plans.associateBy { it.camera.id }
                        recorders.values.removeAll { recorder ->
                            (wanted[recorder.plan.camera.id]?.key != recorder.plan.key).also { changed -> if (changed) recorder.job.cancel() }
                        }
                        wanted.forEach { (id, plan) ->
                            if (id !in recorders) recorders[id] = Recorder(plan, launch { record(plan) })
                        }
                        _recording.value = recorders.size
                    }
            }
        }
    }

    private class Plan(val camera: Camera, val onMotion: Boolean) {
        /** What recording depends on: renaming a camera must not interrupt it. */
        val key = Triple(camera.id, camera.stream, onMotion)
    }

    private class Recorder(val plan: Plan, val job: Job)

    private suspend fun record(plan: Plan) {
        while (true) {
            catching { return follow(plan) }
            // A full disk, say: it mustn't take the other cameras down with it.
            delay(RETRY)
        }
    }

    private suspend fun follow(plan: Plan) = coroutineScope {
        val camera = plan.camera
        val lastMotion = MutableStateFlow<Instant?>(null)
        val listening = if (plan.onMotion) launch { activity.of(camera.id).collect { lastMotion.value = now() } } else null
        val tape = Tape(camera.id)
        try {
            merge(feeds.encodedFrames(camera), feeds.audio(camera)).collect { piece ->
                val time = now()
                val wanted = !plan.onMotion || lastMotion.value?.let { time - it < POST_ROLL } == true
                tape.take(piece, time, wanted)
            }
        } finally {
            listening?.cancel()
            // Cancellation is the normal way to stop, so finish the file regardless.
            withContext(NonCancellable) { catching { tape.stop() } }
        }
    }

    /** One camera's footage as it's recorded: the last few seconds held back while it isn't, then segment after segment. */
    private inner class Tape(private val cameraId: CameraId) {
        private val held = Backlog(Held::startsCleanly, Held::footprint)
        private var writer: FootageWriter? = null
        private var start = Instant.DISTANT_PAST
        private var lastVideo = Long.MIN_VALUE
        private var waitingForKeyframe = false

        suspend fun take(piece: Any, time: Instant, wanted: Boolean) {
            when (piece) {
                is CameraFeed.Video -> {
                    // A new connection starts its clock again, and its first frames may lead up to nothing.
                    if (piece.frame.timestamp < lastVideo) waitingForKeyframe = true
                    lastVideo = piece.frame.timestamp
                    if (waitingForKeyframe && !piece.frame.isKeyframe) return
                    waitingForKeyframe = false
                }
                is CameraFeed.Frame, is AudioChunk -> Unit
                else -> return
            }
            val entry = Held(time, piece)
            if (!wanted) {
                stop()
                hold(entry)
                return
            }
            val open = writer
            val age = time - start
            // A camera that stops sending keyframes is cut off too: nothing it sends after can play.
            val ending = open != null && age >= SEGMENT && (entry.startsCleanly || age >= SEGMENT + KEYFRAME_GAP)
            if (open != null && !ending) {
                open.add(entry.item(start))
                return
            }
            hold(entry)
            val first = held.pieces.firstOrNull()
            if (first == null) {
                // Nothing the next segment could begin with: it waits for a keyframe.
                if (ending) stop()
                return
            }
            val previous = if (makeRoom()) {
                open
            } else {
                checkNotNull(open) { "No room to record" }
                // The segment ending may be what has to go, as the oldest left: it's finished first, though playing that
                // has caught up with it may then stop where it ends.
                stop()
                check(makeRoom()) { "No room to record" }
                null
            }
            start = first.time
            val opened = footage.record(cameraId, start)
            writer = opened
            try {
                held.pieces.forEach { opened.add(it.item(start)) }
                held.clear()
            } finally {
                // Only once the next segment has begun: playing that has caught up with this one would find nothing after it and stop.
                previous?.let { finish(it) }
            }
        }

        suspend fun stop() {
            val open = writer ?: return
            writer = null
            finish(open)
        }

        private suspend fun finish(segment: FootageWriter) {
            segment.close()
            prune()
        }

        /** Keeps the last [PRE_ROLL] or a little more, or what [Backlog] has room for, always from where playing can start. */
        private fun hold(entry: Held) {
            // Without another keyframe it would only grow: keep from a recent one, or start again from the next.
            val recent = entry.time - KEYFRAME_GAP
            if (held.pieces.firstOrNull()?.let { it.time < recent } == true) {
                val keep = held.pieces.indexOfFirst { it.startsCleanly && it.time >= recent }
                held.dropFirst(if (keep < 0) held.pieces.size else keep)
            }
            held.add(entry)
            if (!entry.startsCleanly) return
            val from = entry.time - PRE_ROLL
            held.dropFirst(held.pieces.indexOfLast { it.startsCleanly && it.time <= from })
        }
    }

    private class Held(val time: Instant, val piece: Any) {
        val startsCleanly: Boolean get() = (piece as? CameraFeed.Video)?.frame?.isKeyframe ?: (piece is CameraFeed.Frame)

        val footprint: Long
            get() = when (piece) {
                is CameraFeed.Video -> piece.frame.footprint
                is CameraFeed.Frame -> Backlog.PIECE_BYTES + piece.jpeg.size
                else -> Backlog.PIECE_BYTES + (piece as AudioChunk).data.size
            }

        fun item(start: Instant): FootageItem = when (piece) {
            is CameraFeed.Video -> FootageItem.Video(time - start, piece.frame)
            is CameraFeed.Frame -> FootageItem.Picture(time - start, piece.jpeg)
            else -> FootageItem.Sound(time - start, piece as AudioChunk)
        }
    }

    /** Whether there's room to record, once what the limits allow has gone. Recording mustn't fill the device up. */
    private suspend fun makeRoom(): Boolean {
        if (footage.freeSpace() >= MIN_FREE_BYTES) return true
        prune()
        return footage.freeSpace() >= MIN_FREE_BYTES
    }

    private suspend fun prune() = pruning.withLock {
        val retention = settings.observeViewSettings().first().retention
        var segments = footage.observeSegments().first()
        while (true) {
            val shortBy = (MIN_FREE_BYTES - footage.freeSpace()).coerceAtLeast(0)
            val expired = retention.expired(segments, now(), shortBy).ifEmpty { return@withLock }
            catching { footage.delete(expired) }.onFailure(::noteUndeleted)
            if (footage.observeSegments().first().none(expired::contains)) return@withLock
            // What can't be deleted, or is still open as its camera went offline, doesn't stop recording. It's left out of the limit, but on a nearly full disk the next oldest goes instead.
            segments -= expired.toSet()
        }
    }

    /** Only the first: what can't be deleted is tried again after every segment, and would fill the log. */
    private fun noteUndeleted(error: Throwable) {
        if (undeletedNoted) return
        undeletedNoted = true
        Diagnostics.problem(error, "footage")
    }

    internal companion object {
        val SEGMENT: Duration = 2.minutes
        val PRE_ROLL: Duration = 5.seconds
        val POST_ROLL: Duration = 15.seconds
        val RETRY: Duration = 1.minutes

        /** Longer than any real camera goes between keyframes. */
        val KEYFRAME_GAP: Duration = 1.minutes

        /** Left free on the device whatever the limits say: Vigil shouldn't be what fills it up. */
        const val MIN_FREE_BYTES = 500_000_000L
    }
}
