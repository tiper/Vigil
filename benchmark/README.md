# Speed measurements

How long Vigil makes people wait, so that a slowdown shows in numbers before anyone feels it:

```sh
python3 tools/measure-speed.py
```

It needs ffmpeg, `adb` on the PATH, and one device or emulator with Android 10 or newer, unlocked. With more than one connected, name it in `ANDROID_SERIAL`. It takes about six minutes, plus the first build. Once Vigil is built, if the computer's or the device's 1-minute load average reaches its number of processors, it waits up to five minutes for that to drop, then measures anyway with a warning.

| Measurement | From | To |
|---|---|---|
| `coldStart` | Starting Vigil with none of it in memory | The first frame it draws, whatever is on it |
| `openCamera` | A running Vigil being asked for a camera, as a notification or shortcut does | The camera's first live picture being drawn, under whatever covers it |

`openCamera` covers creating the viewer, connecting over RTSP and decoding. It says when the live picture is ready, not when you see it: the viewer first shows the still the grid remembered, for at least 350 ms. Here the picture is ready before that, so only a slowdown past it would show on screen.

It measures the minified release build, installed as an app of its own (`io.github.tiper.vigil.benchmark`) with one made-up camera, so a Vigil with real cameras on the same device isn't touched. `tools/fake-camera` plays that camera, over adb rather than Wi-Fi, and sends a keyframe at once. A real camera often makes you wait for both.

## Reading the numbers

Each measurement is taken 20 times. Compare the medians. "Middle half" is where half of the runs fell, and says how noisy they were.

A number means little by itself, and nothing against another device's. To check a change, measure `main` and the change on the same device, one after the other with nothing else busy, then both again. Believe a difference that is there both times and bigger than the one between two runs of the same code.

## First baseline

Vigil as of f5d33a22, on an Android 15 emulator (4 cores, 2 GB) on an Apple silicon Mac, 17 December 2026. Medians in ms, with the middle half:

| Run | `coldStart` | `openCamera` |
|---|---|---|
| 1 | 214 (209-219) | 225 (197-236) |
| 2 | 224 (220-231) | 225 (200-236) |
| 3 | 214 (208-221) | 226 (194-233) |
| With 40 ms added to the start and 100 ms to the camera's answer | 252 (246-260) | 334 (319-344) |

Three runs earlier that day gave 191 to 218 ms for `coldStart` and 215 to 230 ms for `openCamera`. So here a difference under about 35 ms can be noise, though the 40 ms added on purpose showed as 28 to 38 ms: before trusting or dismissing one that size, run both versions again.

## What an emulator can't tell

It can show that a change made Vigil slower on that computer. It can't say how long anything takes on a phone: its processor is the computer's, and its video decoder isn't a phone's. For those, run this on a real phone.

Wi-Fi, and coming back to Vigil after a while away, aren't measured on any device: try those by hand on a phone. This isn't a CI check, since times on shared machines vary too much to pass or fail a change on.

## Why there's no Baseline Profile of Vigil's own

The libraries Vigil uses bring theirs. On the emulator above, compiling Vigil from a profile recorded while it warmed up, instead of theirs, gained 8 to 10 ms on `coldStart` and 5 to 9 ms on `openCamera` in two runs, less than the same code moves by itself. Worth trying again on a phone.
