package io.github.tiper.vigil.feature.devicecamera

/** Which of the asks to let Vigil run in the background are on screen. */
internal data class KeepRunningPrompts(val battery: Boolean, val makerList: Boolean) {
    companion object {
        /**
         * Only while the camera is on, which is when being paused hangs its viewers: the battery ask
         * until the system allows it, the maker's list until the user says it's done, where there's one.
         */
        fun of(cameraOn: Boolean, batteryAllowed: Boolean, hasMakerList: Boolean, makerListChecked: Boolean) = KeepRunningPrompts(
            battery = cameraOn && !batteryAllowed,
            makerList = cameraOn && hasMakerList && !makerListChecked,
        )
    }
}
