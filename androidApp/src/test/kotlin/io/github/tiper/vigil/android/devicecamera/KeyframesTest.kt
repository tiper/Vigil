package io.github.tiper.vigil.android.devicecamera

import kotlin.test.Test
import kotlin.test.assertEquals

class KeyframesTest {
    /** The seconds at which a keyframe is asked for, of a minute's pictures at [rate] a second from an encoder that makes one when [makes] says. */
    private fun asked(rate: Int, makes: (picture: Int, asked: Boolean) -> Boolean): List<Int> {
        val keyframes = Keyframes()
        var asked = false
        return (0 until 60 * rate).filter { picture ->
            asked = keyframes.late(START + picture * 1_000_000L / rate, keyframe = makes(picture, asked))
            asked
        }.map { it / rate }
    }

    @Test
    fun anEncoderThatMakesOnlyTheFirstIsAskedForTheRest() {
        assertEquals((4..56 step 4).toList(), asked(rate = 15) { picture, asked -> picture == 0 || asked })
    }

    @Test
    fun oneThatDoesntAnswerIsAskedAgainButNotForEveryPicture() {
        assertEquals((4..56 step 4).toList(), asked(rate = 15) { picture, _ -> picture == 0 })
    }

    @Test
    fun oneThatMakesThemItselfIsLeftAlone() {
        assertEquals(emptyList(), asked(rate = 15) { picture, _ -> picture % 30 == 0 })
        // Set up for 30 a second and counting on that, while the dark makes them 17.
        assertEquals(emptyList(), asked(rate = 17) { picture, _ -> picture % 60 == 0 })
    }

    private companion object {
        /** Cameras count from when the phone started. */
        const val START = 136_509_250_480L
    }
}
