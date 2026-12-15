package io.github.tiper.vigil.domain.model

import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant

/** Something that stopped this device being a camera while it was meant to be one. */
data class DeviceCameraInterruption(
    val kind: Kind,
    /** When Vigil was last known to run before it. */
    val at: Instant,
) {
    enum class Kind {
        /** The device kept Vigil from running for a while, then let it go on, or Vigil failed before it could. */
        Paused,

        /** Vigil was closed, by the device or by someone, and stayed closed. */
        Closed,
    }
}

/** A moment at which the camera was running. */
data class CameraMoment(
    val at: Instant,
    /** Counts on while the device sleeps, and whatever its clock is set to. */
    val sinceBoot: Duration,
    /** Which start of the device it was in. */
    val boot: Int,
    /** Which installation of Vigil it was, as an update closes it too. */
    val install: Long,
)

/**
 * Whether the device paused Vigil between [before] and [now], moments kept every few seconds while it
 * runs. The time it spent asleep counts, as a camera keeps it awake, so a device that slept did so
 * over Vigil's head.
 */
fun pausedBetween(before: CameraMoment, now: CameraMoment): DeviceCameraInterruption? =
    DeviceCameraInterruption(DeviceCameraInterruption.Kind.Paused, before.at).takeIf { now.sinceBoot - before.sinceBoot >= PAUSED_FROM }

/**
 * Whether Vigil was closed between [last], when the camera last ran without being turned off since,
 * and [started], when Vigil itself next did. Not by the device restarting, by an update, or for the little while after which Android
 * brings back what it closed itself.
 *
 * @param failedAt when Vigil ended for a reason no setting changes, where that's known: that isn't
 * being closed, unless it had long stopped running by then, which is a pause that ended badly.
 */
fun closedSince(last: CameraMoment, started: CameraMoment, failedAt: Instant? = null): DeviceCameraInterruption? {
    if (last.boot != started.boot || last.install != started.install) return null
    if (started.sinceBoot - last.sinceBoot < CLOSED_FROM) return null
    return when {
        failedAt == null -> DeviceCameraInterruption(DeviceCameraInterruption.Kind.Closed, last.at)
        failedAt - last.at < FAILED_WITHIN -> null
        else -> DeviceCameraInterruption(DeviceCameraInterruption.Kind.Paused, last.at)
    }
}

/** Far longer than a busy old phone keeps an app waiting. */
private val PAUSED_FROM = 1.minutes
private val CLOSED_FROM = 5.minutes

/** Longer than a running camera goes without its last moment being kept. */
private val FAILED_WITHIN = 2.minutes

/**
 * These settings after [by]. Only the first is kept until the user has seen to it, so a phone that
 * pauses Vigil every few minutes is told of once; being closed matters more than a pause. The maker's
 * list is for the user to check again, whatever they said of it.
 */
fun DeviceCameraSettings.interrupted(by: DeviceCameraInterruption): DeviceCameraSettings {
    val worse = by.kind == DeviceCameraInterruption.Kind.Closed && interruption?.kind == DeviceCameraInterruption.Kind.Paused
    return if (enabled && (interruption == null || worse)) copy(interruption = by, makerListChecked = false) else this
}

/** These settings once the user has seen to the interruption: the next one is told of again. */
fun DeviceCameraSettings.interruptionSeen(): DeviceCameraSettings = copy(interruption = null)

/** These settings once the user says whether Vigil may run in the maker's list, which sees to an interruption too. */
fun DeviceCameraSettings.makerListChecked(checked: Boolean): DeviceCameraSettings =
    copy(makerListChecked = checked, interruption = interruption.takeUnless { checked })
