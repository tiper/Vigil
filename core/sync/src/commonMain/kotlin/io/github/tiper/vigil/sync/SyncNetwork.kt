package io.github.tiper.vigil.sync

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow

/** A device running Vigil. [id] is random and stays the same; [name] is what people see. */
data class SyncDevice(val id: String, val name: String)

/**
 * A connection between two devices, carrying whole frames. It ends at a frame that says it's bigger
 * than [MAX_FIRST_FRAME], for the first to arrive, or [MAX_FRAME] for the rest.
 */
interface SyncChannel {
    /** The next frame, or `null` once the other side is gone. */
    suspend fun read(): ByteArray?

    suspend fun write(frame: ByteArray)

    fun close()

    companion object {
        /** No frame is bigger: a few hundred cameras fit many times over. */
        const val MAX_FRAME = 4 * 1024 * 1024

        /** Smaller, as it only says who is there or asks to pair, and anything on the network can send one. */
        const val MAX_FIRST_FRAME = 64 * 1024
    }
}

/** TCP, as each platform does it. */
interface SyncNetwork {
    /**
     * Starts accepting connections on any free port, handing each to [onConnection] in [scope],
     * in a coroutine of its own that [onConnection] may cancel, until [scope] ends. Returns the port.
     */
    suspend fun listen(scope: CoroutineScope, onConnection: suspend (SyncChannel) -> Unit): Int

    suspend fun connect(host: String, port: Int): SyncChannel
}

/** What a device tells the devices near it. [group] is its group's [SyncGroup.tag], if it has one. */
data class SyncAdvert(val device: SyncDevice, val port: Int, val group: String?, val pairing: Boolean) {
    /** This advert as a DNS-SD TXT record. */
    fun txt(): Map<String, String> = buildMap {
        put("id", device.id)
        put("name", device.name)
        group?.let { put("group", it) }
        if (pairing) put("pair", "1")
    }

    companion object {
        /** The advert a TXT record describes, given where its SRV says to connect. */
        fun fromTxt(txt: Map<String, String>, port: Int): SyncAdvert? {
            val id = txt["id"] ?: return null
            return SyncAdvert(SyncDevice(id, txt["name"] ?: id.take(8)), port, txt["group"], txt["pair"] == "1")
        }
    }
}

/** A device seen on the network, and where to reach it. */
data class SyncService(val advert: SyncAdvert, val host: String) {
    val device: SyncDevice get() = advert.device
}

/** How devices find each other on the local network (DNS-SD, as each platform does it). */
interface SyncDiscovery {
    /** Advertises this device, as the latest of [adverts] says, until cancelled. */
    suspend fun advertise(adverts: Flow<SyncAdvert>)

    /** The other devices seen, kept up to date, the one heard from most recently last. */
    fun browse(): Flow<List<SyncService>>

    companion object {
        const val SERVICE_TYPE = "_vigil._tcp"
    }
}

/** Where the synced records live: the apps' camera storage. */
interface SyncStore {
    /** Every record by key, and again whenever any changes. */
    val records: Flow<Map<String, SyncRecord>>

    /** Keeps those of [records] that are newer than what's held ([SyncRecords.newer]). */
    suspend fun apply(records: List<SyncRecord>)
}

/** Where the group's key is kept between runs. */
interface SyncSettings {
    suspend fun group(): SyncGroup?

    suspend fun setGroup(group: SyncGroup?)
}
