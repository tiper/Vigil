package io.github.tiper.vigil.domain.usecase

import dev.zacsweers.metro.Inject
import io.github.tiper.vigil.domain.catching
import io.github.tiper.vigil.domain.model.CameraBrand
import io.github.tiper.vigil.domain.model.Credentials
import io.github.tiper.vigil.domain.model.DetectedStream
import io.github.tiper.vigil.domain.model.FeedFailure
import io.github.tiper.vigil.domain.model.OnvifDevice
import io.github.tiper.vigil.domain.model.OnvifUnauthorizedException
import io.github.tiper.vigil.domain.model.RtspProbeResult
import io.github.tiper.vigil.domain.model.StreamDetection
import io.github.tiper.vigil.domain.model.StreamSource
import io.github.tiper.vigil.domain.model.hostAndPort
import io.github.tiper.vigil.domain.model.streams
import io.github.tiper.vigil.domain.model.rtspPath
import io.github.tiper.vigil.domain.model.signIn
import io.github.tiper.vigil.domain.model.urlHost
import io.github.tiper.vigil.domain.repository.OnvifRepository
import io.github.tiper.vigil.domain.repository.RtspProbeRepository
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Finds a camera's streams from just its address and sign-in: first by asking it over ONVIF,
 * then by trying the RTSP addresses common brands use.
 */
@Inject
class DetectCameraStreamsUseCase(private val onvif: OnvifRepository, private val rtsp: RtspProbeRepository) {

    /**
     * @param address an IP address or host name; a port, scheme or path typed with it is handled.
     * @param port the port the user gave, if any: tried for both ONVIF and RTSP.
     * @param deviceService the camera's ONVIF address, if a scan found it: tried before the usual ones.
     */
    suspend operator fun invoke(address: String, port: Int?, credentials: Credentials?, deviceService: String? = null): StreamDetection {
        val (host, typedPort) = hostAndPort(address)
        val userPort = port ?: typedPort
        // A whole pasted address can carry its own sign-in and path, as VLC takes them.
        val signIn = credentials?.takeIf { it.username.isNotEmpty() } ?: signIn(address)
        val path = rtspPath(address)

        val onvifResults = askOnvif(host, userPort, signIn, deviceService)
        onvifResults.firstNotNullOfOrNull { it.getOrNull() }?.let { device ->
            device.streams(rtsp.isPlayable).takeIf { it.isNotEmpty() }?.let { streams ->
                return StreamDetection.Found(streams, listOfNotNull(device.manufacturer, device.model).joinToString(" ").ifEmpty { null })
            }
        }
        val onvifRefused = onvifResults.any { it.exceptionOrNull() is OnvifUnauthorizedException }
        if (!rtsp.isSupported) return if (onvifRefused) StreamDetection.WrongCredentials else StreamDetection.NotFound

        var unreachable: RtspProbeResult.Unreachable? = null
        for (rtspPort in (listOfNotNull(userPort) + CameraBrand.commonPorts).distinct()) {
            when (val result = probeRtsp("rtsp://${urlHost(host)}:$rtspPort", signIn, path)) {
                is ProbeOutcome.Done -> return result.detection
                is ProbeOutcome.Unreachable -> {
                    // A port that refuses shows the camera is there, which ones that stay silent don't.
                    if (unreachable == null || result.probe.failure == FeedFailure.Refused) unreachable = result.probe
                    // No other port will know the name either.
                    if (result.probe.failure == FeedFailure.UnknownHost) break
                }
            }
        }
        return when {
            onvifRefused -> StreamDetection.WrongCredentials
            else -> unreachable?.let { StreamDetection.Unreachable(it.reason, it.failure, it.network) } ?: StreamDetection.Unreachable("")
        }
    }

    /** Asks every likely ONVIF port at once; results in port order. */
    private suspend fun askOnvif(host: String, port: Int?, credentials: Credentials?, deviceService: String?): List<Result<OnvifDevice>> =
        coroutineScope {
            val usual = listOfNotNull(port, *ONVIF_PORTS).map { "http://${urlHost(host)}:$it/onvif/device_service" }
            (listOfNotNull(deviceService) + usual).distinct().map { url ->
                async {
                    withTimeoutOrNull(ONVIF_TIMEOUT) { catching { onvif.inspect(url, credentials) } }
                        ?: Result.failure(Exception("No answer"))
                }
            }.awaitAll()
        }

    private sealed interface ProbeOutcome {
        class Done(val detection: StreamDetection) : ProbeOutcome
        class Unreachable(val probe: RtspProbeResult.Unreachable) : ProbeOutcome
    }

    private suspend fun probeRtsp(base: String, credentials: Credentials?, path: String?): ProbeOutcome {
        // The path the user typed, before any guessing.
        if (path != null) {
            when (val typed = rtsp.probe(base + path, credentials)) {
                is RtspProbeResult.Unreachable -> return ProbeOutcome.Unreachable(typed)
                RtspProbeResult.Unauthorized -> return ProbeOutcome.Done(StreamDetection.WrongCredentials)
                is RtspProbeResult.Video -> if (typed.isPlayable) {
                    return ProbeOutcome.Done(StreamDetection.Found(listOf(DetectedStream(StreamSource.Rtsp(base + path), name = null, width = typed.width, height = typed.height))))
                }
                RtspProbeResult.NotFound -> Unit
            }
        }
        // An address no camera uses goes first. It finds a wrong password with one attempt (some
        // cameras lock the account after a few), and cameras that answer it serve the same video
        // whatever the path.
        when (val any = rtsp.probe("$base/vigil-probe", credentials)) {
            is RtspProbeResult.Unreachable -> return ProbeOutcome.Unreachable(any)
            RtspProbeResult.Unauthorized -> return ProbeOutcome.Done(StreamDetection.WrongCredentials)
            is RtspProbeResult.Video -> return ProbeOutcome.Done(found(any, DetectedStream(StreamSource.Rtsp("$base/"), name = null)))
            RtspProbeResult.NotFound -> Unit
        }
        var unsupported: String? = null
        val candidates = CameraBrand.all.map { it.name to it.mainPath } + CameraBrand.commonPaths.map { null to it }
        for ((brand, path) in candidates) {
            val main = rtsp.probe(base + path, credentials) as? RtspProbeResult.Video ?: continue
            if (!main.isPlayable) {
                unsupported = main.codec
                continue
            }
            val subPath = CameraBrand.all.firstOrNull { it.name == brand }?.subPath
            val sub = subPath?.let { rtsp.probe(base + it, credentials) as? RtspProbeResult.Video }?.takeIf { it.isPlayable }
            return ProbeOutcome.Done(
                StreamDetection.Found(
                    listOfNotNull(
                        DetectedStream(StreamSource.Rtsp(base + path), brand, width = main.width, height = main.height),
                        sub?.let { DetectedStream(StreamSource.Rtsp(base + subPath), brand, isSubStream = true, width = it.width, height = it.height) },
                    ),
                ),
            )
        }
        return ProbeOutcome.Done(unsupported?.let(StreamDetection::UnsupportedCodec) ?: StreamDetection.NotFound)
    }

    private fun found(video: RtspProbeResult.Video, stream: DetectedStream): StreamDetection =
        if (video.isPlayable) StreamDetection.Found(listOf(stream.copy(width = video.width, height = video.height)))
        else StreamDetection.UnsupportedCodec(video.codec)

    private companion object {
        val ONVIF_PORTS = arrayOf(80, 8000, 8080, 2020, 8899)
        val ONVIF_TIMEOUT = 4.seconds
    }
}
