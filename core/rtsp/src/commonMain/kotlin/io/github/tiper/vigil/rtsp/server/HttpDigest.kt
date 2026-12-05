package io.github.tiper.vigil.rtsp.server

import io.github.tiper.vigil.rtsp.Authenticator
import io.github.tiper.vigil.rtsp.Md5
import kotlin.random.Random
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.TimeMark
import kotlin.time.TimeSource
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update

/**
 * HTTP Digest sign-in (RFC 7616, MD5 with `qop=auth`), for what the device camera serves over plain
 * HTTP beside ONVIF: the snapshot. Recorders fetch the snapshot address ONVIF hands them with the
 * camera's user name and password, and Digest is what they all speak; so does Vigil's own viewer.
 *
 * Each request comes on a connection of its own, so the nonce a client was given has to outlive
 * it: the last [MAX_NONCES] handed out are honoured for [NONCE_LIFETIME]. A client that comes back
 * with an older one is simply asked again.
 *
 * @param nonce a fresh, unguessable nonce; the device passes one from a secure source.
 */
class HttpDigest(
    private val username: String,
    private val password: String,
    private val realm: String = REALM,
    private val nonce: () -> String = { Random.nextBytes(16).toHex() },
    private val time: TimeSource = TimeSource.Monotonic,
) {
    private val issued = MutableStateFlow<List<Pair<String, TimeMark>>>(emptyList())

    /** The `WWW-Authenticate` value of a 401: a new nonce to sign the next try with. */
    fun challenge(): String {
        val fresh = nonce()
        val until = time.markNow() + NONCE_LIFETIME
        issued.update { all -> (all.filter { it.second.hasNotPassedNow() } + (fresh to until)).takeLast(MAX_NONCES) }
        return "Digest realm=\"$realm\", qop=\"auth\", nonce=\"$fresh\", algorithm=MD5"
    }

    /**
     * `true` for the right user name and password, `false` for the wrong ones, and `null` for no
     * sign-in at all, or one with a nonce that ran out: the last two are asked again.
     *
     * @param method the request's method, which the digest covers.
     * @param authorization the request's `Authorization` header, if it sent one.
     */
    fun check(method: String, authorization: String?): Boolean? {
        val header = authorization?.trim() ?: return null
        if (!header.startsWith("Digest ", ignoreCase = true)) return null
        val fields = Authenticator.parameters(header.substringAfter(' '))
        val given = fields["nonce"] ?: return null
        if (issued.value.none { it.first == given && it.second.hasNotPassedNow() }) return null
        if (fields["username"] != username || fields["realm"] != realm) return false
        val ha1 = Md5.hex("$username:$realm:$password")
        val ha2 = Md5.hex("$method:${fields["uri"].orEmpty()}")
        val qop = fields["qop"]
        val expected = if (qop != null) {
            Md5.hex("$ha1:$given:${fields["nc"].orEmpty()}:${fields["cnonce"].orEmpty()}:$qop:$ha2")
        } else {
            Md5.hex("$ha1:$given:$ha2")
        }
        return expected == fields["response"]?.lowercase()
    }

    private companion object {
        const val REALM = "Vigil"

        /** Long enough for a recorder polling stills to keep its nonce between pictures. */
        val NONCE_LIFETIME: Duration = 10.minutes
        const val MAX_NONCES = 64

        fun ByteArray.toHex() = joinToString("") { (it.toInt() and 0xFF).toString(16).padStart(2, '0') }
    }
}
