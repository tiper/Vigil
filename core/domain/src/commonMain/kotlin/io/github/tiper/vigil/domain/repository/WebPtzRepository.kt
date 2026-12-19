package io.github.tiper.vigil.domain.repository

import io.github.tiper.vigil.domain.model.Credentials
import io.github.tiper.vigil.domain.model.PtzPreset
import io.github.tiper.vigil.domain.model.PtzVelocity
import io.github.tiper.vigil.domain.model.WebPtz

/** Turns cameras through their own web interface, for those without ONVIF. */
interface WebPtzRepository {
    /** Starts a continuous move, as with ONVIF: until [stop]. */
    suspend fun move(ptz: WebPtz, credentials: Credentials?, velocity: PtzVelocity)

    suspend fun stop(ptz: WebPtz, credentials: Credentials?)

    suspend fun presets(ptz: WebPtz, credentials: Credentials?): List<PtzPreset>

    suspend fun goToPreset(ptz: WebPtz, credentials: Credentials?, preset: PtzPreset)

    /**
     * The web interface that answers on [host], trying each brand on its usual port and on [port],
     * where the camera's web pages may already be; `null` if none does. When [secure], only over
     * HTTPS, on [port] or HTTPS's own: the brands' usual ports are plain HTTP.
     */
    suspend fun find(host: String, port: Int?, secure: Boolean, credentials: Credentials?): WebPtz?
}
