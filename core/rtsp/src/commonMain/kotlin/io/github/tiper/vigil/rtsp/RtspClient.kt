package io.github.tiper.vigil.rtsp

import io.github.tiper.vigil.video.pictureSize
import kotlin.concurrent.Volatile
import kotlin.coroutines.cancellation.CancellationException
import kotlin.random.Random
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Plays the first H.264 track of an RTSP camera, and optionally its sound, with RTP interleaved on the RTSP connection
 * (TCP), which works through NAT and firewalls and loses nothing. Supports Basic and Digest
 * authentication; credentials can also be part of [url].
 *
 * @param clock what tells how long the camera has said nothing; tests pass their own.
 * @param shownPath [url]'s path and query as the log shows them, with `{user}` and `{password}` for
 * any sign-in in them, as the shared stream paths have it; `null` for one that can't be shown, which
 * the log shows as `<stream>`.
 */
class RtspClient(
    url: String,
    username: String? = null,
    password: String? = null,
    private val connector: RtspConnector,
    private val timeout: Duration = DEFAULT_TIMEOUT,
    private val certificate: String? = null,
    private val clock: TimeSource = TimeSource.Monotonic,
    private val shownPath: String? = null,
) {
    private val address = RtspUrl.parse(url)
    private val username = username ?: address.username
    private val password = password ?: address.password.orEmpty()

    private fun log(message: () -> String) = RtspLog.log(username, password, message = message)

    /**
     * How the camera last took the sign-in, for the next connection to sign in at once instead of
     * being refused first. One it refuses is forgotten.
     */
    @Volatile
    private var signIn: Authenticator? = null

    /** Whether to keep [signIn] at all: not for a camera that hung up on one. */
    @Volatile
    private var keepSignIn = true

    /** Whether the camera hung up on a GET_PARAMETER keep-alive: from then on, OPTIONS keeps it going. */
    @Volatile
    private var hangsUpOnGetParameter = false

    /**
     * Whether the camera wants OPTIONS before it describes the stream. Most don't, and asking
     * costs a round trip on every connection, so it's only learned from one that won't answer.
     */
    @Volatile
    private var optionsFirst = false

    /**
     * Connects and emits the pictures as [VideoMedia] until the camera stops, which throws
     * [RtspException]. Stopping collection disconnects.
     *
     * With [audio], the camera's sound comes too, as [AudioFrame]s, when it has a track Vigil can
     * play (G.711, L16 or AAC), after a [MediaTracks] saying which. Cameras that refuse the sound
     * still play their video.
     */
    fun media(audio: Boolean = true): Flow<RtspMedia> = play(audio)

    private fun play(audio: Boolean): Flow<RtspMedia> = flow {
        val asked = optionsFirst
        val kept = keepSignIn
        try {
            play(audio) { emit(it) }
        } catch (e: RtspException) {
            // One that hung up on the description gets OPTIONS first; one that hung up on the last
            // connection's sign-in is asked without it. Either once.
            val wantsOptions = !asked && optionsFirst
            val hungUpOnSignIn = kept && !keepSignIn
            if (!wantsOptions && !hungUpOnSignIn) throw e
            log { if (wantsOptions) "Trying again with OPTIONS first" else "Trying again without the last sign-in" }
            play(audio) { emit(it) }
        }
    }

    private suspend fun play(audio: Boolean, onMedia: suspend (RtspMedia) -> Unit) {
        val transport = connect()
        val session = Session(transport)
        try {
            session.play(audio, onMedia)
        } finally {
            withContext(NonCancellable) {
                withTimeoutOrNull(1.seconds) { session.teardown() }
                transport.close()
            }
        }
    }

    /**
     * Asks the camera what [url] streams, without playing it.
     *
     * @throws RtspException if the camera can't be reached or doesn't speak RTSP.
     */
    suspend fun probe(): RtspProbe {
        val transport = connect()
        try {
            return Session(transport).probe()
        } finally {
            transport.close()
        }
    }

    /** Whether the camera has a speaker that [talk] can play through: ONVIF's audio back channel, in G.711. */
    suspend fun hasBackchannel(): Boolean {
        val transport = connect()
        try {
            return Session(transport).backchannel() != null
        } finally {
            transport.close()
        }
    }

    /**
     * Plays [pcm], 8 kHz 16-bit little-endian mono, out of the camera's speaker, returning when it
     * has all been sent.
     *
     * @throws RtspException if the camera refuses, or turns out to have no speaker.
     */
    suspend fun talk(pcm: ByteArray) {
        val transport = connect()
        val session = Session(transport)
        try {
            session.talk(pcm)
        } finally {
            withContext(NonCancellable) {
                withTimeoutOrNull(1.seconds) { session.teardown() }
                transport.close()
            }
        }
    }

    /**
     * What the camera says its [names] parameters are, of those it knows: a Vigil camera's light
     * and lens, say. Empty for one that knows none of them, which is most cameras.
     */
    suspend fun parameters(vararg names: String): Map<String, String> = exchangeParameters("GET_PARAMETER", names.joinToString("\r\n"))
        ?: emptyMap()

    /**
     * Sets the camera's [name] parameter to [value].
     *
     * @throws RtspException if the camera refuses, or knows no such parameter.
     */
    suspend fun setParameter(name: String, value: String) {
        exchangeParameters("SET_PARAMETER", "$name: $value")?.takeIf { it[name] == value }
            ?: throw RtspException("The camera didn't set $name", RtspException.Reason.Unsupported)
    }

    private suspend fun exchangeParameters(method: String, body: String): Map<String, String>? {
        val transport = connect()
        try {
            return Session(transport).parameters(method, body)
        } finally {
            transport.close()
        }
    }

    /**
     * A camera that doesn't answer is an [RtspException] like any other failure. A plain timeout
     * would be taken for cancellation, which callers retrying failed streams don't catch.
     */
    private suspend fun connect(): RtspTransport {
        log { "Connecting to ${address.host}:${address.port}${if (address.secure) " (TLS)" else ""}" }
        val transport = try {
            withTimeoutOrNull(timeout) { connector.connect(address.host, address.port, address.secure, certificate) }
        } catch (e: Exception) {
            log { "Couldn't connect: ${e::class.simpleName}: ${e.message}" }
            throw e
        }
        if (transport == null) log { "No connection after $timeout" }
        return transport ?: throw RtspException("Couldn't reach ${address.host}:${address.port}", RtspException.Reason.Unreachable)
    }

    private inner class Session(private val transport: RtspTransport) {
        private val reader = RtspReader(transport, timeout, clock)
        private val writing = Mutex()
        private var cseq = 0
        private var sessionId: String? = null

        @Volatile
        private var authenticator: Authenticator? = signIn.takeIf { keepSignIn }

        /** How far [authenticator] got on this connection: once taken, a refusal isn't about the password. */
        @Volatile
        private var signInHere = SignInHere.None
        private var base = address.toString()

        /** What keeps the session going; until the camera says what it takes, OPTIONS, which they all do. */
        @Volatile
        private var keepAliveMethod: String? = null

        /** The last keep-alive's CSeq and method, to know its answer by. */
        @Volatile
        private var keepAlive: Pair<Int, String>? = null

        /** Whether the last keep-alive was one sent again with a new nonce, and none has been taken since. */
        private var renewed = false

        suspend fun play(withAudio: Boolean, onMedia: suspend (RtspMedia) -> Unit) {
            if (optionsFirst) learnKeepAlive(request("OPTIONS", address.toString()))
            val describe = describe()
            base =describe.header("Content-Base") ?: describe.header("Content-Location") ?: base
            val track = VideoTrack.fromSdp(describe.body) ?: throw RtspException("The camera has no H.264 or H.265 video", RtspException.Reason.Unsupported)

            val setup = request("SETUP", resolve(track.control), "Transport" to "RTP/AVP/TCP;unicast;interleaved=0-1")
            val sessionHeader = startSession(setup)
            val sessionTimeout = SESSION_TIMEOUT.find(sessionHeader)?.groupValues?.get(1)?.toIntOrNull() ?: 60
            val channel = setup.rtpChannel() ?: 0
            val audio = if (withAudio) AudioTrack.fromSdp(describe.body)?.takeIf { it.control != track.control } else null
            val audioChannel = audio?.let { setUpAudio(it) }
            request("PLAY", base, "Range" to "npt=0.000-")
            if (withAudio) onMedia(MediaTracks(audio?.format?.takeIf { audioChannel != null }))

            val depacketizer = VideoDepacketizer(track.codec, track.parameterSets)
            val audioDepacketizer = audio?.let(::AudioDepacketizer)
            coroutineScope {
                // A stream is many reads: one watchdog times them.
                val watching = launch { reader.watch() }
                val keepingAlive = launch {
                    while (true) {
                        delay((sessionTimeout / 2).coerceAtLeast(5).seconds)
                        val method = keepAliveMethod ?: "OPTIONS"
                        send(method, base) { keepAlive = it to method }
                    }
                }
                try {
                    var lastVideo = clock.markNow()
                    while (true) {
                        // Answers to keep-alives and RTCP packets are read, and only keep-alives' looked at.
                        val message = try {
                            reader.next()
                        } catch (e: RtspException) {
                            if (e.reason == RtspException.Reason.Dropped && keepAlive?.second == "GET_PARAMETER") {
                                log { "Hung up on with GET_PARAMETER unanswered: keeping alive with OPTIONS from now on" }
                                hangsUpOnGetParameter = true
                            }
                            throw e
                        }
                        // A camera whose encoder hung can keep sending these, and its picture would look live.
                        if (lastVideo.elapsedNow() > VIDEO_TIMEOUT) throw RtspException("No video for $VIDEO_TIMEOUT")
                        if (message is RtspMessage.Response) keptAlive(message)
                        if (message !is RtspMessage.Interleaved) continue
                        when (message.channel) {
                            channel -> {
                                lastVideo = clock.markNow()
                                depacketizer.push(message.buffer, message.offset, message.length).forEach { onMedia(VideoMedia(it)) }
                            }
                            audioChannel -> audioDepacketizer?.push(message.buffer, message.offset, message.length)?.forEach { onMedia(it) }
                        }
                    }
                } finally {
                    keepingAlive.cancel()
                    watching.cancel()
                }
            }
        }

        /**
         * What [address] streams. A camera that wants OPTIONS first and refuses the description
         * without it is asked again; one that hangs up is, on the next connection. One that says
         * nothing is asked OPTIONS there and then: waiting for them, it answers and describes the
         * stream; away, it stays silent, and isn't waited on for long. One that hangs up on an
         * earlier connection's sign-in may only mind that.
         */
        private suspend fun describe(): RtspMessage.Response {
            val first = !optionsFirst
            val carried = authenticator != null
            val headers = arrayOf("Accept" to "application/sdp")
            var response = try {
                signedIn("DESCRIBE", address.toString(), headers)
            } catch (e: RtspException) {
                if (!first || carried) throw e
                if (e.reason == RtspException.Reason.Dropped) optionsFirst = true
                if (e.reason != RtspException.Reason.Unreachable) throw e
                val options = try {
                    exchange("OPTIONS", address.toString(), emptyArray(), wait = timeout / 4)
                } catch (_: RtspException) {
                    throw e
                }
                if (options.status >= 300) throw e
                log { "Asking again now that OPTIONS were answered" }
                learnKeepAlive(options)
                // Only one that then answers was waiting for them.
                signedIn("DESCRIBE", address.toString(), headers).also { optionsFirst = true }
            }
            if (first && response.status >= 300 && response.status !in CLEAR_REFUSALS) {
                log { "Asking OPTIONS first" }
                optionsFirst = true
                learnKeepAlive(request("OPTIONS", address.toString()))
                response = signedIn("DESCRIBE", address.toString(), headers)
            }
            return checked("DESCRIBE", response)
        }

        /**
         * Keeps the session going as [options] says the camera can: with GET_PARAMETER if it lists
         * it, unless it hung up on one before.
         */
        private fun learnKeepAlive(options: RtspMessage.Response) {
            val listed = "GET_PARAMETER" in options.header("Public").orEmpty()
            keepAliveMethod = if (listed && !hangsUpOnGetParameter) "GET_PARAMETER" else "OPTIONS"
        }

        /** Learns from the answer to a keep-alive what to keep the session going with next. */
        private suspend fun keptAlive(response: RtspMessage.Response) {
            val (cseq, method) = keepAlive ?: return
            val answered = response.header("CSeq")?.trim()?.toIntOrNull()
            // One that doesn't say what it answers is taken for this: nothing else is asked while streaming.
            if (answered != null && answered != cseq) return
            keepAlive = null
            if (response.status == 401 && signInHere == SignInHere.Accepted && !renewed && signAfresh(response)) {
                // Only its nonce had expired; the session would too, unanswered.
                renewed = true
                send(method, base) { keepAlive = it to method }
                return
            }
            // A renewed one refused too was the password, which isn't tried again until one is taken.
            if (response.status != 401) renewed = false
            when {
                method == "OPTIONS" && response.status < 300 -> learnKeepAlive(response)
                // Some cameras list it and then refuse it.
                method == "GET_PARAMETER" && response.status >= 300 -> {
                    log { "<- ${response.status} to GET_PARAMETER: keeping alive with OPTIONS" }
                    keepAliveMethod = "OPTIONS"
                }
            }
        }

        /** Sets up [audio] on interleaved channels 2-3; returns the camera's RTP channel, or `null` if it refused. */
        private suspend fun setUpAudio(audio: AudioTrack): Int? {
            val setup = signedIn("SETUP", resolve(audio.control), arrayOf("Transport" to "RTP/AVP/TCP;unicast;interleaved=2-3"))
            if (setup.status >= 300) return null
            return setup.rtpChannel() ?: 2
        }

        suspend fun probe(): RtspProbe {
            val describe = signedIn("DESCRIBE", address.toString(), arrayOf("Accept" to "application/sdp"))
            return when {
                describe.status == 401 -> RtspProbe.Unauthorized
                describe.status >= 300 -> RtspProbe.NotFound(describe.status)
                else -> VideoTrack.fromSdp(describe.body)
                    ?.let { track ->
                        val size = track.sps?.let { runCatching { pictureSize(track.codec, it) }.getOrNull() }
                        RtspProbe.Video(track.codec.name, size?.first, size?.second)
                    }
                    ?: videoCodec(describe.body)?.let { RtspProbe.Video(it, null, null) }
                    ?: RtspProbe.NotFound(describe.status)
            }
        }

        /** The camera's speaker, from what it describes with and without [BACKCHANNEL]. */
        suspend fun backchannel(): BackchannelTrack? {
            val plain = signedIn("DESCRIBE", address.toString(), arrayOf("Accept" to "application/sdp"))
            if (plain.status >= 300) return null
            val described = signedIn("DESCRIBE", address.toString(), arrayOf("Accept" to "application/sdp", "Require" to BACKCHANNEL))
            if (described.status >= 300) return null
            base = described.header("Content-Base") ?: described.header("Content-Location") ?: base
            return BackchannelTrack.fromSdp(described.body, plain.body)
        }

        suspend fun talk(pcm: ByteArray) {
            val track = backchannel() ?: throw RtspException("The camera has no speaker", RtspException.Reason.Unsupported)
            val setup = request("SETUP", resolve(track.control), "Transport" to "RTP/AVP/TCP;unicast;interleaved=0-1", "Require" to BACKCHANNEL)
            startSession(setup)
            val channel = setup.rtpChannel() ?: 0
            request("PLAY", base, "Range" to "npt=now-", "Require" to BACKCHANNEL)

            val started = TimeSource.Monotonic.markNow()
            coroutineScope {
                // Whatever the camera says meanwhile, such as RTCP, mustn't fill up the connection.
                val listening = launch {
                    try {
                        while (true) reader.next()
                    } catch (_: RtspException) {
                        // A camera with nothing to say.
                    }
                }
                backchannelPackets(pcm, track, channel, Random.nextInt()).forEachIndexed { index, packet ->
                    writing.withLock { transport.write(packet) }
                    delay(PACKET_MS.milliseconds * (index + 1) - started.elapsedNow())
                }
                listening.cancel()
            }
        }

        /** Notes the session [setup] started; returns its `Session` header. */
        private fun startSession(setup: RtspMessage.Response): String {
            val header = setup.header("Session") ?: throw RtspException("The camera didn't start a session")
            sessionId = header.substringBefore(';').trim()
            return header
        }

        /** The interleaved channel the camera chose, from its answer to a SETUP. */
        private fun RtspMessage.Response.rtpChannel(): Int? =
            INTERLEAVED.find(header("Transport").orEmpty())?.groupValues?.get(1)?.toIntOrNull()

        /** The parameters the camera answers [body] with, or `null` if it refuses. */
        suspend fun parameters(method: String, body: String): Map<String, String>? {
            val response = signedIn(method, address.toString(), arrayOf("Content-Type" to "text/parameters"), body = "$body\r\n")
            if (response.status == 401) throw RtspException("Wrong user name or password", RtspException.Reason.Unauthorized)
            if (response.status >= 300) return null
            return response.body.lineSequence()
                .map { line -> line.split(':', limit = 2) }
                .filter { it.size == 2 }
                .associate { (name, value) -> name.trim().lowercase() to value.trim().lowercase() }
        }

        /** Ends the session, if the connection is still there to say so: failing to doesn't hide why it ended. */
        suspend fun teardown() {
            if (sessionId == null) return
            try {
                send("TEARDOWN", base)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // Already gone.
            }
        }

        /** Sends a request and waits for its response, failing unless it succeeded. */
        private suspend fun request(method: String, uri: String, vararg headers: Pair<String, String>): RtspMessage.Response =
            checked(method, signedIn(method, uri, headers))

        /** [response] to [method], unless it's a refusal, which is thrown. */
        private fun checked(method: String, response: RtspMessage.Response): RtspMessage.Response {
            val reason = when (response.status) {
                in 0..299 -> return response
                401 -> throw RtspException("Wrong user name or password", RtspException.Reason.Unauthorized)
                403 -> RtspException.Reason.Forbidden
                // Too many viewers for its bandwidth, or not ready to serve one.
                453, 503 -> RtspException.Reason.Busy
                // It won't send over the RTSP connection, the only way Vigil takes video.
                461 -> RtspException.Reason.Unsupported
                404 -> RtspException.Reason.NotFound
                else -> RtspException.Reason.Dropped
            }
            throw RtspException("$method failed: ${response.status} ${response.reason}".trim(), reason)
        }

        /** Sends a request and waits for its response, signing in when the camera asks. */
        private suspend fun signedIn(method: String, uri: String, headers: Array<out Pair<String, String>>, body: String = ""): RtspMessage.Response {
            var response = if (authenticator != null && signInHere == SignInHere.None) {
                try {
                    exchange(method, uri, headers, body)
                } catch (e: RtspException) {
                    // An earlier connection's sign-in the camera hung up on, or ignored, isn't used
                    // again; one that hangs up on it would every time, so it gets none from now on.
                    if (e.reason == RtspException.Reason.Dropped) keepSignIn = false
                    signIn = null
                    throw e
                }
            } else {
                exchange(method, uri, headers, body)
            }
            if (authenticator != null && signInHere == SignInHere.None && response.status >= 400) {
                // Signed in as on an earlier connection, which this one may not take, as when its
                // nonce has expired: as if new. A refusal says how to sign in; anything else, asked
                // again without, will.
                authenticator = null
                signIn = null
                if (response.status != 401) response = exchange(method, uri, headers, body)
            }
            if (response.status == 401 && authenticator == null && username != null) {
                if (!signAfresh(response)) throw RtspException("The camera asks for an unsupported kind of sign-in", RtspException.Reason.Unsupported)
                signInHere = SignInHere.Asked
                response = exchange(method, uri, headers, body)
            }
            // Some cameras' nonces are good for one request, or expire while in use. A password
            // refused isn't tried again: some lock the account after a few.
            val renewable = signInHere == SignInHere.Accepted ||
                signInHere == SignInHere.Asked && Authenticator.isStale(response.headers("WWW-Authenticate"))
            if (response.status == 401 && renewable && signAfresh(response)) {
                response = exchange(method, uri, headers, body)
            }
            // Cameras, Vigil's own among them, answer OPTIONS whatever the sign-in, so that says
            // nothing about whether an earlier connection's will do.
            if (authenticator != null && response.status < 400 && method != "OPTIONS") signInHere = SignInHere.Accepted
            signIn = authenticator.takeIf { response.status != 401 && keepSignIn }
            return response
        }

        /** Signs what comes next as [refusal] asks; `false` if it asks for nothing Vigil can give. */
        private fun signAfresh(refusal: RtspMessage.Response): Boolean {
            authenticator = Authenticator.forChallenges(refusal.headers("WWW-Authenticate"), username ?: return false, password) ?: return false
            return true
        }

        /**
         * Sends a request and waits up to [wait] for its response. The answer to an earlier request,
         * come late, isn't taken for it.
         */
        private suspend fun exchange(
            method: String,
            uri: String,
            headers: Array<out Pair<String, String>>,
            body: String = "",
            wait: Duration = timeout,
        ): RtspMessage.Response {
            var sequence = 0
            send(method, uri, *headers, body = body) { sequence = it }
            log { "-> $method ${shown(uri)}${if (authenticator != null) " (signed in)" else ""}" }
            var skipped = 0
            val response = withTimeoutOrNull(wait) {
                var response: RtspMessage.Response? = null
                while (response == null) {
                    response = (reader.next() as? RtspMessage.Response)?.takeIf { (it.header("CSeq")?.trim()?.toIntOrNull() ?: sequence) == sequence }
                    if (response == null) skipped++
                }
                response
            }
            if (response == null) {
                log { "<- nothing for $method after $wait${if (skipped > 0) ", $skipped other messages" else ""}" }
                throw RtspException("The camera didn't answer $method", RtspException.Reason.Unreachable)
            }
            log { response.summary() }
            return response
        }

        /**
         * The status, and the headers that explain a refusal or a stream, without anything secret.
         * Its addresses are shown against the base it gives, as the next requests will be.
         */
        private fun RtspMessage.Response.summary() = buildString {
            val base = header("Content-Base") ?: header("Content-Location") ?: base
            append("<- $status $reason")
            headers("WWW-Authenticate").takeIf { it.isNotEmpty() }?.let { append(", sign-in: " + it.joinToString { it.substringBefore(' ') }) }
            listOf("Public", "Content-Base", "Content-Type", "Transport", "Session").forEach { name ->
                header(name)?.let { append(", $name: ${if (name == "Content-Base") shown(it, base) else it}") }
            }
            if (body.isNotEmpty()) {
                append(", body ${body.length} chars")
                body.lineSequence().filter { it.startsWith("m=") || it.startsWith("a=rtpmap") || it.startsWith(CONTROL) }.forEach {
                    append("\n   ${if (it.startsWith(CONTROL)) CONTROL + shown(it.removePrefix(CONTROL), base) else it}")
                }
            }
        }

        private fun shown(uri: String, base: String = this.base) = shownAddress(uri, address, shownPath, base)

        /** Sends a request without waiting for its answer, which can come at once: [numbered] is told its CSeq before. */
        private suspend fun send(method: String, uri: String, vararg headers: Pair<String, String>, body: String = "", numbered: (Int) -> Unit = {}) {
            val sequence = ++cseq
            numbered(sequence)
            val lines = buildList {
                add("$method $uri RTSP/1.0")
                add("CSeq: $sequence")
                add("User-Agent: Vigil")
                sessionId?.let { add("Session: $it") }
                authenticator?.let { add("Authorization: ${it.authorization(method, uri)}") }
                headers.forEach { (name, value) -> add("$name: $value") }
                if (body.isNotEmpty()) add("Content-Length: ${body.encodeToByteArray().size}")
            }
            // A line break from an address, a user name or the camera itself would start a header, or a request, of its own.
            if (lines.any { '\r' in it || '\n' in it }) throw RtspException("A line break in an RTSP request")
            val text = lines.joinToString("\r\n", postfix = "\r\n\r\n") + body
            writing.withLock { transport.write(text.encodeToByteArray()) }
        }

        private fun resolve(control: String?): String = when {
            control.isNullOrEmpty() || control == "*" -> base
            RtspUrl.isAddress(control) -> control
            else -> base.trimEnd('/') + "/" + control
        }
    }

    companion object {
        val DEFAULT_TIMEOUT = 10.seconds
    }
}

private val VIDEO_TIMEOUT = 20.seconds

private const val CONTROL = "a=control:"

/** Answers to DESCRIBE that OPTIONS won't change; asking again would be one more sign-in refused. */
private val CLEAR_REFUSALS = setOf(401, 403, 404)

/** How far a connection's sign-in got: not yet used, asked for by the camera, or taken by it. */
private enum class SignInHere { None, Asked, Accepted }
private val SESSION_TIMEOUT = Regex("timeout=(\\d+)")
private val INTERLEAVED = Regex("interleaved=(\\d+)")

