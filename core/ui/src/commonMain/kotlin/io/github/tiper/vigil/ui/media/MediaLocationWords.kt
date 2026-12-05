package io.github.tiper.vigil.ui.media

import io.github.tiper.vigil.core.ui.resources.Res
import io.github.tiper.vigil.core.ui.resources.location_app_files
import io.github.tiper.vigil.core.ui.resources.location_downloads
import io.github.tiper.vigil.core.ui.resources.location_photos
import io.github.tiper.vigil.domain.model.MediaLocation
import org.jetbrains.compose.resources.getString

/** Where a saved file went, in the user's words. */
suspend fun describe(location: MediaLocation): String = when (location) {
    is MediaLocation.Folder -> location.path
    MediaLocation.PhotoLibrary -> getString(Res.string.location_photos)
    MediaLocation.Downloads -> getString(Res.string.location_downloads)
    is MediaLocation.AppFiles -> getString(Res.string.location_app_files, location.subfolder)
}
