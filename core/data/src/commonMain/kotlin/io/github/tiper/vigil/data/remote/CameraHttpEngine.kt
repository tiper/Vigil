package io.github.tiper.vigil.data.remote

import io.github.tiper.vigil.data.network.causes
import io.ktor.client.engine.HttpClientEngine

/**
 * The engine for HTTPS to cameras. With a [certificate], the SHA-256 of one in hex, it accepts that
 * one and no other, on any name, as a certificate the user chose needn't have the camera's. Without
 * one it goes by what the device trusts. A certificate the device doesn't trust, or that isn't the
 * one given, is reported with what the camera showed, through [refusedCertificate]; one turned down
 * only for not having the camera's name isn't. `null` where the platform can't choose what to
 * trust: its own is used.
 */
internal expect fun cameraHttpEngine(certificate: String?): HttpClientEngine?

/** An error for a certificate that was turned down, which says what the camera showed. */
internal interface RefusedCertificate {
    /** The SHA-256 of the camera's certificate, in hex. */
    val certificate: String
}

/** What the camera showed when its certificate was turned down, from this error or one it wraps. */
internal fun Throwable.refusedCertificate(): String? =
    causes().filterIsInstance<RefusedCertificate>().firstOrNull()?.certificate
