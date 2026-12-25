package io.github.tiper.vigil.ui.feed

import io.github.tiper.vigil.domain.service.VideoSound

/** This platform's way of keeping a saved video's sound going, which lives with its playing of cameras' sound. */
expect val platformVideoSound: VideoSound
