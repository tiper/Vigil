package io.github.tiper.vigil.data.sync

import dev.zacsweers.metro.Inject
import io.github.tiper.vigil.data.platform.IoDispatcher
import io.github.tiper.vigil.data.platform.KeyValueStore
import io.github.tiper.vigil.data.platform.SecretStore
import io.github.tiper.vigil.data.platform.read
import io.github.tiper.vigil.sync.SyncGroup
import io.github.tiper.vigil.sync.SyncSettings
import kotlin.io.encoding.Base64
import kotlin.uuid.Uuid
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** When, and on which device, a synced record last changed. */
@Serializable
internal data class SyncStamp(val updatedAt: Long, val deviceId: String, val removed: Boolean = false)

/** This device as other devices see it. */
@Serializable
internal data class SyncIdentity(val id: String, val name: String? = null)

/**
 * What sync keeps on this device: the device's identity, and the group key, which goes in the
 * [SecretStore] like camera passwords. Each record's [SyncStamp] is kept with the cameras.
 */
@Inject
internal class SyncLocalDataSource(
    private val store: KeyValueStore,
    private val secrets: SecretStore,
    private val json: Json,
    @param:IoDispatcher private val ioDispatcher: CoroutineDispatcher,
) : SyncSettings {
    /** This device's identity, made up the first time. */
    suspend fun identity(): SyncIdentity = withContext(ioDispatcher) {
        store.read(IDENTITY)?.let { runCatching { json.decodeFromString<SyncIdentity>(it) }.getOrNull() }
            ?: SyncIdentity(Uuid.random().toString()).also { store.write(IDENTITY, json.encodeToString(it)) }
    }

    suspend fun rename(name: String) = withContext(ioDispatcher) {
        store.write(IDENTITY, json.encodeToString(identity().copy(name = name.takeIf { it.isNotBlank() })))
    }

    override suspend fun group(): SyncGroup? = withContext(ioDispatcher) {
        secrets.read(GROUP_KEY)
            ?.let { runCatching { Base64.decode(it) }.getOrNull() }
            ?.takeIf { it.size == SyncGroup.KEY_SIZE }
            ?.let(::SyncGroup)
    }

    override suspend fun setGroup(group: SyncGroup?) = withContext(ioDispatcher) {
        if (group == null) secrets.delete(GROUP_KEY) else secrets.write(GROUP_KEY, Base64.encode(group.key))
    }

    private companion object {
        const val IDENTITY = "sync-device.json"
        const val GROUP_KEY = "sync.group-key"
    }
}
