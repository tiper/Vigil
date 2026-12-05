# Security

Vigil holds the sign-ins to cameras pointed at people's homes, and on Android it can *be* a camera,
listening on the network. A hole in it is worth reporting.

## Reporting

Use GitHub's [private advisory form](https://github.com/tiper/Vigil/security/advisories/new) rather
than an issue, so the problem isn't public before there's a fix. Say what you did, what you got, and
what an attacker could do with it. You'll get an answer; Vigil is one person's spare-time project, so
be patient rather than surprised.

Please don't test against anyone else's cameras.

## What Vigil does with secrets

- Camera passwords live in the app's own storage, which the operating system keeps to the app. On
  Android the app lock can sit in front of them, and `allowBackup` is off so they're not swept into
  a cloud backup.
- Nothing is sent anywhere. There is no server, no account and no telemetry: Vigil talks to your
  cameras and, if you pair devices, to your other devices.
- Sync is encrypted with ChaCha20-Poly1305 using a key only paired devices hold, and the pairing
  code never crosses the network.
- Crash reports are written on the device and shown to you before you do anything with them, with
  camera addresses, names and passwords taken out. You choose whether to file one.
- A phone being a camera asks viewers for a user name and password, which Vigil generates. It
  streams on your own network and reaches nothing outside it.

## What Vigil can't protect you from

- **RTSP and HTTP cameras are not encrypted.** Anything on your network can see the stream and, with
  Basic authentication, the sign-in. That's the cameras, not Vigil, but it's worth knowing.
- **Port forwarding.** If you expose a camera — or a phone being one — to the internet, you have
  made it reachable by everyone. Use a VPN or a tunnel instead.
- **A device someone else holds.** The app lock keeps a casual look out; it isn't a defence against
  somebody with your unlocked phone and time.

## Versions

Fixes go into the next release. There are no long-term support branches.
