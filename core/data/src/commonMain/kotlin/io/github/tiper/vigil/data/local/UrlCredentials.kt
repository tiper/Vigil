package io.github.tiper.vigil.data.local

import io.github.tiper.vigil.domain.model.Credentials
import io.github.tiper.vigil.domain.model.nameWithoutSignIn
import io.ktor.http.decodeURLPart

/** [url] without any `user:password@`, and what that said. Some cameras put them in the addresses they hand out. */
internal fun splitCredentials(url: String): Pair<String, Credentials?> {
    val start = url.indexOf("://").takeIf { it >= 0 }?.plus(3) ?: return url to null
    val end = url.indexOfAny(charArrayOf('/', '?', '#'), start).let { if (it < 0) url.length else it }
    val at = url.substring(start, end).lastIndexOf('@')
    if (at < 0) return url to null
    val userInfo = url.substring(start, start + at)
    val username = userInfo.substringBefore(':').decoded()
    return url.removeRange(start, start + at + 1) to Credentials(username, userInfo.substringAfter(':', "").decoded()).takeIf { username.isNotEmpty() }
}

/** A password can hold a `%` that was never meant to be decoded. */
private fun String.decoded(): String = runCatching { decodeURLPart() }.getOrDefault(this)

/**
 * Credentials found in the camera's addresses, moved to where the rest are kept: addresses are
 * stored in the clear and shown in the editor. A password already stored wins. The name, which is
 * shown in more places still, is left without any.
 */
internal fun CameraEntity.withCredentialsOutOfUrls(): CameraEntity {
    val (url, fromUrl) = splitCredentials(url)
    val (previewUrl, fromPreview) = previewUrl?.let(::splitCredentials) ?: (null to null)
    val found = fromUrl ?: fromPreview
    val name = nameWithoutSignIn(name)
    // A recorder's channels are grouped under its name.
    val group = group?.let(::nameWithoutSignIn)
    if (found == null && url == this.url && previewUrl == this.previewUrl && name == this.name && group == this.group) return this
    val keep = !password.isNullOrEmpty() || found == null
    return copy(
        name = name,
        group = group,
        url = url,
        previewUrl = previewUrl,
        username = if (keep) username else found.username,
        password = if (keep) password else found.password,
    )
}
