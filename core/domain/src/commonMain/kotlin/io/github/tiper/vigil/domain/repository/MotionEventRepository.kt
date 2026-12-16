package io.github.tiper.vigil.domain.repository

import io.github.tiper.vigil.domain.model.MotionEvent
import kotlinx.coroutines.flow.Flow

/** The log of motion events, newest first, kept from one run of the app to the next. */
interface MotionEventRepository {
    /** The log, without pictures. */
    fun observeEvents(): Flow<List<MotionEvent>>

    /** How many events have happened since [markSeen]. */
    fun observeUnseenCount(): Flow<Int>

    suspend fun picture(id: String): ByteArray?

    suspend fun add(event: MotionEvent)

    /** Notes that the video [fileName] is of the event [id]. @return `false` if the event is gone. */
    suspend fun attachClip(id: String, fileName: String): Boolean

    /** @return the event with its picture, to [restore] it; `null` if it's gone already. */
    suspend fun remove(id: String): MotionEvent?

    /** @return every event with its picture, to [restore] them. */
    suspend fun remove(ids: Set<String>): List<MotionEvent>

    /** Puts removed events back where they were. */
    suspend fun restore(events: List<MotionEvent>)

    suspend fun markSeen()

    companion object {
        /** How many events are kept. New ones take the place of the oldest from the camera with the most. */
        const val CAPACITY = 200
    }
}
