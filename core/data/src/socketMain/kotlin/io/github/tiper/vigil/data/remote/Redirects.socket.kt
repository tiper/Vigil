package io.github.tiper.vigil.data.remote

import io.ktor.client.request.HttpRequestBuilder

/**
 * Nothing to do: OkHttp and Darwin are set by Ktor to leave redirects to its `HttpRedirect`, which
 * follows only GET and HEAD, so a POST's redirect comes back as the answer.
 */
internal actual fun HttpRequestBuilder.refuseRedirects() = Unit
