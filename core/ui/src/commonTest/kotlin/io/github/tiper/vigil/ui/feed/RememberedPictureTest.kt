package io.github.tiper.vigil.ui.feed

import kotlin.test.Test
import kotlin.test.assertEquals

class RememberedPictureTest {
    @Test
    fun aTileRemembersItsPictureNoLargerThanItShowsIt() {
        assertEquals(900, rememberedSide(drawn = 900))
    }

    @Test
    fun aFullScreenPictureStopsAtWhatTheMemoryKeeps() {
        assertEquals(PictureMemory.LONGEST_SIDE, rememberedSide(drawn = 2400))
    }

    @Test
    fun aPictureNotLaidOutYetIsKeptAtTheMost() {
        assertEquals(PictureMemory.LONGEST_SIDE, rememberedSide(drawn = 0))
    }

    @Test
    fun aSmallTileStillRemembersEnoughToOpenFullScreen() {
        assertEquals(640, rememberedSide(drawn = 320))
    }
}
