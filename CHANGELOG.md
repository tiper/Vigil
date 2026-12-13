# Changelog

What changes for the people who use Vigil, newest first, in the format of [Keep a Changelog](https://keepachangelog.com/en/1.1.0/). A release's section becomes its notes on GitHub, so write for someone deciding whether to update.

## [Unreleased]

Nothing has been released yet. This is what Vigil does today.

### Added

- Live pictures from MJPEG, JPEG-snapshot and RTSP (H.264, H.265) cameras on Android phones, tablets and TVs, iOS, desktop, the web and LG webOS TVs. They sign in with Basic or Digest, MD5 or SHA-256, and a camera that turns Vigil away says why: a wrong password, a user it won't let watch, or no room for another viewer.
- Adding a camera by its address and sign-in: Vigil asks it over ONVIF, then tries the RTSP addresses of about thirty brands. Before you save it, it says so if the camera's still picture shows but its video won't play, and why.
- A grid, a full-screen wall and a single-camera viewer, with zoom, pan and tilt, saved positions, camera sound and hold to talk.
- Snapshots and recordings from the viewer, and continuous or on-motion recording with a timeline, kept on the device.
- Motion and sound alerts, each device's own, with areas to ignore and quiet hours.
- Home-screen widgets on Android and iOS, and a camera list with stills in Android Auto.
- Sync between your devices on the same network, encrypted, with no server.
- An old Android phone or tablet as a camera, over RTSP and ONVIF, with a smaller stream for grids where its camera will draw both at once.
- A phone camera can start again by itself after Android restarts Vigil in the background, on Android 11 and newer: turn on Start again by itself and allow Vigil to display over other apps. It's off unless you turn it on. Without it, the notification asks you to open Vigil, now also on Android 12 and newer, where it used to show nothing.
- An app lock, and crash reports that stay on the device unless you file them.
- English and European Portuguese.
