"""A minimal RTSP server for the fake camera: loops a few seconds of H.264 test pattern on any path
(H.265 on paths containing "hevc"), with a beep as sound: AAC, or G.711 μ-law on paths containing "pcmu", or Opus on paths containing "opus".
A query of silent=A:B stops the video A seconds in, for B seconds (0: for good), as a camera whose
encoder hangs does: the connection stays open, sound and answers keep coming. hang=A stops
everything A seconds in, answers included, as a network that goes away without a word does.
A keyframe comes every second, or every ten on paths containing "longgop", as some cameras send.

Supports RTP over UDP and interleaved over the RTSP connection (TCP), and no authentication (any
credentials are accepted). Enough for players to connect and play; not a general-purpose server.
"""
import base64
import itertools
import os
import re
import socket
import ssl
import subprocess
import tempfile
import threading
import time
import urllib.parse
import uuid

FPS = 10
SLOW_FPS = 2
LONG_GOP_SECONDS = 10
CLOCK_RATE = 90_000
PAYLOAD_TYPE = 96
MAX_PAYLOAD = 1400
AAC_RATE = 16_000
AAC_PAYLOAD_TYPE = 97
AAC_CONFIG = "1408"  # AudioSpecificConfig: AAC-LC, 16 kHz, mono
PCMU_RATE = 8_000
PCMU_PACKET = 160  # 20 ms
OPUS_PAYLOAD_TYPE = 111
OPUS_FRAME = 960  # 20 ms at Opus's 48 kHz


def ogg_packets(ogg: bytes) -> list[bytes]:
    """The packets of an Ogg file, each page's segment table saying where they end."""
    packets, packet, i = [], b"", 0
    while i + 27 <= len(ogg):
        segments = ogg[i + 26]
        table = ogg[i + 27:i + 27 + segments]
        i += 27 + segments
        for size in table:
            packet += ogg[i:i + size]
            i += size
            if size < 255:
                packets.append(packet)
                packet = b""
    return packets


# Seven quiet seconds, then three loud ones, for sound alerts to hear.
CRYING = "aevalsrc='if(gt(mod(t,10),7),0.5,0.002)*sin(2*PI*440*t)':d=10"


def render_audio(crying: bool = False) -> tuple[list[bytes], bytes, list[bytes]]:
    """Five seconds of beeps, or ten of quiet and then a cry, as raw AAC frames, as μ-law bytes and as Opus packets."""
    with tempfile.TemporaryDirectory() as out:
        sound = CRYING if crying else "sine=frequency=880:beep_factor=4:duration=5"
        source = ["ffmpeg", "-loglevel", "error", "-f", "lavfi", "-i", sound, "-ac", "1"]
        subprocess.run(source + ["-ar", str(AAC_RATE), "-c:a", "aac", "-b:a", "32k", "-f", "adts", os.path.join(out, "a.aac")], check=True)
        subprocess.run(source + ["-ar", str(PCMU_RATE), "-f", "mulaw", os.path.join(out, "a.ulaw")], check=True)
        subprocess.run(source + ["-ar", "48000", "-c:a", "libopus", "-b:a", "32k", "-frame_duration", "20", "-f", "ogg", os.path.join(out, "a.ogg")], check=True)
        with open(os.path.join(out, "a.aac"), "rb") as f:
            adts = f.read()
        with open(os.path.join(out, "a.ulaw"), "rb") as f:
            ulaw = f.read()
        with open(os.path.join(out, "a.ogg"), "rb") as f:
            opus = ogg_packets(f.read())[2:]  # after the two header packets
    frames, i = [], 0
    while i + 7 <= len(adts):
        length = ((adts[i + 3] & 0x03) << 11) | (adts[i + 4] << 3) | (adts[i + 5] >> 5)
        header = 7 if adts[i + 1] & 0x01 else 9
        frames.append(adts[i + header:i + length])
        i += length
    return frames, ulaw, opus


def render_access_units(gop_seconds: int = 1) -> tuple[list[list[bytes]], bytes, bytes]:
    """Encodes the loop, a keyframe every [gop_seconds], and splits it into frames, each a list of NAL units (without start codes)."""
    with tempfile.TemporaryDirectory() as out:
        path = os.path.join(out, "loop.h264")
        # Two keyframe intervals at least, so the loop's own start isn't the only keyframe.
        seconds = max(5, gop_seconds * 2)
        subprocess.run(
            ["ffmpeg", "-loglevel", "error", "-f", "lavfi", "-i", f"testsrc=size=1280x720:rate={FPS}",
             "-frames:v", str(FPS * seconds), "-c:v", "libx264", "-profile:v", "baseline", "-pix_fmt", "yuv420p",
             "-g", str(FPS * gop_seconds), "-keyint_min", str(FPS * gop_seconds), "-sc_threshold", "0", "-bf", "0",
             "-x264-params", "slices=1:repeat-headers=1", "-f", "h264", path],
            check=True,
        )
        with open(path, "rb") as f:
            stream = f.read()
    units, current, sps, pps = [], [], b"", b""
    for nal in split_nals(stream):
        kind = nal[0] & 0x1F
        if kind == 7:
            sps = nal
        elif kind == 8:
            pps = nal
        if kind in (6, 9):  # SEI, access unit delimiter: players don't need them.
            continue
        current.append(nal)
        if kind in (1, 5):  # One slice per frame, so a slice ends the frame.
            units.append(current)
            current = []
    return units, sps, pps


def render_hevc_units() -> tuple[list[list[bytes]], bytes, bytes, bytes]:
    """The same loop in H.265: frames as lists of NAL units, then the VPS, SPS and PPS."""
    with tempfile.TemporaryDirectory() as out:
        path = os.path.join(out, "loop.h265")
        subprocess.run(
            ["ffmpeg", "-loglevel", "error", "-f", "lavfi", "-i", f"testsrc=size=1280x720:rate={FPS}",
             "-frames:v", str(FPS * 5), "-c:v", "libx265", "-pix_fmt", "yuv420p", "-g", str(FPS), "-bf", "0",
             "-x265-params", "log-level=error:repeat-headers=1:bframes=0:slices=1", "-f", "hevc", path],
            check=True,
        )
        with open(path, "rb") as f:
            stream = f.read()
    units, current, sets = [], [], {}
    for nal in split_nals(stream):
        kind = (nal[0] >> 1) & 0x3F
        if kind in (32, 33, 34):
            sets[kind] = nal
        if kind in (35, 39, 40):  # access unit delimiter, SEI: players don't need them.
            continue
        current.append(nal)
        if kind <= 31:  # One slice per frame, so a slice ends the frame.
            units.append(current)
            current = []
    return units, sets[32], sets[33], sets[34]


def split_nals(stream: bytes) -> list[bytes]:
    nals, start = [], None
    i = 0
    while i < len(stream) - 3:
        if stream[i:i + 3] == b"\x00\x00\x01":
            if start is not None:
                nals.append(stream[start:i].rstrip(b"\x00"))
            start = i + 3
            i += 3
        else:
            i += 1
    if start is not None:
        nals.append(stream[start:])
    return [n for n in nals if n]


def packetise_hevc(nal: bytes, last: bool) -> list[tuple[bytes, bool]]:
    """RTP payloads (RFC 7798) for one H.265 NAL unit: as it is, or in fragmentation units."""
    if len(nal) <= MAX_PAYLOAD:
        return [(nal, last)]
    kind, body = (nal[0] >> 1) & 0x3F, nal[2:]
    header = bytes([(nal[0] & 0x81) | (49 << 1), nal[1]])
    chunks = [body[i:i + MAX_PAYLOAD] for i in range(0, len(body), MAX_PAYLOAD)]
    packets = []
    for index, chunk in enumerate(chunks):
        fu = kind | (0x80 if index == 0 else 0) | (0x40 if index == len(chunks) - 1 else 0)
        packets.append((header + bytes([fu]) + chunk, last and index == len(chunks) - 1))
    return packets


def packetise(nal: bytes, last: bool) -> list[tuple[bytes, bool]]:
    """RTP payloads (RFC 6184) for one NAL unit, with the marker flag for each."""
    if len(nal) <= MAX_PAYLOAD:
        return [(nal, last)]
    header, body = nal[0], nal[1:]
    indicator = (header & 0xE0) | 28  # FU-A
    chunks = [body[i:i + MAX_PAYLOAD] for i in range(0, len(body), MAX_PAYLOAD)]
    packets = []
    for index, chunk in enumerate(chunks):
        fu = header & 0x1F
        if index == 0:
            fu |= 0x80
        if index == len(chunks) - 1:
            fu |= 0x40
        packets.append((bytes([indicator, fu]) + chunk, last and index == len(chunks) - 1))
    return packets


class Output:
    """Where one track's packets go: an interleaved channel, or a UDP port."""

    def __init__(self, tcp_send=None, channel=0, udp_target=None):
        self.tcp_send = tcp_send  # (channel, packet) -> None
        self.channel = channel
        self.udp_target = udp_target  # (host, port)
        self.udp = socket.socket(socket.AF_INET, socket.SOCK_DGRAM) if udp_target else None

    def send(self, packet: bytes):
        if self.udp:
            self.udp.sendto(packet, self.udp_target)
        else:
            self.tcp_send(self.channel, packet)

    def close(self):
        if self.udp:
            self.udp.close()


class Session:
    def __init__(self, server: "RtspServer", pcmu: bool, hevc: bool = False, opus: bool = False, fps: int = FPS,
                 silent: tuple[float, float] | None = None, hang: float | None = None, long_gop: bool = False):
        self.id = uuid.uuid4().hex[:12]
        self.server = server
        self.pcmu = pcmu
        self.opus = opus
        self.hevc = hevc
        self.fps = fps
        self.silent = silent
        self.hang = hang
        self.started = 0.0
        self.long_gop = long_gop
        self.video: Output | None = None
        self.audio: Output | None = None
        self.ssrc = int.from_bytes(os.urandom(4), "big")
        self.stopped = threading.Event()

    def hung(self) -> bool:
        return self.hang is not None and self.started and time.monotonic() - self.started >= self.hang

    def video_silent(self) -> bool:
        if self.hung():
            return True
        if self.silent is None or not self.started:
            return False
        after, length = self.silent
        elapsed = time.monotonic() - self.started
        return elapsed >= after and (length == 0 or elapsed < after + length)

    def play(self):
        self.started = time.monotonic()
        if self.video:
            threading.Thread(target=self._stream, args=(self.video,), daemon=True).start()
        if self.audio:
            threading.Thread(target=self._sound, args=(self.audio,), daemon=True).start()

    def _sound(self, out: Output):
        sequence = int.from_bytes(os.urandom(2), "big")
        timestamp = int.from_bytes(os.urandom(4), "big")
        ssrc = int.from_bytes(os.urandom(4), "big")
        if self.pcmu:
            ulaw = self.server.ulaw
            packets = [(ulaw[i:i + PCMU_PACKET], PCMU_PACKET) for i in range(0, len(ulaw) - PCMU_PACKET + 1, PCMU_PACKET)]
            payload_type, rate = 0, PCMU_RATE
        elif self.opus:
            packets = [(p, OPUS_FRAME) for p in self.server.opus]
            payload_type, rate = OPUS_PAYLOAD_TYPE, 48_000
        else:
            # RFC 3640 AAC-hbr: a 16-bit AU-headers length, one AU header (13-bit size, 3-bit index), the frame.
            packets = [(b"\x00\x10" + (len(f) << 3).to_bytes(2, "big") + f, 1024) for f in self.server.aac]
            payload_type, rate = AAC_PAYLOAD_TYPE, AAC_RATE
        started = time.monotonic()
        played = 0
        try:
            for payload, samples in itertools.cycle(packets):
                if self.stopped.is_set():
                    break
                if self.hung():
                    time.sleep(0.1)
                    continue
                header = bytes([0x80, 0x80 | payload_type]) + (sequence & 0xFFFF).to_bytes(2, "big") + \
                    (timestamp & 0xFFFFFFFF).to_bytes(4, "big") + ssrc.to_bytes(4, "big")
                out.send(header + payload)
                sequence += 1
                timestamp += samples
                played += samples
                delay = started + played / rate - time.monotonic()
                if delay > 0:
                    time.sleep(delay)
        except OSError:
            pass
        finally:
            out.close()

    def _stream(self, out: Output):
        sequence = int.from_bytes(os.urandom(2), "big")
        timestamp = int.from_bytes(os.urandom(4), "big")
        started = time.monotonic()
        frame = 0
        try:
            while not self.stopped.is_set():
                units = self.server.hevc_units if self.hevc else self.server.long_gop_units if self.long_gop else self.server.units
                unit = units[frame % len(units)]
                pack = packetise_hevc if self.hevc else packetise
                # Silent: the frames go by unsent, so what comes after is mid-way between keyframes, as it is from a camera.
                for n, nal in enumerate([] if self.video_silent() else unit):
                    for payload, marker in pack(nal, last=n == len(unit) - 1):
                        header = bytes([0x80, (0x80 if marker else 0) | PAYLOAD_TYPE]) + \
                            (sequence & 0xFFFF).to_bytes(2, "big") + \
                            (timestamp & 0xFFFFFFFF).to_bytes(4, "big") + self.ssrc.to_bytes(4, "big")
                        packet = header + payload
                        out.send(packet)
                        sequence += 1
                frame += 1
                timestamp += CLOCK_RATE // self.fps
                delay = started + frame / self.fps - time.monotonic()
                if delay > 0:
                    time.sleep(delay)
        except OSError:
            pass  # The client went away.
        finally:
            out.close()


def certificate_context() -> ssl.SSLContext:
    """A self-signed certificate for localhost, left in the system's temporary folder for clients to trust."""
    cert = os.path.join(tempfile.gettempdir(), "fake-camera.pem")
    with tempfile.TemporaryDirectory() as folder:
        key = os.path.join(folder, "key.pem")
        subprocess.run(
            ["openssl", "req", "-x509", "-newkey", "rsa:2048", "-nodes", "-days", "2", "-subj", "/CN=fake-camera",
             "-addext", "subjectAltName=DNS:localhost,IP:127.0.0.1", "-addext", "extendedKeyUsage=serverAuth", "-keyout", key, "-out", cert],
            check=True, stderr=subprocess.DEVNULL,
        )
        context = ssl.SSLContext(ssl.PROTOCOL_TLS_SERVER)
        context.load_cert_chain(cert, key)
    print(f"RTSPS certificate in {cert}", flush=True)
    return context


class RtspServer:
    def __init__(self, port: int, backchannel: bool = False, speaker_log: list | None = None, tls_port: int = 0, crying: bool = False, only_paths: list[str] | None = None,
                 host: str = "0.0.0.0"):
        self.host = host
        self.port = port
        self.only_paths = only_paths
        self.tls_port = tls_port
        self.backchannel = backchannel
        self.speaker_log = speaker_log if speaker_log is not None else []
        self.units, sps, pps = render_access_units()
        # The same parameter sets, as only the keyframe interval differs.
        self.long_gop_units = render_access_units(LONG_GOP_SECONDS)[0]
        self.aac, self.ulaw, self.opus = render_audio(crying)
        profile = sps[1:4].hex()
        sprop = base64.b64encode(sps).decode() + "," + base64.b64encode(pps).decode()
        self.fmtp = f"packetization-mode=1;profile-level-id={profile};sprop-parameter-sets={sprop}"
        self.hevc_units, vps, sps, pps = render_hevc_units()
        b64 = lambda nal: base64.b64encode(nal).decode()
        self.hevc_fmtp = f"sprop-vps={b64(vps)};sprop-sps={b64(sps)};sprop-pps={b64(pps)}"
        self.clients: set[socket.socket] = set()
        self.down_until = 0.0

    def restart(self, seconds: float):
        """Acts like a camera restarting: drops every connection and turns new ones away for [seconds]."""
        self.down_until = time.monotonic() + seconds
        for client in list(self.clients):
            try:
                client.shutdown(socket.SHUT_RDWR)
            except OSError:
                pass

    def serve_forever(self):
        if self.tls_port:
            threading.Thread(target=self._listen, args=(self.tls_port, certificate_context()), daemon=True).start()
        self._listen(self.port)

    def _listen(self, port: int, tls: ssl.SSLContext | None = None):
        listener = socket.socket(socket.AF_INET, socket.SOCK_STREAM)
        listener.setsockopt(socket.SOL_SOCKET, socket.SO_REUSEADDR, 1)
        listener.bind((self.host, port))
        listener.listen()
        while True:
            client, address = listener.accept()
            threading.Thread(target=self._accept, args=(client, address, tls), daemon=True).start()

    def _accept(self, client: socket.socket, address, tls: ssl.SSLContext | None):
        if time.monotonic() < self.down_until:
            client.close()
            return
        if tls:
            try:
                client = tls.wrap_socket(client, server_side=True)
            except (ssl.SSLError, OSError) as error:
                print(f"RTSPS {address[0]} handshake failed: {error}", flush=True)
                client.close()
                return
        self.clients.add(client)
        try:
            self._handle(client, address)
        finally:
            self.clients.discard(client)

    def sdp(self, host: str, pcmu: bool, hevc: bool = False, speaker: bool = False, opus: bool = False) -> str:
        if opus:
            audio = [f"m=audio 0 RTP/AVP {OPUS_PAYLOAD_TYPE}", "c=IN IP4 0.0.0.0", f"a=rtpmap:{OPUS_PAYLOAD_TYPE} opus/48000/2", "a=control:track2"]
        elif pcmu:
            audio = ["m=audio 0 RTP/AVP 0", "c=IN IP4 0.0.0.0", f"a=rtpmap:0 PCMU/{PCMU_RATE}", "a=control:track2"]
        else:
            audio = [
                f"m=audio 0 RTP/AVP {AAC_PAYLOAD_TYPE}", "c=IN IP4 0.0.0.0", f"a=rtpmap:{AAC_PAYLOAD_TYPE} MPEG4-GENERIC/{AAC_RATE}/1",
                f"a=fmtp:{AAC_PAYLOAD_TYPE} streamtype=5;profile-level-id=15;mode=AAC-hbr;config={AAC_CONFIG};"
                "SizeLength=13;IndexLength=3;IndexDeltaLength=3",
                "a=control:track2",
            ]
        return "\r\n".join([
            "v=0", f"o=- 0 0 IN IP4 {host}", "s=Vigil fake camera", "t=0 0", "a=control:*",
            f"m=video 0 RTP/AVP {PAYLOAD_TYPE}", "c=IN IP4 0.0.0.0",
            f"a=rtpmap:{PAYLOAD_TYPE} {'H265' if hevc else 'H264'}/{CLOCK_RATE}",
            f"a=fmtp:{PAYLOAD_TYPE} {self.hevc_fmtp if hevc else self.fmtp}", f"a=framerate:{FPS}", "a=control:track1", *audio,
            *(["m=audio 0 RTP/AVP 0", "a=control:speaker", "a=rtpmap:0 PCMU/8000", "a=sendonly"] if speaker else []), "",
        ])

    def _handle(self, client: socket.socket, address):
        lock = threading.Lock()
        session: Session | None = None
        speaking: dict | None = None

        def send(data: bytes):
            with lock:
                client.sendall(data)

        def interleaved(channel: int, packet: bytes):
            send(b"$" + bytes([channel]) + len(packet).to_bytes(2, "big") + packet)

        buffer = b""
        try:
            while True:
                chunk = client.recv(4096)
                if not chunk:
                    break
                buffer += chunk
                while True:
                    # Interleaved from the client: RTCP to skip, or sound for the speaker.
                    if buffer[:1] == b"$":
                        if len(buffer) < 4 or len(buffer) < 4 + int.from_bytes(buffer[2:4], "big"):
                            break
                        packet = buffer[4:4 + int.from_bytes(buffer[2:4], "big")]
                        if speaking is not None and buffer[1] == speaking["channel"]:
                            speaking["packets"] += 1
                            speaking["sound"] += packet[12:]
                        buffer = buffer[4 + len(packet):]
                        continue
                    end = buffer.find(b"\r\n\r\n")
                    if end < 0:
                        break
                    head, buffer = buffer[:end].decode(errors="replace"), buffer[end + 4:]
                    lines = head.split("\r\n")
                    method, url, _ = lines[0].split(" ", 2)
                    headers = {k.strip().lower(): v.strip() for k, v in
                               (line.split(":", 1) for line in lines[1:] if ":" in line)}
                    length = int(headers.get("content-length", 0))
                    while len(buffer) < length:
                        buffer += client.recv(4096)
                    buffer = buffer[length:]
                    if session is not None and session.hung():
                        continue  # Gone without a word: nothing answers.
                    print(f"RTSP {address[0]} {method} {url}", flush=True)
                    if method == "SETUP" and self.backchannel and url.rstrip("/").endswith("speaker"):
                        speaking = {"channel": 0, "packets": 0, "sound": b""}
                    session = self._respond(method, url, headers, address, send, interleaved, session)
                    if method == "TEARDOWN" and speaking:
                        speaking = self._heard(speaking)
        except (OSError, ValueError):
            pass
        finally:
            if speaking:
                self._heard(speaking)
            if session:
                session.stopped.set()
            client.close()

    def _heard(self, speaking: dict) -> None:
        # μ-law: 0xFF and 0x7F are the quietest, 0x00 and 0x80 the loudest.
        peak = max((127 - (byte & 0x7F) for byte in speaking["sound"]), default=0)
        self.speaker_log.append({"route": "backchannel", "packets": speaking["packets"], "bytes": len(speaking["sound"]), "peak": peak})
        print(f"Speaker: {speaking['packets']} packets, {len(speaking['sound'])} bytes over the back channel", flush=True)

    @staticmethod
    def _path(url: str) -> str:
        parts = urllib.parse.urlsplit(url)
        return (parts.path or "/") + (f"?{parts.query}" if parts.query else "")

    def _respond(self, method, url, headers, address, send, interleaved, session):
        cseq = headers.get("cseq", "0")

        def reply(status: str, extra: dict | None = None, body: str = ""):
            lines = [f"RTSP/1.0 {status}", f"CSeq: {cseq}", "Server: Vigil fake camera"]
            lines += [f"{k}: {v}" for k, v in (extra or {}).items()]
            if body:
                lines += ["Content-Type: application/sdp", f"Content-Length: {len(body.encode())}"]
            send(("\r\n".join(lines) + "\r\n\r\n" + body).encode())

        if method == "OPTIONS":
            reply("200 OK", {"Public": "OPTIONS, DESCRIBE, SETUP, PLAY, TEARDOWN, GET_PARAMETER"})
        elif method == "DESCRIBE" and self.only_paths is not None and self._path(url) not in self.only_paths:
            reply("404 Not Found")
        elif method == "DESCRIBE":
            base = url if url.endswith("/") else url + "/"
            if self.backchannel and "www.onvif.org/ver20/backchannel" in headers.get("require", ""):
                reply("200 OK", {"Content-Base": base}, self.sdp(address[0], "pcmu" in url.lower(), "hevc" in url.lower(), opus="opus" in url.lower(), speaker=True))
            else:
                reply("200 OK", {"Content-Base": base}, self.sdp(address[0], "pcmu" in url.lower(), "hevc" in url.lower(), opus="opus" in url.lower()))
        elif method == "SETUP":
            transport = headers.get("transport", "")
            is_audio = url.rstrip("/").endswith("track2")
            if url.rstrip("/").endswith("speaker"):
                if session is None:
                    session = Session(self, pcmu=False)
                reply("200 OK", {"Transport": "RTP/AVP/TCP;unicast;interleaved=0-1", "Session": f"{session.id};timeout=60"})
                return session
            if session is None:
                # From the URL as a whole: the track's control is added after the query, as players do with the Content-Base.
                quiet = re.search(r"silent=([\d.]+):([\d.]+)", url)
                silent = (float(quiet[1]), float(quiet[2])) if quiet else None
                gone = re.search(r"hang=([\d.]+)", url)
                hang = float(gone[1]) if gone else None
                session = Session(self, pcmu="pcmu" in url.lower(), hevc="hevc" in url.lower(), opus="opus" in url.lower(), fps=SLOW_FPS if "slow" in url.lower() else FPS,
                                  silent=silent, hang=hang, long_gop="longgop" in url.lower())
            if "interleaved" in transport or "TCP" in transport:
                channel = 2 if is_audio else 0
                output = Output(tcp_send=interleaved, channel=channel)
                answer = f"RTP/AVP/TCP;unicast;interleaved={channel}-{channel + 1}"
            elif "client_port=" in transport:
                rtp_port = int(transport.split("client_port=")[1].split("-")[0].split(";")[0])
                output = Output(udp_target=(address[0], rtp_port))
                answer = f"RTP/AVP;unicast;client_port={rtp_port}-{rtp_port + 1};server_port=8556-8557"
            else:
                reply("461 Unsupported Transport")
                return session
            if is_audio:
                session.audio = output
            else:
                session.video = output
            reply("200 OK", {"Transport": answer, "Session": f"{session.id};timeout=60"})
        elif method == "PLAY" and session:
            reply("200 OK", {"Session": session.id, "Range": "npt=0.000-"})
            session.play()
        elif method == "TEARDOWN" and session:
            session.stopped.set()
            reply("200 OK", {"Session": session.id})
            session = None
        elif method == "GET_PARAMETER":
            reply("200 OK", {"Session": session.id} if session else None)
        else:
            reply("455 Method Not Valid in This State")
        return session
