package io.github.tiper.vigil.android.devicecamera

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class MicrophoneTest {
    @Test
    fun streamsSoundOnOfferToSomeoneWatching() {
        val microphone = microphone(offered = true, watched = true, subscribed = false)

        assertEquals(Microphone(offered = true, streamed = true, alerts = false), microphone)
        assertTrue(microphone.inUse)
    }

    @Test
    fun staysOffWithSoundOnOfferAndNobodyWatching() {
        val microphone = microphone(offered = true, watched = false, subscribed = false)

        assertTrue(microphone.offered)
        assertFalse(microphone.inUse)
    }

    @Test
    fun neverStreamsSoundThatIsNotOffered() {
        val microphone = microphone(offered = false, watched = true, subscribed = false)

        assertFalse(microphone.streamed)
        assertFalse(microphone.inUse)
    }

    @Test
    fun listensForAlertsWithoutSoundOnOffer() {
        val microphone = microphone(offered = false, watched = false, subscribed = true)

        assertTrue(microphone.alerts)
        assertFalse(microphone.streamed)
        assertTrue(microphone.inUse)
    }

    @Test
    fun aViewerComingOrGoingWithoutSoundOnOfferChangesNothing() {
        assertEquals(
            microphone(offered = false, watched = false, subscribed = true),
            microphone(offered = false, watched = true, subscribed = true),
        )
    }
}
