package io.github.tiper.vigil.data.repository

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import io.github.tiper.vigil.data.platform.IoDispatcher
import io.github.tiper.vigil.data.remote.CameraHttpDataSource
import io.github.tiper.vigil.data.rtsp.rtspClient
import io.github.tiper.vigil.domain.catching
import io.github.tiper.vigil.domain.model.Camera
import io.github.tiper.vigil.domain.model.CameraSpeaker
import io.github.tiper.vigil.domain.model.CameraStream
import io.github.tiper.vigil.domain.model.HTTPS_PORT
import io.github.tiper.vigil.domain.model.OnvifBinding
import io.github.tiper.vigil.domain.model.StreamSource
import io.github.tiper.vigil.domain.model.isSecure
import io.github.tiper.vigil.domain.model.stream
import io.github.tiper.vigil.domain.model.webUrl
import io.github.tiper.vigil.domain.repository.CameraSpeakerRepository
import io.github.tiper.vigil.rtsp.RtspConnector
import io.github.tiper.vigil.rtsp.ulawBytes
import io.ktor.http.ContentType
import io.ktor.http.HttpMethod
import io.ktor.http.Url
import io.ktor.http.isSecure
import io.ktor.http.content.ByteArrayContent
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeMark
import kotlin.time.TimeSource
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

@Inject
@SingleIn(AppScope::class)
@ContributesBinding(AppScope::class)
internal class DefaultCameraSpeakerRepository(
    private val http: CameraHttpDataSource,
    private val connector: RtspConnector?,
    @param:IoDispatcher private val ioDispatcher: CoroutineDispatcher,
) : CameraSpeakerRepository {
    /**
     * A speaker doesn't come or go, and swiping past a camera shouldn't sign in to it each time. Kept
     * by ONVIF address as well as stream, as the speaker may be there.
     */
    private val found = HashMap<Pair<CameraStream, OnvifBinding?>, Pair<TimeMark, CameraSpeaker?>>()
    private val foundLock = Mutex()

    override suspend fun find(camera: Camera): CameraSpeaker? {
        val place = camera.stream to camera.onvif
        foundLock.withLock { found[place] }?.takeIf { (at, _) -> at.elapsedNow() < SPEAKER_KEPT }?.let { return it.second }
        // The back channel is the standard, so it comes before ISAPI, which only Hikvision has.
        val speaker = yiHack(camera) ?: backchannel(camera) ?: isapi(camera)
        foundLock.withLock { found[place] = TimeSource.Monotonic.markNow() to speaker }
        return speaker
    }

    override suspend fun play(camera: Camera, speaker: CameraSpeaker, clip: ByteArray) {
        when (speaker) {
            is CameraSpeaker.Backchannel -> withContext(ioDispatcher) { rtsp(speaker.url, camera).talk(clip) }
            is CameraSpeaker.YiHack -> {
                val body = ByteArrayContent(twiceTheSamples(clip), ContentType.Application.OctetStream)
                val reply = http.request(HttpMethod.Post, "${speaker.url}/cgi-bin/speaker.sh", camera.credentials, body, camera.certificate)
                check(reply.isSuccess && !YI_REFUSED.containsMatchIn(reply.body)) { "Camera refused the clip: ${reply.status} ${reply.body}" }
            }
            is CameraSpeaker.Isapi -> talkIsapi(camera, speaker, clip)
        }
    }

    /**
     * ISAPI wants the channel opened, the sound sent as G.711 μ-law, and the channel closed again.
     * Closing matters even when sending failed: a channel left open refuses the next clip.
     */
    private suspend fun talkIsapi(camera: Camera, speaker: CameraSpeaker.Isapi, clip: ByteArray) {
        val base = "${speaker.url}$ISAPI_AUDIO/${speaker.channel}"
        val opened = http.request(HttpMethod.Put, "$base/open", camera.credentials, empty(), camera.certificate)
        check(opened.isSuccess) { "Camera wouldn't open two-way audio: ${opened.status} ${opened.body}" }
        // Some firmware hands out a session the other two calls have to name.
        val session = ISAPI_SESSION.find(opened.body)?.groupValues?.get(1)?.let { "?sessionId=$it" } ?: ""
        try {
            val body = ByteArrayContent(ulawBytes(clip), ContentType.Application.OctetStream)
            val sent = http.request(HttpMethod.Put, "$base/audioData$session", camera.credentials, body, camera.certificate)
            check(sent.isSuccess) { "Camera refused the clip: ${sent.status} ${sent.body}" }
        } finally {
            withContext(NonCancellable) { catching { http.request(HttpMethod.Put, "$base/close$session", camera.credentials, empty(), camera.certificate) } }
        }
    }

    /** Hikvision lists its two-way audio channels; anything else answers this with an error. */
    private suspend fun isapi(camera: Camera): CameraSpeaker? = onAWebInterface(camera) { url ->
        isapiChannel(url, camera)?.let { CameraSpeaker.Isapi(url, it) }
    }

    private suspend fun isapiChannel(url: String, camera: Camera): String? = quietly {
        val reply = http.request(HttpMethod.Get, "$url$ISAPI_AUDIO", camera.credentials, certificate = camera.certificate)
        reply.body.takeIf { reply.isSuccess && it.contains("TwoWayAudioChannel") }?.let { ISAPI_CHANNEL.find(it)?.groupValues?.get(1) }
    }

    private fun empty() = ByteArrayContent(ByteArray(0), ContentType.Application.OctetStream)

    /**
     * Asks every address a camera's web interface could be on at once, and takes the first that
     * answers. The firmware is only there, and most of those addresses answer nothing at all.
     */
    private suspend fun <T : CameraSpeaker> onAWebInterface(camera: Camera, probe: suspend (String) -> T?): T? =
        coroutineScope {
            webInterfaces(camera).map { url -> async { probe(url) } }.awaitAll().filterNotNull().firstOrNull()
        }

    private suspend fun yiHack(camera: Camera): CameraSpeaker? = onAWebInterface(camera) { url ->
        CameraSpeaker.YiHack(url).takeIf { runsYiHack(url, camera) }
    }

    private suspend fun runsYiHack(url: String, camera: Camera): Boolean = quietly {
        http.request(HttpMethod.Get, "$url/cgi-bin/status.json", camera.credentials, certificate = camera.certificate)
            .let { it.isSuccess && YI_STATUS.containsMatchIn(it.body) }
    } == true

    private suspend fun backchannel(camera: Camera): CameraSpeaker? {
        val source = camera.source as? StreamSource.Rtsp ?: return null
        if (connector == null) return null
        return CameraSpeaker.Backchannel(source.url).takeIf {
            quietly { withContext(ioDispatcher) { rtsp(source.url, camera).hasBackchannel() } } == true
        }
    }

    private fun rtsp(url: String, camera: Camera) = rtspClient(url, camera.credentials, checkNotNull(connector), timeout = PROBE_TIMEOUT, certificate = camera.certificate)

    /** `null` for a camera that doesn't answer, which is most of them on most of these addresses. */
    private suspend fun <T> quietly(ask: suspend () -> T): T? = catching { withTimeoutOrNull(PROBE_TIMEOUT) { ask() } }.getOrNull()

    internal companion object {
        /**
         * Where the camera's web interface could be: what it told us first, then the usual ports.
         * Only over HTTPS for a camera on HTTPS or RTSPS, or found over ONVIF on HTTPS even where it
         * then named a plain stream, as each is asked with its password.
         */
        fun webInterfaces(camera: Camera): List<String> {
            val secure = isSecure(camera.source.url) || camera.onvif?.deviceServiceUrl?.let(::isSecure) == true
            val known = listOfNotNull(camera.onvif?.deviceServiceUrl, camera.source.url.takeIf { it.startsWith("http", ignoreCase = true) })
                .filter { !secure || isSecure(it) }
                .mapNotNull { url -> runCatching { Url(url) }.getOrNull() }
            val host = known.firstOrNull()?.host ?: runCatching { Url(camera.source.url).host }.getOrNull() ?: return emptyList()
            val usual = if (secure) listOf(HTTPS_PORT) else USUAL_PORTS
            return (known.map { webUrl(it.host, it.port, it.protocol.isSecure()) } + usual.map { webUrl(host, it, secure) }).distinct()
        }

        /**
         * [clip], 16-bit mono, with a sample between each two. yi-hack plays what it gets at 16 kHz,
         * whatever its wiki says, so a clip at [io.github.tiper.vigil.domain.model.SPEAKER_CLIP]'s
         * 8 kHz would otherwise come out at twice the speed.
         */
        fun twiceTheSamples(clip: ByteArray): ByteArray {
            val samples = clip.size / 2
            fun sample(index: Int) = (clip[index * 2].toInt() and 0xFF) or (clip[index * 2 + 1].toInt() shl 8)
            return ByteArray(samples * 4).also { doubled ->
                for (index in 0 until samples) {
                    val between = (sample(index) + sample(minOf(index + 1, samples - 1))) / 2
                    doubled[index * 4] = clip[index * 2]
                    doubled[index * 4 + 1] = clip[index * 2 + 1]
                    doubled[index * 4 + 2] = between.toByte()
                    doubled[index * 4 + 3] = (between shr 8).toByte()
                }
            }
        }

        private val PROBE_TIMEOUT = 5.seconds
        private val SPEAKER_KEPT = 10.minutes
        private val USUAL_PORTS = listOf(80, 8080)
        private val YI_STATUS = Regex(""""name"\s*:\s*"yi-hack""", RegexOption.IGNORE_CASE)
        private val YI_REFUSED = Regex(""""error"\s*:\s*"true"""")
        private const val ISAPI_AUDIO = "/ISAPI/System/TwoWayAudio/channels"
        private val ISAPI_CHANNEL = Regex("""<id>\s*(\w+)\s*</id>""", RegexOption.IGNORE_CASE)
        private val ISAPI_SESSION = Regex("""<sessionId>\s*(\w+)\s*</sessionId>""", RegexOption.IGNORE_CASE)
    }
}
