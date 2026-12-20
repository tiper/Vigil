package io.github.tiper.vigil.data.repository

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject
import io.github.tiper.vigil.data.web.WebPtzClient
import io.github.tiper.vigil.domain.catching
import io.github.tiper.vigil.domain.model.Credentials
import io.github.tiper.vigil.domain.model.HTTPS_PORT
import io.github.tiper.vigil.domain.model.PtzPreset
import io.github.tiper.vigil.domain.model.PtzVelocity
import io.github.tiper.vigil.domain.model.WebPtz
import io.github.tiper.vigil.domain.model.WebPtzBrand
import io.github.tiper.vigil.domain.model.webUrl
import io.github.tiper.vigil.domain.repository.WebPtzRepository
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withTimeoutOrNull

@Inject
@ContributesBinding(AppScope::class)
internal class DefaultWebPtzRepository(private val client: WebPtzClient) : WebPtzRepository {

    override suspend fun move(ptz: WebPtz, credentials: Credentials?, velocity: PtzVelocity) = client.move(ptz, credentials, velocity)

    override suspend fun stop(ptz: WebPtz, credentials: Credentials?) = client.stop(ptz, credentials)

    override suspend fun presets(ptz: WebPtz, credentials: Credentials?): List<PtzPreset> = client.presets(ptz, credentials)

    override suspend fun goToPreset(ptz: WebPtz, credentials: Credentials?, preset: PtzPreset) = client.goToPreset(ptz, credentials, preset)

    override suspend fun find(host: String, port: Int?, secure: Boolean, credentials: Credentials?): WebPtz? = coroutineScope {
        // Every brand at once; the first in the list that answers wins.
        WebPtzBrand.entries
            .flatMap { brand -> (if (secure) listOf(port ?: HTTPS_PORT) else listOfNotNull(brand.port, port).distinct()).map { brand to it } }
            .map { (brand, port) ->
                val url = webUrl(host, port, secure)
                async { WebPtz(brand, url).takeIf { answers(brand, url, credentials) } }
            }
            .awaitAll()
            .firstNotNullOfOrNull { it }
    }

    private suspend fun answers(brand: WebPtzBrand, url: String, credentials: Credentials?): Boolean =
        catching { withTimeoutOrNull(PROBE_TIMEOUT) { client.answers(brand, url, credentials) } }.getOrNull() == true

    private companion object {
        val PROBE_TIMEOUT = 5.seconds
    }
}
