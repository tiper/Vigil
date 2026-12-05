# Contributing

Vigil is one person's spare-time project, and help is welcome: a camera that doesn't work, a translation, a fix.

## Before you start

- A camera Vigil can't add or play: open an issue with the camera form. The brand, model and the stream address that works elsewhere (without its password) are usually enough.
- A crash: Vigil offers to file the report itself the next time it opens.
- A security problem: follow [SECURITY.md](SECURITY.md) and don't open an issue.
- Anything larger than a fix: open an issue first, so nobody writes what won't be merged.

## Building and testing

[AGENTS.md](AGENTS.md) has the build and test commands, where each kind of change belongs and the conventions the code keeps. The README's [Building](README.md#building) section covers the tools you need and a fake camera to develop against.

In short, with JDK 21 and the Android SDK:

```bash
./gradlew :core:domain:desktopTest    # one module's tests, on the JVM
./gradlew check                       # everything
```

## Sending a pull request

1. Fork, and branch from `main`.
2. Write a test that fails, then the change that makes it pass.
3. Run the tests of the modules you touched, and try the change on the platforms it affects.
4. Add a line under Unreleased in [CHANGELOG.md](CHANGELOG.md) if users will notice the change.
5. Open the pull request and fill in its checklist. CI builds every platform.

Keep a pull request to one thing. Never include a real camera's address, name, password, picture or recording, in code, tests, screenshots or logs.

Contributions are licensed under [GPL-3.0](LICENSE), like the rest of Vigil.
