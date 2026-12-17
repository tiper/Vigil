# Speed measurements

How long Vigil makes people wait, so that a slowdown shows in numbers before anyone feels it:

```sh
python3 tools/measure-speed.py
```

It needs ffmpeg, `adb` on the PATH, and one device or emulator with Android 10 or newer, unlocked. With more than one connected, name it in `ANDROID_SERIAL`. It takes about six minutes, plus the first build.

| Measurement | From | To |
|---|---|---|
| `coldStart` | Starting Vigil with none of it in memory | The first frame it draws, whatever is on it |
| `openCamera` | A running Vigil being asked for a camera, as a notification or shortcut does | The camera's first live picture being drawn |

`openCamera` covers changing screens, connecting over RTSP and decoding. The viewer's fade from black comes after it.

It measures the minified release build, installed as an app of its own (`io.github.tiper.vigil.benchmark`) with one made-up camera, so a Vigil with real cameras on the same device isn't touched. `tools/fake-camera` plays that camera, over adb rather than Wi-Fi, and sends a keyframe at once. A real camera often makes you wait for both.

## Reading the numbers

Each measurement is taken 20 times. Compare the medians. "Middle half" is where half of the runs fell, and says how noisy they were.

A number means little by itself, and nothing against another device's. To check a change, measure `main` and the change on the same device, one after the other with nothing else busy, then both again. Believe a difference that is there both times and bigger than the one between two runs of the same code.

## First baseline

Commit f5d33a22 on an Android 15 emulator (4 cores, 2 GB) on an Apple silicon Mac, 17 December 2026. Medians in ms, with the middle half:

| Run | `coldStart` | `openCamera` |
|---|---|---|
| 1 | 191 (188-198) | 228 (200-244) |
| 2 | 218 (209-225) | 215 (191-232) |
| 3 | 216 (212-224) | 230 (200-234) |
| With 40 ms added to the start and 100 ms to the camera's answer | 248 (237-258) | 331 (299-347) |

The same code moved by up to 27 ms between runs, so here a difference under about 30 ms says nothing.

## What an emulator can't tell

It can show that a change made Vigil slower on that computer. It can't say how long anything takes on a phone: its processor is the computer's, its video decoder isn't a phone's, and there is no Wi-Fi. It's also no judge of coming back to Vigil after a while away, which this doesn't measure. For those, use a real phone. This isn't a CI check, since shared machines would make it fail at random.

## Why there's no Baseline Profile of Vigil's own

The libraries Vigil uses bring theirs. On the emulator above, using one recorded from Vigil itself instead took the median from 217 to 207 ms for `coldStart` and from 222 to 193 ms for `openCamera`, about as much as the same code moves between runs. Worth trying again on a phone.
