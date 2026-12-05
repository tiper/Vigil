package io.github.tiper.vigil.data.platform

import io.github.tiper.vigil.data.StorageLocation
import kotlinx.browser.localStorage
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers

internal actual val platformIoDispatcher: CoroutineDispatcher = Dispatchers.Default

internal actual fun createKeyValueStore(location: StorageLocation): KeyValueStore =
    LocalStorageKeyValueStore(prefix = location.root)

private class LocalStorageKeyValueStore(private val prefix: String) : KeyValueStore {
    override suspend fun read(key: String): String? = localStorage.getItem("$prefix/$key")

    override suspend fun write(key: String, value: String) = localStorage.setItem("$prefix/$key", value)

    override suspend fun delete(key: String) = localStorage.removeItem("$prefix/$key")
}

internal actual fun createSecretStore(fallback: KeyValueStore): SecretStore = PlainSecretStore(fallback)

/** Browsers' storage holds a few megabytes at most, so pictures last until the page closes. */
internal actual fun createPictureStore(location: StorageLocation): PictureStore = object : PictureStore {
    private val pictures = HashMap<String, ByteArray>()

    override fun read(name: String): ByteArray? = pictures[name]

    override fun write(name: String, jpeg: ByteArray) {
        pictures[name] = jpeg
    }

    override fun delete(name: String) {
        pictures.remove(name)
    }

    override fun names(): List<String> = pictures.keys.toList()
}
