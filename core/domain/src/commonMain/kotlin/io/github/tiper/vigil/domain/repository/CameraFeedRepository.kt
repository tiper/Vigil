package io.github.tiper.vigil.domain.repository

import io.github.tiper.vigil.domain.model.AudioChunk
import io.github.tiper.vigil.domain.model.Camera
import io.github.tiper.vigil.domain.model.CameraFeed
import io.github.tiper.vigil.domain.model.StreamStats
import kotlinx.coroutines.flow.Flow

interface CameraFeedRepository {
    /**
     * The live picture of [camera]: JPEG frames, H.264 frames, or a URL for a platform player.
     * Long-lived: it reconnects on failure until the collector is cancelled.
     */
    fun frames(camera: Camera): Flow<CameraFeed>

    /**
     * The camera's own encoded stream to record, including where [frames] only hands a platform
     * player an address. Fails nothing if no connection is possible: it just stays empty.
     */
    fun encodedFrames(camera: Camera): Flow<CameraFeed>

    /** Cuts the wait before reconnecting to [camera] short, when it's waiting. */
    fun retry(camera: Camera)

    /**
     * What [camera]'s connection is receiving, while something watches [frames]; `null` while it
     * connects, or where a platform player receives the stream.
     */
    fun stats(camera: Camera): Flow<StreamStats?>

    /**
     * [camera]'s sound, while something watches [frames]. Empty for cameras without sound, and
     * where a platform player receives the stream.
     */
    fun audio(camera: Camera): Flow<AudioChunk>
}
