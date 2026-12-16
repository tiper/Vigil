package io.github.tiper.vigil.data.network

import io.github.tiper.vigil.domain.model.FeedFailure

/** Browsers keep why a request failed to themselves, so that pages can't map the network they're on. */
internal actual fun Throwable.platformConnectFailure(): FeedFailure? = null

internal actual fun interfaceAddresses(): List<InterfaceAddress> = emptyList()
