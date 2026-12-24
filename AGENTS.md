# Working on Vigil

For anyone changing this repository, person or AI agent. The [README](README.md) says what Vigil does and how it's built; this file says how to change it.

## Build and test

JDK 21 or newer and the Android SDK; Xcode for iOS. Run everything from the repository root.

| To | Run |
|---|---|
| Test one module on the JVM (the quickest check) | `./gradlew :core:domain:desktopTest` |
| Test one module on the iOS simulator | `./gradlew :core:data:iosSimulatorArm64Test` |
| Test every target | `./gradlew allTests` |
| Test the Android app's own code | `./gradlew :androidApp:testDebugUnitTest` |
| Lint Android, the shared modules included | `./gradlew :androidApp:lintDebug` |
| Add and play a camera in the minified Android app, on an emulator ([e2e](e2e/README.md)) | `./gradlew :e2e:connectedE2eAndroidTest` |
| Run every check | `./gradlew check` |
| Android, debug | `./gradlew :androidApp:assembleDebug` |
| Android, the minified release build, signed with the debug key | `./gradlew :androidApp:assembleRelease -Pvigil.debugSigned` |
| Desktop | `./gradlew :desktopApp:run` |
| Desktop installers | `./gradlew :desktopApp:packageDmg` (or `packageMsi`, `packageDeb`) |
| Web | `./gradlew :webApp:wasmJsBrowserDevelopmentRun`, or `:webApp:assembleWebDistribution` for `webApp/build/dist/web` |
| Browser RTSP relay and the TV's service | `./gradlew :webApp:webos-service:assembleService` |
| iOS | Open `iosApp/iosApp.xcodeproj` and run the `iosApp` scheme; `./gradlew :shared:compileKotlinIosSimulatorArm64` checks the Kotlin alone |
| LG webOS TV | `make -C tvApp ipk`, with the toolchain [tvApp/README.md](tvApp/README.md) describes |

Browser tests (`wasmJsBrowserTest`, `jsBrowserTest`) need Chrome and are skipped without it. The first desktop build compiles FFmpeg, and the installers need a JDK with `jpackage`: see the README's Building section.

CI (`.github/workflows/ci.yml`) runs every module's JVM tests, the Android app's own, those of the webOS service and the modules it runs on Node.js, Android lint, and a build of every platform. It runs no browser or iOS tests. `.github/workflows/emulator.yml` adds a camera and plays it on an Android emulator. The minified release build can fail where debug works, so try it when a change touches reflection, serialisation or gestures.

`tools/fake-camera/fake_camera.py` is a camera to develop against: MJPEG, snapshots, RTSP and ONVIF. Use it, not a real camera, for anything that ends up in the repository.

## Where a change belongs

Dependencies only point inwards; the README's Architecture section has the diagram.

| Change | Module |
|---|---|
| A model, a repository interface, a use case, any rule that needs no platform | `core:domain` |
| Talking to cameras over HTTP or ONVIF, storage, platform services behind a domain interface | `core:data` |
| The RTSP client and server, RTP, the MP4 muxer | `core:rtsp` |
| Codecs, NAL units, parameter sets | `core:video` |
| Pairing, the sync engine, mDNS, its crypto | `core:sync` |
| Theme, shared components, the platform decoders and video views | `core:ui` |
| A screen and its ViewModel | `feature:*` |
| Fakes that feature tests share | `core:testing` |
| Dependency graph, navigation, what starts with the app | `shared` |
| Android services, widgets, Android Auto, the phone as a camera | `androidApp` |
| The desktop window and the native decoder library | `desktopApp`, `desktopApp/native` |
| The browser entry point; the Node.js relay and TV service | `webApp`, `webApp/webos-service` |
| The Swift app shell and the iOS widget | `iosApp` |
| The native LG TV app (C) | `tvApp` |
| How modules are built | `build-logic` (convention plugins), `gradle/libs.versions.toml` (versions) |

A feature depends on `core:domain` and `core:ui` only, never on `core:data` or another feature. Code shared by every platform goes in `commonMain`; platform code goes behind an `expect` declaration or a domain interface, in `androidMain`, `iosMain`, `desktopMain` or `webMain`. Bindings are contributed to Metro's `AppScope` where they're implemented, and `AppGraph` in `shared` collects them.

Text people read goes in `src/commonMain/composeResources/values/strings.xml` of the module that shows it, with the Portuguese beside it in `values-pt`.

## Conventions

- **A failing test first.** Write the test that shows the bug or the missing behaviour, see it fail, then change the code. A fix without a test isn't done.
- Tests live in `commonTest` unless they need a platform, use `kotlin.test` and `runTest`, and are named for the behaviour in camel case: `ignoresMovesPastTheEdges`. They use fakes (`core:testing`, and Ktor's `MockEngine` for HTTP), not a mocking framework, and never a real network.
- Addresses, names and sign-ins in tests and documentation are invented. Use the documentation ranges (`192.0.2.x`, `198.51.100.x`, `203.0.113.x`) for new ones. Never commit a real camera's address, name, password, picture or recording.
- Comments say why, in plain sentences: what the code is for, or what breaks without it. No comment that repeats the code, and no history of how it got there. Public types and non-obvious functions get a short KDoc.
- Kotlin official style (`kotlin.code.style=official`). Keep the style of the file you're in.
- Vigil runs on old hardware and has no server: no analytics, no accounts, nothing sent anywhere but to the user's cameras and paired devices. Don't add a dependency where a few lines do, and add any you need to `gradle/libs.versions.toml`.
- Keep a change to one thing, as small as does the job. Say what changed for users under Unreleased in [CHANGELOG.md](CHANGELOG.md), and keep the README true.
- Commit subjects are short, imperative and say what the change does for the user: `Find phone cameras whose screen is off`.

## Changes that need a person

Some code is only changed with the maintainer looking, because a mistake there leaks a password, opens the network or breaks every build. An AI agent working unattended must not touch it, and `.github/scripts/crash-guard.sh` rejects automatic fixes that do:

- build files and what runs them: `*.kts`, `gradle/`, `build-logic/`, lock files, `.github/`, `tools/`, and this file
- manifests, entitlements, `Info.plist` and ProGuard rules
- `core:sync`, `core:rtsp`, `feature:sync`, `feature:lock`, and `core:data`'s `remote`, `platform` and `local` packages
- `webApp`, `tvApp`, `iosApp`, `desktopApp/native` and `docs`
- any file whose name says it handles passwords, credentials or keys, sign-in, the network (HTTP, TLS, certificates, ONVIF, RTSP, the relay), sync, the app lock, or crash reports and their redaction

A person may change these in a pull request; say so plainly in its description. Security problems go through [SECURITY.md](SECURITY.md), not an issue or a pull request.
