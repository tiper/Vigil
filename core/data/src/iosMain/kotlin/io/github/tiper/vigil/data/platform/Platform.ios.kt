package io.github.tiper.vigil.data.platform

import io.github.tiper.vigil.data.StorageLocation
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO

internal actual val platformIoDispatcher: CoroutineDispatcher = Dispatchers.IO

internal actual fun createKeyValueStore(location: StorageLocation): KeyValueStore =
    FileKeyValueStore(location.root)

internal actual fun createPictureStore(location: StorageLocation): PictureStore =
    FilePictureStore(location.root + "/motion-events")
