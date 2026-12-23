package io.github.tiper.vigil.relay

import io.github.tiper.vigil.rtsp.AudioFrame
import io.github.tiper.vigil.rtsp.Fmp4
import io.github.tiper.vigil.rtsp.MediaTracks
import io.github.tiper.vigil.rtsp.RtspClient
import io.github.tiper.vigil.rtsp.RtspException
import io.github.tiper.vigil.rtsp.VideoMedia
import io.github.tiper.vigil.video.AudioFormat
import io.github.tiper.vigil.video.VideoFrame
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * Serves RTSP cameras as fragmented MP4 over HTTP, for a `<video>` fed through Media Source
 * Extensions: `POST /stream` with the RTSP address as its body, and `?audio=1` for the camera's sound too. The
 * codecs for `addSourceBuffer` come in the `X-Codec` header, e.g. `avc1.42c01f,mp4a.40.2` when
 * there's sound. A camera that can't be played is a 502, or a 401 for a refused sign-in, with
 * the [RtspException.Reason] in `X-Failure` and the details as text. A page not from [origins] is a 403.
 */
internal class Relay(private val origins: PageOrigins, private val log: (String) -> Unit) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val url = require("url")

    fun listen(port: Int, address: String, onListening: (Int) -> Unit) {
        val server = require("http").createServer { request: dynamic, response: dynamic -> handle(request, response) }
        server.listen(port, address) { onListening(server.address().port as Int) }
    }

    private fun handle(request: dynamic, response: dynamic) {
        val origin = request.headers.origin as String?
        // Readable by the page it turns away too, which then says how to let it in, rather than trying again and again.
        response.setHeader("Access-Control-Allow-Origin", origin ?: "null")
        response.setHeader("Vary", "Origin")
        if (origin !in origins) {
            response.writeHead(FORBIDDEN, jsObject("Content-Type" to "text/plain"))
            return response.end("Start the RTSP relay with this page's address, $origin, after its port and address")
        }
        response.setHeader("Access-Control-Expose-Headers", "X-Codec, $FAILURE")
        val query = url.parse(request.url as String, true)
        if (query.pathname != "/stream" || request.method != "POST") return refuse(response)
        val audio = query.query.audio as String? == "1"
        val certificate = query.query.certificate as String?
        var body = ""
        request.setEncoding("utf8")
        request.on("data") { chunk: String -> if (body.length < MAX_ADDRESS) body += chunk }
        request.on("end") {
            if (!body.startsWith("rtsp://", ignoreCase = true) && !body.startsWith("rtsps://", ignoreCase = true)) return@on refuse(response)
            val job = scope.launch { stream(body, audio, certificate, response) }
            // The request has been read, so "close" on it would come now: the answer is what ends.
            response.on("close") { job.cancel() }
        }
    }

    private fun refuse(response: dynamic) {
        response.writeHead(404)
        response.end()
    }

    private suspend fun stream(camera: String, withAudio: Boolean, certificate: String?, response: dynamic) {
        var sequence = 0
        var decodeTime = 0L
        var previous: VideoFrame? = null // Each frame waits for the next one, which gives its duration.
        var audio: AudioFormat? = null
        var audioTime = -1L // in samples; starts level with the video when the first sound arrives
        try {
            // Inside the try: an address it can't read would otherwise end the whole relay.
            RtspClient(camera, connector = NodeRtspConnector, certificate = certificate).media(audio = withAudio).collect { media ->
                when (media) {
                    is MediaTracks -> audio = media.audio
                    is AudioFrame -> {
                        val format = audio ?: return@collect
                        if (previous == null || media.format != format) return@collect
                        if (audioTime < 0) audioTime = decodeTime * format.sampleRate / Fmp4.TIMESCALE
                        send(response, Fmp4.audioFragment(++sequence, audioTime, media))
                        audioTime += media.format.samples(media.data)
                    }
                    is VideoMedia -> {
                        val frame = media.frame
                        if (previous == null) {
                            if (!frame.isKeyframe) return@collect
                            val sets = frame.parameterSets!!
                            response.writeHead(
                                200,
                                jsObject("Content-Type" to "video/mp4", "Cache-Control" to "no-store", "X-Codec" to Fmp4.codecs(frame.codec, sets, audio)),
                            )
                            send(response, Fmp4.initSegment(frame.codec, sets, audio))
                        } else {
                            val last = previous!!
                            val duration = (frame.timestamp - last.timestamp).toInt().takeIf { it in 1..Fmp4.TIMESCALE } ?: 3000
                            send(response, Fmp4.fragment(++sequence, decodeTime, duration, last))
                            decodeTime += duration
                        }
                        previous = frame
                    }
                }
            }
            response.end()
        } catch (e: CancellationException) {
            response.end()
            throw e
        } catch (e: Throwable) {
            val message = e.message ?: e.toString()
            log("relay: $message")
            if (response.headersSent as Boolean) {
                response.end()
            } else if (e is RtspException && e.reason == RtspException.Reason.Untrusted) {
                response.writeHead(UNTRUSTED, jsObject("Content-Type" to "text/plain"))
                response.end(e.certificate)
            } else {
                val reason = (e as? RtspException)?.reason
                val headers = listOfNotNull("Content-Type" to "text/plain", reason?.let { FAILURE to it.name })
                val refused = reason == RtspException.Reason.Unauthorized || reason == RtspException.Reason.Forbidden
                response.writeHead(if (refused) REFUSED else 502, jsObject(*headers.toTypedArray()))
                response.end(message)
            }
        }
    }

    /** Writes to a client, unless it has stopped reading: what it doesn't take stays in this process's memory. */
    private fun send(response: dynamic, bytes: ByteArray) {
        if (response.writableLength as Int > MAX_BACKLOG) throw RtspException("The client stopped reading")
        response.write(bufferOf(bytes))
    }

    private companion object {
        const val MAX_BACKLOG = 8 * 1024 * 1024

        /** A refused certificate; the answer is the one the camera showed. */
        const val UNTRUSTED = 495
        const val REFUSED = 401
        const val FORBIDDEN = 403
        const val FAILURE = "X-Failure"
        const val MAX_ADDRESS = 4096
    }
}
