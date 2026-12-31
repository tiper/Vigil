package io.github.tiper.vigil.testing

import io.github.tiper.vigil.domain.model.MotionEvent
import io.github.tiper.vigil.domain.repository.MotionEventRepository
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update

/** The motion event log in memory, newest first as the real one keeps it. Removing fails while [failing], unless what's asked for is already gone. */
class FakeMotionEvents(vararg events: MotionEvent) : MotionEventRepository {
    val events = MutableStateFlow(events.sortedByDescending { it.at })
    var failing = false
    private val unseen = MutableStateFlow(0)

    override fun observeEvents(): Flow<List<MotionEvent>> = events
    override fun observeUnseenCount(): Flow<Int> = unseen
    override suspend fun picture(id: String): ByteArray? = events.value.firstOrNull { it.id == id }?.jpeg

    override suspend fun add(event: MotionEvent) {
        events.update { (it + event).sortedByDescending { e -> e.at } }
        unseen.update { it + 1 }
    }

    override suspend fun attachClip(id: String, fileName: String): Boolean = events.value.any { it.id == id }

    override suspend fun remove(id: String): MotionEvent? = remove(setOf(id)).firstOrNull()

    override suspend fun remove(ids: Set<String>): List<MotionEvent> {
        check(!failing || events.value.none { it.id in ids }) { "Can't delete their pictures" }
        val removed = events.value.filter { it.id in ids }
        events.update { list -> list.filterNot { it.id in ids } }
        return removed
    }

    override suspend fun restore(events: List<MotionEvent>) {
        this.events.update { (it + events).sortedByDescending { e -> e.at } }
    }

    override suspend fun markSeen() {
        unseen.value = 0
    }

    /** How many events are unseen, for checking. */
    val unseenCount: Int get() = unseen.value
}
