package io.github.tiper.vigil.data.media

import io.github.tiper.vigil.domain.service.VideoSound
import kotlin.test.Test
import kotlin.test.assertEquals

class VideoPlayerTest {
    private val told = mutableListOf<String>()
    private val player = VideoPlayer(
        onClosed = { told += "closed" },
        sound = object : VideoSound {
            override fun begin() {
                told += "begin"
            }

            override fun end() {
                told += "end"
            }
        },
    )

    @Test
    fun holdsTheSoundFromBeforeItShowsUntilItHasGone() {
        player.viewWillAppear(false)
        player.viewDidAppear(false)
        player.viewWillDisappear(false)
        player.viewDidDisappear(false)
        assertEquals(listOf("begin", "closed", "end"), told)
    }

    @Test
    fun aSwipeToCloseThatsLetGoBeginsNothingNew() {
        player.viewWillAppear(false)
        player.viewWillDisappear(false)
        player.viewWillAppear(false)
        player.viewWillDisappear(false)
        player.viewDidDisappear(false)
        assertEquals(listOf("begin", "closed", "closed", "end"), told)
    }
}
