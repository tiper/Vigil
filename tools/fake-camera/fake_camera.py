#!/usr/bin/env python3
"""Fake IP camera for development: serves an MJPEG stream, a JPEG snapshot endpoint, an RTSP
(H.264) stream and a small ONVIF device (WS-Discovery, device/media/PTZ/events services).

Frames come from ffmpeg's test pattern, so ffmpeg must be on PATH.

    python3 tools/fake-camera/fake_camera.py [--port 8081] [--no-onvif] [--channels 4] [--bind 127.0.0.1]

    MJPEG:    http://localhost:8081/video.mjpg
    Snapshot: http://localhost:8081/snapshot.jpg
    RTSP:     rtsp://localhost:8654/main  (any path, or only --only-paths; TCP or UDP; AAC sound, G.711 on /pcmu, Opus on /opus; ?silent=A:B and ?hang=A go quiet A seconds in; a keyframe every 10 s on /longgop)
    Speaker:  --backchannel or --yi-hack; /speaker-log says what it was sent
    ONVIF:    http://localhost:8081/onvif/device_service  (user admin, password admin)

PTZ commands are printed and listed at http://localhost:8081/ptz-log. Event subscribers see
motion every 20 seconds, and with --people and --vehicles a person and a vehicle turn about with it. --clock-offset puts the ONVIF clock out until it's set. A SystemReboot drops the RTSP streams and refuses them for 15 seconds.
CORS is open so the web build can use it too. It listens on every network interface unless --bind
names one address, which also turns WS-Discovery off, as that listens everywhere. --port 0 leaves
out HTTP and all it serves: MJPEG, snapshots, ONVIF with WS-Discovery, the logs and --web-ptz.
"""
import argparse
import base64
import glob
import hashlib
import itertools
import json
import os
import re
import socket
import struct
import subprocess
import tempfile
import threading
import time
import urllib.parse
import uuid
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer

from rtsp_server import RtspServer

FPS = 10


def render_frames() -> list[bytes]:
    with tempfile.TemporaryDirectory() as out:
        subprocess.run(
            ["ffmpeg", "-loglevel", "error", "-f", "lavfi", "-i", f"testsrc=size=1280x720:rate={FPS}",
             "-frames:v", str(FPS * 5), "-q:v", "6", os.path.join(out, "f%03d.jpg")],
            check=True,
        )
        frames = []
        for path in sorted(glob.glob(os.path.join(out, "*.jpg"))):
            with open(path, "rb") as f:
                frames.append(f.read())
        return frames


class PanningScene:
    """A still scene larger than the picture, which pan and tilt really move across (--pan)."""

    SPEED = 300  # pixels a second
    STEP = 4

    def __init__(self) -> None:
        self.folder = tempfile.TemporaryDirectory()
        self.scene = os.path.join(self.folder.name, "scene.png")
        subprocess.run(["ffmpeg", "-loglevel", "error", "-f", "lavfi", "-i", "mandelbrot=size=3200x1800:start_scale=1.5",
                        "-vf", "format=yuv420p,eq=contrast=1.4", "-frames:v", "1", self.scene], check=True)
        self.x, self.y = 960.0, 540.0
        self.velocity = (0, 0)
        self.since = time.time()
        self.cache: dict[tuple[int, int], bytes] = {}
        self.lock = threading.Lock()

    def move(self, pan: float, tilt: float) -> None:
        with self.lock:
            self.advance()
            self.velocity = (pan, tilt)

    def advance(self) -> None:
        now = time.time()
        self.x = min(1920, max(0, self.x + self.velocity[0] * self.SPEED * (now - self.since)))
        self.y = min(1080, max(0, self.y - self.velocity[1] * self.SPEED * (now - self.since)))
        self.since = now

    def frame(self) -> bytes:
        with self.lock:
            self.advance()
            key = (int(self.x) // self.STEP * self.STEP, int(self.y) // self.STEP * self.STEP)
            if key not in self.cache:
                out = os.path.join(self.folder.name, "crop.jpg")
                subprocess.run(["ffmpeg", "-loglevel", "error", "-y", "-i", self.scene, "-vf",
                                f"crop=1280:720:{key[0]}:{key[1]}", "-frames:v", "1", "-q:v", "6", "-update", "1", out], check=True)
                with open(out, "rb") as f:
                    self.cache[key] = f.read()
            return self.cache[key]


scene: PanningScene | None = None
ONVIF_USER, ONVIF_PASSWORD = "admin", "admin"
DEVICE_UUID = uuid.uuid4()
ptz_log: list[dict] = []
speaker_log: list[dict] = []
rtsp_server: RtspServer | None = None


def peak(clip: bytes) -> int:
    """How loud 16-bit little-endian sound gets."""
    return max((abs(int.from_bytes(clip[i:i + 2], "little", signed=True)) for i in range(0, len(clip) - 1, 2)), default=0)
PRESETS = [("1", "Front door"), ("2", "Driveway"), ("3", "Garden")]
MOTION_EVERY = 20  # seconds between pretend motion events
EVENT_TOPICS = ["tns1:RuleEngine/CellMotionDetector/Motion"]  # taken in turn
REFERENCE_PARAMETERS = False  # keeps every subscription at one address, told apart by a reference parameter, as Axis does
DAFANG_CLOCK = False  # gives the year since 1900 and ignores SetSystemDateAndTime, as Dafang Hacks does
CLOCK_OFFSET = 0  # seconds the clock is off, until a SetSystemDateAndTime puts it right
STEPPER = False  # gives and takes its position in motor steps, as Dafang Hacks does
ZOOMS = True  # its lens zooms, and it says so
DEGREES = False  # gives and takes its position in degrees, as yi-hack does
MEDIA2_ONLY = False
position = [1000, 300]
subscriptions: dict[str, float] = {}  # id -> when motion was last delivered
RTSP_PORT = 8654

SCHEMA = "http://www.onvif.org/ver10/schema"


def envelope(body: str) -> bytes:
    return (
        '<?xml version="1.0" encoding="UTF-8"?>'
        '<env:Envelope xmlns:env="http://www.w3.org/2003/05/soap-envelope" '
        f'xmlns:tds="http://www.onvif.org/ver10/device/wsdl" xmlns:tr2="http://www.onvif.org/ver20/media/wsdl" xmlns:trt="http://www.onvif.org/ver10/media/wsdl" '
        f'xmlns:tptz="http://www.onvif.org/ver20/ptz/wsdl" xmlns:tev="http://www.onvif.org/ver10/events/wsdl" '
        f'xmlns:wsnt="http://docs.oasis-open.org/wsn/b-2" xmlns:wsa="http://www.w3.org/2005/08/addressing" xmlns:tt="{SCHEMA}">'
        f"<env:Body>{body}</env:Body></env:Envelope>"
    ).encode()


def fault(reason: str, subcode: str = "ter:ActionNotSupported") -> bytes:
    return envelope(
        '<env:Fault><env:Code><env:Value>env:Sender</env:Value>'
        f'<env:Subcode><env:Value xmlns:ter="http://www.onvif.org/ver10/error">{subcode}</env:Value></env:Subcode></env:Code>'
        f'<env:Reason><env:Text xml:lang="en">{reason}</env:Text></env:Reason></env:Fault>'
    )


def authorised(request: str) -> bool:
    """Checks a WS-Security UsernameToken with a password digest."""
    def field(name):
        match = re.search(rf"<(?:\w+:)?{name}\b[^>]*>([^<]*)</(?:\w+:)?{name}>", request)
        return match.group(1).strip() if match else None
    user, digest, nonce, created = field("Username"), field("Password"), field("Nonce"), field("Created")
    if None in (user, digest, nonce, created) or user != ONVIF_USER:
        return False
    expected = base64.b64encode(hashlib.sha1(base64.b64decode(nonce) + created.encode() + ONVIF_PASSWORD.encode()).digest())
    return expected.decode() == digest


PROFILES = [("main", "MainStream", 1280, 720, "vs1"), ("sub", "SubStream", 640, 360, "vs1")]


def recorder_profiles(channels: int) -> list:
    """An NVR's profiles: a main and a sub stream per channel, each channel its own video source."""
    return [
        (f"ch{n}_{kind}", f"Channel {n} {kind}", w, h, f"vs{n}")
        for n in range(1, channels + 1)
        for kind, w, h in (("main", 1280, 720), ("sub", 640, 360))
    ]


def media2_response(action: str, request: str, host: str, base: str) -> tuple[int, bytes] | None:
    """Answers as a camera that only has the newer Media service (ver20) does."""
    if action == "GetCapabilities":
        return 400, fault("Not supported", "ter:ActionNotSupported")
    if action == "GetServices":
        services = "".join(
            f"<tds:Service><tds:Namespace>{namespace}</tds:Namespace><tds:XAddr>{base}/{name}</tds:XAddr></tds:Service>"
            for namespace, name in [
                ("http://www.onvif.org/ver10/device/wsdl", "device_service"),
                ("http://www.onvif.org/ver20/media/wsdl", "media2_service"),
                ("http://www.onvif.org/ver20/ptz/wsdl", "ptz_service"),
            ]
        )
        return 200, envelope(f"<tds:GetServicesResponse>{services}</tds:GetServicesResponse>")
    if action == "GetProfiles":
        profiles = "".join(
            f'<tr2:Profiles token="{token}" fixed="true"><tt:Name>{name}</tt:Name><tr2:Configurations>'
            f'<tr2:VideoSource token="vsc_{token}"><tt:Name>{source}</tt:Name><tt:SourceToken>{source}</tt:SourceToken></tr2:VideoSource>'
            f'<tr2:VideoEncoder token="enc_{token}"><tt:Name>enc</tt:Name><tt:Encoding>H265</tt:Encoding>'
            f"<tt:Resolution><tt:Width>{w}</tt:Width><tt:Height>{h}</tt:Height></tt:Resolution></tr2:VideoEncoder>"
            + ('<tr2:PTZ token="ptz"><tt:Name>ptz</tt:Name></tr2:PTZ>' if token == "main" else "")
            + "</tr2:Configurations></tr2:Profiles>"
            for token, name, w, h, source in PROFILES
        )
        return 200, envelope(f"<tr2:GetProfilesResponse>{profiles}</tr2:GetProfilesResponse>")
    if action == "GetStreamUri":
        token = re.search(r"ProfileToken>([^<]+)<", request).group(1)
        return 200, envelope(f"<tr2:GetStreamUriResponse><tr2:Uri>rtsp://{host.split(':')[0]}:{RTSP_PORT}/{token}</tr2:Uri></tr2:GetStreamUriResponse>")
    if action == "GetSnapshotUri":
        # Strict about it like real cameras: this one has no Protocol, unlike GetStreamUri.
        if "Protocol" in request:
            return 400, envelope("<SOAP-ENV:Fault><SOAP-ENV:Code><SOAP-ENV:Value>SOAP-ENV:Sender</SOAP-ENV:Value></SOAP-ENV:Code></SOAP-ENV:Fault>")
        return 200, envelope(f"<tr2:GetSnapshotUriResponse><tr2:Uri>http://{host}/snapshot.jpg</tr2:Uri></tr2:GetSnapshotUriResponse>")
    return None


def onvif_response(path: str, request: str, host: str) -> tuple[int, bytes]:
    global CLOCK_OFFSET
    action = re.search(r"<(?:\w+:)?Body[^>]*>\s*<(?:\w+:)?(\w+)", request)
    action = action.group(1) if action else ""
    if action == "GetSystemDateAndTime":
        t = time.gmtime(time.time() + CLOCK_OFFSET)
        return 200, envelope(
            "<tds:GetSystemDateAndTimeResponse><tds:SystemDateAndTime><tt:DateTimeType>NTP</tt:DateTimeType>"
            f"<tt:UTCDateTime><tt:Time><tt:Hour>{t.tm_hour}</tt:Hour><tt:Minute>{t.tm_min}</tt:Minute><tt:Second>{t.tm_sec}</tt:Second></tt:Time>"
            f"<tt:Date><tt:Year>{t.tm_year - 1900 if DAFANG_CLOCK else t.tm_year}</tt:Year><tt:Month>{t.tm_mon}</tt:Month><tt:Day>{t.tm_mday}</tt:Day></tt:Date></tt:UTCDateTime>"
            "</tds:SystemDateAndTime></tds:GetSystemDateAndTimeResponse>"
        )
    if not authorised(request):
        return 400, fault("Sender not authorized", "ter:NotAuthorized")
    base = f"http://{host}/onvif"
    if MEDIA2_ONLY:
        media2 = media2_response(action, request, host, base)
        if media2:
            return media2
    if action == "GetCapabilities":
        return 200, envelope(
            "<tds:GetCapabilitiesResponse><tds:Capabilities>"
            f"<tt:Device><tt:XAddr>{base}/device_service</tt:XAddr></tt:Device>"
            f"<tt:Media><tt:XAddr>{base}/media_service</tt:XAddr></tt:Media>"
            f"<tt:PTZ><tt:XAddr>{base}/ptz_service</tt:XAddr></tt:PTZ>"
            f"<tt:Events><tt:XAddr>{base}/event_service</tt:XAddr><tt:WSSubscriptionPolicySupport>false</tt:WSSubscriptionPolicySupport>"
            "<tt:WSPullPointSupport>true</tt:WSPullPointSupport></tt:Events>"
            "</tds:Capabilities></tds:GetCapabilitiesResponse>"
        )
    if action == "SystemReboot":
        print("ONVIF SystemReboot: RTSP down for 15 s", flush=True)
        if rtsp_server:
            rtsp_server.restart(15)
        return 200, envelope("<tds:SystemRebootResponse><tds:Message>Rebooting</tds:Message></tds:SystemRebootResponse>")
    if action == "SetSystemDateAndTime":
        if not DAFANG_CLOCK:
            CLOCK_OFFSET = 0
        print("ONVIF SetSystemDateAndTime:", "ignored" if DAFANG_CLOCK else "clock set", flush=True)
        return 200, envelope("<tds:SetSystemDateAndTimeResponse/>")
    if action == "GetDeviceInformation":
        return 200, envelope(
            "<tds:GetDeviceInformationResponse><tds:Manufacturer>Vigil</tds:Manufacturer><tds:Model>Fake Camera</tds:Model>"
            "<tds:FirmwareVersion>1.0</tds:FirmwareVersion><tds:SerialNumber>0001</tds:SerialNumber><tds:HardwareId>fake</tds:HardwareId>"
            "</tds:GetDeviceInformationResponse>"
        )
    if action == "GetProfiles":
        profiles = "".join(
            f'<trt:Profiles token="{token}" fixed="true"><tt:Name>{name}</tt:Name>'
            f"<tt:VideoEncoderConfiguration token=\"enc_{token}\"><tt:Name>enc</tt:Name><tt:Encoding>H264</tt:Encoding>"
            f"<tt:Resolution><tt:Width>{w}</tt:Width><tt:Height>{h}</tt:Height></tt:Resolution></tt:VideoEncoderConfiguration>"
            f'<tt:VideoSourceConfiguration token="vsc_{token}"><tt:Name>{source}</tt:Name><tt:UseCount>2</tt:UseCount>'
            f"<tt:SourceToken>{source}</tt:SourceToken></tt:VideoSourceConfiguration>"
            + ('<tt:PTZConfiguration token="ptz"><tt:Name>ptz</tt:Name></tt:PTZConfiguration>' if token == "main" else "")
            + "</trt:Profiles>"
            for token, name, w, h, source in PROFILES
        )
        return 200, envelope(f"<trt:GetProfilesResponse>{profiles}</trt:GetProfilesResponse>")
    if action == "GetStreamUri":
        token = re.search(r"ProfileToken>([^<]+)<", request).group(1)
        return 200, envelope(
            f"<trt:GetStreamUriResponse><trt:MediaUri><tt:Uri>rtsp://{host.split(':')[0]}:{RTSP_PORT}/{token}</tt:Uri>"
            "<tt:InvalidAfterConnect>false</tt:InvalidAfterConnect><tt:InvalidAfterReboot>false</tt:InvalidAfterReboot>"
            "<tt:Timeout>PT0S</tt:Timeout></trt:MediaUri></trt:GetStreamUriResponse>"
        )
    if action == "GetSnapshotUri":
        return 200, envelope(
            f"<trt:GetSnapshotUriResponse><trt:MediaUri><tt:Uri>http://{host}/snapshot.jpg</tt:Uri></trt:MediaUri></trt:GetSnapshotUriResponse>"
        )
    if action == "GetPresets":
        presets = "".join(
            f'<tptz:Preset token="{token}"><tt:Name>{name}</tt:Name></tptz:Preset>' for token, name in PRESETS
        )
        return 200, envelope(f"<tptz:GetPresetsResponse>{presets}</tptz:GetPresetsResponse>")
    if action == "SetPreset":
        name = re.search(r"PresetName>([^<]*)<", request)
        token = str(max((int(t) for t, _ in PRESETS), default=0) + 1)
        PRESETS.append((token, name.group(1) if name else f"Preset {token}"))
        print("PTZ saved preset", token, flush=True)
        return 200, envelope(f"<tptz:SetPresetResponse><tptz:PresetToken>{token}</tptz:PresetToken></tptz:SetPresetResponse>")
    if action == "RemovePreset":
        token = re.search(r"PresetToken>([^<]+)<", request)
        PRESETS[:] = [p for p in PRESETS if not token or p[0] != token.group(1)]
        print("PTZ removed preset", token and token.group(1), flush=True)
        return 200, envelope("<tptz:RemovePresetResponse/>")
    if action in ("GotoHomePosition", "SetHomePosition"):
        entry = {"action": action, "time": time.time()}
        ptz_log.append(entry)
        del ptz_log[:-50]
        print("PTZ", entry, flush=True)
        return 200, envelope(f"<tptz:{action}Response/>")
    if action == "GotoPreset":
        token = re.search(r"PresetToken>([^<]+)<", request)
        entry = {"action": action, "time": time.time(), "preset": token.group(1) if token else None}
        ptz_log.append(entry)
        del ptz_log[:-50]
        print("PTZ", entry, flush=True)
        return 200, envelope("<tptz:GotoPresetResponse/>")
    if action == "GetEventProperties":
        topics = {}
        for topic in EVENT_TOPICS:
            node = topics
            for name in topic.split("/"):
                node = node.setdefault(name, {})

        is_topic = ' wstop:topic="true"'

        def topic_set(node: dict) -> str:
            if not node:
                return (
                    '<tt:MessageDescription IsProperty="true"><tt:Source>'
                    '<tt:SimpleItemDescription Name="VideoSourceConfigurationToken" Type="tt:ReferenceToken"/></tt:Source>'
                    '<tt:Data><tt:SimpleItemDescription Name="IsMotion" Type="xsd:boolean"/></tt:Data></tt:MessageDescription>'
                )
            # Only the last name of a topic is one to subscribe to.
            return "".join(
                f"<{name}{'' if children else is_topic}>{topic_set(children)}</{name}>" for name, children in node.items()
            )

        return 200, envelope(
            '<tev:GetEventPropertiesResponse xmlns:wstop="http://docs.oasis-open.org/wsn/t-1" xmlns:tns1="http://www.onvif.org/ver10/topics">'
            "<tev:TopicNamespaceLocation>http://www.onvif.org/onvif/ver10/topics/topicns.xml</tev:TopicNamespaceLocation>"
            f"<wsnt:FixedTopicSet>true</wsnt:FixedTopicSet><wstop:TopicSet>{topic_set(topics)}</wstop:TopicSet>"
            "</tev:GetEventPropertiesResponse>"
        )
    if action == "CreatePullPointSubscription":
        sid = os.urandom(4).hex()
        subscriptions[sid] = time.time()
        print("EVENTS subscribe", sid, flush=True)
        now = time.strftime("%Y-%m-%dT%H:%M:%SZ", time.gmtime())
        reference = f"<wsa:Address>{base}/subscription/{sid}</wsa:Address>"
        if REFERENCE_PARAMETERS:
            reference = (
                f"<wsa:Address>{base}/subscription</wsa:Address><wsa:ReferenceParameters>"
                f'<dom0:SubscriptionId xmlns:dom0="http://www.axis.com/2009/event">{sid}</dom0:SubscriptionId></wsa:ReferenceParameters>'
            )
        return 200, envelope(
            f"<tev:CreatePullPointSubscriptionResponse><tev:SubscriptionReference>{reference}"
            f"</tev:SubscriptionReference><wsnt:CurrentTime>{now}</wsnt:CurrentTime><wsnt:TerminationTime>{now}</wsnt:TerminationTime>"
            "</tev:CreatePullPointSubscriptionResponse>"
        )
    if action in ("PullMessages", "Renew", "Unsubscribe"):
        sid = path.rsplit("/", 1)[-1]
        if REFERENCE_PARAMETERS:
            echoed = re.search(r'<(?:\w+:)?SubscriptionId\b[^>]*http://www\.axis\.com/2009/event[^>]*>([^<]+)<', request)
            sid = echoed.group(1) if echoed else ""
        if sid not in subscriptions:
            return 400, fault("No such subscription", "ter:InvalidArgVal")
        if "/PullPointSubscription/PullMessagesRequest" not in request and action == "PullMessages":
            return 400, fault("WS-Addressing Action missing", "ter:InvalidArgVal")
        if action == "Unsubscribe":
            del subscriptions[sid]
            print("EVENTS unsubscribe", sid, flush=True)
            return 200, envelope("<wsnt:UnsubscribeResponse/>")
        if action == "Renew":
            return 200, envelope("<wsnt:RenewResponse><wsnt:TerminationTime>2099-01-01T00:00:00Z</wsnt:TerminationTime></wsnt:RenewResponse>")
        timeout = re.search(r"Timeout>PT(\d+)S<", request)
        deadline = time.time() + min(int(timeout.group(1)) if timeout else 10, 10)
        messages = ""
        while time.time() < deadline:
            if time.time() - subscriptions.get(sid, 0) >= MOTION_EVERY:
                subscriptions[sid] = time.time()
                at = time.strftime("%Y-%m-%dT%H:%M:%SZ", time.gmtime())
                EVENT_TOPICS.append(topic := EVENT_TOPICS.pop(0))
                messages = (
                    '<wsnt:NotificationMessage><wsnt:Topic Dialect="http://www.onvif.org/ver10/tev/topicExpression/ConcreteSet">'
                    f"{topic}</wsnt:Topic><wsnt:Message>"
                    f'<tt:Message UtcTime="{at}" PropertyOperation="Changed"><tt:Source>'
                    '<tt:SimpleItem Name="VideoSourceConfigurationToken" Value="vsc"/></tt:Source>'
                    '<tt:Data><tt:SimpleItem Name="IsMotion" Value="true"/></tt:Data></tt:Message>'
                    "</wsnt:Message></wsnt:NotificationMessage>"
                )
                print("EVENTS", topic, "->", sid, flush=True)
                break
            time.sleep(0.25)
        now = time.strftime("%Y-%m-%dT%H:%M:%SZ", time.gmtime())
        return 200, envelope(
            f"<tev:PullMessagesResponse><tev:CurrentTime>{now}</tev:CurrentTime><tev:TerminationTime>{now}</tev:TerminationTime>"
            f"{messages}</tev:PullMessagesResponse>"
        )
    if action == "GetNodes":
        # Dafang Hacks claims a zoom, with or without one.
        zoom = "<tt:ContinuousZoomVelocitySpace/>" if ZOOMS or STEPPER else ""
        return 200, envelope('<tptz:GetNodesResponse><tptz:PTZNode token="node"><tt:SupportedPTZSpaces><tt:ContinuousPanTiltVelocitySpace/>'
                             f"{zoom}</tt:SupportedPTZSpaces></tptz:PTZNode></tptz:GetNodesResponse>")
    if action == "GetStatus":
        x, y = position if STEPPER else (f"{position[0] / 10:f}", f"{position[1] / 10:f}") if DEGREES else (0.1, 0.2)
        return 200, envelope(f'<tptz:GetStatusResponse><tptz:PTZStatus><tt:Position><tt:PanTilt x="{x}" y="{y}"/></tt:Position></tptz:PTZStatus></tptz:GetStatusResponse>')
    if action == "AbsoluteMove" and not (STEPPER or DEGREES):
        return 400, fault("AbsoluteMove isn't supported", "ter:InvalidArgVal")
    if action in ("ContinuousMove", "AbsoluteMove", "Stop"):
        entry = {"action": action, "time": time.time()}
        if action != "Stop":
            pan_tilt = re.search(r'PanTilt[^>]*x="([^"]+)"[^>]*y="([^"]+)"', request)
            zoom = re.search(r'Zoom[^>]*x="([^"]+)"', request)
            entry.update(pan=float(pan_tilt.group(1)) if pan_tilt else 0, tilt=float(pan_tilt.group(2)) if pan_tilt else 0,
                         zoom=float(zoom.group(1)) if zoom else 0)
        if action == "AbsoluteMove":
            position[:] = [int(entry["pan"]), int(entry["tilt"])]
        ptz_log.append(entry)
        del ptz_log[:-50]
        print("PTZ", entry, flush=True)
        return 200, envelope(f"<tptz:{action}Response/>")
    return 400, fault(f"Unsupported action {action}")


EVERY_INTERFACE = "0.0.0.0"


def local_ip() -> str:
    with socket.socket(socket.AF_INET, socket.SOCK_DGRAM) as s:
        try:
            s.connect(("10.255.255.255", 1))
            return s.getsockname()[0]
        except OSError:
            return "127.0.0.1"


def ws_discovery(port: int):
    """Answers WS-Discovery probes for NetworkVideoTransmitter on 239.255.255.250:3702."""
    sock = socket.socket(socket.AF_INET, socket.SOCK_DGRAM, socket.IPPROTO_UDP)
    sock.setsockopt(socket.SOL_SOCKET, socket.SO_REUSEADDR, 1)
    if hasattr(socket, "SO_REUSEPORT"):
        sock.setsockopt(socket.SOL_SOCKET, socket.SO_REUSEPORT, 1)
    sock.bind(("", 3702))
    sock.setsockopt(socket.IPPROTO_IP, socket.IP_ADD_MEMBERSHIP, struct.pack("4s4s", socket.inet_aton("239.255.255.250"), socket.inet_aton("0.0.0.0")))
    while True:
        data, sender = sock.recvfrom(65535)
        text = data.decode(errors="replace")
        if "Probe" not in text or "ProbeMatches" in text:
            continue
        message_id = re.search(r"MessageID[^>]*>([^<]+)<", text)
        address = f"http://{local_ip()}:{port}/onvif/device_service"
        reply = (
            '<?xml version="1.0" encoding="UTF-8"?>'
            '<s:Envelope xmlns:s="http://www.w3.org/2003/05/soap-envelope" xmlns:a="http://schemas.xmlsoap.org/ws/2004/08/addressing" '
            'xmlns:d="http://schemas.xmlsoap.org/ws/2005/04/discovery" xmlns:dn="http://www.onvif.org/ver10/network/wsdl">'
            f"<s:Header><a:MessageID>uuid:{uuid.uuid4()}</a:MessageID>"
            f"<a:RelatesTo>{message_id.group(1) if message_id else ''}</a:RelatesTo>"
            "<a:To>http://schemas.xmlsoap.org/ws/2004/08/addressing/role/anonymous</a:To>"
            "<a:Action>http://schemas.xmlsoap.org/ws/2005/04/discovery/ProbeMatches</a:Action></s:Header>"
            "<s:Body><d:ProbeMatches><d:ProbeMatch>"
            f"<a:EndpointReference><a:Address>urn:uuid:{DEVICE_UUID}</a:Address></a:EndpointReference>"
            "<d:Types>dn:NetworkVideoTransmitter</d:Types>"
            "<d:Scopes>onvif://www.onvif.org/type/video_encoder onvif://www.onvif.org/type/ptz "
            "onvif://www.onvif.org/name/Vigil%20Fake%20Camera onvif://www.onvif.org/hardware/Fake_PTZ</d:Scopes>"
            f"<d:XAddrs>{address}</d:XAddrs><d:MetadataVersion>1</d:MetadataVersion>"
            "</d:ProbeMatch></d:ProbeMatches></s:Body></s:Envelope>"
        )
        sock.sendto(reply.encode(), sender)
        print(f"WS-Discovery probe from {sender[0]}:{sender[1]}", flush=True)


def web_ptz_response(brand: str, method: str, path: str, body: str) -> tuple[int, str] | None:
    """A brand's web API for pan, tilt and presets (--web-ptz), for cameras without ONVIF."""
    url = urllib.parse.urlparse(path)
    query = dict(urllib.parse.parse_qsl(url.query))
    if brand == "hikvision" and url.path.startswith("/ISAPI/PTZCtrl/channels/1"):
        rest = url.path.removeprefix("/ISAPI/PTZCtrl/channels/1")
        if method == "GET" and rest == "/capabilities":
            return 200, "<PTZChanelCap><AbsolutePanTiltPositionSpace/></PTZChanelCap>"
        if method == "GET" and rest == "/presets":
            presets = "".join(f"<PTZPreset><enabled>true</enabled><id>{i}</id><presetName>{n}</presetName></PTZPreset>"
                              for i, n in ((1, "Gate"), (2, "Driveway")))
            return 200, f"<PTZPresetList>{presets}</PTZPresetList>"
        if method == "PUT" and rest == "/continuous":
            move = {k: int(re.search(f"<{k}>(-?\\d+)</{k}>", body).group(1)) for k in ("pan", "tilt", "zoom")}
            log_web("move" if any(move.values()) else "stop", move)
            if scene:
                scene.move(move["pan"] / 100, move["tilt"] / 100)
                ptz_log[-1].update(x=round(scene.x), y=round(scene.y))
            return 200, "<ResponseStatus><statusCode>1</statusCode></ResponseStatus>"
        if method == "PUT" and rest.endswith("/goto"):
            log_web("preset", {"token": rest.split("/")[2]})
            return 200, "<ResponseStatus><statusCode>1</statusCode></ResponseStatus>"
    if brand == "dahua" and url.path == "/cgi-bin/ptz.cgi" and method == "GET":
        action = query.get("action")
        if action == "getCurrentProtocolCaps":
            return 200, "caps.Pan=true\ncaps.Tile=true\ncaps.Zoom=true\n"
        if action == "getPresets":
            return 200, "presets[0].Index=1\npresets[0].Name=Gate\npresets[1].Index=2\npresets[1].Name=Driveway\n"
        if action in ("start", "stop"):
            if query.get("code") == "GotoPreset":
                log_web("preset", {"token": query.get("arg2")})
            else:
                log_web("move" if action == "start" else "stop", {"code": query.get("code"), "speed": query.get("arg2")})
            return 200, "OK\r\n"
    return None


def log_web(kind: str, entry: dict):
    print(f"Web PTZ {kind} {entry}", flush=True)
    ptz_log.append({"command": kind, **entry})
    del ptz_log[:-50]


class Handler(BaseHTTPRequestHandler):
    yi_hack = False

    frames: list[bytes] = []
    web_ptz_brand: str | None = None

    def web_ptz(self, method: str) -> bool:
        if not Handler.web_ptz_brand:
            return False
        body = self.rfile.read(int(self.headers.get("Content-Length", 0))).decode(errors="replace") if method != "GET" else ""
        reply = web_ptz_response(Handler.web_ptz_brand, method, self.path, body)
        if reply is None:
            return False
        status, text = reply
        data = text.encode()
        self.send_response(status)
        self.send_header("Content-Type", "text/plain" if Handler.web_ptz_brand == "dahua" else "application/xml")
        self.send_header("Content-Length", str(len(data)))
        self.end_headers()
        self.wfile.write(data)
        return True

    def do_PUT(self):
        if not self.web_ptz("PUT"):
            self.send_error(404)

    def do_POST(self):
        if Handler.yi_hack and self.path.startswith("/cgi-bin/speaker.sh"):
            clip = self.rfile.read(int(self.headers.get("Content-Length", 0)))
            speaker_log.append({"route": "yi-hack", "bytes": len(clip), "seconds": len(clip) / 32000, "peak": peak(clip)})
            print(f"Speaker: {len(clip)} bytes over speaker.sh", flush=True)
            self.reply_json(b'{\n"error":"false",\n"description":""\n}')
            return
        if not self.path.startswith("/onvif/"):
            self.send_error(404)
            return
        request = self.rfile.read(int(self.headers.get("Content-Length", 0))).decode(errors="replace")
        status, body = onvif_response(self.path, request, self.headers.get("Host", "localhost"))
        self.send_response(status)
        self.send_header("Content-Type", "application/soap+xml; charset=utf-8")
        self.send_header("Content-Length", str(len(body)))
        self.send_header("Access-Control-Allow-Origin", "*")
        self.end_headers()
        self.wfile.write(body)

    def do_OPTIONS(self):
        # CORS preflight for the web build's SOAP requests.
        self.send_response(204)
        self.send_header("Access-Control-Allow-Origin", "*")
        self.send_header("Access-Control-Allow-Methods", "GET, POST, OPTIONS")
        self.send_header("Access-Control-Allow-Headers", "Content-Type, Authorization")
        self.end_headers()

    def reply_json(self, body: bytes):
        self.send_response(200)
        self.send_header("Content-Type", "application/json")
        self.send_header("Content-Length", str(len(body)))
        self.end_headers()
        self.wfile.write(body)

    def do_GET(self):
        if self.web_ptz("GET"):
            return
        if self.path.startswith("/speaker-log"):
            self.reply_json(json.dumps(speaker_log).encode())
            return
        if Handler.yi_hack and self.path.startswith("/cgi-bin/status.json"):
            self.reply_json(b'{"name":"yi-hack-mstar","fw_version":"0.5.8","model_suffix":"h201c"}')
            return
        if self.path.startswith("/ptz-log"):
            body = json.dumps(ptz_log).encode()
            self.send_response(200)
            self.send_header("Content-Type", "application/json")
            self.send_header("Content-Length", str(len(body)))
            self.end_headers()
            self.wfile.write(body)
        elif self.path.startswith("/video.mjpg"):
            self.stream()
        elif self.path.startswith("/snapshot.jpg"):
            frame = self.frames[int(time.time() * FPS) % len(self.frames)]
            self.send_response(200)
            self.send_header("Content-Type", "image/jpeg")
            self.send_header("Content-Length", str(len(frame)))
            self.send_header("Access-Control-Allow-Origin", "*")
            self.end_headers()
            self.wfile.write(frame)
        else:
            self.send_error(404)

    def stream(self):
        self.send_response(200)
        self.send_header("Content-Type", "multipart/x-mixed-replace; boundary=frame")
        self.send_header("Access-Control-Allow-Origin", "*")
        self.send_header("Cache-Control", "no-cache")
        self.end_headers()
        try:
            for frame in iter(scene.frame, None) if scene else itertools.cycle(self.frames):
                self.wfile.write(b"--frame\r\nContent-Type: image/jpeg\r\n")
                self.wfile.write(f"Content-Length: {len(frame)}\r\n\r\n".encode())
                self.wfile.write(frame + b"\r\n")
                time.sleep(1 / FPS)
        except (BrokenPipeError, ConnectionResetError):
            pass

    def log_message(self, *args):
        pass


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--port", type=int, default=8081, help="HTTP: MJPEG, snapshots, ONVIF and the logs; 0 turns it off, and WS-Discovery with it")
    parser.add_argument("--bind", default=EVERY_INTERFACE, metavar="ADDRESS", help="listen on this IPv4 address only, such as 127.0.0.1; "
                        f"WS-Discovery answers only with {EVERY_INTERFACE}, as it listens on every interface")
    parser.add_argument("--no-onvif", action="store_true", help="don't answer WS-Discovery probes")
    parser.add_argument("--pan", action="store_true", help="show a scene that pan and tilt really move across (MJPEG, with --web-ptz)")
    parser.add_argument("--degrees", action="store_true", help="give and take the position in degrees, as yi-hack does")
    parser.add_argument("--stepper", action="store_true", help="give and take the position in motor steps, as Dafang Hacks does")
    # Not 8554: the Android emulator listens there itself, so the camera would be unreachable from it.
    parser.add_argument("--no-zoom", action="store_true", help="turn but not zoom, and say so, as yi-hack does")
    parser.add_argument("--media2-only", action="store_true", help="have only the newer ONVIF Media service, as some H.265 cameras do")
    parser.add_argument("--clock-offset", type=int, default=0, help="seconds the ONVIF clock is off, until Vigil sets it")
    parser.add_argument("--dafang-clock", action="store_true", help="give the year since 1900 and ignore setting the clock, as Dafang Hacks does")
    parser.add_argument("--channels", type=int, default=1, help="more than 1 acts as a recorder (NVR) with that many cameras")
    parser.add_argument("--web-ptz", choices=["hikvision", "dahua"], help="answer that brand's web API for pan and tilt")
    parser.add_argument("--people", action="store_true", help="say that it saw a person, turn about with plain motion")
    parser.add_argument("--vehicles", action="store_true", help="say that it saw a vehicle, turn about with the rest")
    parser.add_argument("--reference-parameters", action="store_true", help="tell event subscriptions apart by a WS-Addressing reference parameter, as Axis does")
    parser.add_argument("--rtsp-port", type=int, default=8654, help="0 turns the RTSP server off")
    parser.add_argument("--only-paths", help="comma-separated RTSP paths to serve, with any query; every other path is 404, ONVIF's too")
    parser.add_argument("--rtsps-port", type=int, default=0, help="also serve RTSP over TLS here, with a self-signed certificate")
    parser.add_argument("--yi-hack", action="store_true", help="answer as yi-hack firmware, with its speaker.sh")
    parser.add_argument("--backchannel", action="store_true", help="have a speaker on ONVIF's RTSP audio back channel, in G.711")
    parser.add_argument("--crying", action="store_true", help="sound quiet for seven seconds in ten, then loud, to set off sound alerts")
    args = parser.parse_args()
    global RTSP_PORT, PROFILES, REFERENCE_PARAMETERS, STEPPER, ZOOMS, DEGREES, MEDIA2_ONLY, CLOCK_OFFSET, DAFANG_CLOCK, scene, rtsp_server
    scene = PanningScene() if args.pan else None
    STEPPER = args.stepper
    ZOOMS = not args.no_zoom
    CLOCK_OFFSET = args.clock_offset
    DAFANG_CLOCK = args.dafang_clock
    DEGREES = args.degrees
    MEDIA2_ONLY = args.media2_only
    if args.channels > 1:
        PROFILES = recorder_profiles(args.channels)
    if args.people:
        EVENT_TOPICS.append("tns1:RuleEngine/MyRuleDetector/PeopleDetect")
    if args.vehicles:
        EVENT_TOPICS.append("tns1:RuleEngine/MyRuleDetector/VehicleDetect")
    REFERENCE_PARAMETERS = args.reference_parameters
    RTSP_PORT = args.rtsp_port
    Handler.yi_hack = args.yi_hack
    if not args.port and not args.rtsp_port:
        parser.error("--port 0 and --rtsp-port 0 leave nothing to serve")
    host = "localhost" if args.bind == EVERY_INTERFACE else args.bind
    if args.rtsp_port:
        rtsp_server = RtspServer(args.rtsp_port, backchannel=args.backchannel, speaker_log=speaker_log, tls_port=args.rtsps_port, crying=args.crying,
                                  only_paths=args.only_paths.split(",") if args.only_paths else None, host=args.bind)
        print(f"RTSP (H.264) on rtsp://{host}:{args.rtsp_port}/main", flush=True)
        if not args.port:
            # In the foreground, so that a busy --rtsp-port ends the script rather than leaving it idle.
            return rtsp_server.serve_forever()
        threading.Thread(target=rtsp_server.serve_forever, daemon=True).start()
    Handler.frames = render_frames()
    Handler.web_ptz_brand = args.web_ptz
    print(f"Fake camera on http://{host}:{args.port}/video.mjpg and /snapshot.jpg", flush=True)
    if not args.no_onvif:
        if args.bind == EVERY_INTERFACE:
            threading.Thread(target=ws_discovery, args=(args.port,), daemon=True).start()
        print(f"ONVIF device on http://{host}:{args.port}/onvif/device_service ({ONVIF_USER}/{ONVIF_PASSWORD})", flush=True)
    ThreadingHTTPServer((args.bind, args.port), Handler).serve_forever()


if __name__ == "__main__":
    main()
