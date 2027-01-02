package io.github.tiper.vigil.data.media

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import io.github.tiper.vigil.data.StorageLocation
import io.github.tiper.vigil.data.platform.IoDispatcher
import io.github.tiper.vigil.data.platform.moveOver
import io.github.tiper.vigil.domain.catching
import io.github.tiper.vigil.domain.model.SavedMedia
import io.github.tiper.vigil.domain.repository.RecordingKeptException
import io.github.tiper.vigil.domain.repository.UnsavedRecordingRepository
import io.github.tiper.vigil.domain.repository.UnsavedRecordingRepository.Retried
import kotlin.random.Random
import kotlin.time.Clock
import kotlin.time.Duration.Companion.days
import kotlin.time.ExperimentalTime
import kotlin.time.Instant
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.io.IOException
import kotlinx.io.RawSink
import kotlinx.io.RawSource
import kotlinx.io.buffered
import kotlinx.io.files.Path
import kotlinx.io.files.SystemFileSystem
import kotlinx.io.readString
import kotlinx.io.writeString

/**
 * Recordings that aren't among the user's videos yet, in a folder of Vigil's own. Each is a file
 * of [SAMPLES], and once it has ended one of [HEADER] too, with the movie's name and all of the
 * movie that goes before the samples. With both, it can be saved at any time.
 */
@OptIn(ExperimentalTime::class)
@Inject
@SingleIn(AppScope::class)
internal class UnsavedRecordings(
    location: StorageLocation,
    private val library: MediaLibrary,
    @param:IoDispatcher private val io: CoroutineDispatcher,
) : UnsavedRecordingRepository {
    /** Only made where there's recording: a browser can't make a path at all. */
    private val root by lazy { Path(location.root, "unsaved") }

    /** The ids of those that couldn't be saved and haven't been deleted, and their sizes. */
    private val kept = MutableStateFlow<Map<String, Long>>(emptyMap())

    private val loading = Mutex()
    private var loaded = false

    /** The ids of this run's recordings until they're saved, deleted or discarded, so that one being saved isn't taken for another Vigil's. */
    private val own = MutableStateFlow<Set<String>>(emptySet())

    /** The ids of this run's recordings made before the folder could be listed, which [load] leaves to them. Guarded by [loading]. */
    private val drafts = HashSet<String>()

    /** Held while one is saved or deleted, so that none is saved twice at once. */
    private val saving = Mutex()

    override fun observeSize(): Flow<Long> = flow {
        // A full disk can have no room for the folder. Nothing is kept then, and there's other footage to show and delete.
        catching { load() }
        emitAll(kept.map { it.values.sum() })
    }

    /**
     * Those of another Vigil sharing the folder count too, kept or still being saved, whichever started first: this one only
     * looks at them, as they may still be going, but they take room all the same. This Vigil's own count once kept.
     */
    override suspend fun sizeOnDisk(): Long = withContext(io) {
        catching { load() }
        val mine = kept.value
        val others = catching {
            val known = mine.keys + own.value
            listFolder(root).map { it.name }.filter { it.endsWith(HEADER) }.map { it.removeSuffix(HEADER) }
                .filter { it !in known && SystemFileSystem.exists(file(it, SAMPLES)) }.sumOf(::size)
        }.getOrDefault(0)
        mine.values.sum() + others
    }

    /** A place for a new recording. */
    suspend fun create(): Draft {
        val id = "${Clock.System.now().toEpochMilliseconds()}-${Random.nextLong().toULong()}"
        own.update { it + id }
        load(draft = id)
        return Draft(id)
    }

    override suspend fun freeSpace(): Long = withContext(io) { library.freeSpace(root.toString()) }

    /**
     * Finds what earlier runs kept, once the folder can be listed, and deletes what's left of recordings they died in the middle of.
     *
     * @param draft the id of a recording this run is about to make, for it to leave alone.
     * @return why the folder couldn't be listed, if it couldn't: it's listed again the next time, and recording goes on meanwhile.
     */
    private suspend fun load(draft: String? = null): Throwable? = withContext(io) {
        loading.withLock {
            if (loaded || !library.supportsRecording) return@withLock null
            if (draft != null) drafts += draft
            SystemFileSystem.createDirectories(root)
            library.keepOutOfBackups(root.toString())
            var unlisted: Throwable? = null
            // Another Vigil's recording that's still going looks just like one that was cut off.
            catching {
                library.ifAlone(root.toString()) {
                    val files = catching { listFolder(root) }.getOrElse { unlisted = it; return@ifAlone }
                    kept.update { all ->
                        all + files.filter { it.name.endsWith(HEADER) }.map { it.name.removeSuffix(HEADER) }
                            .filter { it !in drafts && recordedAt(it) != null && SystemFileSystem.exists(file(it, SAMPLES)) }
                            .associateWith(::size)
                    }
                    files.filter { it.name.substringBeforeLast('.').let { id -> id !in kept.value && id !in drafts } }
                        .forEach { catching { SystemFileSystem.delete(it) } }
                }
            }
            loaded = unlisted == null
            // Once it's listed, it isn't listed again.
            if (loaded) drafts.clear()
            unlisted
        }
    }

    override suspend fun retry(): Retried = withContext(io) {
        load()
        val saved = ArrayList<SavedMedia>()
        var stillKept = 0
        var lost = 0
        for (id in kept.value.keys) saving.withLock {
            if (id !in kept.value) return@withLock
            if (!canBeSaved(id)) {
                catching { delete(id) }
                return@withLock
            }
            catching { saved += save(id, again = true) }.onFailure {
                if (recordedAt(id)!! <= Clock.System.now() - KEPT_FOR) catching { delete(id) }
                if (canBeSaved(id)) stillKept++ else lost++
            }
        }
        Retried(saved, stillKept, lost)
    }

    override suspend fun deleteAll(): Unit = withContext(io) {
        val unlisted = catching { load() }.getOrNull()
        // One that can't be deleted doesn't keep the others.
        val deleted = saving.withLock { kept.value.keys.map { catching { delete(it) } } }
        // Those in a folder that can't be listed are still there.
        val failures = deleted.mapNotNull { it.exceptionOrNull() } + listOfNotNull(unlisted?.let { IOException("Can't list $root", it) })
        failures.firstOrNull()?.let { failed ->
            failures.drop(1).forEach(failed::addSuppressed)
            throw failed
        }
    }

    /** @param again it may already be saved, by a Vigil that died before deleting what it was made from. */
    private suspend fun save(id: String, again: Boolean): SavedMedia {
        val media = SystemFileSystem.source(file(id, HEADER)).buffered().use { header ->
            val name = header.readString(header.readInt().toLong())
            val bytes = size(id) - Int.SIZE_BYTES - name.encodeToByteArray().size
            // Looked for first: with it there no room is needed, and writing it again could lose it.
            val found = if (again) library.findVideo(name, bytes) else null
            if (again && found == null) check(library.freeSpace() >= bytes + SPACE_MARGIN) { "No room to save a recording" }
            val location = found ?: library.saveVideo(name, MOVIE) { out ->
                out.append(header)
                SystemFileSystem.source(file(id, SAMPLES)).use(out::append)
            }
            SavedMedia(name, location)
        }
        // It's saved all the same if this fails, and found the next time.
        catching { delete(id) }
        return media
    }

    private fun delete(id: String) {
        // The header first: samples without one are never saved again.
        SystemFileSystem.delete(file(id, HEADER), mustExist = false)
        SystemFileSystem.delete(file(id, SAMPLES), mustExist = false)
        kept.update { it - id }
        own.update { it - id }
    }

    /** Whether it has its header: not while it's being recorded, nor once [delete] has taken that. */
    private fun canBeSaved(id: String) = SystemFileSystem.exists(file(id, HEADER))

    private fun file(id: String, extension: String) = Path(root, id + extension)

    private fun size(id: String): Long = listOf(HEADER, SAMPLES).sumOf { SystemFileSystem.metadataOrNull(file(id, it))?.size ?: 0 }

    private fun recordedAt(id: String): Instant? = id.substringBefore('-').toLongOrNull()?.let(Instant::fromEpochMilliseconds)

    /** A recording being made. */
    inner class Draft(private val id: String) {
        val samples: Scratch = library.createScratch(file(id, SAMPLES))

        /**
         * Saves it as a video called [name], once [samples] is complete and with the header [writeHeader] gives, which may be asked for twice.
         *
         * @throws RecordingKeptException if it couldn't be but is kept, for [retry].
         */
        suspend fun save(name: String, writeHeader: (RawSink) -> Unit): SavedMedia {
            try {
                // Without waiting for others to be saved: from here on, it outlives Vigil.
                val header = writeFile(root, id + PART) { out ->
                    out.buffered().run {
                        writeInt(name.encodeToByteArray().size)
                        writeString(name)
                        flush()
                    }
                    writeHeader(out)
                }
                moveOver(header, file(id, HEADER))
            } catch (e: Exception) {
                // No room to keep it here, say, but there may be where videos go.
                catching { SystemFileSystem.delete(file(id, PART), mustExist = false) }
                return try {
                    SavedMedia(name, library.saveVideo(name, MOVIE) { out -> writeHeader(out); samples.source().use(out::append) })
                } catch (saving: Exception) {
                    saving.addSuppressed(e)
                    throw saving
                }
            }
            return saving.withLock {
                catching { save(id, again = false) }.getOrElse {
                    kept.update { all -> all + (id to size(id)) }
                    throw RecordingKeptException(name, it)
                }
            }
        }

        /** Deletes what there is of it, unless [save] kept it. */
        fun discard() {
            if (!canBeSaved(id)) samples.delete()
            // Kept, it's in [kept]; otherwise it has no header, which is all that's counted.
            own.update { it - id }
        }
    }

    companion object {
        private const val SAMPLES = ".samples"
        private const val HEADER = ".header"

        /** A header still being written. */
        private const val PART = ".part"

        private val KEPT_FOR = 7.days

        /** What has to stay free once a recording is saved. */
        const val SPACE_MARGIN = 64L * 1024 * 1024
    }
}

/** Adds all of [source]. */
internal fun RawSink.append(source: RawSource) {
    val sink = buffered()
    sink.transferFrom(source)
    sink.flush()
}
