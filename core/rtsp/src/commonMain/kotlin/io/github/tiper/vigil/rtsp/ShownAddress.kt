package io.github.tiper.vigil.rtsp

/**
 * [uri] as the RTSP client's log shows it, which never holds a sign-in: built from [address] and
 * [shownPath], never from the password, so however that is spelled doesn't matter.
 * - One that goes on from [address] shows [shownPath] for that part, as
 *   `/user={user}_password={password}`, or [STREAM] when there's none, and the rest after it.
 * - One on the same camera that doesn't shows [OTHER_PATH], and one elsewhere [OTHER_ADDRESS], with
 *   the parts that follow [base], the camera's own name for the stream, after it, as a track's name.
 * - A track's relative name, which isn't an address, is shown as it is.
 */
internal fun shownAddress(uri: String, address: RtspUrl, shownPath: String?, base: String): String {
    if (!RtspUrl.isAddress(uri)) return uri
    val url = runCatching { RtspUrl.parse(uri) }.getOrNull()
    url?.pathAfter(address)?.let { return address.origin + (shownPath ?: STREAM) + it }
    val where = if (url?.isOn(address) == true) address.origin + OTHER_PATH else OTHER_ADDRESS
    val track = uri.takeIf { it.startsWith(base) }?.removePrefix(base.trimEnd('/'))?.takeIf { it.isEmpty() || it.startsWith('/') }
    return where + track.orEmpty()
}

/** What the log shows for a stream's path and query that can't be shown. */
internal const val STREAM = "/<stream>"

/** What the log shows for a path on the camera that isn't the one Vigil was given. */
internal const val OTHER_PATH = "/<other path>"

/** What the log shows for an address on another server. */
internal const val OTHER_ADDRESS = "<other address>"
