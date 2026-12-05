package io.github.tiper.vigil.sync

import kotlinx.serialization.Serializable

/**
 * One synced value, such as a camera. The newest write wins: by [updatedAt], then by [deviceId]
 * so every device settles on the same one. A removal is kept as a record with no [value], so it
 * spreads like any change instead of the value coming back from a device that missed it.
 *
 * [value] is opaque here; the apps decide what it holds.
 */
@Serializable
data class SyncRecord(val key: String, val updatedAt: Long, val deviceId: String, val value: String?) {
    val removed: Boolean get() = value == null

    fun isNewerThan(other: SyncRecord): Boolean =
        updatedAt > other.updatedAt || (updatedAt == other.updatedAt && deviceId > other.deviceId)
}

object SyncRecords {
    /** The records of [incoming] that win over [local], by key: the ones to apply. */
    fun newer(local: Map<String, SyncRecord>, incoming: Collection<SyncRecord>): List<SyncRecord> =
        incoming
            .groupBy { it.key }
            .mapNotNull { (key, records) ->
                records.reduce { a, b -> if (b.isNewerThan(a)) b else a }
                    .takeIf { winner -> local[key]?.let { winner.isNewerThan(it) } ?: true }
            }

    /**
     * The time to stamp a local change with: now, but always after all the [known] times, so an
     * edit made on a device whose clock runs behind still wins over what it replaces.
     */
    fun stamp(now: Long, known: Collection<Long>): Long = maxOf(now, (known.maxOrNull() ?: 0) + 1)
}
