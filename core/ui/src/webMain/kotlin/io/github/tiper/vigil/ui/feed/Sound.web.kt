package io.github.tiper.vigil.ui.feed

import io.github.tiper.vigil.domain.service.PcmOnly
import io.github.tiper.vigil.domain.service.SoundDecoder

/** Browsers get cameras' sound only inside the relay's stream, for the `<video>` element to play. */
actual val platformSoundDecoder: SoundDecoder = object : SoundDecoder {
    override val isAvailable = false

    override fun open(): SoundDecoder.Decoding = PcmOnly
}
