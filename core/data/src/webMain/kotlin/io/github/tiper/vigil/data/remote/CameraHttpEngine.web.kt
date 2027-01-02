package io.github.tiper.vigil.data.remote

import io.ktor.client.engine.HttpClientEngine

/** A browser decides on certificates itself, and lets no page choose. */
internal actual fun cameraHttpEngine(certificate: String?): HttpClientEngine? = null
