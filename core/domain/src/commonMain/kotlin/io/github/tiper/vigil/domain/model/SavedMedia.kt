package io.github.tiper.vigil.domain.model

/** A snapshot or recording written to the device. */
data class SavedMedia(val fileName: String, val location: MediaLocation)

/** Where a saved file went, for telling the user. */
sealed interface MediaLocation {
    /** A folder, e.g. `Pictures/Vigil` or an absolute path on desktop. */
    data class Folder(val path: String) : MediaLocation

    /** The system photo library (iOS Photos). */
    data object PhotoLibrary : MediaLocation

    /** The browser's downloads. */
    data object Downloads : MediaLocation

    /** The app's folder in the system file browser (iOS Files › Vigil). */
    data class AppFiles(val subfolder: String) : MediaLocation
}
