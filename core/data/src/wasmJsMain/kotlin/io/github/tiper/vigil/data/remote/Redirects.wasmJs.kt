package io.github.tiper.vigil.data.remote

import io.ktor.client.fetchOptions
import io.ktor.client.request.HttpRequestBuilder

internal actual fun HttpRequestBuilder.refuseRedirects() = fetchOptions { redirect = "error".toJsString() }
