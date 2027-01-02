package io.github.tiper.vigil.data.repository

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import io.github.tiper.vigil.data.media.Jpeg
import io.github.tiper.vigil.data.network.NetworkChanges
import io.github.tiper.vigil.data.network.connectFailure
import io.github.tiper.vigil.data.network.deviceAddresses
import io.github.tiper.vigil.data.network.otherNetwork
import io.github.tiper.vigil.data.platform.IoDispatcher
import io.github.tiper.vigil.data.remote.CameraHttpDataSource
import io.github.tiper.vigil.data.remote.CameraHttpException
import io.github.tiper.vigil.data.remote.CameraReplyTooLargeException
import io.github.tiper.vigil.data.remote.refusedCertificate
import io.github.tiper.vigil.data.rtsp.rtspConnector
import io.github.tiper.vigil.data.rtsp.rtspPlaybackUrl
import io.github.tiper.vigil.data.rtsp.rtspClient
import io.github.tiper.vigil.domain.diagnostics.Diagnostics
import io.github.tiper.vigil.domain.diagnostics.FeedEvent
import io.github.tiper.vigil.domain.diagnostics.FeedJournal
import io.github.tiper.vigil.domain.diagnostics.feedLabel
import io.github.tiper.vigil.domain.model.AudioChunk
import io.github.tiper.vigil.domain.model.Camera
import io.github.tiper.vigil.domain.model.CameraFeed
import io.github.tiper.vigil.domain.model.CameraStream
import io.github.tiper.vigil.domain.model.FeedFailure
import io.github.tiper.vigil.domain.model.StreamSource
import io.github.tiper.vigil.domain.model.StreamStats
import io.github.tiper.vigil.domain.model.isSignInRefused
import io.github.tiper.vigil.domain.model.stream
import io.github.tiper.vigil.domain.repository.CameraFeedRepository
import io.github.tiper.vigil.rtsp.AudioFrame
import io.github.tiper.vigil.rtsp.MediaTracks
import io.github.tiper.vigil.rtsp.RtspConnector
import io.github.tiper.vigil.rtsp.RtspException
import io.github.tiper.vigil.rtsp.RtspLog
import io.github.tiper.vigil.rtsp.VideoMedia
import io.github.tiper.vigil.video.VideoCodec
import io.github.tiper.vigil.video.pictureSize
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeMark
import kotlin.time.TimeSource
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.buffer
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.getAndUpdate
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.onCompletion
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.shareIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.flow.updateAndGet
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

@Inject
@SingleIn(AppScope::class)
@ContributesBinding(AppScope::class)
internal class DefaultCameraFeedRepository(
    private val http: CameraHttpDataSource,
    private val rtspConnector: RtspConnector?,
    @param:IoDispatcher private val ioDispatcher: CoroutineDispatcher,
    private val networkChanges: NetworkChanges,
    /** How long a connection played, and how long a refusal holds: a test's own clock, in tests. */
    private val clock: TimeSource = TimeSource.Monotonic,
) : CameraFeedRepository {

    init {
        RtspLog.sink = { Diagnostics.note("rtsp", it) }
    }

    private val scope = CoroutineScope(SupervisorJob() + ioDispatcher)
    private val shared = MutableStateFlow<Map<CameraStream, Sharing>>(emptyMap())

    /** The streams shared now, for tests. */
    internal val sharedStreams: Set<CameraStream> get() = shared.value.keys

    /** Streams whose camera turned the sign-in away: how, and until when it isn't asked again. */
    private val refused = MutableStateFlow<Map<CameraStream, Refusal>>(emptyMap())
    private val stats = MutableStateFlow<Map<CameraStream, StreamStats>>(emptyMap())

    private val retries = MutableSharedFlow<CameraStream>(extraBufferCapacity = 1, onBufferOverflow = BufferOverflow.DROP_OLDEST)

    /** This device moving to another network, once the burst of callbacks that says so has settled. */
    @OptIn(FlowPreview::class)
    private val networkMoves: SharedFlow<Unit> = networkChanges.changes()
        .debounce(NETWORK_SETTLE)
        .onEach { FeedJournal.shared.record(FeedEvent.NetworkMoved) }
        // Kept a while past the last watcher, so connections taking turns don't register again each time.
        .shareIn(scope, SharingStarted.WhileSubscribed(stopTimeoutMillis = 5_000))

    /** Sound from every connection; nobody listening drops it. A late chunk is worth less than a lost one. */
    private val sound = MutableSharedFlow<Pair<CameraStream, AudioChunk>>(extraBufferCapacity = 64, onBufferOverflow = BufferOverflow.DROP_OLDEST)

    /**
     * One connection per camera however many screens (and the motion monitor) watch it. It stays
     * open briefly after the last collector leaves, so moving between screens or briefly leaving
     * the app doesn't reconnect, and new collectors get a picture straight away: the latest JPEG,
     * or the H.264 frames since the latest keyframe.
     */
    override fun frames(camera: Camera): Flow<CameraFeed> {
        val source = camera.source
        if (source is StreamSource.Rtsp && rtspConnector == null) {
            return flowOf(CameraFeed.PlatformPlayback(rtspPlaybackUrl(source.url, camera.credentials), camera.certificate))
        }
        return sharedFeed(camera)
    }

    override fun encodedFrames(camera: Camera): Flow<CameraFeed> =
        if (camera.source is StreamSource.Rtsp && rtspConnector == null) emptyFlow() else sharedFeed(camera)

    private fun sharedFeed(camera: Camera): Flow<CameraFeed> {
        val source = camera.source
        val stream = camera.stream
        // Counted in before it subscribes, so sharing that stops meanwhile isn't let go under it.
        val feed = flow {
            val sharing = shared.updateAndGet { feeds ->
                val current = feeds[stream]
                // Built only once it's in: a retried update leaves nothing behind.
                feeds + (stream to Sharing(current?.feed ?: lazy { share(stream) }, (current?.collectors ?: 0) + 1))
            }.getValue(stream)
            try {
                emitAll(sharing.feed.value)
            } finally {
                shared.update { feeds -> feeds + (stream to feeds.getValue(stream).let { it.copy(collectors = it.collectors - 1) }) }
            }
        }
        // Each collector drops frames it's too slow for, without holding up the others. A JPEG
        // stands alone, so only the newest one matters, with room for the replay: a stalled
        // picture and the word that it stalled, which a late collector must get both of.
        return if (source is StreamSource.Rtsp) {
            feed.withVideoBacklog(capacity = VIDEO_REPLAY + 30)
        } else {
            feed.buffer(PICTURE_REPLAY, BufferOverflow.DROP_OLDEST)
        }
    }

    /**
     * [stream]'s connection, shared until it stops with nobody counted in: then it's let go,
     * credentials and all. A collector that's counted in and gone again before sharing sees it
     * leaves it waiting, idle, for the next one.
     */
    private fun share(stream: CameraStream): SharedFlow<CameraFeed> {
        val replay = if (stream.source is StreamSource.Rtsp) VIDEO_REPLAY else PICTURE_REPLAY
        return connect(stream).shareSinceKeyframe(scope, replay) { release(stream) }
    }

    /**
     * Lets [stream]'s sharing go if nobody is counted in on it, in one step, so a collector counted
     * in meanwhile keeps it. Says whether it went.
     */
    internal fun release(stream: CameraStream): Boolean =
        shared.getAndUpdate { if (it[stream]?.collectors == 0) it - stream else it }[stream]?.collectors == 0

    override fun retry(camera: Camera) {
        retries.tryEmit(camera.stream)
    }

    override fun stats(camera: Camera): Flow<StreamStats?> = camera.stream.let { stream -> stats.map { it[stream] }.distinctUntilChanged() }

    override fun audio(camera: Camera): Flow<AudioChunk> = camera.stream.let { stream -> sound.filter { it.first == stream }.map { it.second } }

    /**
     * A channel, as a stream that fails while a frame is on its way cancels that frame, and a plain
     * flow can't emit again after that, not even the failure.
     */
    private fun connect(stream: CameraStream): Flow<CameraFeed> = channelFlow {
        send(CameraFeed.Connecting)
        val label = "${stream.source::class.simpleName} ${stream.source.codec}"
        val reconnection = Reconnection(INITIAL_BACKOFF, MAX_BACKOFF)
        // One client for every attempt, so a reconnect signs in at once the way the camera last accepted.
        // It gives the video, and the sound for whoever listens: the viewer's sound button needs no new connection.
        val rtsp by lazy { rtspClient((stream.source as StreamSource.Rtsp).url, stream.credentials, checkNotNull(rtspConnector), certificate = stream.certificate) }
        val watch = FeedWatch(feedLabel(stream.source.url), cadence = (stream.source as? StreamSource.Snapshot)?.refreshInterval ?: Duration.ZERO)
        coroutineContext.job.invokeOnCompletion { watch.closed() }
        while (true) {
            // Watching again doesn't make the camera forgive the last refused sign-in.
            refused.value[stream]?.takeIf { it.until.hasNotPassedNow() }?.let { (failure, until) ->
                send(CameraFeed.Failed(failure))
                withTimeoutOrNull(-until.elapsedNow()) { retries.first { it == stream } }
                refused.update { it - stream }
                send(CameraFeed.Connecting)
            }
            val meter = StreamMeter(stream.source.codec)
            // When the first picture came: the time it took to connect says nothing of how long it lasted.
            var playing: TimeMark? = null
            var failure = FeedFailure.Dropped
            var certificate: String? = null
            var network: String? = null
            val pictures = PictureWatch(stream.source, clock)
            var error: Exception? = null
            watch.connecting()
            val emitMeasured: suspend (CameraFeed) -> Unit = { item ->
                val since = playing ?: clock.markNow().also { playing = it }
                // A camera that sends a frame and drops isn't back yet.
                if (since.elapsedNow() >= STEADY) reconnection.lasted()
                watch.picture()
                meter.measure(item)?.let { measured -> stats.update { it + (stream to measured) } }
                pictures.came()
                send(item)
            }
            var moved = false
            try {
                coroutineScope {
                    launch { pictures.watch { send(CameraFeed.Stalled) } }
                    // A connection on its way, or one that went quiet, may be on the network this
                    // device just left: it starts again on the new one. One still bringing pictures is fine.
                    launch { networkMoves.collect { if (!pictures.moving) throw NetworkMoved() } }
                    when (val source = stream.source) {
                        is StreamSource.Mjpeg -> http.mjpegFrames(source.url, stream.credentials, stream.certificate).collect { emitMeasured(CameraFeed.Frame(it)) }
                        is StreamSource.Snapshot -> pollSnapshots(source, stream, emitMeasured)
                        is StreamSource.Rtsp -> rtsp.media().collect { media ->
                            when (media) {
                                is VideoMedia -> emitMeasured(CameraFeed.Video(media.frame))
                                is AudioFrame -> sound.emit(stream to AudioChunk(media.format, media.data))
                                is MediaTracks -> Unit
                            }
                        }
                    }
                    // The camera ended the stream: nothing left to watch.
                    coroutineContext.cancelChildren()
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: NetworkMoved) {
                moved = true
                error = e
                Diagnostics.note("stream", "$label: this device moved to another network, connecting again")
            } catch (e: Exception) {
                error = e
                failure = e.toFeedFailure(stream)
                certificate = (e as? RtspException)?.certificate ?: e.refusedCertificate()
                network = failure.otherNetwork(stream.source.url)
                Diagnostics.note(
                    "stream",
                    "$label: $failure, ${e::class.simpleName}: ${e.message}" +
                        (e.cause?.let { " (cause ${it::class.simpleName}: ${it.message})" } ?: "") +
                        (network?.let { "; the camera is on $it, this device on ${deviceAddresses()}" } ?: ""),
                )
                // Every other failure is the camera's or the network's; this one may be Vigil's.
                if (failure == FeedFailure.Unsupported) Diagnostics.problem(e, "stream")
            }
            watch.failed(failure, error)
            stats.update { it - stream }
            // Only a picture that was up needs saying it's gone; a connection on its way just starts again.
            if (!moved || playing != null) send(CameraFeed.Failed(failure, certificate, network))
            if (moved) {
                // It's on another network: worth trying there at once.
                reconnection.startOver()
                send(CameraFeed.Connecting)
                continue
            }
            // Stream ended or failed: reconnect with backoff, or sooner if asked to.
            // Each refused sign-in counts towards locking the camera's account.
            val wait = if (failure.isSignInRefused) WRONG_PASSWORD_BACKOFF else reconnection.next()
            if (failure.isSignInRefused) {
                refused.update { it + (stream to Refusal(failure, clock.markNow() + wait)) }
                // However long it played before, what fails after this wait isn't tried again at once.
                reconnection.startOver()
            }
            // A new network is worth trying at once, unless trying again could lock the account.
            val wakes = retries.filter { it == stream }.map { Wake.Asked }
                .let { if (failure.isSignInRefused) it else merge(it, networkMoves.map { Wake.Moved }) }
            val woken = withTimeoutOrNull(wait) { wakes.first() }
            if (woken == Wake.Moved) Diagnostics.note("stream", "$label: this device moved to another network, trying again now")
            refused.update { it - stream }
            if (woken != null) reconnection.startOver()
            send(CameraFeed.Connecting)
        }
    }
        .buffer(Channel.RENDEZVOUS)
        .onCompletion { stats.update { it - stream } }
        .flowOn(ioDispatcher)

    /** Counts [item], reading the picture size from the first frame that has it. */
    private fun StreamMeter.measure(item: CameraFeed): StreamStats? = when (item) {
        is CameraFeed.Frame -> {
            if (width == null) Jpeg.dimensions(item.jpeg)?.let { (w, h) -> setResolution(w, h) }
            add(item.jpeg.size)
        }
        is CameraFeed.Video -> {
            val frame = item.frame
            if (frame.codec == VideoCodec.H265) codec = "H.265"
            if (width == null && frame.isKeyframe) {
                frame.sps
                    ?.let { runCatching { pictureSize(frame.codec, it) }.getOrNull() }
                    ?.let { (width, height) -> setResolution(width, height) }
            }
            add(frame.nals.sumOf { it.size })
        }
        else -> null
    }

    private val StreamSource.codec: String
        get() = when (this) {
            is StreamSource.Mjpeg -> "MJPEG"
            is StreamSource.Snapshot -> "JPEG"
            is StreamSource.Rtsp -> "H.264"
        }

    private fun Exception.toFeedFailure(stream: CameraStream): FeedFailure = when (this) {
        is RtspException -> when (reason) {
            RtspException.Reason.Unreachable -> FeedFailure.Unreachable
            RtspException.Reason.Refused -> FeedFailure.Refused
            RtspException.Reason.UnknownHost -> FeedFailure.UnknownHost
            RtspException.Reason.Unauthorized -> FeedFailure.WrongPassword
            RtspException.Reason.Forbidden -> FeedFailure.NotAllowed
            RtspException.Reason.Busy -> FeedFailure.Busy
            RtspException.Reason.NotFound -> FeedFailure.NotFound
            RtspException.Reason.Unsupported -> FeedFailure.Unsupported
            RtspException.Reason.Dropped -> FeedFailure.Dropped
            RtspException.Reason.Untrusted -> stream.untrusted()
        }
        is CameraHttpException -> when (status) {
            401 -> FeedFailure.WrongPassword
            403 -> FeedFailure.NotAllowed
            404 -> FeedFailure.NotFound
            503 -> FeedFailure.Busy
            else -> FeedFailure.Dropped
        }
        is CameraReplyTooLargeException -> FeedFailure.Dropped
        // An address the client won't take.
        is IllegalArgumentException -> FeedFailure.Unsupported
        is PictureWatch.Stalled -> FeedFailure.Dropped
        // Each platform's own connection errors: refused, timed out, no route, or a certificate turned
        // down over HTTPS, which can be trusted where the platform says what the camera showed.
        else -> if (refusedCertificate() != null) stream.untrusted() else connectFailure() ?: FeedFailure.Unreachable
    }

    /** The camera's certificate was turned down: one to trust, or not the one trusted for it. */
    private fun CameraStream.untrusted(): FeedFailure = if (certificate == null) FeedFailure.NewCertificate else FeedFailure.ChangedCertificate

    private suspend fun pollSnapshots(source: StreamSource.Snapshot, stream: CameraStream, emit: suspend (CameraFeed) -> Unit): Nothing {
        while (true) {
            emit(CameraFeed.Frame(http.snapshot(source.url, stream.credentials, stream.certificate)))
            delay(source.refreshInterval)
        }
    }

    /** A stream's shared connection, made when first collected, and how many collect it. */
    private data class Sharing(val feed: Lazy<SharedFlow<CameraFeed>>, val collectors: Int)

    /** What ends the wait before trying again early. */
    private enum class Wake { Asked, Moved }

    private data class Refusal(val failure: FeedFailure, val until: TimeMark)

    /** Ends a connection that this device's move to another network may have left behind. */
    internal class NetworkMoved : Exception("This device moved to another network")

    internal companion object {
        /** A picture, and that it has stalled, if it has. */
        const val PICTURE_REPLAY = 2
        private val INITIAL_BACKOFF: Duration = 1.seconds
        /** How long a connection has to last before a drop counts as a new problem. */
        private val STEADY: Duration = 10.seconds
        private val MAX_BACKOFF: Duration = 5.seconds

        /**
         * How long a change of network takes to settle: one change often comes as a burst of
         * callbacks. A VPN rebuilding its tunnel (TrackerControl's takes about 2.4 s) is a move at
         * each end, but only a connection not yet bringing pictures starts again at the second.
         */
        private val NETWORK_SETTLE: Duration = 500.milliseconds
        private val WRONG_PASSWORD_BACKOFF: Duration = 5.minutes
        /** Four seconds of video at 30 frames a second, eight at 15: covers the keyframe interval of most cameras. */
        private const val VIDEO_REPLAY = 120
    }
}

/**
 * How long a feed waits before connecting again. At once after a connection that lasted: the
 * camera was fine until just now, as when a Vigil camera changes lens. Then [first], twice that
 * each time it fails again, up to [most], so a camera that's away isn't asked too often.
 */
internal class Reconnection(private val first: Duration, private val most: Duration) {
    private var backoff = first
    private var lasted = false

    /** The connection has lasted long enough that losing it is a new problem. */
    fun lasted() {
        lasted = true
    }

    /** How long to wait now that the connection is lost. */
    fun next(): Duration {
        if (lasted) {
            lasted = false
            backoff = first
            return Duration.ZERO
        }
        return backoff.also { backoff = (it * 2).coerceAtMost(most) }
    }

    /** Asked to connect again, or made to wait for another reason: the next failure waits [first] again. */
    fun startOver() {
        lasted = false
        backoff = first
    }
}
