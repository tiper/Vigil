package io.github.tiper.vigil.ui.feed

import io.github.tiper.vigil.domain.service.VideoSound

/** On the audio session that the cameras' sound uses, as iOS gives each app only one. */
actual val platformVideoSound: VideoSound = object : VideoSound {
    override fun begin() = AudioSession.shared.begin(AudioUse.Sound)

    override fun end() = AudioSession.shared.end(AudioUse.Sound)
}
