package io.github.tiper.vigil.data.repository

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject
import io.github.tiper.vigil.data.platform.KeyValueStore
import io.github.tiper.vigil.domain.model.CameraModel
import io.github.tiper.vigil.domain.model.StreamPaths
import io.github.tiper.vigil.domain.repository.LearnedStreamPathsRepository
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** Keeps learned paths in the app's own storage, a few per model: they hold no address or sign-in. */
@Inject
@ContributesBinding(AppScope::class)
internal class DefaultLearnedStreamPathsRepository(private val store: KeyValueStore, private val json: Json) : LearnedStreamPathsRepository {
    private val writing = Mutex()

    override suspend fun learned(camera: CameraModel): List<StreamPaths> =
        camera.key?.let { read()[it] }.orEmpty().map { StreamPaths(it.main, it.sub, it.port) }

    override suspend fun learn(camera: CameraModel, paths: StreamPaths) {
        val key = camera.key ?: return
        writing.withLock {
            val all = read()
            val entry = Entry(paths.main, paths.sub, paths.port)
            val kept = (listOf(entry) + all[key].orEmpty().filter { it != entry }).take(PER_MODEL)
            store.write(KEY, json.encodeToString(all + (key to kept)))
        }
    }

    private suspend fun read(): Map<String, List<Entry>> =
        store.read(KEY)?.let { runCatching { json.decodeFromString<Map<String, List<Entry>>>(it) }.getOrNull() }.orEmpty()

    /** The same for every camera of a model, however its firmware writes the name. */
    private val CameraModel.key: String?
        get() = model?.takeIf { isKnown }?.let { "${manufacturer.normal()}|${it.normal()}" }

    private fun String.normal() = filter(Char::isLetterOrDigit).lowercase()

    @Serializable
    private data class Entry(val main: String, val sub: String? = null, val port: Int? = null)

    private companion object {
        const val KEY = "stream-paths.json"

        /** A camera rarely has more than one way to be found; more are kept for one updated since. */
        const val PER_MODEL = 3
    }
}
