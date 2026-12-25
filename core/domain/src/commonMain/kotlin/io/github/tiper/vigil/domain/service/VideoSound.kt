package io.github.tiper.vigil.domain.service

/**
 * Told while a saved video plays over Vigil, on platforms where its sound shares the app's with the
 * cameras': theirs stops as it starts, which mustn't silence it.
 */
interface VideoSound {
    fun begin()

    fun end()

    /** Where a video's sound is its own. */
    object Separate : VideoSound {
        override fun begin() = Unit

        override fun end() = Unit
    }
}
