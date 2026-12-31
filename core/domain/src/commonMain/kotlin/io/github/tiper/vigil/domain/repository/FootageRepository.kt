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

    /**
     * Every camera's segments, oldest first, the ones being recorded included, growing and marked [FootageSegment.isRecording].
     * Fails if they can't be looked up.
     */
    fun observeSegments(): Flow<List<FootageSegment>>

    /**
     * Looks again for footage that couldn't be looked up before, and fails if [cameraId]'s, or all of it, still can't be, so
     * [observeSegments] may be missing it. Without [cameraId], fails if any camera's still can't be.
     */
    suspend fun lookAgain(cameraId: CameraId? = null) = Unit

    /** Starts a segment of [cameraId] at [start]. */
    suspend fun record(cameraId: CameraId, start: Instant): FootageWriter

    /**
     * What's in [segment], in order, starting where playing can start at or before [from]. Ends
     * with the segment, or with what's been recorded of it so far. One that was deleted has
     * nothing in it. One whose file can't be opened, or isn't footage this version reads, fails,
     * and one that's damaged or lost its end does once what's before that has been given.
     *
     * @param follow whether a segment still being recorded goes on as more of it is written, ending only once it's
     * finished, rather than with what's been recorded so far.
     */
    fun read(segment: FootageSegment, from: Duration = Duration.ZERO, follow: Boolean = false): Flow<FootageItem>

    /** Deletes [segments], except any still being recorded. Fails if any can't be deleted, once the others are; those stay listed. */
    suspend fun delete(segments: List<FootageSegment>)

    /** Deletes everything kept of [cameraId], except a segment still being recorded. Fails if some of it can't be looked up, once the rest is deleted. */
    suspend fun deleteAll(cameraId: CameraId)

    /** Bytes free where footage is kept. */
    suspend fun freeSpace(): Long
}

/** A segment being recorded. Items must arrive in order, the first one somewhere playing can start. */
interface FootageWriter {
    suspend fun add(item: FootageItem)

    suspend fun close()
}
