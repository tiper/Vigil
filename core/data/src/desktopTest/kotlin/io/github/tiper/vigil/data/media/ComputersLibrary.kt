package io.github.tiper.vigil.data.media

import io.github.tiper.vigil.data.PlatformContext
import io.github.tiper.vigil.domain.service.VideoSound
import java.io.File

/** The computer's own library, with [home] as the home folder. */
internal fun computersLibrary(home: File): MediaLibrary {
    val before = System.setProperty("user.home", home.path)
    return try {
        createMediaLibrary(object : PlatformContext() {}, onVideoClosed = {}, VideoSound.Separate)
    } finally {
        System.setProperty("user.home", before)
    }
}
