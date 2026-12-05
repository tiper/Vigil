# Vigil for LG webOS TVs

A native app for LG TVs (webOS 4 and newer): C on SDL2 and OpenGL ES 2, the libraries the TV's
firmware already has, with no web engine. Compose can't run on these TVs: their browsers are too
old for the WebAssembly it needs.

- **Grid:** each tile decodes its camera on the CPU with FFmpeg, using the camera's smaller stream
  when its brand has a known one, and draws it with the GPU.
- **Full screen:** RTSP cameras play on the TV's own decoder through LG's NDL DirectMedia, with
  sound. Where NDL isn't there, or refuses a stream, the CPU decodes it instead.
- **Cameras come from sync.** Set them up in Vigil on your phone or computer, then pair the TV from
  *Sync & settings*: it shows a code to type on the other device.

Remote: arrows and OK; Back; CH ± turns pages; 1–4 choose the grid size and 0 makes it automatic.
In full screen, ◀ ▶ go through the cameras, with sound on. The Magic Remote's
pointer works too, and its wheel zooms in on what it points at; while zoomed in, the arrows move
about the picture and Back zooms out.

## How it fits together

`vigil` (this folder) draws and plays. Sync runs in Vigil's service (`webApp/webos-service`,
Kotlin compiled to JavaScript for the TV's Node.js), which shares its sync code with every other
Vigil app. They talk over Luna, and the service only answers this app.

Developer Mode only lets the service write its own install directory, which an update replaces,
so the app keeps the TV's identity, group key and synced cameras in
`/media/developer/apps/io.github.tiper.vigil.storage` and hands them to the service on start.

## Building

You need the [webOS NDK](https://github.com/openlgtv/buildroot-nc4) in
`~/webos-ndk/arm-webos-linux-gnueabi_sdk-buildroot` (or set `WEBOS_SDK`) and a JDK for the service.

```bash
make ffmpeg   # once: a static FFmpeg with RTSP, H.264, H.265, MJPEG and camera sound (LGPL parts only), on OpenSSL 3.5
make ipk      # build/io.github.tiper.vigil_<version>_arm.ipk, app and service together
```

Install it with the webOS CLI (`ares-install`) on a TV in Developer Mode, or with Homebrew Channel
on a rooted one. The log goes to `/tmp/vigil.log`.
