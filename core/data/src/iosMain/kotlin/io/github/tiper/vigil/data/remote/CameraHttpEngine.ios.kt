package io.github.tiper.vigil.data.remote

import io.ktor.client.engine.HttpClientEngine

/** Not yet on iOS: its HTTPS goes by what the device trusts. */
internal actual fun cameraHttpEngine(certificate: String?): HttpClientEngine? = null
