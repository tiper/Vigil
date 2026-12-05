package io.github.tiper.vigil.data.platform

import io.github.tiper.vigil.data.StorageLocation

/** Minimal persistent string storage; the platform decides where the bytes live. */
internal interface KeyValueStore {
    suspend fun read(key: String): String?

    suspend fun write(key: String, value: String)

    suspend fun delete(key: String)
}

internal expect fun createKeyValueStore(location: StorageLocation): KeyValueStore
