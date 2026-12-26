# The main flow on an emulator

`MainFlowTest` has three tests. The first does what a new user does first: adds a camera by its address, sees it in the grid, opens it until it's live, and goes back to the grid. It checks that the fake camera's colour bars are on screen at each step, so a picture that never arrives fails it.

The second switches off the emulator's file picker, to check that exporting and importing the camera list say so when they can't, and switches it on again. The third puts a stand-in of its own in the picker's place, to check that importing says nothing when you cancel, and says so when the file can't be read. If a run is killed halfway, run the tests again, or switch the picker back on with `adb shell pm enable` and the package that `adb shell pm list packages documentsui` names, and remove the stand-in with `adb uninstall io.github.tiper.vigil.e2e.test`. On a phone they would switch off the phone's own picker, so use an emulator.

Start the fake camera, which keeps running, then run the tests from a second terminal:

```sh
python3 tools/fake-camera/fake_camera.py --bind 127.0.0.1
```

```sh
./gradlew :e2e:connectedE2eAndroidTest
```

They need an emulator, which reaches the computer's fake camera at `10.0.2.2`. Not one with an ATD system image: those don't draw the screen, so the tests see no picture. Gradle runs them on every device connected, so name the emulator in `ANDROID_SERIAL` when a phone is plugged in too.

They drive the minified release build, installed as an app of its own (`io.github.tiper.vigil.e2e`) and cleared before each test, so a Vigil with real cameras on the same device isn't touched. Adding a camera starts with a search of the network, which on your computer can list your own cameras: the tests tap none of them and go straight to entering the address.

They find things by the English words on screen. A change to those words, or to the order of the screens, needs the same change here. When one fails, a screenshot of the moment is in `e2e/build/outputs/connected_android_test_additional_output`; in CI it's in the run's `emulator` artifact.

`.github/workflows/emulator.yml` runs them on every pull request, on an Android 15 emulator without Google's apps.
