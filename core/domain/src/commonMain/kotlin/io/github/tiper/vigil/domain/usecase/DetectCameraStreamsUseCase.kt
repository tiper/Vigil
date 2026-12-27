package io.github.tiper.vigil.domain.usecase

import dev.zacsweers.metro.Inject
import io.github.tiper.vigil.domain.catching
import io.github.tiper.vigil.domain.model.CameraBrand
import io.github.tiper.vigil.domain.model.CameraModel
import io.github.tiper.vigil.domain.model.Credentials
import io.github.tiper.vigil.domain.model.DetectedStream
import io.github.tiper.vigil.domain.model.FeedFailure
import io.github.tiper.vigil.domain.model.HTTPS_PORT
import io.github.tiper.vigil.domain.model.OnvifDevice
import io.github.tiper.vigil.domain.model.OnvifUnauthorizedException
import io.github.tiper.vigil.domain.model.RTSPS_PORT
import io.github.tiper.vigil.domain.model.RtspProbeResult
import io.github.tiper.vigil.domain.model.StreamDetection
import io.github.tiper.vigil.domain.model.StreamPaths
import io.github.tiper.vigil.domain.model.StreamSource
import io.github.tiper.vigil.domain.model.StreamTrial
import io.github.tiper.vigil.domain.model.bestFirst
import io.github.tiper.vigil.domain.model.hostAndPort
import io.github.tiper.vigil.domain.model.isSecure
import io.github.tiper.vigil.domain.model.isWorking
import io.github.tiper.vigil.domain.model.streams
import io.github.tiper.vigil.domain.model.rtspBase
import io.github.tiper.vigil.domain.model.rtspPath
import io.github.tiper.vigil.domain.model.signIn
import io.github.tiper.vigil.domain.model.urlHost
import io.github.tiper.vigil.domain.repository.LearnedStreamPathsRepository
import io.github.tiper.vigil.domain.repository.OnvifRepository
import io.github.tiper.vigil.domain.repository.RtspProbeRepository
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Finds a camera's streams from just its address and sign-in: first by asking it over ONVIF,
 * then at the paths known for its model, learned on this device or in [CameraBrand]'s catalog,
 * then by trying the RTSP addresses common brands use. Each stream is then played for a few
 * seconds, as a camera can describe one that never sends a picture, and the best come first.
 *
 * Cheap cameras take one or two viewers at once and some lock the account after a few wrong
 * passwords, so streams are tried one at a time and the first refused sign-in ends the search.
 *
 * For a camera whose address is on HTTPS or RTSPS, every address Vigil guesses is on TLS too: HTTPS
 * for ONVIF and RTSPS for streams, on the port typed or the scheme's own, so a guess never sends the
 * password in the clear. Streams the camera lists over ONVIF are tried as it gives them, except a
 * still picture on plain HTTP from a camera asked over HTTPS, which is fetched over HTTPS.
 */
@Inject
class DetectCameraStreamsUseCase(
    private val onvif: OnvifRepository,
    private val rtsp: RtspProbeRepository,
    private val learned: LearnedStreamPathsRepository = LearnedStreamPathsRepository.None,
) {

    /**
     * Cancelling this closes whatever is open on the camera.
     *
     * @param address an IP address or host name; a port, scheme or path typed with it is handled.
     * @param port the port the user gave, if any: tried for both ONVIF and RTSP.
     * @param deviceService the camera's ONVIF address, if a scan found it: tried before the usual ones.
     * @param onTrial told as each stream starts being tried: which one, counting from 1, of how many.
     */
    suspend operator fun invoke(
        address: String,
        port: Int?,
        credentials: Credentials?,
        deviceService: String? = null,
        onTrial: (number: Int, of: Int) -> Unit = { _, _ -> },
    ): StreamDetection {
        val (host, typedPort) = hostAndPort(address)
        val userPort = port ?: typedPort
        // A whole pasted address can carry its own sign-in and path, as VLC takes them.
        val signIn = credentials?.takeIf { it.username.isNotEmpty() } ?: signIn(address)
        val secure = isSecure(address)

        val answers = askOnvif(host, userPort, signIn, deviceService, secure)
        val device = answers.firstNotNullOfOrNull { it.getOrNull() }
        val onvifRefused = answers.any { it.exceptionOrNull() is OnvifUnauthorizedException }
        val reported = device?.streams(rtsp.isPlayable).orEmpty()
        val model = device?.takeIf { it.manufacturer != null || it.model != null }?.let { CameraModel(it.manufacturer.orEmpty(), it.model, it.firmware) }
        if (!rtsp.isSupported) {
            return when {
                reported.isNotEmpty() -> StreamDetection.Found(reported.bestFirst(), model)
                onvifRefused -> StreamDetection.WrongCredentials
                else -> StreamDetection.NotFound(model)
            }
        }
        // What this device learned first: it played here, for a camera just like this one.
        val known = model?.let { (catching { learned.learned(it) }.getOrNull().orEmpty() + CameraBrand.pathsFor(it)).distinct() }.orEmpty()

        val search = Search(signIn, reported, model, known, onvifRefused, secure, onTrial)
        // What it learned by then is kept.
        return withTimeoutOrNull(TIME_LIMIT) { search.run(host, userPort, rtspPath(address)) } ?: search.soFar()
    }

    /** Asks every likely ONVIF port at once, only over HTTPS when [secure]; results in port order. */
    private suspend fun askOnvif(host: String, port: Int?, credentials: Credentials?, deviceService: String?, secure: Boolean): List<Result<OnvifDevice>> =
        coroutineScope {
            val ports = listOfNotNull(port) + if (secure) listOf(HTTPS_PORT) else ONVIF_PORTS
            val usual = ports.map { "${if (secure) "https" else "http"}://${urlHost(host)}:$it/onvif/device_service" }
            val found = deviceService?.takeIf { !secure || isSecure(it) }
            (listOfNotNull(found) + usual).distinct().map { url ->
                async {
                    withTimeoutOrNull(ONVIF_TIMEOUT) { catching { onvif.inspect(url, credentials) } }
                        ?: Result.failure(Exception("No answer"))
                }
            }.awaitAll()
        }

    /**
     * One search, and what it has learned of the camera so far.
     *
     * @param reported the streams the camera listed over ONVIF.
     */
    private inner class Search(
        private val credentials: Credentials?,
        private val reported: List<DetectedStream>,
        private val model: CameraModel?,
        /** Where cameras of its model have their streams, the likeliest first. */
        private val known: List<StreamPaths>,
        private val onvifRefused: Boolean,
        /** Whether only RTSPS will do: the camera's address was on TLS. */
        private val secure: Boolean,
        private val onTrial: (Int, Int) -> Unit,
    ) {
        private val trials = HashMap<String, StreamTrial>()

        /** Streams the camera described at addresses Vigil guessed, whether or not they then played. */
        private val described = ArrayList<DetectedStream>()
        private var unreachable: RtspProbeResult.Unreachable? = null
        private var unsupported: String? = null

        /** Whether an RTSP port answered at all. */
        private var answered = false

        /** What each address was described as: one search asks a camera once. */
        private val descriptions = HashMap<String, RtspProbeResult>()

        suspend fun run(host: String, port: Int?, path: String?): StreamDetection {
            tryOut(reported)?.let { return it }
            // What the camera lists is taken as it is unless none of it is there or sends anything.
            if (reported.any { it.tried().let { stream -> stream.isWorking || stream.trial is StreamTrial.Unsupported } }) return soFar()
            val ports = listOfNotNull(port) + if (secure) listOf(RTSPS_PORT) else known.mapNotNull { it.port } + CameraBrand.commonPorts
            for (rtspPort in ports.distinct()) {
                probePort(host, rtspPort, path)?.let { return it }
                // No other port will know the name either, and one that answered is the camera's.
                if (answered || unreachable?.failure == FeedFailure.UnknownHost) break
            }
            return soFar()
        }

        /** The best answer with what's known now, for when nothing played or time ran out. */
        fun soFar(): StreamDetection {
            val streams = reported.ifEmpty { described }
            val codec = streams.firstNotNullOfOrNull { (trials[it.source.url] as? StreamTrial.Unsupported)?.codec } ?: unsupported
            return when {
                codec != null && streams.none { it.tried().isWorking } -> StreamDetection.UnsupportedCodec(codec)
                streams.isNotEmpty() -> found(streams)
                answered -> StreamDetection.NotFound(model)
                onvifRefused -> StreamDetection.WrongCredentials
                else -> unreachable?.let { StreamDetection.Unreachable(it.reason, it.failure, it.network) } ?: StreamDetection.Unreachable("")
            }
        }

        /** Looks for streams on [host]'s RTSP [port]; `null` when none there plays. */
        private suspend fun probePort(host: String, port: Int, path: String?): StreamDetection? {
            val base = rtspBase(host, port, secure)
            // The path the user typed, before any guessing.
            if (path != null) {
                val typed = describe(base + path)
                typed.ending()?.let { return it }
                if (typed is RtspProbeResult.Unreachable) return null
                if (typed is RtspProbeResult.Video && typed.isPlayable) settle(listOf(stream(base + path, typed)))?.let { return it }
            }
            // Then where cameras of its model have theirs.
            for (paths in known) {
                val main = paths.mainUrl(host, port, credentials, secure)
                val answer = describe(main)
                answer.ending()?.let { return it }
                if (answer is RtspProbeResult.Unreachable) return null
                if (answer !is RtspProbeResult.Video) continue
                if (!answer.isPlayable) {
                    unsupported = answer.codec
                    continue
                }
                val sub = paths.subUrl(host, port, credentials, secure)?.takeIf { it != main }?.let { sub ->
                    (describe(sub) as? RtspProbeResult.Video)?.takeIf { it.isPlayable }?.let { stream(sub, it, isSubStream = true) }
                }
                settle(listOfNotNull(stream(main, answer), sub))?.let { return it }
            }
            // An address no camera uses goes next. It finds a wrong password with one attempt, and
            // cameras that answer it mostly serve the same video whatever the path.
            val any = describe("$base/vigil-probe")
            any.ending()?.let { return it }
            if (any is RtspProbeResult.Unreachable) return null
            if (any is RtspProbeResult.Video) {
                if (!any.isPlayable) return StreamDetection.UnsupportedCodec(any.codec)
                settle(listOf(stream("$base/", any)))?.let { return it }
            }
            return guess(base)
        }

        /** Tries the paths brands use, the most common first, until one plays. */
        private suspend fun guess(base: String): StreamDetection? {
            val asked = HashSet<String>()
            var silent = 0
            for (likely in CameraBrand.all.map { it.mainPath } + CameraBrand.commonPaths) {
                if (!asked.add(likely)) continue
                val answers = LinkedHashMap<String, RtspProbeResult.Video>()
                for (path in CameraBrand.pathsSharing(likely)) {
                    // Paths that share one answering are only asked for once it has.
                    if (path != likely && (answers.isEmpty() || !asked.add(path))) continue
                    val answer = describe(base + path)
                    answer.ending()?.let { return it }
                    when (answer) {
                        // A camera that stopped answering is left alone.
                        is RtspProbeResult.Unreachable -> if (++silent == MAX_SILENCES) return null
                        RtspProbeResult.NotFound -> silent = 0
                        is RtspProbeResult.Video -> {
                            silent = 0
                            if (answer.isPlayable) answers[path] = answer else unsupported = answer.codec
                        }
                        else -> Unit
                    }
                }
                if (answers.isEmpty()) continue
                // Of the brands that share the path, the one with most of its paths here.
                val brand = CameraBrand.all.filter { it.mainPath in answers || it.subPath in answers }
                    .maxByOrNull { brand -> listOfNotNull(brand.mainPath, brand.subPath).let { paths -> paths.count { it in answers } * 2 - paths.size } }
                settle(answers.map { (path, video) -> stream(base + path, video, brand?.name, isSubStream = path == brand?.subPath) })?.let { return it }
            }
            return null
        }

        /**
         * The end of the search, when the camera turned Vigil away: each further path would be one
         * more refusal, which may lock the account, or would wait for a place too. A certificate
         * this device doesn't trust ends it too, as every other address would show the same one.
         */
        private fun RtspProbeResult.ending(): StreamDetection? = when (this) {
            RtspProbeResult.Unauthorized -> StreamDetection.WrongCredentials
            RtspProbeResult.Forbidden -> StreamDetection.TurnedAway(FeedFailure.NotAllowed)
            RtspProbeResult.Busy -> StreamDetection.TurnedAway(FeedFailure.Busy)
            is RtspProbeResult.Unreachable -> takeIf { failure == FeedFailure.Untrusted }?.let { StreamDetection.Unreachable(reason, failure, network) }
            else -> null
        }

        private fun stream(url: String, video: RtspProbeResult.Video, brand: String? = null, isSubStream: Boolean = false) =
            DetectedStream(StreamSource.Rtsp(url), brand, isSubStream, video.width, video.height)

        private suspend fun describe(url: String): RtspProbeResult = descriptions[url] ?: rtsp.probe(url, credentials).also {
            if (it !is RtspProbeResult.Unreachable) {
                answered = true
                descriptions[url] = it
            }
            // A port that refuses shows the camera is there, which ones that stay silent don't.
            else if (unreachable == null || it.failure == FeedFailure.Refused) unreachable = it
        }

        /** Tries [streams] and, if the camera plays any or has no room to, ends the search with them. */
        private suspend fun settle(streams: List<DetectedStream>): StreamDetection? {
            described += streams.filter { new -> described.none { it.source == new.source } }
            tryOut(streams)?.let { return it }
            if (streams.none { it.tried().isWorking }) return null
            // Pan and tilt still go by ONVIF, however wrong the addresses it gave.
            return found(streams.map { it.copy(onvif = reported.firstNotNullOfOrNull { listed -> listed.onvif }) })
        }

        /** Plays each of [streams] in turn; returns the end of the search if the camera turns the sign-in down. */
        private suspend fun tryOut(streams: List<DetectedStream>): StreamDetection? {
            val playable = streams.filter { it.source is StreamSource.Rtsp }.distinctBy { it.source.url }.filter { it.source.url !in trials }
            val gone = HashSet<String>()
            for ((index, stream) in playable.withIndex()) {
                val url = stream.source.url
                // The camera's own sign-in for the stream, given with its address, where the user typed none.
                val signIn = credentials ?: stream.credentials
                val server = url.substringAfter("://").substringBefore('/')
                if (server in gone) {
                    trials[url] = StreamTrial.Unreachable
                    continue
                }
                onTrial(index + 1, playable.size)
                var trial = rtsp.tryOut(url, signIn)
                if (trial == StreamTrial.Refused) {
                    // The camera may not have let go of the last connection yet.
                    delay(SESSION_REST)
                    trial = rtsp.tryOut(url, signIn)
                }
                when (trial) {
                    StreamTrial.Unauthorized -> return StreamDetection.WrongCredentials
                    StreamTrial.Forbidden -> return StreamDetection.TurnedAway(FeedFailure.NotAllowed)
                    StreamTrial.Unreachable -> gone += server
                    else -> Unit
                }
                if (trial != null) trials[url] = trial
            }
            return null
        }

        private fun found(streams: List<DetectedStream>) = StreamDetection.Found(streams.map { it.tried() }.bestFirst(), model)

        /** This stream as it turned out to be, if it was tried. */
        private fun DetectedStream.tried(): DetectedStream {
            val trial = trials[source.url] ?: return this
            val played = trial as? StreamTrial.Played ?: return copy(trial = trial)
            return copy(trial = trial, width = played.width ?: width, height = played.height ?: height)
        }
    }

    private companion object {
        val ONVIF_PORTS = listOf(80, 8000, 8080, 2020, 8899)
        val ONVIF_TIMEOUT = 4.seconds

        /** For all of the search after ONVIF: longer, and nobody is still watching it. */
        val TIME_LIMIT = 60.seconds

        /** How long a camera has to free a viewer's place before it's asked again. */
        val SESSION_REST = 2.seconds

        /** Unanswered in a row, after the port had answered: more would only wait out the rest. */
        const val MAX_SILENCES = 2
    }
}
