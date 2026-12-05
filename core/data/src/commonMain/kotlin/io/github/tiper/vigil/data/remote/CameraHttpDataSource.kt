package io.github.tiper.vigil.data.remote

import dev.zacsweers.metro.Inject
import io.github.tiper.vigil.domain.model.Credentials
import io.ktor.client.request.get
import io.ktor.client.request.prepareGet
import io.ktor.client.request.request
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsChannel
import io.ktor.client.statement.bodyAsText
import io.ktor.client.statement.readRawBytes
import io.ktor.http.HttpMethod
import io.ktor.http.content.OutgoingContent
import io.ktor.http.isSuccess
import io.ktor.utils.io.readAvailable
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow

/** Raw HTTP access to cameras. */
@Inject
internal class CameraHttpDataSource(private val clients: AuthenticatedHttpClients) {

    /** Emits every JPEG frame of an MJPEG stream until the connection ends. */
    fun mjpegFrames(url: String, credentials: Credentials?): Flow<ByteArray> = flow {
        reaching {
            clients.of(credentials).prepareGet(url).execute { response ->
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

    suspend fun snapshot(url: String, credentials: Credentials?): ByteArray = reaching {
        val response = clients.of(credentials).get(url)
        if (!response.status.isSuccess()) throw CameraHttpException(response.status.value)
        response.readRawBytes()
    }

    /** Any other request, for cameras' web and SOAP APIs; the camera's answer whatever its status. */
    suspend fun request(method: HttpMethod, url: String, credentials: Credentials?, body: OutgoingContent? = null): HttpReply = reaching {
        val response = clients.of(credentials).request(url) {
            this.method = method
            if (body != null) setBody(body)
        }
        HttpReply(response.status.value, response.bodyAsText())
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
    }
}

internal class HttpReply(val status: Int, val body: String) {
    val isSuccess: Boolean get() = status in 200..299
}

internal class CameraHttpException(val status: Int) : Exception("HTTP $status")

/** No word from the camera. Says nothing of the address, which can hold a sign-in. */
internal class CameraUnreachableException(cause: Throwable) : Exception("Couldn't reach the camera: ${cause.message}", cause)
