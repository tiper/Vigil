package io.github.tiper.vigil.rtsp.server

import io.github.tiper.vigil.rtsp.Authenticator
import io.github.tiper.vigil.rtsp.BACKCHANNEL
import io.github.tiper.vigil.rtsp.Md5
import io.github.tiper.vigil.rtsp.RtspException
import io.github.tiper.vigil.rtsp.RtspMessage
import io.github.tiper.vigil.rtsp.RtspReader
import io.github.tiper.vigil.rtsp.RtspTransport
import io.github.tiper.vigil.rtsp.ulawToLinear
import io.github.tiper.vigil.video.AudioFormat
import io.github.tiper.vigil.video.NalType
import io.github.tiper.vigil.video.VideoFrame
import io.github.tiper.vigil.video.nalType
import kotlin.concurrent.Volatile
import kotlin.coroutines.cancellation.CancellationException
import kotlin.concurrent.atomics.AtomicInt
import kotlin.concurrent.atomics.ExperimentalAtomicApi
import kotlin.concurrent.atomics.decrementAndFetch
import kotlin.concurrent.atomics.incrementAndFetch
import kotlin.io.encoding.Base64
import kotlin.random.Random
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.nanoseconds
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.flow.updateAndGet
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Serves one live H.264 stream, with AAC sound if there is any, to RTSP viewers: Vigil on other
 * devices, VLC, FFmpeg and what's built on it. RTP travels on the RTSP connection (TCP), which is
 * what [RtspClient][io.github.tiper.vigil.rtsp.RtspClient] asks for and every viewer falls back to.
 *
 * Every viewer signs in, with Digest, so the password never crosses the network.
 *
 * The platform accepts the connections and hands each to [serve]; the encoder hands in what it
 * makes through [videoFrame] and [soundFrame], from any thread.
 *
 * @param path what the stream's address ends in, like `/camera`.
 * @param nonce a new random text for each connection's sign-in.
 * @param onKeyframeWanted a viewer started watching and can show nothing before the next keyframe.
 * @param parameters what viewers can read and change, such as a light by the lens.
 * @param speaker plays what viewers say, 8 kHz 16-bit mono, as it comes in; `null` for a device
 * without one. Viewers find it as ONVIF cameras offer theirs: an audio back channel, in G.711.
 * @param clock what tells how long a read or write has taken; tests pass their own.
 */
class RtspServer(
    private val username: String,
    private val password: String,
    private val path: String,
    private val nonce: () -> String,
    private val onKeyframeWanted: () -> Unit = {},
    private val parameters: List<RtspParameter> = emptyList(),
    private val speaker: ((pcm: ShortArray) -> Unit)? = null,
    private val clock: TimeSource = TimeSource.Monotonic,
) {
    private val parameterSets = MutableStateFlow<List<ByteArray>?>(null)

    @Volatile
    private var sound: AudioFormat.Aac? = null
    private val watching = MutableStateFlow<List<Viewer>>(emptyList())

    /** How many viewers are being sent the stream right now. */
    val viewers: Flow<Int> = watching.map { it.size }.distinctUntilChanged()

    private val signedInConnections = MutableStateFlow(0)

    /**
     * How many connections have signed in, whether or not they play yet: while there are any, the
     * camera is wanted. Those that never sign in don't wake it.
     */
    val wanted: StateFlow<Int> get() = signedInConnections

    private val still = MutableStateFlow<VideoFrame?>(null)

    @Volatile
    private var keepStills = false

    /**
     * The last picture a viewer could have started from, parameter sets and all, for anything that
     * wants a single still rather than the stream; `null` until one has been asked for and sent.
     *
     * Each keyframe replaces the one before, so waiting for a new picture is waiting for this to
     * change. Nothing is kept until [keepStills] is turned on, since holding a 1080p keyframe for
     * a still nobody wants is a hundred kilobytes of a small phone's memory a second.
     */
    val latestKeyframe: StateFlow<VideoFrame?> get() = still

    /** Whether to keep the latest keyframe for [latestKeyframe]; off until something asks for a still. */
    fun keepStills(keep: Boolean) {
        keepStills = keep
        if (!keep) still.value = null
    }

    /** The H.264 profile the encoder chose, as ONVIF names it: `null` until its parameter sets are known. */
    val h264Profile: String? get() = parameterSets.value?.firstOrNull()?.let(::h264ProfileName)

    /** What the encoder's pictures need to be decoded. Viewers that ask before this is known wait for it. */
    fun parameterSets(sps: ByteArray, pps: ByteArray) {
        val sets = listOf(sps, pps)
        val before = parameterSets.value
        parameterSets.value = sets
        // Viewers set their decoders up from the description they were given, as the picture was
        // then. Another lens or size needs them to start again; they reconnect by themselves.
        if (before != null && before.zip(sets).any { (old, new) -> !old.contentEquals(new) }) {
            for (viewer in watching.value) viewer.queue.close(RtspException("The picture changed"))
        }
    }

    /** The sound viewers are offered from now on; `null` for none. */
    fun sound(format: AudioFormat.Aac?) {
        sound = format
    }

    /**
     * One encoded picture, as NAL units without start codes.
     *
     * @param timeUs when it was taken, in microseconds since 1970.
     */
    fun videoFrame(nals: List<ByteArray>, timeUs: Long, keyframe: Boolean) {
        val viewers = watching.value
        // A viewer can only start from a keyframe that brings the parameter sets along.
        val sets = parameterSets.value
        val whole = if (keyframe && sets != null && nals.none { it.nalType == NalType.SPS }) sets + nals else nals
        // Kept whether or not anyone is watching: a still may be wanted by something that isn't.
        if (keyframe && keepStills) still.value = VideoFrame(whole, timeUs, true)
        if (viewers.isEmpty()) return
        val media = Media(whole, null, timeUs)
        for (viewer in viewers) {
            if (viewer.videoChannel == null || (viewer.needsKeyframe && !keyframe)) continue
            // One that can't keep up loses pictures up to the next keyframe, instead of holding everyone's memory.
            viewer.needsKeyframe = !viewer.offer(media)
        }
    }

    /** One AAC frame, without ADTS header, taken at [timeUs] on [videoFrame]'s clock. */
    fun soundFrame(frame: ByteArray, timeUs: Long) {
        val viewers = watching.value
        if (viewers.isEmpty()) return
        val media = Media(null, frame, timeUs)
        // Sound that can't keep up is lost on its own: the pictures go on.
        for (viewer in viewers) if (viewer.audioChannel != null && !viewer.needsKeyframe) viewer.offer(media)
    }

    /**
     * Answers the viewer on [transport] until it leaves, stops answering or is cancelled; closes [transport].
     *
     * @param admit whether there's room for the viewer: asked with each request signed in, until there is.
     */
    suspend fun serve(transport: RtspTransport, admit: () -> Boolean = { true }) {
        val connection = Connection(transport, admit)
        try {
            connection.run()
        } catch (_: RtspException) {
            // Gone, or not speaking RTSP.
        } finally {
            connection.stop()
            connection.leave()
            transport.close()
        }
    }

    private class Media(val nals: List<ByteArray>?, val sound: ByteArray?, val timeUs: Long)

    /**
     * What a viewer is yet to be sent, in the order it was made. Pictures and sound each have their
     * own limit, so that sound, which comes three times as often, doesn't take the pictures' room.
     */
    @OptIn(ExperimentalAtomicApi::class)
    private class Viewer(val videoChannel: Int?, val audioChannel: Int?) {
        val queue = Channel<Media>(Channel.UNLIMITED)
        private val pictures = AtomicInt(0)
        private val sounds = AtomicInt(0)

        @Volatile
        var needsKeyframe = true

        /** Queues [media] unless as much of its kind is waiting as there's room for; returns whether it did. */
        fun offer(media: Media): Boolean {
            val waiting = if (media.nals != null) pictures else sounds
            val room = if (media.nals != null) QUEUE else SOUND_QUEUE
            if (waiting.incrementAndFetch() <= room && queue.trySend(media).isSuccess) return true
            waiting.decrementAndFetch()
            return false
        }

        /** The next to send, counted out of the queue; `null` once it's closed or the viewer paused. */
        suspend fun next(): Media? {
            val result = queue.receiveCatching()
            result.exceptionOrNull()?.takeIf { it !is CancellationException }?.let { throw it }
            val media = result.getOrNull() ?: return null
            (if (media.nals != null) pictures else sounds).decrementAndFetch()
            return media
        }
    }

    private inner class Connection(private val transport: RtspTransport, private val admit: () -> Boolean) {
        private val reader = RtspReader(transport, IDLE_TIMEOUT, clock)
        // Replies and the stream share the connection: one write at a time, each whole.
        private val writing = Mutex()
        private val opened = clock.markNow()

        /** When the write under way began, in nanoseconds since [opened]; [IDLE] between writes. */
        @Volatile
        private var writingSince = IDLE
        private val nonce = this@RtspServer.nonce()
        private var refusals = 0
        private var session: String? = null
        private var videoChannel: Int? = null
        private var audioChannel: Int? = null

        /** Where this viewer sends what it says, once it set that up. */
        private var speakerChannel: Int? = null
        private var viewer: Viewer? = null
        private var counted = false

        fun leave() {
            if (counted && signedInConnections.updateAndGet { it - 1 } == 0) {
                for (parameter in parameters) parameter.whenAlone?.let { parameter.value.value = it }
            }
            counted = false
        }

        suspend fun run() = coroutineScope {
            launch { watch() }
            launch { reader.watch() }
            try {
                while (true) {
                    when (val message = reader.next()) {
                        is RtspMessage.Request -> if (!answer(message, this)) break
                        is RtspMessage.Interleaved -> if (message.channel == speakerChannel) hear(message)
                        // Whatever else a viewer sends, such as RTCP reports, only shows it's still there.
                        else -> Unit
                    }
                }
            } finally {
                // The watchdog, and the stream with whatever write it has under way, paused or not.
                coroutineContext.cancelChildren()
            }
        }

        /**
         * Lets the viewer go once a write has taken [WRITE_TIMEOUT]: one with the stream piling up
         * behind. Closing the connection is what ends a write stuck on it; failing ends the rest.
         */
        private suspend fun watch(): Nothing {
            while (true) {
                val since = writingSince
                // One that starts while this waits is looked at again with its own time still to run.
                val left = if (since == IDLE) WRITE_TIMEOUT else WRITE_TIMEOUT - (opened.elapsedNow().inWholeNanoseconds - since).nanoseconds
                if (left > Duration.ZERO) {
                    delay(left)
                } else if (writingSince == since) {
                    transport.close()
                    throw RtspException("The viewer stopped listening")
                }
            }
        }

        /**
         * Stops sending the stream, letting a write under way finish: cancelling it would close the
         * connection, and a viewer that pauses means to play again. One stuck is [watch]'s to end.
         */
        fun stop() {
            val viewer = viewer ?: return
            this.viewer = null
            watching.update { it - viewer }
            // What's left of it isn't sent.
            viewer.queue.cancel()
        }

        /** Returns whether the connection goes on. */
        private suspend fun answer(request: RtspMessage.Request, scope: CoroutineScope): Boolean {
            val cseq = request.header("CSeq")
            if (request.method == "OPTIONS") {
                respond(cseq, 200, "Public" to METHODS)
                return true
            }
            val signedIn = signedIn(request)
            if (signedIn != true) {
                if (signedIn == false) {
                    // Guessing gets slow, then ends.
                    delay(REFUSAL_DELAY)
                    if (++refusals >= MAX_REFUSALS) {
                        respond(cseq, 401)
                        return false
                    }
                }
                respond(cseq, 401, "WWW-Authenticate" to "Digest realm=\"$REALM\", nonce=\"$nonce\"")
                return true
            }
            if (!counted) {
                if (!admit()) {
                    respond(cseq, 453)
                    return true
                }
                counted = true
                signedInConnections.update { it + 1 }
            }
            val track = track(request.uri)
            when {
                track == null -> respond(cseq, 404)
                request.method == "DESCRIBE" -> {
                    val talking = request.header("Require")?.contains(BACKCHANNEL, ignoreCase = true) == true
                    val sets = withTimeoutOrNull(STARTING_TIMEOUT) { parameterSets.filterNotNull().first() }
                    if (talking && speaker == null) {
                        respond(cseq, 551, "Unsupported" to BACKCHANNEL)
                    } else if (sets == null) {
                        respond(cseq, 503)
                    } else {
                        val base = request.uri.substringBefore('?').trimEnd('/') + "/"
                        respond(cseq, 200, "Content-Base" to base, "Content-Type" to "application/sdp", body = description(sets, sound, talking))
                    }
                }
                request.method == "SETUP" -> setUp(cseq, track, request.header("Transport").orEmpty())
                request.method == "PLAY" -> {
                    if (videoChannel == null && audioChannel == null && speakerChannel == null) {
                        respond(cseq, 455)
                    } else if (videoChannel == null && audioChannel == null) {
                        // Only talking: nothing to send back.
                        respond(cseq, 200, "Session" to session.orEmpty())
                    } else {
                        respond(cseq, 200, "Session" to session.orEmpty(), "Range" to "npt=0.000-")
                        play(scope)
                    }
                }
                request.method == "PAUSE" -> {
                    stop()
                    respond(cseq, 200, "Session" to session.orEmpty())
                }
                request.method == "TEARDOWN" -> {
                    respond(cseq, 200)
                    return false
                }
                request.method == "GET_PARAMETER" || request.method == "SET_PARAMETER" -> parameters(cseq, request)
                else -> respond(cseq, 405, "Allow" to METHODS)
            }
            return true
        }

        /**
         * Changes [parameters], all those given or none, or reads those asked about that there are:
         * a viewer asks about all it knows of at once. With nothing asked, it's what viewers send to
         * say they're still watching.
         */
        private suspend fun parameters(cseq: String?, request: RtspMessage.Request) {
            val asked = request.body.lines().map { it.trim() }.filter { it.isNotEmpty() }
            if (asked.isEmpty()) return respond(cseq, 200, "Session" to session.orEmpty())
            val lines = asked.map { line -> line.split(':', limit = 2).map { it.trim() }.let { it[0] to it.getOrNull(1) } }
            val known = lines.mapNotNull { (name, value) ->
                parameters.firstOrNull { it.name.equals(name, ignoreCase = true) && it.offered.value }?.let { it to value?.lowercase() }
            }
            if (known.isEmpty() || (request.method == "SET_PARAMETER" && known.size < lines.size)) return respond(cseq, 451)
            if (request.method == "SET_PARAMETER") {
                if (known.any { (parameter, value) -> value !in parameter.values.value }) return respond(cseq, 451)
                for ((parameter, value) in known) {
                    parameter.value.value = checkNotNull(value)
                    parameter.onSet(value)
                }
            }
            respond(
                cseq,
                200,
                "Session" to session.orEmpty(),
                "Content-Type" to "text/parameters",
                body = known.joinToString("") { (parameter, _) -> "${parameter.name}: ${parameter.value.value}\r\n" },
            )
        }

        /** Plays what the viewer said, from one RTP packet of G.711 μ-law. */
        private fun hear(packet: RtspMessage.Interleaved) {
            val speaker = speaker ?: return
            val bytes = packet.buffer
            val start = packet.offset
            if (packet.length < RTP_HEADER || (bytes[start].toInt() shr 6) and 3 != 2) return
            if (bytes[start + 1].toInt() and 0x7F != SPEAKER_PAYLOAD) return
            val first = bytes[start].toInt()
            var header = RTP_HEADER + 4 * (first and 0x0F)
            if (first and 0x10 != 0 && packet.length >= header + 4) {
                header += 4 + 4 * (((bytes[start + header + 2].toInt() and 0xFF) shl 8) or (bytes[start + header + 3].toInt() and 0xFF))
            }
            val padding = if (first and 0x20 != 0) bytes[start + packet.length - 1].toInt() and 0xFF else 0
            val count = packet.length - header - padding
            if (count <= 0) return
            speaker(ShortArray(count) { ulawToLinear(bytes[start + header + it]) })
        }

        private suspend fun setUp(cseq: String?, track: String, wanted: String) {
            // A channel is one byte of the interleaved header; INTERLEAVED refuses more than three digits.
            val channels = INTERLEAVED.find(wanted)?.groupValues?.drop(1)?.map(String::toInt)?.takeIf { it.all { channel -> channel <= 255 } }
            when {
                // Only over the RTSP connection. Viewers that ask for UDP first try this next.
                channels == null || "RTP/AVP/TCP" !in wanted -> return respond(cseq, 461)
                track == VIDEO -> videoChannel = channels[0]
                track == AUDIO && sound != null -> audioChannel = channels[0]
                track == SPEAKER && speaker != null -> speakerChannel = channels[0]
                else -> return respond(cseq, 404)
            }
            val id = session ?: Random.nextLong().toULong().toString(16).also { session = it }
            respond(
                cseq,
                200,
                "Transport" to "RTP/AVP/TCP;unicast;interleaved=${channels[0]}-${channels[1]}",
                "Session" to "$id;timeout=${SESSION_TIMEOUT.inWholeSeconds}",
            )
        }

        private fun play(scope: CoroutineScope) {
            if (viewer != null) return
            val viewer = Viewer(videoChannel, audioChannel).also { viewer = it }
            scope.launch { send(viewer) }
            watching.update { it + viewer }
            onKeyframeWanted()
        }

        private suspend fun send(viewer: Viewer) {
            val video = Track(viewer.videoChannel, RtpPacketizer(VIDEO_PAYLOAD, VIDEO_CLOCK, Random.nextInt(), Random.nextInt(0x10000)))
            val audio = Track(viewer.audioChannel, RtpPacketizer(AUDIO_PAYLOAD, sound?.sampleRate ?: VIDEO_CLOCK, Random.nextInt(), Random.nextInt(0x10000)))
            while (true) {
                val media = viewer.next() ?: return
                val track = if (media.nals != null) video else audio
                val channel = track.channel ?: continue
                if (media.timeUs >= track.reportAt) {
                    track.reportAt = media.timeUs + REPORT_EVERY.inWholeMicroseconds
                    write(track.packetizer.senderReport(channel + 1, media.timeUs))
                }
                write(
                    if (media.nals != null) {
                        track.packetizer.h264(channel, media.nals, media.timeUs)
                    } else {
                        track.packetizer.aac(channel, checkNotNull(media.sound), media.timeUs)
                    },
                )
            }
        }

        private suspend fun respond(cseq: String?, status: Int, vararg headers: Pair<String, String>, body: String = "") {
            val content = body.encodeToByteArray()
            val head = buildString {
                append("RTSP/1.0 $status ${REASONS[status].orEmpty()}\r\n")
                cseq?.let { append("CSeq: $it\r\n") }
                append("Server: Vigil\r\n")
                headers.forEach { (name, value) -> if (value.isNotEmpty()) append("$name: $value\r\n") }
                if (content.isNotEmpty()) append("Content-Length: ${content.size}\r\n")
                append("\r\n")
            }
            write(head.encodeToByteArray() + content)
        }

        /** Sends [bytes] whole, watched by [watch]. */
        private suspend fun write(bytes: ByteArray) {
            writing.withLock {
                writingSince = opened.elapsedNow().inWholeNanoseconds
                try {
                    transport.write(bytes)
                } finally {
                    writingSince = IDLE
                }
            }
        }

        /**
         * `true` signed in, `false` with the wrong name or password, `null` without either yet. A
         * sign-in with another connection's nonce is a viewer coming back, not a guess: it's asked
         * again at once, and can't get in that way however it tries.
         */
        private fun signedIn(request: RtspMessage.Request): Boolean? {
            val header = request.header("Authorization") ?: return null
            if (!header.startsWith("Digest ", ignoreCase = true)) return false
            val fields = Authenticator.parameters(header.substringAfter(' '))
            if (fields["nonce"] != nonce) return null
            if (fields["username"] != username) return false
            val ha1 = Md5.hex("$username:$REALM:$password")
            val ha2 = Md5.hex("${request.method}:${fields["uri"].orEmpty()}")
            val qop = fields["qop"]
            val expected = if (qop != null) {
                Md5.hex("$ha1:$nonce:${fields["nc"].orEmpty()}:${fields["cnonce"].orEmpty()}:$qop:$ha2")
            } else {
                Md5.hex("$ha1:$nonce:$ha2")
            }
            return expected == fields["response"]
        }

        /** What [uri] names: [VIDEO], [AUDIO], the stream as a whole (empty), or nothing here (`null`). */
        private fun track(uri: String): String? {
            val rest = uri.substringAfter("://", "")
            val asked = rest.indexOf('/').takeIf { it >= 0 }?.let { rest.substring(it) }.orEmpty().substringBefore('?').trimEnd('/')
            return when (asked) {
                path -> ""
                "$path/$VIDEO" -> VIDEO
                "$path/$AUDIO" -> AUDIO
                "$path/$SPEAKER" -> SPEAKER
                else -> null
            }
        }
    }

    private class Track(val channel: Int?, val packetizer: RtpPacketizer) {
        /** When the next sender report is due; the first goes ahead of the first packet. */
        var reportAt = Long.MIN_VALUE
    }

    companion object {
        private const val REALM = "Vigil"
        private const val VIDEO = "video"
        private const val AUDIO = "audio"
        private const val SPEAKER = "speaker"
        private const val SPEAKER_PAYLOAD = 0
        private const val RTP_HEADER = 12
        private const val VIDEO_PAYLOAD = 96
        private const val AUDIO_PAYLOAD = 97
        private const val VIDEO_CLOCK = 90_000
        private const val METHODS = "OPTIONS, DESCRIBE, SETUP, PLAY, PAUSE, TEARDOWN, GET_PARAMETER, SET_PARAMETER"

        /** About four seconds of pictures at 15 a second. */
        private const val QUEUE = 64

        /** About four seconds of AAC at 44.1 kHz, 43 frames a second. */
        private const val SOUND_QUEUE = 192
        private const val MAX_REFUSALS = 3
        private val REFUSAL_DELAY = 500.milliseconds
        private val SESSION_TIMEOUT = 60.seconds

        /** Viewers say they're still there at least twice per [SESSION_TIMEOUT]. */
        private val IDLE_TIMEOUT = 90.seconds

        /** A viewer that takes nothing in for this long, with the stream piling up behind, is let go. */
        private val WRITE_TIMEOUT = 15.seconds

        /** No write under way. */
        private const val IDLE = -1L
        private val STARTING_TIMEOUT = 5.seconds
        private val REPORT_EVERY = 5.seconds
        private val INTERLEAVED = Regex("interleaved=(\\d{1,3})-(\\d{1,3})(?!\\d)")

        private val REASONS = mapOf(
            200 to "OK",
            401 to "Unauthorized",
            404 to "Not Found",
            405 to "Method Not Allowed",
            451 to "Parameter Not Understood",
            453 to "Not Enough Bandwidth",
            455 to "Method Not Valid in This State",
            551 to "Option not supported",
            461 to "Unsupported Transport",
            503 to "Service Unavailable",
        )

        /** The session description (SDP) of a stream with these parameter [sets] and [sound]. */
        internal fun description(sets: List<ByteArray>, sound: AudioFormat.Aac?, talking: Boolean = false): String = buildString {
            val sps = sets.first()
            val profile = sps.drop(1).take(3).joinToString("") { (it.toInt() and 0xFF).toString(16).padStart(2, '0') }
            append("v=0\r\n")
            append("o=- 0 0 IN IP4 0.0.0.0\r\n")
            append("s=Vigil\r\n")
            append("c=IN IP4 0.0.0.0\r\n")
            append("t=0 0\r\n")
            append("a=control:*\r\n")
            append("m=video 0 RTP/AVP $VIDEO_PAYLOAD\r\n")
            append("a=rtpmap:$VIDEO_PAYLOAD H264/$VIDEO_CLOCK\r\n")
            append("a=fmtp:$VIDEO_PAYLOAD packetization-mode=1;profile-level-id=$profile;sprop-parameter-sets=${sets.joinToString(",") { Base64.encode(it) }}\r\n")
            append("a=control:$VIDEO\r\n")
            if (sound != null) {
                val config = sound.config.joinToString("") { (it.toInt() and 0xFF).toString(16).padStart(2, '0') }
                append("m=audio 0 RTP/AVP $AUDIO_PAYLOAD\r\n")
                append("a=rtpmap:$AUDIO_PAYLOAD MPEG4-GENERIC/${sound.sampleRate}/${sound.channels}\r\n")
                append("a=fmtp:$AUDIO_PAYLOAD streamtype=5;profile-level-id=1;mode=AAC-hbr;sizelength=13;indexlength=3;indexdeltalength=3;config=$config\r\n")
                append("a=control:$AUDIO\r\n")
            }
            // What the viewer sends, in ONVIF's terms: `sendonly` from where it stands.
            if (talking) {
                append("m=audio 0 RTP/AVP $SPEAKER_PAYLOAD\r\n")
                append("a=rtpmap:$SPEAKER_PAYLOAD PCMU/8000\r\n")
                append("a=control:$SPEAKER\r\n")
                append("a=sendonly\r\n")
            }
        }
    }
}

/**
 * The H.264 profile of a sequence parameter set (NAL header included), in ONVIF's words: phones'
 * encoders pick their own unless told, and a recorder should hear the one they really picked.
 */
internal fun h264ProfileName(sps: ByteArray): String? = when (sps.getOrNull(1)?.toInt()?.and(0xFF)) {
    66 -> "Baseline"
    77 -> "Main"
    88 -> "Extended"
    // High and the profiles built on it, which ONVIF has no names of its own for.
    100, 110, 122, 244, 44, 118, 128, 138, 139, 134, 135 -> "High"
    else -> null
}
