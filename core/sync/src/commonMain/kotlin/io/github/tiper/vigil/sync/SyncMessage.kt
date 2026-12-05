package io.github.tiper.vigil.sync

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * What devices say to each other, as JSON inside sealed frames.
 *
 * A connection starts with one byte saying what it's for: [SYNC], with a [Hello] sealed under
 * the group key, or [PAIR], with a [Join] sealed under the pairing code's key. A wrong code is
 * answered with a lone [REFUSED].
 */
@Serializable
internal sealed interface SyncMessage {
    @Serializable
    @SerialName("hello")
    data class Hello(val id: String, val name: String) : SyncMessage

    @Serializable
    @SerialName("state")
    data class State(val records: List<SyncRecord>) : SyncMessage

    /**
     * The group key, base64, for the device that's waiting to pair. [fresh] when the sender made
     * the group just now, having none: one the waiting device is already in wins over it.
     */
    @Serializable
    @SerialName("join")
    data class Join(val groupKey: String, val id: String, val name: String, val fresh: Boolean = false) : SyncMessage

    /** [groupKey], base64, when the waiting device kept its own group: the sender joins that one instead. */
    @Serializable
    @SerialName("welcome")
    data class Welcome(val id: String, val name: String, val groupKey: String? = null) : SyncMessage

    companion object {
        const val REFUSED: Byte = 0
        const val PAIR: Byte = 1
        const val SYNC: Byte = 2

        private val json = Json { ignoreUnknownKeys = true }

        fun encode(message: SyncMessage): ByteArray = json.encodeToString(serializer(), message).encodeToByteArray()

        fun decode(bytes: ByteArray): SyncMessage? = runCatching { json.decodeFromString(serializer(), bytes.decodeToString()) }.getOrNull()
    }
}
