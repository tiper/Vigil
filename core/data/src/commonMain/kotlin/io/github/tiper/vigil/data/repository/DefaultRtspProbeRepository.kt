package io.github.tiper.vigil.data.repository

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import io.github.tiper.vigil.data.network.connectFailure
import io.github.tiper.vigil.data.network.deviceAddresses
import io.github.tiper.vigil.data.network.otherNetwork
import io.github.tiper.vigil.data.platform.IoDispatcher
import io.github.tiper.vigil.data.rtsp.playsRtsp
import io.github.tiper.vigil.data.rtsp.tryOut
import io.github.tiper.vigil.domain.diagnostics.Diagnostics
import io.github.tiper.vigil.domain.model.Credentials
import io.github.tiper.vigil.domain.model.FeedFailure
import io.github.tiper.vigil.domain.model.RtspProbeResult
import io.github.tiper.vigil.domain.model.StreamTrial
import io.github.tiper.vigil.domain.repository.RtspProbeRepository
import io.github.tiper.vigil.domain.service.KeyframeDecoder
import io.github.tiper.vigil.rtsp.RtspClient
import io.github.tiper.vigil.rtsp.RtspConnector
import io.github.tiper.vigil.rtsp.RtspProbe
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.withContext

@Inject
@SingleIn(AppScope::class)
@ContributesBinding(AppScope::class)
internal class DefaultRtspProbeRepository(
    private val connector: RtspConnector?,
    @param:IoDispatcher private val ioDispatcher: CoroutineDispatcher,
    private val keyframes: KeyframeDecoder,
) : RtspProbeRepository {
    override val isSupported: Boolean get() = connector != null

    override val isPlayable: Boolean get() = playsRtsp

    override suspend fun probe(url: String, credentials: Credentials?): RtspProbeResult {
        val client = RtspClient(url, credentials?.username, credentials?.password, checkNotNull(connector), timeout = 5.seconds)
        return try {
            when (val probe = withContext(ioDispatcher) { client.probe() }) {
                is RtspProbe.Video -> RtspProbeResult.Video(probe.codec, probe.width, probe.height)
                RtspProbe.Unauthorized -> RtspProbeResult.Unauthorized
                is RtspProbe.NotFound -> when (probe.status) {
                    403 -> RtspProbeResult.Forbidden
                    453, 503 -> RtspProbeResult.Busy
                    else -> RtspProbeResult.NotFound
                }
            }
        } catch (e: TimeoutCancellationException) {
            unreachable(url, "The camera didn't answer", FeedFailure.Unreachable)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            unreachable(url, e.message ?: e::class.simpleName.orEmpty(), e.connectFailure() ?: FeedFailure.Unreachable)
        }
    }

    override suspend fun tryOut(url: String, credentials: Credentials?): StreamTrial? {
        // Shorter than the wait for a first picture, so that only a camera that's there runs that out.
        val client = RtspClient(url, credentials?.username, credentials?.password, checkNotNull(connector), timeout = 8.seconds)
        return withContext(ioDispatcher) { client.tryOut(keyframes) }
            .also { if (it !is StreamTrial.Played) Diagnostics.note("probe", "A stream didn't play: $it") }
    }

    private fun unreachable(url: String, reason: String, failure: FeedFailure): RtspProbeResult {
        val network = failure.otherNetwork(url)
        Diagnostics.note("probe", "$failure: $reason" + (network?.let { "; the camera is on $it, this device on ${deviceAddresses()}" } ?: ""))
        return RtspProbeResult.Unreachable(reason, failure, network)
    }
}
