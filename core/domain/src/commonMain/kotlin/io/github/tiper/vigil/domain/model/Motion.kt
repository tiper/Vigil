package io.github.tiper.vigil.domain.model

import kotlin.time.ExperimentalTime
import kotlin.time.Instant

data class MotionSettings(
    val enabled: Boolean = false,
    val sensitivity: MotionSensitivity = MotionSensitivity.Medium,
    /** Parts of the picture to leave out: cells of a [MotionGrid], as the camera sends the picture. */
    val ignored: Set<Int> = emptySet(),
    /** What to alert for, of what the camera can tell apart; empty for anything that moves. */
    val alertFor: Set<Detection> = emptySet(),
    /** Whether to save a short video of each event, starting a little before it. */
    val clips: Boolean = false,
    /**
     * How loud a sound has to be, over what the camera usually hears, to alert; `null` not to listen.
     * Separate from [enabled]: a camera can be listened to without being watched, as a baby monitor is.
     */
    val sound: SoundSensitivity? = null,
) {
    /** Whether anything alerts at all: what the camera sees, or what it hears. */
    val alerts: Boolean get() = enabled || sound != null

    /** Whether a camera reporting [detection] is alerted for, as long as it is watched at all. */
    fun wants(detection: Detection): Boolean = alertFor.isEmpty() || detection in alertFor
}

/** [camera] with the alert settings this device has for it: its own, as nothing else alerts here. */
fun ViewSettings.alerting(camera: Camera): Camera =
    camera.copy(motion = ownAlerts[camera.id] ?: if (alertsTakenOver) MotionSettings() else camera.motion)

/** What a camera says it saw, the likeliest to matter first. Vendors name these freely, so most cameras only ever say [Motion]. */
enum class Detection {
    Person,
    Vehicle,
    Animal,
    Line,

    /** Something heard rather than seen, by Vigil or by the camera: a baby crying, a dog barking, a door. */
    Sound,
    Motion,
    ;

    companion object {
        /** Everything but plain [Motion]: what a camera can tell apart in its own detections. */
        val named: List<Detection> = entries - Motion
    }
}

/** The picture divided into the same number of rows as columns, which still holds turned sideways. */
object MotionGrid {
    const val SIDE = 10

    /** The cell of the camera's picture that shows at [column] and [row] of the picture as [turned]. */
    fun cell(column: Int, row: Int, turned: PictureOrientation): Int {
        val x = if (turned.mirrored) SIDE - 1 - column else column
        return when (turned.rotation) {
            Rotation.None -> row * SIDE + x
            Rotation.Quarter -> (SIDE - 1 - x) * SIDE + row
            Rotation.Half -> (SIDE - 1 - row) * SIDE + SIDE - 1 - x
            Rotation.ThreeQuarters -> x * SIDE + SIDE - 1 - row
        }
    }
}

/** How much of the picture has to change, after ignoring whole-image brightness shifts. */
enum class MotionSensitivity(val changedFraction: Float) {
    Low(0.06f),
    Medium(0.02f),
    High(0.006f),
}

/**
 * How far above a camera's usual background a sound must rise, in decibels, to count. A quiet
 * bedroom leaves a crying baby far above it, so [High] suits it; a room with a television on
 * needs [Low], or every raised voice alerts.
 */
enum class SoundSensitivity(val decibels: Float) {
    Low(20f),
    Medium(14f),
    High(8f),
}

@OptIn(ExperimentalTime::class)
class MotionEvent(
    val id: String,
    val cameraId: CameraId,
    val cameraName: String,
    val at: Instant,
    /**
     * The frame that triggered the event, on alerts. Events read back from the log leave it out,
     * since hundreds of them would fill the memory: get it with
     * [MotionEventRepository.picture][io.github.tiper.vigil.domain.repository.MotionEventRepository.picture].
     */
    val jpeg: ByteArray?,
    /** How the camera's pictures are turned, for showing the picture. */
    val orientation: PictureOrientation = PictureOrientation(),
    /** `false` when the camera reported the event but gave no picture. */
    val hasPicture: Boolean = jpeg != null,
    val detection: Detection = Detection.Motion,
    /** The name of the video saved of it, among the recordings, if there is one. */
    val clip: String? = null,
)

/**
 * A greyscale thumbnail of a frame: one value (0–255) per cell, row by row. Motion detection
 * only needs coarse brightness, so cells can be as big as 8×8 pixels.
 */
class LumaFrame(val width: Int, val height: Int, val values: IntArray) {
    init {
        require(values.size == width * height)
    }
}
