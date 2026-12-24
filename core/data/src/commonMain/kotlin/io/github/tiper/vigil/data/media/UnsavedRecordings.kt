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

    /** The ids of those that couldn't be saved, and their sizes. */
    private val kept = MutableStateFlow<Map<String, Long>>(emptyMap())

    private val loading = Mutex()
    private var loaded = false

    /** Held while one is saved or deleted, so that none is saved twice at once. */
    private val saving = Mutex()

    override fun observeSize(): Flow<Long> = flow {
        load()
        emitAll(kept.map { it.values.sum() })
    }

    /** A place for a new recording. */
    suspend fun create(): Draft {
        load()
        return Draft("${Clock.System.now().toEpochMilliseconds()}-${Random.nextLong().toULong()}")
    }

    fun freeSpace(): Long = library.freeSpace(root.toString())

    /** Finds what earlier runs kept, once, and deletes what's left of recordings they died in the middle of. */
    private suspend fun load() = withContext(io) {
        loading.withLock {
            if (loaded || !library.supportsRecording) return@withLock
            SystemFileSystem.createDirectories(root)
            library.keepOutOfBackups(root.toString())
            // Another Vigil's recording that's still going looks just like one that was cut off.
            catching {
                library.ifAlone(root.toString()) {
                    val files = SystemFileSystem.list(root)
                    val whole = files.groupBy { it.name.substringBeforeLast('.') }
                        .filter { (id, parts) -> recordedAt(id) != null && parts.map { it.name }.containsAll(listOf(id + SAMPLES, id + HEADER)) }
                    kept.value = whole.mapValues { (id, _) -> size(id) }
                    (files - whole.values.flatten().toSet()).forEach { catching { SystemFileSystem.delete(it) } }
                }
            }
            loaded = true
        }
    }

    override suspend fun retry(): Retried = withContext(io) {
        load()
        val saved = ArrayList<SavedMedia>()
        var lost = 0
        for ((id, size) in kept.value) saving.withLock {
            if (id !in kept.value) return@withLock
            catching {
                check(library.freeSpace() >= size + SPACE_MARGIN) { "No room to save a recording" }
                saved += save(id)
            }.onFailure {
                if (recordedAt(id)!! > Clock.System.now() - KEPT_FOR) return@onFailure
                delete(id)
                lost++
            }
        }
        Retried(saved, kept.value.size, lost)
    }

    override suspend fun deleteAll() = withContext(io) {
        load()
        saving.withLock { kept.value.keys.forEach(::delete) }
    }

    private suspend fun save(id: String): SavedMedia {
        val media = SystemFileSystem.source(file(id, HEADER)).buffered().use { header ->
            val name = header.readString(header.readInt().toLong())
            val location = library.findVideo(name, size(id) - Int.SIZE_BYTES - name.encodeToByteArray().size) ?: library.saveVideo(name, MOVIE) { out ->
                out.append(header)
                SystemFileSystem.source(file(id, SAMPLES)).use(out::append)
            }
            SavedMedia(name, location)
        }
        delete(id)
        return media
    }

    private fun delete(id: String) {
        // The header first: samples without one are never saved again.
        SystemFileSystem.delete(file(id, HEADER), mustExist = false)
        SystemFileSystem.delete(file(id, SAMPLES), mustExist = false)
        kept.update { it - id }
    }

    private fun file(id: String, extension: String) = Path(root, id + extension)

    private fun size(id: String): Long = listOf(HEADER, SAMPLES).sumOf { SystemFileSystem.metadataOrNull(file(id, it))?.size ?: 0 }

    private fun recordedAt(id: String): Instant? = id.substringBefore('-').toLongOrNull()?.let(Instant::fromEpochMilliseconds)

    /** A recording being made. */
    inner class Draft(private val id: String) {
        val samples: Scratch = library.createScratch(file(id, SAMPLES))

        /**
         * Saves it as a video called [name], once [samples] is complete and with the header [writeHeader] gives.
         *
         * @throws RecordingKeptException if it couldn't be but is kept, for [retry].
         */
        suspend fun save(name: String, writeHeader: (RawSink) -> Unit): SavedMedia = saving.withLock {
            val header = writeFile(root, id + PART) { out ->
                out.buffered().run {
                    writeInt(name.encodeToByteArray().size)
                    writeString(name)
                    flush()
                }
                writeHeader(out)
            }
            moveOver(header, file(id, HEADER))
            catching { save(id) }.getOrElse {
                kept.update { all -> all + (id to size(id)) }
                throw RecordingKeptException(it)
            }
        }

        /** Deletes what there is of it, unless [save] kept it. */
        fun discard() {
            if (!SystemFileSystem.exists(file(id, HEADER))) samples.delete()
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
