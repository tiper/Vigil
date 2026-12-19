#!/bin/sh
# Checks what a phone running Vigil's camera mode offers a recorder that isn't Vigil.
#
# Run it when you have a Hikvision panel, an NVR or any other ONVIF recorder to hand: it exercises
# everything such a recorder does before it will accept a camera, so one sitting with the hardware
# is enough to find out what works.
#
#   tools/check-onvif.sh <phone-ip> [user]
#
# Given a user name, it asks for the password without showing it, or takes it from the
# VIGIL_PASSWORD environment variable; it's never an argument, which would leave it in the shell's
# history and in the process list. Without a user name the calls that need a sign-in are skipped
# and the rest still runs. Nothing is written to the phone, and no picture is saved: the snapshot
# is fetched and its size reported, not stored.

set -eu

HOST="${1:-}"
USER="${2:-}"
PASS="${VIGIL_PASSWORD:-}"
ONVIF_PORT="${ONVIF_PORT:-8556}"
RTSP_PORT="${RTSP_PORT:-8554}"
PREVIEW_PORT="${PREVIEW_PORT:-8555}"

if [ -z "$HOST" ] || [ $# -gt 2 ]; then
    echo "usage: $0 <phone-ip> [user]   (the password is asked for, or read from VIGIL_PASSWORD)" >&2
    exit 2
fi

if [ -n "$USER" ] && [ -z "$PASS" ]; then
    if [ -t 0 ]; then
        printf 'Password for %s: ' "$USER" >&2
        stty -echo
        trap 'stty echo' EXIT INT TERM
        IFS= read -r PASS || true
        stty echo
        trap - EXIT INT TERM
        echo >&2
    else
        IFS= read -r PASS || true
    fi
fi

# The sign-in goes to curl as a config file on its standard input, where a line break would start a
# directive of its own. No camera's user name or password holds one, so any control character is refused.
case "$USER$PASS" in
    *[[:cntrl:]]*)
        echo "The user name and password can't hold control characters, such as a line break." >&2
        exit 2
        ;;
esac

pass=0
fail=0
skip=0

ok() { echo "  PASS  $1"; pass=$((pass + 1)); }
no() { echo "  FAIL  $1"; fail=$((fail + 1)); }
na() { echo "  SKIP  $1"; skip=$((skip + 1)); }

soap() {
    # $1 = action element, $2 = namespace, $3 = optional header, $4 = optional content of the call
    printf '<?xml version="1.0" encoding="UTF-8"?><s:Envelope xmlns:s="http://www.w3.org/2003/05/soap-envelope">%s<s:Body><%s xmlns="%s">%s</%s></s:Body></s:Envelope>' \
        "${3:-}" "$1" "$2" "${4:-}" "$1"
}

# Prints the status on the first line and the body after it: a command substitution runs in a
# subshell, so a variable set in here would not survive. The body goes to curl on its standard
# input: its sign-in, a digest of the password, would be in the process list as an argument.
call() {
    out=$(soap "$1" "$2" "${3:-}" "${4:-}" | curl -s -m 10 -w '\n%{http_code}' \
        -H 'Content-Type: application/soap+xml; charset=utf-8' \
        --data-binary @- \
        "http://$HOST:$ONVIF_PORT${5:-/onvif/device_service}" 2>/dev/null || true)
    printf '%s\n' "$(printf '%s' "$out" | tail -n 1)"
    printf '%s' "$out" | sed '$d'
}

status_of() { printf '%s' "$1" | head -n 1; }
body_of() { printf '%s' "$1" | tail -n +2; }

# A WS-Security UsernameToken, which every call but the clock needs.
security() {
    [ -n "$USER" ] && [ -n "$PASS" ] || return 1
    nonce_raw=$(head -c 16 /dev/urandom)
    nonce_b64=$(printf '%s' "$nonce_raw" | base64 | tr -d '\n')
    created=$(date -u +%Y-%m-%dT%H:%M:%SZ)
    digest=$( { printf '%s' "$nonce_raw"; printf '%s%s' "$created" "$PASS"; } | openssl dgst -binary -sha1 | base64 | tr -d '\n')
    printf '<s:Header><Security xmlns="http://docs.oasis-open.org/wss/2004/01/oasis-200401-wss-wssecurity-secext-1.0.xsd"><UsernameToken><Username>%s</Username><Password Type="http://docs.oasis-open.org/wss/2004/01/oasis-200401-wss-username-token-profile-1.0#PasswordDigest">%s</Password><Nonce>%s</Nonce><Created xmlns="http://docs.oasis-open.org/wss/2004/01/oasis-200401-wss-wssecurity-utility-1.0.xsd">%s</Created></UsernameToken></Security></s:Header>' \
        "$USER" "$digest" "$nonce_b64" "$created"
}

echo
echo "Vigil camera at $HOST — what a recorder would find"
echo

echo "Ports"
for entry in "$RTSP_PORT:stream" "$PREVIEW_PORT:smaller stream" "$ONVIF_PORT:ONVIF and stills"; do
    port=${entry%%:*}
    what=${entry#*:}
    if nc -z -w 3 "$HOST" "$port" >/dev/null 2>&1; then ok "$port open ($what)"; else no "$port closed ($what)"; fi
done

echo
echo "Discovery — what a recorder's scan sees"
if command -v python3 >/dev/null 2>&1; then
  for types in "dn:NetworkVideoTransmitter" "tds:Device"; do
    python3 - "$HOST" "$types" <<'PY' && ok "answered a WS-Discovery probe for $types" || no "no answer to a WS-Discovery probe for $types (see the note below)"
import socket, sys, uuid, re
host, types = sys.argv[1], sys.argv[2]
# Send from the address on the phone's network, or the probe leaves by the wrong interface and
# nothing answers — which looks exactly like a camera that is not listening.
probe = socket.socket(socket.AF_INET, socket.SOCK_DGRAM)
probe.connect((host, 3702))
local = probe.getsockname()[0]
probe.close()
s = socket.socket(socket.AF_INET, socket.SOCK_DGRAM)
s.setsockopt(socket.IPPROTO_IP, socket.IP_MULTICAST_IF, socket.inet_aton(local))
s.bind((local, 0))
s.settimeout(6)
s.sendto(((
    '<?xml version="1.0" encoding="UTF-8"?>'
    '<e:Envelope xmlns:e="http://www.w3.org/2003/05/soap-envelope"'
    ' xmlns:w="http://schemas.xmlsoap.org/ws/2004/08/addressing"'
    ' xmlns:d="http://schemas.xmlsoap.org/ws/2005/04/discovery"'
    ' xmlns:dn="http://www.onvif.org/ver10/network/wsdl"'
    ' xmlns:tds="http://www.onvif.org/ver10/device/wsdl">'
    '<e:Header><w:MessageID>urn:uuid:%s</w:MessageID>'
    '<w:Action>http://schemas.xmlsoap.org/ws/2005/04/discovery/Probe</w:Action></e:Header>'
    '<e:Body><d:Probe><d:Types>%s</d:Types></d:Probe></e:Body></e:Envelope>'
) % (uuid.uuid4(), types)).encode(), ("239.255.255.250", 3702))
while True:
    try:
        data, who = s.recvfrom(65535)
    except socket.timeout:
        sys.exit(1)
    text = data.decode("utf-8", "replace")
    if who[0] == host and "ProbeMatch" in text:
        found = re.search(r"<[a-zA-Z]+:XAddrs>(.*?)<", text)
        print("        it tells recorders to go to %s" % (found.group(1) if found else "?"))
        sys.exit(0)
PY
  done
else
    na "no python3, so the discovery probe wasn't sent"
fi

echo
echo "The calls a recorder makes before it accepts a camera"
DEVICE_NS="http://www.onvif.org/ver10/device/wsdl"
MEDIA_NS="http://www.onvif.org/ver10/media/wsdl"

answer=$(call GetSystemDateAndTime "$DEVICE_NS")
case "$(status_of "$answer")/$(body_of "$answer")" in
    200/*GetSystemDateAndTimeResponse*) ok "GetSystemDateAndTime, without a sign-in (clients read the clock first)" ;;
    *) no "GetSystemDateAndTime returned $(status_of "$answer")" ;;
esac

for entry in "GetServices:$DEVICE_NS" "GetCapabilities:$DEVICE_NS" "GetServiceCapabilities:$DEVICE_NS" "GetHostname:$DEVICE_NS"; do
    action=${entry%%:*}
    answer=$(call "$action" "${entry#*:}")
    case "$(status_of "$answer")/$(body_of "$answer")" in
        200/*${action}Response*) ok "$action, without a sign-in (clients ask it first)" ;;
        *) no "$action without a sign-in returned $(status_of "$answer"), expected 200" ;;
    esac
done

for action in GetProfiles GetStreamUri SetSystemDateAndTime GetVideoEncoderConfigurationOptions GetOSDOptions; do
    answer=$(call "$action" "$MEDIA_NS")
    case "$(status_of "$answer")" in
        401) ok "$action without a sign-in is refused" ;;
        *) no "$action without a sign-in returned $(status_of "$answer"), expected 401" ;;
    esac
done

if [ -n "$USER" ] && [ -n "$PASS" ]; then
    # What a Hikvision recorder asks while adding a camera, in its order, and then the rest.
    for entry in \
        "SetSystemDateAndTime:$DEVICE_NS:<DateTimeType>Manual</DateTimeType><DaylightSavings>false</DaylightSavings>" \
        "GetServices:$DEVICE_NS:<IncludeCapability>false</IncludeCapability>" \
        "GetProfiles:$MEDIA_NS:" \
        "GetVideoEncoderConfigurationOptions:$MEDIA_NS:<ProfileToken>Profile_1</ProfileToken>" \
        "GetVideoEncoderConfiguration:$MEDIA_NS:<ConfigurationToken>VideoEncoder</ConfigurationToken>" \
        "GetVideoEncoderConfiguration:$MEDIA_NS:<ConfigurationToken>VideoEncoder</ConfigurationToken>" \
        "GetOSDOptions:$MEDIA_NS:<ConfigurationToken>VideoSource</ConfigurationToken>" \
        "GetCapabilities:$DEVICE_NS:" "GetDeviceInformation:$DEVICE_NS:" "GetNetworkInterfaces:$DEVICE_NS:" \
        "GetVideoEncoderConfigurations:$MEDIA_NS:" "GetVideoSourceConfigurations:$MEDIA_NS:" "GetOSDs:$MEDIA_NS:" \
        "GetStreamUri:$MEDIA_NS:<ProfileToken>Profile_1</ProfileToken>" "GetSnapshotUri:$MEDIA_NS:<ProfileToken>Profile_1</ProfileToken>"; do
        action=${entry%%:*}
        rest=${entry#*:}
        # The namespace has colons of its own; what follows its last one is the call's content.
        inner=${rest##*:}
        ns=${rest%:*}
        # A fresh sign-in for every call, as recorders send.
        header=$(security)
        answer=$(call "$action" "$ns" "$header" "$inner")
        reply=$(body_of "$answer")
        if [ "$(status_of "$answer")" = "200" ] && printf '%s' "$reply" | grep -q "${action}Response"; then
            ok "$action"
            case "$action" in
                GetStreamUri|GetSnapshotUri)
                    printf '%s' "$reply" | sed -n 's/.*<[a-zA-Z]*:Uri>\(.*\)<\/[a-zA-Z]*:Uri>.*/        it hands back \1/p'
                    ;;
            esac
        else
            no "$action returned $(status_of "$answer")"
        fi
    done
else
    na "the signed-in calls need a user name and password"
fi

echo
echo "The snapshot a recorder would poll"
out=$(curl -s -o /dev/null -D - -m 20 "http://$HOST:$ONVIF_PORT/snapshot.jpg" 2>/dev/null | tr -d '\r' || true)
case "$out" in
    "HTTP/1.1 401"*"WWW-Authenticate: Digest"*) ok "snapshot.jpg without a sign-in is refused, with a Digest challenge" ;;
    *) no "snapshot.jpg without a sign-in returned $(printf '%s' "$out" | head -n 1)" ;;
esac
if [ -n "$USER" ] && [ -n "$PASS" ]; then
    # The sign-in goes to curl on its standard input, never on its command line, quoted for its
    # config syntax; control characters were refused above.
    quoted=$(printf '%s:%s' "$USER" "$PASS" | sed 's/[\\"]/\\&/g')
    out=$(printf 'user = "%s"\n' "$quoted" | curl -s -K - --digest -o /dev/null -m 20 -w '%{http_code} %{content_type} %{size_download}' "http://$HOST:$ONVIF_PORT/snapshot.jpg" 2>/dev/null || true)
    set -- $out
    if [ "${1:-}" = "200" ] && [ "${3:-0}" -gt 1000 ]; then
        ok "snapshot.jpg, signed in with Digest, gave ${3} bytes of ${2}"
    else
        no "snapshot.jpg, signed in with Digest, returned ${1:-no answer} (${3:-0} bytes)"
    fi
else
    na "fetching the snapshot needs a user name and password"
fi

echo
echo "$pass passed, $fail failed, $skip skipped"
echo
cat <<'NOTE'
If the discovery probe found nothing but the ports are open, check the machine you ran this from
before suspecting the phone: a computer with more than one network sends multicast out of whichever
interface it likes, and a probe that leaves by the wrong one is never answered. This script binds to
the address that reaches the phone, which is usually enough.

What this cannot tell you is whether a particular recorder accepts the camera once it has all the
above — that needs the recorder. With a Hikvision panel, add the phone as a remote camera by
scanning, and if the scan finds it but adding fails, its own log will say which call it did not like.
NOTE
[ "$fail" -eq 0 ]
