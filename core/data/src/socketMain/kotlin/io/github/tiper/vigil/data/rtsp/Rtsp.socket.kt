package io.github.tiper.vigil.data.rtsp

import io.github.tiper.vigil.rtsp.RtspConnector
import kotlinx.coroutines.CoroutineDispatcher

internal actual fun rtspConnector(dispatcher: CoroutineDispatcher): RtspConnector? = KtorRtspConnector(dispatcher)

internal actual val playsRtsp: Boolean = true
