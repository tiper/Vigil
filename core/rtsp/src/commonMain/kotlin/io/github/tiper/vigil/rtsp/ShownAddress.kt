package io.github.tiper.vigil.rtsp

/**
 * [uri] as the RTSP client's log shows it, which never holds a sign-in: built from [address] and
 * [shownPath], never from the password, so however that is spelled doesn't matter.
 * - One that goes on from [address] shows [shownPath] for that part, as
 *   `/user={user}_password={password}`, or [STREAM] when there's none, and the rest after it.
 * - One on the same camera that doesn't shows [OTHER_PATH], and one elsewhere [OTHER_ADDRESS], with
 *   the parts that follow [base], the camera's own name for the stream, after it, as a track's name,
 *   unless they hold a query.
 * - One without its server, as `/live`, is one on the camera; one without only its scheme, as
 *   `//host/live`, is on that host.
 * - A track's relative name, which isn't an address, is shown as it is.
 */
internal fun shownAddress(uri: String, address: RtspUrl, shownPath: String?, base: String): String {
    val whole = address.resolve(uri)
    val wholeBase = address.resolve(base)
    if (!RtspUrl.isAddress(whole)) return whole
    val url = runCatching { RtspUrl.parse(whole) }.getOrNull()
    url?.pathAfter(address)?.let { rest ->
        val path = shownPath ?: STREAM
        // A part's `/` that the address's own path ended with, which the shown one may not.
        val slash = if (rest.isEmpty() || rest.startsWith('/') || path.endsWith('/')) "" else "/"
        return address.origin + path + slash + rest
    }
    val where = if (url?.isOn(address) == true) address.origin + OTHER_PATH else OTHER_ADDRESS
    val track = whole.takeIf { it.startsWith(wholeBase) }?.removePrefix(wholeBase.trimEnd('/'))?.takeIf { (it.isEmpty() || it.startsWith('/')) && '?' !in it }
    return where + track.orEmpty()
}

/** [uri] made whole, as some cameras give their base: without its scheme it takes this one's, and without its server too it's on this one. */
private fun RtspUrl.resolve(uri: String): String = when {
    uri.startsWith("//") -> origin.substringBefore("//") + uri
    uri.startsWith('/') -> origin + uri
    else -> uri
}

/** What the log shows for a stream's path and query that can't be shown. */
internal const val STREAM = "/<stream>"

/** What the log shows for a path on the camera that isn't the one Vigil was given. */
internal const val OTHER_PATH = "/<other path>"

/** What the log shows for an address on another server. */
internal const val OTHER_ADDRESS = "<other address>"
