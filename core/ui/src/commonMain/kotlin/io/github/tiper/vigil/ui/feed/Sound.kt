package io.github.tiper.vigil.ui.feed

import io.github.tiper.vigil.domain.service.SoundDecoder

/** This platform's way of decoding cameras' sound to listen to it, which lives with its playing. */
expect val platformSoundDecoder: SoundDecoder
