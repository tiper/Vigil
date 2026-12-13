package io.github.tiper.vigil.ui.feed

import io.github.tiper.vigil.domain.model.FeedFailure
import kotlin.test.Test
import kotlin.test.assertEquals

class FeedUiStateTest {
    @Test
    fun aPictureThatStoppedOnAnOpenConnectionHasStalled() {
        assertEquals(FeedStatus.Stalled, FeedUiState(FeedContent.Video, stalled = true).status)
    }

    @Test
    fun aStalledPictureWhoseConnectionFailedIsReconnecting() {
        assertEquals(FeedStatus.Reconnecting, FeedUiState(FeedContent.Video, stalled = true, failure = FeedFailure.Dropped).status)
    }

    @Test
    fun withoutAPictureThereIsNothingToHaveStalled() {
        assertEquals(FeedStatus.Connecting, FeedUiState(stalled = true).status)
    }

    @Test
    fun aNewPictureIsLiveAgain() {
        assertEquals(FeedStatus.Live, FeedUiState(FeedContent.Video).status)
    }
}
