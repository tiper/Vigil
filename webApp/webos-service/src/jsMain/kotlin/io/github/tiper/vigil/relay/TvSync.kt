package io.github.tiper.vigil.relay

import io.github.tiper.vigil.domain.model.CameraBrand
import io.github.tiper.vigil.sync.MdnsDiscovery
import io.github.tiper.vigil.sync.SyncDevice
import io.github.tiper.vigil.sync.SyncEngine
import io.github.tiper.vigil.sync.SyncGroup
import io.github.tiper.vigil.sync.SyncRecord
import io.github.tiper.vigil.sync.SyncRecords
import io.github.tiper.vigil.sync.SyncSettings
import io.github.tiper.vigil.sync.SyncStore
import kotlin.io.encoding.Base64
import kotlin.time.Clock
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put

/** What the TV app hands over on `start`: the device and everything it has synced so far. */
@Serializable
internal data class TvStart(
    val id: String,
    val name: String,
    /** Base64, `null` when the TV isn't paired. */
    val groupKey: String? = null,
    val records: List<SyncRecord> = emptyList(),
)

/**
 * The TV's end of sync, for the native TV app: runs the [SyncEngine] on what the app hands it in
 * [start]. Developer Mode lets a service write only its own install directory, which an update
 * replaces, so the app keeps everything that lasts: [state] carries the records and group key
 * back, with a [version] that changes whenever the records do.
 */
@OptIn(ExperimentalCoroutinesApi::class)
internal class TvSync(private val scope: CoroutineScope) {
    private val json = Json { ignoreUnknownKeys = true }
    private val discovery by lazy { MdnsDiscovery(NodeMdnsSocket()) }

    private val records = MutableStateFlow<Map<String, SyncRecord>>(emptyMap())
    private val version = MutableStateFlow(0L)
    private val group = MutableStateFlow<SyncGroup?>(null)
    private val engine = MutableStateFlow<SyncEngine?>(null)
    /** Whether the app has handed over what it keeps: until then there's nothing true to show it. */
    private val begun = MutableStateFlow(false)
    private var started: TvStart? = null
    private var job: Job? = null

    private val store = object : SyncStore {
        override val records = this@TvSync.records

        override suspend fun apply(records: List<SyncRecord>) = merge(records)
    }

    private val settings = object : SyncSettings {
        override suspend fun group() = group.value

        override suspend fun setGroup(group: SyncGroup?) {
            this@TvSync.group.value = group
        }
    }

    /**
     * Everything the app shows and keeps, as JSON: sync's status, the cameras in order, and the
     * records. Nothing before the first [start], which would have the app drop its cameras.
     */
    val state = combine(begun, records, version, group, engine.flatMapLatest { it?.status ?: flowOf(null) }) { begun, records, version, group, status ->
        if (!begun) return@combine null
        buildJsonObject {
            put("running", status != null)
            put("paired", group != null)
            put("code", status?.code?.text)
            put("connected", buildJsonArray { status?.connected?.forEach { add(JsonPrimitive(it.name)) } })
            put("cameras", buildJsonArray { cameras(records).forEach { add(it) } })
            put("version", version)
            put("groupKey", group?.let { Base64.encode(it.key) })
            put("records", json.encodeToJsonElement(ListSerializer(SyncRecord.serializer()), records.values.toList()))
        }
    }.filterNotNull()

    /** (Re)starts the engine as the app says, unless it already runs that way. */
    fun start(start: TvStart) {
        if (start.id.isEmpty() || start.name.isEmpty()) return
        val sameDevice = started?.let { it.id == start.id && it.name == start.name } == true
        started = start
        group.value = start.groupKey?.let { runCatching { Base64.decode(it) }.getOrNull() }
            ?.takeIf { it.size == SyncGroup.KEY_SIZE }?.let(::SyncGroup)
        merge(start.records)
        begun.value = true
        if (sameDevice && job?.isActive == true) return
        job?.cancel()
        val engine = SyncEngine(SyncDevice(start.id, start.name), NodeSyncNetwork, discovery, store, settings, nodeRandom)
        this.engine.value = engine
        job = scope.launch { engine.run() }
    }

    fun wait() = engine.value?.startPairing()

    fun stopWaiting() = engine.value?.stopPairing()

    fun leave() = scope.launch { engine.value?.leave() }

    /** Removes the camera [id] here and, as this TV's change, from every device in sync. */
    fun remove(id: String) {
        val device = started?.id ?: return
        val held = records.value
        val key = CAMERA + id
        if (held[key]?.removed != false) return
        val now = SyncRecords.stamp(Clock.System.now().toEpochMilliseconds(), held.values.map { it.updatedAt })
        merge(listOf(SyncRecord(key, now, device, null)))
    }

    /** The camera [id] as the apps store it. */
    fun camera(id: String): JsonObject? = cameras(records.value)
        .firstOrNull { (it["id"] as? JsonPrimitive)?.contentOrNull == id }

    private fun merge(incoming: List<SyncRecord>) {
        var changed = false
        records.update { held ->
            val newer = SyncRecords.newer(held, incoming)
            changed = newer.isNotEmpty()
            held + newer.associateBy { it.key }
        }
        if (changed) version.update { it + 1 }
    }

    /**
     * The synced cameras as the apps store them, in their synced order (see core:data's CameraRecords),
     * those without a stream for the grid given their brand's usual one.
     */
    private fun cameras(records: Map<String, SyncRecord>): List<JsonObject> {
        val order = records[ORDER]?.value
            ?.let { runCatching { json.decodeFromString(ListSerializer(String.serializer()), it) }.getOrNull() }.orEmpty()
        val position = order.withIndex().associate { (index, id) -> id to index }
        return records.values
            .filter { it.key.startsWith(CAMERA) }
            .mapNotNull { record -> record.value?.let { runCatching { json.parseToJsonElement(it) as? JsonObject }.getOrNull() } }
            .sortedBy { camera -> (camera["id"] as? JsonPrimitive)?.contentOrNull?.let { position[it] } ?: Int.MAX_VALUE }
            .map { camera ->
                fun text(key: String) = (camera[key] as? JsonPrimitive)?.contentOrNull
                val sub = text("url")?.takeIf { text("protocol") == "rtsp" && text("previewUrl").isNullOrEmpty() }?.let(CameraBrand::subStreamOf)
                if (sub == null) camera else JsonObject(camera + ("previewUrl" to JsonPrimitive(sub)))
            }
    }

    private companion object {
        const val ORDER = "order"
        const val CAMERA = "camera/"
    }
}
