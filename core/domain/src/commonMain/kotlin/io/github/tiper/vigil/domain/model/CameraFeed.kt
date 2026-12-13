package io.github.tiper.vigil.domain.model

import io.github.tiper.vigil.video.VideoFrame

/** Live state of a camera's picture. */
sealed interface CameraFeed {
    data object Connecting : CameraFeed

    /** One encoded JPEG frame. Decoding is left to the presentation layer. */
    class Frame(val jpeg: ByteArray) : CameraFeed

    /** One H.264 or H.265 picture; other frames than keyframes need every frame since the last keyframe. */
    class Video(val frame: VideoFrame) : CameraFeed

    /** Still connected, but no picture has come for a while: the last one stays up, and the next one means it's moving again. */
    data object Stalled : CameraFeed

    /** The stream is played by a platform video player, which opens [url] itself and accepts only [certificate], if given. */
    data class PlatformPlayback(val url: String, val certificate: String? = null) : CameraFeed

    /**
     * @param certificate what the camera showed, to trust it, after [FeedFailure.NewCertificate] or [FeedFailure.ChangedCertificate].
     * @param network the camera's network, as [otherNetwork] words it, when no connection was made and this device isn't on it.
     */
    data class Failed(val failure: FeedFailure, val certificate: String? = null, val network: String? = null) : CameraFeed
}

/** Why a camera's picture stopped, or never came. */
enum class FeedFailure {
    /** Nothing answers at the camera's address: it's off, or there's no way to it from here. */
    Unreachable,

    /** Something answers at the camera's address, but nothing listens on the port. */
    Refused,

    /** The camera's name isn't one the network knows. */
    UnknownHost,

    /** The camera turned down the user name and password. */
    WrongPassword,

    /** The camera won't show this to this user: they aren't allowed to, or it has locked them out for a while. */
    NotAllowed,

    /** The camera has as many viewers as it can serve, or isn't ready for one yet. */
    Busy,

    /** The camera has no such stream. */
    NotFound,

    /** The camera sends something Vigil can't play. */
    Unsupported,

    /** The connection worked and then broke. */
    Dropped,

    /** The camera's certificate is one this device doesn't trust, on a connection where Vigil can't offer to trust it. */
    Untrusted,

    /** The camera's certificate is one this device doesn't trust, and nothing else was trusted for it. */
    NewCertificate,

    /** The camera shows another certificate than the one trusted for it, which may mean someone is in between. */
    ChangedCertificate,
}

/** Whether no connection was made at all, which is when [otherNetwork] has something to say. */
val FeedFailure.isNoConnection: Boolean get() = this == FeedFailure.Unreachable || this == FeedFailure.Refused

/** Whether the camera turned the user away. Each attempt can count towards locking the account, so these are far apart. */
val FeedFailure.isSignInRefused: Boolean get() = this == FeedFailure.WrongPassword || this == FeedFailure.NotAllowed
