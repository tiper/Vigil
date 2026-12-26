package io.github.tiper.vigil.domain.repository

import io.github.tiper.vigil.domain.model.BackgroundRecording
import io.github.tiper.vigil.domain.model.CameraId
import io.github.tiper.vigil.domain.model.FootageItem
import io.github.tiper.vigil.domain.model.FootageSegment
import kotlin.time.Duration
import kotlin.time.ExperimentalTime
import kotlin.time.Instant
import kotlinx.coroutines.flow.Flow

/**
 * What cameras were recorded doing, kept in the app's own storage on this device and nowhere
 * else: it's never uploaded, synced or put in a backup.
 */
@OptIn(ExperimentalTime::class)
interface FootageRepository {
    /** `false` where there's nowhere to keep footage: browsers and the TV. */
    val isSupported: Boolean

    val background: BackgroundRecording

    /** Every camera's segments, oldest first, the ones being recorded included, growing. Fails if they can't be looked up. */
    fun observeSegments(): Flow<List<FootageSegment>>

    /** Starts a segment of [cameraId] at [start]. */
    suspend fun record(cameraId: CameraId, start: Instant): FootageWriter

    /**
     * What's in [segment], in order, starting where playing can start at or before [from]. Ends
     * with the segment, with what's been recorded of it so far, or where its file is damaged or
     * cut short. One that was deleted has nothing in it; one whose file can't be opened or read,
     * isn't footage this version reads, or has nothing left that can be read, fails.
     */
    fun read(segment: FootageSegment, from: Duration = Duration.ZERO): Flow<FootageItem>

    /** Deletes [segments], except any still being recorded. Fails if any can't be deleted, once the others are; those stay listed. */
    suspend fun delete(segments: List<FootageSegment>)

    /** Deletes everything kept of [cameraId]. */
    suspend fun deleteAll(cameraId: CameraId)

    /** Bytes free where footage is kept. */
    suspend fun freeSpace(): Long
}

/** A segment being recorded. Items must arrive in order, the first one somewhere playing can start. */
interface FootageWriter {
    suspend fun add(item: FootageItem)

    suspend fun close()
}
