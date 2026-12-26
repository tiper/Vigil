package io.github.tiper.vigil.data.local

import dev.zacsweers.metro.Inject
import io.github.tiper.vigil.data.platform.IoDispatcher
import io.github.tiper.vigil.data.platform.KeyValueStore
import io.github.tiper.vigil.data.platform.Secret
import io.github.tiper.vigil.data.platform.SecretStore
import io.github.tiper.vigil.data.platform.read
import io.github.tiper.vigil.data.sync.SyncStamp
import io.github.tiper.vigil.domain.catching
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.decodeFromJsonElement

/** The cameras and the sync stamps of their records, which are always written together. */
internal class StoredCameras(val cameras: List<CameraEntity>, val stamps: Map<String, SyncStamp>)

/**
 * Camera list persisted as JSON together with its sync stamps, in one file so that a crash
 * can't leave an edit without its stamp. Passwords are kept apart in the [SecretStore].
 *
 * Entities returned by [read] carry their password; [write] strips it before serialising.
 * Older versions wrote the list alone and the stamps to a file of their own; that's still read,
 * and goes with the next write.
 */
@Inject
internal class CameraLocalDataSource(
    private val store: KeyValueStore,
    private val secrets: SecretStore,
    private val json: Json,
    @param:IoDispatcher private val ioDispatcher: CoroutineDispatcher,
) {
    /**
     * What the secret store holds, as far as known and where not [unsettled]; `null` also for one it wouldn't
     * open. Saving one camera then doesn't encrypt them all again.
     */
    private val saved = HashMap<String, String?>()

    /** What the secret store should hold where an undo or a deletion failed, until a later write [settle]s it. */
    private val unsettled = HashMap<String, Secret>()

    /** Whether the stamps were read from the older file of their own, to delete once written here. */
    private var olderStamps = false

    suspend fun read(): StoredCameras = withContext(ioDispatcher) {
        val (stored, stamps) = stored()
        val cameras = stored
            .map { camera -> async { camera.copy(password = camera.password ?: secrets.read(passwordKey(camera.id))).withCredentialsOutOfUrls() } }
            .awaitAll()
        // Older versions kept passwords in the JSON file, some of them in the addresses or a name; move them into the secret store.
        val exposed = stored.any { it.password != null } || stored.zip(cameras).any { (old, new) -> old.name != new.name || old.group != new.group || old.url != new.url || old.previewUrl != new.previewUrl }
        // One that couldn't be read isn't one to erase along the way.
        cameras.forEach { if (it.password == null) saved[it.id] = null }
        if (exposed) {
            // On a full disk they still show, and move the next time.
            catching { persist(cameras, stamps) }
        } else {
            cameras.forEach { saved[it.id] = it.password }
        }
        StoredCameras(cameras, stamps)
    }

    /** Writes over what [read] gave, which the repository always asks for first: its passwords are the ones known here. */
    suspend fun write(cameras: List<CameraEntity>, stamps: Map<String, SyncStamp>) = withContext(ioDispatcher) {
        persist(cameras, stamps)
    }

    /** What's in the file. One that can't be read is kept aside, since it can't be allowed to stop the app from opening. */
    private suspend fun stored(): CameraFile {
        val text = store.read(KEY) ?: return CameraFile(emptyList(), olderStamps())
        return try {
            val element = json.parseToJsonElement(text)
            if (element is JsonArray) {
                CameraFile(json.decodeFromJsonElement<List<CameraEntity>>(element), olderStamps())
            } else {
                // Its stamps are in here: an older file left by a crash before it was deleted is stale.
                json.decodeFromJsonElement(CameraFile.serializer(), element).also { store.delete(OLDER_STAMPS) }
            }
        } catch (_: SerializationException) {
            store.write("$KEY.unreadable", text)
            store.delete(KEY)
            // Any stamps of their own still go with the next write, removals included.
            CameraFile(emptyList(), olderStamps())
        }
    }

    /** The stamps as older versions kept them, in a file of their own. */
    private suspend fun olderStamps(): Map<String, SyncStamp> {
        val text = store.read(OLDER_STAMPS) ?: return emptyMap()
        olderStamps = true
        return runCatching { json.decodeFromString<Map<String, SyncStamp>>(text) }.getOrNull().orEmpty()
    }

    /**
     * Passwords change before the list, and are put back if it can't be written. A removed camera's goes only
     * once the list is saved without it, so that a failure doesn't cost a camera its password.
     */
    private suspend fun persist(cameras: List<CameraEntity>, stamps: Map<String, SyncStamp>) {
        // A password that couldn't be read comes back empty, which mustn't erase it.
        val changed = cameras.filterNot { it.id in saved && saved[it.id].orEmpty() == it.password.orEmpty() }
        val before = HashMap<String, Secret>()
        try {
            for (camera in changed) {
                before[camera.id] = unsettled[camera.id] ?: saved[camera.id]?.let(Secret::Found) ?: secrets.lookUp(passwordKey(camera.id))
                put(camera.id, camera.password)
            }
            store.write(KEY, json.encodeToString(CameraFile.serializer(), CameraFile(cameras.map { it.copy(password = null) }, stamps)))
        } catch (e: Throwable) {
            settle(unsettled + before)
            throw e
        }
        for (camera in changed) {
            saved[camera.id] = camera.password
            unsettled -= camera.id
        }
        for (id in saved.keys + unsettled.keys - cameras.mapTo(HashSet()) { it.id }) {
            saved -= id
            unsettled[id] = Secret.Missing
        }
        // The list is saved by now, so what fails from here on isn't a failure to save it.
        settle(unsettled.toMap())
        if (olderStamps) catching {
            store.delete(OLDER_STAMPS)
            olderStamps = false
        }
    }

    /** Makes the secret store hold what it [should], as far as it lets that be done now. */
    private suspend fun settle(should: Map<String, Secret>) {
        for ((id, secret) in should) {
            // What it was isn't known, and the write may not have touched it.
            if (secret == Secret.Unreadable) continue
            val password = (secret as? Secret.Found)?.value
            runCatching {
                if (secrets.lookUp(passwordKey(id)) != secret) put(id, password)
            }.onSuccess {
                unsettled -= id
                // Known from here on, so that it goes if its camera does.
                if (password != null && id !in saved) saved[id] = password
            }.onFailure {
                unsettled[id] = secret
            }
        }
    }

    private suspend fun put(cameraId: String, password: String?) {
        if (password.isNullOrEmpty()) secrets.delete(passwordKey(cameraId)) else secrets.write(passwordKey(cameraId), password)
    }

    private fun passwordKey(cameraId: String) = "camera.$cameraId.password"

    @Serializable
    private data class CameraFile(val cameras: List<CameraEntity>, val stamps: Map<String, SyncStamp> = emptyMap())

    private companion object {
        const val KEY = "cameras.json"
        const val OLDER_STAMPS = "sync-stamps.json"
    }
}
