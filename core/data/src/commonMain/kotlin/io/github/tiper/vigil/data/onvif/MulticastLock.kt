package io.github.tiper.vigil.data.onvif

import io.github.tiper.vigil.data.PlatformContext

/**
 * Keeps this device taking in multicast and broadcast while a search waits for replies. Android's
 * Wi-Fi drops both to save power unless an app holds a lock, so a search there can miss the
 * replies sent to the whole group; elsewhere there is nothing to hold.
 *
 * Searches that overlap each hold it, and it goes when the last one lets go.
 */
internal fun interface MulticastLock {
    /** Takes the lock, and returns what lets go of it. */
    fun acquire(): () -> Unit

    companion object {
        /** Where multicast arrives without asking. */
        val None = MulticastLock { {} }
    }
}

/** Runs [block] with the lock held, and lets go however it ends. */
internal suspend fun <T> MulticastLock.holding(block: suspend () -> T): T {
    val release = acquire()
    try {
        return block()
    } finally {
        release()
    }
}

internal expect fun multicastLock(context: PlatformContext): MulticastLock
