package io.github.tiper.vigil.domain.model

/** Where syncing cameras with other devices stands. */
data class SyncState(
    /** `false` where this device can't sync (a plain browser). */
    val available: Boolean = false,
    /** What other devices call this one. */
    val deviceName: String = "",
    /** Whether this device is paired with others. */
    val paired: Boolean = false,
    /** Paired devices this one is syncing with right now. */
    val connected: List<SyncPeer> = emptyList(),
    /** Devices nearby that are waiting to be paired. */
    val waiting: List<SyncPeer> = emptyList(),
    /** Other Vigil devices on this network that aren't waiting to be paired, so can't be paired from here yet. */
    val nearby: List<SyncPeer> = emptyList(),
    /** Paired devices on this network that aren't syncing right now: seen, but no connection. */
    val seen: List<SyncPeer> = emptyList(),
    /** The code to type on another device, while this one waits to be paired. */
    val pairingCode: String? = null,
)

data class SyncPeer(val id: String, val name: String)

enum class PairingResult { Paired, WrongCode, InvalidCode, Unreachable }
