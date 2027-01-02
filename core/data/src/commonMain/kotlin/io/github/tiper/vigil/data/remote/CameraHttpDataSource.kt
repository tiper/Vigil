package io.github.tiper.vigil.data.remote

import dev.zacsweers.metro.Inject
import io.github.tiper.vigil.domain.model.Credentials
import io.ktor.client.request.prepareGet
import io.ktor.client.request.prepareRequest
import io.ktor.client.request.setBody
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsChannel
import io.ktor.http.HttpMethod
import io.ktor.http.Url
import io.ktor.http.hostWithPort
import io.ktor.http.charset
import io.ktor.http.content.OutgoingContent
import io.ktor.http.isSuccess
import io.ktor.utils.io.charsets.Charsets
import io.ktor.utils.io.core.String
import io.ktor.utils.io.readAvailable
import io.ktor.utils.io.readRemaining
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.io.readByteArray

/**
 * Raw HTTP access to cameras. A certificate given with a request is the one the user trusted for
 * the camera, the only one accepted over HTTPS on Android and the desktop.
 */
@Inject
internal class CameraHttpDataSource(private val clients: AuthenticatedHttpClients) {

    /** Emits every JPEG frame of an MJPEG stream until the connection ends. */
    fun mjpegFrames(url: String, credentials: Credentials?, certificate: String? = null): Flow<ByteArray> = flow {
        reaching {
            clients.of(credentials, certificate, certificate?.let { place(url) }).prepareGet(url).execute { response ->
                if (!response.status.isSuccess()) throw CameraHttpException(response.status.value)
                val channel = response.bodyAsChannel()
                val parser = MjpegFrameParser()
                val chunk = ByteArray(CHUNK_SIZE)
                while (true) {
                    val read = channel.readAvailable(chunk, 0, chunk.size)
                    if (read < 0) break
                    parser.feed(chunk, read).forEach { emit(it) }
                }
            }
        }
    }

    suspend fun snapshot(url: String, credentials: Credentials?, certificate: String? = null): ByteArray = reaching {
        clients.of(credentials, certificate, certificate?.let { place(url) }).prepareGet(url).execute { response ->
            if (!response.status.isSuccess()) throw CameraHttpException(response.status.value)
            response.readAtMost(MjpegFrameParser.MAX_FRAME_BYTES)
        }
    }

    /** Any other request, for cameras' web and SOAP APIs; the camera's answer whatever its status. */
    suspend fun request(method: HttpMethod, url: String, credentials: Credentials?, body: OutgoingContent? = null, certificate: String? = null): HttpReply = reaching {
        clients.of(credentials, certificate, certificate?.let { place(url) }).prepareRequest(url) {
            this.method = method
            if (body != null) setBody(body)
        }.execute { response ->
            HttpReply(response.status.value, String(response.readAtMost(MAX_REPLY), charset = response.charset() ?: Charsets.UTF_8))
        }
    }

    /** The host and port of [url], which a certificate trusted for the camera goes with. */
    private fun place(url: String): String = runCatching { Url(url).hostWithPort }.getOrDefault(url)

    /** Reads no more than [limit] bytes, so a camera that never stops can't fill the memory. */
    private suspend fun HttpResponse.readAtMost(limit: Int): ByteArray {
        val body = bodyAsChannel().readRemaining(limit + 1L).readByteArray()
        if (body.size > limit) throw CameraReplyTooLargeException(limit)
        return body
    }

    /**
     * Browsers report a request that never got an answer with an error that isn't an [Exception]
     * (ktor's JsError), which callers expecting one would let through.
     */
    private inline fun <T> reaching(request: () -> T): T = try {
        request()
    } catch (e: Exception) {
        throw e
    } catch (e: Throwable) {
        throw CameraUnreachableException(e)
    }

    private companion object {
        const val CHUNK_SIZE = 16 * 1024

        /**
         * A camera's SOAP and web replies are a few kilobytes; a recorder's profiles for every
         * channel, or a full list of event topics, a few hundred.
         */
        const val MAX_REPLY = 4 * 1024 * 1024
    }
}

internal class HttpReply(val status: Int, val body: String) {
    val isSuccess: Boolean get() = status in 200..299
}

internal class CameraHttpException(val status: Int) : Exception("HTTP $status")

/** No word from the camera. Says nothing of the address, which can hold a sign-in. */
internal class CameraUnreachableException(cause: Throwable) : Exception("Couldn't reach the camera: ${cause.message}", cause)

/** The camera's answer ran past [limit] bytes, more than any picture or reply needs. */
internal class CameraReplyTooLargeException(val limit: Int) : Exception("The camera's answer is over $limit bytes")
