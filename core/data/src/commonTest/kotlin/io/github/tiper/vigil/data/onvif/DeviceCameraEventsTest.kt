package io.github.tiper.vigil.data.onvif

import io.github.tiper.vigil.data.remote.AuthenticatedHttpClients
import io.github.tiper.vigil.data.remote.CameraHttpDataSource
import io.github.tiper.vigil.domain.model.Credentials
import io.github.tiper.vigil.domain.model.Detection
import io.github.tiper.vigil.rtsp.server.OnvifResponder
import io.github.tiper.vigil.rtsp.server.OnvifTime
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpStatusCode
import io.ktor.http.content.TextContent
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull

/** Vigil watching a phone that runs as a Vigil camera, through the phone's own ONVIF responder. */
class DeviceCameraEventsTest {
    private val responder = OnvifResponder(
        username = "viewer",
        password = "secret",
        uuid = "1234",
        name = "Nursery phone",
        streamUrl = { host -> "rtsp://$host:8554/camera" },
        servicePort = 8556,
        now = { OnvifTime(2026, 11, 14, 9, 30, 5) },
    )

    private val device = "http://10.0.0.7:8556/onvif/device_service"
    private val credentials = Credentials("viewer", "secret")

    private val client = OnvifClient(
        OnvifSoapClient(
            CameraHttpDataSource(
                AuthenticatedHttpClients(
                    HttpClient(
                        MockEngine { request ->
                            val answer = responder.answer((request.body as TextContent).text, "10.0.0.7", request.url.encodedPath)
                            respond(answer.body, HttpStatusCode.fromValue(answer.status))
                        },
                    ),
                ),
            ),
        ),
    )

    @Test
    fun aViewerLearnsThePhoneHearsSounds() = runTest {
        assertEquals(setOf(Detection.Sound), client.detectionKinds(device, credentials))
    }

    @Test
    fun aViewerIsToldWhenThePhoneHearsSomething() = runTest {
        val heard = withContext(Dispatchers.Default) {
            // Until the viewer has subscribed there's nobody to tell, so the phone keeps hearing.
            val crying = launch {
                while (true) {
                    responder.heard(true)
                    delay(100.milliseconds)
                }
            }
            try {
                withTimeout(10.seconds) { client.detections(device, credentials).first() }
            } finally {
                crying.cancel()
            }
        }
        assertEquals(Detection.Sound, heard)
    }

    @Test
    fun eachViewerIsToldOnlyOfSoundsAsLoudAsItCaresAbout() = runTest {
        suspend fun told(loudness: Float, quietest: Float?) = withContext(Dispatchers.Default) {
            val crying = launch {
                while (true) {
                    responder.heard(true, loudness)
                    delay(100.milliseconds)
                }
            }
            try {
                withTimeoutOrNull(3.seconds) { client.detections(device, credentials, quietest).first() }
            } finally {
                crying.cancel()
            }
        }
        assertNull(told(loudness = 8f, quietest = 14f))
        assertEquals(Detection.Sound, told(loudness = 20f, quietest = 14f))
        // A viewer that doesn't say hears everything.
        assertEquals(Detection.Sound, told(loudness = 8f, quietest = null))
    }
}
