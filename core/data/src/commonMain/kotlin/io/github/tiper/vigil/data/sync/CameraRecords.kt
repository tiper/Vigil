package io.github.tiper.vigil.data.sync

import dev.zacsweers.metro.Inject
import io.github.tiper.vigil.data.local.CameraEntity
import io.github.tiper.vigil.data.local.splitCredentials
import io.github.tiper.vigil.sync.SyncRecord
import kotlinx.serialization.json.Json

/**
 * Cameras as sync records: one per camera, password included (records only travel sealed), and
 * one for their order. A record that was never stamped dates from before sync, so it counts as
 * this device's and as old as can be.
 */
@Inject
internal class CameraRecords(private val json: Json) {
    fun records(cameras: List<CameraEntity>, stamps: Map<String, SyncStamp>, deviceId: String): Map<String, SyncRecord> {
        fun record(key: String, value: String?): SyncRecord {
            val stamp = stamps[key]
            return SyncRecord(key, stamp?.updatedAt ?: 0, stamp?.deviceId ?: deviceId, value)
        }
        val records = HashMap<String, SyncRecord>()
        for ((key, stamp) in stamps) {
            if (stamp.removed) records[key] = SyncRecord(key, stamp.updatedAt, stamp.deviceId, null)
        }
        for (camera in cameras) records[key(camera.id)] = record(key(camera.id), json.encodeToString(camera))
        records[ORDER] = record(ORDER, json.encodeToString(cameras.map { it.id }))
        return records
    }

    /** The records [after] changes from [before]: edited, added or removed cameras, and the order. */
    fun changed(before: List<CameraEntity>, after: List<CameraEntity>): Map<String, Boolean> {
        val old = before.associateBy { it.id }
        val new = after.associateBy { it.id }
        val changed = HashMap<String, Boolean>()
        for ((id, camera) in new) if (old[id] != camera) changed[key(id)] = false
        for (id in old.keys - new.keys) changed[key(id)] = true
        if (before.map { it.id } != after.map { it.id }) changed[ORDER] = false
        return changed
    }

    /** [cameras] after applying records, and the keys of the records that could be read and applied. */
    class Applied(val cameras: List<CameraEntity>, val keys: Set<String>)

    /**
     * [cameras] with [records] applied: cameras added, replaced or removed, then put in order. A
     * record this version can't read, or that adds a camera with an id Vigil wouldn't make, is left
     * out of [Applied.keys], so its stamp isn't taken.
     */
    fun apply(cameras: List<CameraEntity>, records: List<SyncRecord>): Applied {
        val result = cameras.toMutableList()
        val keys = HashSet<String>()
        var order: List<String>? = null
        for (record in records) {
            val value = record.value
            when {
                record.key == ORDER -> {
                    order = value?.let { runCatching { json.decodeFromString<List<String>>(it) }.getOrNull() }
                    if (order != null) keys += ORDER
                }
                record.key.startsWith(CAMERA) -> {
                    val id = record.key.removePrefix(CAMERA)
                    val camera = value?.let { runCatching { json.decodeFromString<CameraEntity>(it) }.getOrNull() }
                    val index = result.indexOfFirst { it.id == id }
                    when {
                        value == null -> if (index >= 0) result.removeAt(index)
                        camera == null || camera.id != id || !camera.hasVigilId -> continue // from a newer version, or broken
                        index >= 0 -> result[index] = camera
                        else -> result += camera
                    }
                    keys += record.key
                }
            }
        }
        val position = order?.withIndex()?.associate { (index, id) -> id to index } ?: return Applied(result, keys)
        // Cameras the order doesn't know (newer than it) keep their place after the rest.
        return Applied(result.sortedBy { position[it.id] ?: Int.MAX_VALUE }, keys)
    }

    /**
     * The ids of cameras that are another's copy: one camera added on two devices before they
     * synced, under two ids. Every device keeps the same one, the lowest id, so their removals
     * never take both. A copy has the same name as well as the same stream: two sites can each
     * have a camera on its maker's default address, and only their names tell them apart. The
     * name's case and the spaces around it don't count, so a copy typed a little differently on
     * each device still goes. Lower case first, then upper: lower case alone keeps a Greek
     * sigma's two small forms apart, and upper case alone, or first, a German sharp s's two capitals.
     */
    fun copies(cameras: List<CameraEntity>): Set<String> =
        cameras.groupBy { Triple(it.protocol, stream(it.url), it.name.trim().lowercase().uppercase()) }.values
            .flatMap { same -> same.sortedBy { it.id }.drop(1) }
            .mapTo(HashSet()) { it.id }

    /**
     * [url] without its sign-in, case in the scheme and host, or a path's closing slash. An "@" in the
     * path or query stays: cut there, two cameras would lose their hosts and pass for one.
     */
    private fun stream(url: String): String {
        val (host, path, query) = ADDRESS.matchEntire(splitCredentials(url).first)!!.destructured
        return host.lowercase() + path.trimEnd('/') + query
    }

    fun key(id: String) = CAMERA + id

    private companion object {
        const val ORDER = "order"
        const val CAMERA = "camera/"

        /** An address's scheme and host, its path, and its query or fragment. */
        val ADDRESS = Regex("""((?:[^/?#]*://)?[^/?#]*)([^?#]*)([\s\S]*)""")
    }
}
