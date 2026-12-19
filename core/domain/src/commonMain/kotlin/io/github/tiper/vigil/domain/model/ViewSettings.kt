package io.github.tiper.vigil.domain.model

/** How the camera list is presented. Persisted across launches. */
data class ViewSettings(
    val layout: GridLayout = GridLayout.Auto,
    /** `null` shows every camera. */
    val group: String? = null,
    /** The order groups were put in on this device. Until one is moved it's empty, and they go by name. */
    val groupOrder: List<String> = emptyList(),
    /** Codec, resolution, frame rate and data rate over each camera's picture. */
    val showStreamStats: Boolean = false,
    /** Android: keep watching for motion with Vigil closed, at the cost of a notification and some battery. */
    val watchInBackground: Boolean = false,
    /** When motion is logged but doesn't alert; `null` for never. */
    val quietHours: QuietHours? = null,
    /** The tip about aiming a camera by its picture has been shown. */
    val aimTipSeen: Boolean = false,
    /** The cameras this device records by itself. Each device decides for itself, so this isn't synced with the cameras. */
    val recording: Map<CameraId, RecordingMode> = emptyMap(),
    /**
     * This device's alert settings for each camera. Never synced: a device is alerted only for what
     * it asked to be, and a camera that isn't here alerts for nothing.
     */
    val ownAlerts: Map<CameraId, MotionSettings> = emptyMap(),
    /**
     * Whether the alert settings cameras used to share have been taken over as this device's own,
     * once, so what alerted before still does; until then a camera follows them.
     */
    val alertsTakenOver: Boolean = false,
    val retention: FootageRetention = FootageRetention(),
)

/**
 * A daily stretch of time, from minute of the day [start] up to [end], running past midnight if it
 * ends earlier than it starts. Starting and ending at the same time, it lasts all day.
 */
data class QuietHours(val start: Int, val end: Int) {
    operator fun contains(minute: Int): Boolean = when {
        start < end -> minute in start until end
        start > end -> minute >= start || minute < end
        else -> true
    }
}

enum class GridLayout(val columns: Int?) {
    /** As many columns as fit the screen. */
    Auto(null),
    One(1),
    TwoByTwo(2),
    ThreeByThree(3),
    FourByFour(4),
    ;

    /** Cameras per page on the fullscreen wall. */
    fun camerasPerPage(cameraCount: Int): Int {
        val columns = columns ?: when {
            cameraCount <= 1 -> 1
            cameraCount <= 4 -> 2
            cameraCount <= 9 -> 3
            else -> 4
        }
        return columns * columns
    }
}
