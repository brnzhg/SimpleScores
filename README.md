# SimpleScores

A sheet music reader for Android tablets: read, turn pages with a pedal, and write on the score with a pen.

- `android/`: the tablet app (Kotlin, Compose)
- `web/`: a small web app for adding and organizing scores from a computer (TypeScript, Effect, React)
- `docs/format.md`: the file format and sync rules both share

Both keep the library in the user's own Google Drive. There is no server.

The web app is at <https://brnzhg.github.io/SimpleScores/>. GitHub Actions tests and publishes it on every push to `main` that changes it.

## Building

Needs a JDK (17 or newer) and the Android SDK, with its path in `ANDROID_HOME` or `android/local.properties`.

```sh
cd android
./gradlew testDebugUnitTest   # unit tests
./gradlew installDebug        # install on the connected tablet or emulator
```

To start an emulator: `emulator -avd <name> -gpu host`. (Software graphics can crash it at startup.)

The web app needs Node 22 or newer.

```sh
cd web
npm install
npm run dev                             # http://localhost:5173, using your real Drive
npm test                                # unit tests
npm run build                           # a static site in web/dist
npm run test:browser -- some-score.pdf  # drives the build in Chrome, with a stand-in for Drive
```

## Releasing

`./gradlew bundleRelease` makes `android/app/build/outputs/bundle/release/app-release.aab` for the Play Store. Raise `versionCode` in `android/app/build.gradle.kts` first, since Play takes each number once. The upload key is read from `~/.local/share/simplescores-signing/signing.properties` (`storeFile`, `password`, `alias`), or from the path in the Gradle property `simplescores.signing`. Without it the bundle is unsigned.

The store listing's text and pictures are in `docs/store`.

## Google sign-in

Sync needs a Google Cloud project with the Drive API on and two OAuth clients. For the tablet app, one of type Android with the package name and the signing key's SHA-1. For the web app, one of type Web application listing the site's address as an allowed origin; its ID goes in `web/src/auth.ts`. Client IDs are public, and neither app uses a client secret.
