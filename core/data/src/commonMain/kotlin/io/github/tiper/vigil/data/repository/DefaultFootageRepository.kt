package io.github.tiper.vigil.data.repository

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import io.github.tiper.vigil.data.StorageLocation
import io.github.tiper.vigil.data.footage.FootageFile
import io.github.tiper.vigil.data.media.MediaLibrary
import io.github.tiper.vigil.data.media.listFolder
import io.github.tiper.vigil.data.platform.IoDispatcher
import io.github.tiper.vigil.data.platform.moveOver
import io.github.tiper.vigil.domain.catching
import io.github.tiper.vigil.domain.model.BackgroundRecording
import io.github.tiper.vigil.domain.model.CameraId
import io.github.tiper.vigil.domain.model.FootageItem
import io.github.tiper.vigil.domain.model.FootageSegment
import io.github.tiper.vigil.domain.repository.FootageRepository
import io.github.tiper.vigil.domain.repository.FootageWriter
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlin.time.ExperimentalTime
import kotlin.time.Instant
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.io.Buffer
import kotlinx.io.IOException
import kotlinx.io.RawSource
import kotlinx.io.Source
import kotlinx.io.buffered
import kotlinx.io.files.FileMetadata
import kotlinx.io.files.Path
import kotlinx.io.files.SystemFileSystem

/**
 * Footage as files in the app's own storage: a folder per camera, a file per segment, named by
 * when it starts and how long it lasts, so that listing them is all it takes to know what's there.
 * A segment being recorded ends in [PART] until it's finished; one left that way by a crash is
 * finished the next time footage is looked at.
 */
@OptIn(ExperimentalTime::class)
@Inject
@SingleIn(AppScope::class)
@ContributesBinding(AppScope::class)
internal class DefaultFootageRepository(
    location: StorageLocation,
    private val library: MediaLibrary,
    @param:IoDispatcher private val io: CoroutineDispatcher,
) : FootageRepository {
    /** Only made where footage is kept: a browser can't make a path at all. */
    private val root by lazy { Path(location.root, "footage") }

    private val segments = MutableStateFlow<List<FootageSegment>>(emptyList())

    /** Guards [files], [recording], [sought], each writer's starts, and the files themselves being moved or deleted. */
    private val lock = Mutex()
    private val files = HashMap<Key, Path>()
    private val recording = HashMap<Key, Writer>()

    /** Folders that couldn't be listed, [root] or a camera's, and why: what's in them is missing from [segments]. Guarded by [lock]. */
    private val unlisted = HashMap<Path, Throwable>()
    private var loaded = false

    /** Where playing can start in the file last sought in: scrubbing asks again and again. */
    private var sought: Pair<Path, List<FootageFile.Start>>? = null

    override val isSupported: Boolean get() = library.supportsRecording

    override val background: BackgroundRecording get() = library.backgroundRecording

    override fun observeSegments(): Flow<List<FootageSegment>> = flow {
        load()
        emitAll(segments)
    }

    override suspend fun record(cameraId: CameraId, start: Instant): FootageWriter = withContext(io) {
        load()
        lock.withLock {
            val key = Key(cameraId, start.toEpochMilliseconds())
            val directory = Path(root, folder(cameraId))
            SystemFileSystem.createDirectories(directory)
            val path = Path(directory, "${key.start}$PART")
            // Kept only once the file is open: one that can't be leaves nothing behind.
            Writer(key, path).also {
                files[key] = path
                recording[key] = it
            }
        }
    }

    override fun read(segment: FootageSegment, from: Duration, follow: Boolean): Flow<FootageItem> = flow {
        // A segment being recorded knows its own starts, so scrubbing in it reads nothing twice.
        val recorded = lock.withLock { recording[segment.key]?.flushedStarts() }
        val offset = if (from > Duration.ZERO) {
            (recorded ?: starts(segment.key)).lastOrNull { it.at <= from }?.offset ?: FootageFile.HEADER_BYTES
        } else {
            FootageFile.HEADER_BYTES
        }
        // Opened under the lock, or the file could be deleted or renamed once it's looked up. Once open, that doesn't matter.
        val (file, flushed) = lock.withLock {
            val path = files[segment.key] ?: return@withLock null
            val flushed = recording[segment.key]?.flushed?.takeIf { follow }
            Written(SystemFileSystem.source(path), flushed?.value) to flushed
        } ?: return@flow
        file.buffered().use { source ->
            if (!FootageFile.readHeader(source)) throw IOException("Not footage this version reads")
            source.skip(offset - FootageFile.HEADER_BYTES)
            var last: FootageItem? = null
            while (true) {
                val item = FootageFile.read(source)
                if (item != null) {
                    last = item.also { emit(it) }
                    continue
                }
                val upTo = file.upTo
                // Only once all the writer had surely written was read: a piece that won't read before that is damaged.
                if (upTo == null || flushed == null || !source.exhausted()) break
                // On once the writer writes more, or to the end once it's finished.
                file.upTo = flushed.first { it != upTo }
            }
            // A segment lasts until its last piece, even once a crash cut it short: ending before that, it lost some.
            if (last == null || last.at.inWholeMilliseconds < segment.duration.inWholeMilliseconds) throw IOException("Damaged or cut short")
        }
    }
        // A failure thrown across flowOn stops whoever collects at once, losing what was read before it: it goes in line instead.
        .map { Result.success(it) }
        .catch { emit(Result.failure(it)) }
        .flowOn(io)
        .map { it.getOrThrow() }

    /** Scanned outside [lock]: a long segment takes a while, and recorders mustn't wait for it. */
    private suspend fun starts(key: Key): List<FootageFile.Start> {
        val (path, source) = lock.withLock {
            val path = files[key] ?: return emptyList()
            sought?.takeIf { it.first == path }?.let { return it.second }
            path to SystemFileSystem.source(path).buffered()
        }
        val found = scan(source).starts
        // A file still being recorded has more by the next time.
        if (!path.name.endsWith(PART)) lock.withLock { sought = path to found }
        return found
    }

    private fun scan(source: Source): FootageFile.Contents = source.use {
        if (FootageFile.readHeader(source)) FootageFile.scan(source) else FootageFile.Contents(emptyList(), Duration.ZERO, 0)
    }

    override suspend fun delete(segments: List<FootageSegment>) = withContext(io) {
        load()
        // One that can't be deleted stays listed, and doesn't keep the others.
        val deleted = lock.withLock {
            segments.map { it.key }.filter { it !in recording }.associateWith { key ->
                catching {
                    files[key]?.let { SystemFileSystem.delete(it, mustExist = false) }
                    files -= key
                }
            }
        }
        this@DefaultFootageRepository.segments.update { all -> all.filterNot { deleted[it.key]?.isSuccess == true } }
        deleted.values.forEach { it.getOrThrow() }
    }

    override suspend fun deleteAll(cameraId: CameraId) {
        // What can be listed again is deleted too. What still can't fails it below: this camera's folder unless it goes, the root even so.
        val listed = catching { lookAgain(cameraId) }
        delete(segments.value.filter { it.cameraId == cameraId })
        withContext(io) {
            // Only once it's empty, and under the lock: record() makes the folder and opens its file in it under the lock too.
            lock.withLock { runCatching { SystemFileSystem.delete(Path(root, folder(cameraId)), mustExist = false) } }
        }
        if (listed.isFailure) lookAgain(cameraId)
    }

    override suspend fun freeSpace(): Long = withContext(io) { library.freeSpace(root.toString()) }

    /** Reads what's on disk, once. */
    private suspend fun load() {
        if (loaded) return
        withContext(io) {
            lock.withLock {
                if (loaded) return@withLock
                val found = ArrayList<FootageSegment>()
                if (isSupported) {
                    SystemFileSystem.createDirectories(root)
                    library.keepOutOfBackups(root.toString())
                    find(root, found)
                }
                segments.value = found.sortedBy { it.start }
                loaded = true
            }
        }
    }

    override suspend fun lookAgain(cameraId: CameraId?) {
        load()
        withContext(io) {
            lock.withLock {
                if (unlisted.isEmpty()) return@withLock
                val found = ArrayList<FootageSegment>()
                unlisted.keys.toList().forEach { find(it, found) }
                if (found.isNotEmpty()) segments.update { (it + found).sortedBy(FootageSegment::start) }
                val folder = when {
                    root in unlisted -> root
                    cameraId == null -> unlisted.keys.firstOrNull()
                    else -> Path(root, folder(cameraId)).takeIf { it in unlisted }
                }
                folder?.let { throw IOException("Can't list $it", unlisted[it]) }
            }
        }
    }

    /**
     * Adds the segments in [folder], [root] or a camera's, to [found] and [files], but none already there, as one being recorded.
     * A folder that can't be listed, or entered, is noted in [unlisted] and passed over, so that recording goes on. Called under [lock].
     */
    private fun find(folder: Path, found: MutableList<FootageSegment>) {
        val listed = catching { listFolder(folder) }.getOrElse {
            // One deleted meanwhile has nothing in it to miss.
            if (isGone(folder)) unlisted -= folder else unlisted[folder] = it
            return
        }
        unlisted -= folder
        if (folder == root) {
            for (directory in listed) if (seen(folder, directory)?.isDirectory == true) find(directory, found)
            return
        }
        val camera = CameraId(unfolder(folder.name))
        for (file in listed) {
            val start = file.name.substringBefore('-').substringBefore('.').toLongOrNull()
            if (start == null || Key(camera, start) in files) continue
            val size = seen(folder, file)?.size ?: continue
            val segment = runCatching { segment(camera, file, size) }.getOrNull() ?: continue
            found += segment.first
            files[segment.first.key] = segment.second
        }
    }

    /**
     * What's known of [path], listed in [folder], or `null` once it's gone or while [folder] can be listed but not entered,
     * when nothing in it can be seen. [folder] is noted in [unlisted] then, as it is for a link in it that points nowhere.
     * Only the first such [path] asks whether it's gone: each asking lists [folder] again. Called under [lock].
     */
    private fun seen(folder: Path, path: Path): FileMetadata? = SystemFileSystem.metadataOrNull(path).also {
        if (it == null && folder !in unlisted && !isGone(path)) unlisted[folder] = IOException("Can't enter $folder")
    }

    /** Whether [path] is no longer listed where it was: in a folder Vigil can't enter, it can't be seen though it's there. */
    private fun isGone(path: Path): Boolean {
        val parent = path.parent ?: return false
        return catching { listFolder(parent) }.getOrElse { return isGone(parent) }.none { it.name == path.name }
    }

    /** The segment of [size] bytes in [file] and where it is now: one left unfinished is finished first, and one with nothing in it deleted. */
    private fun segment(camera: CameraId, file: Path, size: Long): Pair<FootageSegment, Path>? {
        FINISHED.matchEntire(file.name)?.let { match ->
            val (start, length) = match.destructured
            return FootageSegment(camera, Instant.fromEpochMilliseconds(start.toLong()), length.toLong().milliseconds, size) to file
        }
        val start = file.name.removeSuffix(PART).takeIf { it != file.name }?.toLongOrNull() ?: return null
        val contents = scan(SystemFileSystem.source(file).buffered())
        if (contents.pieces == 0) {
            SystemFileSystem.delete(file, mustExist = false)
            return null
        }
        val finished = Path(file.parent!!, finishedName(start, contents.duration))
        moveOver(file, finished)
        return FootageSegment(camera, Instant.fromEpochMilliseconds(start), contents.duration, size) to finished
    }

    /** Lists [segment], in place of what it was, or else after every segment that starts no later. */
    private fun publish(segment: FootageSegment) {
        segments.update { all ->
            // What's being recorded is near the end, so both searches start there.
            val index = all.indexOfLast { it.key == segment.key }
            if (index >= 0) return@update all.toMutableList().apply { set(index, segment) }
            var at = all.size
            while (at > 0 && all[at - 1].start > segment.start) at--
            all.toMutableList().apply { add(at, segment) }
        }
    }

    private inner class Writer(private val key: Key, private val path: Path) : FootageWriter {
        private val sink = SystemFileSystem.sink(path).buffered().also(FootageFile::writeHeader)
        private val piece = Buffer()
        private var bytes = FootageFile.HEADER_BYTES
        private var pieces = 0
        private var last = Duration.ZERO
        private var published = Duration.ZERO

        /** Where playing can start, noted as pieces are written; guarded by [lock]. */
        private val starts = ArrayList<FootageFile.Start>()

        /** How much of the file is surely on disk, or `null` once it's finished. While anything collects it, every piece is flushed, so only a reader waiting for more should. */
        val flushed = MutableStateFlow<Long?>(FootageFile.HEADER_BYTES)

        /** The starts in what's on disk so far. Called under [lock]. */
        fun flushedStarts(): List<FootageFile.Start> = flushed.value?.let { upTo -> starts.filter { it.offset < upTo } } ?: starts

        private val segment get() = FootageSegment(key.camera, Instant.fromEpochMilliseconds(key.start), last, bytes, isRecording = true)

        override suspend fun add(item: FootageItem) = withContext(io) {
            val offset = bytes
            if (!FootageFile.write(piece, item)) return@withContext
            bytes += piece.size
            sink.write(piece, piece.size)
            pieces++
            last = item.at
            val clean = item is FootageItem.Picture || (item is FootageItem.Video && item.frame.isKeyframe)
            // The time as the file keeps it, so a start reads the same here as from a scan.
            if (clean) lock.withLock { starts += FootageFile.Start(item.at.inWholeMilliseconds.coerceIn(0, Int.MAX_VALUE.toLong()).milliseconds, offset) }
            // Whole pieces only, so what's on disk always plays to its end.
            val due = pieces == 1 || last - published >= PUBLISH_EVERY
            // Whoever waits for more is playing what's being recorded as it comes, and holding pieces back makes the picture stop and jump.
            if (due || flushed.subscriptionCount.value > 0) {
                sink.flush()
                lock.withLock { flushed.value = bytes }
            }
            if (due) {
                published = last
                publish(segment)
            }
        }

        override suspend fun close() {
            // Even when whoever closes it is cancelled: the file would stay unfinished, and whoever follows it wait for good.
            try {
                withContext(io + NonCancellable) {
                    runCatching { sink.close() }
                    lock.withLock {
                        recording -= key
                        // Nothing was written to it, or something outside Vigil removed the file: Vigil's own deletes skip a segment while it records.
                        if (pieces == 0 || !SystemFileSystem.exists(path)) {
                            SystemFileSystem.delete(path, mustExist = false)
                            files -= key
                            segments.update { all -> all.filterNot { it.key == key } }
                            return@withLock
                        }
                        val finished = Path(path.parent!!, finishedName(key.start, last))
                        // Where a file that's being played can't be renamed, it's finished the next time Vigil starts.
                        if (runCatching { moveOver(path, finished) }.isSuccess) files[key] = finished
                        publish(segment.copy(isRecording = false))
                    }
                }
            } finally {
                flushed.value = null
            }
        }
    }

    private data class Key(val camera: CameraId, val start: Long)

    /**
     * [file], read no further than [upTo] bytes into it while that isn't `null`: a file being followed is only read as
     * far as its writer has surely got, so never into a piece it has only half written.
     */
    private class Written(private val file: RawSource, var upTo: Long?) : RawSource {
        private var read = 0L

        override fun readAtMostTo(sink: Buffer, byteCount: Long): Long {
            val left = upTo?.let { it - read } ?: byteCount
            if (left <= 0) return -1
            return file.readAtMostTo(sink, minOf(byteCount, left)).also { if (it > 0) read += it }
        }

        override fun close() = file.close()
    }

    private val FootageSegment.key get() = Key(cameraId, start.toEpochMilliseconds())

    internal companion object {
        const val PART = ".part"
        private const val EXTENSION = ".vigil"
        private val FINISHED = Regex("""(\d+)-(\d+)\.vigil""")
        private val PUBLISH_EVERY = 1.seconds

        private fun finishedName(start: Long, duration: Duration) = "$start-${duration.inWholeMilliseconds}$EXTENSION"

        /** A camera's id as a folder name: ids come from other devices and backups, so nothing in one may mean anything to a file system. */
        fun folder(camera: CameraId): String = buildString {
            for (byte in camera.value.encodeToByteArray()) {
                val char = byte.toInt().toChar()
                if (char in 'a'..'z' || char in 'A'..'Z' || char in '0'..'9' || char == '-' || char == '_') append(char)
                else append('%').append((byte.toInt() and 0xFF).toString(16).padStart(2, '0'))
            }
        }

        fun unfolder(name: String): String {
            val bytes = ArrayList<Byte>()
            var at = 0
            while (at < name.length) {
                if (name[at] == '%' && at + 2 < name.length && name.substring(at + 1, at + 3).toIntOrNull(16) != null) {
                    bytes += name.substring(at + 1, at + 3).toInt(16).toByte()
                    at += 3
                } else {
                    bytes += name[at].code.toByte()
                    at++
                }
            }
            return bytes.toByteArray().decodeToString()
        }
    }
}
