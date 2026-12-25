package io.github.tiper.vigil.android.devicecamera

import android.content.Context
import android.net.wifi.WifiManager
import android.util.Log
import io.github.tiper.vigil.domain.model.DEVICE_CAMERA_ONVIF_PORT
import io.github.tiper.vigil.rtsp.server.DEVICE_SERVICE_PATH
import io.github.tiper.vigil.rtsp.server.DISCOVERY_GROUP
import io.github.tiper.vigil.rtsp.server.DISCOVERY_PORT
import io.github.tiper.vigil.rtsp.server.HttpDigest
import io.github.tiper.vigil.rtsp.server.OnvifResponder
import io.github.tiper.vigil.rtsp.server.OnvifTime
import java.io.BufferedInputStream
import java.io.IOException
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.InterfaceAddress
import java.net.MulticastSocket
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
import java.time.Instant
import java.time.ZoneOffset
import kotlin.concurrent.Volatile
import kotlin.coroutines.cancellation.CancellationException
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeMark
import kotlin.time.TimeSource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/**
 * The ONVIF side of the device camera, which is how recorders that aren't Vigil find it: a small
 * SOAP service over TCP, and replies to the discovery probes they broadcast. Hikvision's panels
 * and NVRs look for cameras this way and never over mDNS, so without this they see nothing.
 *
 * @param isLocal whether an address of this device is on the local network, as the RTSP server
 * asks it: a recorder that reached the phone over mobile data is turned away the same way.
 * @param stillSignIn who may fetch a still: the camera's own user name and password, as for the stream.
 * @param server where to listen; closed when the service stops.
 */
internal suspend fun serveOnvif(
    responder: OnvifResponder,
    isLocal: (InetAddress) -> Boolean,
    stillSignIn: HttpDigest,
    still: suspend () -> ByteArray? = { null },
    server: ServerSocket = listenForViewers(DEVICE_CAMERA_ONVIF_PORT),
) = coroutineScope {
    val newcomers = Newcomers(this, REQUEST_TIMEOUT)
    try {
        while (true) {
            val socket = closingOnCancel(server::close) { server.accept() }
            if (!isLocal(socket.localAddress)) {
                socket.close()
                continue
            }
            newcomers.add(socket)
            // On the threads that block. A request holds one while it arrives and while its answer is
            // sent, not while its recorder waits for the next event.
            launch(Dispatchers.IO) {
                try {
                    socket.use { answerOneCall(it, responder, stillSignIn, still, arrived = { newcomers.remove(socket) }) }
                } catch (e: CancellationException) {
                    throw e
                } catch (_: IOException) {
                    // The recorder gave up; nothing to do.
                } catch (e: Exception) {
                    // One odd request mustn't stop the service for every recorder after it.
                    warn("Couldn't answer an ONVIF request", e)
                } finally {
                    newcomers.remove(socket)
                }
            }
        }
    } catch (_: IOException) {
        // Closed.
    } finally {
        server.close()
    }
}

/**
 * One HTTP request in, one answer out: a SOAP reply to an ONVIF client's POST, or a JPEG to
 * anything that asks for [STILL_PATH] — which is most things that can show a camera at all.
 *
 * @param arrived called once the request is one to answer, which can take a while; returns whether
 * the connection is still there to answer on.
 */
private suspend fun answerOneCall(
    socket: Socket,
    responder: OnvifResponder,
    stillSignIn: HttpDigest,
    still: suspend () -> ByteArray?,
    arrived: () -> Boolean,
) {
    // Buffered: unbuffered, reading the head costs one system call per byte.
    val input = BufferedInputStream(socket.getInputStream(), HEAD_BUFFER)
    val head = StringBuilder()
    while (!head.endsWith("\r\n\r\n")) {
        val byte = input.read()
        if (byte < 0 || head.length >= MAX_HEAD) return
        head.append(byte.toChar())
    }
    val request = head.takeWhile { it != '\r' }.split(' ')
    val path = request.getOrNull(1)?.substringBefore('?')
    if (path == STILL_PATH) {
        // Signed in before anything else: a still is the camera's picture, and asking for one wakes it.
        when (stillSignIn.check(request.firstOrNull().orEmpty(), AUTHORIZATION.find(head)?.groupValues?.get(1))) {
            true -> {
                if (!arrived()) return
                sendStill(socket, still())
            }
            false -> {
                // Guessing gets slow.
                delay(REFUSAL_DELAY)
                sendChallenge(socket, stillSignIn.challenge())
            }
            null -> sendChallenge(socket, stillSignIn.challenge())
        }
        return
    }
    val length = CONTENT_LENGTH.find(head)?.groupValues?.get(1)?.toIntOrNull() ?: 0
    if (length > MAX_BODY) return
    val body = ByteArray(length)
    var read = 0
    while (read < length) {
        val got = input.read(body, read, length - read)
        if (got < 0) return
        read += got
    }
    if (!arrived()) return
    // The address the recorder reached us at is the one to put in what we hand back.
    val host = socket.localAddress.hostAddress ?: return
    val answer = responder.answer(body.decodeToString(), host, path ?: DEVICE_SERVICE_PATH)
    val payload = answer.body.encodeToByteArray()
    val header = "HTTP/1.1 ${answer.status} ${if (answer.status == 200) "OK" else "Error"}\r\n" +
        "Content-Type: application/soap+xml; charset=utf-8\r\n" +
        "Content-Length: ${payload.size}\r\n" +
        "Connection: close\r\n\r\n"
    socket.send(header, payload)
}

/**
 * Answers WS-Discovery probes until cancelled. Wi-Fi drops multicast to save power unless something
 * holds a lock on it, so this takes one for as long as it listens.
 *
 * Membership of the discovery group is kept up rather than taken once: it goes with an interface
 * that goes, and a switch or access point that snoops IGMP stops forwarding the group to a member
 * it hasn't heard from in a while. So it's joined again whenever [networks] change, and every
 * [REJOIN] besides, which also reports it again. Each time the device's networks change it says
 * Hello, for recorders that listen rather than probe, and on the way out it says Bye.
 *
 * @param networks this device's addresses on the local network, as they change.
 */
internal suspend fun Context.answerDiscoveryProbes(responder: OnvifResponder, networks: Flow<List<InetAddress>>) = withContext(Dispatchers.IO) {
    val lock = getSystemService(WifiManager::class.java)
        ?.createMulticastLock("vigil-onvif")
        ?.apply {
            setReferenceCounted(false)
            runCatching { acquire() }.onFailure { warn("Couldn't hold multicast on", it) }
        }
    val socket = MulticastSocket(null).apply {
        reuseAddress = true
        try {
            bind(InetSocketAddress(DISCOVERY_PORT))
        } catch (e: IOException) {
            close()
            lock?.runCatching { release() }
            throw e
        }
    }
    val group = InetSocketAddress(InetAddress.getByName(DISCOVERY_GROUP), DISCOVERY_PORT)
    // Read again on the way out, from another thread.
    val addresses = MutableStateFlow(emptyList<InetAddress>())
    try {
        coroutineScope {
            val changed = Channel<List<InetAddress>>(Channel.CONFLATED)
            launch { networks.distinctUntilChanged().collect { changed.send(it) } }
            launch {
                val membership = Membership(socket, group)
                while (true) {
                    val now = withTimeoutOrNull(REJOIN) { changed.receive() }
                    if (now != null) {
                        // Interfaces come up a moment after Android says the network did.
                        delay(SETTLING)
                        addresses.value = now
                    }
                    membership.renew(addresses.value)
                    if (now != null) announce(now) { responder.hello(it) }
                }
            }
            val buffer = ByteArray(MAX_PROBE)
            while (true) {
                val probe = DatagramPacket(buffer, buffer.size)
                closingOnCancel(socket::close) { socket.receive(probe) }
                // Anything at all can send to the discovery address, so rule out what isn't a probe
                // for us before working out which of this device's addresses the sender can reach.
                val asked = probe.data.decodeToString(0, probe.length)
                if (!asked.contains("Probe")) continue
                val reply = addressFacing(probe.address)?.let { responder.probeMatch(asked, it) } ?: continue
                val bytes = reply.encodeToByteArray()
                // Probes are answered straight back to whoever asked, not to the group.
                runCatching { socket.send(DatagramPacket(bytes, bytes.size, probe.address, probe.port)) }
            }
        }
    } catch (_: IOException) {
        // Closed.
    } finally {
        // Cheap, and it spares recorders listing a camera that's gone until they next look.
        announce(addresses.value) { responder.bye() }
        socket.close()
        lock?.runCatching { release() }
    }
}

/**
 * The discovery group, joined on each interface of the local network — Wi-Fi and cable, as for the
 * stream, not mobile data. Joining again is leaving and joining, since the system won't join twice;
 * it's the join that tells the network.
 */
private class Membership(private val socket: MulticastSocket, private val group: InetSocketAddress) {
    private var joined = emptyList<NetworkInterface>()

    /** Where joining failed last time, so that each failure is told once rather than every round. */
    private var failing = emptySet<String>()

    fun renew(local: List<InetAddress>) {
        for (nic in joined) runCatching { socket.leaveGroup(group, nic) }
        val now = multicastInterfaces(fresh = true).filter { nic -> nic.inetAddresses.toList().any { it in local } }
        val failed = mutableSetOf<String>()
        joined = now.filter { nic ->
            runCatching { socket.joinGroup(group, nic) }
                .onFailure { if (nic.name !in failing) warn("Couldn't listen for discovery probes on ${nic.name}", it) }
                .onFailure { failed += nic.name }
                .isSuccess
        }
        failing = failed
    }
}

/**
 * Multicasts [message], written for each of this device's [addresses] in turn, out of that
 * address's interface only: a recorder on one network is told where to find us on that one.
 * Sent twice, as WS-Discovery has it, since nothing answers a Hello to say it arrived.
 */
private fun announce(addresses: List<InetAddress>, message: (host: String) -> String) {
    val group = InetAddress.getByName(DISCOVERY_GROUP)
    for (address in addresses.filterIsInstance<Inet4Address>()) {
        val host = address.hostAddress ?: continue
        val bytes = message(host).encodeToByteArray()
        runCatching {
            MulticastSocket(InetSocketAddress(address, 0)).use { sender ->
                sender.timeToLive = 1
                NetworkInterface.getByInetAddress(address)?.let { sender.networkInterface = it }
                repeat(ANNOUNCEMENTS) { sender.send(DatagramPacket(bytes, bytes.size, group, DISCOVERY_PORT)) }
            }
        }.onFailure { warn("Couldn't announce this camera on $host", it) }
    }
}

/** A warning in the log; unit tests run without Android's, which throws. */
private fun warn(message: String, e: Throwable?) {
    runCatching { Log.w(TAG, message, e) }
}

/**
 * The networks this device could answer a probe on. Walking them means a system call per interface,
 * and a phone has a dozen, so the answer is kept for [INTERFACES_KEPT]: probes arrive in bursts and
 * are retransmitted, while a device joins and leaves networks far more slowly than that.
 */
private fun multicastInterfaces(fresh: Boolean = false): List<NetworkInterface> {
    val found = interfaces
    if (!fresh && found != null && found.first.elapsedNow() < INTERFACES_KEPT) return found.second
    val now = runCatching {
        NetworkInterface.getNetworkInterfaces().toList().filter { it.isUp && !it.isLoopback && it.supportsMulticast() }
    }.getOrDefault(emptyList())
    interfaces = TimeSource.Monotonic.markNow() to now
    return now
}

@Volatile
private var interfaces: Pair<TimeMark, List<NetworkInterface>>? = null

/**
 * This device's address on the same network as [peer] — the one it can reach us at. A phone on
 * Wi-Fi and cable at once has two, and handing out the wrong one leaves the recorder with a
 * camera it can't open. A peer on none of them, such as a phone whose VPN asks from an address of
 * its own, gets the one this device reaches it from, through the router.
 */
internal fun addressFacing(peer: InetAddress): String? = multicastInterfaces()
    .flatMap { it.interfaceAddresses }
    .firstOrNull { it.address is Inet4Address && it.networkPrefixLength > 0 && it.sharesNetworkWith(peer) }
    ?.address
    ?.hostAddress
    ?: routeTowards(peer)

/** The address the system would send to [peer] from. Connecting a UDP socket only picks a route; nothing is sent. */
private fun routeTowards(peer: InetAddress): String? = runCatching {
    DatagramSocket().use { socket ->
        socket.connect(peer, DISCOVERY_PORT)
        socket.localAddress
    }
}.getOrNull()?.takeIf { it is Inet4Address && !it.isAnyLocalAddress && !it.isLoopbackAddress }?.hostAddress

/** How long the network prefix is of this device's address [host], or `null` for one it doesn't have. */
internal fun prefixLengthOf(host: String): Int? = multicastInterfaces()
    .flatMap { it.interfaceAddresses }
    .firstOrNull { it.address.hostAddress == host }
    ?.networkPrefixLength
    ?.toInt()

private fun InterfaceAddress.sharesNetworkWith(peer: InetAddress): Boolean {
    val mine = address.address
    val theirs = peer.address
    if (mine.size != theirs.size) return false
    val bits = networkPrefixLength.toInt()
    for (byte in 0 until bits / 8) if (mine[byte] != theirs[byte]) return false
    val spare = bits % 8
    if (spare == 0) return true
    val mask = (0xFF shl (8 - spare)) and 0xFF
    return (mine[bits / 8].toInt() and mask) == (theirs[bits / 8].toInt() and mask)
}

/** Asks for the camera's user name and password, with Digest: what recorders sign stills in with. */
private suspend fun sendChallenge(socket: Socket, challenge: String) {
    val header = "HTTP/1.1 401 Unauthorized\r\nWWW-Authenticate: $challenge\r\n" +
        "Content-Length: 0\r\nConnection: close\r\n\r\n"
    socket.send(header)
}

/** A JPEG back to whoever asked, or a plain 503 while the camera has nothing to show. */
private suspend fun sendStill(socket: Socket, jpeg: ByteArray?) {
    val header = if (jpeg == null) {
        "HTTP/1.1 503 No picture\r\nContent-Length: 0\r\nConnection: close\r\n\r\n"
    } else {
        "HTTP/1.1 200 OK\r\nContent-Type: image/jpeg\r\nContent-Length: ${jpeg.size}\r\n" +
            // A still is of this moment; nothing should hand out an old one.
            "Cache-Control: no-store\r\nConnection: close\r\n\r\n"
    }
    socket.send(header, jpeg)
}

/** Cancelling closes the connection: whoever asked may never read the answer, and sending it would wait for that. */
private suspend fun Socket.send(header: String, body: ByteArray? = null) = closingOnCancel(::close) {
    getOutputStream().apply {
        write(header.encodeToByteArray())
        if (body != null) write(body)
        flush()
    }
}

/** Now, in UTC, as ONVIF spells a time out. */
internal fun onvifNow(): OnvifTime = Instant.now().atOffset(ZoneOffset.UTC).let {
    OnvifTime(it.year, it.monthValue, it.dayOfMonth, it.hour, it.minute, it.second)
}

private val CONTENT_LENGTH = Regex("""(?i)content-length:\s*(\d+)""")
private val AUTHORIZATION = Regex("""(?im)^authorization:[ \t]*(.+?)\r?$""")

/** How long a wrong sign-in waits for its answer. */
private val REFUSAL_DELAY = 1.seconds

/** How often the discovery group is joined again when nothing has changed. */
private val REJOIN = 1.minutes

/** How long after a network change to wait before joining it and saying Hello. */
private val SETTLING = 500.milliseconds

private const val ANNOUNCEMENTS = 2
private const val TAG = "VigilCamera"

/** How long the list of networks is reused before it is looked up again. */
private val INTERFACES_KEPT = 30.seconds

private const val HEAD_BUFFER = 1024

/** Where a single JPEG of what the camera sees is served, beside the ONVIF service. */
internal const val STILL_PATH = "/snapshot.jpg"

/** A SOAP call is small; anything bigger isn't one, and mustn't be read into memory. */
private const val MAX_HEAD = 8 * 1024
private const val MAX_BODY = 64 * 1024
private const val MAX_PROBE = 8 * 1024

/** How long a whole request may take to arrive: recorders send theirs in one go. */
private val REQUEST_TIMEOUT = 10.seconds
