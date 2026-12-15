# Changelog

What changes for the people who use Vigil, newest first, in the format of [Keep a Changelog](https://keepachangelog.com/en/1.1.0/). A release's section becomes its notes on GitHub, so write for someone deciding whether to update.

## [Unreleased]

Nothing has been released yet. This is what Vigil does today.

### Added

- Live pictures from MJPEG, JPEG-snapshot and RTSP (H.264, H.265) cameras on Android phones, tablets and TVs, iOS, desktop, the web and LG webOS TVs. They sign in with Basic or Digest, MD5 or SHA-256, and a camera that turns Vigil away says why: a wrong password, a user it won't let watch, or no room for another viewer.
- Adding a camera by its address and sign-in: Vigil asks it over ONVIF, then tries the RTSP addresses of about thirty brands. It plays each stream it finds for a few seconds, shows what came, and picks the best for full screen and for grids. When none plays, it fills in nothing rather than a guess, and says under each empty field that the stream wasn't found. A stream you type for a camera that says its model over ONVIF is remembered on the device when you save it, without its address or password, and tried first for the next camera of that model; "Share this camera's stream paths" opens a public GitHub issue with them for everyone else. Before you save it, it says what's wrong if the camera's video doesn't play, even when its still picture shows.
- A grid, a full-screen wall and a single-camera viewer, with zoom, pan and tilt, saved positions, camera sound and hold to talk. A picture that stops moving says so after two and a half seconds rather than passing for live, and its connection is ended after six for a new one; on Android, iOS and desktop, a camera that isn't playing is tried again at once when the device moves to another network, unless it refused the password. On Android, a camera with no smaller stream moves on a grid as it does full screen while the phone's decoder has room for it, rather than once per keyframe; a decoder that fails starts again, from the latest keyframe where the feed still has it, and says so in the log.
- Snapshots and recordings from the viewer, and continuous or on-motion recording with a timeline, kept on the device.
- Motion and sound alerts, each device's own, with areas to ignore and quiet hours.
- Home-screen widgets on Android and iOS, and a camera list with stills in Android Auto.
- Sync between your devices on the same network, encrypted, with no server.
- An old Android phone or tablet as a camera, over RTSP and ONVIF, with a smaller stream for grids where its camera will draw both at once. While another app holds the phone's video chip and Android won't take it back, it encodes in software instead, at 480p at most or the nearest its camera has.
- A phone camera can start again by itself after Android restarts Vigil in the background, on Android 11 and newer: turn on Start again by itself and allow Vigil to display over other apps. It's off unless you turn it on. Without it, the notification asks you to open Vigil, now also on Android 12 and newer, where it used to show nothing.
- While a phone is a camera, its screen in Vigil and the camera's notification ask for Vigil to be left out of battery optimisation, so the phone doesn't pause it with the screen off and leave viewers connected to nothing. On Huawei, Honor, Xiaomi, Oppo, Realme, Vivo and Samsung phones, the screen also offers the maker's own settings for apps that run in the background, where it finds them.
- An app lock, and crash reports that stay on the device unless you file them.
- Settings > Copy log now starts with what each camera's connection did, for the cameras Vigil connects to itself (all but RTSP in a browser): when it connected and how long its first picture took, when it failed or stopped and why, gaps in its pictures, and when the device moved to another network while a camera was open (on Android, iOS and desktop); and on Android also decoders that failed or showed nothing, and how many watch a phone camera. In that part a camera appears as its port and a short fingerprint, not its address or sign-in; the notes after it can still hold addresses, as the message after copying says. It stays in memory until you copy it.
- English and European Portuguese.
