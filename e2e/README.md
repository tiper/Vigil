# The main flow on an emulator

`MainFlowTest` does what a new user does first: adds a camera by its address, sees it in the grid, opens it until it's live, and goes back to the grid. It checks that the fake camera's colour bars are on screen at each step, so a picture that never arrives fails it.

```sh
python3 tools/fake-camera/fake_camera.py --bind 127.0.0.1
./gradlew :e2e:connectedE2eAndroidTest
```

It needs an emulator, which reaches the computer's fake camera at `10.0.2.2`. Gradle runs it on every device connected, so name the emulator in `ANDROID_SERIAL` when a phone is plugged in too.

It drives the minified release build, installed as an app of its own (`io.github.tiper.vigil.e2e`) and cleared before each run, so a Vigil with real cameras on the same device isn't touched. Adding a camera starts with a search of the network, which on your computer can list your own cameras: the test taps none of them and goes straight to entering the address.

It finds things by the English words on screen. A change to those words, or to the order of the screens, needs the same change here. When it fails, a screenshot of the moment is in `e2e/build/outputs/connected_android_test_additional_output`; in CI it's in the run's `emulator` artifact.

`.github/workflows/emulator.yml` runs it on every pull request, on an Android 15 emulator without Google's apps.
