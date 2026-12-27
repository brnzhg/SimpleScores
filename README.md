# SimpleScores

A sheet music reader for Android tablets: read, turn pages with a pedal, and write on the score with a pen.

- `android/`: the tablet app (Kotlin, Compose)
- `docs/format.md`: the file format, to be shared with the planned web app

## Building

Needs a JDK (17 or newer) and the Android SDK, with its path in `ANDROID_HOME` or `android/local.properties`.

```sh
cd android
./gradlew testDebugUnitTest   # unit tests
./gradlew installDebug        # install on the connected tablet or emulator
```

To start an emulator: `emulator -avd <name> -gpu host`. (Software graphics can crash it at startup.)
