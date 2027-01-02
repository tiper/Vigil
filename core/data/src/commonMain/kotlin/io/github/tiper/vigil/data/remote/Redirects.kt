package io.github.tiper.vigil.data.remote

import io.ktor.client.request.HttpRequestBuilder

/**
 * Fails a POST the camera answers with a redirect, instead of following it. Browsers follow a 307
 * or 308 on their own, body and all, to whichever host it names.
 */
internal expect fun HttpRequestBuilder.refuseRedirects()
