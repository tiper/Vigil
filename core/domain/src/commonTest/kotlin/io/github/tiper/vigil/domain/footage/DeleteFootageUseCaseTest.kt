package io.github.tiper.vigil.domain.footage

import io.github.tiper.vigil.domain.model.BackgroundRecording
import io.github.tiper.vigil.domain.model.CameraId
import io.github.tiper.vigil.domain.model.FootageItem
import io.github.tiper.vigil.domain.model.FootageSegment
import io.github.tiper.vigil.domain.repository.FootageRepository
import io.github.tiper.vigil.domain.repository.UnsavedRecordingRepository
import io.github.tiper.vigil.domain.usecase.DeleteFootageUseCase
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.time.Duration
import kotlin.time.ExperimentalTime
import kotlin.time.Instant
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest

@OptIn(ExperimentalTime::class)
class DeleteFootageUseCaseTest {
    @Test
    fun whenNothingCanBeDeletedEachReasonIsKept() = runTest {
        val failed = assertFailsWith<IllegalStateException> { deleteFootage(unsavedCanGo = false).all() }
        assertEquals(
            listOf("Can't list the unsaved recordings", "Can't delete the footage", "Can't list the footage"),
            listOf(failed.message) + failed.suppressedExceptions.map { it.message },
        )
    }

    @Test
    fun whenOnlyTheUnsavedRecordingsGoTheFootagesReasonsAreKept() = runTest {
        val failed = assertFailsWith<IllegalStateException> { deleteFootage(unsavedCanGo = true).all() }
        assertEquals(
            listOf("Can't delete the footage", "Can't list the footage"),
            listOf(failed.message) + failed.suppressedExceptions.map { it.message },
        )
    }

    /** Footage that can neither be listed nor deleted, and unsaved recordings that can be deleted if [unsavedCanGo]. */
    private fun deleteFootage(unsavedCanGo: Boolean): DeleteFootageUseCase {
        val footage = object : FootageRepository {
            override val isSupported = true
            override val background = BackgroundRecording.WhileRunning
            override fun observeSegments(): Flow<List<FootageSegment>> = flowOf(emptyList())
            override suspend fun lookAgain(cameraId: CameraId?) = throw IllegalStateException("Can't list the footage")
            override suspend fun record(cameraId: CameraId, start: Instant) = error("Not used")
            override fun read(segment: FootageSegment, from: Duration, follow: Boolean): Flow<FootageItem> = error("Not used")
            override suspend fun delete(segments: List<FootageSegment>) = throw IllegalStateException("Can't delete the footage")
            override suspend fun deleteAll(cameraId: CameraId) = error("Not used")
            override suspend fun freeSpace() = 0L
        }
        val unsaved = object : UnsavedRecordingRepository {
            override fun observeSize(): Flow<Long> = flowOf(0)
            override suspend fun freeSpace() = 0L
            override suspend fun retry() = UnsavedRecordingRepository.Retried()
            override suspend fun deleteAll() = check(unsavedCanGo) { "Can't list the unsaved recordings" }
        }
        return DeleteFootageUseCase(footage, unsaved)
    }
}
