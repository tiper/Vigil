package io.github.tiper.vigil.data

actual abstract class PlatformContext {
    /** The only instance: nothing platform-specific is needed here. */
    data object None : PlatformContext()
}
